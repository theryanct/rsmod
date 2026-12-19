package org.rsmod.content.quests.lunardiplomacy

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/**
 * Lunar Diplomacy's saved progress numbers in the Kotlin code mean what Quest Helper's LunarDiplomacy.java says: a step
 * the player does next. The other numbers are set by the spec (lunar_diplomacy.toml) and aren't pinned here:
 * tools/quest-check/progress_tests_allow.tsv lists them.
 */
class LunarProgressTest {
    @Test
    fun `lunar diplomacy's kotlin follows quest helper`() =
        pinned(
            "lunardiplomacy",
            LunarIsleHooks.SEAL_GIVEN to "talkToLokarAgain",
            LunarIsleHooks.ARRIVED to "enterTown",
            LunarIsleHooks.IN_TOWN to "talkToOneiromancer",
            LunarIsleHooks.SUIT_STAGE to "bringItemsToOneiromancer",
            LunarHooks.ENTER_DREAM to "lightBrazier",
            LunarHooks.MET_BEING to "talkToEthereal",
            LunarHooks.TRIALS to "startTreeChallenge",
            LunarHooks.FIGHT_ME to "fightMe",
            LunarHooks.WAKE_TO_REPORT to "finishQuest",
        )
}
