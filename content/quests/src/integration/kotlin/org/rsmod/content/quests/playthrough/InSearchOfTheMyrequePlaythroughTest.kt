package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.IN_SEARCH_OF_THE_MYREQUE
import org.rsmod.content.quests.naturespirit.NatureSpirit.Companion.NATURE_SPIRIT
import org.rsmod.map.CoordGrid

/**
 * In Search of the Myreque, one step per OSRS Wiki Quick guide step, from state 0 to complete
 * through the real ops: Vanstrom Klause in the Canifis pub, Cyreg Paddlehorn in Mort'ton (turned
 * away once, then talked round), his Swamp Boaty to the Hollows, the rope bridge mended piece by
 * piece (a plank and 75 steel nails each, with a hammer), Curpile Fyod's three questions,
 * the doors in the hill and the tunnels' cave, Veliaf and the five other Myreque, the weapons, the
 * skeleton hellhound, Veliaf's way out (the hideout's cave, the tavern basement's false wall and
 * ladder) and the Stranger in Vanstrom's chair. Every Quest Helper value the quest writes is
 * asserted in order (5, 10, 15, 20, 25, 52, 55, 60, 65, 71, 85, 90, 97, 105), with a relog after each
 * stage (not while the hellhound is up: it lives in the script's memory).
 *
 * Curpile's three questions are
 * `rng.pick` over his six: the test random is seeded with zeros right before the talk, so they are
 * the first three of his list (Sani Piliu, Ivan Strom, Veliaf Hurtz). The hellhound is the
 * quest's own spawn, killed with `killSpawned` (combat isn't under test).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class InSearchOfTheMyrequePlaythroughTest {
    /** Set by the scope setup: queues zeros on the test random (a pick takes the first entry). */
    private var seedRolls: (() -> Unit)? = null

    @Test
    fun GameTestState.`in search of the myreque playthrough`() =
        runPlaythrough(
            playthrough(IN_SEARCH_OF_THE_MYREQUE, InSearchOfTheMyreque::class, TempSpawnsScript::class) {
                completeOtherQuest(NATURE_SPIRIT)
                setLevel("agility", AGILITY)
                // The skeleton hellhound attacks at once: enough hitpoints for the one-hit kill.
                setLevel("hitpoints", 99)

                // Vanstrom Klause (Canifis pub, by the stairs).
                talk(
                    "route_vanstrom_klause_sitting",
                    at = VANSTROM,
                    options = listOf("Yes.", "I'd better be off."),
                )
                expectState(InSearchOfTheMyreque.STARTED)
                relog()

                // The supplies (bought / smithed outside the quest).
                give("steel_longsword")
                give("steel_sword", 2)
                give("steel_mace")
                give("steel_warhammer")
                give("steel_dagger")
                // Three planks for the boat, three for the bridge.
                give("woodplank", 6)
                give("nails", 225)
                give("hammer")
                give("coins", FARE)
                // Cyreg Paddlehorn by his boat: turned away the first time (QH 10)...
                talk("route_cyreg_paddlehorn", at = CYREG, options = listOf("Okay, thanks."))
                expectState(InSearchOfTheMyreque.CYREG_TALKED)
                relog()
                // ...then talked round without a druid pouch: he wants a defence first (QH 15).
                talk("route_cyreg_paddlehorn", options = CONVINCE)
                expectHeard("Well return to me once you have.")
                expectState(InSearchOfTheMyreque.CYREG)
                expectCarrying("woodplank", 6)
                relog()
                // With the pouch: the planks mend the boat (QH 20).
                give("druid_pouch")
                talk("route_cyreg_paddlehorn")
                expectState(InSearchOfTheMyreque.BOAT_FIXED)
                expectCarrying("woodplank", 3)
                relog()
                // The Swamp Boaty to the Hollows (10 coins).
                locOp("route_rowboat_mortton", "Board", near = BOAT_MORTTON, radius = 2)
                expectState(InSearchOfTheMyreque.IN_HOLLOWS)
                expectNear(HOLLOWS, radius = 1)
                expectNotCarrying("coins")
                relog()

                // The rope bridge: up the south tree, three pieces to mend, down by the north tree.
                locOp("spooky_tree_base_forbridge", "Climb", near = SOUTH_TREE, radius = 0, from = SOUTH_FOOT)
                expectNear(DECK[0], radius = 0)
                for (piece in 1..3) {
                    locOp("route_swampbridge_$piece", "Repair", near = DECK[piece], radius = 0, from = DECK[piece - 1])
                    expectVarbit("bridgerung$piece", 1)
                    relog()
                }
                expectState(InSearchOfTheMyreque.BRIDGE_REPAIRED)
                expectNear(NORTH_FOOT, radius = 0)
                expectNotCarrying("woodplank")
                expectNotCarrying("nails")

                // Curpile Fyod: three questions, all right.
                seed()
                talk(
                    "route_curpile_fyod_child",
                    at = CURPILE,
                    options = listOf("Sani Piliu.", "Ivan Strom.", "Veliaf Hurtz."),
                )
                expectHeard("You can go on in.")
                expectState(InSearchOfTheMyreque.CURPILE)
                relog()
                // The wooden doors in the hill, then the cave in the tunnels' north alcove.
                locOp("freedomfighterentrancer", "Open", near = DOORS, radius = 1)
                expectNear(TUNNELS, radius = 1)
                locOp("route_cavewalltunnel", "Enter", near = TUNNEL_CAVE, radius = 1, expectDialogue = true)
                expectState(InSearchOfTheMyreque.ENTERED)
                expectNear(HIDEOUT, radius = 1)
                relog()

                // Veliaf, then everyone else (QH 65 checks the five members' bits).
                talk("route_veliaf_hurtz", at = VELIAF)
                expectState(InSearchOfTheMyreque.VELIAF)
                relog()
                talk("route_harold_evans_vis", at = HAROLD, options = listOf(MORE, THANKS))
                talk("route_radigad_ponfit", at = RADIGAD, options = listOf(MORE, THANKS))
                talk("route_polmafi_ferdygris", at = POLMAFI, options = listOf(MORE, THANKS))
                talk("route_sani_piliu_vis", at = SANI, options = listOf(MORE, THANKS))
                talk("route_ivan_strom", at = IVAN, options = listOf(MORE, THANKS))
                expectVarbit("thsfm_spoken_allmyreque", ALL_MEMBERS)
                expectState(InSearchOfTheMyreque.VELIAF)
                relog()
                // Veliaf takes the weapons; the skeleton hellhound attacks.
                talk("route_veliaf_hurtz", at = VELIAF, options = listOf("Let's talk about the weapons."))
                expectState(InSearchOfTheMyreque.WEAPONS)
                expectNotCarrying("steel_longsword")
                expectNotCarrying("steel_sword")
                expectNotCarrying("steel_mace")
                expectNotCarrying("steel_warhammer")
                expectNotCarrying("steel_dagger")
                expectNpc("skeleton_hellhound", near = HELLHOUND)
                killSpawned("skeleton_hellhound", near = HELLHOUND)
                expectState(InSearchOfTheMyreque.HELLHOUND_DEAD)
                expectVarbit("thsfm_vanstrom_hide", 1)
                relog()
                // Veliaf: the way out.
                talk(
                    "route_veliaf_hurtz",
                    at = VELIAF,
                    options = listOf("How do I get out of here again?", THANKS),
                )
                expectState(InSearchOfTheMyreque.EXIT)
                relog()

                // Out: the hideout's cave, the false wall to the north, the basement ladder.
                locOp("route_cavewalltunnel", "Enter", near = HIDEOUT_CAVE, radius = 1)
                expectNear(TUNNELS, radius = 1)
                locOp("thrttavernbasementfalsewall", "Search", near = FALSE_WALL, radius = 1)
                expectNear(FALSE_WALL, radius = 1)
                expectState(InSearchOfTheMyreque.EXIT)
                locOp("thrttavernbasementladder", "Climb-up", near = LADDER, radius = 1)
                expectState(InSearchOfTheMyreque.ESCAPED)
                expectNear(CANIFIS, radius = 1)
                relog()
                // The Stranger in Vanstrom's chair.
                talk("canafis_stranger", at = VANSTROM)
                expectComplete()
                relog()
                expectComplete()
            }
        ) {
            val scope = this
            seedRolls = { scope.random.fill(0, SEEDED_ROLLS) }
        }

    /**
     * Requirements: Vanstrom has nothing for you before Nature Spirit, nor with it at 24 Agility;
     * at 25 he starts it.
     */
    @Test
    fun GameTestState.`in search of the myreque needs nature spirit and 25 agility`() =
        runPlaythrough(
            playthrough(IN_SEARCH_OF_THE_MYREQUE, InSearchOfTheMyreque::class, TempSpawnsScript::class) {
                setLevel("agility", AGILITY)
                npcOp("route_vanstrom_klause_sitting", "Talk-to", at = VANSTROM, expectDialogue = false)
                expectState(0)
                completeOtherQuest(NATURE_SPIRIT)
                setLevel("agility", AGILITY - 1)
                npcOp("route_vanstrom_klause_sitting", "Talk-to", expectDialogue = false)
                expectState(0)
                setLevel("agility", AGILITY)
                talk("route_vanstrom_klause_sitting", options = listOf("Yes.", "I'd better be off."))
                expectState(InSearchOfTheMyreque.STARTED)
            }
        )

    /**
     * Backlog #1193: the trapdoor behind the Canifis tavern opens into the basement only once the
     * quest is complete (Wiki "Mort Myre Swamp"); the ladder there leads back out.
     */
    @Test
    fun GameTestState.`the canifis trapdoor opens only after the quest and the ladder leads out`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, InSearchOfTheMyreque::class, TempSpawnsScript::class) {
                for (state in listOf(0, InSearchOfTheMyreque.STARTED, InSearchOfTheMyreque.EXIT, InSearchOfTheMyreque.ESCAPED)) {
                    setOtherQuestState(IN_SEARCH_OF_THE_MYREQUE, state)
                    standAt(TRAPDOOR_STAND, teleport = true)
                    locOp("thrt_tavern_trap_door", "Open", near = TRAPDOOR, radius = 1, expectDialogue = false)
                    expectMessage("The trapdoor won't open.")
                    expectNear(TRAPDOOR_STAND, radius = 1)
                }
                setOtherQuestState(IN_SEARCH_OF_THE_MYREQUE, IN_SEARCH_OF_THE_MYREQUE.complete)
                locOp("thrt_tavern_trap_door", "Open", near = TRAPDOOR, radius = 1, expectDialogue = false)
                expectNear(LADDER, radius = 1)
                locOp("thrttavernbasementladder", "Climb-up", near = LADDER, radius = 1)
                expectNear(CANIFIS, radius = 1)
            }
        )

    private fun PlaythroughBuilder.seed() {
        server("seed Curpile's question picks") { seedRolls?.invoke() ?: error("no seeded random") }
    }

    private companion object {
        const val AGILITY = 25
        const val FARE = 10
        const val SEEDED_ROLLS = 8
        /** Six options: the menu pages ("More..."), "Okay, thanks." is the last. */
        const val MORE = "More..."
        const val THANKS = "Okay, thanks."
        /** thsfm_spoken_allmyreque: Sani, Harold, Radigad, Polmafi and Ivan (bits 0-4). */
        const val ALL_MEMBERS = 0b11111

        /** Cyreg's Quick guide chain to "What kind of a man...". */
        val CONVINCE =
            listOf(
                "Well, I guess they'll just die without weapons.",
                "Resourceful enough to get their own steel weapons?",
                "If you don't tell me, their deaths are on your head!",
                "What kind of a man are you to say that you don't care?",
            )

        /** World spawns: multi_vanstrom_stranger_entity (Vanstrom / the Stranger), Cyreg, Curpile. */
        val VANSTROM = coords("0_54_54_47_21")
        val CYREG = coords("0_54_51_63_20")
        val CURPILE = coords("0_54_53_52_49")
        /** The hideout spawns (multinpc bases). */
        val VELIAF = coords("0_54_153_49_44")
        val IVAN = coords("0_54_153_51_48")
        val HAROLD = coords("0_54_153_55_41")
        val SANI = coords("0_54_153_55_46")
        val RADIGAD = coords("0_54_153_53_39")
        val POLMAFI = coords("0_54_153_58_46")

        /** Real map locs (maplocs). */
        val BOAT_MORTTON = CoordGrid(3523, 3284, 0)
        val SOUTH_TREE = CoordGrid(3502, 3426, 0)
        val DECK = (3427..3430).map { CoordGrid(3502, it, 0) }
        val SOUTH_FOOT = CoordGrid(3502, 3425, 0)
        val NORTH_FOOT = CoordGrid(3502, 3432, 0)
        val DOORS = CoordGrid(3509, 3447, 0)
        val TUNNEL_CAVE = CoordGrid(3492, 9823, 0)
        val HIDEOUT_CAVE = CoordGrid(3505, 9831, 0)
        val FALSE_WALL = CoordGrid(3480, 9837, 0)
        val LADDER = CoordGrid(3477, 9846, 0)
        val TRAPDOOR = CoordGrid(3495, 3464, 0)
        val TRAPDOOR_STAND = CoordGrid(3495, 3465, 0)

        /** InSearchOfTheMyreque's arrival tiles and the hellhound's spawn. */
        val HOLLOWS = CoordGrid(3499, 3380, 0)
        val TUNNELS = CoordGrid(3488, 9816, 0)
        val HIDEOUT = CoordGrid(3507, 9834, 0)
        val HELLHOUND = CoordGrid(3510, 9840, 0)
        val CANIFIS = CoordGrid(3493, 3470, 0)
    }
}
