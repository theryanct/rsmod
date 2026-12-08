package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.IN_AID_OF_THE_MYREQUE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyrequeInn
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyrequeLibrary
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyrequeStore
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyrequeTithe
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyrequeTomb
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyrequeTrek
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.skills.crafting.Crafting
import org.rsmod.content.skills.magic.utility.MagicUtilityScript
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyrequeTown
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.IN_SEARCH_OF_THE_MYREQUE
import org.rsmod.map.CoordGrid

/**
 * In Aid of the Myreque (OSRS Wiki walkthrough; Quest Helper InAidOfTheMyreque). Part 1: Veliaf's
 * job, Florin's locked gate, the food chest and the citizens' tip about the inn. Part 2: the inn's
 * broken wall, the trapdoor rubble and the cellar's fifteen loads.
 */
class InAidOfTheMyrequePlaythroughTest {
    @Test
    fun GameTestState.`part 1 veliaf, the gate, the food chest and the inn tip`() {
        runPlaythrough(
            playthrough(IN_AID_OF_THE_MYREQUE, InAidOfTheMyreque::class) {
                completeOtherQuest(IN_SEARCH_OF_THE_MYREQUE)
                setLevel("agility", 25)
                setLevel("crafting", 25)
                setLevel("mining", 15)
                setLevel("magic", 7)
                standAt(VELIAF.translate(1, 0), teleport = true)
                talk("route_veliaf_hurtz", at = VELIAF, options = listOf("Yes."))
                expectState(InAidOfTheMyreque.STARTED)

                // The town gate is locked; Florin shouts from inside.
                standAt(OUTSIDE_GATE, teleport = true)
                locOp("burgh_fencegate_l", "Open", near = GATE)
                expectHeard("The gate has been locked.")
                expectState(InAidOfTheMyreque.AT_GATE)

                give("trout")
                useOnLoc("trout", "burgh_quest_food_chest_open", near = CHEST)
                expectNotCarrying("trout")
                expectHeard("You gingerly place the food into the chest.")
                expectState(InAidOfTheMyreque.FED)

                // Fed, the town lets the player in.
                locOp("burgh_fencegate_l", "Open", near = GATE)
                expectNear(INSIDE_GATE, radius = 1)

                standAt(RAZVAN.translate(1, 0), teleport = true)
                talk(
                    "burgh_vilager_rat_2",
                    at = RAZVAN,
                    options = listOf("Are there any 'out of the way' places here?", "Okay, thanks."),
                )
                expectHeard("Well, there's the inn.")
                expectState(InAidOfTheMyreque.INN_TIP)
            }
        )
    }

    @Test
    fun GameTestState.`part 2 the inn, the trapdoor and the cellar rubble`() {
        runPlaythrough(
            playthrough(IN_AID_OF_THE_MYREQUE, InAidOfTheMyreque::class, InAidOfTheMyrequeInn::class) {
                completeOtherQuest(IN_SEARCH_OF_THE_MYREQUE)
                setVarbit("myreque_2_quest", InAidOfTheMyreque.INN_TIP)
                setLevel("agility", 25)
                setLevel("mining", 15)
                give("bronze_pickaxe")
                give("spade")
                give("bucket_empty", 5)

                // Over the inn's broken wall, then the pickaxe on the rubble over the trapdoor.
                standAt(OUTSIDE_WALL, teleport = true)
                locOp("burgh_inn_climb_over", "Climb-over", near = WALL)
                expectNear(INSIDE_WALL, radius = 1)
                useOnLoc("bronze_pickaxe", "burgh_inn_rubble_blocked", near = BLOCKED, radius = 2)
                expectState(InAidOfTheMyreque.RUBBLE_CLEARED)
                locOp("burgh_inn_trapdoor_closed", "Open", near = TRAPDOOR, radius = 2)
                expectState(InAidOfTheMyreque.TRAPDOOR_OPEN)
                locOp("burgh_inn_trapdoor_open", "Climb-down", near = TRAPDOOR, radius = 2)
                expectNear(InAidOfTheMyrequeInn.CELLAR_LANDING, radius = 2)
                expectState(InAidOfTheMyreque.IN_CELLAR)

                // Fifteen loads (five buckets of three): mine the pile, then scoop it up.
                val pile = InAidOfTheMyrequeInn.RUBBLE[0]
                repeat(InAidOfTheMyrequeInn.LOADS) {
                    locOp("burgh_rubble_a_1", "Mine", near = pile, radius = 0)
                    idle(4)
                    locOp("burgh_rubble_a_4", "Remove", near = pile, radius = 0)
                }
                expectState(InAidOfTheMyreque.CELLAR_CLEARED)
                expectCarrying("burgh_plaster_inscription_ivandis")
                expectCarrying("burgh_efaritay_info_scroll")
                expectCarrying("burgh_rubble_bucket_3", 5)
            }
        )
    }

