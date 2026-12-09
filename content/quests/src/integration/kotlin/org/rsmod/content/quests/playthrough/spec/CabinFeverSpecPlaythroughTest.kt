package org.rsmod.content.quests.playthrough.spec

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.bigchompy.BigChompy.Companion.BIG_CHOMPY
import org.rsmod.content.quests.cabinfever.CabinFever
import org.rsmod.content.quests.cabinfever.CabinFever.Companion.CABIN_FEVER
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.junglepotion.JunglePotion.Companion.JUNGLE_POTION
import org.rsmod.content.quests.piratestreasure.PiratesTreasure.Companion.PIRATES_TREASURE
import org.rsmod.content.quests.playthrough.PlaythroughBuilder
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.rumdeal.RumDeal.Companion.RUM_DEAL
import org.rsmod.content.quests.zogre.ZogreFleshEaters.Companion.ZOGRE
import org.rsmod.map.CoordGrid

/**
 * Cabin Fever on the shared spec harness: the spec's talk plus [CabinFeverHooks] scenes, start to
 * finish (Quick guide order). Locker hand-outs the spec owns are exercised once (the repair
 * locker's ropes); the other tools are given, and the four plunder the Wiki gets from a world hop
 * are given too. Random rolls are pinned: swings never fall (99), the fuse lights (1), cannon shots
 * hit (1).
 */
@Execution(ExecutionMode.SAME_THREAD)
class CabinFeverSpecPlaythroughTest {
    @Test
    fun GameTestState.`cabin fever spec playthrough`() =
        runSpecPlaythrough("cabin_fever", CABIN_FEVER, CabinFever::class) { spec ->
            // Requirements (Wiki Quest details): the start talk enforces them.
            for (q in
                listOf(
                    PIRATES_TREASURE,
                    RUM_DEAL,
                    ZOGRE,
                    BIG_CHOMPY,
                    JUNGLE_POTION,
                    DRUIDIC_RITUAL,
                    PRIEST_IN_PERIL,
                )) {
                completeOtherQuest(q)
            }
            setLevel("agility", 42)
            setLevel("crafting", 45)
            setLevel("smithing", 50)
            setLevel("ranged", 40)
            // Setting sail.
            talk(
                "fever_teach",
                at = spec.npcAt("fever_teach"),
                options =
                    listOf("Yes, I've always wanted to be a pirate!", "Yes, I am a man of my word."),
            )
            expectState(10)
            locOp("fever_gangplank", "Cross", near = GANGPLANK, from = CoordGrid(3709, 3496, 0))
            expectNear(CoordGrid(3713, 3496, 1))
            talk("fever_port_ship_teach", at = PORT_BILL, options = listOf("Let's go Cap'n!"))
            expectState(30)
            expectNear(BATTLE_DECK)

            // Sabotage (30 -> 40).
            ladderDown(OUR_LADDER)
            locOp("fever_repair_locker", "Open", near = REPAIR_LOCKER)
            expectCarrying("rope", 4)
            give("fever_fuse")
            give("tinderbox")
            ladderUp(OUR_LADDER)
            swingToEnemy()
            useOnLoc("fever_fuse", "fever_multi_gunpowder_barrel", near = ENEMY_POWDER)
            pinRandom(1)
            useOnLoc("tinderbox", "fever_multi_fuse_2", near = ENEMY_FUSE)
            expectState(40)
            swingHome()
            talk("fever_quest_ship_teach", at = BATTLE_BILL)
            expectState(50)

            // The leaks (50 -> 60).
            ladderDown(OUR_LADDER)
            give("fever_repair_plank", 6)
            give("fever_tack", 30)
            give("swamppaste", 3)
            give("hammer")
            for (hole in HOLES) {
                useOnLoc(
                    "fever_repair_plank",
                    "fever_multi_hole_${HOLES.indexOf(hole) + 1}",
                    near = hole,
                )
                useOnLoc("swamppaste", "fever_multi_hole_${HOLES.indexOf(hole) + 1}", near = hole)
            }
            expectState(60)
            ladderUp(OUR_LADDER)
            talk("fever_quest_ship_teach", at = BATTLE_BILL)
            expectState(70)

            // Plunder (70 -> 80).
            give("rope", 2)
            swingToEnemy()
            ladderDown(ENEMY_LADDER)
            locOp("fever_multi_chest", "Plunder", near = ENEMY_HOLD, radius = 12)
            locOp("fever_multi_crate", "Loot", near = ENEMY_HOLD, radius = 12)
            locOp("fever_multi_barrel", "Loot", near = ENEMY_HOLD, radius = 12)
            expectCarrying("fever_plunder", 6)
            give("fever_plunder", 4) // the Wiki's world hop refill
            ladderUp(ENEMY_LADDER)
            swingHome()
            ladderDown(OUR_LADDER)
            useOnLoc("fever_plunder", "fever_plunder_deposit", near = DEPOSIT)
            expectState(80)
            ladderUp(OUR_LADDER)
            talk("fever_quest_ship_teach", at = BATTLE_BILL)
            expectState(90)

            // The cannon barrel (90 -> 100).
            give("fever_cannon")
            useOnLoc("fever_cannon", "fever_multi_cannon", near = CANNON)
            expectState(100)
            talk("fever_quest_ship_teach", at = BATTLE_BILL)
            expectState(110)

            // A canister at the crew (110 -> 120).
            give("fever_cannon_prod")
            fireOnce("fever_cannister")
            expectState(120)
            talk("fever_quest_ship_teach", at = BATTLE_BILL)
            expectState(130)

            // Three holes in the enemy hull (130 -> complete).
            repeat(3) { shot ->
                useOnLoc(
                    "fever_cannon_prod",
                    "fever_multi_cannon",
                    near = CANNON,
                ) // clean after the last shot
                fireOnce("fever_cannon_ball")
                if (shot < 2) expectState(130)
            }
            expectComplete()
            // Wiki: the ship keeps its supplies; you arrive at Mos Le'Harmless (a walkable tile).
            expectNotCarrying("fever_cannon_prod")
            expectNotCarrying("fever_fuse")
            expectNear(CoordGrid(3677, 2949, 1), radius = 2, walkable = true)

            // Wiki reward: "10,000 coins (only if you speak to Bill Teach after the quest)": Bill
            // in
            // The Other Inn, Mos Le'Harmless.
            standAt(OTHER_INN, teleport = true)
            talk("fever_harmless_teach", at = HARMLESS_BILL)
            expectCarrying("coins", 10000)
        }

