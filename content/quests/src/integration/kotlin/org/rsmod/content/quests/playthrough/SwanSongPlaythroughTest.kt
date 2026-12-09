package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.ONE_SMALL_FAVOUR
import org.rsmod.content.quests.onesmallfavour.OsfItems
import org.rsmod.content.quests.swansong.SwanArmy
import org.rsmod.content.quests.swansong.SwanBoat
import org.rsmod.content.quests.swansong.SwanColony
import org.rsmod.content.quests.swansong.SwanSong
import org.rsmod.content.skills.cooking.scripts.Cooking
import org.rsmod.content.skills.fishing.scripts.Fishing
import org.rsmod.map.CoordGrid

/**
 * Swan Song, one step per OSRS Wiki Quick guide step, through the real ops: Herman outside the
 * colony, the Wise Old Man's runes in Draynor, the tunnel and the eight ambush trolls, the colony
 * gate, Herman's office, Franklin's firebox (logs + tinderbox), the metal press (5 iron bars) and
 * the five broken wall sections, Arnold's net and the quest fishing spot (Fishing's QuestFishing;
 * the three sea trolls on the 1st, 3rd and 4th catch), the monkfish hand-in, Wizard Frumscone
 * (declined once, then agreed), Malignius Mortifer (7 bones, the brown apron), the Crafting Guild
 * door, the Master Crafter by the door, the airtight pot, the bone seeds and Malignius' spell,
 * the final battle and Herman's reward.
 *
 * Cooking: the Cooking skill asks "How many?" (skillmulti, not driven by the runner) when more than
 * one raw fish is held, and burns at random, so the hand-in uses given cooked fish and the colony
 * range is tested on one fish ([fresh monkfish cooks on the colony range]).
 */
