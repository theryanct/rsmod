package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER

/** SpecPlayer M1: plays a spec through the real runner and reports gaps (checker's format). */
@Execution(ExecutionMode.SAME_THREAD)
class SpecPlayerTest {
    @Test
    fun GameTestState.`imp catcher plays to complete with the beads as its only gap (granted until M2)`() {
        val report = playSpec("imp_catcher", IMP_CATCHER, ImpCatcher::class)
        val kinds = report.rows.filter { it.isGap }.map { it.kind }.toSet()
        assertEquals(setOf("grant"), kinds, "${report.summary}\n${SpecPlayer.tsv(report).joinToString("\n")}")
        assertTrue(" reached=2 " in report.summary && " walked=2 " in report.summary, report.summary)
        assertTrue(" verdict=GAPS" in report.summary, report.summary)
    }

    /** Proof test (design 8): a hook edge with no HookDriver must report no_driver and not pass. */
    @Test
    fun `a hook with no driver is a no_driver gap`() {
        val spec =
            QuestSpecs.parseText(
                "broken",
                """
                schema_version = 1
                [quest]
                key = "broken"
                name = "Broken"
                wiki_page = "Broken"
                varp = "imp"
                complete = 2
                quest_points = 1
                scroll_obj = "amulet_of_accuracy"
                dialogue = "imp_catcher"
                hooks = ["fight"]
                [quest.hook_states]
                fight = ["complete"]
                [[talk]]
                npcs = ["wizard_mizgog_quest"]
                [[talk.rules]]
                when = ["state=0"]
                section = "Talking to Wizard Mizgog"
                then = ["set_state:1"]
                [[talk.rules]]
                when = ["state=1"]
                section = "Speaking to Wizard Mizgog with no beads"
                then = ["hook:fight"]
                """.trimIndent(),
            )
        val built = SpecPlayer.build(spec, registered = true)
        assertTrue(built.rows.any { it.kind == "no_driver" && it.edge == "1->2" }, "rows: ${built.rows}")
        val report = SpecPlayer.report(built, failure = null, sha = "test", runnerSha = "test")
        assertFalse(report.full, report.summary)
        assertTrue(" verdict=GAPS" in report.summary, report.summary)
    }

    @Test
    fun `unregistered quest defs are a gap`() {
        val built = SpecPlayer.build(QuestSpecs.load("imp_catcher"), registered = false)
        assertTrue(built.rows.any { it.kind == "unregistered" }, "rows: ${built.rows}")
    }

    @Test
    fun `failure text maps to step numbers and the TSV is escaped`() {
        val msg =
            "PLAYTHROUGH Imp Catcher step 3 talk wizard: options never offered\n  TRACE op: x|y\n" +
                "  - PLAYTHROUGH Imp Catcher step 2 expect state 1: found 0"
        assertEquals(setOf(2, 3), SpecPlayer.failedSteps(msg).keys)
        assertEquals("a\\tb\\nc\\|d", SpecPlayer.esc("a\tb\nc|d"))
    }
}