    private fun PlaythroughBuilder.ladderDown(top: CoordGrid) =
        locOp("fever_ship_laddertop", "Climb-down", near = top)

    private fun PlaythroughBuilder.ladderUp(top: CoordGrid) =
        locOp("fever_ship_ladder", "Climb-up", near = CoordGrid(top.x, top.z, 0))

    /** The Adventurous' deck, up the net, a rope on the sail, down the enemy's net. */
    private fun PlaythroughBuilder.swingToEnemy() {
        locOp("fever_climbing_net", "Climb", near = OUR_NET)
        pinRandom(99)
        useOnLoc("rope", "fever_sail1_hoistedl_climb", near = OUR_SAIL)
        expectNear(CoordGrid(ENEMY_NET.x, ENEMY_NET.z, 2))
        locOp(
            "fever_climb_down_location",
            "Climb-down",
            near = CoordGrid(ENEMY_NET.x, ENEMY_NET.z, 2),
        )
    }

    private fun PlaythroughBuilder.swingHome() {
        locOp("fever_climbing_net", "Climb", near = ENEMY_NET)
        pinRandom(99)
        server("diag before swing home") { diag("before", it) }
        useOnLoc("rope", "fever_sail1_hoistedl_climb", near = ENEMY_SAIL)
        // Diagnostic (step 38 red 12-08): did the swing handler run (a rope used, a telejump)?
        server("diag after swing home") { diag("after", it) }
        expectNear(CoordGrid(OUR_NET.x, OUR_NET.z, 2))
        locOp("fever_climb_down_location", "Climb-down", near = CoordGrid(OUR_NET.x, OUR_NET.z, 2))
    }

    /** Diagnostic: the player's tile and held ids/counts; fails with them if still on the enemy. */
    private fun diag(tag: String, p: org.rsmod.game.entity.Player) {
        val held = p.inv.indices.mapNotNull { i -> p.inv[i]?.let { "${it.id}x${it.count}" } }
        val line = "CFDIAG $tag coords=${p.coords} held=$held energy=${p.runEnergy}"
        println(line)
        if (tag == "before") diagBefore = line
        if (tag == "after" && p.coords.x >= 1820) error("$diagBefore | $line")
    }

    /** Powder, ramrod, [ammo], fuse, fire (a pinned hit), from a clean cannon. */
    private fun PlaythroughBuilder.fireOnce(ammo: String) {
        locOp("fever_your_gunpowder_barrel", "Take-powder", near = POWDER)
        give(ammo)
        give("fever_fuse")
        useOnLoc("fever_gunpowder", "fever_multi_cannon", near = CANNON)
        useOnLoc("fever_cannon_prod", "fever_multi_cannon", near = CANNON)
        useOnLoc(ammo, "fever_multi_cannon", near = CANNON)
        useOnLoc("fever_fuse", "fever_multi_cannon", near = CANNON)
        pinRandom(1)
        useOnLoc("tinderbox", "fever_multi_cannon", near = CANNON)
    }

    private companion object {
        val OTHER_INN = CoordGrid(3667, 2980, 0)
        val HARMLESS_BILL = CoordGrid(3668, 2981, 0)
        var diagBefore = ""
        val GANGPLANK = CoordGrid(3710, 3496, 0)
        val PORT_BILL = CoordGrid(3714, 3496, 1)
        val BATTLE_DECK = CoordGrid(1816, 4834, 1)
        val BATTLE_BILL = CoordGrid(1815, 4834, 1)
        val OUR_LADDER = CoordGrid(1815, 4836, 1)
        val ENEMY_LADDER = CoordGrid(1824, 4829, 1)
        val REPAIR_LOCKER = CoordGrid(1814, 4832, 0)
        val OUR_NET = CoordGrid(1816, 4831, 1)
        val ENEMY_NET = CoordGrid(1823, 4834, 1)
        val OUR_SAIL = CoordGrid(1817, 4830, 2)
        val ENEMY_SAIL = CoordGrid(1822, 4835, 2)
        val ENEMY_POWDER = CoordGrid(1822, 4831, 1)
        val ENEMY_FUSE = CoordGrid(1824, 4831, 1)
        val ENEMY_HOLD = CoordGrid(1824, 4831, 0)
        val DEPOSIT = CoordGrid(1815, 4824, 0)
        val CANNON = CoordGrid(1817, 4833, 1)
        val POWDER = CoordGrid(1817, 4832, 1)
        val HOLES =
            listOf(CoordGrid(1817, 4834, 0), CoordGrid(1817, 4832, 0), CoordGrid(1817, 4830, 0))
    }
}
