package org.rsmod.content.quests.playthrough

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.TreeMap
import java.util.zip.GZIPOutputStream
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import net.rsprot.protocol.game.outgoing.zone.payload.MapProjAnimV2
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.registry.zone.ZoneUpdateMap
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.util.AnimHooks
import org.rsmod.game.entity.util.AnimListener
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.spot.EntitySpotanim
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.seq.SeqType
import org.rsmod.map.CoordGrid

/**
 * One stretch of a fight to record. The player stands next to the boss ([near]) or keeps away from it, for
 * [attacks] attacks (at most 12 ticks each). [start] moves the seeded random numbers on, so that the same
 * stretch can be recorded from several starting points.
 */
internal class FightSeries(
    val name: String,
    val near: Boolean,
    val attacks: Int,
    val levels: CombatStats,
    val start: Int = 0,
    /** Wear positions to object names. */
    val worn: Map<Wearpos, String> = mapOf(Wearpos.RightHand to "abyssal_whip"),
    /** The charge the weapon carries. */
    val charge: Int = 0,
    val fullInventory: Boolean = false,
    /** Every protection prayer is on. Set by hand every tick: an arena may refuse to turn them on. */
    val protected: Boolean = false,
    /** False: drained levels stay drained (Hitpoints are always restored). */
    val restoreLevels: Boolean = true,
    /** The player attacks the boss. */
    val fightsBack: Boolean = false,
    /** Above 0: after this many ticks the player goes from next to the boss to away from it, then back, and so on. */
    val switchEvery: Int = 0,
    /** Hits the boss takes, one every tick and round again; what each does to it is recorded too. */
    val strikes: List<Strike> = emptyList(),
    val strikeDamage: Int = 0,
    /** Ticks from the attack to the moment it lands. */
    val strikeDelay: Int = 1,
    /**
     * Above 0: every protection prayer changes this many ticks after each attack anim of the boss, and changes
     * back at his next anim ([prayAfterAnim] true: off at the anim, on after; false: on at the anim, off after).
     * Not with [protected].
     */
    val afterAnim: Int = 0,
    val prayAfterAnim: Boolean = true,
    /** Kinds of events, by how they begin, that aren't recorded: what is known to have changed. */
    val leftOut: List<String> = emptyList(),
)

/** One kind of hit on the boss: with [spell] (its object's name), or without a player behind it, as poison is. */
internal class Strike(val name: String, val type: HitType, val spell: String? = null, val byPlayer: Boolean = true)

/**
 * Records what a player notices of a boss that attacks them: animations, shouts, projectiles, effects, every
 * hit with its type and delay, levels, energies, freezes, route, equipment, inventory, floor, bank and
 * messages, tick by tick; with [FightSeries.strikes] also what each kind of hit does to the boss. Not
 * recorded: how the game comes to it (no random numbers, no spec names).
 *
 * Both stay alive and unchanged: after every tick the player gets their hitpoints, levels, energies,
 * equipment and inventory back, and the boss its hitpoints, a little short of full so that healing shows.
 */
