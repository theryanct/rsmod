package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.config.refs.hitmark_groups
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.area.AreaBlocks
import org.rsmod.api.player.disablePrayers
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.output.runClientScript
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.player.ui.ifCloseSub
import org.rsmod.api.player.ui.ifOpenFullOverlay
import org.rsmod.api.player.ui.ifSetEvents
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecEffect
import org.rsmod.events.EventBus
import org.rsmod.events.UnboundEvent
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.HitType
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.TypeListMap
import org.rsmod.game.type.comp.UnpackedComponentType
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.interf.UnpackedInterfaceType
import org.rsmod.game.type.spot.SpotanimType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/** A [BossMoves.EFFECTS] effect of a special, started on [npc]'s attack at [target] (BossSpecAttacks passes it on). */
public data class BossMoveEvent(val npc: Npc, val target: Player, val effect: SpecEffect) : UnboundEvent

/**
 * The multi-tick specials (see SCHEMA.md, "specials"): each runs over several ticks from the attack that starts it, on
 * the world's queue, and ends with the fight (his arena's reset or his respawn). Built for Vardorvis (Wiki "Vardorvis",
 * "Vardorvis/Strategies"), with every number a param:
 * - `dash_strikes`: he darts beside the player [count by hitpoints] times, a tick apart; each dart cracks the tile the
 *   player stands on, which strikes whoever is on it `land_ticks` later.
 * - `sweeping_hazards`: npcs (axes) appear at some of the given `paths` and, after `windup_ticks`, sweep across the
 *   arena, striking each player they pass once, with a bleed after it.
 * - `gaze`: an npc (his head) rises near the arena's middle and fires a projectile; unless the player prays against
 *   its style it drains prayer and turns protection prayers off for a while.
 * - `qte`: the player is held and must click every model of an overlay within `window_ticks`, or is hurt.
 */
