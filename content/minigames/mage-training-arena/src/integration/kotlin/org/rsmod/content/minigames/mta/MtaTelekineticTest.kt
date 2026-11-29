package org.rsmod.content.minigames.mta

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.setMinigamePointMultiplier
import org.rsmod.api.player.interact.NpcTInteractions
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.runes.combo.ComboRuneRepository
import org.rsmod.api.spells.runes.combo.ComboRuneScript
import org.rsmod.api.spells.runes.compact.CompactRuneRepository
import org.rsmod.api.spells.runes.compact.CompactRuneScript
import org.rsmod.api.spells.runes.fake.FakeRuneRepository
import org.rsmod.api.spells.runes.fake.FakeRuneScript
import org.rsmod.api.spells.runes.staves.StaffSubstituteRepository
import org.rsmod.api.spells.runes.staves.StaffSubstituteScript
import org.rsmod.api.spells.runes.subs.RuneSubstituteRepository
import org.rsmod.api.spells.runes.subs.RuneSubstituteScript
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneRepository
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.minigames.mta.MtaTelekineticScript
import org.rsmod.content.skills.magic.utility.MagicUtilityScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.comp.UnpackedComponentType
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varp.VarpLifetime
import org.rsmod.map.CoordGrid

/**
 * The Telekinetic Theatre end to end on maze 0 (level 0, floor 3338..3347 x 9675..9684, pad
 * 3342,9684, start 3343,9680): Telekinetic Grab from the north side pulls the statue north to the
 * wall; a solve credits points through the minigame point multiplier; the fifth maze pays the
 * bonus; leaving drops the maze but keeps the streak.
 */
class MtaTelekineticTest {
    @Test
    fun GameTestState.`telegrab from the north side slides the statue north to the wall`() =
        runSpellTest { deps ->
            val telegrab = telegrabButton()
            println("MTA TELE: telegrab TgtNpc=${telegrab.hasEvent(IfEvent.TgtNpc)}")
            // The client only lets the spell target npcs when the cache component allows it.
            assertTrue(telegrab.hasEvent(IfEvent.TgtNpc)) { "magic_spellbook:telegrab has no TgtNpc event" }
            enterMaze(NORTH_SIDE, varbit(STREAK_VARBIT))
            val statue = statue(deps.npcs)
            assertEquals(START, statue.coords)

            cast(deps, statue, telegrab)
            advanceUntil({ statue.coords == NORTH_WALL }, timeoutTicks = 15) {
                "Statue at ${statue.coords}, expected $NORTH_WALL"
            }
            advance(ticks = 2)
            assertEquals(NORTH_WALL, statue.coords)
            assertTrue(statue.isSlotAssigned)
            // The test player's rune use depends on the rune settings; the spell's own tests cover it.
            println("MTA TELE: laws left after the cast ${player.inv.count(obj("lawrune"))}")
        }

    @Test
    fun GameTestState.`solving credits points through minigamePoints`() =
        runSpellTest { deps ->
            val telegrab = telegrabButton()
            enterMaze(PAD_SIDE, varbit(STREAK_VARBIT))
            val statue = statue(deps.npcs)
            // One pull north from (3342,9681) lands on the pad.
            statue.telejump(ONE_FROM_PAD)
            player.setMinigamePointMultiplier(MULTIPLIER)
            val points = varbit(POINTS_TELE_VARBIT)
            val before = player.vars[points]
            val xpBefore = player.statMap.getXP(stats.magic)

            cast(deps, statue, telegrab)
            advanceUntil({ player.vars[varbit(SOLVED_VARBIT)] == 1 }, timeoutTicks = 15) {
                "Maze not solved; statue at ${statue.coords}"
            }
            println("MTA TELE: points $before -> ${player.vars[points]}, xp +${player.statMap.getXP(stats.magic) - xpBefore}")
            // 2 base points x the 5x multiplier: the credit goes through minigamePoints once.
            assertEquals(before + POINTS * MULTIPLIER, player.vars[points])
            val streakNow: Int = player.vars[varbit(STREAK_VARBIT)] % STREAK_MOD
            assertEquals(1, streakNow)
            assertTrue(player.statMap.getXP(stats.magic) - xpBefore >= SOLVE_XP)
            // The statue became the freed guardian on the pad.
            assertTrue(deps.npcs.any { it.coords == PAD && it.type.internalName == FREED })
            assertFalse(statue.isSlotAssigned)
        }

    @Test
    fun GameTestState.`the fifth maze pays the bonus and resets the streak`() =
        runSpellTest { deps ->
            val telegrab = telegrabButton()
            // Four mazes solved already (streak bits 0-2), maze 0 saved (bits 3-6 = index + 1).
            player.setVarBit(varbit(STREAK_VARBIT), 4 or (1 shl MAZE_SHIFT))
            enterMaze(PAD_SIDE, varbit(STREAK_VARBIT), saved = false)
            val statue = statue(deps.npcs)
            statue.telejump(ONE_FROM_PAD)
            player.setMinigamePointMultiplier(MULTIPLIER)
            player.runEnergy = 0
            val points = varbit(POINTS_TELE_VARBIT)
            val before = player.vars[points]

            cast(deps, statue, telegrab)
            advanceUntil({ player.vars[varbit(SOLVED_VARBIT)] == 1 }, timeoutTicks = 15) {
                "Maze not solved; statue at ${statue.coords}"
            }
            println("MTA TELE: bonus points $before -> ${player.vars[points]}")
            // (2 + 8) base points x 5, one credit.
            assertEquals(before + BONUS_POINTS * MULTIPLIER, player.vars[points])
            val streakNow: Int = player.vars[varbit(STREAK_VARBIT)] % STREAK_MOD
            assertEquals(0, streakNow)
            // The cast's own law rune may or may not be used (rune settings); the bonus adds 10.
            val laws = player.inv.count(obj("lawrune"))
            println("MTA TELE: laws after the bonus $laws")
            assertTrue(laws in BONUS_LAWS..BONUS_LAWS + 1) { "laws=$laws" }
            assertEquals(RUN_MAX, player.runEnergy)
        }

