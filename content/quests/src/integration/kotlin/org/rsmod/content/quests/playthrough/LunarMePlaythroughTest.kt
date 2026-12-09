package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.lunardiplomacy.LunarHooks
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar Diplomacy's final dream challenge (LunarMeFight), bound through [LunarHooks] by a test
 * script: at 175 the Ethereal Being sends you to the arena ("Of course. I'm ready."), Me (a
 * personal temp spawn, the male mirror for the default body type) dies (-> 180, Quest Helper), you
 * land back by the Being, who sends you to "My life".
 */
@Execution(ExecutionMode.SAME_THREAD)
class LunarMePlaythroughTest {
    class DreamScript @Inject constructor(private val hooks: LunarHooks) : PluginScript() {
        override fun ScriptContext.startup() {
            with(hooks) { bindScenes(LD) }
        }
    }

    @Test
    fun GameTestState.`the being sends you to fight me, me's defeat moves the quest to 180`() =
        runPlaythrough(
            playthrough(LD, DreamScript::class, TempSpawnsScript::class) {
                expectLoginRelocation(
                    1720..1845,
                    5050..5120,
                    WAKE,
                    "Wiki: logging out wakes you",
                    level = 2,
                )
                forceState(LunarHooks.FIGHT_ME)
                standAt(ARRIVAL, teleport = true)
                talk(
                    "lunar_moon_dream_man",
                    at = BEING,
                    options = listOf("Of course. I'm ready."),
                    scripted = true,
                )
                expectNear(ARENA, radius = 2, walkable = true)
                npcKilled("quest_lunar_mirror_of_player", at = ME, scripted = true)
                expectState(LunarHooks.WAKE_TO_REPORT)
                expectNear(ARRIVAL, radius = 2, walkable = true)
                talk("lunar_moon_dream_man", at = BEING, scripted = true)
                expectState(LunarHooks.WAKE_TO_REPORT)
            }
        )

    private companion object {
        val LD = miniquest("Lunar Diplomacy", "lunar_quest_main", 190)
        val WAKE = CoordGrid(2073, 3911, 0)
        val ARRIVAL = CoordGrid(1761, 5085, 2)
        val BEING = CoordGrid(1761, 5088, 2)
        val ARENA = CoordGrid(1829, 5087, 2)
        val ME = CoordGrid(1823, 5087, 2)
    }
}
