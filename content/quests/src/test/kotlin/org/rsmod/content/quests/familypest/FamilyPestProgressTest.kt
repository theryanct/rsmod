package org.rsmod.content.quests.familypest

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned
import org.rsmod.content.quests.framework.spec.QuestSpecs

/**
 * Family Pest's saved progress numbers mean what Quest Helper's say. The spec writes them: Dimintheis' "I want to help!"
 * sets [FamilyPest.STARTED] (visit the three sons), all three visited or "Refuse" sets [FamilyPest.COINS_ASKED] (back
 * to him with 500,000 coins), paying completes it. FamilyPestPlaythroughTest reaches both numbers in game.
 */
class FamilyPestProgressTest {
    @Test
    fun `the sons and the coins follow quest helper`() =
        pinned(
            "familypest",
            FamilyPest.STARTED to "talkToAvan",
            FamilyPest.COINS_ASKED to "talkToDimintheis2",
        )

    @Test
    fun `the spec sets the pinned numbers`() {
        val spec = QuestSpecs.load(FamilyPest.SPEC)
        val options = spec.talks.flatMap { it.options.entries }.associate { it.key to it.value }
        assertEquals(listOf("set_state:${FamilyPest.STARTED}"), options["Oh come on, however menial, I want to help!"])
        assertEquals(listOf("set_state:${FamilyPest.COINS_ASKED}"), options["Refuse"])
    }
}
