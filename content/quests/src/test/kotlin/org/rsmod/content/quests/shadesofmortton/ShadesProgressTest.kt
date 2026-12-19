package org.rsmod.content.quests.shadesofmortton

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/** The shade kills' saved progress numbers mean what Quest Helper's ShadesOfMortton.java says: how many are left to kill. */
class ShadesProgressTest {
    @Test
    fun `the shade kills follow quest helper`() =
        pinned(
            "shadesofmortton",
            ShadesOfMortton.KILLS to "kill5Shades",
            ShadesOfMortton.ONE_KILLED to "kill4Shades",
            ShadesOfMortton.TWO_KILLED to "kill3Shades",
            ShadesOfMortton.THREE_KILLED to "kill2Shades",
            ShadesOfMortton.FOUR_KILLED to "kill1Shades",
            ShadesOfMortton.KILLS_DONE to "talkToRazmireAgain",
        )
}
