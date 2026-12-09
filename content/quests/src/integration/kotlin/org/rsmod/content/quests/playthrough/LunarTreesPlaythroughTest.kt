package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.lunardiplomacy.LunarHooks
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar Diplomacy's logging race (LunarTreesTrial): the Ethereal Perceptive hands an axeless player
 * a bronze axe, the player chops twenty Dream logs from a west tree and deposits them on their own
 * pile before he gets to twenty (Quest Helper: `lunar_tree_prog` 1), and lands back at the centre.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LunarTreesPlaythroughTest {
    class DreamScript @Inject constructor(private val hooks: LunarHooks) : PluginScript() {
        override fun ScriptContext.startup() {
            with(hooks) { bindScenes(LD) }
        }
    }

    @Test
    fun GameTestState.`chop and deposit twenty logs before the Ethereal Perceptive`() =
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
                // 7 slots taken + the bronze axe: exactly 20 free, so the chop stops at 20 logs.
                give("bones", 7)
                standAt(STAND, teleport = true)
                // Before the race: the trees are his to hand out.
                locOp("lunar_dream_dream_tree", "Chop", near = OWN_TREE, expectDialogue = true)
                expectNotCarrying("lunar_dream_logs")
                talk(
                    "lunar_moon_dream_trees_game_man",
                    at = PERCEPTIVE,
                    options = listOf("Ok, let's go!"),
                    scripted = true,
                )
                expectCarrying("bronze_axe")
                expectVarbit("lunar_tree_playing", 1)
                locOp("lunar_dream_dream_tree", "Chop", near = OWN_TREE)
                expectCarrying("lunar_dream_logs", 20)
                locOp(
                    "lunar_dream_logplay_multi",
                    "Deposit",
                    near = OWN_PILE,
                    expectDialogue = true,
                )
                expectVarbit("lunar_tree_prog", 1)
                expectVarbit("lunar_tree_playing", 0)
                expectNotCarrying("lunar_dream_logs")
                expectNear(CENTRE_PLATFORM, radius = 2, walkable = true)
            }
        )

    private companion object {
        val LD = miniquest("Lunar Diplomacy", "lunar_quest_main", 190)
        val WAKE = CoordGrid(2073, 3911, 0)
        val PERCEPTIVE = CoordGrid(1765, 5112, 2)
        val STAND = CoordGrid(1764, 5111, 2)
        val OWN_TREE = CoordGrid(1751, 5114, 2)
        val OWN_PILE = CoordGrid(1759, 5110, 2)
        val CENTRE_PLATFORM = CoordGrid(1764, 5098, 2)
    }
}
