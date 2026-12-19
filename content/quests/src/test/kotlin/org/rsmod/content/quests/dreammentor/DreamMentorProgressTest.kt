package org.rsmod.content.quests.dreammentor

import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.opentest4j.AssertionFailedError
import org.rsmod.content.quests.framework.pinned

/**
 * Dream Mentor's saved progress numbers mean what Quest Helper's DreamMentor.java says: the step the player does next.
 * Not pinned: 6 and 8, which we skip (feeding and talking wake him in one go), and 22, which only old saves hold.
 */
class DreamMentorProgressTest {
    @Test
    fun `dream mentor follows quest helper`() =
        pinned(
            "dreammentor",
            DreamMentorHooks.STARTED to "talkToCyrisus",
            DreamMentorHooks.FEEDING to "feed4Food",
            DreamMentorHooks.AWAKE to "feed4Food2",
            DreamMentorHooks.SITTING to "feed6Food",
            DreamMentorHooks.NAMED to "talkToCyrisus4",
            DreamMentorHooks.ARMAMENT to "talkToJack",
            DreamMentorHooks.RESTORED to "talkAfterHelping",
            DreamMentorHooks.LEFT_CAVE to "talkToOneiromancer",
            DreamMentorHooks.POTION to "fillVialWithWater",
            DreamMentorHooks.CONQUERED to "returnToOneiromancer",
        )

    /** Until 2026-12-19 the vial came with 22, where Quest Helper still sends the player to the Oneiromancer. */
    @Test
    fun `the vial's old number is caught`() {
        assertThrows(AssertionFailedError::class.java) { pinned("dreammentor", 22 to "fillVialWithWater") }
    }
}
