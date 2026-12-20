package org.rsmod.content.quests.shilovillage

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/**
 * The tomb doors' and Nazastarool's saved progress numbers mean what Quest Helper's ShiloVillage.java says: the step the
 * player does next. Not pinned: BONE_2 (12), where we still want the third bone and Quest Helper is at the fight.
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
}
