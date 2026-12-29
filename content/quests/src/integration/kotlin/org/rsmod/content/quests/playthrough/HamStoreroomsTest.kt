package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun.Companion.DTTD
import org.rsmod.content.quests.dttd.HamStorerooms
import org.rsmod.content.quests.framework.blocks.FollowersScript
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.onesmallfavour.OsfWorld
import org.rsmod.content.skills.thieving.Thieving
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
                pinRandom(0, 42) // table roll 0 (possibility 1: coins), 42 coins
                locOp("dttd_ham_chest_1", "Open", near = SE_CHEST, from = CHEST_FROM)
                expectMessage("Your steel key breaks in the lock.")
                expectNotCarrying("dttd_key_1")
                expectCarrying("coins", 42)
                idle(CHEST_SHUT_TICKS) // the opened chest shuts again before the next Open
                // Without the key it stays shut.
                locOp("dttd_ham_chest_1", "Open", near = SE_CHEST, from = CHEST_FROM)
                expectMessage("The chest is locked. You need the right key to open it.")
            }
        )

    /** XP (Wiki): pick-lock 3.8, a failure 0.5; the success roll pinned each way. */
    @Test
    fun GameTestState.`door pick-lock xp on a success and a failure`() =
        runPlaythrough(
            playthrough(DTTD, DeathToTheDorgeshuun::class, HamStorerooms::class, OsfWorld::class, TempSpawnsScript::class, FollowersScript::class) {
                var xp = 0
                forceState(DeathToTheDorgeshuun.COMPLETE)
                setLevel("thieving", 23)
                standAt(DOOR_OUTSIDE, teleport = true)
                server("xp before") { xp = it.statMap.getFineXP(stats.thieving) }
                pinRandom(99) // a 0.99 roll: fails at 23 Thieving without a lockpick
                locOp("dttd_ham_door", "Pick-lock", near = SE_DOOR, from = DOOR_OUTSIDE)
                expectMessage("You fail to pick the lock.")
                expectNear(DOOR_OUTSIDE, 0)
                server("0.5 xp on the failure") {
                    assertEquals(5, it.statMap.getFineXP(stats.thieving) - xp)
                    xp = it.statMap.getFineXP(stats.thieving)
                }
                pinRandom(0)
                locOp("dttd_ham_door", "Pick-lock", near = SE_DOOR, from = DOOR_OUTSIDE)
                expectMessage("You pick the lock on the door.")
                server("3.8 xp on the success") { assertEquals(38, it.statMap.getFineXP(stats.thieving) - xp) }
            }
        )

    /** Small chest table boundaries (Wiki: 20 possibilities out of 150): 0, 75 and 149. */
    @Test
    fun GameTestState.`chest table boundaries`() =
        runPlaythrough(
            playthrough(DTTD, DeathToTheDorgeshuun::class, HamStorerooms::class, OsfWorld::class, TempSpawnsScript::class, FollowersScript::class) {
                forceState(DeathToTheDorgeshuun.COMPLETE)
                standAt(CHEST_FROM, teleport = true)
                give("dttd_key_1", 3)
                // 74 is the coins' last roll; 75 the 2nd possibility (sapphire necklace).
                pinRandom(74, 0)
                locOp("dttd_ham_chest_1", "Open", near = SE_CHEST, from = CHEST_FROM)
                expectNotCarrying("sapphire_necklace")
                idle(CHEST_SHUT_TICKS) // the opened chest shuts again before the next Open
                pinRandom(75, 0)
                locOp("dttd_ham_chest_1", "Open", near = SE_CHEST, from = CHEST_FROM)
                expectCarrying("sapphire_necklace")
                idle(CHEST_SHUT_TICKS) // the opened chest shuts again before the next Open
                // 149, the last: possibility 20 (emerald, sapphire amulet, necklace and ring).
                pinRandom(149, 0)
                locOp("dttd_ham_chest_1", "Open", near = SE_CHEST, from = CHEST_FROM)
                expectCarrying("emerald")
                expectCarrying("strung_sapphire_amulet")
                expectCarrying("sapphire_ring")
                expectNotCarrying("dttd_key_1")
                server("the table weighs 150") { player ->
                    check(HamStorerooms.TOTAL_WEIGHT == 150) { "weight ${HamStorerooms.TOTAL_WEIGHT}" }
                }
            }
        )

    /** The real key source: pickpocketing a post-quest guard (Wiki: 20 Thieving, 22.2 xp, keys 1/10). */
    @Test
    fun GameTestState.`pickpocketing a storeroom guard gives a key and 22_2 xp`() =
        runPlaythrough(
            playthrough(DTTD, DeathToTheDorgeshuun::class, HamStorerooms::class, Thieving::class, OsfWorld::class, TempSpawnsScript::class, FollowersScript::class) {
                var xp = 0
                forceState(DeathToTheDorgeshuun.COMPLETE)
                setLevel("thieving", 20)
                standAt(STOREROOM, teleport = true)
                relog() // the login puts the post-quest guards at their posts
                server("xp before; no auto-repeat") {
                    it.setFeature(Feature.AutoRepeatThieving, false)
                    xp = it.statMap.getFineXP(stats.thieving)
                }
                pinRandom(0, 0) // success roll; loot roll 0: the table's first line, the bronze key
                npcOp("dttd_ham_guard_3_postquest", "Pickpocket", at = GUARD_3, expectDialogue = false, scripted = true)
                expectCarrying("dttd_key_2")
                server("22.2 xp") { assertEquals(222, it.statMap.getFineXP(stats.thieving) - xp) }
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

        /** HamStorerooms keeps an opened chest open 3 ticks (OPEN_TICKS, private); one more to be sure. */
        const val CHEST_SHUT_TICKS = 4
        /** The south-east room's door (an east-edge wall at 2576,5192) and the corridor past it. */
        val SE_DOOR = CoordGrid(2576, 5192, 0)
        val DOOR_OUTSIDE = CoordGrid(2577, 5192, 0)
        val STOREROOM = CoordGrid(2571, 5195, 0)
        /** Wiki post 2567,5195. */
        val GUARD_3 = CoordGrid(2567, 5195, 0)
    }
}
