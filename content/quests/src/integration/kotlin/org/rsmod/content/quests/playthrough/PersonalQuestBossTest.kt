package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.treegnomevillage.TreeGnomeVillage
import org.rsmod.content.quests.treegnomevillage.TreeGnomeVillage.Companion.TREE_GNOME_VILLAGE
import org.rsmod.map.CoordGrid

/**
 * The quest bosses who are there for one player, each in a real fight in his own place ([PersonalBossFight]). How hard and how
 * often they hit is in [PlainQuestBossBaselineTest].
 */
@Execution(ExecutionMode.SAME_THREAD)
class PersonalQuestBossTest {
    /** While he fights, the warlord to talk to is hidden from the player (`khazard_warlord_fighting`), and he has to come back. */
    @Test
    fun GameTestState.`the khazard warlord`() {
        val at = CoordGrid(2457, 3302, 0)
        PersonalBossFight(
            TREE_GNOME_VILLAGE, listOf(TreeGnomeVillage::class), "khazard_warlord_combat", full = 170, at, xs = 2432..2495, zs = 3264..3327,
            ready = { forceState(TreeGnomeVillage.ORB_RETURNED) },
            meet = {
                talk("khazard_warlord", at = at)
                expectVarbit("khazard_warlord_fighting", 1)
            },
            gone = {
                expectVarbit("khazard_warlord_fighting", 0)
                expectState(TreeGnomeVillage.ORB_RETURNED)
            },
            won = {
                expectVarbit("khazard_warlord_fighting", 0)
                expectState(TreeGnomeVillage.ORBS_FOUND)
                pickUp("orbs_of_protection", near = at)
                expectCarrying("orbs_of_protection")
            },
        ).play(this)
    }
}
