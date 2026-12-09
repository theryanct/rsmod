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

    /** Proof test (design 8): a missing reward is a reward gap and the verdict is GAPS. */
    @Test
    fun `a missing reward is a reward gap`() {
        val spec = QuestSpecs.load("imp_catcher")
        val start = mapOf("xp:magic" to 0.0, "obj:amulet_of_accuracy" to 0.0)
        val ok = SpecPlayer.rewardRows(spec, start, mapOf("xp:magic" to 875.0, "obj:amulet_of_accuracy" to 1.0))
        assertEquals(emptyList<SpecPlayer.Row>(), ok)
        val missing = SpecPlayer.rewardRows(spec, start, mapOf("xp:magic" to 0.0, "obj:amulet_of_accuracy" to 1.0))
        assertEquals(listOf("reward"), missing.map { it.kind })
        assertTrue("875" in missing.single().detail, missing.single().detail)
    }

    /** Proof test (design 8): a granted quest item is a grant gap on the edge that needed it. */
    @Test
    fun `a runtime grant maps to its edge`() {
        val built = SpecPlayer.build(QuestSpecs.load("imp_catcher"), registered = true)
        val n = built.edgeSteps[1].first
        val lines = listOf("PLAYTHROUGH Imp Catcher step $n SPECGRANT: red_bead x1: no [item_sources] entry")
        val report = SpecPlayer.report(built, failure = null, sha = "t", runnerSha = "t", lines = lines)
        val grant = report.rows.single { it.kind == "grant" }
        assertEquals("1->2", grant.edge)
        assertFalse(report.full, report.summary)
    }

    @Test
    fun `can_hand_in needs every item of its hand-in list`() {
        val spec =
            QuestSpecs.parseText(
                "hand",
                """
                schema_version = 1
                [quest]
                key = "hand"
                name = "Hand"
                wiki_page = "Hand"
                varp = "imp"
                complete = 2
                quest_points = 1
                scroll_obj = "amulet_of_accuracy"
                dialogue = "imp_catcher"
                [[hand_ins]]
                key = "beads"
                items = [{ obj = "red_bead", mark = "imp=1" }, { obj = "white_bead", mark = "imp=1" }]
                then = ["complete"]
                [[talk]]
                npcs = ["wizard_mizgog_quest"]
                [[talk.rules]]
                when = ["state=0"]
                section = "Talking to Wizard Mizgog"
                then = ["set_state:1"]
                [[talk.rules]]
                when = ["state=1", "can_hand_in:beads"]
                section = "Giving the beads to Wizard Mizgog"
                then = ["hand_in:beads"]
                """.trimIndent(),
            )
        val path = SpecPlan.shortestPath(spec)
        assertEquals(listOf(1, 2), path.map { it.second.to }, "path: $path")
        assertEquals(listOf("red_bead", "white_bead"), SpecPlan.itemNeeds(path[1].second.guards, spec.items, spec.handIns))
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
