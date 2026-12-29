package org.rsmod.content.quests.cabinfever

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/**
 * Cabin Fever's saved progress numbers mean what Quest Helper's say, one step of each stage: the sabotage, the leaks,
 * the plunder, the cannon's barrel, the canister shot and the sinking, each with its "done" number after. 20 has no
 * constant (the spec sets it: progress_tests_allow.tsv). Pinned for the progress lint (rsmod-backlog#1599).
 */
class CabinFeverProgressTest {
    @Test
    fun `the voyage's stages follow quest helper`() =
        pinned(
            "cabinfever",
            CabinFeverHooks.AGREED to "talkToBillOnBoat",
            CabinFeverHooks.SABOTAGE to "useFuseOnEnemyBarrel",
            CabinFeverHooks.SABOTAGE_DONE to "talkToBillAfterSabo",
            CabinFeverHooks.LEAKS to "repairHole1",
            CabinFeverHooks.LEAKS_DONE to "talkToBillAfterRepair",
            CabinFeverHooks.PLUNDER to "lootEnemyShip",
            CabinFeverHooks.PLUNDER_DONE to "talkToBillAfterLoot",
            CabinFeverHooks.CANNON_FIX to "useBarrel",
            CabinFeverHooks.CANNON_FIXED to "talkToBillAfterBarrel",
            CabinFeverHooks.CANISTER to "useCanister",
            CabinFeverHooks.CANISTER_DONE to "talkToBillAfterCanisterCannon",
            CabinFeverHooks.SINKING to "useBall",
        )
}