public class BossMovesScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val players: PlayerList,
    private val world: WorldRepository,
    private val collision: CollisionFlagMap,
    private val queues: WorldQueueList,
    private val clock: MapClock,
    private val types: TypeListMap,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    private lateinit var events: EventBus

    /** Main npc name -> spec, for the bosses whose specials use a move. */
    private val specs = HashMap<String, BossSpec>()

    /** Each boss's fight; a reset or respawn starts a new one, and whatever the old one still had queued does nothing. */
    private val fights = IdentityHashMap<Npc, Fight>()

    private class Fight {
        val spawned = ArrayList<Npc>()
        var qtes = 0
    }

    /** Bleeds on players: until (clock), the last tick it hit, where the player stood. */
    private class Bleed(val damage: Int, val every: Int, val until: Int, var lastHit: Int, var at: CoordGrid)

    private val bleeds = IdentityHashMap<Player, Bleed>()

    /** Players whose protection prayers are off, until (clock). */
    private val prayerLocked = IdentityHashMap<Player, Int>()

    /** Open overlays: player -> (fight, the move's params, models left). */
    private class Qte(val fight: Fight, val npc: Npc, val p: Map<String, Any?>, val left: MutableSet<Int>)

    private val qtes = IdentityHashMap<Player, Qte>()

    override fun ScriptContext.startup() {
        events = eventBus
        for (spec in BossSpecLoader.loadAll()) {
            val moves = spec.specials.flatMap { it.effects }.filter { it.effect in EFFECTS }
            if (moves.isEmpty()) continue
            for (move in moves) check(spec, move)
            specs[spec.npc.main] = spec
            BossArenas.onReset(spec.key) { endFights(spec) }
            BossArenas.onSpawn(spec.key) { npc -> endFight(npc) }
            for (move in moves.filter { it.effect == "qte" }) registerQte(this, move.params)
        }
        if (specs.isEmpty()) return
        onEvent<BossMoveEvent> { start(npc, target, effect) }
        AreaBlocks.register(
            AreaBlocks.Block(owner = "boss_moves_gaze", teleport = false, prayer = true) { player ->
                (prayerLocked[player] ?: return@Block false) > clock.cycle
            }
        )
    }

    /** Names in the params that the cache must have; boot fails on a typo. */
    private fun check(spec: BossSpec, move: SpecEffect) {
        val p = move.params
        val problems = ArrayList<String>()
        for (k in listOf("npc")) (p[k] as? String)?.let { if (types.npcs.types.values.none { t -> t.internalName == it }) problems += "unknown npc '$it'" }
        for (k in listOf("anim", "windup_anim")) (p[k] as? String)?.let { if (types.seqs.types.values.none { t -> t.internalName == it }) problems += "unknown seq '$it'" }
        for (k in listOf("warn_spotanim", "strike_spotanim", "projectile", "rise_spotanim")) {
            (p[k] as? String)?.let { if (spot(it) == null) problems += "unknown spotanim '$it'" }
        }
        if (move.effect == "qte") {
            if (iface(p["interface"] as? String) == null) problems += "unknown interface '${p["interface"]}'"
            val most = (p["most"] as? Number)?.toInt() ?: 0
            for (n in 1..most) {
                if (component(p, n) == null) problems += "no component ${p["interface"]}:${p["model"]}$n"
                if (varbit(p, n) == null) problems += "no varbit ${p["varbit"]}$n"
            }
            for (k in listOf("setup_script", "fade_script")) (p[k] as? String)?.let { if (script(it) == null) problems += "unknown clientscript '$it'" }
        }
        if (problems.isNotEmpty()) throw BossSpecException("boss spec ${spec.key}: ${move.effect}: " + problems.joinToString("; "))
    }

    private fun start(npc: Npc, target: Player, effect: SpecEffect) {
        val spec = specs[npc.type.internalName ?: return] ?: return
        val fight = fights.getOrPut(npc) { Fight() }
        when (effect.effect) {
            "dash_strikes" -> dash(fight, npc, target, effect.params)
            "sweeping_hazards" -> sweep(spec, fight, npc, effect.params)
            "gaze" -> gaze(spec, fight, npc, target, effect.params)
            "qte" -> qte(fight, npc, target, effect.params)
        }
    }

    /** Runs [action] [ticks] from now, unless [npc]'s fight has ended or he is dead. */
    private fun later(fight: Fight, npc: Npc, ticks: Int, action: () -> Unit) {
        queues.add(ticks) { if (fights[npc] === fight && npc.isSlotAssigned && npc.hitpoints > 0) action() }
    }

    private fun endFight(npc: Npc) {
        val fight = fights.remove(npc) ?: return
        for (spawned in fight.spawned) if (spawned.isSlotAssigned) npcRepo.del(spawned, Int.MAX_VALUE)
        for ((player, qte) in qtes.entries.toList()) if (qte.fight === fight) finishQte(player, qte, hurt = false)
    }

    private fun endFights(spec: BossSpec) {
        val names = setOf(spec.npc.main) + spec.npc.variants
        for (npc in fights.keys.toList()) if (npc.type.internalName in names) endFight(npc)
    }

    /* dash_strikes */

    private fun dash(fight: Fight, npc: Npc, target: Player, p: Map<String, Any?>) {
        val darts = byHitpoints(p["count_by_hp"], npc.hitpoints)
        val first = (p["first_ticks"] as? Number)?.toInt() ?: 1
        val land = (p["land_ticks"] as? Number)?.toInt() ?: 3
        for (i in 0 until darts) {
            later(fight, npc, first + i) {
                if (!target.isSlotAssigned || target.coords.level != npc.coords.level) return@later
                beside(npc, target)?.let {
                    PathingEntityCommon.teleport(npc, collision, it)
                    // A teleport ends his interaction: he goes on fighting the player (CI 51195808248: he stopped).
                    npc.opPlayer2(target, aiInteractions)
                }
                (p["anim"] as? String)?.let { name -> types.seqs.types.values.firstOrNull { it.internalName == name } }?.let { npc.anim(it) }
                npc.facePlayer(target)
                val crack = target.coords
                spot(p["warn_spotanim"] as? String)?.let { world.spotanimMap(it, crack) }
                later(fight, npc, land) {
                    spot(p["strike_spotanim"] as? String)?.let { world.spotanimMap(it, crack) }
                    strikeTiles(npc, setOf(crack), p)
                }
            }
        }
    }

    /** A tile beside [target] that [npc] fits on, south-west corner (the Wiki: he darts around the player). */
    private fun beside(npc: Npc, target: Player): CoordGrid? {
        val size = npc.visType.size
        val sides = buildList { for (o in -size..1) { add(o to 1); add(o to -size); add(1 to o); add(-size to o) } }.distinct().toMutableList()
        while (sides.isNotEmpty()) {
            val (dx, dz) = sides.removeAt(random.of(sides.size))
            val sw = target.coords.translate(dx, dz)
            if (sw != npc.coords && fits(npc, sw)) return sw
        }
        return null
    }

    private fun fits(npc: Npc, sw: CoordGrid): Boolean {
        val size = npc.visType.size
        for (x in 0 until size) {
            for (z in 0 until size) {
                val t = sw.translate(x, z)
                val underHim = t.x in npc.coords.x until npc.coords.x + size && t.z in npc.coords.z until npc.coords.z + size
                if (!underHim && (collision[t.x, t.z, t.level] and BLOCKED) != 0) return false
            }
        }
        return true
    }

    /** Whoever stands on one of [tiles]: 0..`max_hit`, through prayer unless the params give `prayer_blocks`. */
    private fun strikeTiles(npc: Npc, tiles: Set<CoordGrid>, p: Map<String, Any?>) {
        val max = (p["max_hit"] as? Number)?.toInt() ?: 0
        for (player in players) {
            if (player.coords !in tiles) continue
            player.queueHit(npc, 1, HitType.Typeless, random.of(0..max))
        }
    }

    /* sweeping_hazards */

    private fun sweep(spec: BossSpec, fight: Fight, npc: Npc, p: Map<String, Any?>) {
        val centre = spec.arena.spawn?.let { CoordGrid(it.x, it.z, it.level) } ?: npc.spawnCoords
        val extra = (p["extra_percent"] as? Number)?.toInt() ?: 0
        var count = byHitpoints(p["count_by_hp"], npc.hitpoints)
        val extraBelow = (p["extra_below"] as? Number)?.toInt() ?: Int.MAX_VALUE
        val extraAbove = (p["extra_above"] as? Number)?.toInt() ?: 0
        if (npc.hitpoints in extraAbove until extraBelow && extra > 0 && random.of(1, 100) <= extra) count++
        val pool = (p["paths"] as List<*>).map { path -> (path as List<*>).map { (it as Number).toInt() } }.toMutableList()
        val chosen = List(minOf(count, pool.size)) { pool.removeAt(random.of(pool.size)) }
        val type = types.npcs.types.values.first { it.internalName == p["npc"] }
        val size = (p["size"] as? Number)?.toInt() ?: type.size
        val windup = (p["windup_ticks"] as? Number)?.toInt() ?: 4
        val steps = (p["steps"] as List<*>).map { (it as Number).toInt() }
        val windupAnim = (p["windup_anim"] as? String)?.let { name -> types.seqs.types.values.firstOrNull { it.internalName == name } }
        val anim = (p["anim"] as? String)?.let { name -> types.seqs.types.values.firstOrNull { it.internalName == name } }
        for ((dx, dz, hx, hz) in chosen) {
            val axe = Npc(type, centre.translate(dx, dz))
            npcRepo.add(axe, windup + steps.size + 2)
            fight.spawned += axe
            windupAnim?.let { axe.anim(it) }
            val struck = HashSet<Player>()
            var from = axe.coords
            for ((i, step) in steps.withIndex()) {
                val legFrom = from
                val legTo = from.translate(hx * step, hz * step)
                later(fight, npc, windup + i) {
                    if (!axe.isSlotAssigned) return@later
                    PathingEntityCommon.teleport(axe, collision, legTo)
                    anim?.let { axe.anim(it) }
                    val x1 = minOf(legFrom.x, legTo.x)
                    val z1 = minOf(legFrom.z, legTo.z)
                    val x2 = maxOf(legFrom.x, legTo.x) + size - 1
                    val z2 = maxOf(legFrom.z, legTo.z) + size - 1
                    for (player in players) {
                        val c = player.coords
                        if (c.level != axe.coords.level || c.x !in x1..x2 || c.z !in z1..z2 || !struck.add(player)) continue
                        axeHit(npc, player, p)
                    }
                }
                from = legTo
            }
        }
    }

    private fun axeHit(npc: Npc, player: Player, p: Map<String, Any?>) {
        val max = (p["max_hit"] as? Number)?.toInt() ?: 0
        val share = (p["prayer_blocks"] as? Number)?.toInt()
        val modifier = share?.let { PartialPrayerHitModifier(it) } ?: SpecialStandardHitModifier
        player.queueHit(npc, 1, HitType.Melee, random.of(0..max), modifier = modifier)
        val bleed = p["bleed"] as? Map<*, *> ?: return
        val damage = (bleed["damage"] as Number).toInt()
        val every = (bleed["every"] as Number).toInt()
        val ticks = (bleed["ticks"] as Number).toInt()
        val now = clock.cycle
        val fresh = !bleeds.containsKey(player)
        bleeds[player] = Bleed(damage, every, now + ticks, now, player.coords)
        if (fresh) queues.add(1) { bleedTick(player) }
    }

    /**
     * Each tick of a bleed: it hits every `every` ticks, and every tick the player has moved (Wiki: "3 damage every 3
     * ticks, or every tick if moving, for 14 ticks"; it doesn't end with a teleport). Prayer doesn't touch it.
     */
    private fun bleedTick(player: Player) {
        val bleed = bleeds[player] ?: return
        val now = clock.cycle
        if (!player.isSlotAssigned || now > bleed.until) {
            bleeds.remove(player)
            return
        }
        val moved = player.coords != bleed.at
        bleed.at = player.coords
        if (moved || now - bleed.lastHit >= bleed.every) {
            bleed.lastHit = now
            player.queueHit(1, HitType.Typeless, bleed.damage, hitmark = hitmark_groups.bleed)
        }
        queues.add(1) { bleedTick(player) }
    }

    /* gaze */

    private fun gaze(spec: BossSpec, fight: Fight, npc: Npc, target: Player, p: Map<String, Any?>) {
        val centre = spec.arena.spawn?.let { CoordGrid(it.x, it.z, it.level) } ?: npc.spawnCoords
        val spread = (p["spread"] as? Number)?.toInt() ?: 3
        val size = npc.visType.size
        val tiles =
            buildList {
                for (dx in -spread..spread) for (dz in -spread..spread) {
                    val t = centre.translate(dx, dz)
                    val nearHim = t.x in npc.coords.x - 1..npc.coords.x + size && t.z in npc.coords.z - 1..npc.coords.z + size
                    if (!nearHim) add(t)
                }
            }
        val at = if (tiles.isEmpty()) centre else tiles[random.of(tiles.size)]
        val type = types.npcs.types.values.first { it.internalName == p["npc"] }
        val flight = (p["flight_ticks"] as? Number)?.toInt() ?: 3
        val head = Npc(type, at)
        npcRepo.add(head, flight + 3)
        fight.spawned += head
        head.facePlayer(target)
        (p["message"] as? String)?.let { target.mes(it) }
        spot(p["projectile"] as? String)?.let { world.projAnim(head, target, it, projanims.magic_spell) }
        val style = BossAttackRules.styleType(p["style"] as? String ?: "ranged") ?: HitType.Ranged
        later(fight, npc, flight) {
            if (!target.isSlotAssigned || prayed(style, target)) return@later
            val drain = (p["prayer_drain"] as? Number)?.toInt() ?: 0
            if (drain > 0) target.statSub(stats.prayer, drain, 0)
            protectionOff(target)
            prayerLocked[target] = clock.cycle + ((p["lock_ticks"] as? Number)?.toInt() ?: 0)
            (p["locked_message"] as? String)?.let { target.mes(it) }
        }
    }

    /** Turns [player]'s protection prayers off (the others stay on). */
    private fun protectionOff(player: Player) {
        for (prayer in listOf(varbits.protect_from_melee, varbits.protect_from_missiles, varbits.protect_from_magic)) {
            if (player.vars[prayer] != 0) VarPlayerIntMapSetter.set(player, prayer, 0)
        }
        if (player.vars[varbits.enabled_prayers] == 0) player.disablePrayers() else player.appearance.overheadIcon = null
    }

    /* qte */

    private fun registerQte(context: ScriptContext, p: Map<String, Any?>) {
        val most = (p["most"] as Number).toInt()
        for (n in 1..most) {
            val component = checkNotNull(component(p, n))
            context.onIfOverlayButton(component) { click(player, n) }
        }
    }

    private fun qte(fight: Fight, npc: Npc, target: Player, p: Map<String, Any?>) {
        if (target in qtes) return
        val fewest = (p["fewest"] as Number).toInt()
        val most = (p["most"] as Number).toInt()
        val count = minOf(most, fewest + fight.qtes)
        fight.qtes++
        val window = (p["window_ticks"] as? Number)?.toInt() ?: 5
        target.abortRoute()
        target.clearInteraction()
        target.freeze(window + 1, source = npc, immunityTicks = 0)
        (p["message"] as? String)?.let { target.mes(it) }
        for (n in 1..count) VarPlayerIntMapSetter.set(target, checkNotNull(varbit(p, n)), 1)
        val iface = checkNotNull(iface(p["interface"] as String))
        target.ifOpenFullOverlay(iface, events)
        for (n in 1..count) target.ifSetEvents(checkNotNull(component(p, n)), -1..-1, IfEvent.Op1)
        (p["setup_script"] as? String)?.let { script(it) }?.let { target.runClientScript(it, count) }
        val qte = Qte(fight, npc, p, (1..count).toMutableSet())
        qtes[target] = qte
        BossAttackLimits.limit(npc, emptySet())
        queues.add(window) { if (qtes[target] === qte) finishQte(target, qte, hurt = true) }
    }

    private fun click(player: Player, n: Int) {
        val qte = qtes[player] ?: return
        if (!qte.left.remove(n)) return
        VarPlayerIntMapSetter.set(player, checkNotNull(varbit(qte.p, n)), 0)
        if (qte.left.isEmpty()) finishQte(player, qte, hurt = true)
    }

    private fun finishQte(player: Player, qte: Qte, hurt: Boolean) {
        qtes.remove(player)
        BossAttackLimits.limit(qte.npc, null)
        val most = (qte.p["most"] as Number).toInt()
        for (n in 1..most) varbit(qte.p, n)?.let { if (player.vars[it] != 0) VarPlayerIntMapSetter.set(player, it, 0) }
        (qte.p["fade_script"] as? String)?.let { script(it) }?.let { player.runClientScript(it) }
        val iface = iface(qte.p["interface"] as String)
        if (iface != null) queues.add(1) { if (player.isSlotAssigned) player.ifCloseSub(iface, events) }
        if (!hurt || !player.isSlotAssigned) return
        if (qte.left.isEmpty()) {
            (qte.p["escape_message"] as? String)?.let { player.mes(it) }
        } else {
            (qte.p["fail_message"] as? String)?.let { player.mes(it) }
            player.queueHit(1, HitType.Typeless, (qte.p["damage"] as Number).toInt())
        }
    }

    /* Lookups */

    private fun spot(name: String?): SpotanimType? = name?.let { n -> types.spotanims.types.values.firstOrNull { it.internalName == n } }

    private fun iface(name: String?): UnpackedInterfaceType? = name?.let { n -> types.interfaces.types.values.firstOrNull { it.internalName == n } }

    private fun component(p: Map<String, Any?>, n: Int): UnpackedComponentType? {
        val name = "${p["interface"]}:${p["model"]}$n"
        return types.components.types.values.firstOrNull { it.internalName == name }
    }

    private fun varbit(p: Map<String, Any?>, n: Int): VarBitType? {
        val name = "${p["varbit"]}$n"
        return types.varbits.types.values.firstOrNull { it.internalName == name }
    }

    private fun script(name: String): Int? =
        types.clientscripts.types.values.firstOrNull { it.internalName == name || it.internalName == "[clientscript,$name]" }?.id

    public companion object {
        /** The effects this script runs (BossSpecAttacks passes them on as [BossMoveEvent]s). */
        public val EFFECTS: Set<String> = setOf("dash_strikes", "sweeping_hazards", "gaze", "qte")

        /** Tiles a dart can't land on (the fork's mask: scenery, walls, npcs and players). */
        private const val BLOCKED: Int =
            CollisionFlag.LOC or CollisionFlag.BLOCK_WALK or CollisionFlag.GROUND_DECOR or CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS

        /**
         * `count_by_hp = [[above, count], ..]`, highest first: the count of the first entry his hitpoints are above
         * (Vardorvis's axes: `[[690, 1], [230, 2], [0, 3]]`).
         */
        public fun byHitpoints(table: Any?, hitpoints: Int): Int {
            val rows = (table as? List<*>).orEmpty().map { row -> (row as List<*>).map { (it as Number).toInt() } }
            return rows.firstOrNull { hitpoints > it[0] }?.get(1) ?: rows.lastOrNull()?.get(1) ?: 1
        }
    }
}
