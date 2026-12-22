package org.rsmod.content.quests.eyesofglouphrie

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/** The Eyes of Glouphrie's saved progress numbers mean what Quest Helper's say (the spec and its hooks write them). */
class EyesOfGlouphrieProgressTest {
    @Test
    fun `brimstail and hazelmere follow quest helper`() =
        pinned(
            "theeyesofglouphrie",
            EyesOfGlouphrie.STARTED to "inspectBowl",
            EyesOfGlouphrie.LOOKED to "talkToBrimstailAgain",
            EyesOfGlouphrie.HAZELMERE to "talkToHazelmere",
            EyesOfGlouphrie.HAZELMERE_STORY to "talkToHazelmere",
            EyesOfGlouphrie.TOLD to "talkToBrimstailAfterHazelmere",
        )

    @Test
    fun `the repair follows quest helper`() =
        pinned(
            "theeyesofglouphrie",
            EyesOfGlouphrie.SABOTAGED to "repairMachine",
            EyesOfGlouphrie.SABOTAGE_TOLD to "repairMachine",
            EyesOfGlouphrie.INSPECTED to "repairMachine",
            EyesOfGlouphrie.REPAIRED to "talkToBrimstailAfterRepairing",
        )

    @Test
    fun `the machine and the spies follow quest helper`() =
        pinned(
            "theeyesofglouphrie",
            EyesOfGlouphrie.DISCS_GIVEN to "unlockMachineTrueStep",
            EyesOfGlouphrie.UNLOCKED to "unlockMachineTrueStep",
            EyesOfGlouphrie.PANEL_TOLD to "operateMachine",
            EyesOfGlouphrie.OPERATIONAL to "talkToBrimstailAfterIllusion",
            EyesOfGlouphrie.BRIMSTAIL_WARNED to "killCreature1",
            EyesOfGlouphrie.KING_TOLD to "killCreature1",
            EyesOfGlouphrie.ALL_KILLED to "talkToNarnode",
        )
}
