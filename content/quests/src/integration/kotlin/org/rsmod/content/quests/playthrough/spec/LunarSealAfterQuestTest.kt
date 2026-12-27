package org.rsmod.content.quests.playthrough.spec

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy.Companion.LUNAR_DIPLOMACY

/**
 * Brundt after Lunar Diplomacy (Wiki transcript "Talking to Brundt the Chieftain after the quest"): a player with no
 * Seal of Passage gets another ("Ok, here you go."), one who has it gets none. Without it the Moon Clan turns them
 * off Lunar Isle (LunarIsleHooks' SealCheck), which Dream Mentor and Dragon Slayer II need.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LunarSealAfterQuestTest {
    @Test
    fun GameTestState.`brundt gives a lost seal of passage back after the quest`() =
        runSpecPlaythrough("lunar_diplomacy", LUNAR_DIPLOMACY, LunarDiplomacy::class) { spec ->
            // The finished quest, its seal lost: not a roll, the stage a player who finished it has.
            forceState(LUNAR_DIPLOMACY.complete)
            expectNotCarrying(SEAL)
            talk("viking_brundt_child", at = spec.npcAt("viking_brundt_child"))
            expectHeard("Ok, here you go.")
            expectCarrying(SEAL, 1)
        }

    @Test
    fun GameTestState.`brundt gives no second seal of passage to a player who has one`() =
        runSpecPlaythrough("lunar_diplomacy", LUNAR_DIPLOMACY, LunarDiplomacy::class) { spec ->
            forceState(LUNAR_DIPLOMACY.complete)
            give(SEAL)
            talk("viking_brundt_child", at = spec.npcAt("viking_brundt_child"))
            expectHeard("No worries. I am pleased I could help.")
            expectCarrying(SEAL, 1)
        }

    private companion object {
        const val SEAL = "lunar_seal_of_passage"
    }
}
