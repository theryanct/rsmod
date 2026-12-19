package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.water.WaterSources
import org.rsmod.content.quests.dreammentor.DreamMentor
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.dreammentor.DreamMentorHooks
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy.Companion.LUNAR_DIPLOMACY
import org.rsmod.map.CoordGrid

/**
 * Dream Mentor from the Oneiromancer's vial to the dream. Quest Helper has all of it at 24; until 2026-12-19 we gave the
 * vial at 22, so saves can hold 22 with a vial, without one, or with the potion made. Nobody may be left without a way on.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DreamVialTest {
    @Test
    fun GameTestState.`a full inventory gets no vial and stays where it was`() =
        vialTest(DreamMentorHooks.LEFT_CAVE) {
            give("lobster", 27)
            askForVial()
            expectState(DreamMentorHooks.LEFT_CAVE)
            expectNotCarrying("dream_vial_empty")
            server("room for the vial") { it.inv[27] = null }
            askForVial()
            expectState(DreamMentorHooks.POTION)
            expectCarrying("dream_vial_empty")
        }

    @Test
    fun GameTestState.`closing the chat before choosing gives nothing, after it the vial and the stage`() =
        vialTest(DreamMentorHooks.LEFT_CAVE) {
            standAt(BY_ONEIROMANCER, teleport = true)
            talkAndClose("lunar_oneiromancer", closeAfter = 1, at = ONEIROMANCER, options = listOf("Cyrisus."))
            expectState(DreamMentorHooks.LEFT_CAVE)
            expectNotCarrying("dream_vial_empty")
            talkAndClose("lunar_oneiromancer", closeAfter = 4, at = ONEIROMANCER, options = listOf("Cyrisus."))
            expectState(DreamMentorHooks.POTION)
            expectCarrying("dream_vial_empty")
        }

    @Test
    fun GameTestState.`a lost vial is replaced at 24`() =
        vialTest(DreamMentorHooks.POTION) {
            replacedOnce()
            makePotion()
            intoTheDream()
        }

    @Test
    fun GameTestState.`an old save at 22 without a vial gets one and goes on`() =
        vialTest(DreamMentorHooks.MAKING) {
            journalSays("Fill the vial with water")
            replacedOnce()
            makePotion()
            intoTheDream()
        }

    @Test
    fun GameTestState.`an old save at 22 with its vial makes the potion and goes on`() =
        vialTest(DreamMentorHooks.MAKING) {
            give("dream_vial_empty")
            journalSays("Fill the vial with water")
            askForVial()
            expectHeard("I'm still making the potion.")
            expectCarrying("dream_vial_empty")
            makePotion()
            intoTheDream()
        }

    @Test
    fun GameTestState.`an old save at 22 with the potion made goes on to the end`() =
        vialTest(DreamMentorHooks.MAKING) {
            give("dream_vial_full")
            journalSays("Light the Ceremonial Brazier")
            askForVial()
            expectHeard("we have the Potion of Shared Dreaming")
            expectNotCarrying("dream_vial_empty")
            intoTheDream()
            for (fear in FEARS) killSpawned(fear, near = DreamMentorHooks.FEAR_POST, radius = 16)
            idle(2)
            expectState(DreamMentorHooks.CONQUERED)
            standAt(BY_ONEIROMANCER, teleport = true)
            talk("lunar_oneiromancer", at = ONEIROMANCER, options = listOf("Cyrisus."))
            expectComplete()
        }

    private fun GameTestState.vialTest(state: Int, steps: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(DREAM_MENTOR, DreamMentor::class, WaterSources::class, TempSpawnsScript::class) {
                completeOtherQuest(LUNAR_DIPLOMACY)
                for (stat in listOf("attack", "strength", "defence", "hitpoints")) setLevel(stat, 99)
                give("lunar_seal_of_passage")
                forceState(state)
                relog() // a save comes in by a login, which puts Cyrisus by the brazier
                steps()
            }
        )

    private fun PlaythroughBuilder.askForVial() {
        standAt(BY_ONEIROMANCER, teleport = true)
        talk("lunar_oneiromancer", at = ONEIROMANCER, options = listOf("Cyrisus."))
    }

    /** Asked for with one free slot, which the vial fills: she must not say there was no room. Only one is given. */
    private fun PlaythroughBuilder.replacedOnce() {
        give("lobster", 26)
        askForVial()
        expectHeard("Any chance you have a vial you can give me?")
        expectNotHeard("I don't have any free space to take a vial.")
        expectState(DreamMentorHooks.POTION)
        expectCarrying("dream_vial_empty")
        server("drops the food") { player -> for (slot in 1..26) player.inv[slot] = null }
        askForVial()
        expectHeard("I'm still making the potion.")
        server("one vial, not two") { player -> check((0..27).count { player.inv[it] != null } == 2) { "more than the seal and one vial" } }
    }

    private fun PlaythroughBuilder.makePotion() {
        journalSays("Fill the vial with water")
        standAt(BY_SINK, teleport = true)
        useOnLoc("dream_vial_empty", "lunar_moonclan_sink_small", near = SINK, radius = 2)
        idle(3)
        give("eadgar_goutweed_herb")
        useOnHeld("eadgar_goutweed_herb", "dream_vial_water")
        journalSays("Use your hammer on an Astral rune")
        give("astralrune")
        give("hammer")
        useOnHeld("hammer", "astralrune")
        give("pestle_and_mortar")
        useOnHeld("pestle_and_mortar", "dream_astral_shards")
        journalSays("to complete the potion")
        useOnHeld("dream_groundastral", "dream_vial_weed")
        expectCarrying("dream_vial_full")
        expectState(DreamMentorHooks.POTION)
        journalSays("Light the Ceremonial Brazier")
        askForVial()
        expectHeard("we have the Potion of Shared Dreaming")
    }

    private fun PlaythroughBuilder.intoTheDream() {
        give("tinderbox")
        standAt(BY_BRAZIER_TILE, teleport = true)
        useOnLoc("tinderbox", "lunar_moonclan_brazier_multi", near = BRAZIER, radius = 2)
        expectVarbit("lunar_brazier_lit", 1)
        journalSays("Talk to Cyrisus")
        talk("dream_cyrisus_outsidebraziermulti", at = DreamMentorHooks.BY_BRAZIER, scripted = true, options = listOf("Yes, let's go!"))
        expectNear(DreamMentorHooks.ARENA_ENTRY, 2)
        expectState(DreamMentorHooks.POTION)
        expectNotCarrying("dream_vial_full")
    }

    private fun PlaythroughBuilder.journalSays(text: String) {
        server("the journal: $text") { player ->
            val shown = QuestJournalText.currentText(player, DREAM_MENTOR.listRow)
            check(text in shown) { "the journal says: $shown" }
        }
    }

    private companion object {
        val ONEIROMANCER = CoordGrid(2151, 3868, 0)
        val BY_ONEIROMANCER = CoordGrid(2150, 3866, 0)
        val SINK = CoordGrid(2076, 3899, 0)
        val BY_SINK = CoordGrid(2076, 3898, 0)
        val BRAZIER = CoordGrid(2072, 3911, 0)
        val BY_BRAZIER_TILE = CoordGrid(2072, 3909, 0)
        val FEARS = listOf("dream_inadequacy", "dream_everlasting", "dream_untouchable", "dream_illusive")
    }
}
