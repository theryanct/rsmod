package org.rsmod.content.quests.taleoftherighteous

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/**
 * The quest's saved progress numbers mean what Quest Helper's TaleOfTheRighteous.java says, but for one: the solved puzzle saves
 * 3, where Quest Helper has the skeleton, our next step, at 4 (rsmod-backlog#1367).
 */
class TotrProgressTest {
    @Test
    fun `the quest follows quest helper`() =
        pinned(
            "taleoftherighteous",
            TaleOfTheRighteous.STARTED to "teleportToArchive",
            TaleOfTheRighteous.PRISON to "attackWithRangedTrueStep",
            TaleOfTheRighteous.SKELETON to "talkToPhileasAgain",
            TaleOfTheRighteous.TOLD_PHILEAS to "talkToShiro",
            TaleOfTheRighteous.APPROVED to "talkToDuffy",
            TaleOfTheRighteous.DUFFY to "useRopeOnCrevice",
            TaleOfTheRighteous.ROPE to "killLizardman",
            TaleOfTheRighteous.KILLED to "inspectUnstableAltar",
            TaleOfTheRighteous.ALTAR to "returnToDuffy",
            TaleOfTheRighteous.TOLD_DUFFY to "talkToDuffyInCrevice",
            TaleOfTheRighteous.CAVE_DUFFY to "talkToGnosi",
            TaleOfTheRighteous.GNOSI to "returnToShiro",
            TaleOfTheRighteous.REPORTED to "returnToPhileasTent",
            TaleOfTheRighteous.HOUSE_SEEN to "finishQuest",
        )
}
