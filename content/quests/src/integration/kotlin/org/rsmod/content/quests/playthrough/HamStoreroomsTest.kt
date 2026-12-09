package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun.Companion.DTTD
import org.rsmod.content.quests.dttd.HamStorerooms
import org.rsmod.content.quests.framework.blocks.FollowersScript
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.onesmallfavour.OsfWorld
import org.rsmod.map.CoordGrid

/**
 * The H.A.M. Storerooms after Death to the Dorgeshuun (Wiki rewards: "Access to the H.A.M. Store
 * room"): the small chests, the room doors and the pickpocketable guards stay locked until the
 * quest is done, then work (lock on sight: before and after on one account).
 */
@Execution(ExecutionMode.SAME_THREAD)
class HamStoreroomsTest {
    @Test
    fun GameTestState.`storeroom chests and doors are locked until the quest is done`() =
        runPlaythrough(
            playthrough(DTTD, DeathToTheDorgeshuun::class, HamStorerooms::class, OsfWorld::class, TempSpawnsScript::class, FollowersScript::class) {
                setLevel("thieving", 99)
                give("dttd_key_1")
                give("lockpick")
                // Before: the steel chest and the south-east door refuse; the key is kept.
                standAt(CHEST_FROM, teleport = true)
                locOp("dttd_ham_chest_1", "Open", near = SE_CHEST, from = CHEST_FROM)
                expectMessage("The chest is locked.")
                expectCarrying("dttd_key_1")
                standAt(DOOR_OUTSIDE, teleport = true)
                locOp("dttd_ham_door", "Pick-lock", near = SE_DOOR, from = DOOR_OUTSIDE)
                expectMessage("The door is locked.")
                expectNear(DOOR_OUTSIDE, 0)
                // After: the lock picks (a lockpick at 99 never fails) and the steel key opens the chest.
                forceState(DeathToTheDorgeshuun.COMPLETE)
                locOp("dttd_ham_door", "Pick-lock", near = SE_DOOR, from = DOOR_OUTSIDE)
                expectMessage("You pick the lock on the door.")
                expectNear(SE_DOOR, 0)
                standAt(CHEST_FROM, teleport = true)
                locOp("dttd_ham_chest_1", "Open", near = SE_CHEST, from = CHEST_FROM)
                expectMessage("You unlock the chest with your key and find something inside.")
                expectNotCarrying("dttd_key_1")
                // Without the key it stays shut.
                locOp("dttd_ham_chest_1", "Open", near = SE_CHEST, from = CHEST_FROM)
                expectMessage("The chest is locked. You need the right key to open it.")
            }
        )

    @Test
    fun GameTestState.`post-quest guards stand in the storeroom only after the quest`() =
        runPlaythrough(
            playthrough(DTTD, DeathToTheDorgeshuun::class, HamStorerooms::class, OsfWorld::class, TempSpawnsScript::class, FollowersScript::class) {
                standAt(STOREROOM, teleport = true)
                relog()
                expectNpc("dttd_ham_guard_3_postquest", near = GUARD_3, radius = 2, present = false)
                forceState(DeathToTheDorgeshuun.COMPLETE)
                relog()
                expectNpc("dttd_ham_guard_3_postquest", near = GUARD_3, radius = 2)
            }
        )

    private companion object {
        /** `dttd_ham_chest_1` (steel) in the south-east room, and a tile beside it. */
        val SE_CHEST = CoordGrid(2573, 5193, 0)
        val CHEST_FROM = CoordGrid(2574, 5193, 0)
        /** The south-east room's door (an east-edge wall at 2576,5192) and the corridor past it. */
        val SE_DOOR = CoordGrid(2576, 5192, 0)
        val DOOR_OUTSIDE = CoordGrid(2577, 5192, 0)
        val STOREROOM = CoordGrid(2571, 5195, 0)
        /** Wiki post 2567,5195. */
        val GUARD_3 = CoordGrid(2567, 5195, 0)
    }
}
