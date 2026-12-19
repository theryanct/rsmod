package org.rsmod.content.quests.touristtrap

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.caught
import org.rsmod.content.quests.framework.pinned

/**
 * Every saved progress number of The Tourist Trap means what Quest Helper says it means. Quest
 * Helper has the same steps at 13-15 and at 17-26, so a shift inside either range isn't seen here.
 */
class TouristTrapProgressTest {
    @Test
    fun `the tourist trap follows quest helper`() =
        pinned(
            "thetouristtrap",
            TouristTrap.STARTED to "talkToCaptain",
            TouristTrap.CAPTAIN_ANGRY to "talkToCaptain",
            TouristTrap.GATE_KEY to "talkToSlave",
            TouristTrap.SLAVE_CHAINS to "talkToSlave",
            TouristTrap.SLAVE_UNLOCKED to "talkToSlave",
            TouristTrap.ROBES to "talkToGuard",
            TouristTrap.PINEAPPLE_ASKED to "talkToShabim",
            TouristTrap.SHABIM_KEY to "searchChest",
            TouristTrap.PLANS to "returnToShabim",
            TouristTrap.ANVIL_OK to "useAnvil",
            TouristTrap.PINEAPPLE to "talkToGuardWithPineapple",
            TouristTrap.GUARD_FED to "useBarrelOnAna",
            TouristTrap.ANA_BARREL to "useBarrelOnMineCart",
            TouristTrap.ANA_CART to "searchBarrelsForAna",
            TouristTrap.ANA_CARRIED to "sendAnaUp",
            TouristTrap.ANA_LIFT to "operateWinch",
            TouristTrap.ANA_SURFACE to "searchWinchBarrel",
            TouristTrap.ANA_TOP to "useBarrelOnCart",
            TouristTrap.ANA_ON_CART to "talkToDriver",
            TouristTrap.DRIVER_OK to "talkToDriver",
            TouristTrap.ESCAPED to "returnToIrena",
            TouristTrap.KEY_GIVEN to "talkToIrenaToFinish",
            TouristTrap.FIRST_SKILL to "talkToIrenaToFinish",
        )

    /** The old 14 (the anvil) isn't here: Quest Helper has the anvil at 13, 14 and 15. */
    @Test
    fun `the old numbers are caught`() = caught("thetouristtrap", 13 to "returnToShabim", 27 to "returnToIrena")
}
