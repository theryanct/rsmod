package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.skillXpRate
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.VarrockMuseumScript
import org.rsmod.content.other.levelup.LevelUpScript
import org.rsmod.content.other.xplamps.XpLampScript
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.syncQuestPoints
import org.rsmod.content.quests.gertrudescat.GertrudesCat.Companion.GERTRUDES_CAT
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper.Companion.ICTHLARINS_LITTLE_HELPER
import org.rsmod.content.quests.totc.TailOfTwoCats
import org.rsmod.content.quests.totc.TailOfTwoCats.Companion.TOTC
import org.rsmod.map.CoordGrid

/**
 * A Tail of Two Cats, one step per OSRS Wiki Quick guide step: Unferth, Hild's enchantment, Bob,
 * Gertrude, Reldo twice, Bob again, the Sphinx, the five chores, the Apothecary, the 'cure', Bob's
 * holiday and Unferth's present.
 *
 * States are TailOfTwoCats.Companion's (the real `twocats_quest` values, Quest Helper's). The cat
 * is carried (Wiki: "you may choose to keep it in your inventory"). Bob is the quest's personal
 * spawn, at the Wiki's three common spots one search each (Catherby, Draynor Manor, Varrock).
 * The potatoes grow for real: a timed idle of the Wiki's longest 35 minutes (3,500 ticks), planted
 * first so the other chores' last one ends the list. Rewards are deltas: +2 QP, a lamp's 2,500
 * Fishing xp at level 30 (times its rate) and Historian Minas's 5 Kudos.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TailOfTwoCatsPlaythroughTest {
    @Test
    fun GameTestState.`a tail of two cats playthrough`() =
        runPlaythrough(
            playthrough(TOTC, TailOfTwoCats::class, XpLampScript::class, VarrockMuseumScript::class, LevelUpScript::class) {
                var qpBefore = 0
                var xpBefore = 0
                toChores()
                chores()
                // Quick guide: Unferth feels ill; the Apothecary says he's a hypochondriac.
                talk("twocats_unferth", at = UNFERTH)
                expectState(TailOfTwoCats.MEDICAL)
                talk("apothecary", at = APOTHECARY, options = listOf("Talk about A Tail of Two Cats.", "Doctor's hat."))
                expectState(TailOfTwoCats.CURE_KNOWN)
                expectCarrying("twocats_doctors_hat")
                // White robes, the hat, empty hands and a vial of water.
                wear("twocats_doctors_hat")
                give("desert_shirt")
                wear("desert_shirt")
                give("desert_robe")
                wear("desert_robe")
                give("vial_water")
                talk("twocats_unferth", at = UNFERTH)
                expectState(TailOfTwoCats.CURED)
                expectNotCarrying("vial_water")
                // Bob's back from his holiday: the cutscene, then home to Unferth's door.
                talk("death_growncat_black", at = TailOfTwoCats.BOB_SPOTS[2], scripted = true)
                expectState(TailOfTwoCats.BOB_HOME)
                expectNear(TailOfTwoCats.UNFERTH_DOOR, radius = 2)
                // After the setup's Gertrude's Cat and Icthlarin's Little Helper (3 QP).
                server("quest points before") {
                    it.syncQuestPoints()
                    qpBefore = it.questPoints
                }
                talk("twocats_unferth", at = UNFERTH)
                expectComplete()
                server("rewards: 2 quest points") { check(it.questPoints - qpBefore == 2) { "qp +${it.questPoints - qpBefore}" } }
                // The present under the bed: two antique lamps and the mouse toy.
                expectCarrying("twocats_present")
                heldOp("twocats_present", "Open")
                expectCarrying("twocats_rewardlamp", 2)
                expectCarrying("twocats_mouse_toy")
                expectNotCarrying("twocats_present")
                // A lamp: 2,500 xp in a skill of level 30 or more (Fishing, xpreward sub 14).
                setLevel("fishing", 30)
                server("fishing xp before") { xpBefore = it.statMap.getXP(stats.fishing) }
                heldOp("twocats_rewardlamp", "Rub", settle = false)
                pauseButton("xpreward:universe", FISHING_SUB)
                // The lamp levels Fishing up: the chatbox level-up box waits for its continue (LevelUpScript, every live
                // script in strict mode), as a player clicks it (strict run 52156513786 step 87: still open at the historian).
                pauseButton("levelup_display:continue", -1)
                expectCarrying("twocats_rewardlamp", 1)
                server("a lamp gives 2,500 fishing xp") {
                    val expected = (2_500 * it.skillXpRate(stats.fishing) * it.globalXpRate).toInt()
                    val gained = it.statMap.getXP(stats.fishing) - xpBefore
                    check(gained == expected) { "lamp: +$gained fishing xp, expected $expected" }
                }
                // Historian Minas's display: 5 Kudos.
                talk("vm_timeline_historian", at = MINAS, options = listOf(INFORMATION))
                expectVarbit("vm_robert", 1)
                expectVarbit("vm_kudos", 5)
            }
        )

    /** Requirements: Icthlarin's Little Helper, a cat, the amulet worn. Without the quest, no start. */
    @Test
    fun GameTestState.`a tail of two cats requirements`() =
        runPlaythrough(
            playthrough(TOTC, TailOfTwoCats::class) {
                give(CAT)
                give(AMULET)
                wear(AMULET)
                talk("twocats_unferth", at = UNFERTH)
                expectState(0)
                completeOtherQuest(ICTHLARINS_LITTLE_HELPER)
                talk("twocats_unferth", options = listOf("Yes."))
                expectState(TailOfTwoCats.STARTED)
            }
        )

    /**
     * Found, then a relog: Bob is back where he was found (Wiki quick guide: "Bob may be in the same location you
     * previously found him"; "you may need to logout and login again to get him to reappear"), and talks again.
     * Strict run 52144704428: a relog in his first chat left nobody there.
     */
    @Test
    fun GameTestState.`a tail of two cats bob is where he was found after a relog`() =
        runPlaythrough(
            playthrough(TOTC, TailOfTwoCats::class) {
                start()
                give("deathrune", 5)
                talk("death_woman_indoors1", at = HILD)
                expectState(TailOfTwoCats.AMULET_ENCHANTED)
                talk("death_growncat_black", at = TailOfTwoCats.BOB_SPOTS[0], scripted = true)
                expectState(TailOfTwoCats.BOB_FOUND)
                relog()
                // The game's own spawn, not one the runner stages (a scripted talk stages him when he's missing).
                expectNpc("death_growncat_black", TailOfTwoCats.BOB_SPOTS[0], radius = 2)
                talk("death_growncat_black", at = TailOfTwoCats.BOB_SPOTS[0], scripted = true)
                expectState(TailOfTwoCats.BOB_FOUND)
            }
        )

    /** Hild without the runes keeps the amulet; with them, the (e) goes back on. */
    @Test
    fun GameTestState.`a tail of two cats hild needs the runes`() =
        runPlaythrough(
            playthrough(TOTC, TailOfTwoCats::class) {
                start()
                talk("death_woman_indoors1", at = HILD)
                expectState(TailOfTwoCats.HILD_TOLD)
                expectVarbit("twocats_quest", TailOfTwoCats.HILD_TOLD)
                talk("death_woman_indoors1", at = HILD)
                expectState(TailOfTwoCats.HILD_TOLD)
                give("deathrune", 5)
                talk("death_woman_indoors1", at = HILD)
                expectState(TailOfTwoCats.AMULET_ENCHANTED)
                expectNotCarrying("deathrune")
            }
        )

    private fun PlaythroughBuilder.start() {
        // Icthlarin's Little Helper needs Gertrude's Cat (and shows Gertrude's post-quest form).
        completeOtherQuest(GERTRUDES_CAT)
        completeOtherQuest(ICTHLARINS_LITTLE_HELPER)
        give(CAT)
        give(AMULET)
        wear(AMULET)
        // Quick guide: Unferth hasn't seen Bob for a week.
        talk("twocats_unferth", at = UNFERTH, options = listOf("Yes."))
        expectState(TailOfTwoCats.STARTED)
    }

    /** Quick guide up to the Sphinx's chores list. */
    private fun PlaythroughBuilder.toChores() {
        start()
        give("deathrune", 5)
        talk("death_woman_indoors1", at = HILD)
        expectState(TailOfTwoCats.AMULET_ENCHANTED)
        expectNotCarrying("deathrune")
        // Bob, search one: Catherby archery shop.
        talk("death_growncat_black", at = TailOfTwoCats.BOB_SPOTS[0], scripted = true)
        expectState(TailOfTwoCats.BOB_FOUND)
        talk("gertrude_post", at = GERTRUDE, options = listOf("Ask about Bob's parents."))
        expectState(TailOfTwoCats.GERTRUDE_ASKED)
        talk("reldo_normal", at = RELDO, options = speakAbout("A Tail of Two Cats") + "I have a cat related question.")
        expectState(TailOfTwoCats.RELDO_READ)
        talk("reldo_normal", at = RELDO, options = speakAbout("A Tail of Two Cats") + "So, about Robert the Strong...")
        expectState(TailOfTwoCats.RELDO_DONE)
        // Bob, search two: Draynor Manor's north fence.
        talk("death_growncat_black", at = TailOfTwoCats.BOB_SPOTS[1], scripted = true)
        expectState(TailOfTwoCats.LINEAGE_TOLD)
        // The Sphinx is in Sophanem: through the Shantay Pass (a pass, 5 coins from Shantay) and the carpets (strict
        // 52149197672 step 22: NO_ROUTE, the walker plans the gate south only with a pass held, as the game lets a player).
        give("shantay_pass")
        talk("ics_little_sphinx", at = SPHINX, options = listOf("Ask the Sphinx for help for Bob.", "Skip cutscene and view summary."))
        expectState(TailOfTwoCats.CHORES)
        expectCarrying("twocats_chores")
        expectVarbit("twocats_chores_tidyhuman", TailOfTwoCats.HAIR_LONG)
    }

    /** Quick guide "Doing the chores": garden first (its growth pinned), then the other four. */
    private fun PlaythroughBuilder.chores() {
        give("rake")
        give("dibber")
        give("potato_seed", 4)
        useOnLoc("rake", "twocats_patch", near = PATCH)
        expectVarbit("twocats_chores_tidygarden", TailOfTwoCats.WEEDED)
        useOnLoc("potato_seed", "twocats_patch", near = PATCH)
        expectVarbit("twocats_chores_tidygarden", TailOfTwoCats.PLANTED)
        expectNotCarrying("potato_seed")
        timedRun("Unferth's potatoes grow (Wiki: 15-35 minutes)") { idle(GROW_TICKS) }
        expectVarbit("twocats_chores_tidygarden", TailOfTwoCats.GROWN)
        locOp("twocats_bed", "Make", near = BED)
        expectVarbit("twocats_chores_tidyhouse", 1)
        give("logs")
        give("tinderbox")
        useOnLoc("logs", "twocats_fireplace", near = FIREPLACE)
        useOnLoc("tinderbox", "twocats_fireplace", near = FIREPLACE)
        expectVarbit("twocats_chores_warmhuman", 2)
        give("chocolate_cake")
        give("bucket_milk")
        useOnLoc("chocolate_cake", "twocats_table", near = TABLE)
        useOnLoc("bucket_milk", "twocats_table", near = TABLE)
        expectVarbit("twocats_chores_feedhuman", TailOfTwoCats.TABLE_BOTH)
        expectCarrying("bucket_empty")
        // The last chore: shears until he's bald; the cat says they're all done.
        give("shears")
        useOnNpc("shears", "twocats_unferth", at = UNFERTH)
        expectVarbit("twocats_chores_tidyhuman", TailOfTwoCats.BALD)
        expectState(TailOfTwoCats.CHORES_DONE)
    }

    private companion object {
        const val CAT = "growncatobject"
        const val AMULET = "ics_little_amulet_of_catspeak"
        const val GROW_TICKS = 3_500
        /** xpreward:universe sub = skill key - 1 (XpLampPlaythroughTest). */
        const val FISHING_SUB = 14
        const val INFORMATION = "I have some information which might be of use in your displays."
        val MINAS = CoordGrid(3265, 3454, 1)

        // Quest Helper ATailOfTwoCats.
        val UNFERTH = CoordGrid(2919, 3559, 0)
        val HILD = CoordGrid(2930, 3568, 0)
        val GERTRUDE = CoordGrid(3151, 3413, 0)
        val RELDO = CoordGrid(3211, 3494, 0)
        val SPHINX = CoordGrid(3302, 2784, 0)
        val APOTHECARY = CoordGrid(3195, 3405, 0)
        val PATCH = CoordGrid(2919, 3562, 0)
        val BED = CoordGrid(2917, 3557, 0)
        val FIREPLACE = CoordGrid(2919, 3557, 0)
        val TABLE = CoordGrid(2921, 3556, 0)
    }
}
