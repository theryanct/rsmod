package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.content.quests.undergroundpass.UndergroundPass
import org.rsmod.content.quests.undergroundpass.UndergroundPass.Companion.UNDERGROUND_PASS
import org.rsmod.map.CoordGrid

/**
 * Underground Pass, one step per OSRS Wiki Quick guide step: King Lathas, Koftik at the entrance and
 * by the bridge, the fire arrow at the guide rope, the rope swing and the plank, the four orbs of
 * light in the furnace, the Well of Iban, the mud tunnel and the pipe, the unicorn's railing and
 * boulder, the paladins' badges and the horn in the well, the Doors of Iban, Niloof and Klank,
 * Kardia's cat and chest, the three demons' amulets, the dwarf brew and tinderbox on Iban's tomb,
 * Kalrag, the dove, a disciple's robes, Iban's temple, the Well of Voyage and King Lathas again.
 * Loc coords are the real map's (cache loc placements; the runner takes the closest of that name).
 *
 * Not driven (nothing in the quest binds them; the generic obstacle fallbacks own them): the odd
 * markings in the orb corridor (optional), the grid and its lever, the slave-cage lockpick, the
 * ledge and the stone bridge maze. Travel between areas is not under test (the runner stands
 * the player next to each npc/loc). Fights aren't simulated (`npcKilled`). Thieving 99 makes the
 * orb trap's disarm roll certain (40 + Thieving out of 100), so no forceState is needed.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class UndergroundPassPlaythroughTest {
    @Test
    fun GameTestState.`underground pass playthrough`() =
        runPlaythrough(
            playthrough(UNDERGROUND_PASS, UndergroundPass::class) {
                start()
                bridge()
                orbs()
                unicorn()
                paladinsAndDoors()
                dwarves(interrupt = false)
                witch()
                dollParts()
                temple()
                finish(interrupt = false)
            }
        )

    /**
     * Interruption: closing Klank's chat before his gauntlets and King Lathas's before the reward
     * keeps the state and the quest items; talking again hands them over (and completes) once.
     */
    @Test
    fun GameTestState.`underground pass close at each hand-in`() =
        runPlaythrough(
            playthrough(UNDERGROUND_PASS, UndergroundPass::class) {
                start()
                bridge()
                orbs()
                unicorn()
                paladinsAndDoors()
                dwarves(interrupt = true)
                witch()
                dollParts()
                temple()
                finish(interrupt = true)
            }
        )

    /** Requirements: King Lathas only starts it with Biohazard done and 25 Ranged. */
    @Test
    fun GameTestState.`underground pass requirements`() =
        runPlaythrough(
            playthrough(UNDERGROUND_PASS, UndergroundPass::class) {
                setLevel("ranged", 25)
                talk("kinglathas", at = LATHAS)
                expectState(0)
                completeOtherQuest(BIOHAZARD)
                setLevel("ranged", 24)
                talk("kinglathas")
                expectState(0)
                setLevel("ranged", 25)
                talk("kinglathas", options = listOf("I am. What's our plan?", "Yes."))
                expectState(UndergroundPass.STARTED)
            }
        )

    /** Quick guide "Starting out" 1-2: King Lathas, then Koftik by the cave (Biohazard, 25 Ranged). */
    private fun PlaythroughBuilder.start() {
        completeOtherQuest(BIOHAZARD)
        setLevel("ranged", 25)
        talk("kinglathas", at = LATHAS, options = listOf("I am. What's our plan?", "Yes."))
        expectState(UndergroundPass.STARTED)
        talk("caveguide1", at = KOFTIK_OUTSIDE, options = listOf("I'll take my chances."))
        expectState(UndergroundPass.KOFTIK_MET)
        locOp("upass_caveentrance2", "Enter", near = CAVE_ENTRANCE, radius = 1)
        expectNear(PASS_START, radius = 0)
    }

    /** Quick guide "Starting out" 3-9: Koftik's cloth, the fire arrow, the rope swing, the plank. */
    private fun PlaythroughBuilder.bridge() {
        talk("caveguide2", at = KOFTIK_BRIDGE, options = listOf("Probably just litter."))
        expectCarrying("damp_cloth")
        give("bronze_arrow")
        useOnHeld("damp_cloth", "bronze_arrow")
        expectCarrying("unlitarrow")
        expectNotCarrying("damp_cloth")
        useOnLoc("unlitarrow", "fire", near = CAMP_FIRE, radius = 1)
        expectCarrying("litarrow")
        give("shortbow")
        wear("shortbow")
        // The rope is across the river: fired at from the east bank (3-7 tiles east, the ap op).
        locOp("oldbridge_guiderope", "Fire-at", near = GUIDE_ROPE, radius = 1, from = FIRE_SPOT)
        expectState(UndergroundPass.BRIDGE_CROSSED)
        expectNotCarrying("litarrow")
        expectNear(BRIDGE_WEST, radius = 0)
        // The plank from the north room and a rope tied to the rock over the pit.
        give("woodplank")
        give("rope")
        useOnLoc("rope", "obstical_rockswing_norope", near = ROPE_SWING, radius = 1)
        // TODO: the grid and the lever by its gate aren't bound by the quest (generic fallbacks).
        talk("caveguide3", at = KOFTIK_GRID)
    }

    /** Quick guide "Orbs of light": the four orbs, the furnace and the Well of Iban. */
    private fun PlaythroughBuilder.orbs() {
        // The north path: the plank over a flat rock, then the orb.
        useOnLoc("woodplank", "upass_double_springtrap_trigger", near = FLAT_ROCK, radius = 0)
        expectCarrying("woodplank")
        locOp("caveorb_vis", "Take", near = ORB_2, radius = 0)
        expectCarrying("caveorb2")
        locOp("caveorb_vis", "Take", near = ORB_3, radius = 0)
        expectCarrying("caveorb3")
        locOp("caveorb_vis", "Take", near = ORB_4, radius = 0)
        expectCarrying("caveorb4")
        // The last orb: search the rock beneath it and disarm the trap (Thieving 99: certain).
        setLevel("thieving", 99)
        locOp(
            "upass_logtrap_trigger",
            "Search",
            near = ORB_1,
            radius = 0,
            options = listOf("Yes, I'll give it a go."),
            expectDialogue = true,
        )
        expectCarrying("caveorb1")
        // Climbing down before the orbs are destroyed is refused.
        locOp("cave_well", "Climb-down", near = WELL_OF_IBAN, radius = 1)
        expectState(UndergroundPass.BRIDGE_CROSSED)
        for (orb in ORBS) {
            useOnLoc(orb, "furnace_upass", near = FURNACE, radius = 1)
            expectNotCarrying(orb)
        }
        locOp("cave_well", "Climb-down", near = WELL_OF_IBAN, radius = 1)
        expectState(UndergroundPass.WELL_DESCENDED)
        expectNear(WELL_BOTTOM, radius = 0)
        // Optional: the stacked crates' 2 salmon and 2 meat pies.
        locOp("cavefood1", "Search", near = FOOD_CRATE, radius = 1)
        expectCarrying("salmon", 2)
        expectCarrying("meat_pie", 2)
        // The spade on the loose mud, past the slave cells (the cage lockpick isn't quest-bound).
        give("spade")
        useOnLoc("spade", "upass_mud", near = LOOSE_MUD, radius = 1)
        expectNear(MUD_TUNNEL, radius = 0)
        // TODO: the ledge and the stone bridge maze aren't bound by the quest (generic fallbacks).
        talk("caveguide4", at = KOFTIK_MAZE)
        locOp("upass_pipe6", "Squeeze-through", near = UNICORN_PIPE, radius = 0)
    }

    /** Quick guide "Cold blooded killing" 1-3: the railing, the boulder and the horn. */
    private fun PlaythroughBuilder.unicorn() {
        locOp("cave_railings3", "Search", near = UNICORN_CAGE, radius = 1)
        expectCarrying("caverailing")
        npcOp("boulder_upass", "Push", at = BOULDER)
        expectState(UndergroundPass.UNICORN_CRUSHED)
        locOp("unicorncage_destroyed_upass", "Search", near = SMASHED_CAGE, radius = 1)
        expectCarrying("cave_unicorn_horn")
    }

    /** Quick guide "Cold blooded killing" 4-8: the paladins, their badges, the well and the doors. */
    private fun PlaythroughBuilder.paladinsAndDoors() {
        // Optional: any paladin's supplies (7 free slots).
        talk("upass_paladin1", at = PALADINS[0])
        expectCarrying("stew")
        expectCarrying("2doseprayerrestore")
        for ((index, at) in PALADINS.withIndex()) {
            npcKilled("upass_paladin${index + 1}", at = at)
            pickUp("paladinbadge${index + 1}", near = at, radius = 2)
            expectCarrying("paladinbadge${index + 1}")
            // A server restart halfway through the paladins: the badges taken so far are kept.
            if (index == 1) {
                relogHere()
                expectCarrying("paladinbadge1")
                expectCarrying("paladinbadge2")
            }
        }
        // The doors stay shut until all four are in the well.
        locOp("cavetempledoor2l", "Open", near = IBAN_DOORS, radius = 1)
        expectState(UndergroundPass.UNICORN_CRUSHED)
        for (badge in 1..3) {
            useOnLoc("paladinbadge$badge", "bloodwell_upass", near = BLOOD_WELL, radius = 1)
            expectNotCarrying("paladinbadge$badge")
        }
        expectState(UndergroundPass.UNICORN_CRUSHED)
        useOnLoc("cave_unicorn_horn", "bloodwell_upass", near = BLOOD_WELL, radius = 1)
        expectState(UndergroundPass.DOORS_OPEN)
        locOp("cavetempledoor2l", "Open", near = IBAN_DOORS, radius = 1)
        expectNear(IBAN_DOORS_LAIR, radius = 0)
        expectVarbit("upass_seen_temple", 1)
        talk("caveguide5", at = KOFTIK_LAIR)
    }

    /** Quick guide "Iban's cavern" 1-3: the tunnel down, Niloof and Klank's gauntlets. */
    private fun PlaythroughBuilder.dwarves(interrupt: Boolean) {
        locOp("cavewalltunnel_upass_down", "Descend", near = TUNNEL_DOWN, radius = 1)
        expectNear(DWARF_OUTPOST, radius = 0)
        talk("upassdwarf1", at = NILOOF)
        expectState(UndergroundPass.NILOOF_MET)
        if (interrupt) {
            talkAndClose("upassdwarf2", closeAfter = 2, at = KLANK)
            expectNotCarrying("klanks_gauntlets")
            talk("upassdwarf2", options = listOf("What happened to them?"))
        } else {
            talk("upassdwarf2", at = KLANK, options = listOf("What happened to them?"))
        }
        expectCarrying("klanks_gauntlets")
        // A second talk is the "again" chat (his 5,000-coin pair), not a second free pair.
        talk("upassdwarf2", options = listOf("Take care Klank."))
        expectCarrying("klanks_gauntlets", 1)
    }

    /** Quick guide "Iban's cavern" 4-7: the window, the cat, the door and Kardia's chest. */
    private fun PlaythroughBuilder.witch() {
        locOp("cavewalltunnel_upass_up", "Ascend", near = TUNNEL_UP, radius = 1)
        locOp("upass_witchwindow", "Search", near = WITCH_WINDOW, radius = 0, expectDialogue = true)
        npcOp("cavewitchcat", "Pick-up", at = WITCH_CAT, expectDialogue = false)
        expectCarrying("cavewitchcat")
        witchDoor()
        expectNotCarrying("cavewitchcat")
        expectVarbit("upass_gavecat", 1)
        witchDoor()
        locOp("cavewitchchest", "Open", near = WITCH_CHEST, radius = 0, expectDialogue = true)
        expectState(UndergroundPass.DOLL_FOUND)
        expectCarrying("ibandoll")
        expectCarrying("old_journal")
    }

    /** The door is the west edge of its tile: opened from that tile (outside, east of the edge). */
    private fun PlaythroughBuilder.witchDoor() {
        locOp(
            "cavewitch_door",
            "Open",
            near = WITCH_DOOR,
            radius = 0,
            from = WITCH_DOOR,
            expectDialogue = true,
        )
    }

    /** Quick guide "Iban's cavern" 8-12 and "Kalrag & the Soulless": the doll's four parts. */
    private fun PlaythroughBuilder.dollParts() {
        // Iban's shadow: the three demons' amulets in the chest north of Doomion.
        for ((index, entry) in DEMONS.withIndex()) {
            val (demon, at) = entry
            npcKilled(demon, at = at)
            pickUp("${demon}_amulet", near = at, radius = 2)
            expectCarrying("${demon}_amulet")
            // A server restart between the demons: the first amulet is still carried.
            if (index == 0) {
                relogHere()
                expectCarrying("${demon}_amulet")
            }
        }
        locOp("upassshutchest1", "Open", near = SHADOW_CHEST, radius = 0, expectDialogue = true)
        for ((demon, _) in DEMONS) expectNotCarrying("${demon}_amulet")
        // With the doll carried, the part goes straight onto it (Wiki: Song of the Elves change).
        expectVarbit("upass_shadow_on_doll", 1)
        expectNotCarrying("ibansshadow")
        // Iban's ashes: a bucket of dwarf brew and a tinderbox on his tomb.
        give("bucket_empty")
        useOnLoc("bucket_empty", "upassdwarfbrewbarrel", near = BREW_BARREL, radius = 1)
        expectCarrying("upassdwarfbrew")
        useOnLoc("upassdwarfbrew", "ibantomb_left", near = IBAN_TOMB, radius = 1)
        expectVarbit("upass_brew_tomb", 1)
        expectNotCarrying("upassdwarfbrew")
        give("tinderbox")
        useOnLoc("tinderbox", "ibantomb_left", near = IBAN_TOMB, radius = 1)
        expectVarbit("upass_ashes_on_doll", 1)
        // Kalrag's venom.
        npcKilled("kalrag", at = KALRAG)
        expectVarbit("upass_venom_on_doll", 1)
        // Iban's dove: Klank's gauntlets on, the circled half-soulless cage.
        wear("klanks_gauntlets")
        locOp("upass_cage_dummy", "Search", near = DOVE_CAGE, radius = 0, expectDialogue = true)
        expectVarbit("upass_dove_on_doll", 1)
        expectNotCarrying("ibansdove")
    }

    /** Quick guide "Confronting Iban": the robes, the temple and the Well of Voyage. */
    private fun PlaythroughBuilder.temple() {
        npcKilled("ibanmonk", at = DISCIPLE)
        pickUp("zamrobetop", near = DISCIPLE, radius = 2)
        pickUp("zamrobebottom", near = DISCIPLE, radius = 2)
        wear("zamrobetop")
        wear("zamrobebottom")
        // Entered from outside (east of the doors).
        locOp(
            "upass_templedoor_closed_right",
            "Open",
            near = TEMPLE_DOOR,
            radius = 0,
            from = TEMPLE_OUTSIDE,
            expectDialogue = true,
        )
        expectState(UndergroundPass.TEMPLE_ENTERED)
        useOnLoc(
            "ibandoll",
            "cave_temple_altar",
            near = WELL_OF_VOYAGE,
            radius = 1,
            expectDialogue = true,
        )
        expectState(UndergroundPass.IBAN_DEAD)
        expectNotCarrying("ibandoll")
        expectCarrying("ibanstaff")
        // Koftik leads you out at once (the quest's simplification of "Speak to Koftik").
        expectNear(OUTSIDE_PASS, radius = 0)
    }

    /** Quick guide "Confronting Iban" last step: King Lathas. */
    private fun PlaythroughBuilder.finish(interrupt: Boolean) {
        if (interrupt) {
            talkAndClose("kinglathas", closeAfter = 2, at = LATHAS)
            expectState(UndergroundPass.IBAN_DEAD)
            expectCarrying("old_journal")
            talk("kinglathas", options = listOf("I assume you have a plan?"))
        } else {
            talk("kinglathas", at = LATHAS, options = listOf("I assume you have a plan?"))
        }
        expectComplete()
        // Wiki: all quest items are removed on completion; the staff and gauntlets stay.
        expectNotCarrying("old_journal")
        expectNotCarrying("caverailing")
        expectCarrying("ibanstaff")
    }

    private companion object {
        /** World spawns (npcs.toml: `kinglathas`, `caveguide1`-`5`, the pass npcs). */
        val LATHAS = coords("1_40_51_18_30")
        val KOFTIK_OUTSIDE = coords("0_38_51_4_51")
        val KOFTIK_BRIDGE = coords("0_38_151_17_52")
        val KOFTIK_GRID = coords("0_38_151_52_14")
        val KOFTIK_MAZE = coords("0_37_150_54_7")
        val KOFTIK_LAIR = coords("1_33_73_59_53")
        val BOULDER = coords("0_37_149_29_60")
        val PALADINS =
            listOf(coords("0_37_151_56_57"), coords("0_37_151_54_57"), coords("0_37_151_58_55"))
        val NILOOF = coords("0_36_153_11_15")
        val KLANK = coords("0_36_153_25_25")
        val KALRAG = coords("0_36_154_52_55")
        val WITCH_CAT = coords("1_33_72_11_11")
        val DEMONS =
            listOf(
                "othainian" to coords("1_33_71_10_18"),
                "doomion" to coords("1_33_71_22_21"),
                "holthion" to coords("1_33_71_20_10"),
            )
        val DISCIPLE = coords("1_33_72_37_38")

        /** Real map (cache loc placements). */
        val CAVE_ENTRANCE = CoordGrid(2433, 3313, 0)
        val CAMP_FIRE = CoordGrid(2451, 9715, 0)
        val GUIDE_ROPE = CoordGrid(2443, 9718, 0)
        val ROPE_SWING = CoordGrid(2460, 9699, 0)
        val FLAT_ROCK = CoordGrid(2393, 9676, 0)
        val ORB_1 = CoordGrid(2382, 9668, 0)
        val ORB_2 = CoordGrid(2386, 9677, 0)
        val ORB_3 = CoordGrid(2385, 9685, 0)
        val ORB_4 = CoordGrid(2416, 9698, 0)
        val FURNACE = CoordGrid(2454, 9683, 0)
        val WELL_OF_IBAN = CoordGrid(2416, 9674, 0)
        val FOOD_CRATE = CoordGrid(2417, 9658, 0)
        val LOOSE_MUD = CoordGrid(2393, 9650, 0)
        val UNICORN_PIPE = CoordGrid(2417, 9605, 0)
        val UNICORN_CAGE = CoordGrid(2397, 9605, 0)
        val SMASHED_CAGE = CoordGrid(2371, 9603, 0)
        val BLOOD_WELL = CoordGrid(2373, 9718, 0)
        val IBAN_DOORS = CoordGrid(2368, 9717, 0)
        val TUNNEL_DOWN = CoordGrid(2150, 4545, 1)
        val TUNNEL_UP = CoordGrid(2336, 9793, 0)
        val WITCH_WINDOW = CoordGrid(2158, 4565, 1)
        val WITCH_DOOR = CoordGrid(2158, 4566, 1)
        val WITCH_CHEST = CoordGrid(2157, 4564, 1)
        val SHADOW_CHEST = CoordGrid(2136, 4578, 1)
        val BREW_BARREL = CoordGrid(2327, 9799, 0)
        val IBAN_TOMB = CoordGrid(2356, 9800, 0)
        val DOVE_CAGE = CoordGrid(2134, 4702, 1)
        val TEMPLE_DOOR = CoordGrid(2143, 4648, 1)
        val WELL_OF_VOYAGE = CoordGrid(2136, 4647, 1)

        /** Where the quest's script puts the player (its telejumps). */
        val PASS_START = CoordGrid(2495, 9714, 0)
        /** 4 tiles east of the rope, on the bridge row (the "right position"). */
        val FIRE_SPOT = CoordGrid(2447, 9717, 0)
        val BRIDGE_WEST = CoordGrid(2442, 9717, 0)
        val WELL_BOTTOM = CoordGrid(2420, 9660, 0)
        val MUD_TUNNEL = CoordGrid(2392, 9646, 0)
        val IBAN_DOORS_LAIR = CoordGrid(2173, 4725, 1)
        val DWARF_OUTPOST = CoordGrid(2336, 9794, 0)
        val TEMPLE_OUTSIDE = CoordGrid(2144, 4648, 1)
        val OUTSIDE_PASS = CoordGrid(2433, 3312, 0)

        val ORBS = listOf("caveorb1", "caveorb2", "caveorb3", "caveorb4")
    }
}