    @Test
    fun GameTestState.`part 3 aurel's roof, wall and stock crate`() {
        runPlaythrough(
            playthrough(IN_AID_OF_THE_MYREQUE, InAidOfTheMyreque::class, InAidOfTheMyrequeStore::class) {
                completeOtherQuest(IN_SEARCH_OF_THE_MYREQUE)
                setVarbit("myreque_2_quest", InAidOfTheMyreque.CELLAR_CLEARED)
                give("hammer")
                give("woodplank", 6)
                give("nails_bronze", 24)

                standAt(AUREL.translate(0, -1), teleport = true)
                talk("burgh_general_store_owner", at = AUREL, options = listOf("I'd like to help fix up the town.", MORE, "I'd best be off."))
                expectState(InAidOfTheMyreque.AUREL_ASKED)

                standAt(InAidOfTheMyrequeStore.LADDER_FOOT, teleport = true)
                locOp("burgh_ladder_generalstore_up", "Climb-up", near = STORE_LADDER)
                expectNear(InAidOfTheMyrequeStore.ROOF_LANDING, radius = 1)
                locOp("burgh_store_roof_broken", "Inspect", near = ROOF, radius = 3, options = listOf("Yes."))
                expectState(InAidOfTheMyreque.ROOF_FIXED)
                expectVarbit("burgh_store_roof", 1)
                locOp("burgh_ladder_generalstore_down", "Climb-down", near = STORE_LADDER.translate(0, 0, 2))
                expectNear(InAidOfTheMyrequeStore.LADDER_FOOT, radius = 1)

                standAt(STORE_WALL.translate(0, -1), teleport = true)
                locOp("burgh_boared_up_wall_clickzone", "Inspect", near = STORE_WALL, radius = 1, options = listOf("Yes."))
                expectState(InAidOfTheMyreque.WALL_FIXED)
                expectNotCarrying("woodplank")

                standAt(AUREL.translate(0, -1), teleport = true)
                talk("burgh_general_store_owner", at = AUREL, options = listOf(MORE, "What should I do now?", MORE, "I'd best be off."))
                expectState(InAidOfTheMyreque.CRATE_GIVEN)
                expectCarrying("burgh_generalstore_crate")

                setVarbit("burgh_food_type", InAidOfTheMyrequeStore.FOOD_MACKEREL)
                give("bronze_axe", 10)
                give("tinderbox", 3)
                give("raw_mackerel", 10)
                useOnHeld("bronze_axe", "burgh_generalstore_crate", options = listOf("Yes, I'll fill the crate."))
                useOnHeld("tinderbox", "burgh_generalstore_crate", options = listOf("Yes, I'll fill the crate."))
                useOnHeld("raw_mackerel", "burgh_generalstore_crate", options = listOf("Yes, I'll fill the crate."))
                expectVarbit("burgh_crate_overseer", 938)
                expectNotCarrying("bronze_axe")

                talk("burgh_general_store_owner", at = AUREL)
                expectState(InAidOfTheMyreque.STOCKED)
                expectNotCarrying("burgh_generalstore_crate")
            }
        )
    }

