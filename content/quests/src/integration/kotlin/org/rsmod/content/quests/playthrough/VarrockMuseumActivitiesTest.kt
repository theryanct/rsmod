package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.doors.DoorFallback
import org.rsmod.content.other.diaries.MuseumCleaningScript
import org.rsmod.content.other.diaries.MuseumClerkScript
import org.rsmod.content.other.diaries.MuseumDisplaysScript
import org.rsmod.content.other.diaries.NaturalHistoryQuizScript
import org.rsmod.content.other.diaries.VarrockMuseumScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.demonslayer.DemonSlayer.Companion.DEMON_SLAYER
import org.rsmod.content.quests.digsite.DigSite.Companion.DIG_SITE
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.content.quests.hazeelcult.HazeelCult.Companion.HAZEEL_CULT
import org.rsmod.content.quests.makinghistory.MakingHistory.Companion.MAKING_HISTORY
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal.Companion.MERLINS_CRYSTAL
import org.rsmod.content.quests.observatory.ObservatoryQuest.Companion.OBSERVATORY_QUEST
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.SHIELD_OF_ARRAV
import org.rsmod.content.quests.templeofikov.TempleOfIkov.Companion.TEMPLE_OF_IKOV
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Varrock Museum activities through their real ops: the cleaning area (tools rack, specimen rocks,
 * specimen table, display case, storage crate, an archaeologist) and the natural history quiz
 * (Orlando Smith, a plaque's interface, the reward). Kudos land in the one store (`vm_kudos`).
 *
 * Rolls are seeded through the test scope's VariableGameRandom (raw values, in draw order):
 * a clean draws of(100) crumble (< 14 crumbles), of(51) find (0-37 common, 38-50 uniques in
 * threes: old symbol, ancient symbol, old coin, ancient coin, necklace), then of(4) common
 * (pottery, jewellery, vase, arrowheads) when common; the crate draws of(195) (193-194 = lamp);
 * a plaque's Study draws of(6), its question.
 */
@Execution(ExecutionMode.SAME_THREAD)
class VarrockMuseumActivitiesTest {
    private fun GameTestState.museum(
        vararg scripts: KClass<out PluginScript>,
        seeds: List<Int> = emptyList(),
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(playthrough(COOKS_ASSISTANT, CooksAssistant::class, *scripts, block = block)) {
            seed(seeds)
        }

    private fun GameTestScope.seed(seeds: List<Int>) {
        for (value in seeds) random.next = value
    }

    private fun PlaythroughBuilder.kitUp() {
        completeOtherQuest(DIG_SITE)
        standAt(CLEANING, teleport = true)
        locOp("vm_digsite_tools", "Take", near = TOOLS, radius = 4)
        for (obj in KIT) expectCarrying(obj)
        wear("leather_boots")
        wear("leather_gloves")
    }

    /** The locked side (MuseumCleaningScript.qualified): no Dig Site, the find pile refuses. */
    @Test
    fun GameTestState.`the find pile refuses before the dig site`() =
        museum(MuseumCleaningScript::class, VarrockMuseumScript::class, DoorFallback::class) {
            standAt(CLEANING, teleport = true)
            locOp("vm_digsite_wheelbarrow_specimen_pile_lft", "Take", near = ROCKS, radius = 4)
            expectMessage("You need to have completed The Dig Site to help clean the finds.")
            expectNotCarrying("vm_digsite_find_unclean")
        }

    @Test
    fun GameTestState.`cleaning finds fills display case 36 and the crate gives the lamp`() =
        museum(
            MuseumCleaningScript::class,
            VarrockMuseumScript::class,
            DoorFallback::class,
            // Find 1: no crumble (50), old symbol (38). Find 2: no crumble (50), common (0),
            // pottery (0). Crate: the antique lamp (193).
            seeds = listOf(50, 38, 50, 0, 0, 193),
        ) {
            kitUp()
            locOp("vm_digsite_wheelbarrow_specimen_pile_lft", "Take", near = ROCKS, radius = 4)
            locOp("vm_digsite_wheelbarrow_specimen_pile_lft", "Take", near = ROCKS, radius = 4)
            expectCarrying("vm_digsite_find_unclean", 2)
            locOp("vm_specimen_table2", "Clean", near = TABLE, radius = 4)
            idle(6)
            expectCarrying("vm_symbol_old_inv")
            expectCarrying("vm_digsite_find_unclean", 1)
            // Shown to an archaeologist, then into display case 36: 10 kudos.
            useOnLoc("vm_symbol_old_inv", "vm_digsite_finds_saradomin_symbol_old", near = CASE_36, radius = 3)
            expectNotCarrying("vm_symbol_old_inv")
            expectVarbit("vm_digsite_symbol_old", 1)
            expectVarbit("vm_kudos", 10)
            locOp("vm_specimen_table2", "Clean", near = TABLE, radius = 4)
            idle(6)
            expectCarrying("vm_pottery_inv")
            expectNotCarrying("vm_digsite_find_unclean")
            locOp("vm_crate", "Add finds", near = CRATE, radius = 3)
            expectNotCarrying("vm_pottery_inv")
            expectCarrying("vm_reward_digsite")
            // The crate gives no kudos.
            expectVarbit("vm_kudos", 10)
            relog()
            expectVarbit("vm_digsite_symbol_old", 1)
            expectVarbit("vm_kudos", 10)
        }

    @Test
    fun GameTestState.`a relog mid-cleaning keeps the find and the kit`() =
        museum(
            MuseumCleaningScript::class,
            DoorFallback::class,
            // The one clean that finishes: no crumble (50), common (0), jewellery (1). The rolls
            // come after the 4-tick brush, so an interrupted clean draws nothing.
            seeds = listOf(50, 0, 1),
        ) {
            kitUp()
            locOp("vm_digsite_wheelbarrow_specimen_pile_lft", "Take", near = ROCKS, radius = 4)
            // Logged out straight after clicking Clean (during the brush, if the step settles
            // before it ends): the find is only taken once the clean is done.
            locOp("vm_specimen_table2", "Clean", near = TABLE, radius = 4)
            relogHere()
            server("no find lost or duplicated") { p ->
                val ids = setOf(PlaythroughNames.obj("vm_digsite_find_unclean"), PlaythroughNames.obj("vm_jewllery_inv"))
                val held = p.inv.objs.filterNotNull().filter { it.id in ids }.sumOf { it.count }
                assertEquals(1, held, "uncleaned find + jewellery")
            }
            for (obj in listOf("rockpick", "trowel", "specimen_brush")) expectCarrying(obj)
            // Clean again (a no-op if the first clean had finished before the logout).
            locOp("vm_specimen_table2", "Clean", near = TABLE, radius = 4)
            idle(6)
            expectNotCarrying("vm_digsite_find_unclean")
            expectCarrying("vm_jewllery_inv")
        }

    @Test
    fun GameTestState.`an archaeologist sends the old coin to display case 45`() =
        museum(MuseumCleaningScript::class, DoorFallback::class) {
            completeOtherQuest(DIG_SITE)
            standAt(CLEANING, teleport = true)
            give("vm_saranthium_inv")
            useOnNpc("vm_saranthium_inv", "vm_archaeologist1_npc_dummy", at = BARNABUS)
            expectHeard("Please take it and place it in display case 45.")
            expectCarrying("vm_saranthium_inv")
        }

    @Test
    fun GameTestState.`natural history quiz - the lizard plaque and orlando's reward`() =
        museum(
            NaturalHistoryQuizScript::class,
            VarrockMuseumScript::class,
            // Three Study draws: lizard questions 0, 1, 2.
            seeds = listOf(0, 1, 2),
        ) {
            standAt(BASEMENT, teleport = true)
            talk("vm_nathis_apprentice", at = ORLANDO, options = listOf("Sure thing."))
            expectVarbit("vm_nathis_agreed", 1)
            // The other thirteen displays are done (3 right answers each).
            for (display in OTHER_DISPLAYS) setVarbit(display, 3)
            // Q0 "How does a lizard regulate body heat?" -> Sunlight (3rd).
            locOp("vm_plaque_lizard", "Study", near = NORTH_PLAQUES, radius = 20)
            ifButton("vm_natural_history:vm_nathis_answer_03")
            expectVarbit("vm_nathis_lizard_display", 1)
            // Q1 "Who discovered how to kill lizards?" -> The Slayer Masters (2nd).
            locOp("vm_plaque_lizard", "Study", near = NORTH_PLAQUES, radius = 20)
            ifButton("vm_natural_history:vm_nathis_answer_02")
            expectVarbit("vm_nathis_lizard_display", 2)
            // Q2 "How many eyes does a lizard have?" -> Three (2nd): the display is done, 2 kudos.
            locOp("vm_plaque_lizard", "Study", near = NORTH_PLAQUES, radius = 20)
            ifButton("vm_natural_history:vm_nathis_answer_02")
            expectVarbit("vm_nathis_lizard_display", 3)
            expectVarbit("vm_kudos", 2)
            var hunter = 0
            var slayer = 0
            server("xp before the reward") { p ->
                hunter = p.statMap.getXP(stats.hunter)
                slayer = p.statMap.getXP(stats.slayer)
            }
            talk("vm_nathis_apprentice", at = ORLANDO)
            expectHeard("I reckon you can say you're more experienced in Slaying and Hunting now.")
            expectVarbit("vm_nathis_got_spiel", 1)
            server("1,000 Hunter and 1,000 Slayer xp") { p ->
                assertEquals(hunter + REWARD_XP, p.statMap.getXP(stats.hunter), "hunter xp")
                assertEquals(slayer + REWARD_XP, p.statMap.getXP(stats.slayer), "slayer xp")
            }
            talk("vm_nathis_apprentice", at = ORLANDO)
            expectHeard("Thanks for all your help, mate. Hope you enjoy the museum!")
            relog()
            expectVarbit("vm_nathis_lizard_display", 3)
            expectVarbit("vm_nathis_got_spiel", 1)
            expectVarbit("vm_kudos", 2)
        }

    @Test
    fun GameTestState.`a plaque before talking to orlando opens no quiz`() =
        museum(NaturalHistoryQuizScript::class) {
            standAt(BASEMENT, teleport = true)
            locOp("vm_plaque_lizard", "Study", near = NORTH_PLAQUES, radius = 20)
            expectVarbit("vm_nathis_lizard_display", 0)
            expectVarbit("vm_nathis_agreed", 0)
        }

    /** MuseumDisplaysScript: a Dig Site find, a find-filled multiloc case (36) before and after. */
    @Test
    fun GameTestState.`studying the dig site display cases shows the wiki text`() =
        museum(MuseumDisplaysScript::class) {
            standAt(DIGSITE_CASES, teleport = true)
            locOp("vm_digsite_finds_vase", "Study", near = CASE_38, radius = 3)
            expectHeard("Its markings show some kind of celebration to Saradomin.")
            // Case 36 empty (vm_digsite_symbol_old 0): its number, no Wiki text.
            locOp("vm_digsite_finds_saradomin_symbol_old", "Study", near = CASE_36, radius = 3)
            expectNotHeard("Lovingly crafted in silver and sapphire")
            setVarbit("vm_digsite_symbol_old", 1)
            locOp("vm_digsite_finds_saradomin_symbol_old", "Study", near = CASE_36, radius = 3)
            expectHeard("Lovingly crafted in silver and sapphire, it is still in good condition.")
        }

    /** MuseumDisplaysScript: a timeline case's Minas variant and a multiloc base (17). */
    @Test
    fun GameTestState.`studying the timeline display cases follows what minas was told`() =
        museum(MuseumDisplaysScript::class) {
            standAt(TIMELINE, teleport = true)
            locOp("vm_timeline_silverlight", "Study", near = CASE_25, radius = 3)
            expectHeard("the original Silverlight is in the hands of Sir Prysin of Varrock.")
            setVarbit("vm_silverlight", 1)
            locOp("vm_timeline_silverlight", "Study", near = CASE_25, radius = 3)
            expectHeard("the original Silverlight is in the hands of a private collector.")
            locOp("vm_timeline_observatory_model", "Study", near = CASE_17, radius = 3)
            expectHeard("No information at this time.")
            setVarbit("vm_observatory", 1)
            locOp("vm_timeline_observatory_model", "Study", near = CASE_17, radius = 3)
            expectHeard("Scorpius, the early 4th Age astrologer, used this machine")
        }

    /**
     * Case 24: empty until Minas is told about Shield of Arrav, then the shield (Transcript:Historian
     * Minas "Display number 24"; `vm_soa_vis` saved).
     */
    @Test
    fun GameTestState.`display case 24 shows the shield after telling minas about shield of arrav`() =
        museum(MuseumDisplaysScript::class, VarrockMuseumScript::class) {
            completeOtherQuest(SHIELD_OF_ARRAV)
            standAt(TIMELINE, teleport = true)
            locOp("vm_timeline_shield_of_arrav", "Study", near = CASE_24, radius = 3)
            expectHeard("we keep this display case empty in the hopes it will one day be returned.")
            talk("vm_timeline_historian", at = MINAS, options = listOf(INFORMATION))
            expectVarbit("vm_soa_vis", 1)
            locOp("vm_timeline_shield_of_arrav", "Study", near = CASE_24, radius = 3)
            expectHeard("We thank the daring adventurer who recently returned the shield to us.")
            relog()
            expectVarbit("vm_soa_vis", 1)
        }

    /** An older save: Minas told (`vm_soa` 1) but `vm_soa_vis` 0; the login sync shows the shield. */
    @Test
    fun GameTestState.`an older save that told minas shows the shield after relog`() =
        museum(MuseumDisplaysScript::class, VarrockMuseumScript::class) {
            completeOtherQuest(SHIELD_OF_ARRAV)
            standAt(TIMELINE, teleport = true)
            setVarbit("vm_soa", 1)
            expectVarbit("vm_soa_vis", 0)
            // The login sync changes vm_displays on purpose: relogHere logs a login-time varp
            // change instead of failing it (as QuestCompletionVarsTest's emote_flex fix-up).
            relogHere(restart = false)
            expectVarbit("vm_soa_vis", 1)
            locOp("vm_timeline_shield_of_arrav", "Study", near = CASE_24, radius = 3)
            expectHeard("We thank the daring adventurer who recently returned the shield to us.")
        }

    /** MuseumDisplaysScript: a wall map opens the museum map, and Take gives a copy. */
    @Test
    fun GameTestState.`a wall map opens the museum map and gives a copy`() =
        museum(MuseumDisplaysScript::class) {
            standAt(MAP_FLOOR_0, teleport = true)
            locOp("vm_museum_wallmounted_map_01", "Look-at", near = MAP_01, radius = 3, settle = false)
            server("the museum map is open", keepModal = true) { p ->
                val map = PlaythroughNames.component("vm_museum_map:vm_map_close") ushr 16
                check(map in p.ui.modals.values) { "vm_museum_map not open: ${p.ui.modals.values}" }
            }
            locOp("vm_museum_wallmounted_map_01", "Take", near = MAP_01, radius = 3)
            expectCarrying("vm_museum_map")
        }

    /**
     * 52 kudos by clicks only (one quiz display by its plaque, ten quests told to Minas), then the
     * information clerk's 51+ reward, the booth's Look at and Check Kudos, and Haig Halen's diary
     * task.
     */
    @Test
    fun GameTestState.`the clerk rewards 51 kudos once and the booth shows map and kudos`() =
        museum(
            NaturalHistoryQuizScript::class,
            VarrockMuseumScript::class,
            MuseumClerkScript::class,
            MuseumDisplaysScript::class,
            ShieldOfArrav::class,
            // Three Study draws: lizard questions 0, 1, 2.
            seeds = listOf(0, 1, 2),
        ) {
            standAt(BASEMENT, teleport = true)
            talk("vm_nathis_apprentice", at = ORLANDO, options = listOf("Sure thing."))
            for (answer in listOf("03", "02", "02")) {
                locOp("vm_plaque_lizard", "Study", near = NORTH_PLAQUES, radius = 20)
                ifButton("vm_natural_history:vm_nathis_answer_$answer")
            }
            expectVarbit("vm_kudos", 2)
            for (quest in TEN_QUESTS) completeOtherQuest(quest)
            talk("vm_timeline_historian", at = MINAS, options = listOf(INFORMATION))
            expectVarbit("vm_kudos", 52)
            var mining = 0
            server("mining xp before the clerk") { p -> mining = p.statMap.getXP(stats.mining) }
            talk(
                "vm_info_booth_lady",
                at = CLERK,
                options = listOf("Yes, teach me something in those skills.", "Find out about Kudos.", "Bye"),
            )
            expectHeard("You feel more knowledgeable in the Mining skill.")
            expectHeard("Unfortunately, you haven't earned enough Kudos yet")
            expectVarbit("vm_reward_50", 1)
            expectVarbit("vm_reward_100", 0)
            server("1,000 Mining xp") { p ->
                assertEquals(mining + REWARD_XP, p.statMap.getXP(stats.mining), "mining xp")
            }
            // Claimed once, also after a relog: the next Talk-to is the plain welcome.
            relog()
            talk("vm_info_booth_lady", at = CLERK, options = listOf("Take a map of the Museum"))
            expectHeard("Welcome to Varrock Museum. How can I help you today?")
            expectCarrying("vm_museum_map")
            server("no second reward") { p ->
                assertEquals(mining + REWARD_XP, p.statMap.getXP(stats.mining), "mining xp")
            }
            locOp("vm_information_booth", "Look at", near = BOOTH, radius = 3, settle = false)
            server("the museum map is open", keepModal = true) { p ->
                val map = PlaythroughNames.component("vm_museum_map:vm_map_close") ushr 16
                check(map in p.ui.modals.values) { "vm_museum_map not open: ${p.ui.modals.values}" }
            }
            locOp("vm_information_booth", "Check Kudos", near = BOOTH, radius = 3, settle = false)
            server("the kudos list is open", keepModal = true) { p ->
                check(KUDOS_INFO in p.ui.modals.values) { "vm_kudos_info not open: ${p.ui.modals.values}" }
            }
            talk("curator", at = CURATOR)
            server("Haig Halen's kudos task") { p ->
                check(AchievementDiaries().taskBits(p, DiaryRegion.Varrock) != 0L) { "no Varrock diary task done" }
            }
        }

    private companion object {
        /** Information clerk (Wiki 3254,3454), the booth (3253,3455) and Curator Haig Halen. */
        val CLERK = CoordGrid(3254, 3454, 0)
        val BOOTH = CoordGrid(3253, 3455, 0)
        val CURATOR = CoordGrid(3256, 3448, 0)
        /** Interface `vm_kudos_info`. */
        const val KUDOS_INFO = 600
        /** Ten quests Minas credits without an item: fifty kudos (as in VarrockDiaryEasyTest). */
        val TEN_QUESTS =
            listOf(
                DEMON_SLAYER, SHIELD_OF_ARRAV, RUNE_MYSTERIES, OBSERVATORY_QUEST, MERLINS_CRYSTAL,
                GRAND_TREE, PRIEST_IN_PERIL, MAKING_HISTORY, TEMPLE_OF_IKOV, HAZEEL_CULT,
            )
        /** Ground-floor Dig Site cases (cache map: vase 24541 3262,3454; case 36 12137 3262,3448). */
        val DIGSITE_CASES = CoordGrid(3260, 3451, 0)
        val CASE_38 = CoordGrid(3262, 3454, 0)
        /** First floor (cache map: silverlight 24649 3257,3444; observatory 24642 3255,3444). */
        val TIMELINE = CoordGrid(3256, 3446, 1)
        val CASE_25 = CoordGrid(3257, 3444, 1)
        val CASE_17 = CoordGrid(3255, 3444, 1)
        /** Case 24 (cache map: 24638 3261,3450,1) and Historian Minas (VarrockDiaryEasyTest). */
        val CASE_24 = CoordGrid(3261, 3450, 1)
        val MINAS = CoordGrid(3265, 3454, 1)
        const val INFORMATION = "I have some information which might be of use in your displays."
        /** Ground-floor wall map (cache map: 24390 3253,3451), and the tile in front of it. */
        val MAP_FLOOR_0 = CoordGrid(3254, 3451, 0)
        val MAP_01 = CoordGrid(3253, 3451, 0)
        val KIT =listOf("leather_boots", "leather_gloves", "rockpick", "specimen_brush", "trowel")
        /** The cleaning area (Wiki: tools 3259,3442; rocks 3263-3265,3446; table 3259,3444). */
        val CLEANING = CoordGrid(3262, 3445, 0)
        val TOOLS = CoordGrid(3259, 3442, 0)
        val ROCKS = CoordGrid(3264, 3446, 0)
        val TABLE = CoordGrid(3260, 3444, 0)
        /** Storage crate (Wiki 3266,3442 / 3267,3442) and display case 36 (Wiki 3262,3448). */
        val CRATE = CoordGrid(3266, 3442, 0)
        val CASE_36 = CoordGrid(3262, 3448, 0)
        /** Barnabus Hurma (diaries npcs.toml, Wiki 3254,3445). */
        val BARNABUS = CoordGrid(3254, 3445, 0)
        /** Orlando Smith (Wiki 1759,4956), the basement, and the north room's plaques (y 4978). */
        val ORLANDO = CoordGrid(1759, 4956, 0)
        val BASEMENT = CoordGrid(1759, 4959, 0)
        val NORTH_PLAQUES = CoordGrid(1760, 4975, 0)
        const val REWARD_XP = 1_000
        val OTHER_DISPLAYS =
            listOf(
                "vm_nathis_dragon_display", "vm_nathis_penguin_display", "vm_nathis_snail_display",
                "vm_nathis_monkey_display", "vm_nathis_snake_display", "vm_nathis_mole_display",
                "vm_nathis_camel_display", "vm_nathis_tortoise_display", "vm_nathis_wyvern_display",
                "vm_nathis_seaslug_display", "vm_nathis_terrorbird_display", "vm_nathis_kalphite_display",
                "vm_nathis_leech_display",
            )
    }
}