@Execution(ExecutionMode.SAME_THREAD)
class SwanSongPlaythroughTest {
    @Test
    fun GameTestState.`swan song playthrough`() =
        runPlaythrough(
            playthrough(SWAN, *SCRIPTS) {
                startRequirements()
                levels()
                // Quick guide 1: Herman outside the colony.
                talk(
                    "swan_multioutside",
                    at = OUTSIDE,
                    options = listOf("What's the rush?", "Do you need any help?", "I'm a brave adventurer! Can I try?"),
                )
                expectState(10)
                // 2: the Wise Old Man in Draynor, with his runes.
                give("bloodrune", 5)
                give("lavarune", 10)
                give("mistrune", 10)
                talk("wom_multi", at = WOM_DRAYNOR, options = listOf("You used to be a famous adventurer, didn't you?"))
                expectState(30)
                expectNotCarrying("bloodrune")
                // 3: back at the colony he waits by the tunnel.
                talk("swan_multioutside", options = listOf("I'm ready to fight."))
                expectState(50)
                // 4: through the tunnel, the eight sea trolls, the gate.
                locOp("swan_hole", "Enter", near = HOLE_SOUTH, radius = 1, expectDialogue = true)
                expectNear(CoordGrid(2344, 3656, 0), radius = 1)
                repeat(7) { kill("swan_troll_ambush", at = AMBUSH) }
                expectVarbit("swansong_ambush", 7)
                kill("swan_troll_ambush", at = AMBUSH)
                expectState(55)
                talk("swan_multioutside")
                locOp("swan_door_l", "Open", near = GATE, radius = 1, from = CoordGrid(2343, 3661, 0), expectDialogue = true)
                expectState(60)
                // 5: Herman in his office.
                talk("swan_herman", at = HERMAN)
                expectState(70)
                // 6: Franklin, his tinderbox.
                talk("swan_franklin", at = FRANKLIN)
                expectVarbit("swansong_franklin", 1)
                expectCarrying("tinderbox")
                // 7: logs in the firebox, lit.
                give("logs")
                useOnLoc("logs", "swan_machine_firebox", near = FIREBOX, radius = 1, expectDialogue = true)
                expectVarbit("swansong_franklin", 2)
                useOnLoc("tinderbox", "swan_machine_firebox_logs", near = FIREBOX, radius = 1, expectDialogue = true)
                expectVarbit("swansong_franklin", 3)
                // 8: five iron bars through the press.
                give("iron_bar", 5)
                repeat(5) { useOnLoc("iron_bar", "swan_machine_crusher", near = PRESS, radius = 1, expectDialogue = true) }
                expectCarrying("iron_sheet", 5)
                // Franklin's hammer.
                talk("swan_franklin")
                expectCarrying("hammer")
                // 9: the five broken sections of the west wall.
                for ((index, wall) in WALLS.withIndex()) {
                    useOnLoc("iron_sheet", WALL_LOCS[index], near = wall, radius = 0, expectDialogue = true)
                    expectVarbit("swansong_wall_${index + 1}", 1)
                }
                expectNotCarrying("iron_sheet")
                talk("swan_franklin")
                expectVarbit("swansong_franklin", 4)
                // 10: Arnold and his net.
                talk("swan_arnold", at = ARNOLD)
                expectVarbit("swansong_arnold", 1)
                expectCarrying("net")
                // 11: fresh monkfish; a sea troll on the 1st, 3rd and 4th catch.
                locOpUntil("swan_fishingspot", "Net", near = SPOT, obj = "swan_raw_monkfish", count = 1)
                kill("swan_troll_fishing_1")
                expectVarbit("swansong_trolls", 1)
                locOpUntil("swan_fishingspot", "Net", near = SPOT, obj = "swan_raw_monkfish", count = 3)
                kill("swan_troll_fishing_2")
                locOpUntil("swan_fishingspot", "Net", near = SPOT, obj = "swan_raw_monkfish", count = 4)
                kill("swan_troll_fishing_3")
                expectVarbit("swansong_trolls", 3)
                locOpUntil("swan_fishingspot", "Net", near = SPOT, obj = "swan_raw_monkfish", count = 5)
                // 12-13: cooked (see the class comment) and handed to Arnold.
                give("swan_monkfish", 5)
                talk("swan_arnold")
                expectVarbit("swansong_arnold", 6)
                expectVarbit("swansong_fish", 5)
                expectNotCarrying("swan_monkfish")
                // 14-15: Franklin, then the Wise Old Man and Herman.
                talk("swan_franklin")
                // QH 80: both jobs done, back to Herman.
                expectState(80)
                talk("swan_wom_office", at = WOM_OFFICE)
                expectState(90)
                // 16: Wizard Frumscone (walked away from once).
                talk("wizard_frumscone", at = FRUMSCONE, options = listOf("Enough of this - I'm off."))
                expectState(95)
                talk("wizard_frumscone", options = listOf("I'll see what the necromancer needs me to do."))
                expectState(100)
                // 17: Malignius Mortifer: 7 bones, the brown apron.
                talk("elemental_wizard_boss", at = MALIGNIUS)
                expectState(110)
                give("bones", 7)
                talk("elemental_wizard_boss")
                expectState(120)
                expectVarbit("swansong_bones", 7)
                expectCarrying("brown_apron")
                // 18: the Crafting Guild (apron worn) and the Master Crafter by the door.
                wear("brown_apron")
                locOp("craftingguilddoor", "Open", near = GUILD_DOOR, radius = 1, from = CoordGrid(2933, 3290, 0), expectDialogue = true)
                expectNear(CoordGrid(2933, 3288, 0), radius = 0)
                talk("master_crafter_3", at = CRAFTER)
                expectState(130)
                // 19: pot and pot lid into an airtight pot.
                give("pot_empty")
                give("potlid")
                useOnHeld("potlid", "pot_empty")
                expectCarrying("favour_airtight_pot")
                // 20: Malignius seals the bone seeds into it and sends you to the colony.
                talk("elemental_wizard_boss")
                expectState(140)
                expectCarrying("swan_army")
                expectNear(CoordGrid(2349, 3679, 0), radius = 3)
                // 21-22: the final battle and the Sea Troll Queen.
                // QH 150: Herman told, but not ready yet.
                talk("swan_herman", options = listOf("I'd like to get some stuff together first."))
                expectState(150)
                talk("swan_herman", options = listOf("I'm ready. Let's fight!"))
                expectState(170)
                expectNotCarrying("swan_army")
                kill("swan_seatroll_queen", at = QUEEN)
                expectState(180)
                // 23: Herman's reward. Interruption: closed before the token.
                talkAndClose("swan_herman", closeAfter = 4)
                expectState(180)
                talk("swan_herman")
                expectComplete()
                expectCarrying("coins", 25000)
            }
        )

    /** The colony's range cooks a fresh monkfish (Cooking skill, cooking.tsv row). */
    @Test
    fun GameTestState.`fresh monkfish cooks on the colony range`() =
        runPlaythrough(
            playthrough(SWAN, *SCRIPTS) {
                setLevel("cooking", 62)
                give("swan_raw_monkfish")
                locOp("swan_stove", "Cook", near = STOVE, radius = 1)
                idle(6) // The cook lands 4 ticks after the anim (weak queue, Cooking.kt).
                expectNotCarrying("swan_raw_monkfish")
            }
        )

