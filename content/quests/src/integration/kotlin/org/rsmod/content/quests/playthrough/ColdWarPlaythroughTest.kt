package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.coldwar.ColdWar
import org.rsmod.content.quests.coldwar.ColdWar.Companion.COLD_WAR
import org.rsmod.content.quests.coldwar.PenguinAgility
import org.rsmod.plugin.scripts.PluginScript

/**
 * Cold War, one step per OSRS Wiki Quick guide step, split at each guide section so a harness wall
 * in one doesn't hide the rest. Each later segment seeds the state (and the client-visibility
 * varbits `ColdWar.syncVars` sets on a real state change) the previous one ends on.
 *
 * Seeded, not driven:
 * - the three penguin greetings (zoo penguin, the "sheep", the KGP agent by the avalanche): the
 *   emotes are buttons on the penguin emote overlay, which the runner can't click (its
 *   `ifButton` needs a modal). The state is forced to what the full greeting sets, and the
 *   Ardougne mission report it hands over is given.
 * - the clockwork suit (Crafting table 3 in the POH, construction content), the cowbell (dairy
 *   cow thieving) and the agility course laps (random fails): items given / `peng_pong_chat` set.
 * - the boats' sailing: the runner teleports to each Larry.
 *
 * The bird hide observation and the war room capture are cutscenes; they run in their own
 * segments (`observation`, `war room`) so the rest still runs if the runner can't drive them.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ColdWarPlaythroughTest {
    /** Penguin spotting: Larry at the zoo, the materials, the bird hide built and covered. */
    @Test
    fun GameTestState.`cold war penguin spotting`() =
        runPlaythrough(
            playthrough(COLD_WAR, *SCRIPTS) {
                // Requirements: 10 Hunter, 30 Agility, 30 Crafting, 34 Construction, 15 Thieving.
                requirements()
                talk("peng_larry_zoo", at = LARRY_ZOO, options = listOf("Okay, why not!"))
                expectState(ColdWar.real(ColdWar.STARTED))
                give("plank_oak", 10)
                give("nails", 10)
                give("hammer")
                give("spade")
                // Talk to Larry again with the materials: off to the iceberg.
                talk("peng_larry_zoo", options = listOf("Yes, I have all the materials.", "Yes"))
                expectState(ColdWar.real(ColdWar.ICEBERG))
                // Use an oak plank on the firm snow patch.
                useOnLoc("plank_oak", HIDE_LOC, near = HIDE)
                expectVarbit("peng_multi_hide", 1)
                expectNotCarrying("plank_oak")
                expectNotCarrying("nails")
                // Use the spade on the hut to cover it in snow.
                useOnLoc("spade", HIDE_LOC, near = HIDE)
                expectVarbit("peng_multi_hide", 2)
                expectState(ColdWar.real(ColdWar.ICEBERG))
            }
        )

    /** Talk to Larry to enter the bird hide: the observation cutscene. */
    @Test
    fun GameTestState.`cold war observation`() =
        runPlaythrough(
            playthrough(COLD_WAR, *SCRIPTS) {
                requirements()
                forceState(ColdWar.real(ColdWar.ICEBERG))
                setVarp("cold_war_step", ColdWar.ICEBERG)
                setVarbit("peng_multi_hide", 2)
                talk("peng_larry_ice", at = LARRY_ICE)
                expectState(ColdWar.real(ColdWar.OBSERVED))
            }
        )

    /** After the observation (state 15): Larry, the boat back, the clockwork book. */
    @Test
    fun GameTestState.`cold war hello world`() =
        runPlaythrough(
            playthrough(COLD_WAR, *SCRIPTS) {
                requirements()
                forceState(ColdWar.real(ColdWar.OBSERVED))
                setVarp("cold_war_step", ColdWar.OBSERVED)
                setVarbit("peng_multi_hide", 2)
                talk("peng_larry_ice", at = LARRY_ICE, options = listOf("That's crazy!"))
                expectState(ColdWar.real(ColdWar.OBSERVED))
                // Travel back to Rellekka on the nearby boat.
                locOp("peng_boat_ice", "Travel", near = LARRY_ICE, radius = 16)
                expectState(ColdWar.real(ColdWar.OBSERVED))
                // Talk to Larry on the dock: the clockwork book.
                talk("peng_larry_rell", at = LARRY_RELL)
                expectState(ColdWar.real(ColdWar.BOOK))
                expectCarrying("peng_book")
                // Read the clockwork book.
                heldOp("peng_book", "Read")
                expectState(ColdWar.real(ColdWar.BOOK))
            }
        )

    /** Clockwork penguin (state 20): the suit to Larry, the second iceberg visit. */
    @Test
    fun GameTestState.`cold war clockwork penguin`() =
        runPlaythrough(
            playthrough(COLD_WAR, *SCRIPTS) {
                requirements()
                forceState(ColdWar.real(ColdWar.BOOK))
                setVarp("cold_war_step", ColdWar.BOOK)
                give("peng_book")
                // The suit itself is made on a POH Crafting table 3 (construction, not this quest).
                give("peng_suit_unwound")
                talk("peng_larry_zoo", at = LARRY_ZOO, options = listOf("Yes, I have it.", "Yes"))
                expectState(ColdWar.real(ColdWar.SUIT_TRIP))
                talk(
                    "peng_larry_ice",
                    at = LARRY_ICE,
                    options =
                        listOf("It looks like a warning message to keep us away.", "Yes."),
                )
                expectState(ColdWar.real(ColdWar.ZOO_TEST))
                expectVarbit("peng_multi_hide", 3)
            }
        )

    /** Suit up! (state 30): Tuxedo-time, the zoo penguin, the mission report back to Larry. */
    @Test
    fun GameTestState.`cold war suit up`() =
        runPlaythrough(
            playthrough(COLD_WAR, *SCRIPTS) {
                requirements()
                forceState(ColdWar.real(ColdWar.ZOO_TEST))
                setVarp("cold_war_step", ColdWar.ZOO_TEST)
                setVarbit("peng_multi_hide", 3)
                give("peng_suit_unwound")
                npcOp("peng_larry_zoo", "Tuxedo-time", at = LARRY_ZOO)
                expectVarbit("peng_transmog", 1)
                // Talk to the penguin in the pen: the greeting starts (its emotes: seeded).
                talk("peng_zoo", at = ZOO_PENGUIN)
                expectState(ColdWar.real(ColdWar.ZOO_TEST))
                forceState(ColdWar.real(ColdWar.ARDY_REPORT))
                setVarp("cold_war_step", ColdWar.ARDY_REPORT)
                give("peng_report_1")
                // Read the mission report.
                heldOp("peng_report_1", "Read", expectDialogue = true)
                // Talk to Larry to exit the suit.
                talk("peng_larry_zoo")
                expectVarbit("peng_transmog", 0)
                // Talk to Larry about the mission report.
                talk("peng_larry_zoo")
                expectState(ColdWar.real(ColdWar.LUMBRIDGE))
                expectVarbit("peng_multi_larry", 1)
            }
        )

    /** Incognito (state 40): the "sheep" in Lumbridge, then the phrase from the zoo penguin. */
    @Test
    fun GameTestState.`cold war incognito`() =
        runPlaythrough(
            playthrough(COLD_WAR, *SCRIPTS) {
                requirements()
                forceState(ColdWar.real(ColdWar.LUMBRIDGE))
                setVarp("cold_war_step", ColdWar.LUMBRIDGE)
                setVarbit("peng_multi_hide", 3)
                setVarbit("peng_multi_larry", 1)
                give("peng_suit_unwound")
                give("peng_report_1")
                npcOp("peng_multi_larry_lumb", "Tuxedo-time", at = LARRY_LUMBRIDGE)
                expectVarbit("peng_transmog", 1)
                // Talk to the "sheep": the greeting starts (its emotes: seeded).
                talk("sheep_shearer_the_thing", at = SHEEP)
                expectState(ColdWar.real(ColdWar.LUMBRIDGE))
                forceState(ColdWar.real(ColdWar.NEED_PHRASE))
                setVarp("cold_war_step", ColdWar.NEED_PHRASE)
                // Exit the suit, then Larry teleports you to the zoo.
                talk("peng_multi_larry_lumb")
                expectVarbit("peng_transmog", 0)
                talk("peng_multi_larry_lumb", options = listOf("Yes"))
                expectState(ColdWar.real(ColdWar.NEED_PHRASE))
                npcOp("peng_larry_zoo", "Tuxedo-time", at = LARRY_ZOO)
                expectVarbit("peng_transmog", 1)
                // The phrase for a raw cod.
                give("raw_cod")
                talk(
                    "peng_zoo",
                    at = ZOO_PENGUIN,
                    options =
                        listOf(
                            "The penguins in Lumbridge refuse to talk to me.",
                            "Uh, I forgot what the phrase was.",
                            "Sure!",
                        ),
                )
                expectState(ColdWar.real(ColdWar.PHRASE))
                expectNotCarrying("raw_cod")
                talk("peng_larry_zoo")
                expectVarbit("peng_transmog", 0)
                talk("peng_larry_zoo")
                expectState(ColdWar.real(ColdWar.PHRASE))
            }
        )

    /** Intelligence (state 50): the sheep, Fred the Farmer, the Lumbridge report, the iceberg. */
    @Test
    fun GameTestState.`cold war intelligence`() =
        runPlaythrough(
            playthrough(COLD_WAR, *SCRIPTS) {
                requirements()
                forceState(ColdWar.real(ColdWar.PHRASE))
                setVarp("cold_war_step", ColdWar.PHRASE)
                setVarbit("peng_multi_hide", 3)
                setVarbit("peng_multi_larry", 1)
                give("peng_suit_unwound")
                npcOp("peng_multi_larry_lumb", "Tuxedo-time", at = LARRY_LUMBRIDGE)
                expectVarbit("peng_transmog", 1)
                talk("sheep_shearer_the_thing", at = SHEEP)
                expectState(ColdWar.real(ColdWar.INVESTIGATE))
                talk("peng_multi_larry_lumb")
                expectVarbit("peng_transmog", 0)
                talk(
                    "fred_the_farmer",
                    at = FRED,
                    options = listOf("I need to talk to you about penguins.", "Bully Fred"),
                )
                expectState(ColdWar.real(ColdWar.FRED_DONE))
                npcOp("peng_multi_larry_lumb", "Tuxedo-time")
                expectVarbit("peng_transmog", 1)
                talk("sheep_shearer_the_thing", options = listOf("The Farmer is harmless."))
                expectState(ColdWar.real(ColdWar.OUTPOST))
                expectCarrying("peng_report_2")
                expectVarbit("peng_farmer", 0)
                // Out of the suit, then Larry teleports you to the iceberg.
                talk("peng_multi_larry_lumb")
                expectVarbit("peng_transmog", 0)
                talk("peng_multi_larry_lumb", options = listOf("Yes"))
                expectState(ColdWar.real(ColdWar.AT_OUTPOST))
                talk("peng_larry_ice", at = LARRY_ICE)
                expectState(ColdWar.real(ColdWar.AT_OUTPOST))
            }
        )

    /** Surprise, surprise (state 70): the KGP agent, Noodle's ID, the avalanche, the debrief. */
    @Test
    fun GameTestState.`cold war surprise surprise`() =
        runPlaythrough(
            playthrough(COLD_WAR, *SCRIPTS) {
                requirements()
                forceState(ColdWar.real(ColdWar.AT_OUTPOST))
                setVarp("cold_war_step", ColdWar.AT_OUTPOST)
                setVarbit("peng_multi_hide", 3)
                setVarbit("peng_multi_kgp", 1)
                give("peng_suit_unwound")
                give("peng_report_1")
                give("peng_report_2")
                npcOp("peng_larry_ice", "Tuxedo-time", at = LARRY_ICE)
                expectVarbit("peng_transmog", 1)
                // The KGP agent: the greeting starts (its emotes: seeded).
                talk("peng_multi_kgp", at = KGP)
                expectState(ColdWar.real(ColdWar.AT_OUTPOST))
                forceState(ColdWar.real(ColdWar.NEED_ID))
                setVarp("cold_war_step", ColdWar.NEED_ID)
                talk("peng_noodle_multi", at = NOODLE)
                expectState(ColdWar.real(ColdWar.NOODLE))
                give("swamp_tar")
                give("feather", 5)
                talk("peng_noodle_multi", options = listOf("Yeah, I got it."))
                expectState(ColdWar.real(ColdWar.HAVE_ID))
                expectCarrying("peng_id")
                expectCarrying("peng_report_3")
                expectNotCarrying("swamp_tar")
                talk("peng_multi_kgp")
                expectState(ColdWar.real(ColdWar.ENTRY))
                locOp("peng_aval_l", "Use", near = AVALANCHE)
                expectState(ColdWar.real(ColdWar.ENTRY))
                talk("peng_kgp_tie", at = DEBRIEF)
                expectState(ColdWar.real(ColdWar.DEBRIEFED))
                expectNotCarrying("peng_report_1")
                expectNotCarrying("peng_report_2")
                expectNotCarrying("peng_report_3")
            }
        )

    /** Agility course (state 90): a lap (seeded), the instructor, out of the suit, Larry. */
    @Test
    fun GameTestState.`cold war agility course`() =
        runPlaythrough(
            playthrough(COLD_WAR, *SCRIPTS) {
                requirements()
                forceState(ColdWar.real(ColdWar.DEBRIEFED))
                setVarp("cold_war_step", ColdWar.DEBRIEFED)
                setVarbit("peng_multi_hide", 3)
                setVarbit("peng_multi_kgp", 1)
                give("peng_suit_unwound")
                npcOp("peng_larry_ice", "Tuxedo-time", at = LARRY_ICE)
                expectVarbit("peng_transmog", 1)
                // The course's obstacles fail at random: the first lap's flag is seeded.
                setVarbit("peng_pong_chat", 1)
                talk("peng_agility_instructor", at = INSTRUCTOR)
                expectState(ColdWar.real(ColdWar.COURSE_DONE))
                talk("peng_larry_ice")
                expectVarbit("peng_transmog", 0)
                talk("peng_larry_ice")
                expectState(ColdWar.real(ColdWar.FIND_ROOM))
            }
        )

    /** 'Berg bards (state 100): the booth agent, Ping and Pong, the bongos, the song. */
    @Test
    fun GameTestState.`cold war berg bards`() =
        runPlaythrough(
            playthrough(COLD_WAR, *SCRIPTS) {
                requirements()
                forceState(ColdWar.real(ColdWar.FIND_ROOM))
                setVarp("cold_war_step", ColdWar.FIND_ROOM)
                setVarbit("peng_multi_hide", 3)
                setVarbit("peng_multi_kgp", 1)
                give("peng_suit_unwound")
                npcOp("peng_larry_ice", "Tuxedo-time", at = LARRY_ICE)
                expectVarbit("peng_transmog", 1)
                talk("peng_multi_kgp_booth", at = BOOTH_AGENT)
                expectState(ColdWar.real(ColdWar.FIND_ROOM))
                talk("peng_ping", at = PING)
                expectState(ColdWar.real(ColdWar.INSTRUMENTS))
                // Back to Larry, out of the suit; the bongos from a mahogany plank and leather.
                talk("peng_larry_ice")
                expectVarbit("peng_transmog", 0)
                give("plank_mahogany")
                give("leather")
                useOnHeld("plank_mahogany", "leather")
                expectCarrying("peng_bongos")
                expectNotCarrying("leather")
                // The cowbell is stolen from a dairy cow (thieving, not this quest's script).
                give("peng_cowbell")
                npcOp("peng_larry_ice", "Tuxedo-time")
                expectVarbit("peng_transmog", 1)
                talk("peng_ping", options = listOf("Yes."))
                expectState(ColdWar.real(ColdWar.DISTRACTED))
                expectNotCarrying("peng_bongos")
                expectNotCarrying("peng_cowbell")
                expectVarbit("peng_multi_kgp", 2)
            }
        )

    /** The control panel in the main hall: the war room cutscene, caught by Pescaling Pax. */
    @Test
    fun GameTestState.`cold war war room`() =
        runPlaythrough(
            playthrough(COLD_WAR, *SCRIPTS) {
                requirements()
                forceState(ColdWar.real(ColdWar.DISTRACTED))
                setVarp("cold_war_step", ColdWar.DISTRACTED)
                setVarbit("peng_multi_hide", 3)
                setVarbit("peng_multi_kgp", 2)
                give("peng_suit_unwound")
                npcOp("peng_larry_ice", "Tuxedo-time", at = LARRY_ICE)
                expectVarbit("peng_transmog", 1)
                locOp("peng_base_booth_front", "Use", near = BOOTH_AGENT, radius = 12)
                expectState(ColdWar.real(ColdWar.CAUGHT))
                expectNotCarrying("peng_suit_unwound")
                expectVarbit("peng_transmog", 0)
            }
        )

    /** Conclusive evidence (state 130): an Ice Lord, the pen door, the chasm, Larry. */
    @Test
    fun GameTestState.`cold war conclusive evidence`() =
        runPlaythrough(
            playthrough(COLD_WAR, *SCRIPTS) {
                requirements()
                forceState(ColdWar.real(ColdWar.CAUGHT))
                setVarp("cold_war_step", ColdWar.CAUGHT)
                setVarbit("peng_multi_hide", 3)
                setVarbit("peng_multi_kgp", 1)
                // Kill an icicle-wielding Ice Lord (combat isn't under test: its kill event).
                npcKilled("peng_icelord_warrior04", at = ICELORD)
                expectVarbit("peng_chat_check", 1)
                // Exit the pen by the door to the west.
                locOp("peng_icelord_pen_door", "Open", near = ICELORD, radius = 16)
                expectState(ColdWar.real(ColdWar.CAUGHT))
                // Use the chasm east of the room to return to the surface.
                locOp("peng_base_chasm", "Use", near = ICELORD, radius = 30)
                expectLevel(1)
                // Talk to Larry: quest complete.
                talk("peng_larry_ice", at = LARRY_ICE)
                expectComplete()
            }
        )

    /** Turning Larry down leaves the quest unstarted. */
    @Test
    fun GameTestState.`cold war declined start`() =
        runPlaythrough(
            playthrough(COLD_WAR, *SCRIPTS) {
                requirements()
                talk("peng_larry_zoo", at = LARRY_ZOO, options = listOf("I don't think so."))
                expectState(0)
            }
        )

    private fun PlaythroughBuilder.requirements() {
        setLevel("hunter", 10)
        setLevel("agility", 30)
        setLevel("crafting", 30)
        setLevel("construction", 34)
        setLevel("thieving", 15)
    }

    private companion object {
        val SCRIPTS = arrayOf<KClass<out PluginScript>>(ColdWar::class, PenguinAgility::class)

        const val HIDE_LOC = "peng_observer_cabin_multiloc"

        // World spawns (content/quests npcs.toml, world-spawns npcs_members*.toml, lumbridge).
        val LARRY_ZOO = coords("0_40_51_37_2")
        val LARRY_RELL = coords("0_42_58_19_22")
        val LARRY_ICE = coords("1_41_62_37_22")
        val LARRY_LUMBRIDGE = coords("0_50_50_12_63")
        val ZOO_PENGUIN = coords("0_40_51_34_7")
        val SHEEP = coords("0_49_51_63_3")
        val FRED = coords("0_49_51_53_9")
        val KGP = coords("1_41_62_16_41")
        val NOODLE = coords("1_41_62_14_42")
        val DEBRIEF = coords("0_41_162_11_14")
        val INSTRUCTOR = coords("1_41_63_30_8")
        val BOOTH_AGENT = coords("0_41_162_31_38")
        val PING = coords("0_41_162_46_27")
        val ICELORD = coords("0_41_162_17_58")

        /** The quest's hide (2665,3991,1) and avalanche (2638,4011,1) tiles (ColdWar.kt). */
        val HIDE = coords("1_41_62_41_23")
        val AVALANCHE = coords("1_41_62_14_43")
    }
}
