package org.rsmod.content.quests.lunardiplomacy

import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.playthrough.miniquest
import org.rsmod.content.quests.playthrough.playthrough
import org.rsmod.content.quests.playthrough.runPlaythrough
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar Diplomacy's memory trial ([LunarMemoryTrial], Wiki "Where am I?"): the north-western spring
 * onto the Ethereal Guide's island, the guide's talk, a false dream puff that drops you back to the
 * start, a diagonal jump refused, then the Wiki's path 1 across the chasm to the far edge:
 * `lunar_floor_prog` 1, back at the centre, and the memory lesson told to the Ethereal Being.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LunarMemoryTrialTest {
    class DreamScript @Inject constructor(private val hooks: LunarHooks) : PluginScript() {
        override fun ScriptContext.startup() {
            with(hooks) { bindScenes(LD) }
        }
    }

    @Test
    fun GameTestState.`the dream puffs cross on the remembered path`() =
        runPlaythrough(
            playthrough(LD, DreamScript::class) {
                expectLoginRelocation(
                    1720..1845,
                    5050..5120,
                    WAKE,
                    "Wiki: logging out wakes you",
                    level = 2,
                )
                forceState(LunarHooks.TRIALS)
                standAt(CENTRE_SIDE, teleport = true)
                locOp("quest_lunar_spring_jump_multi", "Step-on", near = CENTRE_SPRING, radius = 1)
                expectNear(ISLAND, radius = 2)
                talk("lunar_moon_dream_jumping_game_man", at = GUIDE)
                // Pin the Wiki's path 1 (facing north, columns west to east as row masks).
                setVarbit("lunar_floor_col_a", 59)
                setVarbit("lunar_floor_col_b", 42)
                setVarbit("lunar_floor_col_c", 46)
                setVarbit("lunar_floor_col_d", 224)
                // Onto the first puff from the island's rim, then a false one: back to the start.
                jump(puff(0, 0), from = RIM)
                locOp(PUFF, "Jump-to", near = puff(1, 0), radius = 1, from = puff(0, 0))
                expectNear(ISLAND, radius = 2)
                expectVarbit("lunar_floor_prog", 0)
                // Diagonal jumps are refused (Wiki box).
                jump(puff(0, 0), from = RIM)
                locOp(
                    PUFF,
                    "Jump-to",
                    near = puff(1, 1),
                    radius = 1,
                    from = puff(0, 0),
                    expectDialogue = true,
                )
                expectNear(puff(0, 0), radius = 0)
                // Path 1, then the far platform edge.
                var at = puff(0, 0)
                for ((col, row) in PATH_1) {
                    val next = puff(col, row)
                    jump(next, from = at)
                    at = next
                }
                locOp(
                    "quest_lunar_jumpgame_edge_dummy",
                    "Jump-to",
                    near = CoordGrid(1740, 5083, 2),
                    radius = 1,
                    from = at,
                    expectDialogue = true,
                )
                expectVarbit("lunar_floor_prog", 1)
                expectVarbit("lunar_floor_col_a", 0)
                expectNear(CoordGrid(1752, 5094, 2), radius = 1)
                talk("lunar_moon_dream_man", at = BEING, scripted = true)
                expectHeard("loads of platforms")
            }
        )

    private companion object {
        val LD = miniquest("Lunar Diplomacy", "lunar_quest_main", 190)
        const val PUFF = "quest_lunar_dream_puff_platform_multi"
        val WAKE = CoordGrid(2073, 3911, 0)
        val BEING = CoordGrid(1761, 5088, 2)
        val CENTRE_SPRING = CoordGrid(1751, 5095, 2)
        val CENTRE_SIDE = CoordGrid(1752, 5094, 2)
        val ISLAND = CoordGrid(1735, 5113, 2)
        val GUIDE = CoordGrid(1734, 5111, 2)
        val RIM = CoordGrid(1731, 5109, 2)

        /** Path 1 after its first puff, as (column, row) from the north-west. */
        val PATH_1 =
            listOf(
                0 to 1,
                1 to 1,
                2 to 1,
                2 to 2,
                2 to 3,
                1 to 3,
                0 to 3,
                0 to 4,
                0 to 5,
                1 to 5,
                2 to 5,
                3 to 5,
                3 to 6,
                3 to 7,
            )

        fun puff(col: Int, row: Int): CoordGrid = CoordGrid(1731 + 3 * col, 5106 - 3 * row, 2)
    }
}

private fun org.rsmod.content.quests.playthrough.PlaythroughBuilder.jump(
    to: CoordGrid,
    from: CoordGrid,
) {
    locOp("quest_lunar_dream_puff_platform_multi", "Jump-to", near = to, radius = 1, from = from)
    expectNear(to, radius = 0)
}
