package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.misc.player.RunClientScript
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.framework.QuestJournal
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.ui.Component

/**
 * Regression (Ryan 2026-11-28: "quest scroll doesn't scroll"): opening a quest's journal from the
 * quest list re-sizes its scroll layer once the text is in, with rev 243's quest_journal_size
 * (cs2 6923, 6 int args: universe, inner, container, scroll, scrollbar, text layer).
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestJournalScrollTest {
    @Test
    fun GameTestState.`opening a journal sizes its scroll layer`() {
        // QuestTalk registrations are static: clear other tests' ones (as runPlaythrough does).
        resetQuestTalk()
        runInjectedGameTest(
            PlaythroughDeps::class,
            null,
            QuestJournal::class,
            CooksAssistant::class,
        ) { deps ->
            val list = deps.componentTypes[Component(PlaythroughNames.component("questlist:list"))]
            // Started: a quest not started opens its overview instead (OSRS).
            player.setQuestState(CooksAssistant.COOKS_ASSISTANT, 1)
            client.clearOutgoing()
            // Journal id 1 = Cook's Assistant (quest_ids.txt).
            eventBus.publish(IfOverlayButton(player, list, 1, null, IfButtonOp.Op1))
            // advance() clears the capture at the start of every tick: read what the open sent
            // right away, plus anything flushed by the next tick.
            val sent = client.filterIsInstance<RunClientScript>().toMutableList()
            advance()
            sent += client.filterIsInstance<RunClientScript>()
            val sizes = sent.filter { it.id == JOURNAL_SIZE }
            assertTrue(sizes.isNotEmpty(), "quest_journal_size (cs2 $JOURNAL_SIZE) was not sent")
            assertEquals(6, sizes.last().values.size, "quest_journal_size takes 6 int args")
            // The call that actually makes it scroll (b105 still didn't): script2523(toTop, lines),
            // sent after the frame resize so the line count is what the scrollbar ends up with.
            val lineCalls = sent.filter { it.id == JOURNAL_LINES }
            assertTrue(lineCalls.isNotEmpty(), "script2523 (journal line count) was not sent")
            val args = lineCalls.last().values
            assertEquals(listOf<Any>(1), args.take(1), "script2523 arg 0 = scroll to top")
            assertTrue((args[1] as Int) > 0, "script2523 line count must be > 0: $args")
            assertTrue(
                sent.indexOf(lineCalls.last()) > sent.indexOf(sizes.last()),
                "script2523 must come after quest_journal_size",
            )
        }
    }

    /**
     * Ryan 2026-11-29: the overview lists requirements. A quest not started opens
     * questjournal_overview (the client's cs2 6821 renders the cache quest row's requirements);
     * Switch View goes journal <-> overview once it's started.
     */
    @Test
    fun GameTestState.`an unstarted quest opens its overview and switch view toggles`() {
        resetQuestTalk()
        runInjectedGameTest(
            PlaythroughDeps::class,
            null,
            QuestJournal::class,
            CooksAssistant::class,
        ) { deps ->
            fun comp(name: String) = deps.componentTypes[Component(PlaythroughNames.component(name))]
            fun sentNow(): List<RunClientScript> {
                val sent = client.filterIsInstance<RunClientScript>().toMutableList()
                advance()
                sent += client.filterIsInstance<RunClientScript>()
                return sent
            }
            client.clearOutgoing()
            eventBus.publish(IfOverlayButton(player, comp("questlist:list"), 1, null, IfButtonOp.Op1))
            val setup = sentNow().lastOrNull { it.id == OVERVIEW_SETUP }
            assertNotNull(setup, "questjournal_overview_setup (cs2 $OVERVIEW_SETUP) was not sent")
            val args = setup!!.values
            assertEquals(10, args.size, "overview setup: dbrow, start text, 7 components, combat")
            assertTrue((args[1] as String).startsWith("talking to the"), "start text: ${args[1]}")

            // Started: the list opens the journal; its Switch View opens the overview again.
            player.setQuestState(CooksAssistant.COOKS_ASSISTANT, 1)
            eventBus.publish(IfOverlayButton(player, comp("questlist:list"), 1, null, IfButtonOp.Op1))
            assertTrue(sentNow().any { it.id == JOURNAL_LINES }, "started quest: journal not opened")
            player.ifButton(comp("questjournal:switch"), op = IfButtonOp.Op1)
            assertTrue(sentNow().any { it.id == OVERVIEW_SETUP }, "journal Switch View: no overview")
            player.ifButton(comp("questjournal_overview:switch"), op = IfButtonOp.Op1)
            assertTrue(sentNow().any { it.id == JOURNAL_LINES }, "overview Switch View: no journal")
        }
    }

    /**
     * rsmod-backlog#1639: a page longer than the window's 210 lines lost its end, the newest step. Dragon Slayer
     * II's last step (stage 205) and its done page both wrap to more than 210: each now ends as before, keeps
     * every line that isn't struck through, and the done page shows "Rewards:". A page that fits is unchanged.
     */
    @Test
    fun GameTestState.`a journal page over 210 lines keeps its newest step and its rewards`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null, QuestJournal::class) { _ ->
            val quest = DragonSlayerII.DRAGON_SLAYER_II
            for (state in listOf(DS2_LAST_STEP, quest.complete)) {
                player.setQuestState(quest, state)
                val text = QuestJournalText.render(player, quest.listRow)
                val whole = QuestJournalText.fit(text, max = Int.MAX_VALUE)
                var cut = false
                val page = QuestJournalText.fit(text) { cut = true }
                assertTrue(whole.size > QuestJournalText.PAGE_LINES, "stage $state fits already: ${whole.size} lines")
                assertTrue(page.size <= QuestJournalText.PAGE_LINES, "stage $state: ${page.size} lines")
                assertTrue(!cut, "stage $state: still too long without its struck lines")
                assertEquals(whole.first(), page.first(), "stage $state: the first line stays")
                assertEquals(whole.last(), page.last(), "stage $state: the end of the page stays")
                val open = whole.filter { "<str>" !in it && it.isNotBlank() }
                assertTrue(page.containsAll(open), "stage $state: a line not struck through was dropped")
                // A dropped step takes its blank line along: no run of blanks the page didn't have.
                fun blankRuns(lines: List<String>) = lines.zipWithNext().count { (a, b) -> a.isBlank() && b.isBlank() }
                assertTrue(blankRuns(page) <= blankRuns(whole), "stage $state: ${blankRuns(page)} blank pairs, the page had ${blankRuns(whole)}")
                if (state == quest.complete) {
                    assertTrue(page.any { "Rewards:" in it }, "the done page lost its Rewards: line")
                }
            }
            player.setQuestState(quest, 1)
            val short = QuestJournalText.render(player, quest.listRow)
            assertEquals(QuestJournalText.fit(short, max = Int.MAX_VALUE), QuestJournalText.fit(short), "a page that fits changed")
        }
    }

    private companion object {
        /** Dragon Slayer II's journal pins its last step (80, 249 lines wrapped) to stage 205. */
        const val DS2_LAST_STEP = 205
        const val OVERVIEW_SETUP = 6821
        const val JOURNAL_SIZE = 6923
        const val JOURNAL_LINES = 2523
    }
}