    @Test
    fun GameTestState.`part 4 the bank, cornelius and the furnace`() {
        runPlaythrough(
            playthrough(
                IN_AID_OF_THE_MYREQUE,
                InAidOfTheMyreque::class,
                InAidOfTheMyrequeStore::class,
                InAidOfTheMyrequeTown::class,
            ) {
                completeOtherQuest(IN_SEARCH_OF_THE_MYREQUE)
                setVarbit("myreque_2_quest", InAidOfTheMyreque.STOCKED)
                give("hammer")
                give("woodplank", 5)
                give("nails_bronze", 20)
                give("swamppaste")
                give("steel_bar", 2)
                give("coal")
                give("tinderbox")

                standAt(BOOTH.translate(-1, 0), teleport = true)
                locOp("burgh_bankbooth_damaged", "Inspect", near = BOOTH, radius = 1, options = listOf("Yes."))
                expectState(InAidOfTheMyreque.BOOTH_FIXED)
                expectVarbit("burgh_bank_booth_open", 1)
                standAt(BANK_WALL.translate(-1, 0), teleport = true)
                locOp("burgh_boared_up_wall_clickzone", "Inspect", near = BANK_WALL, radius = 1, options = listOf("Yes."))
                expectState(InAidOfTheMyreque.BANK_WALL_FIXED)
                expectNotCarrying("woodplank")

                standAt(CORNELIUS.translate(1, 0), teleport = true)
                talk("burgh_potential_bank_teller", at = CORNELIUS, options = listOf("What should I do now?"))
                expectState(InAidOfTheMyreque.TELLER_RECRUITED)
                expectVarbit("burgh_bank_teller", 1)

                standAt(RAZVAN.translate(1, 0), teleport = true)
                // The furnace-section menu ends after "What should I do now?" (Wiki: no way back to the menu).
                talk("burgh_vilager_rat_2", at = RAZVAN, options = listOf("What should I do now?"))
                expectState(InAidOfTheMyreque.FURNACE_ASKED)

                standAt(FURNACE.translate(0, -2), teleport = true)
                locOp("burgh_furnace_broken", "Inspect", near = FURNACE, radius = 2, options = listOf("Yes."))
                expectState(InAidOfTheMyreque.CHIMNEY_FIXED)
                locOp("burgh_furnace_repaired", "Inspect", near = FURNACE, radius = 2, options = listOf("Yes."))
                expectVarbit("burgh_furnace_fix", 2)
                locOp("burgh_furnace_coal_loaded", "Inspect", near = FURNACE, radius = 2, options = listOf("Yes."))
                expectHeard("Smoke. It's coming from Burgh de Rott.")
                expectState(InAidOfTheMyreque.GADDERANKS_ARRIVED)
            }
        )
    }

    @Test
    fun GameTestState.`part 5 the blood tithe and gadderanks`() {
        runPlaythrough(
            playthrough(
                IN_AID_OF_THE_MYREQUE,
                InAidOfTheMyreque::class,
                InAidOfTheMyrequeStore::class,
                InAidOfTheMyrequeTown::class,
                InAidOfTheMyrequeTithe::class,
            ) {
                completeOtherQuest(IN_SEARCH_OF_THE_MYREQUE)
                setVarbit("myreque_2_quest", InAidOfTheMyreque.GADDERANKS_ARRIVED)
                setVarbit("blood_tithe_visible", 1)

                standAt(AUREL.translate(0, -1), teleport = true)
                talk("burgh_gadderanks", at = GADDERANKS)
                expectVarbit("gadderanks_blood_tithe_chat", 1)
                talk("burgh_vampire_juve1_blood_tithe", at = JUVE_1)
                talk("burgh_villager_blood_tithe", at = WISKIT)
                expectState(InAidOfTheMyreque.FIGHT_STARTED)

                killSpawned("burgh_vampire_juve_1_attackable", near = AUREL)
                expectState(InAidOfTheMyreque.VELIAF_HELPED)
                killSpawned("burgh_vampire_juve_2_attackable", near = AUREL)
                killSpawned("burgh_gadderanks_attackable", near = AUREL)
                expectState(InAidOfTheMyreque.GADDERANKS_DEFEATED)
                expectVarbit("juvinate_deaths", 3)

                talk("burgh_gadderanks_wounded", at = AUREL)
                expectState(InAidOfTheMyreque.VELIAF_RETURNING)
                expectCarrying("gadderanks_warhammer")
                talk("burgh_rescue_veliaf_hurtz_talk", at = WISKIT)
                expectVarbit("blood_tithe_visible", 3)

                standAt(VELIAF.translate(1, 0), teleport = true)
                talk("route_veliaf_hurtz", at = VELIAF)
                expectState(InAidOfTheMyreque.HIDEOUT_TALKED)
            }
        )
    }

