package org.rsmod.content.quests.playthrough

import java.lang.AssertionError
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState

/**
 * Quest DoD item 2 (first half): every enabled playthrough test of each quest is played again
 * with every action's dialogue closed after 0, 1, 2, ... pages ([PlaythroughMode.interrupt]): a
 * hand-in, an item reward or a state change cut off part-way. After each close the step is done
 * again while the quest state hasn't moved, so the quest must still complete with the same steps;
 * a hand-in lost to a close fails a later step. At the end, the interrupted run must hold at least
 * what the plain run held (no reward lost to a close).
 *
 * The second half (logout/relog at every stage) is the runner's auto-relog: after every step
 * that moves the quest state, interrupted runs included.
 */
/* PlaythroughMode is global: nothing else may run alongside. */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class InterruptionTest {
    @Test fun GameTestState.`ascent of arceuus`() = sweep(AscentOfArceuusPlaythroughTest::class)
    @Test fun GameTestState.`bear your soul`() = sweep(BearYourSoulPlaythroughTest::class)
    @Test fun GameTestState.`between a rock`() = sweep(BetweenARockPlaythroughTest::class)
    @Test fun GameTestState.`crab quest`() = sweep(CrabQuestPlaythroughTest::class)

    @Test fun GameTestState.`eagles peak`() = sweep(EaglesPeakPlaythroughTest::class)
    @Test fun GameTestState.`the enchanted key`() = sweep(EnchantedKeyPlaythroughTest::class)
    @Test fun GameTestState.`enakhras lament`() = sweep(EnakhrasLamentPlaythroughTest::class)
    @Test fun GameTestState.`enlightened journey`() = sweep(EnlightenedJourneyPlaythroughTest::class)
    @Test fun GameTestState.`fairytale ii`() = sweep(FairytaleIIPlaythroughTest::class)
    @Test fun GameTestState.`getting ahead`() = sweep(GettingAheadPlaythroughTest::class)
    @Test fun GameTestState.`his faithful servants`() = sweep(HisFaithfulServantsPlaythroughTest::class)

    @Test fun GameTestState.`lost lover`() = sweep(LostLoverPlaythroughTest::class)
    @Test fun GameTestState.`one small favour`() = sweep(OneSmallFavourPlaythroughTest::class)
    @Test fun GameTestState.pandemonium() = sweep(PandemoniumPlaythroughTest::class)
    @Test fun GameTestState.`rum deal`() = sweep(RumDealPlaythroughTest::class)
    @Test fun GameTestState.`shades of mortton`() = sweep(ShadesOfMorttonPlaythroughTest::class)

    @Test fun GameTestState.`shilo village`() = sweep(ShiloVillagePlaythroughTest::class)

    @Test fun GameTestState.`sleeping giants`() = sweep(SleepingGiantsPlaythroughTest::class)

    @Test fun GameTestState.`spirit of adventure`() = sweep(SpiritOfAdventurePlaythroughTest::class)

    @Test fun GameTestState.`swan song`() = sweep(SwanSongPlaythroughTest::class)
    @Test fun GameTestState.`tale of the righteous`() = sweep(TaleOfTheRighteousPlaythroughTest::class)

    @Test fun GameTestState.`tears of guthix`() = sweep(TearsOfGuthixPlaythroughTest::class)
    @Test fun GameTestState.`temple of ikov`() = sweep(TempleOfIkovPlaythroughTest::class)

    @Test fun GameTestState.`the birds and the wasps`() = sweep(BirdsAndWaspsPlaythroughTest::class)

    @Test fun GameTestState.`the depths of despair`() = sweep(DepthsOfDespairPlaythroughTest::class)

    @Test fun GameTestState.`the dig site`() = sweep(DigSitePlaythroughTest::class)

    @Test fun GameTestState.`the garden of death`() = sweep(GardenOfDeathPlaythroughTest::class)

    @Test fun GameTestState.`the forsaken tower`() = sweep(ForsakenTowerPlaythroughTest::class)

    @Test fun GameTestState.`the giant dwarf`() = sweep(GiantDwarfPlaythroughTest::class)
    @Test fun GameTestState.`the queen of thieves`() = sweep(QueenOfThievesPlaythroughTest::class)
    @Test fun GameTestState.`the tourist trap`() = sweep(TouristTrapPlaythroughTest::class)
    @Test fun GameTestState.`twilights promise`() = sweep(TwilightsPromisePlaythroughTest::class)
    @Test
    fun GameTestState.`zogre flesh eaters`() =
        // The good portrait is drawn again from papyrus + charcoal on Sithik (a re-shown one is kept).
        sweep(ZogreFleshEatersPlaythroughTest::class, mayLose = setOf("zogre_sithik_portrait_good"))
    @Test fun GameTestState.`cold war`() = sweep(ColdWarPlaythroughTest::class)

    @Test fun GameTestState.`mountain daughter`() = sweep(MountainDaughterPlaythroughTest::class)

    // Every plain run must pass here (chapter 1's included): none may be left out of the sweep.
    @Test fun GameTestState.`dragon slayer ii`() = sweep(DragonSlayerIIPlaythroughTest::class, plainMustPass = true)

    /*
     * ESC-3: the other playthroughs, swept in groups as each group's quests are fixed (a group is
     * added here only once it is green). A quest whose plain test is disabled is skipped.
     */
    @Test
    fun GameTestState.closedChatGroup1() =
        sweepAll(
            CorsairCursePlaythroughTest::class,
            DeathPlateauPlaythroughTest::class,
            BiohazardPlaythroughTest::class,
            EadgarsRusePlaythroughTest::class,
            HeroesQuestPlaythroughTest::class,
            F2pPlaythroughTest::class,
            spare =
                mapOf(
                    DeathPlateauPlaythroughTest::class to
                        listOf(
                            // Harold's ale: handed over at once, kept if the chat is closed after it.
                            SpareItem(
                                "asgarnian_ale",
                                // An upper bound: at most one ale per closed attempt of the hand-over step.
                                14,
                                "Wiki Transcript:Death Plateau, Harold: the box \"You give Harold an Asgarnian Ale.\"",
                            )
                        )
                ),
        )

    @Test
    fun GameTestState.closedChatGroup2() =
        sweepAll(
            MonkeyMadnessIPlaythroughTest::class,
            PriestInPerilPlaythroughTest::class,
            PrinceAliRescuePlaythroughTest::class,
            MerlinsCrystalPlaythroughTest::class,
            PiratesTreasurePlaythroughTest::class,
            ShieldOfArravPlaythroughTest::class,
            spare =
                mapOf(
                    PrinceAliRescuePlaythroughTest::class to
                        listOf(
                            // Joe: one beer at the first box, two at the second; a closed chat keeps the
                            // beer gone and the redo is another beer from a bar and a re-talk.
                            SpareItem(
                                "beer",
                                // An upper bound: one beer per closed attempt before the last box.
                                12,
                                "Wiki Transcript:Prince Ali Rescue, Joe: the box \"You hand a beer to the guard. He drinks it in seconds.\"",
                            )
                        ),
                    ShieldOfArravPlaythroughTest::class to
                        listOf(
                            // Charlie: the fee is taken at the box; the redo is a re-talk with ten more coins.
                            SpareItem(
                                "coins",
                                // An upper bound in coins: ten per closed attempt after the box.
                                120,
                                "Wiki Transcript:Shield of Arrav, Charlie: the box \"You give ten coins to Charlie.\"",
                            )
                        ),
                ),
        )

    @Test
    fun GameTestState.closedChatGroup3() =
        sweepAll(
            LunarNumbersPlaythroughTest::class,
            LunarTreesPlaythroughTest::class,
            MisthalinMysteryPlaythroughTest::class,
            MonksFriendPlaythroughTest::class,
            MudfootPlaythroughTest::class,
            MyArmsBigAdventurePlaythroughTest::class,
            spare =
                mapOf(
                    MonksFriendPlaythroughTest::class to
                        listOf(
                            // Cedric's jug: handed over at once, and a chat closed over the box keeps it
                            // gone; the redo is a refill at the well and a re-talk (a trip, no puzzle).
                            SpareItem(
                                "jug_water",
                                // An upper bound: one jug per closed attempt of the hand-over step.
                                10,
                                "Wiki Transcript:Monk's Friend, Brother Cedric: the box \"You hand the monk a jug of water.\"",
                            )
                        )
                ),
        )

    @Test
    fun GameTestState.closedChatGroup6() =
        sweepAll(
            TempleOfTheEyePlaythroughTest::class,
            TheFeudPlaythroughTest::class,
            TowerOfLifePlaythroughTest::class,
            UiPlaythroughTest::class,
        )

    @Test
    fun GameTestState.closedChatGroup5() =
        sweepAll(
            OlafsQuestPlaythroughTest::class,
            TarnsLairPlaythroughTest::class,
            UndergroundPassPlaythroughTest::class,
            WantedPlaythroughTest::class,
            WatchtowerPlaythroughTest::class,
            WritingsOnTheWallPlaythroughTest::class,
        )

    @Test
    fun GameTestState.closedChatGroup4() =
        sweepAll(
            RatcatchersPlaythroughTest::class,
            RegicidePlaythroughTest::class,
            ShadowOfTheStormPlaythroughTest::class,
            SlugMenacePlaythroughTest::class,
            SoulsBanePlaythroughTest::class,
            TaiBwoWannaiTrioPlaythroughTest::class,
            spare =
                mapOf(
                    RatcatchersPlaythroughTest::class to
                        listOf(
                            // The coin in Ali's pot and the cheese poisoned at once are spent by each closed attempt.
                            SpareItem(
                                "coins",
                                // An upper bound: one coin per closed attempt of the pot step (its chat is ~45 pages).
                                60,
                                "Wiki Transcript:Ratcatchers, snake charmer: \"Using a coin on the snake charmer's money pot\" (the coin goes in the pot)",
                            ),
                            SpareItem(
                                "cheese",
                                10,
                                "Wiki Transcript:Ratcatchers, Hooknosed Jack: \"They love a bit of cheese, so pour some poison on that and then leave it in the rat holes.\"",
                            ),
                        ),
                    TaiBwoWannaiTrioPlaythroughTest::class to
                        listOf(
                            // Tamayu: the corpse goes at its box, the skin and bones at the next; the redo is a
                            // fresh kill of any monkey (a short trip, no puzzle).
                            SpareItem(
                                "tbwt_monkey_corpse",
                                4,
                                "Wiki Transcript:Tai Bwo Wannai Trio, Tamayu: the box \"You hand over the monkey corpse to Tamayu.\"",
                            )
                        ),
                ),
        )

    @Test
    fun GameTestState.closedChatGroup7() =
        sweepAll(
            AnimalMagnetismPlaythroughTest::class,
            BarbarianTrainingPlaythroughTest::class,
            BigChompyBirdHuntingPlaythroughTest::class,
            BlackKnightsFortressPlaythroughTest::class,
            ChildrenOfTheSunPlaythroughTest::class,
            // Below Ice Mountain's playthrough is here (with Doric, Dragon Slayer, Romeo and Juliet, Demon Slayer).
            F2pPart2PlaythroughTest::class,
        )

    @Test
    fun GameTestState.closedChatGroup8() =
        sweepAll(
            DaddysHomePlaythroughTest::class,
            DruidicRitualPlaythroughTest::class,
            EnterTheAbyssPlaythroughTest::class,
            ErnestTheChickenPlaythroughTest::class,
            FairytaleIPlaythroughTest::class,
            FightArenaPlaythroughTest::class,
        )

    @Test
    fun GameTestState.closedChatGroup9() =
        sweepAll(
            FremennikTrialsPlaythroughTest::class,
            GolemPlaythroughTest::class,
            GrandTreePlaythroughTest::class,
            HauntedMinePlaythroughTest::class,
            HazeelCultPlaythroughTest::class,
            HolyGrailPlaythroughTest::class,
            spare =
                mapOf(
                    FremennikTrialsPlaythroughTest::class to
                        listOf(
                            // The fish goes on the altar before Fossegrimen's blessing; a closed blessing
                            // leaves the lyre unblessed, and another raw fish offered blesses it.
                            SpareItem(
                                "raw_shark",
                                // An upper bound: the blessing is one page, so at most one closed attempt.
                                2,
                                "Wiki Transcript:The Fremennik Trials, Fossegrimen: \"Many thanks for the offering outerlander. Please accept as a gift the ability to play your lyre...\"",
                            )
                        )
                ),
        )

    @Test
    fun GameTestState.closedChatGroup10() =
        sweepAll(
            HorrorFromTheDeepPlaythroughTest::class,
            IcthlarinsLittleHelperPlaythroughTest::class,
            IdesOfMilkPlaythroughTest::class,
            LostCityPlaythroughTest::class,
            LostTribePlaythroughTest::class,
            MageArenaPlaythroughTest::class,
        )

    /** Romeo & Juliet (also in #7's group 11) is already swept whole in group 7 (F2pPart2). */
    @Test
    fun GameTestState.closedChatGroup11() =
        sweepAll(
            MurderMysteryPlaythroughTest::class,
            NatureSpiritPlaythroughTest::class,
            PlagueCityPlaythroughTest::class,
            PorcineOfInterestPlaythroughTest::class,
            RagAndBoneManPlaythroughTest::class,
            RagAndBoneManIIPlaythroughTest::class,
            hazards = mapOf(NatureSpiritPlaythroughTest::class to listOf(GHAST_POUCH)),
        )

    @Test
    fun GameTestState.closedChatGroup12() =
        sweepAll(
            ScorpionCatcherPlaythroughTest::class,
            SeaSlugPlaythroughTest::class,
            SheepHerderPlaythroughTest::class,
            SpiritsOfTheElidPlaythroughTest::class,
            ThroneOfMiscellaniaPlaythroughTest::class,
            TreeGnomeVillagePlaythroughTest::class,
        )

    @Test
    fun GameTestState.closedChatGroup13() =
        sweepAll(
            TribalTotemPlaythroughTest::class,
            TrollRomancePlaythroughTest::class,
            TrollStrongholdPlaythroughTest::class,
            WaterfallQuestPlaythroughTest::class,
            WitchsPotionPlaythroughTest::class,
            XMarksTheSpotPlaythroughTest::class,
        )

    /**
     * An item a closed chat keeps because the game hands it over at once: each row names the item,
     * how many closed attempts of one step the sweep tops up, and the Wiki line that shows the
     * item is consumed there (no cite, no allowance).
     */
    private class SpareItem(val item: String, val count: Int, val cite: String) {
        init {
            require(cite.startsWith("Wiki ") && cite.length > 12) { "$item: a spare needs a Wiki cite" }
            require(count > 0) { "$item: count" }
        }
    }

    private fun GameTestState.sweepAll(
        vararg types: KClass<*>,
        spare: Map<KClass<*>, List<SpareItem>> = emptyMap(),
        hazards: Map<KClass<*>, List<HazardSpend>> = emptyMap(),
    ) {
        val failures = ArrayList<String>()
        for (type in types) {
            if (enabledPlaythroughTests(type).isEmpty()) continue
            try {
                sweep(type, spare = spare[type].orEmpty(), hazards = hazards[type].orEmpty())
            } catch (e: AssertionError) {
                failures += e.message ?: type.simpleName.orEmpty()
            }
        }
        if (failures.isNotEmpty()) throw AssertionError("${failures.size} quest(s) lost progress to a closed dialogue:\n" + failures.joinToString("\n\n"))
    }

    /**
     * Plays each enabled test of [type] plainly, then interrupted; one assertion lists every
     * failure. A test whose plain run fails is its own test's failure and is only noted.
     */
    private fun GameTestState.sweep(
        type: KClass<*>,
        mayLose: Set<String> = emptySet(),
        plainMustPass: Boolean = false,
        spare: List<SpareItem> = emptyList(),
        hazards: List<HazardSpend> = emptyList(),
    ) {
        val tests = enabledPlaythroughTests(type)
        check(tests.isNotEmpty()) { "${type.simpleName} has no enabled playthrough test" }
        val failures = ArrayList<String>()
        val baselineFailed = ArrayList<String>()
        var closes = 0
        for (test in tests) {
            PlaythroughMode.reset()
            // Read before the class's @AfterEach (which may reset PlaythroughMode) runs.
            var plainMessages: Map<String, Int> = emptyMap()
            var plainItems: Map<Int, Int>? = null
            val plain =
                try {
                    invokePlaythroughTest(test) {
                        plainMessages = PlaythroughMode.messageCounts.toMap()
                        plainItems = PlaythroughMode.finalItems
                    }
                    plainItems
                } catch (e: Throwable) {
                    baselineFailed += test.name
                    // Seen in the output: a plain run that fails is not swept.
                    println("PLAIN-RUN-FAILED ${type.simpleName}.${test.name}: not swept: ${e::class.simpleName}: ${e.message}")
                    PlaythroughMode.reset()
                    continue
                }
            PlaythroughMode.reset()
            PlaythroughMode.interrupt = true
            PlaythroughMode.spare = spare.associate { it.item to it.count }
            var after: Map<Int, Int>? = null
            var made = 0
            var messages: Map<String, Int> = emptyMap()
            var lines: List<String> = emptyList()
            try {
                invokePlaythroughTest(test) {
                    after = PlaythroughMode.finalItems
                    made = PlaythroughMode.lines.count { " interrupt: " in it }
                    messages = PlaythroughMode.messageCounts.toMap()
                    lines = PlaythroughMode.lines.toList()
                }
                closes += made
                println("SWEPT ${type.simpleName}.${test.name}: plain run passed, $made close(s) made")
                for (hazard in hazards) {
                    val id = PlaythroughNames.obj(hazard.item)
                    val missing = (plain?.get(id) ?: 0) - (after?.get(id) ?: 0)
                    val plainSpends = plainMessages[hazard.message] ?: 0
                    val spends = messages[hazard.message] ?: 0
                    println("HAZARD-SPEND ${test.name}: ${hazard.item} missing $missing; spent $plainSpends plain, $spends interrupted")
                    hazard.mismatch(missing, plainSpends, spends)?.let { failures += "[${test.name}] $it" }
                }
                val accounted = hazards.map { PlaythroughNames.obj(it.item) }.toSet()
                val lost = lostItems(plain, after) - mayLose.map(PlaythroughNames::obj).toSet() - accounted
                if (lost.isNotEmpty()) {
                    failures += "[${test.name}] the interrupted run ends without $lost (obj id x count)"
                }
            } catch (e: Throwable) {
                closes += made
                val log = lines.takeLast(LOG_LINES).joinToString(" | ")
                failures += "[${test.name}] ${e.message}; log: $log"
            } finally {
                PlaythroughMode.reset()
            }
        }
        if (failures.isNotEmpty() || closes == 0 || (plainMustPass && baselineFailed.isNotEmpty())) {
            throw AssertionError(
                "${type.simpleName}: ${failures.size} of ${tests.size} interrupted run(s) failed, " +
                    "$closes close(s) made; plain runs failing (not checked): $baselineFailed\n" +
                    failures.joinToString("\n")
            )
        }
    }

    private companion object {
        const val LOG_LINES = 60
    }

    private fun lostItems(plain: Map<Int, Int>?, after: Map<Int, Int>?): Map<Int, Int> {
        if (plain == null || after == null) return emptyMap()
        return plain.mapNotNull { (id, n) ->
            val missing = n - (after[id] ?: 0)
            if (missing > 0) id to missing else null
        }.toMap()
    }
}

