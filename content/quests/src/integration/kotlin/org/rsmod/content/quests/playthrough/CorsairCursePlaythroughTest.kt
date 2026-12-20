package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.corsaircurse.CorsairCurse
import org.rsmod.content.quests.corsaircurse.CorsairCurse.Companion.CORSAIR_CURSE
import org.rsmod.content.quests.framework.SpadeDig
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.framework.questState
import org.rsmod.map.CoordGrid

/**
 * The Corsair Curse, one step per OSRS Wiki Quick guide step: Captain Tock at the crossroads, his
 * ship west of Rimmington, Ithoi, the three crew "curses" (Arsen's relic to Chief Tess, Colin's
 * mermaid through the telescope, Gnocci's doll dug up), Tock's "traitor" talk, Ithoi's confession,
 * the driftwood (a live-map cutscene), the kill order, Ithoi's death and Tock.
 *
 * Npcs are the world spawns (multinpc bases on `corscurs_progress`): `corsair_captain_crossroads`,
 * `corsair_ferry_rimmington`, `corsair_ferry_covedocks` and the crew's `corscurs_*_sick`.
 *
 * Not driven: the Ithoi fight (his combat form is spawned in his hut by Tock's order; the kill is
 * published with `npcKilled`, combat is not under test).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CorsairCursePlaythroughTest {
    @Test
    fun GameTestState.`corsair curse playthrough`() =
        runPlaythrough(
            playthrough(CORSAIR_CURSE, *SCRIPTS) {
                toRelic()
                // Quick guide 2.5: Chief Tess in the cove's dungeon takes the "relic".
                talk("ogress_tess", at = TESS, options = listOf(RETURN_RELIC))
                expectNotCarrying("corscurs_relic")
                expectVarbit("corscurs_thief", THIEF_RETURNED)
                debunkAndTraitor()
                confessionAndKill()
            }
        )

    /**
     * Interruption: closing Chief Tess's chat at the hand-in box keeps the relic and Arsen's
     * stage; talking to her again returns it.
     */
    @Test
    fun GameTestState.`corsair curse close at tess hand-in then talk again`() =
        runPlaythrough(
            playthrough(CORSAIR_CURSE, *SCRIPTS) {
                toRelic()
                talk("ogress_tess", at = TESS, options = listOf(RETURN_RELIC), closeAt = CloseAt.Box)
                expectCarrying("corscurs_relic")
                expectVarbit("corscurs_thief", THIEF_STORY)
                talk("ogress_tess", options = listOf(RETURN_RELIC))
                expectNotCarrying("corscurs_relic")
                expectVarbit("corscurs_thief", THIEF_RETURNED)
            }
        )

    /**
     * The driftwood cutscene cut short by a logout leaves 49 (OSRS: the cache burns the driftwood
     * at 49); Ithoi and Tock take 49 like 50, so the quest still completes.
     */
    @Test
    fun GameTestState.`corsair curse driftwood cutscene cut short by a logout`() =
        runPlaythrough(
            playthrough(CORSAIR_CURSE, *SCRIPTS) {
                toRelic()
                talk("ogress_tess", at = TESS, options = listOf(RETURN_RELIC))
                debunkAndTraitor()
                confessionAndKill(cutShort = true)
            }
        )

    /** Quick guide 1.1-2.4: Tock, the ship, Ithoi, the three crew stories and the relic. */
    private fun PlaythroughBuilder.toRelic() {
        // Quick guide 1.1: Captain Tock south of the Falador farm.
        talk(
            "corsair_captain_crossroads",
            at = TOCK_CROSSROADS,
            options = listOf("What kind of help do you need?", "Sure, I'll try to help with your curse."),
        )
        expectState(CorsairCurse.AGREED)
        // Quick guide 1.2: his ship west of Rimmington sails to the cove. The test world only
        // holds collision for zones it has touched and sailTo refuses an unloaded landing zone, so
        // the cove landing is loaded first (talking to Tock moves the player back to Rimmington).
        standAt(COVE_LANDING)
        talk(
            "corsair_ferry_rimmington",
            at = TOCK_RIMMINGTON,
            options = listOf("Okay, I'm ready go to Corsair Cove."),
        )
        expectState(CorsairCurse.SAILED)
        // The ferry lands on the ship's deck (level 1; the nearest walkable tile, within 5).
        expectNear(COVE_LANDING, 5)
        // Quick guide 1.3: Ithoi first, upstairs in the south-westernmost hut (OSRS: no state,
        // corscurs_navigator = 1; the whole investigation is 15).
        talk("corscurs_navigator_sick", at = ITHOI, options = listOf(CURSED))
        expectState(CorsairCurse.SAILED)
        expectVarbit("corscurs_navigator", 1)
        // Quick guide 2.1-2.3: Arsen, Colin and Gnocci each tell their "curse".
        talk("corscurs_thief_sick", at = ARSEN, options = listOf(CURSED))
        expectVarbit("corscurs_thief", THIEF_STORY)
        talk("corscurs_cabinboy_sick", at = COLIN, options = listOf(CURSED))
        expectVarbit("corscurs_cabinboy", STORY)
        talk("corscurs_cook_sick", at = GNOCCI, options = listOf(CURSED))
        expectVarbit("corscurs_cook", STORY)
        // Quick guide 2.4: Captain Tock on the boat hands over Arsen's loot.
        talk(
            "corsair_ferry_covedocks",
            at = TOCK_COVE,
            options = listOf("Arsen says he gave you a sacred ogre relic."),
        )
        expectCarrying("corscurs_relic")
        expectState(CorsairCurse.SAILED)
    }

    /** Quick guide 2.6-3.1: the doll, the telescope, the three returns and Tock's "traitor". */
    private fun PlaythroughBuilder.debunkAndTraitor() {
        // Quick guide 2.6: dig the lump of sand west of Ithoi's hut.
        give("spade")
        standAt(DOLL_SPOT)
        heldOp(
            "spade",
            "Dig",
            options = listOf("Search for the possessed doll and face the consequences."),
            expectDialogue = true,
        )
        expectVarbit("corscurs_cook", INVESTIGATED)
        // Quick guide 2.7: Ithoi's telescope on his hut's deck.
        locOp("corscurs_telescope", "Observe", near = ITHOI, radius = 8, expectDialogue = true)
        expectVarbit("corscurs_cabinboy", INVESTIGATED)
        // Quick guide 2.8-2.10: back to Gnocci, Arsen and Colin; the last debunk is 15 -> 20.
        talk("corscurs_cook_sick")
        expectVarbit("corscurs_cook", DEBUNKED)
        talk("corscurs_thief_sick")
        expectVarbit("corscurs_thief", THIEF_DEBUNKED)
        expectState(CorsairCurse.SAILED)
        talk("corscurs_cabinboy_sick")
        expectVarbit("corscurs_cabinboy", DEBUNKED)
        expectState(CorsairCurse.RULED_OUT)
        // Quick guide 3.1: Tock hears every theory is ruled out.
        talk(
            "corsair_ferry_covedocks",
            options = listOf("I've ruled out all the Corsairs' theories...", "So what do I do now?"),
        )
        expectState(CorsairCurse.TRAITOR)
    }

    /** Quick guide 3.2-3.12: the dinner, Ithoi's confession, the driftwood, the kill and Tock. */
    private fun PlaythroughBuilder.confessionAndKill(cutShort: Boolean = false) {
        // Quick guide 3.2: Gnocchi says Ithoi cooked (25 -> 30).
        // The dinner line is his only option at this stage: auto-picked.
        talk("corscurs_cook_sick")
        expectState(CorsairCurse.DINNER)
        // Quick guide 3.3: Arsen tells you about Francois (30 -> 35).
        talk(
            "corscurs_thief_sick",
            options =
                listOf(
                    "I hear Ithoi cooked the meal you ate that night.",
                    "What is the mission Francois is doing?",
                ),
        )
        expectState(CorsairCurse.FIRING)
        // Quick guide 3.4: Colin hears the Captain's thinking of firing Ithoi (no state).
        talk("corscurs_cabinboy_sick", options = listOf("I hear the Captain's thinking of firing Ithoi."))
        expectState(CorsairCurse.FIRING)
        // Quick guide 3.5: Ithoi confesses (35 -> 45).
        talk(
            "corscurs_navigator_sick",
            options =
                listOf(
                    "I hear you cooked the meal they ate before getting sick.",
                    "Maybe because the Captain's thinking of firing you.",
                ),
        )
        expectState(CorsairCurse.CONFESSED)
        // Quick guide 3.6: Ithoi bets you can't prove he's well.
        talk(
            "corscurs_navigator_sick",
            options = listOf("I know you've faked the curse.", "I bet I can prove you're well enough to get up."),
        )
        expectState(CorsairCurse.CONFESSED)
        // Quick guide 3.7: a tinderbox on the driftwood under his hut; he runs out (the cutscene
        // is 49, its end 50).
        give("tinderbox")
        if (cutShort) {
            useOnLoc(
                "tinderbox",
                "corscurs_driftwood_dry",
                near = DRIFTWOOD,
                radius = 3,
                relogWhen = { it.questState(CORSAIR_CURSE) == CorsairCurse.DRIFTWOOD_LIT },
            )
            expectState(CorsairCurse.DRIFTWOOD_LIT)
        } else {
            useOnLoc("tinderbox", "corscurs_driftwood_dry", near = DRIFTWOOD, radius = 3)
            expectState(CorsairCurse.PROVEN)
        }
        // Quick guide 3.8: tell Ithoi you saw him running.
        talk("corscurs_navigator_sick", options = listOf("I saw you running around! You're not sick!"))
        expectState(if (cutShort) CorsairCurse.DRIFTWOOD_LIT else CorsairCurse.PROVEN)
        // Quick guide 3.9: Tock orders Ithoi's death (50 -> 52); Ithoi's combat form waits in his
        // hut (the cache hides the sick navigator from 52).
        talk(
            "corsair_ferry_covedocks",
            options = listOf("I've seen Ithoi running around. He's not sick at all.", "I'll be back."),
        )
        expectState(CorsairCurse.KILL_ORDER)
        expectNpc("corscurs_navigator_combat", near = ITHOI)
        // Quick guide 3.10: kill him (52 -> 55).
        npcKilled("corscurs_navigator_combat", at = ITHOI, scripted = true)
        expectState(CorsairCurse.ITHOI_DEAD)
        // Quick guide 3.11: report to Tock.
        talk("corsair_ferry_covedocks", options = listOf("I've killed Ithoi for poisoning your crew."))
        expectComplete()
    }

    private companion object {
        val SCRIPTS = arrayOf(CorsairCurse::class, SpadeDig::class, TempSpawnsScript::class)

        const val CURSED = "I hear you've been cursed."
        const val RETURN_RELIC = "I've come to return what Arsen stole."

        /* Crew varbit stages (CorsairCurse's private constants; Arsen's are QH's 2 / 4 / 6). */
        const val STORY = 1
        const val INVESTIGATED = 2
        const val DEBUNKED = 3
        const val THIEF_STORY = 2
        const val THIEF_RETURNED = 4
        const val THIEF_DEBUNKED = 6

        val TOCK_CROSSROADS = coords("0_47_51_22_9")
        val TOCK_RIMMINGTON = coords("0_45_50_30_26")
        val TOCK_COVE = coords("1_40_44_14_19")
        val ITHOI = coords("1_39_44_33_23")
        val ARSEN = coords("1_39_44_61_41")
        val COLIN = coords("1_39_44_59_41")
        val GNOCCI = coords("1_39_44_50_46")
        /** Chief Tess by the Corsair Cove Dungeon's vine (world-spawns infobox spawn). */
        val TESS = coords("0_31_140_29_46")

        /** Where Tock's ship lands at the cove: its deck (CorsairCurse.COVE_LANDING). */
        val COVE_LANDING = CoordGrid(2576, 2836, 1)
        /** The doll's lump of sand (Wiki 2503,2839; the script digs within 1 of 2504,2839). */
        val DOLL_SPOT = CoordGrid(2504, 2839, 0)
        /** The driftwood under Ithoi's hut (CorsairCurse.DRIFTWOOD). */
        val DRIFTWOOD = CoordGrid(2530, 2837, 0)
    }
}
