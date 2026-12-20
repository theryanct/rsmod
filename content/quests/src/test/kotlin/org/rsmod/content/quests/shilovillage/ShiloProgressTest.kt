package org.rsmod.content.quests.shilovillage

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/**
 * The tomb doors' and Nazastarool's saved progress numbers mean what Quest Helper's ShiloVillage.java says: the step the
 * player does next. The second bone saves the same number as the first: Quest Helper has the bones at 10 and 11 only.
 */
class ShiloProgressTest {
    @Test
    fun `the bones and nazastarool follow quest helper`() =
        pinned(
            "shilovillage",
            ShiloVillage.real(ShiloVillage.TOMB_ENTERED) to "useBonesOnDoor",
            ShiloVillage.real(ShiloVillage.BONE_1) to "useBonesOnDoor",
            ShiloVillage.real(ShiloVillage.BONE_3) to "searchDolmenForFight",
            ShiloVillage.real(ShiloVillage.NAZ_1) to "killNazastarool",
        )

    @Test
    fun `the first two bones share a number`() = assertEquals(ShiloVillage.real(ShiloVillage.BONE_1), ShiloVillage.real(ShiloVillage.BONE_2))

    /** Until 12-20 the second bone saved 12: such a save still has two bones in, also without the exact stage beside it. */
    @Test
    fun `a saved 12 is still two bones`() {
        assertEquals(ShiloVillage.BONE_2, ShiloVillage.logical(12, ShiloVillage.BONE_2))
        assertEquals(ShiloVillage.BONE_2, ShiloVillage.logical(12, 0))
        for (stage in ShiloVillage.STARTED..ShiloVillage.NAZ_3) assertEquals(stage, ShiloVillage.logical(ShiloVillage.real(stage), stage))
    }
}
