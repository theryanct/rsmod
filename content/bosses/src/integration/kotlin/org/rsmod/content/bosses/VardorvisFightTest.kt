package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.interf.InterfaceTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Vardorvis (specs/vardorvis.toml) with the real combat scripts, the boss engine and the toolkit's moves
 * (BossMovesScript), in his arena's coordinates on an empty test map: his darts crack the player's tile and strike it;
 * his axes come in; below 570 his head's gaze turns protection prayers off unless the player prays against missiles,
 * and his strangle holds the player in the spores' overlay and hurts if they aren't all clicked. His rocks lead in and
 * out; his tablet shows his scoreboard; the DT2 stand-ins (the rocks' Climb-over form) are placed on login and stay.
 */
@Execution(ExecutionMode.SAME_THREAD)
class VardorvisFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions, val npcs: NpcList, val interfaces: InterfaceTypeList)

    @Test
    fun GameTestState.`his darts crack the player's tile and strike it`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            // Darts are a "near" attack: the player beside him.
            val boss = setUp(at = BESIDE)
            // Three darts (below 130), so a zero roll on each is unlikely; his melee may add to the losses.
            boss.hitpoints = DARTS_HP
            val start = boss.coords
            val losses = forced(deps, boss, "darts", watch = DART_TICKS)
            check(boss.coords != start) { "he never darted: still at $start; ${state(boss)}" }
            check(losses.any { it > 0 }) { "no dart struck the player held on the cracked tile: $losses; ${state(boss)}" }
        }

    @Test
    fun GameTestState.`his axes come in from the edges`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            // Beside him: the axes are a melee attack (no `distance`), so from SPOT his gazes (always due under
            // alwaysTrigger) kept him at range (CI 51197942258).
            val boss = setUp(at = BESIDE)
            BossSpecEngine.alwaysTrigger = true
            BossSpecEngine.forceSpecial = "axes"
            try {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ deps.npcs.any { it.type.internalName == AXE } }, timeoutTicks = 20) {
                    holdPlayer()
                    "no axe came; ${state(boss)}"
                }
            } finally {
                BossSpecEngine.alwaysTrigger = false
                BossSpecEngine.forceSpecial = null
            }
        }

    @Test
    fun GameTestState.`below 570 his head's gaze turns protection prayers off`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            boss.hitpoints = GAZE_HP
            VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 1)
            val prayer = player.prayerLvl
            gaze(deps, boss)
            check(saysWithin(LOCKED, GAZE_TICKS)) { "no '$LOCKED': ${waited.joinToString(" | ")}; ${state(boss)}" }
            check(player.vars[varbits.protect_from_melee] == 0) { "Protect from Melee still on after the gaze" }
            check(prayer - player.prayerLvl >= 10) { "the gaze drained ${prayer - player.prayerLvl} prayer, not 10" }
        }

    @Test
    fun GameTestState.`protect from missiles blocks his head's gaze`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            boss.hitpoints = GAZE_HP
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            gaze(deps, boss)
            check(!saysWithin(LOCKED, GAZE_TICKS)) { "the gaze went through Protect from Missiles; ${state(boss)}" }
            check(player.vars[varbits.protect_from_missiles] == 1) { "Protect from Missiles turned off by a blocked gaze" }
        }

    @Test
    fun GameTestState.`his strangle holds the player in the spores and hurts if they stay`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            boss.hitpoints = GAZE_HP
            val qte = deps.interfaces.values.first { it.internalName == "vardorvis_qte" }
            BossSpecEngine.alwaysTrigger = true
            BossSpecEngine.forceSpecial = "strangle"
            try {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ player.ui.containsOverlay(qte) }, timeoutTicks = 20) {
                    holdPlayer()
                    "the spores' overlay never opened; ${state(boss)}"
                }
                BossSpecEngine.forceSpecial = null
                BossSpecEngine.alwaysTrigger = false
                check(saysWithin(STRANGLED, QTE_TICKS)) { "no '$STRANGLED' with every spore left: ${waited.joinToString(" | ")}" }
            } finally {
                BossSpecEngine.alwaysTrigger = false
                BossSpecEngine.forceSpecial = null
            }
        }

    /** His rocks (the stand-in form with Climb-over) lead into his arena. */
    @Test
    fun GameTestState.`his rocks lead in`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            allocArena()
            val type = findLocTypes { it.internalName == "dt2_stranglewood_boss_entry_op" }.first()
            val rocks = placeMapLoc(ROCKS, type, LocShape.CentrepieceStraight, LocAngle.West)
            player.placeAt(ROCKS.translate(-1, 0))
            advance(ticks = 10)
            opLabel(rocks, type.op.toList(), "Climb-over")
            advanceUntil({ player.coords == ENTRY_LAND }, timeoutTicks = OP_TICKS) { "Climb-over didn't lead in: at ${player.coords}" }
        }

    /**
     * A live start, with nothing set by the test: the player climbs in by his rocks, the arena spawns him (on_entry), the
     * player attacks him once and he fights back. Wiki infobox: aggressive = No, so walking in alone starts nothing. CI
     * 51209622635: the arena's own spawn, set on the player by the test, stood still; this shows whether a player's
     * attack starts the fight as it would live.
     */
    @Test
    fun GameTestState.`climbing in and attacking him once, the arena's own spawn fights back`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            allocArena()
            val type = findLocTypes { it.internalName == "dt2_stranglewood_boss_entry_op" }.first()
            val rocks = placeMapLoc(ROCKS, type, LocShape.CentrepieceStraight, LocAngle.West)
            player.placeAt(ROCKS.translate(-1, 0))
            player.setBaseLevel(stats.hitpoints, PLAYER_HP)
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            player.setBossAutoPrayer(false)
            advance(ticks = 10)
            opLabel(rocks, type.op.toList(), "Climb-over")
            advanceUntil({ player.coords == ENTRY_LAND }, timeoutTicks = OP_TICKS) { "Climb-over didn't lead in: at ${player.coords}" }
            val boss = deps.npcs.firstOrNull { it.type.internalName == MAIN } ?: error("he didn't come out on entry")
            // The test world's npc info (not a game setting): without it the test client never sees him.
            boss.infoProtocol = ObservedNpcInfo
            player.opNpc2(boss)
            advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = FIGHT_TICKS) {
                "he never fought back; ${state(boss)} player at ${player.coords} interaction=${player.interaction}"
            }
        }

    /**
     * Out is the inside set of rocks (a stand-in the spec places: on the static map the real rocks are walled off from
     * inside, CI 51204600519), used in the middle of the fight: once he has hit the player, the player walks to them and
     * Climb-over leads out to the exit land. He is set on the player as in the other fights here (the test world runs no
     * npc aggression: the boss the rocks spawned stood on his spawn, CI 51206824462 to 51209622635).
     */
    @Test
    fun GameTestState.`the inside rocks lead out in the middle of the fight`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            allocArena()
            val type = findLocTypes { it.internalName == "dt2_stranglewood_boss_entry_op" }.first()
            player.placeAt(ENTRY_LAND)
            // The spec's stand-ins are placed at startup and checked again on each login.
            relog()
            advance(ticks = 2)
            val inside = findLocs(INSIDE_ROCKS).firstOrNull { it.id == type.id }
                ?: error("no inside rocks at $INSIDE_ROCKS: ${findLocs(INSIDE_ROCKS).map { it.id }.toList()}")
            val boss = setUp(at = BESIDE)
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = FIGHT_TICKS) { "he never hit the player; ${state(boss)}" }
            holdPlayer()
            opLabel(BoundLocInfo(inside, type), type.op.toList(), "Climb-over")
            advanceUntil({ player.coords == EXIT_LAND }, timeoutTicks = FIGHT_TICKS) {
                holdPlayer()
                "Climb-over on the inside rocks didn't lead out mid-fight: at ${player.coords} interaction=${player.interaction}; ${state(boss)}"
            }
        }

    /** A login swaps the placed rocks for their Climb-over form (as the game's startup does), and the swap stays. */
    @Test
    fun GameTestState.`the rocks' stand-in is placed on login and stays after a relog`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            allocArena()
            val placed = findLocTypes { it.internalName == "dt2_stranglewood_boss_entry" }.first()
            val into = findLocTypes { it.internalName == "dt2_stranglewood_boss_entry_op" }.first()
            placeMapLoc(ROCKS, placed, LocShape.CentrepieceStraight, LocAngle.West)
            player.placeAt(ROCKS.translate(-1, 0))
            relog()
            advance(ticks = 2)
            check(findLocs(ROCKS).any { it.id == into.id }) { "no Climb-over rocks after a login: ${findLocs(ROCKS).map { it.id }.toList()}" }
            relog()
            advance(ticks = 2)
            check(findLocs(ROCKS).any { it.id == into.id }) { "the Climb-over rocks went after a second login: ${findLocs(ROCKS).map { it.id }.toList()}" }
        }

    /** His tablet's Read opens his scoreboard; the chest by his arena has its line. */
    @Test
    fun GameTestState.`his tablet shows his scoreboard and the chest has its line`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            allocArena()
            val board = deps.interfaces.values.first { it.internalName == "vardorvis_scoreboard" }
            val tablet = findLocTypes { it.internalName == "vardorvis_scoreboard_vis" }.first()
            val loc = placeMapLoc(TABLET, tablet, LocShape.CentrepieceStraight, LocAngle.West)
            // Beside it, as the rocks test: from two tiles off the empty test map's route said "I can't reach that!" (CI 51199504601).
            player.placeAt(TABLET.translate(0, -1))
            player.collectionLog.kills["vardorvis"] = 3
            advance(ticks = 10)
            // His stand-in places its own tablet here as the player logs in (vardorvis_scoreboard into this one): op the
            // one standing now, not the one placed above (CI 51197942258: "I can't reach that!").
            val standing = findLocs(TABLET).filter { it.id == tablet.id }.toList()
            check(standing.isNotEmpty()) { "no tablet at $TABLET: ${findLocs(TABLET).map { it.id }.toList()}" }
            opLabel(BoundLocInfo(standing.last(), tablet), tablet.op.toList(), "Read")
            val seen = ArrayList<String>()
            repeat(OP_TICKS) { t ->
                if (player.ui.containsModal(board)) return@repeat
                advance(ticks = 1)
                val sent = runCatching { assertMessageSent(NO_SUCH_LINE) }.exceptionOrNull()?.message?.substringAfter("(messages=")
                seen += "t$t at ${player.coords} interaction=${player.interaction} messages=$sent"
            }
            check(player.ui.containsModal(board)) {
                "Read opened no scoreboard: modals=${player.ui.modals.values.toList()}; tablet ${tablet.width}x${tablet.length} " +
                    "at ${loc.coords} ops=${tablet.op.toList()}; locs there ${findLocs(TABLET).map { "${it.id}/${it.layer}" }.toList()}; " +
                    seen.joinToString(" | ")
            }
            val texts = BossArenas.scoreboardTexts(3)
            check(texts["pkc_content"] == "3" && texts["gkc_content"] == "3" && texts["pd_content"] == BossArenas.NOT_KEPT) { "$texts" }
            val chestType = findLocTypes { it.internalName == "dt2_stranglewood_lore_chest_6" }.first()
            val chest = placeMapLoc(CHEST, chestType, LocShape.CentrepieceStraight, LocAngle.West)
            player.placeAt(CHEST.translate(0, -1))
            advance(ticks = 2)
            opLabel(chest, chestType.op.toList(), "Search")
            check(saysWithin(CHEST_LINE, OP_TICKS)) { "no chest line: ${waited.joinToString(" | ")}" }
        }

    private fun GameTestScope.gaze(deps: Deps, boss: Npc) {
        BossSpecEngine.alwaysTrigger = true
        BossSpecEngine.forceSpecial = "gaze"
        BossSpecEngine.fired.clear()
        try {
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ "vardorvis:gaze" in BossSpecEngine.fired }, timeoutTicks = 20) {
                holdPlayer()
                "no gaze; ${state(boss)}"
            }
        } finally {
            BossSpecEngine.alwaysTrigger = false
            BossSpecEngine.forceSpecial = null
        }
    }

    /** Each tick's hitpoints lost after [special] is forced, the player held on one tile at full hitpoints. */
    private fun GameTestScope.forced(deps: Deps, boss: Npc, special: String, watch: Int): List<Int> {
        BossSpecEngine.alwaysTrigger = true
        BossSpecEngine.forceSpecial = special
        BossSpecEngine.fired.clear()
        val losses = ArrayList<Int>()
        try {
            boss.opPlayer2(player, deps.ai)
            val spot = player.coords
            advanceUntil({ "vardorvis:$special" in BossSpecEngine.fired }, timeoutTicks = 20) {
                holdPlayer()
                "no $special; ${state(boss)}"
            }
            BossSpecEngine.forceSpecial = null
            BossSpecEngine.alwaysTrigger = false
            repeat(watch) {
                player.placeAt(spot)
                holdPlayer()
                advance(ticks = 1)
                losses += PLAYER_HP - player.hitpoints
            }
        } finally {
            BossSpecEngine.alwaysTrigger = false
            BossSpecEngine.forceSpecial = null
        }
        return losses
    }

    private fun GameTestScope.holdPlayer() {
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
    }

    private fun GameTestScope.allocArena() {
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
    }

    private fun GameTestScope.setUp(at: CoordGrid = SPOT): Npc {
        allocArena()
        player.placeAt(at)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        advance(ticks = 10)
        val boss = spawnNpc(SPAWN, npcTypes.values.first { it.internalName == MAIN })
        boss.infoProtocol = ObservedNpcInfo
        // As if his rocks spawned him (spawn_mode on_entry).
        BossArenas.adopt(boss)
        return boss
    }

    private fun GameTestScope.opLabel(loc: BoundLocInfo, ops: List<String?>, label: String) {
        when (ops.indexOfFirst { it.equals(label, ignoreCase = true) } + 1) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            5 -> player.opLoc5(loc)
            else -> error("no '$label' in $ops")
        }
    }

    /** Each tick's messages while waiting for a line (for the failure message). */
    private val waited = ArrayList<String>()

    /** True if [message] is sent within [ticks] (advance() clears the captured messages each tick). */
    private fun GameTestScope.saysWithin(message: String, ticks: Int): Boolean {
        waited.clear()
        repeat(ticks) { t ->
            holdPlayer()
            advance(ticks = 1)
            val sent = runCatching { assertMessageSent(message) }
            if (sent.isSuccess) return true
            waited += "t$t: ${sent.exceptionOrNull()?.message?.substringAfter("(messages=")} interaction=${player.interaction}"
        }
        return false
    }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} prayer=${player.prayerLvl} at ${player.coords}; vardorvis hp=${boss.hitpoints} " +
            "at ${boss.coords} interaction=${boss.interaction} mode=${boss.mode} fired=${BossSpecEngine.fired}"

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
        const val MAIN = "vardorvis"
        const val AXE = "vardorvis_axe"
        /** His spawn (Wiki pin, specs arena.spawn) and a player tile two west of him. */
        val SPAWN = CoordGrid(1128, 3417)
        val SPOT = CoordGrid(1125, 3417)
        /** The tile west of him (he is 2x2). */
        val BESIDE = CoordGrid(1127, 3417)
        /** His rocks (real map), the entry and exit lands (specs), his tablet and DT2's lore chest 6 (real map). */
        val ROCKS = CoordGrid(1118, 3428)
        val ENTRY_LAND = CoordGrid(1120, 3427)
        val EXIT_LAND = CoordGrid(1117, 3428)
        /** specs/vardorvis.toml stand_ins: the inside rocks, south of the entry land. */
        val INSIDE_ROCKS = CoordGrid(1120, 3426)
        const val FIGHT_TICKS = 60
        val TABLET = CoordGrid(1116, 3426)
        val CHEST = CoordGrid(1113, 3438)
        const val CHEST_LINE = "You search the chest but find nothing."
        /** Asked for to list the tick's messages in a failure. */
        const val NO_SUCH_LINE = "(no such line)"
        const val LOCKED = "You've been injured and can't use protection prayers!"
        const val STRANGLED = "<col=ff3045>The tendrils tighten around you, damaging you in the process!</col>"
        const val PLAYER_HP = 99
        /** Below 570: his gaze and strangle. */
        const val GAZE_HP = 560
        /** Three darts below 130 (Strategies), a tick apart, and their vines 3 ticks later, with room. */
        const val DARTS_HP = 120
        const val DART_TICKS = 12
        const val GAZE_TICKS = 8
        const val QTE_TICKS = 10
        const val OP_TICKS = 10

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
                BossMovesScript::class,
            )
    }
}