    /**
     * The colony's monkfish spots stay shut until the quest is complete (FishingHooks gate: no
     * fish is caught). After it the Fishing skill takes the click (a full inventory stops it at
     * once; the catch loop itself is Fishing's own).
     */
    @Test
    fun GameTestState.`colony monkfish spots open after the quest`() =
        runPlaythrough(
            playthrough(SWAN, *SCRIPTS, Fishing::class) {
                setLevel("fishing", 99)
                give("net")
                npcOp("swan_fishingspot", "Net", at = MONKFISH_SPOT, expectDialogue = false)
                expectNotCarrying("raw_monkfish")
                forceState(200) // the quest's end state (completeOtherQuest is for other quests)
                give("bones", 27)
                npcOp("swan_fishingspot", "Net", at = MONKFISH_SPOT, expectDialogue = false)
                expectNotCarrying("raw_monkfish")
            }
        )

    /** Lost items: Malignius re-gives the apron; Franklin his hammer; the book from the desk. */
    @Test
    fun GameTestState.`swan song lost items`() =
        runPlaythrough(
            playthrough(SWAN, *SCRIPTS) {
                levels()
                forceState(120)
                talk("elemental_wizard_boss", at = MALIGNIUS, options = listOf("Could you spare me a brown apron?"))
                expectCarrying("brown_apron")
                locOp("swan_desk", "Search", near = DESK, radius = 1, expectDialogue = true)
                expectCarrying("swan_book")
                heldOp("swan_book", "Read", expectDialogue = true)
            }
        )

    /** Herman's start requirements (Wiki): One Small Favour, Garden of Tranquillity, 100 quest points. */
    private fun PlaythroughBuilder.startRequirements() {
        completeOtherQuest(ONE_SMALL_FAVOUR)
        completeOtherQuest(BuiltQuests.all.single { it.name == "Garden of Tranquillity" })
        setQuestPoints(100)
    }

    private fun PlaythroughBuilder.levels() {
        setLevel("magic", 66)
        setLevel("cooking", 62)
        setLevel("fishing", 99)
        setLevel("smithing", 45)
        setLevel("firemaking", 42)
        setLevel("crafting", 40)
    }

    private companion object {
        /** `SWAN_SONG` is internal to the quests module; the registry has it by name. */
        val SWAN = BuiltQuests.all.single { it.name == "Swan Song" }
        val SCRIPTS =
            arrayOf(
                SwanSong::class,
                SwanColony::class,
                SwanArmy::class,
                SwanBoat::class,
                OsfItems::class,
                Cooking::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            )

        /* Spawns: content/quests npcs.toml, world-spawns and generic-shops npcs.toml. */
        val OUTSIDE = coords("0_36_57_41_2")
        val HERMAN = coords("0_36_57_50_33")
        val WOM_OFFICE = coords("0_36_57_51_32")
        val FRANKLIN = coords("0_36_57_39_18")
        val ARNOLD = coords("0_36_57_26_43")
        val WOM_DRAYNOR = coords("0_48_50_17_54")
        val FRUMSCONE = coords("0_40_148_32_15")
        val MALIGNIUS = coords("0_46_51_46_4")
        val CRAFTER = coords("0_45_51_52_23")
        val MONKFISH_SPOT = coords("0_36_57_39_54")

        /* Cache map locs. */
        val HOLE_SOUTH = CoordGrid(2344, 3651, 0)
        val GATE = CoordGrid(2343, 3662, 0)
        val AMBUSH = CoordGrid(2342, 3659, 0)
        val FIREBOX = CoordGrid(2343, 3675, 0)
        val PRESS = CoordGrid(2341, 3675, 0)
        val STOVE = CoordGrid(2316, 3668, 0)
        val SPOT = CoordGrid(2311, 3696, 0)
        val DESK = CoordGrid(2353, 3682, 0)
        val GUILD_DOOR = CoordGrid(2933, 3289, 0)
        val QUEEN = CoordGrid(2341, 3701, 0)
        /** swansong_wall_1..5 (multilocs swan_wall_1..5) and their broken variants. */
        val WALLS =
            listOf(
                CoordGrid(2311, 3682, 0),
                CoordGrid(2311, 3681, 0),
                CoordGrid(2311, 3683, 0),
                CoordGrid(2311, 3685, 0),
                CoordGrid(2311, 3684, 0),
            )
        val WALL_LOCS =
            listOf("swan_broken_wall_1", "swan_broken_wall_2", "swan_broken_wall_3", "swan_broken_wall_1", "swan_broken_wall_2")
    }
}
