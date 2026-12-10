package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.QuestDropItems
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.map.CoordGrid

/**
 * NotedDrops vs quest items (manager 12-09, "that blocks play"): with Ryan's NotedDrops on (the
 * default), imps dropped NOTED beads (CI 48401648481: cert_black_bead), which Imp Catcher's hand-in
 * never counts. Quest drop items ([org.rsmod.api.death.QuestDropItems], registered from the spec's
 * [item_sources]) now drop unnoted: killForDrop only takes the bead itself, never its note.
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestDropNotedTest {
    @Test
    fun GameTestState.`imps drop unnoted beads with noted drops on`() =
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class) {
                server("noted drops on") { it.setFeature(Feature.NotedDrops, true) }
                for (bead in BEADS) killForDrop("imp", bead, at = IMP_SPAWN)
                for (bead in BEADS) expectCarrying(bead)
                for (bead in BEADS) expectNotCarrying("cert_$bead")
            }
        )

    /** The startup table (quest_drop_items.tsv) loads in main: exempt rows in, `noted` rows out. */
    @Test
    fun `quest drop table loads its exempt rows only`() {
        val names = QuestDropItems.names
        for (n in BEADS + listOf("grim_turnip", "potlid")) assertTrue(n in names, "$n not exempt: $names")
        assertFalse("arctic_pine_log" in names)
        assertFalse("death_talisman" in names)
        assertFalse("cadavaberries" in names)
    }

    private companion object {
        val BEADS = listOf("red_bead", "yellow_bead", "black_bead", "white_bead")
        /** The imp spawn south of Draynor Manor (world-spawns npcs.toml), as imp_catcher.toml's [item_sources]. */
        val IMP_SPAWN = CoordGrid(3073, 3250, 0)
    }
}
