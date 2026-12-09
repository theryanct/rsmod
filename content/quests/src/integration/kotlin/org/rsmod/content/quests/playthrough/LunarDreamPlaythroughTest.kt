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
 * Lunar Diplomacy's dream world ([LunarHooks]), bound by a test script so it runs without the spec:
 * light the brazier (160), the soaked kindling in full Lunar gear into the dream (165), the
 * Ethereal Being (170), and "My life" back to Lunar Isle. A login in the dream wakes you by the
 * brazier (Wiki), declared as a login relocation.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LunarDreamPlaythroughTest {
    class DreamScript @Inject constructor(private val hooks: LunarHooks) : PluginScript() {
        override fun ScriptContext.startup() {
            with(hooks) { bindScenes(LD) }
        }
    }

    @Test
    fun GameTestState
        .`brazier and kindling take you into the dream, the being starts the trials`() =
        runPlaythrough(
            playthrough(LD, DreamScript::class) {
                expectLoginRelocation(
                    1720..1845,
                    5050..5120,
                    WAKE,
                    "Wiki: logging out wakes you",
                    level = 2,
                )
                forceState(LunarHooks.ENTER_DREAM)
                setLevel("defence", 99) // the Lunar gear's wear levels
                setLevel("magic", 99)
                for (gear in GEAR) {
                    give(gear)
                    wear(gear)
                }
                give("tinderbox")
                give("lunar_moonclan_kindling_soaked")
                standAt(WAKE, teleport = true)
                // Kindling before the fire: the Wiki's box, and nothing happens.
                useOnLoc(
                    "lunar_moonclan_kindling_soaked",
                    "lunar_moonclan_brazier_multi",
                    near = BRAZIER,
                    expectDialogue = true,
                )
                expectState(LunarHooks.ENTER_DREAM)
                useOnLoc("tinderbox", "lunar_moonclan_brazier_multi", near = BRAZIER)
                expectVarbit("lunar_brazier_lit", 1)
                useOnLoc(
                    "lunar_moonclan_kindling_soaked",
                    "lunar_moonclan_brazier_multi",
                    near = BRAZIER,
                    expectDialogue = true,
                )
                expectState(LunarHooks.MET_BEING)
                expectNotCarrying("lunar_moonclan_kindling_soaked")
                expectNear(CoordGrid(1761, 5085, 2), radius = 2, walkable = true)
                talk("lunar_moon_dream_man", at = BEING, scripted = true)
                expectState(LunarHooks.TRIALS)
                locOp(
                    "lunar_dream_dream_plinth",
                    "Read",
                    near = PLINTH,
                    options = listOf("Yes"),
                    expectDialogue = true,
                )
                expectNear(WAKE, radius = 2, walkable = true)
            }
        )

    private companion object {
        val LD = miniquest("Lunar Diplomacy", "lunar_quest_main", 190)
        val BRAZIER = CoordGrid(2072, 3911, 0)
        val WAKE = CoordGrid(2074, 3911, 0)
        val BEING = CoordGrid(1761, 5088, 2)
        val PLINTH = CoordGrid(1759, 5087, 2)
        val GEAR =
            listOf(
                "lunar_helmet",
                "lunar_torso",
                "lunar_legs",
                "lunar_gloves",
                "lunar_boots",
                "lunar_cape",
                "lunar_amulet",
                "lunar_ring",
                "lunar_moonclan_liminal_staff",
            )
    }
}
