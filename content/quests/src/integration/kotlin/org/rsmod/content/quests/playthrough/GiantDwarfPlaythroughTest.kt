package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.giantdwarf.GiantDwarf
import org.rsmod.content.quests.giantdwarf.GiantDwarfItems
import org.rsmod.content.skills.magic.utility.MagicUtilityScript

/**
 * The Giant Dwarf, one step per OSRS Wiki Quick guide step, from the boatman to the exquisite
 * clothes (the first of the three items fit for a king). The boatman and Riki spawn as op-less
 * multinpc bases that the quest forwards (`QuestTalk.forwardBase`).
 *
 * Then the boots (Dromund's table, Telekinetic Grab), the axe (Thurgo at Mudskipper Point), Riki
 * and Blasidar (stage 40). Not driven yet: the Consortium's random ore and bar tasks.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GiantDwarfPlaythroughTest {
    @Test
    fun GameTestState.`giant dwarf playthrough`() =
        runPlaythrough(
            playthrough(GIANT_DWARF, GiantDwarf::class, GiantDwarfItems::class, MagicUtilityScript::class) {
                // Starting out: the boatman's trip ends in the statue; Commander Veldaban.
                talk(
                    "dwarf_city_boatman_mines",
                    at = BOATMAN,
                    options = listOf("That's a deal!", "Yes.", "Yes, I will do this."),
                    // A chat closed after the crash: Veldaban (whom the crash lands you by).
                    resumeNpc = "dwarf_city_black_guard_leader" to coords("0_44_159_12_40"),
                )
                expectState(10)
                // Blasidar the sculptor.
                talk(
                    "dwarf_city_shop_sculpture",
                    at = BLASIDAR,
                    options = listOf("Yes, I will do this."),
                )
                expectState(20)
                // Fit for a King, the clothes: Vermundi, Hugi the librarian, the bookcase ladder.
                talk(
                    "dwarf_city_shop_cloth_poor",
                    at = VERMUNDI,
                    options = listOf("Yes, I'm looking for some special clothes."),
                )
                talk(
                    "dwarf_city_librarian",
                    at = LIBRARIAN,
                    options = listOf("Do you know anything about King Alvis' clothes?"),
                )
                locOp(
                    "dwarf_keldagrim_bookcase_ladder",
                    "Climb",
                    near = LIBRARIAN,
                    radius = 12,
                    expectDialogue = true,
                )
                expectCarrying("dwarf_library_book")
                // Interruption: close Vermundi's menu before the book changes hands. The book
                // stays and the re-talk hands it over.
                talkAndClose("dwarf_city_shop_cloth_poor", closeAfter = 1)
                expectCarrying("dwarf_library_book")
                talk(
                    "dwarf_city_shop_cloth_poor",
                    options = listOf("Yes, about those special clothes again..."),
                )
                expectNotCarrying("dwarf_library_book")
                // Coal and logs in the spinning machine, lit with a tinderbox (16 Firemaking; 26+
                // never fails), then 200 coins for the clothes.
                setLevel("firemaking", 30)
                give("coal")
                give("logs")
                give("tinderbox")
                give("coins", 200)
                useOnLoc(
                    "coal",
                    "dwarf_keldagrim_spinning_machine",
                    near = VERMUNDI,
                    expectDialogue = true,
                )
                expectNotCarrying("coal")
                expectNotCarrying("logs")
                useOnLoc(
                    "tinderbox",
                    "dwarf_keldagrim_spinning_machine",
                    near = VERMUNDI,
                    expectDialogue = true,
                )
                talk(
                    "dwarf_city_shop_cloth_poor",
                    options = listOf("Yes, about those special clothes again...", "I'll pay."),
                )
                expectCarrying("dwarf_clothes")
                expectNotCarrying("coins")
                expectState(20)
                // Fit for a King, the boots: Saro, Dromund; the left boot from his table (14
                // Thieving, unseen: the line-of-sight roll pinned), the right by Telekinetic Grab.
                talk("dwarf_city_shop_armour", at = SARO, options = listOf("Yes, I'm looking for a pair of special boots."))
                talk("dwarf_city_excentric_dwarf", at = DROMUND)
                setLevel("thieving", 14)
                pinRandom(1)
                pickUp("dwarf_perfect_left_boot", near = LEFT_BOOT, radius = 2)
                expectCarrying("dwarf_perfect_left_boot")
                setLevel("magic", 33)
                give("airrune")
                give("lawrune")
                castOnObjFrom(
                    "magic_spellbook:telegrab",
                    "dwarf_perfect_right_boot",
                    near = RIGHT_BOOT,
                    from = RIGHT_BOOT.translate(-5, 0),
                    expectDialogue = true,
                )
                expectCarrying("dwarf_perfect_pair_of_boots")
                // The axe: Santiri's rusted battleaxe, Thurgo's repair (a redberry pie, then an
                // iron bar), three sapphires (12 Crafting).
                talk(
                    "dwarf_city_shop_weapons",
                    at = SANTIRI,
                    options =
                        listOf(
                            "Yes, I'm looking for a particular battleaxe.",
                            "Blasidar the sculptor needs it for his statue.",
                            "Perhaps I can repair the axe?",
                        ),
                )
                expectCarrying("dwarf_battleaxe_old")
                give("redberry_pie")
                give("iron_bar")
                talk(
                    "thurgo",
                    at = THURGO,
                    options =
                        listOf(
                            "Would you like a redberry pie?",
                            "Can you help me with this ancient axe?",
                            "Return to Keldagrim immediately.",
                        ),
                )
                expectCarrying("dwarf_battleaxe_sharpened")
                setLevel("crafting", 12)
                give("sapphire", 3)
                useOnHeld("dwarf_battleaxe_sharpened", "sapphire", expectDialogue = true)
                expectCarrying("dwarf_battleaxe_new")
                // Riki wears all three; Blasidar is pleased and sends you to the Consortium.
                talk("dwarf_city_shop_sculpture_model_multi", at = RIKI)
                expectState(30)
                talk("dwarf_city_shop_sculpture", at = BLASIDAR)
                expectState(40)
            }
        )

    /** Turning the boatman's offer down leaves the quest unstarted. */
    @Test
    fun GameTestState.`giant dwarf declined start`() =
        runPlaythrough(
            playthrough(GIANT_DWARF, GiantDwarf::class, GiantDwarfItems::class) {
                talk(
                    "dwarf_city_boatman_mines",
                    at = BOATMAN,
                    options = listOf("I prefer the mines to the city."),
                )
                expectState(0)
            }
        )

    private companion object {
        /** `GIANT_DWARF` is internal to the quests module; the registry has it by name. */
        val GIANT_DWARF = BuiltQuests.all.single { it.name == "The Giant Dwarf" }

        val BOATMAN = coords("0_44_158_26_17")
        val BLASIDAR = coords("0_45_159_27_29")
        val VERMUNDI = coords("0_45_159_7_12")
        val LIBRARIAN = coords("0_44_159_46_49")
        val SARO = coords("0_44_159_11_22")
        val DROMUND = coords("0_44_159_22_48")
        val LEFT_BOOT = coords("0_44_159_22_44")
        val RIGHT_BOOT = coords("0_44_159_20_50")
        val SANTIRI = coords("0_44_159_11_54")
        val THURGO = coords("0_46_49_57_8")
        val RIKI = coords("0_45_159_24_31")
    }
}
