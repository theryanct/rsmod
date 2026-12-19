package org.rsmod.content.quests.legends

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/** Legends' Quest's saved progress numbers for Radimus's four training sessions mean what Quest Helper's say. */
class LegendsProgressTest {
    @Test
    fun `the training sessions follow quest helper`() =
        pinned(
            "legendsquest",
            LegendsQuest.IN_GUILD to "talkToRadimusInGuild",
            LegendsQuest.TRAINED_ONCE to "talkToRadimusInGuild",
            LegendsQuest.TRAINED_TWICE to "talkToRadimusInGuild",
            LegendsQuest.TRAINED_THRICE to "talkToRadimusInGuild",
            LegendsQuest.TRAINED to "talkToRadimusInGuildAgain",
        )
}
