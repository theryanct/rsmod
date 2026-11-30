package org.rsmod.content.quests.playthrough

import java.lang.AssertionError
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.bigchompy.BigChompy.Companion.BIG_CHOMPY
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.dwarfcannon.DwarfCannon.Companion.DWARF_CANNON
import org.rsmod.content.quests.fairytale1.FairytaleI.Companion.FAIRYTALE_I
import org.rsmod.content.quests.fishingcontest.FishingContest.Companion.FISHING_CONTEST
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.junglepotion.JunglePotion.Companion.JUNGLE_POTION
import org.rsmod.content.quests.makinghistory.MakingHistory.Companion.MAKING_HISTORY
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.ONE_SMALL_FAVOUR
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.content.quests.zogre.ZogreFleshEaters.Companion.ZOGRE

/**
 * Quest DoD item 6: each quest's start is blocked one level / quest / quest point below each OSRS
 * Wiki requirement that gates the start, and allowed exactly at them. Requirements the Wiki marks
 * `Questreqstart|no` (needed later in the quest) must not block the start: those are all set one
 * below at once and the start must still go through.
 *
 * The start steps are not copied: they are the quest's own playthrough test's steps up to its
 * first started state (captured through [PlaythroughMode.capture]); its requirement setup steps
 * (setLevel, completeOtherQuest) are replaced by each variant's. Every variant runs with the
 * QuestGates toggle on (quest-point gates, and some quest gates, only apply with it on).
 *
 * Requirements are the Wiki infobox's (saved in ~/code/wiki-cache/_skilling_quest_requirements.json);
 * only direct quest requirements are tested (a nested one like Druidic Ritual under Jungle Potion
 * can't be incomplete while its parent is complete). Not testable here, so not listed: combat
 * ability, "standard spellbook" (Enakhra's Lament), "access to Mort'ton", a crafting table 3
 * (Cold War), One Small Favour's skills (blank `Questreqstart` and no lacking-requirements branch in
 * the transcript: not a start gate).
 */