    @Test
    fun GameTestState.`part 6 polmafi, radigad and ivan to paterdomus`() {
        runPlaythrough(
            playthrough(IN_AID_OF_THE_MYREQUE, InAidOfTheMyreque::class, InAidOfTheMyrequeTrek::class) {
                completeOtherQuest(IN_SEARCH_OF_THE_MYREQUE)
                setVarbit("myreque_2_quest", InAidOfTheMyreque.HIDEOUT_TALKED)

                standAt(POLMAFI.translate(1, 0), teleport = true)
                talk("route_polmafi_ferdygris", at = POLMAFI)
                expectState(InAidOfTheMyreque.MEMBERS_TOLD)
                standAt(RADIGAD.translate(1, 0), teleport = true)
                talk("route_radigad_ponfit", at = RADIGAD)

                standAt(IVAN.translate(1, 0), teleport = true)
                talk("route_ivan_strom", at = IVAN)
                expectState(InAidOfTheMyreque.TREKKING)
                expectNear(InAidOfTheMyrequeTrek.AMBUSH, radius = 1)

                // A restart (as after a logout or death): Ivan sets off again, one fresh ambush.
                standAt(IVAN.translate(1, 0), teleport = true)
                talk("route_ivan_strom", at = IVAN)
                expectNear(InAidOfTheMyrequeTrek.AMBUSH, radius = 1)

                killSpawned("burgh_ivan_temple_vampire_juve_1", near = InAidOfTheMyrequeTrek.AMBUSH)
                expectState(InAidOfTheMyreque.TREKKING)
                killSpawned("burgh_ivan_temple_vampire_juve_2", near = InAidOfTheMyrequeTrek.AMBUSH)
                expectState(InAidOfTheMyreque.AT_TEMPLE)
                idle(3) // Ivan's thanks (a queued dialogue) open.
            }
        )
    }

    @Test
    fun GameTestState.`part 7 drezel's key and the sleeping seven`() {
        runPlaythrough(
            playthrough(IN_AID_OF_THE_MYREQUE, InAidOfTheMyreque::class, InAidOfTheMyrequeLibrary::class) {
                completeOtherQuest(PRIEST_IN_PERIL)
                completeOtherQuest(IN_SEARCH_OF_THE_MYREQUE)
                setVarbit("myreque_2_quest", InAidOfTheMyreque.AT_TEMPLE)

                standAt(DREZEL.translate(1, 0), teleport = true)
                talk(
                    "priestperiltrappedmonk_vis",
                    at = DREZEL,
                    options =
                        listOf(
                            "Veliaf told me about Ivandis.",
                            "Is there somewhere that I might get more information on Ivandis?",
                            "The lives of those pitiful few left in Morytania could rest on this!",
                        ),
                )
                expectState(InAidOfTheMyreque.KEY_GIVEN)
                expectCarrying("burgh_key")

                standAt(InAidOfTheMyrequeLibrary.KEYHOLE.translate(-1, 0), teleport = true)
                locOp("burgh_library_keyhole", "Inspect", near = InAidOfTheMyrequeLibrary.KEYHOLE, radius = 1, options = listOf("Yes."))
                expectState(InAidOfTheMyreque.LIBRARY_OPEN)
                locOp("burgh_temple_library_trapdoor_open", "Climb-down", near = InAidOfTheMyrequeLibrary.TRAPDOOR, radius = 1)
                expectNear(InAidOfTheMyrequeLibrary.LIBRARY_LANDING, radius = 1)

                standAt(InAidOfTheMyrequeLibrary.BOOKCASE.translate(1, 0), teleport = true)
                locOp("burgh_library_bookcase_ivandis", "Search", near = InAidOfTheMyrequeLibrary.BOOKCASE, radius = 1)
                expectState(InAidOfTheMyreque.BOOK_FOUND)
                expectCarrying("burgh_book_sevenwarriors")
                heldOp("burgh_book_sevenwarriors", "Read")
                expectState(InAidOfTheMyreque.BOOK_READ)
            }
        )
    }

