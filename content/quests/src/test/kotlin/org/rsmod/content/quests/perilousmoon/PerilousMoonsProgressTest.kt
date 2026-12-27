package org.rsmod.content.quests.perilousmoon

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/** Perilous Moons' saved progress numbers mean what Quest Helper's say (the spec and its hooks write them). */
class PerilousMoonsProgressTest {
    @Test
    fun `the gates and cam torum follow quest helper`() =
        pinned(
            "perilousmoon",
            PerilousMoons.STARTED to "killSulphurNagua",
            PerilousMoons.NAGUA_DEAD to "returnToAttala",
            PerilousMoons.CAM_TORUM to "talkToJessamine",
            PerilousMoons.CAM_TORUM_2 to "talkToJessamine",
            PerilousMoons.TO_NEYPOTZLI to "enterNeypotzli",
            PerilousMoons.MURALS to "talkToAttalaInNey",
        )

    @Test
    fun `the camps and the talismans follow quest helper`() =
        pinned(
            "perilousmoon",
            PerilousMoons.CAMPS to "takeBuildingSupplies",
            PerilousMoons.CAMPS_BUILT to "talkToJessamineForTalismans",
            PerilousMoons.TALISMANS_1 to "talkToJessamineForTalismans",
            PerilousMoons.TALISMANS_2 to "talkToJessamineForTalismans",
            PerilousMoons.NAHTA to "talkToNahta",
            PerilousMoons.BLACKSMITH to "talkToBlacksmith",
            PerilousMoons.SEARCH to "useTalismans",
            PerilousMoons.EYATLALLI_FOUND to "talkToEyatlalli",
        )

    @Test
    fun `the ritual follows quest helper`() =
        pinned(
            "perilousmoon",
            PerilousMoons.SHAKING to "talkToJessamineAfterEyatlalli",
            PerilousMoons.SHAKING_2 to "talkToJessamineAfterEyatlalli",
            PerilousMoons.SHAKING_3 to "talkToJessamineAfterEyatlalli",
            PerilousMoons.SHAKING_4 to "talkToJessamineAfterEyatlalli",
            PerilousMoons.RITUAL_ITEMS to "getHerbloreSupplies",
            PerilousMoons.SCALES_PLACED to "talkToEyatlalliWithItems",
            PerilousMoons.TAIL_PLACED to "talkToEyatlalliWithItems",
            PerilousMoons.PASTE_PLACED to "talkToEyatlalliWithItems",
            PerilousMoons.RITUAL_DONE to "talkToEyatlalliAfterItems",
        )

    @Test
    fun `the moons and the end follow quest helper`() =
        pinned(
            "perilousmoon",
            PerilousMoons.TO_MOONS to "fightBlueMoon",
            PerilousMoons.TO_MOONS_2 to "talkToJessamineEnd",
            PerilousMoons.MOONS_DONE to "talkToZumaEnd",
            PerilousMoons.ZUMA_DONE to "finishQuest",
        )
}
