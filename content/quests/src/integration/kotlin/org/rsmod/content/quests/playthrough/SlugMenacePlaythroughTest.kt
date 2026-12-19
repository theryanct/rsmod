package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.seaslug.SeaSlug.Companion.SEA_SLUG
import org.rsmod.content.quests.slugmenace.SlugMenace
import org.rsmod.content.quests.slugmenace.SlugMenace.Companion.SLUG_MENACE
import org.rsmod.content.quests.wanted.Wanted.Companion.WANTED
import org.rsmod.map.CoordGrid

/**
 * The Slug Menace, one step per OSRS Wiki Quick guide step (DoD full runner: state 0 to complete).
 * Npc spots are the world spawns (Witchaven's multinpc bases); loc spots are from the rev 243 map.
 *
 * Given, not played: the swamp paste, the chisel and rune essence (the dead sea slug is picked up). The desk's
 * Thieving roll and each rune's shaping / empowering roll are pinned to succeed (pinRandom). The
 * Slug Prince's death is published as a kill (combat isn't under test).
 */
@Execution(ExecutionMode.SAME_THREAD)
class SlugMenacePlaythroughTest {
    @Test
    fun GameTestState.`slug menace playthrough`() =
        runPlaythrough(
            playthrough(SLUG_MENACE, SlugMenace::class, TempSpawnsScript::class) {
                // Requirements: Wanted! and Sea Slug; 30 Runecraft, Slayer, Crafting, Thieving.
                completeOtherQuest(WANTED)
                completeOtherQuest(SEA_SLUG)
                for (skill in listOf("runecrafting", "slayer", "crafting", "thieving")) setLevel(skill, 30)
                // Strict stands in the Prince's fight for real: with 10 Hitpoints he kills the player.
                if (PlaythroughMode.strict) for (skill in listOf("hitpoints", "defence")) setLevel(skill, 99)
                // Quick guide 1: Sir Tiffy in Falador Park hands over a Commorb v2 and the mission.
                talk("rd_teleporter_guy", at = TIFFY, options = listOf("Do you have any jobs for me yet?", "Yes.", "Goodbye."))
                expectState(SlugMenace.STARTED)
                expectCarrying("slug2_crystal_ball")
                // Quick guide 2: Col. O'Niall on Witchaven's pier.
                talk("slug2_oniall", at = ONIALL, options = listOf("That's enough for now."))
                expectState(SlugMenace.MET_ONIALL)
                // Quick guide 3: Holgart, Brother Maledict and Mayor Hobb; scan the Mayor.
                talk("holgartland", at = HOLGART)
                talk("slug2_maledict", at = MALEDICT, options = listOf("That's enough for now."))
                expectVarbit("slug2_npc_track3", 1) // QH talkedToMaledict
                talk("slug2_hobb", at = HOBB, options = listOf("I'm here to relax.", "Nothing at the moment thanks."))
                expectVarbit("slug2_npc_track2", 1) // QH talkedToHobb
                heldOp("slug2_crystal_ball", "Scan", expectDialogue = true)
                expectVarbit("slug2_scan_mayor", 1)
                talk("slug2_oniall", at = ONIALL, options = listOf("That's enough for now."))
                expectState(SlugMenace.SHRINE)
                // Quick guide 4: the shrine's false wall (Witchaven Dungeon), the Imposing Doors, a scan.
                locOp("slug2_hidden_entrance", "Push", near = FALSE_WALL, expectDialogue = true)
                locOp("slug2_hidden_entrance", "Enter", near = FALSE_WALL)
                locOp("slug2_cave_doors_closed", "Open", near = DOORS, expectDialogue = true)
                heldOp("slug2_crystal_ball", "Scan", expectDialogue = true)
                expectState(SlugMenace.DOOR_SCANNED)
                expectCarrying("slug2_transcript")
                // QH 4 pickUpDeadSlug: the dead sea slug by the doors; Savant calls on the Commorb.
                pickUp("slug2_seaslug_young", near = SLUG) // placed on its objs.toml tile (toml obj spawns are not loaded in tests)
                expectVarbit("slug2_haveslug", 1)
                // Quick guide 5: Jorral at the outpost translates; Savant names Mother Mallum.
                talk("makinghistory_jorral", at = JORRAL, options = speakAbout("The Slug Menace"))
                expectState(SlugMenace.MALLUM_KNOWN, plainOnly = true)
                // The savant calls on the commorb after Jorral (a closed Jorral chat leaves the quest
                // here; Contact is the natural redo).
                heldOp("slug2_crystal_ball", "Contact", expectDialogue = true)
                expectState(SlugMenace.MALLUM_KNOWN)
                talk("slug2_oniall", at = ONIALL)
                expectState(SlugMenace.TOLD_ONIALL)
                // Quick guide 6: Maledict is possessed and wants his pages.
                talk("slug2_maledict", at = MALEDICT)
                expectState(SlugMenace.PAGES)
                // Quick guide 7: the three pages: Hobb's desk, Lovecraft, O'Niall's torn fragments.
                pinRandom(1)
                locOp("slug2_mayors_desk", "Search", near = DESK, expectDialogue = true)
                expectCarrying("slug2_page1")
                talk("slug2_lovecraft", at = LOVECRAFT, options = listOf("You are a bit too strange for me. Bye."))
                expectCarrying("slug2_page2")
                talk("slug2_oniall", at = ONIALL)
                expectCarrying("slug2_page4a")
                give("swamppaste")
                useOnHeld("swamppaste", "slug2_page4a", expectDialogue = true)
                expectState(SlugMenace.GLUE_KNOWN)
                // Bailey (the Fishing Platform) makes glue from the dead sea slug: QH 11.
                // The strict walker doesn't know the boats: out with Jeb, back with Sea Slug's Holgart.
                if (PlaythroughMode.strict) npcOp("slug2_jeb", "Travel", at = JEB, expectDialogue = true)
                talk("bailey", at = BAILEY)
                expectCarrying("slug2_slug_paste")
                expectState(SlugMenace.GLUE_MADE)
                if (PlaythroughMode.strict) npcOp("holgartplatform", "Travel", at = HOLGART_PLATFORM, expectDialogue = true)
                useOnHeld("slug2_slug_paste", "slug2_page4a", expectDialogue = true)
                expectCarrying("slug2_page3")
                expectVarbit("slug2_fixed_page", 1)
                expectState(SlugMenace.GLUE_MADE)
                // Quick guide 8: shape the five runes from the pages, empower each at its altar.
                give("chisel")
                give("blankrune", RUNES.size)
                // The strict walker doesn't know the ruins: in with the talisman, out by the portal.
                if (PlaythroughMode.strict) setVarp("runemysteries", 6)
                for ((label, page, altar) in RUNES) {
                    val name = label.lowercase()
                    pinRandom(1)
                    heldOp(page, "Shape-$label", expectDialogue = true)
                    expectCarrying("slug2_rune_${name}_blank")
                    if (PlaythroughMode.strict) {
                        // Not by Edgeville: the runner would walk into the Wilderness warning.
                        if (name == "mind") standAt(CoordGrid(2965, 3385, 0))
                        give("${name}_talisman")
                        useOnLoc("${name}_talisman", "${name}temple_ruined", near = RUINS.getValue(label), radius = 8)
                    }
                    pinRandom(1)
                    useOnLoc("slug2_rune_${name}_blank", "${name}_altar", near = altar, expectDialogue = true)
                    expectCarrying("slug2_rune_$name")
                    if (PlaythroughMode.strict) locOp("${name}temple_exit_portal", "Use", near = altar, radius = 24)
                }
                // Strict walks from the mind altar back to the shrine in parts: Falador, East Ardougne, the false wall.
                if (PlaythroughMode.strict) {
                    for (stop in listOf(CoordGrid(2965, 3385, 0), CoordGrid(2661, 3305, 0))) standAt(stop)
                    locOp("slug2_hidden_entrance", "Enter", near = FALSE_WALL)
                }
                // Quick guide 9: the runes on the Imposing Doors; the Slug Prince comes out.
                for ((index, rune) in RUNES.withIndex()) {
                    val last = index == RUNES.lastIndex
                    useOnLoc("slug2_rune_${rune.first.lowercase()}", "slug2_cave_doors_closed", near = DOORS, expectDialogue = last)
                }
                expectVarbit("slug2_used_runes", 31)
                expectState(SlugMenace.GLUE_MADE) // QH: the fight is stage 11 with all runes used
                // The relog after the doors open sends the Prince away with the old session; the
                // doors' Open re-enters the fight (Wiki "Reentering the fight").
                locOp("slug2_cave_doors_closed", "Open", near = DOORS, expectDialogue = true)
                npcKilled("slug2_the_slug_prince", at = PRINCE_SPAWN, scripted = true)
                expectState(SlugMenace.PRINCE_DEAD)
                // Quick guide 10: Savant on the Commorb (Mother Mallum), then Sir Tiffy.
                heldOp("slug2_crystal_ball", "Contact", expectDialogue = true)
                talk("rd_teleporter_guy", at = TIFFY)
                expectComplete()
            }
        )

