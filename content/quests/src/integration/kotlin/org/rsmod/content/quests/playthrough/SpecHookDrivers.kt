package org.rsmod.content.quests.playthrough

import org.rsmod.map.CoordGrid

/**
 * The HookDrivers SpecPlayAllTest plays with (manager 12-09: devops writes them while world is on
 * ASoH). Each plays the scene its quest's Kotlin owns, for real, up to the edge's target state; a
 * driver that would need a quest Kotlin change is listed for world instead of faked here.
 */
internal object SpecHookDrivers {
    @Volatile private var registered = false

    fun ensure() {
        if (registered) return
        synchronized(this) {
            if (registered) return
            rovingElves()
            cabinFever()
            lunarDiplomacy()
            registered = true
        }
    }

    /** Roving Elves: the enchanted seed planted by the chalice (4 -> 5); Islwyn's reward pick completes. */
    private fun rovingElves() {
        HookDrivers.register("roving_elves", "plant_seed") { _ ->
            // Wiki {{Quest details}} items: Spade. The cavern is past Glarial's tomb (Waterfall Quest's).
            grantIfMissing("spade", why = "SUPPLY: Quest details item (Spade)")
            standAt(CHALICE_CAVERN)
            heldOp("roving_new_consecration_seed", "Plant", expectDialogue = true)
        }
        // The talk option fires the reward hook itself (RovingElvesHooks.reward completes the quest).
        HookDrivers.register("roving_elves", "roving_reward_bow") { _ -> }
        HookDrivers.register("roving_elves", "roving_reward_shield") { _ -> }
    }

    /**
     * Cabin Fever's battle scenes (CabinFeverHooks), one driver per kotlin: edge, the steps of
     * CabinFeverSpecPlaythroughTest. Bill's talks between them are spec edges. Pinned rolls as there:
     * swings never fall (99), the fuse lights (1), cannon shots hit (1).
     */
    private fun cabinFever() {
        val q = "cabin_fever"
        HookDrivers.register(q, "fever_sabotage") { _ ->
            feverLadderDown(F_OUR_LADDER)
            locOp("fever_repair_locker", "Open", near = F_REPAIR_LOCKER)
            feverGunLocker() // a fuse (30)
            pickUp("fever_tinderbox", near = F_TINDERBOX_SPOT, placeIfMissing = false) // by the stern (Quest Helper)
            feverLadderUp(F_OUR_LADDER)
            feverSwingToEnemy()
            useOnLoc("fever_fuse", "fever_multi_gunpowder_barrel", near = F_ENEMY_POWDER)
            pinRandom(1)
            useOnLoc("fever_tinderbox", "fever_multi_fuse_2", near = F_ENEMY_FUSE)
            expectState(40)
            feverSwingHome()
        }
        HookDrivers.register(q, "fever_leaks") { _ ->
            feverLadderDown(F_OUR_LADDER)
            locOp("fever_repair_locker", "Open", near = F_REPAIR_LOCKER)
            for ((i, hole) in F_HOLES.withIndex()) {
                useOnLoc("fever_repair_plank", "fever_multi_hole_${i + 1}", near = hole)
                useOnLoc("swamppaste", "fever_multi_hole_${i + 1}", near = hole)
            }
            expectState(60)
            feverLadderUp(F_OUR_LADDER)
        }
        HookDrivers.register(q, "fever_plunder") { _ ->
            // Two trips: the enemy hold refills on each trip back (the Wiki's world hop), 6 a trip, 10 to store.
            feverLadderDown(F_OUR_LADDER)
            repeat(2) { trip ->
                locOp("fever_repair_locker", "Open", near = F_REPAIR_LOCKER) // 2 ropes a crossing pair
                feverLadderUp(F_OUR_LADDER)
                feverSwingToEnemy()
                feverLadderDown(F_ENEMY_LADDER)
                if (trip == 1) idle(100) // Wiki (Bill): "give it a minute and head back"
                locOp("fever_multi_chest", "Plunder", near = F_ENEMY_HOLD, radius = 12)
                locOp("fever_multi_crate", "Loot", near = F_ENEMY_HOLD, radius = 12)
                locOp("fever_multi_barrel", "Ransack", near = F_ENEMY_HOLD, radius = 12)
                feverLadderUp(F_ENEMY_LADDER)
                feverSwingHome()
                feverLadderDown(F_OUR_LADDER)
                useOnLoc("fever_plunder", "fever_plunder_deposit", near = F_DEPOSIT)
            }
            expectState(80)
            feverLadderUp(F_OUR_LADDER)
        }
        HookDrivers.register(q, "fever_cannon_fixed") { _ ->
            feverLadderDown(F_OUR_LADDER)
            feverGunLocker()
            feverLadderUp(F_OUR_LADDER)
            useOnLoc("fever_cannon", "fever_multi_cannon", near = F_CANNON)
            expectState(100)
        }
        HookDrivers.register(q, "fever_canister") { _ ->
            feverFireOnce()
            expectState(120)
        }
        HookDrivers.register(q, "fever_hull_hit") { _ ->
            repeat(3) {
                useOnLoc("fever_cannon_prod", "fever_multi_cannon", near = F_CANNON) // clean after the last shot
                feverFireOnce(ammo = "fever_cannon_ball")
            }
            expectComplete()
        }
    }

