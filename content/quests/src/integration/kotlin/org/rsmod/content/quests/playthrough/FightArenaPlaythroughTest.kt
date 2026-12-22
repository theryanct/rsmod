package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.fightarena.FightArena
import org.rsmod.content.quests.fightarena.FightArena.Companion.FIGHT_ARENA
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.map.CoordGrid

/**
 * Fight Arena, one step per OSRS Wiki Quick guide step: Lady Servil, the Khazard armour chest, the
 * Head Guard, the Khali brew, the cell keys, Sammy's cell, the four fights and back to Lady Servil.
 * Npc coords are the world spawns; loc coords the Wiki map's.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class FightArenaPlaythroughTest {
    /** silent_progress_npcs.py: before the Head Guard mentions Khali brew the barman said nothing. */
    @Test
    fun GameTestState.`the khazard barman talks before the khali brew stage`() =
        runPlaythrough(
            playthrough(FIGHT_ARENA, FightArena::class) {
                forceState(FightArena.STARTED)
                talk("khazard_barman", at = BARMAN, options = listOf("I'm good, thanks."))
                expectState(FightArena.STARTED)
            }
        )

    /**
     * The opponent gone while you're online on the arena floor (his 1,000-tick spawn timed out: a
     * long fight, AFK): the same state as SCORPION_DOWN with no bouncer. Trying the inside door
     * sends him in again instead of leaving you stuck.
     */
    @Test
    fun GameTestState.`fight arena door sends the opponent in again after he times out`() =
        runPlaythrough(
            playthrough(FIGHT_ARENA, FightArena::class) {
                forceState(FightArena.SCORPION_DOWN)
                standAt(INSIDE_DOOR, teleport = true)
                expectNpc("arena_bouncer", near = OPPONENT, radius = 16, present = false)
                locOp(
                    "fightarena_door2",
                    "Open",
                    near = ARENA_DOOR,
                    from = INSIDE_DOOR,
                    options = listOf("No."), // "Are you sure you want to leave?"
                    expectDialogue = true,
                )
                expectNpc("arena_bouncer", near = OPPONENT, radius = 16)
                expectState(FightArena.SCORPION_DOWN)
            }
        )

    /**
     * rsmod-backlog#1411: after Khazard the door lets you out from its arena-side tiles. Strict play (run 50642729724)
     * walked to 2605,3152, west of the diagonal door: arena floor on the real map, but outside the old arena box, so
     * the door said "The door is securely locked." and there was no way back to Lady Servil.
     */
    @Test
    fun GameTestState.`fight arena door lets you out after khazard from west of the door`() = leaveAfterKhazard(WEST_OF_DOOR)

    @Test
    fun GameTestState.`fight arena door lets you out after khazard from north of the door`() = leaveAfterKhazard(INSIDE_DOOR)

    private fun GameTestState.leaveAfterKhazard(from: CoordGrid) =
        runPlaythrough(
            playthrough(FIGHT_ARENA, FightArena::class) {
                forceState(FightArena.KHAZARD_DOWN)
                standAt(from, teleport = true)
                locOp("fightarena_door2", "Open", near = ARENA_DOOR, from = from)
                expectNotHeard("The door is securely locked.")
                expectNear(OUTSIDE_DOOR, radius = 1, walkable = true)
                expectState(FightArena.KHAZARD_DOWN)
            }
        )

    @Test
    fun GameTestState.`fight arena playthrough`() =
        runPlaythrough(
            playthrough(
                FIGHT_ARENA,
                FightArena::class,
                NpcHitScript::class,
                NpcDeathScript::class,
                TempSpawnsScript::class,
            ) {
                // The arena's beasts come straight at the player.
                for (stat in listOf("attack", "strength", "defence", "hitpoints")) setLevel(stat, 99)
                // Starting the quest: Lady Servil, north-east of the gnome maze.
                talk("lady_servil", at = LADY, options = listOf("Yes."))
                expectState(FightArena.STARTED)
                // The chest in the north-eastern house: Khazard armour.
                locOp("arena_guard_chest_shut", "Search", near = CHEST)
                expectState(FightArena.ARMOUR)
                expectCarrying("khazard_helmet")
                expectCarrying("khazard_platemail")
                wear("khazard_helmet")
                wear("khazard_platemail")
                // Inside the arena: the Head Guard wants a decent drink.
                talk("arena_guard2", at = HEAD_GUARD)
                expectState(FightArena.HEARD_BREW)
                // The Khazard barman's Khali brew, five coins.
                give("coins", 5)
                talk(
                    "khazard_barman",
                    at = BARMAN,
                    options = listOf("I'd like a Khali brew please."),
                )
                expectState(FightArena.BREW)
                expectCarrying("khali_brew")
                expectNotCarrying("coins")
                // Back to the Head Guard for the keys.
                talk("arena_guard2")
                expectState(FightArena.KEYS)
                expectCarrying("khazard_cellkeys")
                expectNotCarrying("khali_brew")
                // The keys on Sammy's cell (the north-eastern one).
                useOnLoc(
                    "khazard_cellkeys",
                    "arena_jeremydoor",
                    near = SAMMY_CELL,
                    radius = 3,
                    expectDialogue = true,
                )
                expectState(FightArena.SAMMY_FREE)
                // The battles: the Khazard Ogre.
                killSpawned("arena_ogre", near = OPPONENT)
                expectState(FightArena.OGRE_DOWN)
                // QH 8 talkToKhazard: General Khazard appears by the arena door (the auto-relog
                // despawned him: the door brings him back) and has you taken to the cells.
                locOp("fightarena_door2", "Open", near = ARENA_DOOR)
                expectState(FightArena.OGRE_DOWN)
                talk("shadow_maj_khazard", at = KHAZARD, scripted = true)
                expectState(FightArena.JAILED)
                // In the cell: Hengrad starts the next fight.
                talk("hengrad", at = HENGRAD)
                expectState(FightArena.JAILED)
                killSpawned("arena_scorpion", near = OPPONENT)
                expectState(FightArena.SCORPION_DOWN)
                // A logout mid-fight takes the bouncer away: back on the arena floor he's sent in again.
                relog()
                expectNpc("arena_bouncer", near = OPPONENT, radius = 16)
                relogHere()
                expectNpc("arena_bouncer", near = OPPONENT, radius = 16)
                killSpawned("arena_bouncer", near = OPPONENT)
                expectState(FightArena.BOUNCER_DOWN)
                killSpawned("general_khazard", near = OPPONENT)
                expectState(FightArena.KHAZARD_DOWN)
                // Return to Lady Servil.
                talk("lady_servil")
                expectComplete()
                expectCarrying("coins", 1000)
            }
        )

    private companion object {
        val LADY = coords("0_40_49_6_63")
        val HEAD_GUARD = coords("0_40_49_56_8")
        val BARMAN = coords("0_40_49_8_8")
        val HENGRAD = coords("0_40_49_40_8")
        /** The off-duty guard's armour chest (Quick guide map). */
        val CHEST = CoordGrid(2613, 3190, 0)
        /** Sammy's cell, the north-eastern one (Wiki map). */
        val SAMMY_CELL = CoordGrid(2616, 3168, 0)
        /** Quest Helper's talkToKhazard tile, and the arena door (cache map). */
        val KHAZARD = CoordGrid(2605, 3153, 0)
        val ARENA_DOOR = CoordGrid(2606, 3152, 0)
        /** Where the quest spawns each arena opponent. */
        val OPPONENT = CoordGrid(2597, 3156, 0)
        val INSIDE_DOOR = CoordGrid(2605, 3153, 0)
        /** Arena floor west of the diagonal door (real map), where strict play stood (#1411). */
        val WEST_OF_DOOR = CoordGrid(2605, 3152, 0)
        /** The door's outside tiles: 2607,3152 and 2606,3151. */
        val OUTSIDE_DOOR = CoordGrid(2607, 3151, 0)
    }
}
