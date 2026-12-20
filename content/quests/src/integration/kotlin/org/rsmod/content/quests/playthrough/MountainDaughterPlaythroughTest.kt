package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.food.Eating
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.mountaindaughter.MountainDaughter
import org.rsmod.content.quests.mountaindaughter.MountainDaughter.Companion.MOUNTAIN_DAUGHTER

/**
 * Mountain Daughter, one step per OSRS Wiki Quick guide step: Hamal, the shining pool, making peace
 * with Rellekka (Svidi, Brundt, the ancient rock), the White Pearl, the Kendal and Asleif's burial.
 * Npc coords are the world spawns (`npcs_members_infobox.toml`, the quest's `npcs.toml`), loc
 * coords the rev 243 map.
 *
 * The lake crossing is driven: the tall tree, then the pole vault and the plank on the flat stones
 * used from each island's reach (ap item-on triggers; those locs stand in the water with no
 * walkable tile beside them). Not driven: the cliff boulder, the cave entrance and the fight
 * itself (the Kendal's kill event is published). The White Pearl is eaten through the generic
 * food script ([Eating], loaded for the routes that pick it; `food.tsv`: fruit -> seed), so the
 * seed is earned.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MountainDaughterPlaythroughTest {
    @Test
    fun GameTestState.`mountain daughter playthrough`() =
        runPlaythrough(
            playthrough(MOUNTAIN_DAUGHTER, MountainDaughter::class, TempSpawnsScript::class, Eating::class) {
                startToTasksDone()
                kendalToBurial()
            }
        )

    /** Starting out, Crisis, Making Peace and the White Pearl (to both of Asleif's tasks done). */
    @Test
    fun GameTestState.`mountain daughter to both tasks`() =
        runPlaythrough(
            playthrough(MOUNTAIN_DAUGHTER, MountainDaughter::class, TempSpawnsScript::class, Eating::class) { startToTasksDone() }
        )

    /** The Kendal and the burial, from both tasks done (as the route above ends). */
    @Test
    fun GameTestState.`mountain daughter from the kendal`() =
        runPlaythrough(
            playthrough(MOUNTAIN_DAUGHTER, MountainDaughter::class, TempSpawnsScript::class) {
                setLevel("agility", 20)
                forceState(MountainDaughter.TASKS) // + both cache vars full = tasks done (QH 20)
                setVarbit("mdaughter_relations_var", 8)
                setVarbit("mdaughter_food_var", 3)
                kendalToBurial()
            }
        )

    /** Declining Hamal's plea ("Forget it then.") leaves the quest unstarted. */
    @Test
    fun GameTestState.`mountain daughter declined start`() =
        runPlaythrough(
            playthrough(MOUNTAIN_DAUGHTER, MountainDaughter::class, TempSpawnsScript::class) {
                talk(
                    "mdaughter_hamal",
                    at = HAMAL,
                    options =
                        listOf(
                            "Why is everyone so hostile?",
                            "So what are you doing up here?",
                            "Maybe the trolls got her?",
                            "Forget it then.",
                        ),
                )
                expectState(0)
            }
        )

    private companion object {
        val HAMAL = coords("0_43_57_57_25")
        val JOKUL = coords("0_43_57_59_33")
        val RAGNAR = coords("0_43_57_13_28")
        val SVIDI = coords("0_42_57_21_44")
        /** `viking_brundt` is the multinpc base the world spawns; the quest binds its child. */
        val BRUNDT = coords("0_41_57_35_22")
        val KENDAL = coords("0_43_157_34_33")
        val CORPSE = coords("0_43_157_32_30")

        /** The mud pond south of Hamal's house (2808,3662). */
        val MUD = coords("0_43_57_56_14")
        /** The tall tree by the lake (2772,3679). */
        val LAKE_TREE = coords("0_43_57_20_31")
        /** MountainDaughter's island landings (2773,3685 / 2773,3691 / 2778,3691). */
        val ISLAND_A_LANDING = coords("0_43_57_21_37")
        val ISLAND_B_LANDING = coords("0_43_57_21_43")
        val ISLAND_C_LANDING = coords("0_43_57_26_43")
        /** The clump of rocks (2773,3688) and the west flat stone (2775,3691), both in the water. */
        val POLE_ROCKS = coords("0_43_57_21_40")
        val FLAT_STONE = coords("0_43_57_23_43")
        /** The centre island's shining pool (sulphur gas, 2782,3691). */
        val CENTRE_POOL = coords("0_43_57_30_43")
        /** On the centre island (MountainDaughter.ISLAND_C), where the corpse is buried. */
        val CENTRE_ISLAND = coords("0_43_57_28_44")
        val MOUND = coords("0_43_57_31_46")
        /** The Ancient Rock in the tent south-west of Hamal (2799,3660). */
        val ANCIENT_ROCK = coords("0_43_57_47_12")
        /** The thorny bushes by the White Wolf Mountain gnome glider (2849,3497). */
        val PEARL_BUSH = coords("0_44_54_33_41")

        fun PlaythroughBuilder.startToTasksDone() {
            // Requirements: 20 Agility.
            setLevel("agility", 20)
            // Starting out: Hamal the Chieftain.
            talk(
                "mdaughter_hamal",
                at = HAMAL,
                options =
                    listOf(
                        "Why is everyone so hostile?",
                        "So what are you doing up here?",
                        "I will search for her!",
                    ),
            )
            expectState(MountainDaughter.STARTED)
            // Crisis: mud from the pond on the tall tree.
            locOp("mdaughter_swampbubbles1", "Dig-up", near = MUD)
            expectCarrying("mdaughter_mud")
            useOnLoc("mdaughter_mud", "mdaughter_lake_tree", near = LAKE_TREE)
            expectNotCarrying("mdaughter_mud")
            expectVarbit("mdaughter_mud_var", 1)
            // Cross the lake: the muddied tree to the first island, the pole vault over the clump
            // of rocks and a plank on the flat stones, both used from the island (2-3 tiles off).
            locOp("mdaughter_lake_tree", "Climb", near = LAKE_TREE, radius = 1)
            expectNear(ISLAND_A_LANDING, radius = 0)
            give("mdaughter_stick")
            useOnLoc("mdaughter_stick", "mdaughter_polerocks", near = POLE_ROCKS, radius = 1, from = ISLAND_A_LANDING)
            expectNear(ISLAND_B_LANDING, radius = 0)
            give("woodplank")
            useOnLoc("woodplank", "mdaughter_flatstone1", near = FLAT_STONE, radius = 1, from = ISLAND_B_LANDING)
            expectNear(ISLAND_C_LANDING, radius = 0)
            // Listen to the shining pool on the centre island.
            locOp(
                "mdaughter_sulphar_gas",
                "Listen-to",
                near = CENTRE_POOL,
                radius = 1,
                expectDialogue = true,
                options =
                    listOf(
                        "Hello! Who are you?",
                        "So what exactly do you want from me?",
                        "That sounds like something I can do.",
                        "I'll get right on it.",
                    ),
            )
            expectState(MountainDaughter.TASKS)
            // Making Peace: Hamal about the people of Rellekka.
            talk(
                "mdaughter_hamal",
                options = listOf("About the people of Rellekka...", "Why do you hate them so much?"),
            )
            expectVarbit("mdaughter_relations_var", 1)
            // Jokul before leaving the camp (the White Pearl tip).
            talk("mdaughter_jokul", at = JOKUL)
            expectVarbit("mdaughter_food_var", 2)
            // Svidi between Rellekka and Keldagrim.
            talk(
                "mdaughter_svidi",
                at = SVIDI,
                options = listOf("Can't I persuade you to go in there somehow?"),
            )
            expectVarbit("mdaughter_relations_var", 2)
            // Brundt in the longhall.
            talk(
                "viking_brundt",
                at = BRUNDT,
                options =
                    listOf("Ask about the mountain camp.", "Did it contain vast magical powers?"),
            )
            expectVarbit("mdaughter_relations_var", 3)
            // A pickaxe on the Ancient Rock.
            give("bronze_pickaxe")
            useOnLoc(
                "bronze_pickaxe",
                "mdaughter_ancient_rock",
                near = ANCIENT_ROCK,
                radius = 1,
                expectDialogue = true,
            )
            expectCarrying("mdaughter_half_rock")
            expectVarbit("mdaughter_relations_var", 5)
            // Brundt takes the half rock and gives the guarantee.
            talk("viking_brundt", options = listOf("Ask about the mountain camp."))
            expectNotCarrying("mdaughter_half_rock")
            expectCarrying("mdaughter_safety_guarantee")
            expectVarbit("mdaughter_relations_var", 6)
            expectVarbit("mdaughter_brundt_done", 1)
            // The guarantee to Svidi.
            talk("mdaughter_svidi")
            expectNotCarrying("mdaughter_safety_guarantee")
            expectVarbit("mdaughter_relations_var", 7)
            // Back to Hamal about the people of Rellekka.
            talk("mdaughter_hamal", options = listOf("About the people of Rellekka..."))
            expectVarbit("mdaughter_relations_var", 8)
            expectVarbit("mdaughter_hamal_relations_done", 1)
            expectState(MountainDaughter.TASKS)
            // The White Pearl: gloves on, pick from the thorny bushes.
            give("leather_gloves")
            wear("leather_gloves")
            locOp(
                "mdaughter_white_pearl_bush",
                "Pick-from",
                near = PEARL_BUSH,
                radius = 1,
                expectDialogue = true,
            )
            expectCarrying("mdaughter_white_pearl_fruit")
            // Eating it leaves the seed (the generic food script, food.tsv: fruit -> seed).
            heldOp("mdaughter_white_pearl_fruit", "Eat")
            expectNotCarrying("mdaughter_white_pearl_fruit")
            expectCarrying("mdaughter_white_pearl_seed")
            // The seed to Hamal: both tasks done.
            talk("mdaughter_hamal", options = listOf("About your food supplies..."))
            expectNotCarrying("mdaughter_white_pearl_seed")
            expectVarbit("mdaughter_food_var", 3)
            expectState(MountainDaughter.TASKS) // QH keeps 20 once both tasks are done
        }

        fun PlaythroughBuilder.kendalToBurial() {
            // The Kendal: the shining pool again.
            locOp(
                "mdaughter_sulphar_gas",
                "Listen-to",
                near = CENTRE_POOL,
                radius = 1,
                expectDialogue = true,
            )
            expectState(MountainDaughter.CONVINCE)
            // The Kendal in his cave.
            talk(
                "mdaughter_multi_bear",
                at = KENDAL,
                options =
                    listOf(
                        "It's just me, no one special.",
                        "You mean a sacrifice?",
                        "You look like a man in a bearsuit!",
                        "Can I see that corpse?",
                        "I humbly request to be given the remains.",
                        "I will kill you myself!",
                    ),
            )
            expectVarbit("mdaughter_bear_discovery", 1)
            expectVarbit("mdaughter_bear_multi_state", 1)
            // Kill the Kendal (the fighter the conversation spawned).
            npcKilled("mdaughter_bearman_fighter", at = KENDAL, scripted = true)
            expectState(MountainDaughter.KENDAL_DEAD)
            expectCarrying("mdaughter_bear_helmet")
            // Take the corpse of woman.
            pickUp("mdaughter_daughter_corpse", near = CORPSE, radius = 2)
            expectCarrying("mdaughter_daughter_corpse")
            // Back to Hamal.
            talk("mdaughter_hamal", at = HAMAL, options = listOf("But he's not a god!", "I will."))
            expectState(MountainDaughter.BURIAL)
            expectVarbit("mdaughter_hamal_heardofburial", 1)
            // Five muddy rocks from around the camp (map obj spawns aren't loaded).
            give("mdaughter_rock", 5)
            // Ragnar gives Asleif's necklace.
            talk(
                "mdaughter_ragnar",
                at = RAGNAR,
                options = listOf("Thank you. I will make sure she's given a proper burial now."),
            )
            expectCarrying("mdaughter_necklace")
            expectVarbit("mdaughter_ragnar_gavenecklace", 1)
            // Bury the corpse on the centre island.
            standAt(CENTRE_ISLAND)
            heldOp("mdaughter_daughter_corpse", "Bury", expectDialogue = true)
            expectNotCarrying("mdaughter_daughter_corpse")
            expectNotCarrying("mdaughter_necklace")
            expectVarbit("mdaughter_burial_state", 1)
            // The muddy rocks on the burial mound: the cairn.
            useOnLoc("mdaughter_rock", "mdaughter_burialmound", near = MOUND, radius = 1)
            expectNotCarrying("mdaughter_rock")
            expectVarbit("mdaughter_burial_state", 2)
            expectComplete()
        }
    }
}
