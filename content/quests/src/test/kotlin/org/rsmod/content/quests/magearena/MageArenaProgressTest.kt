package org.rsmod.content.quests.magearena

import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.opentest4j.AssertionFailedError
import org.rsmod.content.quests.framework.pinned

/**
 * Mage Arena I's saved progress numbers mean what Quest Helper's TheMageArenaI.java says: the step the player does next.
 * Quest Helper has the same steps at 6 and 7, so this can't tell those two apart.
 */
class MageArenaProgressTest {
    @Test
    fun `mage arena follows quest helper`() =
        pinned(
            "themagearenai",
            MageArena.FIRST_FORM to "fightKolodion",
            MageArena.SECOND_FORM to "fightKolodion",
            MageArena.THIRD_FORM to "fightKolodion",
            MageArena.FOURTH_FORM to "fightKolodion",
            MageArena.LAST_FORM to "fightKolodion",
            MageArena.DEFEATED to "enterPool",
            MageArena.STAFF to "enterPool",
        )

    @Test
    fun `a wrong number is caught`() {
        assertThrows(AssertionFailedError::class.java) { pinned("themagearenai", 5 to "enterPool") }
        assertThrows(AssertionFailedError::class.java) { pinned("themagearenai", 6 to "fightKolodion") }
    }
}