    @Test
    fun GameTestState.`part 8 ivandis' tomb, the rod and veliaf`() {
        runPlaythrough(
            playthrough(
                IN_AID_OF_THE_MYREQUE,
                InAidOfTheMyreque::class,
                InAidOfTheMyrequeTomb::class,
                Crafting::class,
                MagicUtilityScript::class,
            ) {
                completeOtherQuest(PRIEST_IN_PERIL)
                completeOtherQuest(IN_SEARCH_OF_THE_MYREQUE)
                setVarbit("myreque_2_quest", InAidOfTheMyreque.BOOK_READ)
                setLevel("crafting", 25)
                setLevel("magic", 7)
                give("hammer")
                give("softclay")
                give("silver_bar")
                give("mithril_bar")
                give("sapphire")
                give("rope")
                give("waterrune")
                give("cosmicrune")

                standAt(InAidOfTheMyrequeTomb.OUTSIDE_TOMB, teleport = true)
                useOnLoc("hammer", "burgh_ivandis_boardedupdoor", near = InAidOfTheMyrequeTomb.BOARDS, radius = 1, options = listOf("Yes."))
                expectVarbit("ivandis_tomb_boards", 1)
                locOp("burgh_ivandis_tomb_entrance", "Enter", near = InAidOfTheMyrequeTomb.ENTRANCE, radius = 1)
                expectNear(InAidOfTheMyrequeTomb.COFFIN_ROOM, radius = 1)

                standAt(InAidOfTheMyrequeTomb.COFFIN.translate(-1, 0), teleport = true)
                useOnLoc("softclay", "burgh_ancient_coffin", near = InAidOfTheMyrequeTomb.COFFIN, radius = 1)
                expectState(InAidOfTheMyreque.MOULD_MADE)
                expectCarrying("burgh_rod_clay")

                standAt(EDGEVILLE_FURNACE.translate(0, -2), teleport = true)
                useOnLoc("silver_bar", "varrock_diary_furnace", near = EDGEVILLE_FURNACE, radius = 2)
                expectState(InAidOfTheMyreque.ROD_MADE)
                castOnHeld("magic_spellbook:enchant_1", "burgh_rod_command1")
                idle(4) // The spell-on-item packet is handled on a later tick (as WildernessDiaryEasyTest).
                // CI 48118254542: no rod_command2 and no message. The silent outcomes are a wrong
                // spellbook or a dropped packet: report them if the rod is still unenchanted.
                server("enchant diagnostics") { p ->
                    val rod = p.inv.any { it != null && PlaythroughNames.obj("burgh_rod_command2") == it.id }
                    check(rod) {
                        "rod not enchanted: magic=${p.statMap.getCurrentLevel(org.rsmod.api.config.refs.stats.magic)} " +
                            "spellbookOpen=${p.ui.containsOverlay(org.rsmod.api.config.refs.interfaces.magic_spellbook)} " +
                            "invOpen=${p.ui.containsOverlay(org.rsmod.api.config.refs.interfaces.inventory)} " +
                            "modals=${p.ui.modals} busy=${p.isAccessProtected} " +
                            "inv=${p.inv.filterNotNull().map { it.id }}"
                    }
                }
                // Carrying first: its failure lists the inventory and recent messages (CI 48109668126
                // only said "state unchanged (390)"), telling a dropped cast from a missed hook.
                expectCarrying("burgh_rod_command2")
                expectState(InAidOfTheMyreque.ROD_ENCHANTED)

                standAt(InAidOfTheMyrequeTomb.WELL.translate(1, 0), teleport = true)
                useOnLoc("burgh_rod_command2", "priestperil_well", near = InAidOfTheMyrequeTomb.WELL, radius = 1)
                expectState(InAidOfTheMyreque.ROD_BLESSED)
                expectCarrying("burgh_rod_command_final_10")

                standAt(NEW_HIDEOUT_VELIAF.translate(1, 0), teleport = true)
                talk("myq5_veliaf_child", at = NEW_HIDEOUT_VELIAF)
                expectComplete()
            }
        )
    }