/**
 * Closed-chat sweep only: an item the world itself spends at random times, saying [message] once per
 * item spent. Not an allowance: [mismatch] wants the items missing from the interrupted run to equal
 * exactly the extra times that message came, so an item lost to a closed chat still fails.
 */
internal class HazardSpend(val item: String, val message: String, cite: String) {
    init {
        require(cite.startsWith("Wiki ") && cite.length > 12) { "$item: a hazard spend needs a Wiki cite" }
    }

    /** Null when [missing] (plain minus interrupted) is exactly what the hazard took, else the failure. */
    fun mismatch(missing: Int, plainSpends: Int, interruptedSpends: Int): String? {
        val extra = interruptedSpends - plainSpends
        if (missing == extra) return null
        return "$missing $item missing after the interrupted run, but \"$message\" came $extra more time(s) " +
            "($plainSpends plain, $interruptedSpends interrupted)"
    }
}

/**
 * Mort Myre's ghasts roll to attack every 8 ticks, and a charged pouch spends one charge on each, so a
 * run can meet more (or fewer) ghasts than the other. [GhastPouchSpendTest] forces one.
 */
internal val GHAST_POUCH =
    HazardSpend(
        item = "druid_pouch",
        message = "Your druid pouch reveals a ghast!",
        cite = "Wiki Druid pouch: \"When a ghast attacks, or when the pouch is used on one, it will activate\"",
    )
