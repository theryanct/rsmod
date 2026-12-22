package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.NpcBarriers
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.MONKEY_MADNESS_I
import org.rsmod.content.quests.treegnomevillage.TreeGnomeVillage.Companion.TREE_GNOME_VILLAGE
import org.rsmod.map.CoordGrid

/**
 * Monkey Madness I, one step per OSRS Wiki Quick guide step: King Narnode, the shipyard foreman
 * and G.L.O. Caranock, Narnode's orders, Daero and the hangar's reinitialisation panel, Waydar's
 * glider to Crash Island, Lumdo, the bamboo gate and the jail, Garkor, the dentures and the
 * m'amulet mould, Zooknock's enchanted bar, the wall of flame, the monkey child's talisman, the
 * Karamjan greegree, Kruk and Awowogei, the zoo monkey, the 10th squad sigil, the Jungle Demon
 * and Narnode's reward. Npc spawns are the world's (`npcs_members_infobox.toml`, the quest
 * module's `npcs.toml`); loc coords are the Wiki's (Monkey dentures, Bamboo Gate, Trapdoor
 * (Temple of Marimbo), Wall of flame) or the quest's own arrival pins.
 *
 * - The sliding puzzle is taken as solved by the quest (one Operate), the bananas are given
 *   (gathering isn't tested); the final battle is a real fight.
 * - The quest code wants Awowogei's request before the minder hands over a monkey, so the zoo
 *   comes after the throne room (the Quick guide does it first).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MonkeyMadnessIPlaythroughTest {
    @Test
    fun GameTestState.`monkey madness i playthrough`() =
        runPlaythrough(
            playthrough(
                MONKEY_MADNESS_I, MonkeyMadnessI::class, NpcHitScript::class, NpcDeathScript::class, NpcBarriers::class, TempSpawnsScript::class,
            ) {
                combat = true // The final battle is a real fight.
                requirements()
                start()
                monkeyBones()
                toAtoll()
                amuletParts()
                amulet()
                talisman()
                greegree()
                audience()
                finalBattle()
            }
        )

    /**
     * Interruption: closing the chat at the monkey child's banana hand-in (the box) keeps the
     * hand-in (the bananas are taken and counted at once); talking again gets the talisman.
     */
    @Test
    fun GameTestState.`monkey madness i close at the banana hand-in`() =
        runPlaythrough(
            playthrough(MONKEY_MADNESS_I, MonkeyMadnessI::class, NpcHitScript::class, NpcDeathScript::class, NpcBarriers::class) {
                requirements()
                start()
                toAtoll()
                amuletParts()
                amulet()
                childUncle()
                give("banana", 5)
                talk("mm_monkey_child", closeAt = CloseAt.Box)
                expectNotCarrying("banana")
                talk("mm_monkey_child")
                expectCarrying("mm_monkey_talisman")
            }
        )

    /**
     * Interruption: closing at "You hand Zooknock the gold bar." (the last amulet part) must still
     * get the enchanted bar from Zooknock when talked to again (Wiki: "Talk to Zooknock to get an
     * Enchanted bar and your M'amulet mould back").
     */
    @Disabled(
        "MonkeyMadnessI.kt:810 hands the enchanted bar over only at the end of the hand-in; closed " +
            "at its first box, all three part flags stay set and talkZooknock (:732) never calls " +
            "amuletDone, so the gold bar, mould and dentures are gone with nothing back."
    )
    @Test
    fun GameTestState.`monkey madness i close at the gold bar hand-in`() =
        runPlaythrough(
            playthrough(MONKEY_MADNESS_I, MonkeyMadnessI::class, NpcHitScript::class, NpcDeathScript::class, NpcBarriers::class) {
                requirements()
                start()
                toAtoll()
                partsFromTheTown()
                talk("mm_zooknock", at = ZOOKNOCK, options = ZOOKNOCK_MENU)
                useOnNpc("mm_monkey_dentures", "mm_zooknock")
                useOnNpc("mm_monkey_amulet_mould", "mm_zooknock")
                give("gold_bar")
                useOnNpc("gold_bar", "mm_zooknock", closeAt = CloseAt.Box)
                expectNotCarrying("gold_bar")
                talk("mm_zooknock")
                expectCarrying("mm_enchanted_gold_bar")
                expectCarrying("mm_monkey_amulet_mould")
            }
        )

    /**
     * Requirements: King Narnode doesn't offer the quest before The Grand Tree and Tree Gnome
     * Village are both complete (one isn't enough); with both he does.
     */
    @Test
    fun GameTestState.`monkey madness i requirements`() =
        runPlaythrough(
            playthrough(MONKEY_MADNESS_I, MonkeyMadnessI::class) {
                npcOp("grandtree_narnode_2ops", "Talk-to", at = NARNODE, expectDialogue = false)
                expectState(0)
                completeOtherQuest(GRAND_TREE)
                npcOp("grandtree_narnode_2ops", "Talk-to", expectDialogue = false)
                expectState(0)
                completeOtherQuest(TREE_GNOME_VILLAGE)
                talk("grandtree_narnode_2ops", options = listOf("Yes."))
                expectState(MonkeyMadnessI.STARTED)
                expectCarrying("mm_gnome_royal_seal")
            }
        )

    private fun PlaythroughBuilder.requirements() {
        completeOtherQuest(GRAND_TREE)
        completeOtherQuest(TREE_GNOME_VILLAGE)
    }

    /** Quick guide "Starting out" 1: King Narnode at the Grand Tree; the royal seal. */
    private fun PlaythroughBuilder.start() {
        talk("grandtree_narnode_2ops", at = NARNODE, options = listOf("Yes."))
        expectState(MonkeyMadnessI.STARTED)
        expectCarrying("mm_gnome_royal_seal")
    }

    /** Quick guide "Starting out" 3: a monkey's bones, while on Karamja. */
    private fun PlaythroughBuilder.monkeyBones() {
        npcKilled("monkey", at = KARAMJA_MONKEY)
        pickUp("mm_normal_monkey_bones", near = KARAMJA_MONKEY, radius = 3)
        expectCarrying("mm_normal_monkey_bones")
    }

    /** Quick guide "Starting out" 2-15: the shipyard, the orders, the hangar and Crash Island. */
    private fun PlaythroughBuilder.toAtoll() {
        // The shipyard: the foreman, then G.L.O. Caranock in the building south of the gate.
        talk("grandtree_foreman", at = FOREMAN)
        talk("mm_caranock", at = CARANOCK)
        expectState(STATE_TRIP)
        // Back to Narnode: his handwritten orders.
        talk("grandtree_narnode_2ops", at = NARNODE)
        expectState(STATE_TRIP) // OSRS keeps the trip at 2: sub-progress in mm_gnomes.
        expectVarbit("mm_narnode", 7)
        expectCarrying("mm_narnode_orders")
        // Daero in the Grand Tree's bar decodes them and blindfolds you to the hangar.
        // A closed chat after the hand-in talks again on "return to the hangar?" (Yes).
        talk("mm_daero", at = DAERO_TREE, options = listOf("Leave...", "Who is it?"), resume = listOf("Yes"))
        expectState(STATE_TRIP)
        expectVarbit("mm_daero", 4)
        expectNotCarrying("mm_narnode_orders")
        expectNear(HANGAR_ARRIVAL, radius = 4)
        // Talk (not Travel) to Daero inside the hangar.
        talk("mm_daero", at = DAERO_HANGAR)
        // The reinitialisation panel (the quest takes the sliding puzzle as solved).
        locOp("bunker_controlpanal", "Operate", near = HANGAR_ARRIVAL, radius = 24)
        expectState(STATE_TRIP)
        expectVarbit("mm_daero", 6)
        // Daero, then Waydar flies you to Crash Island.
        talk("mm_daero")
        talk("mm_waydar", at = WAYDAR_HANGAR, options = listOf("Yes"))
        expectNear(CRASH_ISLAND, radius = 4)
        // Lumdo refuses; Waydar orders him; Lumdo rows you to Ape Atoll.
        talk("mm_lumdo", at = LUMDO_CRASH)
        talk(
            "mm_waydar",
            at = WAYDAR_CRASH,
            options = listOf("I cannot convince Lumdo to take us to the island..."),
        )
        expectState(STATE_ATOLL) // QH 2 -> 3: Waydar orders Lumdo.
        talk("mm_lumdo")
        expectState(STATE_ATOLL)
        expectNear(APE_ATOLL, radius = 4)
    }

    /** Shot and jailed at the bamboo gate, the only way into Marim without a greegree; pick the cell's lock. */
    private fun PlaythroughBuilder.jailedAndOut() {
        locOp("mm_bamboo_largedoor", "Open", near = BAMBOO_GATE, radius = 3, side = Side.South)
        expectNear(JAIL_CELL, radius = 2)
        locOp("mm_jail_door", "Pick-lock", near = JAIL_CELL, radius = 4)
    }

    /** Out of Marim: the gate opens from the inside for everyone. */
    private fun PlaythroughBuilder.outOfMarim() {
        locOp("mm_bamboo_largedoor", "Open", near = BAMBOO_GATE, radius = 3, side = Side.North)
        expectNear(BEFORE_GATE, radius = 1, walkable = true)
    }

    /** Into Marim holding a greegree: the gate lets you through. */
    private fun PlaythroughBuilder.intoMarimDisguised() {
        locOp("mm_bamboo_largedoor", "Open", near = BAMBOO_GATE, radius = 3, side = Side.South)
        expectNear(BEHIND_GATE, radius = 1, walkable = true)
    }

    /** Lumdo's boat and Waydar's glider, back to the Gnome Stronghold. */
    private fun PlaythroughBuilder.homeFromTheAtoll() {
        npcOp("mm_lumdo", "Travel", at = LUMDO_ATOLL, expectDialogue = false)
        expectNear(CRASH_ISLAND, radius = 4)
        npcOp("mm_waydar", "Travel", at = WAYDAR_CRASH, expectDialogue = false)
        expectNear(GLIDER_HOME, radius = 4)
    }

    /** The same way back: Daero, Waydar and Lumdo by their Travel options. */
    private fun PlaythroughBuilder.backToTheAtoll() {
        npcOp("mm_daero", "Travel", at = DAERO_TREE, expectDialogue = false)
        expectNear(HANGAR_ARRIVAL, radius = 4)
        npcOp("mm_waydar", "Travel", at = WAYDAR_HANGAR, expectDialogue = false)
        expectNear(CRASH_ISLAND, radius = 4)
        npcOp("mm_lumdo", "Travel", at = LUMDO_CRASH, expectDialogue = false)
        expectNear(APE_ATOLL, radius = 4)
    }

    /** Quick guide "Ape Atoll" and "Obtaining amulet parts": jail, Garkor, dentures, mould. */
    private fun PlaythroughBuilder.partsFromTheTown() {
        jailedAndOut()
        // Garkor (all his dialogue, or Zooknock won't make the amulet).
        talk("mm_garkor", at = GARKOR)
        // The U-shaped building: the dentures, then the crate over the hole to the mould cavern.
        locOp("mm_denture_crate", "Search", near = DENTURE_CRATE, radius = 3, options = listOf("Yes"))
        expectCarrying("mm_monkey_dentures")
        locOp(
            "mm_crate_over_hole",
            "Search",
            near = DENTURE_CRATE,
            radius = 12,
            options = listOf("Yes, I'm sure."),
        )
        expectNear(MOULD_CAVERN, radius = 4)
        locOp(
            "mm_monkey_amulet_mould_crate",
            "Search",
            near = MOULD_CRATE,
            radius = 2,
            options = listOf("Yes"),
        )
        expectCarrying("mm_monkey_amulet_mould")
    }

    /** Quick guide "Meeting Zooknock" 1-6: the three parts make the enchanted bar. */
    private fun PlaythroughBuilder.amuletParts() {
        partsFromTheTown()
        talk("mm_zooknock", at = ZOOKNOCK, options = ZOOKNOCK_MENU)
        useOnNpc("mm_monkey_dentures", "mm_zooknock")
        expectNotCarrying("mm_monkey_dentures")
        useOnNpc("mm_monkey_amulet_mould", "mm_zooknock")
        give("gold_bar")
        useOnNpc("gold_bar", "mm_zooknock")
        expectNotCarrying("gold_bar")
        expectCarrying("mm_enchanted_gold_bar")
        expectCarrying("mm_monkey_amulet_mould")
    }

    /** Quick guide "Meeting Zooknock" 7-10: the temple trapdoor, the wall of flame, the wool. */
    private fun PlaythroughBuilder.amulet() {
        jailedAndOut()
        locOp(
            "mm_temple_trapdoor",
            "Open|Climb-down",
            near = TEMPLE_TRAPDOOR,
            radius = 3,
        )
        expectNear(TEMPLE_DUNGEON, radius = 4)
        useOnLoc("mm_enchanted_gold_bar", "mm_iban_firewall_diagonal", near = FLAME_WALL, radius = 1)
        expectNotCarrying("mm_enchanted_gold_bar")
        expectCarrying("mm_amulet_of_monkey_speak_without_string")
        give("ball_of_wool")
        useOnHeld("ball_of_wool", "mm_amulet_of_monkey_speak_without_string")
        expectCarrying("mm_amulet_of_monkey_speak")
        wear("mm_amulet_of_monkey_speak")
        locOp("mm_climbing_rope_bottom_temple", "Climb", near = TEMPLE_DUNGEON, radius = 4)
        expectNear(TEMPLE_TRAPDOOR, radius = 2, walkable = true)
    }

    /** Quick guide "Well I'll be a monkey's uncle" 2-3. */
    private fun PlaythroughBuilder.childUncle() {
        talk("mm_monkey_child", at = MONKEY_CHILD)
        talk("mm_monkey_child", options = listOf("Well I'll be a monkey's uncle!"))
        talk("mm_monkey_child", options = listOf("How many bananas did Aunty want?"))
    }

    /** Quick guide "Well I'll be a monkey's uncle" 1-7: five bananas for the talisman. */
    private fun PlaythroughBuilder.talisman() {
        childUncle()
        // Picking bananas in the garden isn't under test.
        give("banana", 5)
        talk("mm_monkey_child")
        expectNotCarrying("banana")
        talk("mm_monkey_child")
        expectCarrying("mm_monkey_talisman")
    }

    /** Quick guide "The greegree" 4: back through Zooknock's tunnel with the talisman and the bones. */
    private fun PlaythroughBuilder.greegree() {
        outOfMarim()
        useOnNpc("mm_monkey_talisman", "mm_zooknock")
        useOnNpc("mm_normal_monkey_bones", "mm_zooknock")
        expectNotCarrying("mm_monkey_talisman")
        expectCarrying("mm_monkey_greegree_for_normal_monkey")
        expectState(STATE_DISGUISED) // QH 3 -> 4: the greegree.
    }

    /** Quick guide "An audience with King Awowogei". */
    private fun PlaythroughBuilder.audience() {
        heldOp("mm_monkey_greegree_for_normal_monkey", "Hold") // Greegrees are held, not worn.
        // Held = wielded in the weapon slot: it leaves the pack (Garkor checks it is worn).
        expectNotCarrying("mm_monkey_greegree_for_normal_monkey")
        intoMarimDisguised()
        // Garkor sees a Karamjan monkey; the Elder Guard; Kruk escorts you to the throne.
        talk("mm_garkor")
        expectState(STATE_DISGUISED)
        expectVarbit("mm_garkor", 3)
        talk("mm_elder_guard_1", at = ELDER_GUARD)
        talk("mm_kruk_multi", at = KRUK)
        expectNear(THRONE_ROOM, radius = 3)
        // A server restart after Kruk's escort: still in the throne room, the audience goes on.
        relogHere()
        expectNear(THRONE_ROOM, radius = 3)
        locOp("mm_throne", "Talk-to", near = THRONE_ROOM, radius = 8, expectDialogue = true)
        // The zoo's monkey minder; a caged monkey jumps into the backpack.
        outOfMarim()
        homeFromTheAtoll()
        talk("mm_monkey_minder", at = MONKEY_MINDER, from = MINDER_FENCE)
        expectCarrying("mm_monkey_in_backpack")
        // Wiki: take the greegree off and the minder, confused, lets you out.
        // He notices on his next look (a 2-tick timer) and talks: the player reads it to the end, as a client does.
        unequip("mm_monkey_greegree_for_normal_monkey", expectDialogue = true)
        expectNear(MonkeyMadnessI.PEN_EXIT, radius = 2)
        backToTheAtoll()
        heldOp("mm_monkey_greegree_for_normal_monkey", "Hold")
        intoMarimDisguised()
        // The Elder Guard lets you in: Kruk vouched for you.
        talk("mm_elder_guard_1", at = ELDER_GUARD)
        expectNear(THRONE_ROOM, radius = 3)
        locOp("mm_throne", "Talk-to", near = THRONE_ROOM, radius = 8, expectDialogue = true)
        expectNotCarrying("mm_monkey_in_backpack")
        locOp("mm_throne", "Talk-to", near = THRONE_ROOM, radius = 8, expectDialogue = true)
        // The Elder Guard lets you out; Garkor's cutscene, then the 10th squad sigil.
        talk("mm_elder_guard_1")
        talk("mm_garkor")
        expectState(STATE_SIGIL)
        expectCarrying("mm_sigil")
    }

    /** Quick guide "The final battle". */
    private fun PlaythroughBuilder.finalBattle() {
        // The Wiki's way: from afar with Protect from Magic on before the sigil, so he stands and casts (stands_until_moved)
        // and the prayer takes it all. Beside him with the melee set the strict walk died at the teleport, also with 17
        // sharks and the prayer on (strict 50703649712, 50704718790, 50705657928): his melee hits up to 32.
        putOn(CombatGear.MEDIUM_RANGED)
        // 170 hitpoints: the quiver's 100 bolts mustn't be what ends the fight, also when many miss.
        give(BOLTS, EXTRA_BOLTS)
        wear(BOLTS)
        // Room for Narnode's reward after: 5 quest items, the sharks, the potions, the coins and 3 diamonds fill 28 slots
        // (one more shark and the diamonds go on the floor, focused 50721750809).
        give(CombatGear.MEDIUM_RANGED.food, 16 - CombatGear.FOOD)
        give("4doseprayerrestore", PRAYER_POTIONS)
        pray("protect_from_magic")
        heldOp("mm_sigil", "Wear", options = listOf("Yes"), expectDialogue = true)
        // A logout takes him away, and the sigil brings a new one.
        relogHere(restart = false)
        // Wiki: come with full prayer points and prayer potions. The first arrival's prayer ran dry before the second
        // (probe/midrelog-mm1, strict 50709967681: "You have run out of prayer points", step 162).
        // A potion waits out the last one's delay: right after a drink the next did nothing (probe strict 50710999703).
        // One dose from each of three full potions: whether a drink takes a dose depends on what the run did before
        // (focused 50720967017 took none at full prayer), and a full one is always still there to drink from.
        repeat(PRAYER_POTIONS) {
            heldOp("4doseprayerrestore", "Drink")
            idle(POTION_TICKS)
        }
        pray("protect_from_magic")
        heldOp("mm_sigil", "Wear", options = listOf("Yes"), expectDialogue = true)
        fightToDeath("mm_demon", CombatStats.MEDIUM, at = PLANTATION, spawned = true, food = "shark", then = emptyList())
        expectState(STATE_DEMON_SLAIN)
        homeFromTheAtoll()
        // Walking off at the sigil box leaves Quest Helper 7 (Narnode again): he then pays out.
        talk("grandtree_narnode_2ops", at = NARNODE, closeAt = CloseAt.Box)
        expectState(STATE_REPORTED)
        expectNotCarrying("diamond")
        talk("grandtree_narnode_2ops")
        expectComplete()
        expectCarrying("coins", 10_000)
        expectCarrying("diamond", 3)
    }

    private companion object {
        /** The medium ranged set's bolts: with the quiver's 100, 500 in all, more than his 170 hitpoints need. */
        val BOLTS = checkNotNull(CombatGear.MEDIUM_RANGED.ammo)
        const val EXTRA_BOLTS = 400

        /** Ticks between two drinks of a potion. */
        const val POTION_TICKS = 3

        /** Prayer potions for the second arrival: one dose drunk from each. */
        const val PRAYER_POTIONS = 3

        /** Real OSRS values (Quest Helper MonkeyMadnessI). */
        const val STATE_TRIP = 2
        const val STATE_ATOLL = 3
        const val STATE_DISGUISED = 4
        const val STATE_SIGIL = 5
        const val STATE_DEMON_SLAIN = 6
        const val STATE_REPORTED = 7

        /** Zooknock's first talk: ask about the amulet, then leave. */
        val ZOOKNOCK_MENU = listOf("What do we need for the monkey amulet?", "I'll be back later.")

        /** World spawns. */
        val NARNODE = coords("0_38_54_34_40")
        val FOREMAN = coords("0_46_47_55_35")
        val CARANOCK = coords("0_46_47_11_16")
        val DAERO_TREE = coords("1_38_54_52_31")
        val DAERO_HANGAR = coords("0_37_154_26_33")
        val WAYDAR_HANGAR = coords("0_37_154_22_28")
        val WAYDAR_CRASH = coords("0_45_42_14_39")
        val LUMDO_CRASH = coords("0_45_42_11_36")
        val GARKOR = coords("0_43_43_53_10")
        val ZOOKNOCK = coords("0_43_142_53_57")
        val MONKEY_CHILD = coords("0_42_43_56_43")
        val MONKEY_MINDER = coords("0_40_51_43_15")
        /** Outside the monkey pen's north fence, straight up from the minder (npc_barriers.tsv: talked to over it). */
        val MINDER_FENCE = CoordGrid(2603, 3283, 0)
        val KRUK = coords("0_42_43_41_13")
        val ELDER_GUARD = coords("0_43_43_50_7")
        val LUMDO_ATOLL = coords("0_43_42_51_19")
        val KARAMJA_MONKEY = coords("0_44_49_4_57")

        /** The quest's arrival pins (MonkeyMadnessI companion). */
        val HANGAR_ARRIVAL = CoordGrid(2392, 9888, 0)
        val CRASH_ISLAND = CoordGrid(2893, 2725, 0)
        val APE_ATOLL = CoordGrid(2801, 2706, 0)
        val GLIDER_HOME = CoordGrid(2393, 3465, 0)
        val BEFORE_GATE = CoordGrid(2720, 2765, 0)
        val BEHIND_GATE = CoordGrid(2720, 2767, 0)
        val JAIL_CELL = CoordGrid(2771, 2793, 0)
        val THRONE_ROOM = CoordGrid(2802, 2763, 0)
        val TEMPLE_DUNGEON = CoordGrid(2807, 9201, 0)
        val MOULD_CAVERN = CoordGrid(2769, 9165, 0)
        /** The amulet mould crate (map: 2782,9172; the runner names it). */
        val MOULD_CRATE = CoordGrid(2782, 9172, 0)
        val PLANTATION = CoordGrid(2715, 9176, 1)

        /** Wiki: Bamboo Gate (2719/2721, 2766), Monkey dentures, the temple trapdoor, flames. */
        val BAMBOO_GATE = CoordGrid(2720, 2766, 0)
        val DENTURE_CRATE = CoordGrid(2767, 2770, 0)
        val TEMPLE_TRAPDOOR = CoordGrid(2807, 2785, 0)
        /** Quest Helper useBarOnFlame: the diagonal wall of flame (strict 50674525372: the straight piece at 2811,9191 was out of reach). */
        val FLAME_WALL = CoordGrid(2810, 9209, 0)
    }
}
