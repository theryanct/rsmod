package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.agility.WildernessDitch
import org.rsmod.map.CoordGrid

/**
 * The Wilderness ditch warning screen. The rev 243 client answers "Yes" with resume_pausebutton on
 * `wilderness_warningscreen:universe` (live log 12-06 23:03: interfaceId=475 componentId=1), not an
 * If3Button, so the test sends that real packet through ResumePauseButtonHandler.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WildernessDitchWarningTest {
    private fun GameTestState.ditch(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(playthrough(COOKS_ASSISTANT, CooksAssistant::class, WildernessDitch::class, block = block))

    private fun PlaythroughBuilder.expectWarningOpen(open: Boolean) {
        server("warning screen open == $open") { p ->
            val warning = PlaythroughNames.component("wilderness_warningscreen:universe") ushr 16
            assertEquals(open, p.ui.modals.backing.containsValue(warning), "modals=${p.ui.modals.backing}")
        }
    }

    @Test
    fun GameTestState.`yes on the warning screen (resume_pausebutton) jumps the ditch and remembers it`() = ditch {
        standAt(SOUTH, teleport = true)
        locOp("ditch_wilderness_cover", "Cross", near = DITCH, radius = 1, settle = false)
        expectWarningOpen(true)
        expectNear(SOUTH, radius = 0)
        pauseButton("wilderness_warningscreen:universe", 1)
        idle(4)
        expectWarningOpen(false)
        expectNear(NORTH, radius = 0)
        // Back south and north again: no second warning (wilderness_ditch_warned remembered).
        var before = ""
        server("state before the return jump") { p ->
            before = "at=${p.coords} delayed=${p.isDelayed} modals=${p.ui.modals.backing} active=${p.activeCoroutine}"
        }
        locOp("ditch_wilderness_cover", "Cross", near = DITCH, radius = 1)
        idle(6)
        server("the return jump lands south") { p ->
            check(p.coords == SOUTH) {
                "return jump: at=${p.coords} delayed=${p.isDelayed} modals=${p.ui.modals.backing}; before: $before"
            }
        }
        expectNear(SOUTH, radius = 0)
        locOp("ditch_wilderness_cover", "Cross", near = DITCH, radius = 1)
        idle(4)
        expectWarningOpen(false)
        expectNear(NORTH, radius = 0)
    }

    @Test
    fun GameTestState.`the warning's other sub (live sub 0) also crosses`() = ditch {
        standAt(SOUTH, teleport = true)
        locOp("ditch_wilderness_cover", "Cross", near = DITCH, radius = 1, settle = false)
        expectWarningOpen(true)
        pauseButton("wilderness_warningscreen:universe", 0)
        idle(4)
        expectNear(NORTH, radius = 0)
    }

    // Diagnostics for the return jump (CI 47756622728: from NORTH, the op moved nobody).
    @Test
    fun GameTestState.`already warned, a jump from the north lands south`() = ditch {
        setVarp("wilderness_ditch_warned", 1)
        standAt(NORTH, teleport = true)
        locOp("ditch_wilderness_cover", "Cross", near = DITCH, radius = 1)
        idle(4)
        expectNear(SOUTH, radius = 0)
    }

    @Test
    fun GameTestState.`already warned, north then back south`() = ditch {
        setVarp("wilderness_ditch_warned", 1)
        standAt(SOUTH, teleport = true)
        locOp("ditch_wilderness_cover", "Cross", near = DITCH, radius = 1)
        idle(4)
        expectWarningOpen(false)
        expectNear(NORTH, radius = 0)
        locOp("ditch_wilderness_cover", "Cross", near = DITCH, radius = 1)
        idle(4)
        expectNear(SOUTH, radius = 0)
    }

    private companion object {
        /** Ryan's tile from the 12-06 report (0_48_55_30_0), south of the Edgeville ditch. */
        val SOUTH = CoordGrid(3102, 3520, 0)
        val DITCH = CoordGrid(3102, 3521, 0)
        val NORTH = CoordGrid(3102, 3523, 0)
    }
}
