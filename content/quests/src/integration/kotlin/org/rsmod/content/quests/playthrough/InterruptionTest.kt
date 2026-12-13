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
    @Test
    fun GameTestState.`zogre flesh eaters`() =
        // The good portrait is drawn again from papyrus + charcoal on Sithik (a re-shown one is kept).
        sweep(ZogreFleshEatersPlaythroughTest::class, mayLose = setOf("zogre_sithik_portrait_good"))
    @Test fun GameTestState.`cold war`() = sweep(ColdWarPlaythroughTest::class)

    @Test fun GameTestState.`mountain daughter`() = sweep(MountainDaughterPlaythroughTest::class)

    /*
     * ESC-3: every other playthrough, swept the same way, in chunks (one CI run each). A quest whose
     * plain test is disabled is skipped; the failures of a chunk are reported together.
     */
    @Test
    fun GameTestState.unsweptChunk1() =
        sweepAll(
            AnimalMagnetismPlaythroughTest::class,
            BarbarianTrainingPlaythroughTest::class,
            BarcrawlPlaythroughTest::class,
            BigChompyBirdHuntingPlaythroughTest::class,
            BiohazardPlaythroughTest::class,
            BlackKnightsFortressPlaythroughTest::class,
            BoneVoyagePlaythroughTest::class,
            ChildrenOfTheSunPlaythroughTest::class,
            ClientOfKourendPlaythroughTest::class,
            ClockTowerPlaythroughTest::class,
            ContactPlaythroughTest::class,
            CorsairCursePlaythroughTest::class,
            CreatureOfFenkenstrainPlaythroughTest::class,
            DaddysHomePlaythroughTest::class,
            DeathPlateauPlaythroughTest::class,
            DeathToTheDorgeshuunPlaythroughTest::class,
            DemonSlayerPlaythroughTest::class,
            DesertTreasurePlaythroughTest::class,
            DoricsQuestPlaythroughTest::class,
            DreamMentorPlaythroughTest::class,
            DruidicRitualPlaythroughTest::class,
        )

    @Test
    fun GameTestState.unsweptChunk2() =
        sweepAll(
            DwarfCannonPlaythroughTest::class,
            EadgarsRusePlaythroughTest::class,
            ElementalWorkshopIIPlaythroughTest::class,
            ElementalWorkshopIPlaythroughTest::class,
            EnterTheAbyssPlaythroughTest::class,
            ErnestTheChickenPlaythroughTest::class,
            EthicallyAcquiredAntiquitiesPlaythroughTest::class,
            EyesOfGlouphriePlaythroughTest::class,
            F2pPart2PlaythroughTest::class,
            F2pPlaythroughTest::class,
            FairytaleIPlaythroughTest::class,
            FamilyCrestPlaythroughTest::class,
            FightArenaPlaythroughTest::class,
            FishingContestPlaythroughTest::class,
            ForgettableTalePlaythroughTest::class,
            FremennikIslesPlaythroughTest::class,
            FremennikTrialsPlaythroughTest::class,
            GardenOfTranquillityPlaythroughTest::class,
            GertrudesCatPlaythroughTest::class,
            GhostsAhoyPlaythroughTest::class,
            GoblinDiplomacyPlaythroughTest::class,
        )

    @Test
    fun GameTestState.unsweptChunk3() =
        sweepAll(
            GolemPlaythroughTest::class,
            GrandTreePlaythroughTest::class,
            GrimTalesPlaythroughTest::class,
            HandInTheSandPlaythroughTest::class,
            HauntedMinePlaythroughTest::class,
            HazeelCultPlaythroughTest::class,
            HeroesQuestPlaythroughTest::class,
            HolyGrailPlaythroughTest::class,
            HorrorFromTheDeepPlaythroughTest::class,
            IcthlarinsLittleHelperPlaythroughTest::class,
            IdesOfMilkPlaythroughTest::class,
            InAidOfTheMyrequePlaythroughTest::class,
            InSearchOfTheMyrequePlaythroughTest::class,
            JunglePotionPlaythroughTest::class,
            KnightsSwordPlaythroughTest::class,
            LearningTheRopesPlaythroughTest::class,
            LegendsQuestPlaythroughTest::class,
            LostCityPlaythroughTest::class,
            LostTribePlaythroughTest::class,
            LunarDicePlaythroughTest::class,
            LunarDreamPlaythroughTest::class,
        )

    @Test
    fun GameTestState.unsweptChunk4() =
        sweepAll(
            LunarMePlaythroughTest::class,
            LunarMimicPlaythroughTest::class,
            LunarNumbersPlaythroughTest::class,
            LunarTreesPlaythroughTest::class,
            MageArenaPlaythroughTest::class,
            MerlinsCrystalPlaythroughTest::class,
            MisthalinMysteryPlaythroughTest::class,
            MonkeyMadnessIPlaythroughTest::class,
            MonksFriendPlaythroughTest::class,
            MudfootPlaythroughTest::class,
            MurderMysteryPlaythroughTest::class,
            MyArmsBigAdventurePlaythroughTest::class,
            NatureSpiritPlaythroughTest::class,
            ObservatoryQuestPlaythroughTest::class,
            OlafsQuestPlaythroughTest::class,
            PiratesTreasurePlaythroughTest::class,
            PlagueCityPlaythroughTest::class,
            PorcineOfInterestPlaythroughTest::class,
            PriestInPerilPlaythroughTest::class,
            PrinceAliRescuePlaythroughTest::class,
            RagAndBoneManIIPlaythroughTest::class,
        )

    @Test
    fun GameTestState.unsweptChunk5() =
        sweepAll(
            RagAndBoneManPlaythroughTest::class,
            RatcatchersPlaythroughTest::class,
            RegicidePlaythroughTest::class,
            RelogPlaythroughTest::class,
            RibbitingTalePlaythroughTest::class,
            RomeoAndJulietPlaythroughTest::class,
            RuffSituationPlaythroughTest::class,
            ScorpionCatcherPlaythroughTest::class,
            SeaSlugPlaythroughTest::class,
            ShadowOfTheStormPlaythroughTest::class,
            SheepHerderPlaythroughTest::class,
            ShieldOfArravPlaythroughTest::class,
            SkippyPlaythroughTest::class,
            SlugMenacePlaythroughTest::class,
            SoulsBanePlaythroughTest::class,
            SpiritsOfTheElidPlaythroughTest::class,
            TaiBwoWannaiTrioPlaythroughTest::class,
            TailOfTwoCatsPlaythroughTest::class,
            TarnsLairPlaythroughTest::class,
            TeleportJewelleryPlaythroughTest::class,
            TempleOfTheEyePlaythroughTest::class,
        )

    @Test
    fun GameTestState.unsweptChunk6() =
        sweepAll(
            TheFeudPlaythroughTest::class,
            ThroneOfMiscellaniaPlaythroughTest::class,
            TowerOfLifePlaythroughTest::class,
            TreeGnomeVillagePlaythroughTest::class,
            TribalTotemPlaythroughTest::class,
            TrollRomancePlaythroughTest::class,
            TrollStrongholdPlaythroughTest::class,
            UiPlaythroughTest::class,
            UndergroundPassPlaythroughTest::class,
            VampyreSlayerPlaythroughTest::class,
            WantedPlaythroughTest::class,
            WatchtowerPlaythroughTest::class,
            WaterfallQuestPlaythroughTest::class,
            WhatLiesBelowPlaythroughTest::class,
            WitchsHousePlaythroughTest::class,
            WitchsPotionPlaythroughTest::class,
            WritingsOnTheWallPlaythroughTest::class,
            XMarksTheSpotPlaythroughTest::class,
            XpLampPlaythroughTest::class,
        )

    private fun GameTestState.sweepAll(vararg types: KClass<*>) {
        val failures = ArrayList<String>()
        for (type in types) {
            if (enabledPlaythroughTests(type).isEmpty()) continue
            try {
                sweep(type)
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
        skip: Map<String, String> = emptyMap(),
        mayLose: Set<String> = emptySet(),
    ) {
        val tests = enabledPlaythroughTests(type).filter { it.name !in skip }
        check(tests.isNotEmpty()) { "${type.simpleName} has no enabled playthrough test" }
        val failures = ArrayList<String>()
        val baselineFailed = ArrayList<String>()
        var closes = 0
        for (test in tests) {
            PlaythroughMode.reset()
            val plain =
                try {
                    invokePlaythroughTest(test)
                    PlaythroughMode.finalItems
                } catch (e: Throwable) {
                    baselineFailed += test.name
                    PlaythroughMode.reset()
                    continue
                }
            PlaythroughMode.reset()
            PlaythroughMode.interrupt = true
            try {
                invokePlaythroughTest(test)
                val after = PlaythroughMode.finalItems
                closes += PlaythroughMode.lines.count { " interrupt: " in it }
                val lost = lostItems(plain, after) - mayLose.map(PlaythroughNames::obj).toSet()
                if (lost.isNotEmpty()) {
                    failures += "[${test.name}] the interrupted run ends without $lost (obj id x count)"
                }
            } catch (e: Throwable) {
                closes += PlaythroughMode.lines.count { " interrupt: " in it }
                val log = PlaythroughMode.lines.takeLast(LOG_LINES).joinToString(" | ")
                failures += "[${test.name}] ${e.message}; log: $log"
            } finally {
                PlaythroughMode.reset()
            }
        }
        if (failures.isNotEmpty() || closes == 0) {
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