    @Test
    fun GameTestState.`leaving drops the maze and keeps the streak, all on perm varps`() =
        runSpellTest { deps ->
            val streak = varbit(STREAK_VARBIT)
            // The maze progress and streak survive a logout only on perm varps.
            assertEquals(VarpLifetime.Perm, streak.baseVar.scope)
            assertEquals(VarpLifetime.Perm, varbit(SOLVED_VARBIT).baseVar.scope)
            assertEquals(VarpLifetime.Perm, varbit(POINTS_TELE_VARBIT).baseVar.scope)

            player.setVarBit(streak, 3 or (1 shl MAZE_SHIFT))
            enterMaze(NORTH_SIDE, varbit(STREAK_VARBIT), saved = false)
            val statue = statue(deps.npcs)
            player.setVarBit(varbit(SOLVED_VARBIT), 1)

            player.teleport(LOBBY)
            advance(ticks = 2)
            assertFalse(statue.isSlotAssigned)
            assertTrue(deps.npcs.none { it.type.internalName == STATUE })
            val kept: Int = player.vars[streak] % STREAK_MOD
            val saved: Int = player.vars[streak] / (1 shl MAZE_SHIFT)
            assertEquals(3, kept)
            assertEquals(0, saved)
            assertEquals(0, player.vars[varbit(SOLVED_VARBIT)])
        }

    private fun GameTestState.runSpellTest(body: GameTestScope.(Deps) -> Unit) =
        runInjectedGameTest(
            Deps::class,
            SpellTestModule,
            MtaTelekineticScript::class,
            MagicUtilityScript::class,
            ComboRuneScript::class,
            CompactRuneScript::class,
            FakeRuneScript::class,
            StaffSubstituteScript::class,
            RuneSubstituteScript::class,
            UnlimitedRuneScript::class,
        ) {
            body(it)
        }

    /** Allocates the maze room and stands the player at [at] with maze 0 saved (as the portal). */
    private fun GameTestScope.enterMaze(at: CoordGrid, streak: VarBitType, saved: Boolean = true) {
        for (x in ROOM_MIN.x..ROOM_MAX.x step 8) {
            for (z in ROOM_MIN.z..ROOM_MAX.z step 8) allocZoneCollision(CoordGrid(x, z, 0))
        }
        if (saved) player.setVarBit(streak, 1 shl MAZE_SHIFT)
        player.clearInv()
        player.setBaseLevel(stats.magic, 99)
        player.setCurrentLevel(stats.magic, 99)
        player.teleport(at)
        advance(ticks = 2)
    }

    private fun GameTestScope.statue(npcs: NpcList): Npc =
        npcs.firstOrNull { it.type.internalName == STATUE } ?: error("No statue spawned")

    private fun GameTestState.telegrabButton(): UnpackedComponentType =
        cacheTypes.components.values.first { it.internalName == "magic_spellbook:telegrab" }

    private fun GameTestScope.cast(deps: Deps, statue: Npc, button: UnpackedComponentType) {
        addObjs(obj("airrune"), 1)
        addObjs(obj("lawrune"), 1)
        // The spell-on-npc click (OpNpcT) without the client plumbing: Ap range + line of sight.
        deps.npcT.interact(player, statue, button, -1, null)
    }

    private fun GameTestScope.addObjs(type: UnpackedObjType, count: Int) {
        val slot = player.inv.indices.first { player.inv[it] == null }
        player.inv[slot] = InvObj(type, count)
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private fun GameTestState.varbit(id: Int): VarBitType = cacheTypes.varbits.getValue(id)

    class Deps @Inject constructor(val npcT: NpcTInteractions, val npcs: NpcList)

    /** The live server's spell and rune bindings (the test injector has neither by default). */
    private object SpellTestModule : AbstractModule() {
        override fun configure() {
            install(MagicSpellModule())
            bind(ComboRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(CompactRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(FakeRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(RuneSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(StaffSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(UnlimitedRuneRepository::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private companion object {
        const val STATUE = "magictraining_guard_maze_incomplete"
        const val FREED = "magictraining_guard_maze_complete"

        val START = CoordGrid(3343, 9680, 0)
        val PAD = CoordGrid(3342, 9684, 0)
        val ONE_FROM_PAD = CoordGrid(3342, 9681, 0)
        /** The start pulled north stops against the north wall. */
        val NORTH_WALL = CoordGrid(3343, 9684, 0)
        /** On the walkway north of the floor (not a corner). */
        val NORTH_SIDE = CoordGrid(3343, 9686, 0)
        val PAD_SIDE = CoordGrid(3342, 9686, 0)
        val ROOM_MIN = CoordGrid(3330, 9670, 0)
        val ROOM_MAX = CoordGrid(3358, 9694, 0)
        /** In front of the Telekinetic portal in the lobby. */
        val LOBBY = CoordGrid(3363, 3316, 0)

        const val MULTIPLIER = 5
        const val POINTS = 2
        const val BONUS_POINTS = 10
        const val BONUS_LAWS = 10
        const val SOLVE_XP = 250
        const val RUN_MAX = 10_000
        const val STREAK_MOD = 8
        const val MAZE_SHIFT = 3

        /** magictraining_points_tele (unnamed cache varbit 1485, named by MTA core). */
        const val POINTS_TELE_VARBIT = 1485
        const val STREAK_VARBIT = 1498
        const val SOLVED_VARBIT = 1509
    }
}
