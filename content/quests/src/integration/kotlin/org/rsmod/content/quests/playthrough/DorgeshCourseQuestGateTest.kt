package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.agility.dorgesh.DorgeshCourse
import org.rsmod.map.CoordGrid

/**
 * Quest unlock gate on the Dorgesh-Kaan agility course (Death to the Dorgeshuun; Ryan 12-08: every
 * quest unlock is locked until the quest is done; unlock_probes.py listed it as never refused in a
 * test). The first pylon grapple: before DttD refused and the player stays; after it crosses.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DorgeshCourseQuestGateTest {
    @Test
    fun GameTestState.`the dorgesh-kaan course needs death to the dorgeshuun`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, DorgeshCourse::class) {
                setLevel("agility", 70)
                setLevel("strength", 70)
                setLevel("ranged", 70)
                give("crossbow")
                give("xbows_grapple_tip_bolt_mithril_rope")
                wear("crossbow")
                wear("xbows_grapple_tip_bolt_mithril_rope")
                setVarbit("dttd_main", DTTD_COMPLETE - 1)
                standAt(PYLON_FROM, teleport = true)
                locOp("dorgesh_pylon_grapple_base", "Grapple", near = PYLON, radius = 6, from = PYLON_FROM)
                expectMessage("You need to complete Death to the Dorgeshuun to use this course.")
                idle(10)
                expectNear(PYLON_FROM, radius = 1)

                setVarbit("dttd_main", DTTD_COMPLETE)
                locOp("dorgesh_pylon_grapple_base", "Grapple", near = PYLON, radius = 6, from = PYLON_FROM)
                idle(10)
                expectNear(PYLON_TO, radius = 1)
            }
        )

    private companion object {
        /** DorgeshCourse's DTTD_COMPLETE (dttd_main). */
        const val DTTD_COMPLETE = 13
        /** DorgeshCourse.PYLONS[0] (as DiaryGapsFremLumTest 37). */
        val PYLON_FROM = CoordGrid(2718, 5242, 3)
        val PYLON_TO = CoordGrid(2709, 5238, 3)
        val PYLON = CoordGrid(2710, 5241, 3)
    }
}
