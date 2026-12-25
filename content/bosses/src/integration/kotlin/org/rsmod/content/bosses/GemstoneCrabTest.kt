@file:OptIn(InternalApi::class)

package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import java.io.File
import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.gemstonecrab.GEMSTONE_CRAB
import org.rsmod.content.bosses.gemstonecrab.GemstoneCrabScript
import org.rsmod.content.bosses.gemstonecrab.GemstoneCrabState
import org.rsmod.content.bosses.gemstonecrab.Quadrant
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.toolkit.BossTopDamage
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Gemstone Crab (specs/gemstone_crab.toml, gemstonecrab/GemstoneCrab.kt; Wiki "Gemstone Crab"), and the two keys
 * added for him, `undying` and `[top_damage_reward]`: who uses them, what is refused, what they do and what happens
 * without them. His round on the empty test map: he comes up at his first nest, every blow leaves him full, his bar is
 * the time left, his attack hits only the quadrant he faces (never the centre tile), he burrows after his stay (gone
 * only once his animation is done), leaves his shell for the top 16, and comes up at another nest; the shell is mined
 * for three gems and goes after 150 ticks. Also: his nests are multi-combat (multiway.json), a shoved player lands on a
 * free tile, a logout loses the share (also in the middle of mining), his xp is 87.5%, and the caves lead to his nest.
 * The real map's nests and caves: quests GemstoneCrabNestRouteTest.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GemstoneCrabTest {
    class Deps
    @Inject
    constructor(val state: GemstoneCrabState, val top: BossTopDamage, val index: AreaIndex, val collision: CollisionFlagMap)

    @Test
    fun `his spec has undying and his top_damage_reward, and no other boss's has (BossSpecLoadTest)`() {
        val crab = BossSpecLoader.load(GEMSTONE_CRAB)
        check(crab.npc.undying) { "his spec lost undying" }
        val reward = checkNotNull(crab.topDamageReward) { "his spec lost top_damage_reward" }
        check(reward.count == 16 && reward.ticks == 150 && reward.remains == "gemstone_crab_remains") { "his reward: $reward" }
    }

    @Test
    fun `an undying or top_damage_reward that could never work is refused`() {
        val good = specText()
        BossSpecLoader.parseText("crab", good)
        val bad =
            listOf(
                "npc.undying: [drops] never drop" to good.replace("[arena]", "[drops]\ntable = \"x\"\n\n[arena]"),
                "npc.undying: death_ticks never happens" to good.replace("undying = true", "undying = true\ndeath_ticks = 4"),
                "top_damage_reward needs ticks" to good.replace("ticks = 150\n", ""),
                "top_damage_reward.count is from 1 to 64" to good.replace("count = 16", "count = 0"),
                "top_damage_reward.ticks is above 0" to good.replace("ticks = 150", "ticks = 0"),
            )
        for ((expected, text) in bad) {
            val message = runCatching { BossSpecLoader.parseText("crab", text) }.exceptionOrNull()
            check(message is BossSpecException && expected in message.message.orEmpty()) { "$expected: $message" }
        }
    }

    @Test
    fun GameTestState.`every blow leaves him full and counts for the player who dealt it`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val crab = comeUp(deps)
            player.placeAt(beside(crab, Quadrant.West))
            crab.queueHit(player, 1, HitType.Melee, 50)
            advance(ticks = 2)
            check(crab.hitpoints == crab.baseHitpointsLvl) { "a 50 left him at ${crab.hitpoints} of ${crab.baseHitpointsLvl}" }
            check(crab.isSlotAssigned && deps.state.crab === crab) { "he is gone after a blow" }
            check(deps.top.damage(crab, player) == 50) { "the player's damage counted ${deps.top.damage(crab, player)}" }
        }

    /** Independent of order: the engine's undying lives on each server's own hooks (BossToolkitHitHooks). */
    @Test
    fun GameTestState.`without undying a blow takes his hitpoints as any npc's`() =
        runInjectedGameTest(Deps::class, FightModule, *WITHOUT_ENGINE) { deps ->
            val crab = comeUp(deps)
            player.placeAt(beside(crab, Quadrant.West))
            crab.queueHit(player, 1, HitType.Melee, 50)
            advance(ticks = 2)
            check(crab.hitpoints == crab.baseHitpointsLvl - 50) { "without the engine: ${crab.hitpoints} of ${crab.baseHitpointsLvl}" }
        }

    @Test
    fun GameTestState.`his attack hits the quadrant he faces, not the centre tile or another side`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val crab = comeUp(deps)
            val spot = mapOf("faced" to beside(crab, Quadrant.North), "centre" to centre(crab), "other side" to beside(crab, Quadrant.South))
            for ((where, at) in spot) {
                player.placeAt(at)
                player.setCurrentLevel(stats.hitpoints, 99)
                val hits = hitsOnPlayer(crab) {
                    deps.state.facing = Quadrant.North
                    deps.state.attacks = 0
                    deps.state.ticks = 0
                    advance(ticks = SPEED)
                }
                val expected = if (where == "faced") 1 else 0
                check(hits == expected) { "$where ($at, he at ${crab.coords}): $hits of his attacks, expected $expected" }
            }
        }

    @Test
    fun GameTestState.`after his stay he burrows, leaves his shell to the top 16 and comes up at another nest`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val crab = comeUp(deps)
            val first = deps.state.nest
            player.placeAt(centre(crab))
            player.setBossAutoPrayer(false)
            deps.top.add(crab, player, 500)
            // The player and the first 15 others are the top 16; the 17th and 18th (others[15] and [16]) are left out.
            val others = (1..17).map { Player() }
            for ((i, other) in others.withIndex()) deps.top.add(crab, other, 100 - i)
            val heard = mutableListOf<String>()
            val anim = burrow(deps, crab, heard)
            check(deps.state.nest != first) { "he comes up at the nest he left, ${deps.state.nest}" }
            check(!under(crab, player.coords)) { "the player under him wasn't shoved out: at ${player.coords}" }
            check("The burrowing crab forces you out of its way." in heard) { "no shove message: $heard" }
            check(heard.any { "enough understanding of the crab to mine" in it }) { "no reward message: $heard" }
            val shell = checkNotNull(deps.state.shell) { "no shell" }
            check(shell.isSlotAssigned && shell.type.internalName == "gemstone_crab_remains") { "the shell: ${shell.type.internalName}" }
            check(shell.coords == crab.coords) { "the shell at ${shell.coords}, he was at ${crab.coords}" }
            check(deps.top.mayTake(shell, player)) { "the top player may not mine" }
            check(others.take(15).all { deps.top.mayTake(shell, it) }) { "one of the next 15 may not mine" }
            check(!deps.top.mayTake(shell, others[15])) { "the 17th (the first one past the top 16) may mine" }
            check(!deps.top.mayTake(shell, others.last())) { "the 18th may mine" }
            // "about 18 seconds (or 30 ticks) to burrow away ... and respawn", from the start of the burrow.
            val away = GemstoneCrabState.BURROW_TICKS + 1 - anim
            advance(ticks = away)
            val next = checkNotNull(deps.state.crab) { "he never came up again" }
            check(next.coords == GemstoneCrabState.NESTS[deps.state.nest].southWest) { "he came up at ${next.coords}" }
            advance(ticks = SHELL_TICKS + 1 - away)
            check(!shell.isSlotAssigned) { "the shell is still there ${SHELL_TICKS + 1} ticks on" }
        }

    @Test
    fun GameTestState.`a player shoved out by his burrow lands on a free tile when the one beside him is blocked`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val crab = comeUp(deps)
            // Under his west column; the tile just west of it is a rock.
            val under = crab.coords.translate(0, crab.size / 2)
            val rock = under.translate(-1, 0)
            deps.collision.add(rock.x, rock.z, rock.level, CollisionFlag.LOC)
            player.placeAt(under)
            player.setBossAutoPrayer(false)
            burrow(deps, crab)
            val at = player.coords
            check(!under(crab, at) && at != rock) { "shoved to $at (the rock at $rock, he at ${crab.coords})" }
            check(deps.collision[at.x, at.z, at.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK) == 0) { "shoved onto a blocked tile $at" }
            check(at.chebyshevDistance(rock) <= SHOVE_RADIUS) { "shoved $at, far from his side at $rock" }
        }

    @Test
    fun GameTestState.`a top player mines three gems with a pickaxe, and one outside the top is refused`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val crab = comeUp(deps)
            player.placeAt(beside(crab, Quadrant.West))
            givePickaxe()
            burrow(deps, crab)
            val shell = checkNotNull(deps.state.shell) { "no shell" }
            // He never hit this crab: refused.
            player.opNpc1(shell)
            val refused = ticks(MINE_WAIT)
            check(refused.any { "not great enough to mine its shell" in it }) { "no refusal: $refused" }
            check(gems() == 0) { "mined without a share" }
            // At the next nest he hits the crab: three gems from that shell, once.
            val next = comeUp(deps, again = true)
            player.placeAt(beside(next, Quadrant.West))
            deps.top.add(next, player, 1)
            burrow(deps, next)
            val shell2 = checkNotNull(deps.state.shell) { "no second shell" }
            check(shell2 !== shell && deps.top.mayTake(shell2, player)) { "the player may not mine the second shell" }
            player.opNpc1(shell2)
            advance(ticks = MINE_WAIT)
            check(gems() == 3) { "${gems()} gems from the shell: ${client.mapOf(MessageGame::message)}" }
            player.opNpc1(shell2)
            advance(ticks = MINE_WAIT)
            check(gems() == 3) { "mined twice: ${gems()} gems" }
        }

    @Test
    fun GameTestState.`a logout loses the share, also in the middle of mining, and gives no gems`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val crab = comeUp(deps)
            player.placeAt(beside(crab, Quadrant.West))
            givePickaxe()
            val other = registerPlayer(beside(crab, Quadrant.East))
            deps.top.add(crab, player, 10)
            deps.top.add(crab, other, 5)
            burrow(deps, crab)
            val shell = checkNotNull(deps.state.shell) { "no shell" }
            check(deps.top.mayTake(shell, other)) { "the other player has no share" }
            eventBus.publish(SessionStateEvent.Logout(other))
            check(!deps.top.mayTake(shell, other)) { "the share outlived the other player's logout" }
            // The player starts the swing, and logs out before the gems come.
            player.opNpc1(shell)
            advance(ticks = 2)
            eventBus.publish(SessionStateEvent.Logout(player))
            advance(ticks = MINE_WAIT)
            check(gems() == 0) { "${gems()} gems after a logout in the middle of mining" }
            check(!deps.top.mayTake(shell, player)) { "the share outlived the logout" }
            player.opNpc1(shell)
            advance(ticks = MINE_WAIT)
            check(gems() == 0) { "mined again after the logout: ${gems()} gems" }
        }

    /** multiway.json's "Gemstone Crab nest" boxes: his 5x5 and the cave's landing in each, and two players hurt him. */
    @Test
    fun GameTestState.`his nests are multi-combat on the live map, and two players both hurt him`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boxes = nestBoxes()
            check(boxes.size == GemstoneCrabState.NESTS.size) { "multiway.json has ${boxes.size} Gemstone Crab nests: $boxes" }
            for ((i, nest) in GemstoneCrabState.NESTS.withIndex()) {
                val box = boxes.firstOrNull { nest.southWest.x in it.first && nest.southWest.z in it.second }
                checkNotNull(box) { "nest $i (${nest.southWest}) is in no box: $boxes" }
                val corners = listOf(nest.southWest, nest.southWest.translate(SIZE - 1, SIZE - 1), nest.landing)
                check(corners.all { it.x in box.first && it.z in box.second }) { "nest $i: $corners not all in $box" }
            }
            val crab = comeUp(deps)
            // The live map's areas for this nest (the test map has none), as CorporealBeastFightTest.
            val box = boxes.first { crab.coords.x in it.first && crab.coords.z in it.second }
            val zones = HashSet<ZoneKey>()
            for (x in box.first step 8) for (z in box.second step 8) zones += ZoneKey.from(CoordGrid(x, z, crab.coords.level))
            for (zone in zones) deps.index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
            val other = registerPlayer(beside(crab, Quadrant.East))
            player.placeAt(beside(crab, Quadrant.West))
            for (fighter in listOf(player, other)) {
                for (stat in listOf(stats.attack, stats.strength, stats.hitpoints)) {
                    fighter.setBaseLevel(stat, 99)
                    fighter.setCurrentLevel(stat, 99)
                }
                fighter.setBossAutoPrayer(false)
            }
            var t = 0
            // The player's messages of every tick (the captured ones last a tick); the other's damage shows below.
            val heard = mutableListOf<String>()
            while (t++ < FIGHT_TICKS && (deps.top.damage(crab, player) == 0 || deps.top.damage(crab, other) == 0)) {
                for (fighter in listOf(player, other)) {
                    fighter.setCurrentLevel(stats.hitpoints, 99)
                    if (fighter.interaction == null) fighter.opNpc2(crab)
                }
                advance(ticks = 1)
                heard += client.mapOf(MessageGame::message)
            }
            check("Someone else is fighting that." !in heard) { "single combat at his nest: $heard" }
            check(deps.top.damage(crab, player) > 0 && deps.top.damage(crab, other) > 0) {
                "in $FIGHT_TICKS ticks: the player dealt ${deps.top.damage(crab, player)}, the other ${deps.top.damage(crab, other)}"
            }
        }

    @Test
    fun GameTestState.`his combat xp is 87_5 percent`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            // Wiki infobox xpbonus -12.5: npcs.toml bonus_xp, as the multiplier in thousandths.
            val type = npcTypes.values.first { it.internalName == GEMSTONE_CRAB }
            check(type.paramOrNull(params.npc_com_xp_multiplier) == XP_MULTIPLIER) {
                "his multiplier ${type.paramOrNull(params.npc_com_xp_multiplier)}, expected $XP_MULTIPLIER"
            }
        }

    @Test
    fun GameTestState.`each nest's cave leads beside the nest he is at, and after a burrow beside the next`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val crab = comeUp(deps)
            val caveType = locTypes.values.first { it.internalName == CAVE }
            for (nest in GemstoneCrabState.NESTS) for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(nest.cave.translate(dx, dz))
            val caves = GemstoneCrabState.NESTS.map { placeMapLoc(it.cave, caveType, LocShape.CentrepieceStraight) }
            fun crawl(cave: Int): CoordGrid {
                player.placeAt(GemstoneCrabState.NESTS[cave].cave.translate(0, -2))
                player.opLoc1(caves[cave])
                advanceUntil({ player.coords.chebyshevDistance(GemstoneCrabState.NESTS[deps.state.nest].landing) <= LANDING_RADIUS }, timeoutTicks = CRAWL_TICKS) {
                    "cave $cave: the player at ${player.coords}, not beside nest ${deps.state.nest}"
                }
                return player.coords
            }
            for (cave in caves.indices) crawl(cave)
            burrow(deps, crab)
            val next = deps.state.nest
            for (cave in caves.indices) {
                val at = crawl(cave)
                check(at.chebyshevDistance(GemstoneCrabState.NESTS[next].landing) <= LANDING_RADIUS) { "cave $cave after the burrow: $at" }
            }
        }

    /** His first nest (or the next, [again]), with the map's zones there; he comes up on the next tick. */
    private fun GameTestScope.comeUp(deps: Deps, again: Boolean = false): Npc {
        for (nest in GemstoneCrabState.NESTS) for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(nest.southWest.translate(dx, dz))
        if (again) {
            advanceUntil({ deps.state.crab != null }, timeoutTicks = GemstoneCrabState.BURROW_TICKS + 1) { "he didn't come up again" }
        } else {
            advance(ticks = 1)
        }
        val crab = checkNotNull(deps.state.crab) { "he didn't come up" }
        check(crab.coords == GemstoneCrabState.NESTS[deps.state.nest].southWest) { "he came up at ${crab.coords}" }
        return crab
    }

    /**
     * His stay ends: he starts to burrow, is still there while his animation plays, and goes when it is done. The ticks
     * of the animation.
     */
    /** His burrow, through to his going; the player's messages of each of its ticks go into [heard]. */
    private fun GameTestScope.burrow(deps: Deps, crab: Npc, heard: MutableList<String> = mutableListOf()): Int {
        deps.state.ticks = GemstoneCrabState.STAY_TICKS - 1
        heard += ticks(1)
        val anim = deps.state.leaving
        check(anim > 0 && crab.isSlotAssigned && deps.state.crab === crab) { "he went in the tick he started to burrow" }
        heard += ticks(anim)
        check(deps.state.crab == null && !crab.isSlotAssigned) { "he didn't go $anim ticks after he started to burrow" }
        return anim
    }

    /** [n] ticks, one at a time, with the player's messages of each (the captured ones last a tick). */
    private fun GameTestScope.ticks(n: Int): List<String> =
        (1..n).flatMap {
            advance(ticks = 1)
            client.mapOf(MessageGame::message)
        }

    /** The [CombatHooks] hits he queued on the player while [block] ran. */
    private fun GameTestScope.hitsOnPlayer(crab: Npc, block: () -> Unit): Int {
        var hits = 0
        val previous = CombatHooks.listener
        CombatHooks.listener =
            object : CombatListener {
                override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
                    if (target === player && hit.isFromNpc && hit.hitmark.npcSlot == crab.slotId) hits++
                }

                override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {}

                override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {}

                override fun attackDelay(player: Player, cycles: Int) {}

                override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {}
            }
        try {
            block()
        } finally {
            CombatHooks.listener = previous
        }
        return hits
    }

    private fun GameTestScope.givePickaxe() {
        player.setBaseLevel(stats.mining, 99)
        player.setCurrentLevel(stats.mining, 99)
        player.inv[0] = InvObj(objTypes.values.first { it.internalName == "rune_pickaxe" })
    }

    private fun GameTestScope.gems(): Int = player.inv.filterNotNull().count { objTypes[it].internalName.orEmpty().startsWith("uncut_") }

    private companion object {
        /** specs/gemstone_crab.toml's attack speed. */
        const val SPEED = 7
        /** His size. */
        const val SIZE = 5
        /** His shell's ticks ([top_damage_reward]). */
        const val SHELL_TICKS = 150
        /** Walking beside the shell and one swing of the pickaxe. */
        const val MINE_WAIT = 10
        /** GemstoneCrab.kt SHOVE_RADIUS. */
        const val SHOVE_RADIUS = 3
        /** Ticks for two players to land a blow each. */
        const val FIGHT_TICKS = 40
        /** 1000 - 12.5% (npcs.toml bonus_xp -12.5). */
        const val XP_MULTIPLIER = 875
        const val CAVE = "cave_rock02_entrance01_gemstone"
        /** telejumpNear takes the nearest free tile within 3 of the landing. */
        const val LANDING_RADIUS = 3
        /** Walking to the cave and its one tick. */
        const val CRAWL_TICKS = 20
        const val MULTIWAY = "api/cache-enricher/src/main/resources/org/rsmod/api/cache/enricher/map/area/multiway.json"

        fun specText(): String =
            checkNotNull(GemstoneCrabTest::class.java.getResourceAsStream("/org/rsmod/content/bosses/specs/gemstone_crab.toml")) {
                "gemstone_crab.toml not on the classpath"
            }.bufferedReader().use { it.readText() }

        /** multiway.json's "Gemstone Crab nest" polygons, as x and z ranges (each is a box). */
        fun nestBoxes(): List<Pair<IntRange, IntRange>> {
            var dir: File? = File(System.getProperty("user.dir")).absoluteFile
            while (dir != null && !File(dir, MULTIWAY).isFile) dir = dir.parentFile
            val text = File(checkNotNull(dir) { "no $MULTIWAY above ${System.getProperty("user.dir")}" }, MULTIWAY).readText()
            val number = Regex("\"([xz])\" : (\\d+)")
            return text.split("\"name\" : ").filter { it.startsWith("\"Gemstone Crab nest") }.map { entry ->
                val area = entry.substringBefore("\"name\"")
                val xs = number.findAll(area).filter { it.groupValues[1] == "x" }.map { it.groupValues[2].toInt() }.toList()
                val zs = number.findAll(area).filter { it.groupValues[1] == "z" }.map { it.groupValues[2].toInt() }.toList()
                xs.min()..xs.max() to zs.min()..zs.max()
            }
        }

        fun centre(crab: Npc): CoordGrid = crab.coords.translate(crab.size / 2, crab.size / 2)

        fun under(crab: Npc, at: CoordGrid): Boolean =
            at.x in crab.coords.x until crab.coords.x + crab.size && at.z in crab.coords.z until crab.coords.z + crab.size

        /** The tile just outside his body on [side], in line with his centre. */
        fun beside(crab: Npc, side: Quadrant): CoordGrid {
            val c = centre(crab)
            val out = crab.size / 2 + 1
            return when (side) {
                Quadrant.North -> c.translate(0, out)
                Quadrant.South -> c.translate(0, -out)
                Quadrant.East -> c.translate(out, 0)
                Quadrant.West -> c.translate(-out, 0)
            }
        }

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.$name").kotlin as KClass<out PluginScript>

        val WITHOUT_ENGINE: Array<KClass<out PluginScript>> =
            arrayOf(
                script("PvNCombatScript"),
                script("NvPCombatScript"),
                script("NpcRetaliateScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                PrayerTabScript::class,
                BossToolkitScript::class,
                GemstoneCrabScript::class,
            )

        val SCRIPTS: Array<KClass<out PluginScript>> = WITHOUT_ENGINE + BossSpecEngineScript::class
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }
}