internal class BossFightLog(
    private val scope: GameTestScope,
    private val boss: Npc,
    private val world: WorldRepository,
    private val series: FightSeries,
    /** Tiles the player can keep away on. */
    private val away: List<CoordGrid>,
    /** What lies on the floor and in the bank, asked when the weapon has left the hand. */
    private val weaponAt: (Player) -> String = { "" },
    /** Sends the boss at the player again after [IDLE_TICKS] ticks without a hit; null: something else does. */
    private val engage: (() -> Unit)? = null,
) : CombatListener, AnimListener {
    val nextToTheBoss: Boolean
        get() = series.near

    private val player = scope.player
    val lines = ArrayList<String>()
    val table = BossFightTable(series.name, series.leftOut)
    private val errors = ArrayList<Throwable>()
    private var tick = 0
    private var lastHit = 0
    private val hits = ArrayList<Hit>()
    private var state = emptyMap<String, String>()
    private var frozenUntil = 0
    private var animAt = -1

    /**
     * The list projectiles are sent to. In a test world it isn't shared, so it can't be injected: a second
     * one would stay empty. Nothing else reads or empties it there.
     */
    private val zones: ZoneUpdateMap by lazy {
        val field = WorldRepository::class.java.getDeclaredField("zoneUpdates")
        field.isAccessible = true
        field.get(world) as ZoneUpdateMap
    }

    private val worn: Map<Int, InvObj> by lazy {
        series.worn.entries.associate { (pos, name) ->
            val charge = if (pos == Wearpos.RightHand) series.charge else 0
            pos.slot to InvObj(objNamed(name), vars = charge)
        }
    }

    fun record(): BossFightLog {
        val oldCombat = CombatHooks.listener
        val oldAnims = AnimHooks.listener
        val oldInfo = boss.infoProtocol
        val watching = StrictProblems.installed
        check(StrictProblems.install()) { "script errors can't be noticed" }
        val problems = StrictProblems.lines.size
        prepare()
        CombatHooks.listener = this
        AnimHooks.listener = this
        boss.infoProtocol =
            object : NpcInfoProtocol by oldInfo {
                override fun setSay(text: String) {
                    heard(text)
                    oldInfo.setSay(text)
                }
            }
        try {
            while (table.attacks < series.attacks && tick < series.attacks * TICKS_PER_ATTACK) step()
        } finally {
            CombatHooks.listener = oldCombat
            AnimHooks.listener = oldAnims
            boss.infoProtocol = oldInfo
            if (!watching) StrictProblems.uninstall()
        }
        // The game logs a script's error and goes on.
        val broken = StrictProblems.lines.drop(problems).filter { it.startsWith("SCRIPT_ERROR") }
        if (broken.isNotEmpty()) throw AssertionError("${series.name}: ${broken.size} script errors, first ${broken.first()}")
        errors.firstOrNull()?.let { throw AssertionError("the recording of ${series.name} failed: $it", it) }
        table.ticks = tick
        return this
    }

    private fun prepare() {
        player.setFeature(Feature.InfiniteRun, false)
        player.setFeature(Feature.InfiniteHealth, false)
        with(scope) { for ((stat, level) in series.levels.levels + (stats.agility to AGILITY)) player.setBaseLevel(stat, level) }
        repeat(series.start) { scope.random.nextBoolean }
        zones.clear()
        restore(levels = true)
        place()
        state = seen()
    }

    private fun step() {
        if (series.fightsBack && player.interaction == null) with(scope) { player.opNpc2(boss) }
        if (series.strikes.isNotEmpty()) strike(series.strikes[tick % series.strikes.size])
        scope.advance()
        tick++
        if (series.afterAnim > 0 && animAt >= 0 && tick - animAt == series.afterAnim) pray(series.prayAfterAnim)
        projectiles()
        for (message in scope.client.filterIsInstance<MessageGame>()) {
            line("message ${message.message}")
            table.add("message: ${message.message}")
        }
        changes()
        if (hits.isNotEmpty()) {
            table.attack(hits, tick - lastHit)
            lastHit = tick
            hits.clear()
        }
        restore(levels = series.restoreLevels)
        place()
        if (engage != null && tick - lastHit > IDLE_TICKS && (tick - lastHit) % IDLE_TICKS == 1) engage.invoke()
        state = seen()
    }

    /** What gets through is known at once: the game changes a hit when the attack is made. */
    private fun strike(strike: Strike) {
        val modifier = FightWorld.modifier
        val hit =
            if (strike.byPlayer) {
                val spell = strike.spell?.let(::objNamed)
                boss.queueHit(player, series.strikeDelay, strike.type, series.strikeDamage, modifier, sourceSecondary = spell)
            } else {
                boss.queueHit(series.strikeDelay, strike.type, series.strikeDamage, modifier)
            }
        val form = boss.visType.internalName
        line("${strike.name} on $form: ${hit.damage} of ${series.strikeDamage}")
        table.add("${strike.name} on $form: ${hit.damage} of ${series.strikeDamage}")
    }

    /* What happens during a tick, in order */

    override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) = noted {
        if (target !== player || !hit.isFromNpc) return@noted
        line("hit ${hit.type} ${hit.damage} delay $delay")
        hits += hit
    }

    override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = noted {
        if (source === boss) table.accuracy(style, success)
    }

    override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = noted {
        if (source === boss) table.maxHits.getOrPut(style) { sortedSetOf() } += max
    }

    override fun attackDelay(player: Player, cycles: Int) = Unit

    override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit

    override fun seq(entity: PathingEntity, seq: SeqType) = noted {
        if (entity !== boss) return@noted
        line("anim ${seq.internalName} delay ${entity.pendingSequence.delay}")
        table.add("anim: ${seq.internalName}")
        if (series.afterAnim > 0) {
            animAt = tick + 1
            pray(!series.prayAfterAnim)
        }
    }

    /** Every protection prayer on or off, as the player clicks them. */
    private fun pray(on: Boolean) =
        with(scope) {
            for (prayer in listOf(varbits.protect_from_melee, varbits.protect_from_missiles, varbits.protect_from_magic)) {
                player.setVarBit(prayer, if (on) 1 else 0)
            }
            line("protection prayers ${if (on) "on" else "off"}")
        }

    override fun spotanim(entity: PathingEntity, spot: Int) = noted {
        if (entity !== boss && entity !== player) return@noted
        val shown = EntitySpotanim(entity.pendingSpotanims.getLong(entity.pendingSpotanims.size - 1))
        val on = if (entity === boss) "boss" else "player"
        line("effect $spot on $on delay ${shown.delay} height ${shown.height} slot ${shown.slot}")
        table.add("effect on $on: $spot")
    }

    private fun heard(text: String) = noted {
        line("shout $text")
        table.add("shout: $text")
    }

    private fun projectiles() {
        val sent = ArrayList<String>()
        for (zone in zones.updatedZones.values) {
            for (update in zone) {
                if (update !is MapProjAnimV2) continue
                // Every field: its look, heights, times, angle, and from where to where.
                sent += "projectile $update"
                table.add("projectile: ${update.id}")
            }
        }
        zones.clear()
        for (projectile in sent.sorted()) line(projectile)
    }

    /* How the player and the boss stand at the end of it */

    private fun seen(): Map<String, String> {
        val now = scope.mapClock.cycle
        val shown = LinkedHashMap<String, String>()
        shown["boss at"] = boss.coords.text()
        shown["boss form"] = boss.visType.internalName.orEmpty()
        shown["boss hitpoints"] = boss.hitpoints.toString()
        shown["player at"] = player.coords.text()
        shown["hitpoints"] = player.hitpoints.toString()
        for ((name, stat) in LEVELS) shown[name] = level(stat).toString()
        shown["run energy"] = player.runEnergy.toString()
        shown["special energy"] = player.vars[varps.sa_energy].toString()
        shown["frozen for"] = (player.frozenUntil - now).coerceAtLeast(0).toString()
        shown["can't be frozen for"] = (player.freezeImmuneUntil - now).coerceAtLeast(0).toString()
        shown["worn"] = player.worn.objs.text()
        shown["inventory"] = player.inv.objs.text()
        shown["route"] = player.routeDestination.toList().joinToString(" ") { it.text() }
        shown["busy with"] = player.interaction?.let { it::class.simpleName }.orEmpty()
        return shown
    }

    private fun changes() {
        val now = seen()
        for ((what, value) in now) {
            val before = state[what]
            if (value == before) continue
            // Counting down by itself.
            if (what in COUNTDOWNS && before != null && value.toInt() == before.toInt() - 1) continue
            line("$what: $before -> $value")
        }
        for (name in LEVELS.keys) {
            val lost = state.getValue(name).toInt() - now.getValue(name).toInt()
            if (lost > 0) table.add("levels drained: $name", lost)
        }
        val healed = now.getValue("boss hitpoints").toInt() - state.getValue("boss hitpoints").toInt()
        if (healed > 0) table.add("boss healed")
        val tired = state.getValue("run energy").toInt() - now.getValue("run energy").toInt()
        if (tired > 0) table.add("run energy lost")
        if (now["run energy"] == "0" && state["run energy"] != "0") table.add("run energy to 0")
        if (now["special energy"] == "0" && state["special energy"] != "0") table.add("special energy to 0")
        if (player.frozenUntil > frozenUntil && player.frozenUntil > scope.mapClock.cycle) {
            frozenUntil = player.frozenUntil
            table.add("frozen")
            table.add("ticks frozen in all", player.frozenUntil - scope.mapClock.cycle)
        }
        val hand = Wearpos.RightHand.slot
        if (player.worn[hand] == null && worn[hand] != null) {
            line("the weapon is out of the hand ${weaponAt(player)}")
            table.add("weapon out of the hand")
        }
    }

    private fun restore(levels: Boolean) =
        with(scope) {
            boss.hitpoints = boss.baseHitpointsLvl - SHORT_OF_FULL
            player.setCurrentLevel(stats.hitpoints, series.levels.hitpoints)
            if (levels) for ((stat, level) in series.levels.levels + (stats.agility to AGILITY)) player.setCurrentLevel(stat, level)
            player.runEnergy = FULL_RUN_ENERGY
            player.setVarp(varps.sa_energy, FULL_SPECIAL_ENERGY)
            for (slot in 0 until player.worn.size) player.worn[slot] = worn[slot]
            for (slot in 0 until player.inv.size) {
                player.inv[slot] = if (series.fullInventory) InvObj(objNamed("shark")) else null
            }
            if (series.protected) {
                for (prayer in listOf(varbits.protect_from_melee, varbits.protect_from_missiles, varbits.protect_from_magic)) {
                    player.setVarBit(prayer, 1)
                }
            }
        }

    /** Next to the boss, or away from it; the player is only moved when they aren't. */
    private fun place() {
        val distance = distance(player.coords)
        val switched = series.switchEvery > 0 && tick / series.switchEvery % 2 == 1
        val to =
            when {
                series.near != switched -> if (distance == 1) return else boss.coords.translate(-1, 0)
                distance >= AWAY -> return
                else -> away.maxBy(::distance)
            }
        with(scope) { player.telejump(to) }
    }

    private fun distance(from: CoordGrid): Int {
        val size = boss.visType.size
        val dx = maxOf(boss.coords.x - from.x, from.x - (boss.coords.x + size - 1), 0)
        val dz = maxOf(boss.coords.z - from.z, from.z - (boss.coords.z + size - 1), 0)
        return maxOf(dx, dz)
    }

    private fun objNamed(name: String) = checkNotNull(scope.objTypes.values.firstOrNull { it.internalName == name }) { "no item $name" }

    private fun level(stat: org.rsmod.game.type.stat.StatType): Int = with(scope) { player.statMap.current(stat) }

    private fun line(text: String) {
        if (series.leftOut.any(text::startsWith)) return
        lines += "$tick $text"
    }

    /** The game swallows what a listener throws: kept, so that the recording fails instead of missing a line. */
    private fun noted(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            errors += e
        }
    }

    companion object {
        const val IDLE_TICKS = 12
        private const val TICKS_PER_ATTACK = 12
        private const val AWAY = 5
        private const val SHORT_OF_FULL = 30
        private const val AGILITY = 60
        private const val FULL_RUN_ENERGY = 10_000
        private const val FULL_SPECIAL_ENERGY = 1_000
        private val COUNTDOWNS = setOf("frozen for", "can't be frozen for")

        private val LEVELS by lazy {
            linkedMapOf(
                "attack" to stats.attack,
                "strength" to stats.strength,
                "defence" to stats.defence,
                "ranged" to stats.ranged,
                "magic" to stats.magic,
                "prayer" to stats.prayer,
                "agility" to stats.agility,
            )
        }

        @OptIn(org.rsmod.annotations.InternalApi::class)
        private fun org.rsmod.game.stat.PlayerStatMap.current(stat: org.rsmod.game.type.stat.StatType): Int =
            getCurrentLevel(stat).toInt()

        private fun CoordGrid.text() = "$x,$z,$level"

        private fun Array<InvObj?>.text(): String =
            withIndex().filter { it.value != null }.joinToString(" ") { (slot, obj) -> "$slot:${obj!!.id}x${obj.count}" }
    }
}