/* PlaythroughMode is global: nothing else may run alongside. */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class RequirementsTest {
    @Test
    fun GameTestState.`bear your soul`() =
        check(BearYourSoulPlaythroughTest::class, "bear your soul aretha beside the altar")

    @Test
    fun GameTestState.`ascent of arceuus`() =
        check(
            AscentOfArceuusPlaythroughTest::class,
            "ascent of arceuus playthrough",
            start = listOf(quest(CLIENT_OF_KOUREND), skill("hunter", 12)),
        )

    @Test
    fun GameTestState.`between a rock`() =
        check(
            BetweenARockPlaythroughTest::class,
            "between a rock playthrough to the avatar",
            start = listOf(quest(DWARF_CANNON), quest(FISHING_CONTEST)),
            later = listOf(skill("defence", 30), skill("mining", 40), skill("smithing", 50)),
        )

    @Test
    fun GameTestState.`crab quest`() =
        check(
            CrabQuestPlaythroughTest::class,
            "crab quest playthrough",
            start = listOf(skill("sailing", 40), skill("fishing", 30)),
        )

    @Test
    fun GameTestState.`eagles peak`() =
        check(EaglesPeakPlaythroughTest::class, "eagles peak playthrough", start = listOf(skill("hunter", 27)))

    @Test
    fun GameTestState.`the enchanted key`() =
        check(
            EnchantedKeyPlaythroughTest::class,
            // Its first action is the key's Feel (the main run talks to Erin first, who has no
            // conversation before Making History).
            "the enchanted key dig off the spot",
            start = listOf(quest(MAKING_HISTORY)),
        )

    @Test
    fun GameTestState.`enakhras lament`() =
        check(
            EnakhrasLamentPlaythroughTest::class,
            "enakhras lament playthrough",
            later =
                listOf(skill("crafting", 50), skill("firemaking", 45), skill("prayer", 43), skill("magic", 39)),
        )

    @Test
    fun GameTestState.`enlightened journey`() =
        check(
            EnlightenedJourneyPlaythroughTest::class,
            "enlightened journey playthrough",
            start =
                listOf(qp(20), skill("firemaking", 20), skill("farming", 30), skill("crafting", 36)),
        )

    @Test
    fun GameTestState.`getting ahead`() =
        check(
            GettingAheadPlaythroughTest::class,
            "getting ahead playthrough",
            start = listOf(skill("crafting", 30), skill("construction", 26)),
        )

    @Test
    fun GameTestState.`lost lover`() = check(LostLoverPlaythroughTest::class, "lost lover playthrough")

    @Test
    fun GameTestState.`one small favour`() =
        check(
            OneSmallFavourPlaythroughTest::class,
            "one small favour playthrough",
            start = listOf(quest(RUNE_MYSTERIES), quest(SHILO_VILLAGE)),
        )

    @Test
    fun GameTestState.pandemonium() = check(PandemoniumPlaythroughTest::class, "pandemonium playthrough")

    @Test
    fun GameTestState.`rum deal`() =
        check(
            RumDealPlaythroughTest::class,
            "rum deal start",
            start = listOf(quest(ZOGRE), quest(PRIEST_IN_PERIL), skill("slayer", 42)),
            later =
                listOf(
                    skill("crafting", 42),
                    skill("farming", 40),
                    skill("prayer", 47),
                    skill("fishing", 50),
                ),
        )

    @Test
    fun GameTestState.`the forsaken tower`() =
        check(
            ForsakenTowerPlaythroughTest::class,
            "the forsaken tower playthrough",
            start = listOf(quest(CLIENT_OF_KOUREND)),
        )

    @Test
    fun GameTestState.`shades of mortton`() =
        check(
            ShadesOfMorttonPlaythroughTest::class,
            "shades of mortton start",
            start = listOf(quest(PRIEST_IN_PERIL)),
            later = listOf(skill("crafting", 20), skill("herblore", 15), skill("firemaking", 5)),
        )

    @Test
    fun GameTestState.`shilo village`() =
        check(
            ShiloVillagePlaythroughTest::class,
            "shilo village starting out",
            start = listOf(quest(JUNGLE_POTION)),
            later = listOf(skill("crafting", 20), skill("agility", 32)),
        )

    @Test
    fun GameTestState.`sleeping giants`() =
        check(SleepingGiantsPlaythroughTest::class, "sleeping giants playthrough", start = listOf(skill("smithing", 15)))

    @Test
    fun GameTestState.`spirit of adventure`() =
        check(SpiritOfAdventurePlaythroughTest::class, "spirit of adventure playthrough")

    @Test
    fun GameTestState.`tale of the righteous`() =
        check(
            TaleOfTheRighteousPlaythroughTest::class,
            "tale of the righteous playthrough",
            start = listOf(quest(CLIENT_OF_KOUREND), skill("strength", 16), skill("mining", 10)),
        )

    @Test
    fun GameTestState.`swan song`() =
        check(
            SwanSongPlaythroughTest::class,
            "swan song playthrough",
            start = listOf(quest(ONE_SMALL_FAVOUR), quest(gardenOfTranquillity()), qp(100)),
            later =
                listOf(
                    skill("magic", 66),
                    skill("cooking", 62),
                    skill("fishing", 62),
                    skill("smithing", 45),
                    skill("firemaking", 42),
                    skill("crafting", 40),
                ),
        )

    @Test
    fun GameTestState.`tears of guthix`() =
        check(
            TearsOfGuthixPlaythroughTest::class,
            "tears of guthix playthrough",
            start = listOf(qp(43)),
            later = listOf(skill("firemaking", 49), skill("crafting", 20), skill("mining", 20)),
        )

    @Test
    fun GameTestState.`temple of ikov`() =
        check(
            TempleOfIkovPlaythroughTest::class,
            "temple of ikov good path playthrough",
            later = listOf(skill("thieving", 42), skill("ranged", 40)),
        )

    @Test
    fun GameTestState.`the birds and the wasps`() =
        check(BirdsAndWaspsPlaythroughTest::class, "birds and the wasps playthrough")

    @Test
    fun GameTestState.`the dig site`() =
        check(
            DigSitePlaythroughTest::class,
            "dig site playthrough",
            later = listOf(skill("agility", 10), skill("herblore", 10), skill("thieving", 25)),
        )

    @Test
    fun GameTestState.`the depths of despair`() =
        check(
            DepthsOfDespairPlaythroughTest::class,
            "depths of despair playthrough",
            start = listOf(quest(CLIENT_OF_KOUREND), skill("agility", 18)),
        )

    @Test
    fun GameTestState.`the garden of death`() =
        check(GardenOfDeathPlaythroughTest::class, "garden of death playthrough", start = listOf(skill("farming", 20)))

    @Test
    fun GameTestState.`the giant dwarf`() =
        check(
            GiantDwarfPlaythroughTest::class,
            "giant dwarf playthrough",
            later =
                listOf(skill("crafting", 12), skill("firemaking", 16), skill("magic", 33), skill("thieving", 14)),
        )

    @Test
    fun GameTestState.`the queen of thieves`() =
        check(
            QueenOfThievesPlaythroughTest::class,
            "queen of thieves playthrough",
            start = listOf(quest(CLIENT_OF_KOUREND), skill("thieving", 20)),
        )

    @Test
    fun GameTestState.`the tourist trap`() =
        check(
            TouristTrapPlaythroughTest::class,
            "tourist trap playthrough",
            later = listOf(skill("fletching", 10), skill("smithing", 20)),
        )

    @Test
    fun GameTestState.`zogre flesh eaters`() =
        check(
            ZogreFleshEatersPlaythroughTest::class,
            // Its playthrough is seeded past Grish's start: the start is spelled out here.
            "zogre flesh eaters needs the requirements",
            start =
                listOf(
                    quest(BIG_CHOMPY),
                    quest(JUNGLE_POTION),
                    skill("smithing", 4),
                    skill("herblore", 8),
                    skill("ranged", 30),
                ),
            startOverride = {
                talk(
                    "zogre_ogre_shaman",
                    at = coords("0_38_47_12_42"),
                    options =
                        listOf(
                            "What do you mean sickies?",
                            "Can I help in any way?",
                            "Ok, I'll check things out then and report back.",
                            "Yes, I'm really sure!",
                        ),
                )
                expectState(2) // QH 2: see the guard
            },
        )

    @Test
    fun GameTestState.`cold war`() =
        check(
            ColdWarPlaythroughTest::class,
            "cold war penguin spotting",
            start =
                listOf(
                    skill("hunter", 10),
                    skill("agility", 30),
                    skill("crafting", 30),
                    skill("construction", 34),
                    skill("thieving", 15),
                ),
        )

    @Test
    fun GameTestState.`fairytale ii`() =
        check(
            FairytaleIIPlaythroughTest::class,
            "fairytale ii playthrough",
            start = listOf(quest(FAIRYTALE_I)),
            later = listOf(skill("thieving", 40), skill("farming", 49), skill("herblore", 57)),
        )

    @Test
    fun GameTestState.`mountain daughter`() =
        check(MountainDaughterPlaythroughTest::class, "mountain daughter playthrough", later = listOf(skill("agility", 20)))

    /* The table */

    sealed class Req {
        abstract val desc: String

        abstract fun PlaythroughBuilder.at()

        /** False for a level 1 requirement (nothing below it). */
        open val canLower: Boolean
            get() = true

        abstract fun PlaythroughBuilder.below()

        class Skill(val stat: String, val level: Int) : Req() {
            override val desc: String
                get() = "$level $stat"

            override fun PlaythroughBuilder.at() = setLevel(stat, level)

            override val canLower: Boolean
                get() = level > 1

            override fun PlaythroughBuilder.below() = setLevel(stat, level - 1)
        }

        class Quest(val quest: QuestDef) : Req() {
            override val desc: String
                get() = quest.name

            override fun PlaythroughBuilder.at() = completeOtherQuest(quest)

            override fun PlaythroughBuilder.below() = setOtherQuestState(quest, quest.complete - 1)
        }

        class Qp(val points: Int) : Req() {
            override val desc: String
                get() = "$points QP"

            override fun PlaythroughBuilder.at() = setQuestPoints(points)

            override fun PlaythroughBuilder.below() = setQuestPoints(points - 1)
        }
    }

    private fun skill(stat: String, level: Int) = Req.Skill(stat, level)

    private fun quest(quest: QuestDef) = Req.Quest(quest)

    private fun qp(points: Int) = Req.Qp(points)

    /** `GARDEN_OF_TRANQUILLITY` is internal to the quests module; the registry has it by name. */
    private fun gardenOfTranquillity(): QuestDef = BuiltQuests.all.single { it.name == "Garden of Tranquillity" }

    /**
     * Runs the variants for one quest: all at (started), each [start] requirement one below
     * (blocked), every [later] requirement one below (still started). Asserts once with every
     * failing variant.
     */
    private fun GameTestState.check(
        type: KClass<*>,
        method: String,
        start: List<Req> = emptyList(),
        later: List<Req> = emptyList(),
        startOverride: (PlaythroughBuilder.() -> Unit)? = null,
    ) {
        val captured =
            capturePlaythroughs(playthroughTest(type, method)).firstOrNull()
                ?: error("${type.simpleName}.`$method` ran no playthrough")
        val source =
            if (startOverride == null) {
                captured
            } else {
                Playthrough(captured.quest, captured.scripts, PlaythroughBuilder().apply(startOverride).steps)
            }
        val (steps, started) = startSteps(source)
        val failures = ArrayList<String>()
        var ran = 0
        fun variant(name: String, lenient: Boolean, swallow: Boolean, setup: PlaythroughBuilder.() -> Unit, expect: PlaythroughStep) {
            val builder = PlaythroughBuilder().apply { questGates(true) }.apply(setup)
            val all = builder.steps + steps + expect
            PlaythroughMode.reset()
            PlaythroughMode.lenientOptions = lenient
            PlaythroughMode.swallowFailures = swallow
            ran++
            try {
                runPlaythrough(Playthrough(source.quest, source.scripts, all))
            } catch (e: Throwable) {
                val log = PlaythroughMode.lines.takeLast(LOG_LINES).joinToString(" | ")
                failures += "[$name] ${e.message}; log: $log"
            } finally {
                PlaythroughMode.reset()
            }
        }
        fun PlaythroughBuilder.allAt(reqs: List<Req>) = reqs.forEach { with(it) { at() } }

        variant("all at", lenient = false, swallow = false, { allAt(start); allAt(later) }, PlaythroughStep.ExpectState(started))
        for (req in start.filter { it.canLower }) {
            val setup: PlaythroughBuilder.() -> Unit = {
                allAt(start - req)
                allAt(later)
                with(req) { below() }
            }
            variant("${req.desc} - 1 blocks", lenient = true, swallow = true, setup, PlaythroughStep.ExpectState(0))
        }
        if (later.isNotEmpty()) {
            variant(
                "later reqs (${later.joinToString { it.desc }}) - 1 don't block",
                lenient = true,
                swallow = false,
                { allAt(start); later.filter { it.canLower }.forEach { with(it) { below() } } },
                PlaythroughStep.ExpectStarted,
            )
        }
        if (failures.isNotEmpty()) {
            throw AssertionError(
                "${source.quest.name}: ${failures.size} of $ran requirement variant(s) failed:\n" +
                    failures.joinToString("\n")
            )
        }
    }

    /**
     * The steps of [source] before its first started state, minus its own requirement setup, and
     * that state.
     */
    private fun startSteps(source: Playthrough): Pair<List<PlaythroughStep>, Int> {
        val steps = ArrayList<PlaythroughStep>()
        for (step in source.steps) {
            when (step) {
                is PlaythroughStep.ExpectState -> if (step.state > 0) return steps to step.state
                // A miniquest done in one talk (Lost Lover).
                is PlaythroughStep.ExpectComplete -> return steps to source.quest.complete
                is PlaythroughStep.ExpectStarted ->
                    error("${source.quest.name}: no expectState(n > 0) before expectStarted")
                is PlaythroughStep.ForceState ->
                    error("${source.quest.name}: the playthrough forces its start (pass startOverride)")
                is PlaythroughStep.SetLevel,
                is PlaythroughStep.CompleteOtherQuest,
                is PlaythroughStep.SetOtherQuestState,
                is PlaythroughStep.SetQuestPoints,
                is PlaythroughStep.QuestGates,
                is PlaythroughStep.ExpectCarrying,
                is PlaythroughStep.ExpectNotCarrying,
                is PlaythroughStep.ExpectVarbit,
                is PlaythroughStep.ExpectLevel -> Unit
                else -> steps += step
            }
        }
        error("${source.quest.name}: the playthrough never expects a started state")
    }

    private companion object {
        const val LOG_LINES = 12
    }
}
