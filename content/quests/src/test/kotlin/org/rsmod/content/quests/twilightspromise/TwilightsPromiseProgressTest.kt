package org.rsmod.content.quests.twilightspromise

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/** Twilight's Promise's saved progress numbers mean what Quest Helper's say (the spec and its hooks write them). */
class TwilightsPromiseProgressTest {
    @Test
    fun `the start and the crypt follow quest helper`() =
        pinned(
            "twilightspromise",
            TwilightsPromise.STARTED to "talkToEnnius",
            TwilightsPromise.TALK_METZLI to "talkToMetzli",
            TwilightsPromise.METZLI_MET to "talkToMetzli",
            TwilightsPromise.TO_CRYPT to "talkToPrince",
            TwilightsPromise.PRINCE_MET to "talkToPrince",
            TwilightsPromise.CREST to "talkToEnnius2",
        )

    @Test
    fun `the knights follow quest helper`() =
        pinned(
            "twilightspromise",
            TwilightsPromise.KNIGHTS to "talkToBazaarKnight",
            TwilightsPromise.KNIGHTS_1 to "talkToBazaarKnight",
            TwilightsPromise.KNIGHTS_2 to "talkToBazaarKnight",
            TwilightsPromise.KNIGHTS_3 to "talkToBazaarKnight",
            TwilightsPromise.KNIGHTS_DONE to "talkToEnniusAfterKnights",
        )

    @Test
    fun `the letter follows quest helper`() =
        pinned(
            "twilightspromise",
            TwilightsPromise.HQ to "searchHQChest",
            TwilightsPromise.LETTER to "readLetter",
            TwilightsPromise.LETTER_READ to "returnToEnniusAfterLetter",
            TwilightsPromise.JUDGEMENT to "returnToEnniusAfterLetter",
            TwilightsPromise.JUDGED to "returnToEnniusAfterLetter",
        )

    @Test
    fun `renu and the teomat follow quest helper`() =
        pinned(
            "twilightspromise",
            TwilightsPromise.REGULUS to "talkToRegulusForTransport",
            TwilightsPromise.FEED_RENU to "feedRenu",
            TwilightsPromise.FLY to "travelToTeomat",
            TwilightsPromise.TEOMAT to "talkToPrinceInTemple",
            TwilightsPromise.METZLI_LIBRARY to "talkToMetzliNearTemple",
            TwilightsPromise.CULTISTS to "defeat8Cultists",
            TwilightsPromise.CULTISTS_DONE to "finishQuest",
            TwilightsPromise.GUARD_GONE to "finishQuest",
        )
}
