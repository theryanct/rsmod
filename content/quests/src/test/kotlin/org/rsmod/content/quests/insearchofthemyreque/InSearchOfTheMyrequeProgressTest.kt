package org.rsmod.content.quests.insearchofthemyreque

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/** In Search of the Myreque's saved progress numbers mean what Quest Helper's say (the spec and its hooks write them). */
class InSearchOfTheMyrequeProgressTest {
    @Test
    fun `cyreg and his boat follow quest helper`() =
        pinned(
            "insearchofthemyreque",
            InSearchOfTheMyreque.STARTED to "talkToCyreg",
            InSearchOfTheMyreque.CYREG_TALKED to "talkToCyreg",
            InSearchOfTheMyreque.CYREG to "talkToCyreg",
        )

    @Test
    fun `the way to curpile follows quest helper`() =
        pinned(
            "insearchofthemyreque",
            InSearchOfTheMyreque.BOAT_FIXED to "boardBoat",
            InSearchOfTheMyreque.IN_HOLLOWS to "repairBridge1",
            InSearchOfTheMyreque.BRIDGE_REPAIRED to "talkToCurpile",
            InSearchOfTheMyreque.CURPILE to "enterDoors",
        )

    @Test
    fun `the hideout and the way out follow quest helper`() =
        pinned(
            "insearchofthemyreque",
            InSearchOfTheMyreque.ENTERED to "talkToVeliaf",
            InSearchOfTheMyreque.VELIAF to "talkToVeliafAgain",
            InSearchOfTheMyreque.WEAPONS to "killHellhound",
            InSearchOfTheMyreque.HELLHOUND_DEAD to "talkToVeliafToLeave",
            InSearchOfTheMyreque.EXIT to "goUpToCanifis",
            InSearchOfTheMyreque.ESCAPED to "talkToStranger",
        )
}
