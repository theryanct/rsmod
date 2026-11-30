package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.food.Eating
import org.rsmod.content.quests.forgettabletale.ForgettableTale
import org.rsmod.content.quests.forgettabletale.ForgettableTaleMines
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.giantdwarf.GiantDwarf
import org.rsmod.content.skills.cooking.scripts.Brewing
import org.rsmod.content.skills.farming.Farming
import org.rsmod.plugin.scripts.PluginScript

/**
 * Forgettable Tale..., one step per OSRS Wiki Quick guide step, through the real ops: the seeds,
 * the Kelda Hops Patch (Farming: rake, plant, harvest; the growth is the patch's saved planting
 * minute set back), the Keldagrim vat (Cooking's brewing: water, malt, hops, yeast; the
 * fermentation is the vat's saved start minute set back), the valve and barrel, the tale, the
 * boards, the three chasm puzzles (machinery clicks on `forget_puzzleN`), the archive and the
 * finale beer in the Laughing Miner. Interruptions: a closed dialogue at each hand-in, and a relog
 * at each stage (the mines: after riding back to Keldagrim, since logging out down there moves
 * you out by design). Requirements: Fishing Contest and The Giant Dwarf to start, Farming 17 to
 * plant, Cooking 22 to brew.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ForgettableTalePlaythroughTest {
    @Test
    fun GameTestState.`forgettable tale playthrough`() =
        runPlaythrough(
            playthrough(FORGETTABLE_TALE, *SCRIPTS) {
                prereqs()
                // Wiki: "If you log out at anytime while in the cave, you will be transported out in
                // the city, and your progress will be saved." (map square 29_77, all levels)
                expectLoginRelocation(1856..1919, 4928..4991, to = KELDAGRIM_RETURN, reason = "logout in the mines")
                setLevel("cooking", 21)
                setLevel("farming", 16)
                // Starting out: Veldaban; the intro ends at the drunken dwarf's house.
                talk("dwarf_city_black_guard_leader", at = VELDABAN, options = listOf("Very interested!", "Yes.", "Yes."))
                expectState(10 /* ours 10 */)
                relog()
                talk("dwarf_city_drunken_dwarf_multi", at = DWARF, options = listOf(RED_AXE))
                expectState(20 /* ours 15 */)
                give("beer")
                // Interruption: close before the beer changes hands.
                talkAndClose("dwarf_city_drunken_dwarf_multi", closeAfter = 1, options = listOf(RED_AXE))
                expectCarrying("beer")
                talk("dwarf_city_drunken_dwarf_multi", options = listOf(RED_AXE))
                expectState(30 /* ours 20 */)
                expectCarrying("kelda_hop_seed")
                expectNotCarrying("beer")
                relog()

                // Getting the seeds: the rowdy dwarf (his request: a banana), Khorvak, Gauss.
                setVarp("forget_rowdy_item", 5)
                talk("dwarf_city_rowdy_dwarf", at = ROWDY)
                give("banana")
                talkAndClose("dwarf_city_rowdy_dwarf", closeAfter = 1)
                expectCarrying("banana")
                talk("dwarf_city_rowdy_dwarf")
                expectNotCarrying("banana")
                expectCarrying("kelda_hop_seed", 2)
                give("dwarven_stout")
                talk("dwarfrock_engineer2", at = KHORVAK, options = listOf("What if I offer you a drink?"))
                expectNotCarrying("dwarven_stout")
                expectCarrying("kelda_hop_seed", 3)
                talk("dwarf_city_dwarf_man6", at = GAUSS)
                expectCarrying("kelda_hop_seed", 4)
                expectState(40 /* ours 28 */)
                relog()

                // Planting the crops: Rind's permission, the rake, the seeds (17 Farming), harvest.
                talkAndClose("dwarf_city_gardener_dwarf", closeAfter = 2, at = RIND)
                expectState(40 /* ours 28 */)
                talk("dwarf_city_gardener_dwarf")
                expectState(40 /* ours 30 */)
                give("rake")
                give("dibber")
                locOp("kelda_hop_patch_weeds_3", "Rake", near = PATCH)
                expectVarbit("forget_farming", 3)
                useOnLoc("kelda_hop_seed", "farming_hops_patch_keldagrim", near = PATCH)
                expectCarrying("kelda_hop_seed", 4)
                setLevel("farming", 17)
                useOnLoc("kelda_hop_seed", "farming_hops_patch_keldagrim", near = PATCH)
                expectNotCarrying("kelda_hop_seed")
                expectState(40 /* ours 32 */)
                relog()
                // 20 minutes pass: the patch's planting minute, set back.
                setVarp("farming_kelda_planted", 0)
                locOp("kelda_hops_seed", "Inspect", near = PATCH, expectDialogue = true)
                expectVarbit("forget_farming", 8)
                expectState(40 /* ours 35 */)
                locOp("kelda_hops_fullygrown", "Harvest", near = PATCH)
                expectCarrying("kelda_hops")
                expectState(50 /* ours 40 */)
                relog()

                // Brewing: 2 water, 2 malt, the hops (22 Cooking), the yeast; valve, glass.
                give("bucket_water", 2)
                give("barley_malt", 2)
                give("ale_yeast")
                useOnLoc("bucket_water", "brewing_vat_1", near = VAT)
                useOnLoc("bucket_water", "brewing_vat_1", near = VAT)
                useOnLoc("barley_malt", "brewing_vat_1", near = VAT)
                useOnLoc("barley_malt", "brewing_vat_1", near = VAT)
                expectVarbit("brewing_vat_varbit_1", 2)
                useOnLoc("kelda_hops", "brewing_vat_1", near = VAT)
                expectCarrying("kelda_hops")
                setLevel("cooking", 22)
                useOnLoc("kelda_hops", "brewing_vat_1", near = VAT, expectDialogue = true)
                expectNotCarrying("kelda_hops")
                useOnLoc("ale_yeast", "brewing_vat_1", near = VAT)
                expectState(50 /* ours 45 */)
                relog()
                // 15-20 minutes pass: the vat's start minute, set back.
                setVarp("brew_vat_1", 0)
                locOp("vat_valve_1", "Turn", near = VAT, expectDialogue = true)
                expectVarbit("brewing_barrel_varbit_1", 3)
                useOnLoc("beer_glass", "brewing_barrel_1", near = VAT, expectDialogue = true)
                expectCarrying("kelda_stout")
                expectState(60 /* ours 50 */)
                relog()
                talkAndClose("dwarf_city_drunken_dwarf_multi", closeAfter = 2, options = listOf(RED_AXE))
                expectCarrying("kelda_stout")
                talk("dwarf_city_drunken_dwarf_multi", options = listOf(RED_AXE))
                expectNotCarrying("kelda_stout")
                expectState(70 /* ours 60 */)
                relog()

                // Exploring the closed tunnel: the conductor, the company director.
                talk("dwarf_city_train_conductor1", at = CONDUCTOR, options = listOf("Ask about closed off tunnel."))
                expectState(80 /* ours 70 */)
                relog()
                talk("dwarf_city_director_purple_pewter", at = DIRECTOR, options = listOf("Can you help me with a boarded up tunnel?"))
                expectState(100 /* ours 80 */)
                expectVarbit("forget_boarding_removed", 1)
                relog()
                placeLoc("forget_train_return_cart", CART)
                locOp("forget_train_return_cart", "Ride", near = CART, expectDialogue = true)
                expectState(100 /* ours 81 */)

                // Room 1.
                chasm(1, listOf(P1_PART1, P1_PART2), P1_EXIT, startState = 100) // ours PART1 82 = QH 100
                expectState(105 /* ours 90 */)
                // Room 2: overheard on arrival (in the ride's dialogue); crawl on.
                locOp("forget_story_exit_next", "Enter", near = ROOM2_NEXT, expectDialogue = true)
                expectState(110 /* ours 100 */)
                // Mid-quest relog in the mines: ride back first (a logout there moves you out).
                locOp("forget_train_cart", "Return", near = CHASM_CART, options = listOf("Yes."), expectDialogue = true)
                relog()
                locOp("forget_train_return_cart", "Ride", near = CART)
                // Room 3.
                chasm(2, listOf(P2_PART1, P2_PART2), P2_EXIT)
                expectState(115 /* ours 110 */)
                // Room 4: the three documents.
                locOp("forget_metal_crate_withpapers1", "Search", near = ROOM4, expectDialogue = true)
                locOp("forget_metal_crate_withpapers2", "Search", near = ROOM4, expectDialogue = true)
                locOp("forget_metal_crate_withpapers3", "Search", near = ROOM4, expectDialogue = true)
                locOp("dwarf_keldagrim_metal_bookcase", "Search", near = BOOKCASE, expectDialogue = true)
                locOp("forget_story_exit_next", "Enter", near = ROOM4_NEXT, options = listOf("Yes."), expectDialogue = true)
                expectState(118 /* ours 120 */)
                // Room 5, then room 6's scene and the memory wipe.
                chasm(3, listOf(P3_PART1, P3_PART2), P3_EXIT)
                expectState(120 /* ours 130 */)
                relog()

                // Finishing up: Veldaban, then a beer in the Laughing Miner.
                talk("dwarf_city_black_guard_leader")
                expectState(130 /* ours 135 */)
                relog()
                give("beer")
                standAt(PUB)
                heldOp("beer", "Drink", expectDialogue = true)
                expectComplete()
                expectCarrying("mature_dwarven_stout", 2)
            }
        )

    /** Rind's optional letter to Elstan (2 marrentill seeds), with a lost-letter copy. */
    @Test
    fun GameTestState.`forgettable tale rind's letter`() =
        runPlaythrough(
            playthrough(FORGETTABLE_TALE, *SCRIPTS) {
                prereqs()
                forceState(40 /* ours 30 */)
                setVarp("forget_step", 30)
                talk("dwarf_city_gardener_dwarf", at = RIND, options = listOf("Alright, I'll deliver that letter for you."))
                expectCarrying("forget_gardener_letter")
                relog()
                talk("elstan", at = ELSTAN)
                expectNotCarrying("forget_gardener_letter")
                talk("dwarf_city_gardener_dwarf")
                expectCarrying("marrentill_seed", 2)
            }
        )

    /** Lost items come back: the seeds (the dwarf), the hops (Rind), the stout (the barmaid). */
    @Test
    fun GameTestState.`forgettable tale lost items`() =
        runPlaythrough(
            playthrough(FORGETTABLE_TALE, *SCRIPTS) {
                prereqs()
                forceState(30 /* ours 20 */)
                setVarp("forget_step", 20)
                setVarbit("forget_beer_given", 1)
                talk("dwarf_city_drunken_dwarf_multi", at = DWARF, options = listOf(RED_AXE))
                expectCarrying("kelda_hop_seed")
                forceState(50 /* ours 40 */)
                setVarp("forget_step", 40)
                talk("dwarf_city_gardener_dwarf", at = RIND)
                expectCarrying("kelda_hops")
                forceState(60 /* ours 50 */)
                setVarp("forget_step", 50)
                talk("dwarf_city_barmaid_poor", at = BARMAID, options = listOf("I'd like a Kelda stout please."))
                expectCarrying("kelda_stout")
            }
        )

    /** Without Fishing Contest, Veldaban points you at it (Wiki); the quest doesn't start. */
    @Test
    fun GameTestState.`forgettable tale needs fishing contest`() =
        runPlaythrough(
            playthrough(FORGETTABLE_TALE, *SCRIPTS) {
                completeOtherQuest(GIANT_DWARF)
                talk("dwarf_city_black_guard_leader", at = VELDABAN)
                expectState(0)
            }
        )

    /** Before The Giant Dwarf is finished, Veldaban only has that quest's lines. */
    @Test
    fun GameTestState.`forgettable tale needs the giant dwarf`() =
        runPlaythrough(
            playthrough(FORGETTABLE_TALE, *SCRIPTS, GiantDwarf::class) {
                completeOtherQuest(FISHING_CONTEST)
                setVarbit("giantdwarf_quest", 10)
                talk("dwarf_city_black_guard_leader", at = VELDABAN)
                expectState(0)
            }
        )

    /** "Some other time, perhaps." leaves the quest unstarted. */
    @Test
    fun GameTestState.`forgettable tale declined start`() =
        runPlaythrough(
            playthrough(FORGETTABLE_TALE, *SCRIPTS) {
                prereqs()
                talk("dwarf_city_black_guard_leader", at = VELDABAN, options = listOf("Some other time, perhaps."))
                expectState(0)
            }
        )

    private fun PlaythroughBuilder.prereqs() {
        completeOtherQuest(GIANT_DWARF)
        completeOtherQuest(FISHING_CONTEST)
        setVarbit("giantdwarf_current_company", 1)
    }

    /**
     * One chasm: the start box, the machinery set for each part (clicks as the server cycles
     * them: green, yellow, none), the cart to each platform box and back, then the exit path.
     */
    private fun PlaythroughBuilder.chasm(puzzle: Int, parts: List<Map<Char, Int>>, exit: Map<Char, Int>, startState: Int? = null) {
        val sim = SwitchSim(START[puzzle - 1])
        locOp("keldagrim_track_junction_card_box", "Search", near = CARD_BOX, expectDialogue = true)
        if (startState != null) expectState(startState)
        for ((part, target) in (parts + listOf(exit)).withIndex()) {
            locOp("keldagrim_track_junction_control_box", "Control", near = MACHINERY)
            for (letter in sim.clicksFor(target)) ifButton("forget_puzzle$puzzle:switch_$letter")
            ifButton("forget_puzzle$puzzle:ok_button")
            // Room 4 (after chasm 2) has no arrival dialogue; every other ride has one.
            locOp("forget_train_cart", "Ride", near = CHASM_CART, expectDialogue = part < parts.size || puzzle != 2)
            if (part < parts.size) sim.gain(BOXES[puzzle - 1][part])
        }
    }

    /** Mirrors ForgettableTaleMines.clickSwitch: 0 -> green (if free) -> yellow (if free) -> 0. */
    private class SwitchSim(start: Pair<Int, Int>) {
        private val set = HashMap<Char, Int>()
        private var green = start.first
        private var yellow = start.second

        fun gain(stones: Pair<Int, Int>) {
            green += stones.first
            yellow += stones.second
        }

        private fun free(value: Int, held: Int) = held - set.values.count { it == value }

        private fun click(letter: Char) {
            val current = set[letter] ?: 0
            val g = free(GREEN, green) + if (current == GREEN) 1 else 0
            val y = free(YELLOW, yellow) + if (current == YELLOW) 1 else 0
            val next =
                when (current) {
                    0 -> if (g > 0) GREEN else if (y > 0) YELLOW else 0
                    GREEN -> if (y > 0) YELLOW else 0
                    else -> 0
                }
            if (next == 0) set.remove(letter) else set[letter] = next
        }

        fun clicksFor(target: Map<Char, Int>): List<Char> {
            val out = ArrayList<Char>()
            for (letter in set.keys.toList().sorted()) {
                if (target[letter] == set[letter]) continue
                repeat(3) {
                    if ((set[letter] ?: 0) != 0) {
                        click(letter)
                        out += letter
                    }
                }
            }
            for ((letter, want) in target.entries.sortedBy { if (it.value == YELLOW) 0 else 1 }) {
                repeat(3) {
                    if ((set[letter] ?: 0) != want) {
                        click(letter)
                        out += letter
                    }
                }
                check(set[letter] == want) { "switch $letter can't reach $want with $green green, $yellow yellow" }
            }
            return out
        }
    }

    private companion object {
        val FORGETTABLE_TALE = BuiltQuests.all.single { it.name == "Forgettable Tale..." }
        val GIANT_DWARF = BuiltQuests.all.single { it.name == "The Giant Dwarf" }
        val FISHING_CONTEST = BuiltQuests.all.single { it.name == "Fishing Contest" }

        val SCRIPTS =
            arrayOf<KClass<out PluginScript>>(
                ForgettableTale::class,
                ForgettableTaleMines::class,
                Farming::class,
                Brewing::class,
                Eating::class,
            )

        const val RED_AXE = "I need to know about the Red Axe..."
        const val GREEN = 1
        const val YELLOW = 2

        // World spawns (world-spawns npcs_members_infobox.toml, generic-shops npcs.toml).
        val VELDABAN = coords("0_44_159_12_40")
        val DWARF = coords("0_45_159_32_46")
        val BARMAID = coords("0_45_159_36_18")
        val ROWDY = coords("0_45_159_36_16")
        val KHORVAK = coords("0_44_154_48_20")
        val GAUSS = coords("0_44_159_23_19")
        val RIND = coords("0_44_159_39_19")
        val ELSTAN = coords("0_47_51_45_41")
        val CONDUCTOR = coords("0_45_159_39_4")
        val DIRECTOR = coords("1_44_159_54_20")

        /** Cache map: west of the Kelda Hops Patch (2853-2856,10203-10206; edge tiles are reachable), the Laughing Miner vat. */
        val PATCH = coords("0_44_159_36_28")
        val VAT = coords("1_45_159_37_18")
        /** The cart ForgettableTaleMines places on the tunnel track (2926,10159). */
        val CART = coords("0_45_158_46_47")
        /** Where a login in the mines puts you (ForgettableTaleMines.KELDAGRIM_RETURN, 2926,10161). */
        val KELDAGRIM_RETURN = coords("0_45_158_46_49")
        val PUB = coords("0_45_159_35_17")

        // The mines (map square 29_77): the chasm's box, machinery and cart; rooms 2 and 4.
        val CARD_BOX = coords("1_29_77_6_26")
        val MACHINERY = coords("1_29_77_4_27")
        val CHASM_CART = coords("1_29_77_8_29")
        val ROOM2_NEXT = coords("2_29_77_33_54")
        val ROOM4 = coords("2_29_77_50_38")
        val BOOKCASE = coords("2_29_77_48_34")
        val ROOM4_NEXT = coords("2_29_77_58_37")

        /** Stones in each chasm's start box, then its first and second platform boxes. */
        val START = listOf(1 to 1, 1 to 2, 2 to 2)
        val BOXES = listOf(listOf(1 to 0, 0 to 1), listOf(1 to 0, 1 to 0), listOf(1 to 1, 1 to 1))

        // The Wiki's Part 1-3 images per chasm (G green, Y yellow).
        val P1_PART1 = mapOf('a' to YELLOW, 'c' to GREEN)
        val P1_PART2 = mapOf('a' to GREEN, 'b' to YELLOW, 'e' to GREEN)
        val P1_EXIT = mapOf('a' to YELLOW, 'c' to YELLOW, 'f' to GREEN, 'g' to GREEN)
        val P2_PART1 = mapOf('a' to GREEN, 'b' to YELLOW, 'e' to YELLOW)
        val P2_PART2 = mapOf('a' to YELLOW, 'c' to YELLOW, 'f' to GREEN, 'k' to GREEN)
        val P2_EXIT = mapOf('a' to GREEN, 'b' to GREEN, 'd' to YELLOW, 'j' to GREEN, 'l' to YELLOW)
        val P3_PART1 = mapOf('a' to GREEN, 'b' to GREEN, 'd' to YELLOW, 'f' to YELLOW)
        val P3_PART2 = mapOf('a' to YELLOW, 'c' to YELLOW, 'e' to YELLOW, 'g' to GREEN, 'i' to GREEN, 'l' to GREEN)
        val P3_EXIT =
            mapOf('a' to GREEN, 'b' to GREEN, 'd' to YELLOW, 'f' to GREEN, 'h' to YELLOW, 'k' to GREEN, 'n' to YELLOW, 'q' to YELLOW)
    }
}
