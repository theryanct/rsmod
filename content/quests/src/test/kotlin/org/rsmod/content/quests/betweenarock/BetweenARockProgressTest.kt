package org.rsmod.content.quests.betweenarock

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.caught
import org.rsmod.content.quests.framework.pinned

/** Every saved progress number of Between a Rock... means what Quest Helper says it means. */
class BetweenARockProgressTest {
    @Test
    fun `between a rock follows quest helper`() =
        pinned(
            "betweenarock",
            BetweenARock.STARTED to "talkToEngineer",
            BetweenARock.ROLAD to "talkToRolad",
            BetweenARock.PAGES to "searchCart",
            BetweenARock.BOOK to "readEntireBook",
            BetweenARock.READ to "talkToDondakanWithBook",
            BetweenARock.GOLD to "useGoldBarOnDondakan",
            BetweenARock.FIRED to "talkToDondakanAfterShot",
            BetweenARock.SCHEMATICS to "readBookAgain",
            BetweenARock.ASSEMBLED to "talkToDondakanForEnd",
            BetweenARock.DEFEATED to "finishQuest",
        )

    @Test
    fun `the cannonball is the same number as the gold bar`() =
        pinned("betweenarock", BetweenARock.GOLD to "makeGoldCannonball")

    @Test
    fun `using the cannonball is still that number`() =
        pinned("betweenarock", BetweenARock.GOLD to "useGoldCannonballOnDondakan")

    @Test
    fun `the old number is caught`() =
        caught("betweenarock", 70 to "makeGoldCannonball", 70 to "useGoldCannonballOnDondakan")
}