/** A recorded stretch in numbers. An attack is a tick in which the boss sent hits; its kind is their types. */
internal class BossFightTable(private val series: String, private val leftOut: List<String> = emptyList()) {
    var ticks = 0
    var attacks = 0
        private set

    val maxHits = TreeMap<String, java.util.SortedSet<Int>>()
    private val kinds = TreeMap<String, Kind>()
    private val rolls = TreeMap<String, IntArray>()
    private val counts = TreeMap<String, Int>()
    private val gaps = TreeMap<Int, Int>()

    private class Kind {
        val damage = ArrayList<Int>()
    }

    fun attack(hits: List<Hit>, gap: Int) {
        attacks++
        kinds.getOrPut(hits.joinToString("+") { it.type.toString() }) { Kind() }.damage += hits.sumOf { it.damage }
        if (attacks > 1) gaps.merge(gap, 1, Int::plus)
    }

    fun accuracy(style: String, success: Boolean) {
        rolls.getOrPut(style) { IntArray(2) }[if (success) 0 else 1]++
    }

    fun add(what: String, times: Int = 1) {
        if (leftOut.any(what::startsWith)) return
        counts.merge(what, times, Int::plus)
    }

    /** The damage of every attack of this [kind] ("Melee", "Ranged+Magic"). */
    fun damage(kind: String): List<Int> = kinds[kind]?.damage.orEmpty()

