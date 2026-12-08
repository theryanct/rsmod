package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.net.rsprot.handlers.ResumePauseButtonHandler
import org.rsmod.api.player.interact.HeldUInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/** Wiki "Scroll of Redirection" / "Pollnivneach teleport": redirect, break, Desert Medium bit 22. */
@Execution(ExecutionMode.SAME_THREAD)
class PohRedirectTest {
    class Deps
    @Inject
    constructor(
        val resume: ResumePauseButtonHandler,
        val heldU: HeldUInteractions,
        val diaries: AchievementDiaries,
    )

    @Test
    fun GameTestState.`a redirected pollnivneach tablet lands outside its house portal`() =
        runInjectedGameTest(Deps::class, null, PohRedirect::class) { deps ->
            allocZoneCollision(START)
            player.teleport(START)
            player.clearInv()
            player.setBaseLevel(stats.construction, 20)
            player.setCurrentLevel(stats.construction, 20)
            val scroll = obj("nzone_redirection")
            val house = obj("poh_tablet_teleporttohouse")
            val polly = obj("nzone_teletab_pollnivneach")
            player.inv[0] = InvObj(scroll)
            player.inv[1] = InvObj(house)
            player.withProtectedAccess { deps.heldU.interact(this, player.inv, scroll, 0, house, 1) }
            advance(ticks = 2)
            pick(deps, PohRedirect.TABLETS.indexOf(PohRedirect.POLLNIVNEACH))
            advanceUntil({ player.inv.count(polly) == 1 }, timeoutTicks = 5) { "no tablet: ${player.inv.toList()}" }
            assertEquals(0, player.inv.count(scroll))
            assertEquals(0, player.inv.count(house))

            val slot = player.inv.indexOfFirst { it?.id == polly.id }
            val op = polly.iop.indexOfFirst { it.equals("Break", ignoreCase = true) } + 1
            assertTrue(op in 1..5) { "no Break op: ${polly.iop.toList()}" }
            player.withProtectedAccess {
                when (op) {
                    1 -> opHeld1(slot)
                    2 -> opHeld2(slot)
                    3 -> opHeld3(slot)
                    4 -> opHeld4(slot)
                    else -> opHeld5(slot)
                }
            }
            advanceUntil({ player.coords == PohRedirect.POLLNIVNEACH.dest }, timeoutTicks = 10) { "at ${player.coords}" }
            assertEquals(0, player.inv.count(polly))
            assertTrue(deps.diaries.isDone(player, DiaryTask.DesertPollnivneachTablet)) { "diary not credited" }
        }

    @Test
    fun GameTestState.`pollnivneach needs construction 20`() =
        runInjectedGameTest(Deps::class, null, PohRedirect::class) { deps ->
            allocZoneCollision(START)
            player.teleport(START)
            player.clearInv()
            player.setBaseLevel(stats.construction, 19)
            player.setCurrentLevel(stats.construction, 19)
            val scroll = obj("nzone_redirection")
            val house = obj("poh_tablet_teleporttohouse")
            player.inv[0] = InvObj(scroll)
            player.inv[1] = InvObj(house)
            player.withProtectedAccess { deps.heldU.interact(this, player.inv, scroll, 0, house, 1) }
            advance(ticks = 2)
            pick(deps, PohRedirect.TABLETS.indexOf(PohRedirect.POLLNIVNEACH))
            advance(ticks = 3)
            assertEquals(1, player.inv.count(scroll))
            assertEquals(1, player.inv.count(house))
        }

    private fun GameTestScope.pick(deps: Deps, index: Int) {
        val list = components.menu_list
        client.queue(deps.resume, ResumePauseButton(CombinedId(list.interfaceId, list.component), index))
    }

    private fun GameTestScope.obj(name: String) = firstObjType { it.internalName == name }

    private companion object {
        val START = CoordGrid(0, 50, 50, 10, 10)
    }
}
