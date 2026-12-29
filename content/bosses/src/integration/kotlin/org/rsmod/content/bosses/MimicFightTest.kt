@file:OptIn(InternalApi::class)

package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.isValidTarget
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.mimic.MimicScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.junit.jupiter.api.AfterEach
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Mimic (specs/the_mimic.toml, mimic/Mimic.kt) in his room on the cache's map, brought up by the arena (on_entry),
 * with the real combat scripts. Wiki "The Mimic", "The Mimic/Strategies":
 * - "For every tick that you stand under The Mimic, you will receive damage ... 1-1-1-2-2-2-3-... capping out at 6 ...
 *   Simply step away from The Mimic to stop and reset the damage counter."
 * - "Sometimes, The Mimic will step one tile forward onto you."
 * - Six candies, about 10 each where they fall; the red, blue and green ones bring the Third Age Warrior, Mage and
 *   Ranger, who drop nothing and, once killed, "respawn when another candy attack occurs".
 * - His drops: the casket's (drop_tables.tsv 8633): always a mahogany plank, and one roll of the rest.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MimicFightTest {
    class Deps
    @Inject
    constructor(
        val ai: AiPlayerInteractions,
        val npcs: NpcList,
        val objRepo: ObjRepository,
        val index: AreaIndex,
        val collision: CollisionFlagMap,
        val repo: NpcRepository,
    )

    /**
     * Each test's world, with the repository that added its npcs. The test worlds share one collision map, but each
     * test has its own npc list: a Mimic left there kept his 5x5 npc block, and the next test's Mimic could never
     * step (CI 51824329984: 0x80000 on every tile west and south of him, the last test's Mimic one tile south-west,
     * where his step onto a player puts him). His minions keep theirs the same way. They leave the way the game's npcs
     * do, through the repository's del, which takes the block with them.
     */
    private val worlds = ArrayList<Pair<NpcRepository, NpcList>>()

    @AfterEach
    fun removeMimics() {
        for ((repo, npcs) in worlds) {
            val left = npcs.filter { it.isSlotAssigned && (it.type.internalName == MimicScript.MAIN || it.type.internalName in MINIONS) }
            for (npc in left) repo.del(npc, Int.MAX_VALUE)
        }
        worlds.clear()
    }

    @Test
    fun `the stomp's damage climbs 1-1-1-2-2-2-3 and stops at 6`() {
        val wiki = listOf(1, 1, 1, 2, 2, 2, 3, 3, 3, 4, 4, 4, 5, 5, 5, 6, 6, 6, 6, 6)
        check((1..wiki.size).map { MimicScript.stompDamage(it) } == wiki) { (1..wiki.size).map { MimicScript.stompDamage(it) } }
    }

    @Test
    fun GameTestState.`each tick under him hurts by the count, and stepping out starts it again at 1`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            player.placeAt(UNDER)
            val first = losses(STOMPS + 1).filter { it > 0 }
            check(first.take(STOMPS) == listOf(1, 1, 1, 2, 2, 2, 3)) { "under him: $first" }
            check(MimicScript.live!!.underTicks(boss, player) >= STOMPS) { "count ${MimicScript.live!!.underTicks(boss, player)}" }
            player.placeAt(STAND)
            // The last stomp may still land on the first of these ticks.
            losses(2)
            check(MimicScript.live!!.underTicks(boss, player) == 0) { "the count stayed after stepping out" }
            val beside = losses(2)
            check(beside.all { it == 0 }) { "hurt beside him: $beside" }
            player.placeAt(UNDER)
            val again = losses(3).filter { it > 0 }
            check(again.firstOrNull() == 1) { "the count didn't start again: $again" }
        }

    /**
     * Two fights at once: each advance() steps each stomp exactly once and the tick ends. A world-queue timer that queued
     * itself again froze the server with two such loops alive (the queue is walked live: each new entry is reached in
     * the same walk); one loop alone looked fine.
     */
    @Test
    fun GameTestState.`two of his fights at once step once each a tick`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val other = spawnNpc(SECOND, npcTypes.values.first { it.internalName == MimicScript.MAIN })
            other.infoProtocol = ObservedNpcInfo
            other.actionDelay = Int.MAX_VALUE
            BossArenas.adopt(other)
            val script = MimicScript.live!!
            script.track(other)
            player.placeAt(UNDER)
            repeat(TWO_FIGHT_TICKS) { tick ->
                val a = script.stepsOf(boss)
                val b = script.stepsOf(other)
                hold()
                advance(ticks = 1)
                check(script.stepsOf(boss) == a + 1 && script.stepsOf(other) == b + 1) {
                    "tick $tick: his steps $a -> ${script.stepsOf(boss)}, the other's $b -> ${script.stepsOf(other)}"
                }
            }
            check(script.underTicks(boss, player) == TWO_FIGHT_TICKS) { "under him ${script.underTicks(boss, player)} ticks" }
        }

    @Test
    fun GameTestState.`under him he stays put and his next attack waits his attack speed`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val home = boss.coords
            boss.actionDelay = boss.currentMapClock
            player.placeAt(UNDER)
            boss.opPlayer2(player, deps.ai)
            repeat(HOLD_WATCH) { tick ->
                hold()
                advance(ticks = 1)
                check(boss.coords == home) { "tick $tick: he moved to ${boss.coords} from $home" }
                check(boss.frozenUntil > boss.currentMapClock) { "tick $tick: not held (frozen until ${boss.frozenUntil} at ${boss.currentMapClock})" }
                check(boss.actionDelay > boss.currentMapClock + 1) {
                    "tick $tick: his next attack is due at ${boss.actionDelay}, now ${boss.currentMapClock}"
                }
            }
        }

    /**
     * Only the player he fights holds him. The fault this guards: any player under him held him (frozen) and pushed his
     * next attack back each tick, so a second player standing under him kept him on the spot and idle while the first
     * one killed him from across the room. Our rule, not the Wiki's (it says only that the stomp hurts each tick under
     * him); the second player is still stomped.
     */
    @Test
    fun GameTestState.`a second player under him doesn't hold him from the one he fights`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val home = boss.coords
            player.placeAt(FAR)
            val other =
                registerPlayer(coords = UNDER).also { second ->
                    second.placeAt(UNDER)
                    second.setBaseLevel(stats.hitpoints, PLAYER_HP)
                    second.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                }
            boss.actionDelay = boss.currentMapClock
            boss.opPlayer2(player, deps.ai)
            var stomped = 0
            var ticks = 0
            while (boss.coords == home && ticks++ < APPROACH_TICKS) {
                hold()
                other.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
                stomped = maxOf(stomped, MimicScript.live!!.underTicks(boss, other))
                check(boss.frozenUntil <= boss.currentMapClock + 1) { "tick $ticks: the other player under him holds him (frozen until ${boss.frozenUntil})" }
            }
            check(boss.coords != home) { "he never left for the player he fights, the other under him: at ${boss.coords}" }
            check(stomped > 0) { "the other player under him was never stomped" }
        }

    /**
     * His step onto a player who clicks nothing (eating, standing): held from his first stomp, and he stays on them. The
     * fault this guards: out of his fight for the step he has no interaction until the re-op, so his first stomp held
     * nobody (no freeze, no attack wait) and the engine walked him off the player again.
     */
    @Test
    fun GameTestState.`after his step an idle player under him holds him from the first stomp`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val home = boss.coords
            val stepped = home.translate(0, -1)
            forced(deps, boss, "step")
            advanceUntil({ boss.coords != home }, timeoutTicks = WAIT_TICKS) { "he never stepped: at ${boss.coords}" }
            check(boss.coords == stepped) { "stepped to ${boss.coords} from $home" }
            // The stomp runs as the tick starts: the first one after his walk.
            hold()
            advance(ticks = 1)
            check(MimicScript.live!!.underTicks(boss, player) >= 1) { "no stomp after his step" }
            check(boss.frozenUntil > boss.currentMapClock) {
                "the first stomp held him not (frozen until ${boss.frozenUntil} at ${boss.currentMapClock}, mode ${boss.mode})"
            }
            repeat(HOLD_WATCH) { tick ->
                hold()
                advance(ticks = 1)
                check(boss.coords == stepped) { "tick $tick: he moved off the idle player to ${boss.coords}" }
            }
        }

    /**
     * The player he stepped onto dies before the re-op, a second player in his room: he isn't left in mode None (idle
     * for good, with someone in his room), he goes back to his own mode. A death, not a walk out of the room: the
     * old re-op only checked isValidTarget(), still true for a living player outside, so only a dead (or logged-out)
     * one shows the fix (rsmod-backlog#1549).
     */
    @Test
    fun GameTestState.`when the player he steps onto leaves before the re-op he leaves mode None`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val home = boss.coords
            registerPlayer(coords = FAR).also { second ->
                second.placeAt(FAR)
                second.setBaseLevel(stats.hitpoints, PLAYER_HP)
                second.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            }
            forced(deps, boss, "step")
            advanceUntil({ boss.mode == NpcMode.None }, timeoutTicks = WAIT_TICKS) { "he never left his fight for the step" }
            player.setCurrentLevel(stats.hitpoints, 0)
            check(!player.isValidTarget()) { "SETUP: the player at 0 hitpoints is still a valid target" }
            advance(ticks = REOP_WATCH)
            check(boss.mode != NpcMode.None) { "left in mode None after his step (at ${boss.coords} from $home)" }
        }

    @Test
    fun GameTestState.`his step moves him one tile onto a player beside him, and the stomp follows`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val home = boss.coords
            forced(deps, boss, "step")
            advanceUntil({ boss.coords != home }, timeoutTicks = WAIT_TICKS) { "he never stepped: at ${boss.coords}" }
            check(boss.coords == home.translate(0, -1)) { "stepped to ${boss.coords} from $home, the player at $STAND" }
            val hurt = losses(STOMP_WATCH).filter { it > 0 }
            check(hurt.isNotEmpty() && hurt.first() == 1) { "no stomp after his step: $hurt" }
        }

    /**
     * His minions fight the player from the tiles beside them, which are the leading row of his step onto the player:
     * a step there is refused (an npc stands on it). He stays in his fight then, attacking at his own pace with no idle
     * tick, and steps once the row is clear.
     */
    @Test
    fun GameTestState.`with a minion in his way he keeps fighting, and steps once the way is clear`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val home = boss.coords
            val blocker = spawnNpc(BLOCKER, npcTypes.values.first { it.internalName == MimicScript.WARRIOR })
            // Not parked after the forced step (run 51828484478: forced() set his next attack to never, and no attack
            // came): the refused step is his attack, and the next waits his attack speed from it.
            forced(deps, boss, "step", park = false)
            KillLog.melees.clear()
            BossSpecEngine.fired.clear()
            var ticks = 0
            fun attacked() = KillLog.melees.any { it === boss } || BossSpecEngine.fired.any { it.startsWith("${MimicScript.KEY}:") }
            while (!attacked() && ticks++ < NEXT_ATTACK_TICKS) {
                check(boss.interaction != null) { "he dropped his fight ${ticks} ticks after the refused step (mode ${boss.mode})" }
                check(boss.coords == home) { "he stepped onto the minion's row: at ${boss.coords}" }
                hold()
                advance(ticks = 1)
            }
            check(attacked()) {
                "no attack in the $NEXT_ATTACK_TICKS ticks after the refused step: mode ${boss.mode}, fired ${BossSpecEngine.fired}"
            }
            npcRepo.del(blocker, Int.MAX_VALUE)
            player.placeAt(STAND)
            forced(deps, boss, "step")
            advanceUntil({ boss.coords != home }, timeoutTicks = WAIT_TICKS) { "the row clear, he never stepped: at ${boss.coords}, edges ${edges(deps, boss)}" }
            check(boss.coords == home.translate(0, -1)) { "stepped to ${boss.coords} from $home" }
        }

    /**
     * Wiki: only his melee is "if you are standing beside it"; the candies are thrown at you. Frozen, with the player
     * across his room, he still throws them at the player he fights (mimic/Mimic.kt frozenThrow; nothing forced).
     */
    @Test
    fun GameTestState.`frozen, he still throws his candies at a player across the room`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            player.placeAt(FAR)
            boss.frozenUntil = boss.currentMapClock + FROZEN_TICKS
            val before = MimicScript.live!!.candiesOf(boss)
            boss.actionDelay = boss.currentMapClock
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ MimicScript.live!!.candiesOf(boss) > before }, timeoutTicks = WAIT_TICKS) {
                "no candies at $FAR while frozen: he at ${boss.coords}, interaction ${boss.interaction}"
            }
            boss.actionDelay = Int.MAX_VALUE
            check(boss.coords == SPAWN) { "he moved while frozen: ${boss.coords}" }
            val hurt = losses(MimicScript.CANDY_LAND_TICKS + 2).filter { it > 0 }
            check(hurt.isNotEmpty() && hurt.first() in MimicScript.CANDY_MIN..MimicScript.CANDY_MAX) { "candy hits at $FAR: $hurt" }
        }

    /**
     * Not frozen, he doesn't stand off and throw: he walks in beside the player (not diagonally) and fights there, his
     * melee or his step onto them; no candy comes while he is away from them. The Wiki has him walking after the player,
     * though not among his attacks: a freeze lets the player avoid his melee completely (The_Mimic, line 60); frozen in
     * place he has neither melee nor stomp on a player who stays away (The_Mimic/Strategies, line 28); and the player is
     * told to keep moving so as not to be backed into a corner (The_Mimic/Strategies, line 305).
     */
    @Test
    fun GameTestState.`unfrozen, he walks in from across the room and fights beside the player`() = approach(FAR)

    /** A diagonal off his corner is no melee reach: he steps beside the player instead of throwing from there. */
    @Test
    fun GameTestState.`from his corner he steps beside the player and fights there`() = approach(CORNER)

    /**
     * Two players: he fights the one across the room while another stands beside him. His own target counts, not the
     * nearest player: he neither throws at the far one from where he is nor stays on the near one; he walks to his target.
     */
    @Test
    fun GameTestState.`with another player beside him he still walks to the one he fights`() = approach(FAR, beside = NORTH_SIDE)

    private fun GameTestState.approach(from: CoordGrid, beside: CoordGrid? = null) =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            player.placeAt(from)
            // A login inside the arena is moved to its safe logout tile (BossArena): put the second player back.
            // Base and current hitpoints together: a current far above the base overflowed his headbar's fill (run
            // 51825559492: startFill 2910, at most 255).
            val near =
                beside?.let { at ->
                    // Not `apply`: inside it `stats` is the player's own, not the stat refs.
                    registerPlayer(coords = at).also { second ->
                        second.placeAt(at)
                        second.setBaseLevel(stats.hitpoints, PLAYER_HP)
                        second.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                    }
                }
            if (near != null) check(NpcAttackChoosers.meleeReach(boss, near)) { "the second player at $beside isn't beside him at ${boss.coords}" }
            BossSpecEngine.fired.clear()
            KillLog.melees.clear()
            val candies = MimicScript.live!!.candiesOf(boss)
            boss.actionDelay = boss.currentMapClock
            boss.opPlayer2(player, deps.ai)
            var ticks = 0
            // His state each tick, for a failure: where he is, his mode, his interaction and route, his clocks.
            val trail = ArrayList<String>()
            fun state() =
                "${boss.coords.x},${boss.coords.z} mode=${boss.mode} int=${boss.interaction?.let { "${it::class.simpleName} ap=${it.apRange}" }} " +
                    "route=${boss.routeRequest?.let { it::class.simpleName }} frozen=${boss.frozenUntil} delay=${boss.actionDelay} " +
                    "clock=${boss.currentMapClock} range=${boss.visType.attackRange} chase=${boss.visType.giveChase} max=${boss.visType.maxRange} " +
                    "move=${boss.moveRestrict} collision=${boss.collisionStrategy?.let { it::class.simpleName }} " +
                    "edges=${edges(deps, boss)}"
            while (!NpcAttackChoosers.meleeReach(boss, player) && ticks++ < APPROACH_TICKS) {
                if (trail.size < TRAIL) trail += state()
                check(MimicScript.live!!.candiesOf(boss) == candies) { "he threw candies from ${boss.coords} at $from instead of coming in" }
                check(KillLog.melees.none { it === boss }) { "he swung from ${boss.coords}, not beside the player at ${player.coords}" }
                hold()
                near?.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
            }
            check(NpcAttackChoosers.meleeReach(boss, player)) {
                "he never came beside the player at $from: he at ${boss.coords}; ticks:\n${trail.joinToString("\n")}\nnow ${state()}"
            }
            advanceUntil({ KillLog.melees.any { it === boss } || "${MimicScript.KEY}:step" in BossSpecEngine.fired }, timeoutTicks = APPROACH_TICKS) {
                "beside the player he never fought: he at ${boss.coords}, fired ${BossSpecEngine.fired}"
            }
        }

    /** His minions go for the player and hurt them (he waits meanwhile, and nobody stands under him). */
    @Test
    fun GameTestState.`his minions hurt the player`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            candy(deps, boss)
            advanceUntil({ MimicScript.live!!.minionsOf(boss).size == 3 }, timeoutTicks = WAIT_TICKS) { "no minions" }
            // A candy hit queued as they landed shows on the next tick.
            losses(2)
            val hurt = losses(MINION_HURT_TICKS).filter { it > 0 }
            check(hurt.isNotEmpty()) {
                "no minion hurt the player in $MINION_HURT_TICKS ticks: they at ${MimicScript.live!!.minionsOf(boss).map { it.coords }}, the player at ${player.coords}"
            }
        }

    @Test
    fun GameTestState.`his candies hurt about 10 on their tiles and bring the three Third Age minions`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            candy(deps, boss)
            val hurt = losses(MimicScript.CANDY_LAND_TICKS + 2).filter { it > 0 }
            check(hurt.isNotEmpty() && hurt.first() in MimicScript.CANDY_MIN..MimicScript.CANDY_MAX) { "candy hits: $hurt" }
            val minions = MimicScript.live!!.minionsOf(boss)
            check(minions.map { it.type.internalName }.toSet() == MINIONS) { "minions: ${minions.map { it.type.internalName }}" }
            check(minions.all { inRoom(it.coords) }) { "outside his room: ${minions.map { it.coords }}" }
        }

    @Test
    fun GameTestState.`a killed minion comes back only with the next candies, and never twice`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            candy(deps, boss)
            advanceUntil({ MimicScript.live!!.minionsOf(boss).size == 3 }, timeoutTicks = WAIT_TICKS) { "no minions" }
            val warrior = MimicScript.live!!.minionsOf(boss).single { it.type.internalName == MimicScript.WARRIOR }
            val at = warrior.coords
            killNpc(warrior)
            check(floorNear(deps, at).isEmpty()) { "the warrior dropped ${floorNear(deps, at)}" }
            repeat(MINION_WATCH) {
                hold()
                advance(ticks = 1)
            }
            check(MimicScript.live!!.minionsOf(boss).none { it.type.internalName == MimicScript.WARRIOR }) { "the warrior came back by himself" }
            candy(deps, boss)
            advanceUntil({ MimicScript.live!!.minionsOf(boss).size == 3 }, timeoutTicks = WAIT_TICKS) {
                "the next candies didn't bring him back: ${MimicScript.live!!.minionsOf(boss).map { it.type.internalName }}"
            }
            for (name in MINIONS) {
                val count = deps.npcs.count { it.isSlotAssigned && it.hitpoints > 0 && it.type.internalName == name }
                check(count == 1) { "$count of $name" }
            }
        }

    @Test
    fun GameTestState.`his minions go when he dies and when the room empties`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            var boss = enter(deps)
            candy(deps, boss)
            advanceUntil({ MimicScript.live!!.minionsOf(boss).size == 3 }, timeoutTicks = WAIT_TICKS) { "no minions" }
            killNpc(boss)
            check(minionsAlive(deps).isEmpty()) { "minions after his death: ${minionsAlive(deps).map { it.type.internalName }}" }
            player.teleport(OUTSIDE)
            awaitReset(deps)
            boss = enter(deps)
            candy(deps, boss)
            advanceUntil({ MimicScript.live!!.minionsOf(boss).size == 3 }, timeoutTicks = WAIT_TICKS) { "no minions the second time" }
            player.teleport(OUTSIDE)
            awaitReset(deps)
            check(minionsAlive(deps).isEmpty()) { "minions after the room emptied: ${minionsAlive(deps).map { it.type.internalName }}" }
        }

    /**
     * The live game's side of CI 51824329984 (npc blocks west and south of him): our code leaves none behind. After his
     * step onto the player, his minions, his death and the room's reset, no tile of his room carries an npc block. The
     * step comes first: with the minions up they fight the player from the tiles beside them, which are his step's
     * leading row, and the npc blocks there refuse the step (run 51825559492: he never stepped).
     */
    @Test
    fun GameTestState.`his step, his death and the reset leave no npc block in his room`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val home = boss.coords
            forced(deps, boss, "step")
            advanceUntil({ boss.coords != home }, timeoutTicks = WAIT_TICKS) {
                "he never stepped: at ${boss.coords}, mode ${boss.mode}; his edges ${edges(deps, boss)}"
            }
            // He stepped onto the player: out from under him, beside him again, or he only stomps (run 51827378873:
            // no candy, the player under him).
            player.placeAt(STAND.translate(0, -1))
            candy(deps, boss)
            advanceUntil({ MimicScript.live!!.minionsOf(boss).size == 3 }, timeoutTicks = WAIT_TICKS) { "no minions" }
            killNpc(boss)
            player.teleport(OUTSIDE)
            awaitReset(deps)
            advanceUntil({ minionsAlive(deps).isEmpty() }, timeoutTicks = WAIT_TICKS) { "minions stayed" }
            val blocked = ArrayList<CoordGrid>()
            for (x in 2709..2730) for (z in 4309..4327) {
                val tile = CoordGrid(x, z, SPAWN.level)
                if (deps.collision[x, z, SPAWN.level] and CollisionFlag.BLOCK_NPCS != 0) blocked += tile
            }
            check(blocked.isEmpty()) { "npc blocks left in his room: ${blocked.take(30)} (${blocked.size})" }
        }

    @Test
    fun GameTestState.`his kill drops a mahogany plank and one roll of the casket's table`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val at = boss.coords
            killNpc(boss)
            // Noted drops are on by default: the plank may lie noted.
            val floor = floorNear(deps, at)
            check(PLANK in floor || NOTED_PLANK in floor) { "no plank: $floor" }
            check((floor - PLANK - NOTED_PLANK).size == 1) { "want one roll of the main table beside the plank: $floor" }
        }

    @Test
    fun GameTestState.`his animations are the cache's`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val anims = listOf(params.attack_anim, params.defend_anim, params.death_anim).map { boss.type.paramOrNull(it)?.id }
            check(anims == listOf(8308, 8307, 8310)) { "attack, defend, death: $anims" }
        }

    /* Helpers */

    private fun GameTestScope.prepare(deps: Deps) {
        worlds += deps.repo to deps.npcs
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        // The live map marks his room multi-combat (multiway.json "The Mimic"); the test map has no areas. Without it his
        // minions never attacked a player he was fighting (run 51813608728).
        val zones = HashSet<ZoneKey>()
        for (x in (ROOM_X step 8) + ROOM_X.last) for (z in (ROOM_Z step 8) + ROOM_Z.last) zones += ZoneKey.from(CoordGrid(x, z, SPAWN.level))
        // Once per world (the index takes each zone once; a test may enter twice).
        if (marked !== deps.index) {
            for (zone in zones) deps.index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
            marked = deps.index
        }
        allocZoneCollision(OUTSIDE)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = CLOCK_WARMUP)
    }

    /** In by the arena (on_entry), beside him to the south; he doesn't attack until a test lets him. */
    private fun GameTestScope.enter(deps: Deps): Npc {
        prepare(deps)
        player.placeAt(STAND)
        BossArenas.enter(player, MimicScript.KEY)
        player.placeAt(STAND)
        val boss = checkNotNull(deps.npcs.firstOrNull { it.type.internalName == MimicScript.MAIN && it.isSlotAssigned && it.hitpoints > 0 }) {
            "no Mimic spawned"
        }
        check(boss.coords == SPAWN) { "he came up at ${boss.coords}, not $SPAWN" }
        boss.infoProtocol = ObservedNpcInfo
        boss.actionDelay = Int.MAX_VALUE
        // His first tick: until then his clock is behind (-1), and a hold set from it is already past.
        advance(ticks = 1)
        player.placeAt(STAND)
        check(boss.coords == SPAWN) { "he left his spawn on his first tick: ${boss.coords}" }
        return boss
    }

    /**
     * His attack with [special], once: then he waits again ([park]: for good; else his own wait, his attack speed from
     * that attack, as the engine set it).
     */
    private fun GameTestScope.forced(deps: Deps, boss: Npc, special: String, park: Boolean = true) {
        BossSpecEngine.forceSpecial = special
        BossSpecEngine.fired.clear()
        try {
            boss.actionDelay = boss.currentMapClock
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ "${MimicScript.KEY}:$special" in BossSpecEngine.fired }, timeoutTicks = WAIT_TICKS) {
                "no $special: fired ${BossSpecEngine.fired}, he at ${boss.coords}, the player at ${player.coords}"
            }
        } finally {
            BossSpecEngine.forceSpecial = null
        }
        if (park) boss.actionDelay = Int.MAX_VALUE
    }

    /**
     * His candies, the player beside the middle of his south side wherever he stands ([STAND] at his spawn). [STAND]
     * itself, after his step south, is under his 5x5 (run 51828484478: he at 2718,4316 covers z 4316-4320; the player
     * at 2720,4316 under him, no candy).
     */
    private fun GameTestScope.candy(deps: Deps, boss: Npc) {
        player.placeAt(boss.coords.translate(boss.visType.size / 2, -1))
        forced(deps, boss, "candy")
    }

    /** Hitpoints lost each tick for [ticks] ticks (kept from dropping low). */
    private fun GameTestScope.losses(ticks: Int): List<Int> {
        val out = ArrayList<Int>()
        repeat(ticks) {
            val before = player.hitpoints
            advance(ticks = 1)
            out += before - player.hitpoints
            if (player.hitpoints < LOW_HP) player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        }
        return out
    }

    /**
     * The collision flags (hex) of each tile his 5x5 would step onto, one row or column off each side (w, e, s, n):
     * a nonzero flag on a leading edge refuses that step.
     */
    private fun edges(deps: Deps, boss: Npc): String {
        val sw = boss.coords
        val size = boss.visType.size
        fun flags(tiles: List<CoordGrid>) = tiles.joinToString(",") { Integer.toHexString(deps.collision[it.x, it.z, it.level]) }
        val w = (0 until size).map { sw.translate(-1, it) }
        val e = (0 until size).map { sw.translate(size, it) }
        val s = (0 until size).map { sw.translate(it, -1) }
        val n = (0 until size).map { sw.translate(it, size) }
        val own = Integer.toHexString(deps.collision[sw.x, sw.z, sw.level])
        return "own=$own w=[${flags(w)}] e=[${flags(e)}] s=[${flags(s)}] n=[${flags(n)}]"
    }

    private fun GameTestScope.hold() {
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
    }

    /**
     * Kills [npc] and waits for his kill ([KillLog]: NpcKilledEvent, as his drops spawn). Not for his slot to go: an
     * on_entry boss keeps it, hidden, to come up again (run 51810172899).
     */
    private fun GameTestScope.killNpc(npc: Npc) {
        npc.heroPoints(player, npc.hitpoints)
        npc.queueHit(player, 1, HitType.Magic, npc.hitpoints)
        var ticks = 0
        while (KillLog.killed.none { it === npc } && ticks++ < DEATH_TICKS) {
            hold()
            advance(ticks = 1)
        }
        check(KillLog.killed.any { it === npc }) { "${npc.type.internalName} never died: hp ${npc.hitpoints}" }
        advance(ticks = 1)
    }

    /** Records each npc killed (NpcKilledEvent comes as the drops spawn, after the death seq). */
    class KillLog : PluginScript() {
        override fun ScriptContext.startup() {
            killed.clear()
            melees.clear()
            onEvent<NpcKilledEvent> { killed += npc }
            onEvent<NpcAttackHitEvent> { if (type == HitType.Melee) melees += npc }
        }

        companion object {
            val killed = ArrayList<Npc>()
            /** Npcs whose melee attack hit (or missed) the player. */
            val melees = ArrayList<Npc>()
        }
    }

    /** specs/the_mimic.toml [arena] area. */
    private fun inRoom(c: CoordGrid): Boolean = c.level == 1 && c.x in 2709..2730 && c.z in 4309..4327

    private fun minionsAlive(deps: Deps): List<Npc> =
        deps.npcs.filter { it.isSlotAssigned && it.hitpoints > 0 && it.type.internalName in MINIONS }

    private fun GameTestScope.awaitReset(deps: Deps) {
        advanceUntil({ deps.npcs.none { it.type.internalName == MimicScript.MAIN && it.isSlotAssigned } }, timeoutTicks = WAIT_TICKS) {
            "the arena never reset after the player left"
        }
    }

    private fun GameTestScope.floorNear(deps: Deps, at: CoordGrid): Set<String> {
        val names = HashSet<String>()
        for (dx in -3..7) for (dz in -3..7) for (obj in deps.objRepo.findAll(at.translate(dx, dz))) objTypes[obj].internalName?.let(names::add)
        return names
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }

    private companion object {
        /** specs/the_mimic.toml: his spawn (south-west tile of his 5x5, 2718-2722 x 4317-4321), level 1. */
        val SPAWN = CoordGrid(2718, 4317, 1)
        /** Beside him, south of his middle; and under his middle. */
        val STAND = CoordGrid(2720, 4316, 1)
        val UNDER = CoordGrid(2720, 4319, 1)
        /** A second Mimic for two fights at once, clear of the first's 5x5 (off the player). */
        val SECOND = CoordGrid(2712, 4322, 1)
        /** Across his room on its floor, 4 tiles west and 2 south of his 5x5. */
        val FAR = CoordGrid(2714, 4315, 1)
        const val FROZEN_TICKS = 40
        const val MINION_HURT_TICKS = 30
        const val TWO_FIGHT_TICKS = 5
        /** specs/the_mimic.toml exit land: beside the casket in Watson's house. */
        val OUTSIDE = CoordGrid(1645, 3570, 1)
        val MINIONS = setOf(MimicScript.WARRIOR, MimicScript.MAGE, MimicScript.RANGER)
        /**
         * Beside his north side at his spawn, off his way south-west to [FAR]: at [STAND] his first step covered the second
         * player, who then held him there (a player under him does; run 51827378873).
         */
        val NORTH_SIDE = CoordGrid(2720, 4322, 1)
        /** In his step's leading row (z 4316, x 2718-2722), beside the player at [STAND]. */
        val BLOCKER = CoordGrid(2719, 4316, 1)
        /** His attack speed after the refused step, and a tick for the attack to show. */
        const val NEXT_ATTACK_TICKS = MimicScript.ATTACK_TICKS + 2
        const val PLANK = "plank_mahogany"
        const val NOTED_PLANK = "cert_plank_mahogany"
        /** The area index whose zones [prepare] marked. */
        var marked: AreaIndex? = null
        /** multiway.json "The Mimic": x 2710-2729, z 4311-4326, level 1. */
        val ROOM_X = 2710..2729
        val ROOM_Z = 4311..4326
        /** Diagonal off his south-west corner (his 5x5 at 2718-2722 x 4317-4321). */
        val CORNER = CoordGrid(2717, 4316, 1)
        const val APPROACH_TICKS = 40
        /** Ticks of his state kept for a failure. */
        const val TRAIL = 12
        const val PLAYER_HP = 99
        const val LOW_HP = 30
        const val STOMPS = 7
        const val STOMP_WATCH = 4
        const val HOLD_WATCH = 10
        /** His step's re-op (Mimic.kt STEP_REOP_TICKS 2) and two ticks more. */
        const val REOP_WATCH = 4
        const val MINION_WATCH = 20
        const val CLOCK_WARMUP = 10
        const val WAIT_TICKS = 20
        const val DEATH_TICKS = 20

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.$name").kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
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
                BossSpecEngineScript::class,
                BossArenaScript::class,
                MimicScript::class,
                KillLog::class,
            )
    }
}
