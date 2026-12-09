package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.spec.QuestSpecs

/** SpecPlayer M1: the planner over real specs (no game needed). */
class SpecPlanTest {
    @Test
    fun `imp catcher plans 0 to complete through Mizgog`() {
        val spec = QuestSpecs.load("imp_catcher")
        val path = SpecPlan.shortestPath(spec)
        assertEquals(listOf(0 to 1, 1 to 2), path.map { (from, e) -> from to e.to }, "path: $path")
        val first = path[0].second.trigger as SpecPlan.Trigger.Talk
        assertEquals("wizard_mizgog_quest", first.npc)
        assertEquals("Yes.", first.option)
        // 1 -> 2 needs the four beads (granted in M1 = gap grant until M2 item sources).
        val needs = SpecPlan.itemNeeds(path[1].second.guards, spec.items)
        assertEquals(listOf("red_bead", "yellow_bead", "black_bead", "white_bead"), needs)
    }

    @Test
    fun `every spec on main reaches complete`() {
        for (key in listOf("imp_catcher", "cabin_fever", "dream_mentor", "lunar_diplomacy")) {
            val spec = QuestSpecs.load(key)
            val path = SpecPlan.shortestPath(spec)
            assertTrue(path.isNotEmpty(), "$key: complete ${spec.complete} unreachable; reached ${SpecPlan.reachable(spec).sorted()}")
            assertEquals(spec.complete, path.last().second.to, key)
        }
    }

    @Test
    fun `an after gated on a var picks the option that sets it`() {
        // Lunar Diplomacy's symbols: "Rub away!" sets lunar_quest_symbolpres2=2, the var the after checks
        // (CI 48409402548: the menu opened with no option to pick).
        val spec = QuestSpecs.load("lunar_diplomacy")
        val edge = SpecPlan.shortestPath(spec).first { (from, e) -> from == 110 && e.to == 112 }.second
        assertEquals("Rub away!", (edge.trigger as SpecPlan.Trigger.Interact).option, "edge: $edge")
    }

    @Test
    fun `the five jinx symbols are five different locs`() {
        val spec = QuestSpecs.load("lunar_diplomacy")
        val edges = SpecPlan.edges(spec)
        val path = SpecPlan.distinctVarEdges(SpecPlan.shortestPath(spec, edges), edges, spec.complete)
        val symbols = path.filter { (from, _) -> from in 110..118 }.map { (_, e) -> (e.trigger as SpecPlan.Trigger.Interact).loc }
        assertEquals(5, symbols.distinct().size, "symbol locs: $symbols")
    }

    @Test
    fun `guards port the grader's guard_ok`() {
        assertTrue(SpecPlan.guardOk("state=1", 1, 5))
        assertTrue(!SpecPlan.guardOk("state=1", 2, 5))
        assertTrue(SpecPlan.guardOk("state in 2..complete", 5, 5))
        assertTrue(SpecPlan.guardOk("!complete", 4, 5))
        assertTrue(!SpecPlan.guardOk("not_started", 3, 5))
        assertTrue(SpecPlan.guardOk("carries_all:beads", 0, 5), "item guards are not state guards")
    }
}