    private fun PlaythroughBuilder.feverLadderDown(top: CoordGrid) = locOp("fever_ship_laddertop", "Climb-down", near = top)

    private fun PlaythroughBuilder.feverLadderUp(top: CoordGrid) = locOp("fever_ship_ladder", "Climb-up", near = CoordGrid(top.x, top.z, 0))

    private fun PlaythroughBuilder.feverGunLocker() = locOp("fever_weapons_locker", "Open", near = F_GUN_LOCKER)

    /** The Adventurous' deck, up the net, a rope on the sail, down the enemy's net. */
    private fun PlaythroughBuilder.feverSwingToEnemy() {
        locOp("fever_climbing_net", "Climb", near = F_OUR_NET, radius = 1)
        pinRandom(99)
        useOnLoc("rope", "fever_sail1_hoistedl_climb", near = F_OUR_SAIL, radius = 1)
        locOp("fever_climb_down_location", "Climb-down", near = CoordGrid(F_ENEMY_NET.x, F_ENEMY_NET.z, 2))
    }

    private fun PlaythroughBuilder.feverSwingHome() {
        locOp("fever_climbing_net", "Climb", near = F_ENEMY_NET, radius = 1)
        pinRandom(99)
        // radius = 1: both ships' sails share a name; the wider pick swings back to ours.
        useOnLoc("rope", "fever_sail1_hoistedl_climb", near = F_ENEMY_SAIL, radius = 1)
        locOp("fever_climb_down_location", "Climb-down", near = CoordGrid(F_OUR_NET.x, F_OUR_NET.z, 2))
    }

    /** Powder, ramrod, [ammo], fuse, fire (a pinned hit), from a clean cannon. */
    private fun PlaythroughBuilder.feverFireOnce(ammo: String = "fever_cannister") {
        feverLadderDown(F_OUR_LADDER)
        feverGunLocker() // a fuse and one round per search (the ramrod once)
        feverLadderUp(F_OUR_LADDER)
        locOp("fever_your_gunpowder_barrel", "Take-powder", near = F_POWDER)
        useOnLoc("fever_gunpowder", "fever_multi_cannon", near = F_CANNON)
        useOnLoc("fever_cannon_prod", "fever_multi_cannon", near = F_CANNON)
        useOnLoc(ammo, "fever_multi_cannon", near = F_CANNON)
        useOnLoc("fever_fuse", "fever_multi_cannon", near = F_CANNON)
        pinRandom(1)
        useOnLoc("fever_tinderbox", "fever_multi_cannon", near = F_CANNON)
    }

    // Cabin Fever tiles (CabinFeverSpecPlaythroughTest / Quest Helper).
    private val F_GUN_LOCKER = CoordGrid(1816, 4833, 0)
    private val F_TINDERBOX_SPOT = CoordGrid(1814, 4825, 0)
    private val F_OUR_LADDER = CoordGrid(1815, 4836, 1)
    private val F_ENEMY_LADDER = CoordGrid(1824, 4829, 1)
    private val F_REPAIR_LOCKER = CoordGrid(1814, 4832, 0)
    private val F_OUR_NET = CoordGrid(1816, 4831, 1)
    private val F_ENEMY_NET = CoordGrid(1823, 4834, 1)
    private val F_OUR_SAIL = CoordGrid(1817, 4830, 2)
    private val F_ENEMY_SAIL = CoordGrid(1822, 4835, 2)
    private val F_ENEMY_POWDER = CoordGrid(1822, 4831, 1)
    private val F_ENEMY_FUSE = CoordGrid(1824, 4831, 1)
    private val F_ENEMY_HOLD = CoordGrid(1824, 4831, 0)
    private val F_DEPOSIT = CoordGrid(1815, 4824, 0)
    private val F_CANNON = CoordGrid(1817, 4833, 1)
    private val F_POWDER = CoordGrid(1817, 4832, 1)
    private val F_HOLES = listOf(CoordGrid(1817, 4834, 0), CoordGrid(1817, 4832, 0), CoordGrid(1817, 4830, 0))

    /**
     * Lunar Diplomacy: Bentley's talk fires lunar_arrive_isle (the pier, 125); walking into the town is
     * 130 (LunarIsleHooks' town check, every 2 ticks). LunarDiplomacySpecPlaythroughTest's steps.
     */
    private fun lunarDiplomacy() {
        HookDrivers.register("lunar_diplomacy", "lunar_arrive_isle") { _ ->
            // The trip lands on the pier (125); the walk off it can already reach the town (130: CI 48419089691).
            standAt(LUNAR_TOWN) // Quest Helper "Enter the town on Lunar Isle"
            idle(4)
            expectState(130)
        }
    }

    private val LUNAR_TOWN = CoordGrid(2100, 3914, 0)

    /** Beside the Chalice of Eternity (Quest Helper 2604,9911; RovingElvesHooks.CAVERN). */
    private val CHALICE_CAVERN = CoordGrid(2604, 9911, 0)
}
