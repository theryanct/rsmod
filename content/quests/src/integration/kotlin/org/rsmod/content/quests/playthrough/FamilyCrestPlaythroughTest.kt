package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.familycrest.FamilyCrest
import org.rsmod.content.quests.familycrest.FamilyCrest.Companion.FAMILY_CREST
import org.rsmod.map.CoordGrid

/**
 * Family Crest, one step per OSRS Wiki Quick guide step, from Dimintheis to the reassembled crest
 * (DoD full runner: state 0 to complete). Npc spots are the world spawns.
 *
 * Given, not played: the five cooked fish, the 'perfect' gold ore (Witchaven Dungeon's levers and
 * gold rocks), the rubies and moulds, an antipoison. Chronozon's death is published as a kill (the
 * four blast spells are combat, which isn't under test here; his weakness check runs on hits).
 */
@Execution(ExecutionMode.SAME_THREAD)
class FamilyCrestPlaythroughTest {
    @Test
    fun GameTestState.`family crest playthrough`() =
        runPlaythrough(
            playthrough(FAMILY_CREST, FamilyCrest::class) {
                // Requirements: 40 Mining, Smithing and Crafting, 59 Magic.
                setLevel("mining", 40)
                setLevel("smithing", 40)
                setLevel("crafting", 40)
                setLevel("magic", 59)
                // Quick guide 1: Dimintheis, south-east Varrock.
                talk(
                    "dimintheis",
                    at = DIMINTHEIS,
                    options = listOf("Why would a nobleman live in a dump like this?", "So where is this crest?", "Yes."),
                )
                expectState(FamilyCrest.STARTED)
                // Quick guide 2: Caleb in Catherby wants five kinds of cooked fish.
                talk(
                    "caleb_fitzharmon",
                    at = CALEB,
                    options = listOf("Are you Caleb Fitzharmon?", "So can I have your bit?", "Ok, I will get those."),
                )
                expectState(FamilyCrest.FISH)
                for (fish in listOf("shrimp", "salmon", "tuna", "bass", "swordfish")) give(fish)
                talk("caleb_fitzharmon", options = listOf("Uh... what happened to the rest of it?"))
                expectCarrying("caleb_crest")
                expectState(FamilyCrest.TOLD_OF_AVAN)
                // Quick guide 3: the Al Kharid gem trader points to Avan at the mine.
                // Al Kharid's other traders haven't seen him (Wiki transcript).
                talk("zeke", at = ZEKE, options = listOf("I'm in search of a man named Avan Fitzharmon."))
                expectHeard("Can't say as I've seen him...")
                expectState(FamilyCrest.TOLD_OF_AVAN)
                talk("gem_trader", at = GEM_TRADER, options = listOf("I'm in search of a man named Avan Fitzharmon."))
                expectState(FamilyCrest.GEM_TRADER)
                talk("avan", at = AVAN, options = listOf("I'm looking for a man named Avan Fitzharmon"))
                expectState(FamilyCrest.AVAN)
                // Quick guide 4: Boot in the Dwarven Mine knows where the gold is.
                talk("boot_the_dwarf", at = BOOT, options = listOf("Hello. I'm in search of very high quality gold."))
                expectState(FamilyCrest.BOOT)
                // Quick guide 5: 'perfect' gold smelted, then a ring and a necklace at a furnace.
                give("perfect_gold_ore", 2)
                give("ruby", 2)
                give("ring_mould")
                give("necklace_mould")
                useOnLoc("perfect_gold_ore", "varrock_diary_furnace", near = EDGEVILLE_FURNACE)
                useOnLoc("perfect_gold_ore", "varrock_diary_furnace", near = EDGEVILLE_FURNACE)
                expectCarrying("perfect_gold_bar", 2)
                useOnLoc(
                    "perfect_gold_bar",
                    "varrock_diary_furnace",
                    near = EDGEVILLE_FURNACE,
                    options = listOf("'Perfect' ring"),
                    expectDialogue = true,
                )
                useOnLoc(
                    "perfect_gold_bar",
                    "varrock_diary_furnace",
                    near = EDGEVILLE_FURNACE,
                    options = listOf("'Perfect' necklace"),
                    expectDialogue = true,
                )
                expectCarrying("perfect_ruby_ring")
                expectCarrying("perfect_ruby_necklace")
                // Quick guide 6: back to Avan with the jewellery.
                talk("avan", at = AVAN)
                expectCarrying("avan_crest")
                expectState(FamilyCrest.AVAN_PIECE)
                // Quick guide 7: Johnathon, upstairs in the Jolly Boar Inn, poisoned.
                talk("johnathon_fitzharmon", at = JOHNATHON)
                expectState(FamilyCrest.JOHNATHON)
                give("4doseantipoison")
                useOnNpc("4doseantipoison", "johnathon_fitzharmon", options = listOf("I will be on my way now."))
                expectState(FamilyCrest.CURED)
                // Quick guide 8: Chronozon (Edgeville Dungeon) drops Johnathon's piece.
                npcKilled("chronozon", at = CHRONOZON)
                pickUp("johnathon_crest", near = CHRONOZON)
                // Quick guide 9: the three pieces together, then to Dimintheis.
                useOnHeld("caleb_crest", "avan_crest", expectDialogue = true)
                expectCarrying("family_crest")
                talk("dimintheis", at = DIMINTHEIS)
                expectComplete()
                expectCarrying("steel_gauntlets")
            }
        )

    private companion object {
        val DIMINTHEIS = coords("0_51_53_17_12")
        val CALEB = coords("0_44_53_3_59")
        val GEM_TRADER = coords("0_51_50_23_12")
        val ZEKE = coords("0_51_49_24_54")
        val AVAN = coords("0_51_51_33_16")
        val BOOT = coords("0_46_153_40_18")
        val JOHNATHON = coords("1_51_54_14_49")
        val CHRONOZON = coords("0_48_155_15_17")
        /** Edgeville's furnace (the cache loc is varrock_diary_furnace). */
        val EDGEVILLE_FURNACE = CoordGrid(3110, 3499, 0)
    }
}