    fun ticksBetweenAttacks(): Set<Int> = gaps.keys

    fun count(prefix: String): Int = counts.filterKeys { it.startsWith(prefix) }.values.sum()

    fun print(): List<String> = buildList {
        add("$series: $attacks attacks in $ticks ticks, ${number(attacks * 100.0, ticks)} per 100 ticks")
        for ((kind, it) in kinds) {
            val hurt = it.damage.count { damage -> damage > 0 }
            add(
                "  $kind: ${it.damage.size} (${number(it.damage.size * 100.0, attacks)}%), " +
                    "damage in ${number(hurt * 100.0, it.damage.size)}%, " +
                    "average ${number(it.damage.sum().toDouble(), it.damage.size)}, highest ${it.damage.max()}"
            )
        }
        for ((style, it) in rolls) add("  $style accuracy rolls: ${it[0]} landed, ${it[1]} missed")
        for ((style, it) in maxHits) add("  $style max hit: ${it.joinToString(", ")}")
        add("  ticks between attacks: ${gaps.entries.joinToString(", ") { (gap, times) -> "$gap ($times)" }}")
        for ((what, times) in counts) add("  $what: $times")
    }

    private fun number(sum: Double, of: Int): String = String.format(Locale.ROOT, "%.2f", if (of == 0) 0.0 else sum / of)
}