    private companion object {
        /** Aurel's six-option menu pages: "What should I do now?" and "I'd best be off." are on page 2. */
        const val MORE = "More..."

        /** Veliaf in the old hideout (route_veliaf_hurtz_parent's spawn). */
        val VELIAF = coords("0_54_153_49_44")
        /** Burgh de Rott's town gate (maplocs burgh_fencegate_l) and the food chest north of it. */
        val GATE = CoordGrid(3485, 3244, 0)
        val OUTSIDE_GATE = CoordGrid(3486, 3246, 0)
        val INSIDE_GATE = CoordGrid(3485, 3243, 0)
        val CHEST = CoordGrid(3483, 3246, 0)
        /** World spawn burgh_vilager_rat_2. */
        val RAZVAN = coords("0_54_50_36_35")
        /** The inn (maplocs): burgh_inn_climb_over, the collapsed wall's rubble and the trapdoor. */
        val WALL = CoordGrid(3491, 3230, 0)
        val OUTSIDE_WALL = CoordGrid(3491, 3229, 0)
        val INSIDE_WALL = CoordGrid(3491, 3231, 0)
        val BLOCKED = CoordGrid(3489, 3231, 0)
        val TRAPDOOR = CoordGrid(3490, 3232, 0)
        /** Aurel (QH 3515,3241) and his store's ladder, roof and broken wall (maplocs). */
        val AUREL = CoordGrid(3515, 3241, 0)
        val STORE_LADDER = CoordGrid(3513, 3238, 0)
        val ROOF = CoordGrid(3515, 3240, 2)
        val STORE_WALL = CoordGrid(3517, 3238, 0)
        /** The bank booth and the bank's broken west wall (maplocs), Cornelius and the furnace. */
        val BOOTH = CoordGrid(3494, 3211, 0)
        val BANK_WALL = CoordGrid(3491, 3211, 0)
        val CORNELIUS = coords("0_54_50_38_11")
        val FURNACE = CoordGrid(3527, 3209, 0)
        /** The blood tithe's juvinate and Wiskit in the store (quests npcs.toml). */
        val JUVE_1 = CoordGrid(3514, 3242, 0)
        val WISKIT = CoordGrid(3514, 3240, 0)
        val GADDERANKS = coords("0_54_50_60_42")
        /** The old hideout's members (world/quest spawns). */
        val POLMAFI = coords("0_54_153_58_46")
        val RADIGAD = coords("0_54_153_53_39")
        val IVAN = coords("0_54_153_51_48")
        /** Drezel in the mausoleum under Paterdomus (quests npcs.toml; QH 3439,9896). */
        val DREZEL = coords("0_53_154_48_39")
        /** Edgeville's furnace (maplocs) and Veliaf in the new hideout (quests npcs.toml). */
        val EDGEVILLE_FURNACE = CoordGrid(3110, 3499, 0)
        val NEW_HIDEOUT_VELIAF = coords("0_54_150_38_28")
    }
}