    private companion object {
        val TIFFY = coords("0_46_52_53_45")
        val ONIALL = coords("0_42_51_52_46")
        val HOLGART = coords("0_42_51_35_40")
        val MALEDICT = coords("0_42_51_34_20")
        val HOBB = coords("0_42_51_23_28")
        val JORRAL = coords("0_38_52_4_18")
        val LOVECRAFT = coords("0_42_51_46_28")
        val BAILEY = coords("0_43_51_12_11")
        val JEB = coords("0_42_51_33_40")
        val HOLGART_PLATFORM = coords("0_43_51_29_10")
        val DESK = CoordGrid(2708, 3294, 0)
        val FALSE_WALL = CoordGrid(2701, 9688, 0)
        val DOORS = CoordGrid(2348, 5093, 0)
        val SLUG = CoordGrid(2352, 5095, 0)
        val PRINCE_SPAWN = CoordGrid(2349, 5097, 0)

        /** Beside each altar's ruins (RunecraftData's way out). */
        val RUINS =
            mapOf(
                "Air" to CoordGrid(2983, 3288, 0),
                "Earth" to CoordGrid(3304, 3472, 0),
                "Fire" to CoordGrid(3310, 3252, 0),
                "Water" to CoordGrid(3183, 3162, 0),
                "Mind" to CoordGrid(2980, 3511, 0),
            )

        /** Rune, the page that shapes it, its altar (inside each altar's ruins). */
        val RUNES =
            listOf(
                Triple("Air", "slug2_page1", CoordGrid(2843, 4833, 0)),
                Triple("Earth", "slug2_page1", CoordGrid(2657, 4840, 0)),
                Triple("Fire", "slug2_page2", CoordGrid(2584, 4837, 0)),
                Triple("Water", "slug2_page2", CoordGrid(2715, 4835, 0)),
                Triple("Mind", "slug2_page3", CoordGrid(2785, 4840, 0)),
            )
    }
}