/** Compares recorded fights with the ones kept in `src/integration/resources/boss-baseline/<boss>.txt`. */
internal object BossBaseline {
    private const val BLOCK = 200
    private const val SHOWN = 200

    /**
     * Fails if the [fights] differ from the kept recording in anything at all, or if none is kept. Both the
     * text to keep and the whole log (gzip, base64) are printed, so that a difference can be looked up.
     */
    fun check(boss: String, fights: List<BossFightLog>) {
        val text = text(boss, fights)
        println("BOSS-BASELINE-BEGIN $boss")
        text.forEach(::println)
        println("BOSS-BASELINE-END $boss")
        println("BOSS-LOG-BEGIN $boss")
        packed(fights.flatMap { listOf("== ${it.table.print().first()}") + it.lines }).forEach(::println)
        println("BOSS-LOG-END $boss")
        val kept = BossBaseline::class.java.classLoader.getResourceAsStream("boss-baseline/$boss.txt")
        if (kept == null) throw AssertionError("no recording is kept for $boss (boss-baseline/$boss.txt)")
        val expected = kept.bufferedReader().use { it.readLines() }
        if (expected == text) return
        val at = (0 until maxOf(expected.size, text.size)).first { expected.getOrNull(it) != text.getOrNull(it) }
        throw AssertionError(
            "$boss no longer fights as recorded. First difference, line ${at + 1}:\n" +
                "  recorded: ${expected.getOrNull(at)}\n  now:      ${text.getOrNull(at)}"
        )
    }

    /** The numbers, the first events of the first fight, and a checksum for every [BLOCK] events of each. */
    fun text(boss: String, fights: List<BossFightLog>): List<String> = buildList {
        add("# $boss: recorded by BossBaselineTest. Any difference is a change the player can notice.")
        for (fight in fights) addAll(fight.table.print())
        for (fight in fights) {
            add("checksums of ${fight.table.print().first()}, ${fight.lines.size} events")
            fight.lines.chunked(BLOCK).forEachIndexed { i, block -> add("  from event ${i * BLOCK}: ${checksum(block)}") }
        }
        add("first events")
        for (line in fights.first().lines.take(SHOWN)) add("  $line")
    }

    private fun checksum(lines: List<String>): String =
        MessageDigest.getInstance("SHA-256")
            .digest(lines.joinToString("\n").toByteArray())
            .take(8)
            .joinToString("") { "%02x".format(it) }

    private fun packed(lines: List<String>): List<String> {
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(lines.joinToString("\n").toByteArray()) }
        return Base64.getEncoder().encodeToString(bytes.toByteArray()).chunked(160)
    }
}
