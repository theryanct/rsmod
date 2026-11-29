package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.misc.player.RunClientScript
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.framework.QuestJournal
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
        }
    }

    private companion object {
        const val JOURNAL_SIZE = 6923
    }
}
