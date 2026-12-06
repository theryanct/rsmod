package org.rsmod.content.skills.thieving

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.interfaces.logout.tab.LogoutTabComponent
import org.rsmod.content.interfaces.logout.tab.LogoutTabScript
import org.rsmod.content.other.levelup.LevelUpScript
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.stat.PlayerSkillXPTable
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * Ryan 2026-11-30 22:45: auto-repeat thieving could not be stopped. Each steal re-queues the next
 * one at the end of its delay; his walk clicks (ignored while delayed) and logout clicks (they
 * cleared the weak queue mid-delay, then the steal re-queued) never stopped it, and logout was
 * refused until his coin pouches capped. Through the real handlers (MoveGameClick, the logout
 * button), a click during the delay must stop the loop after the current steal, and the player
 * must be able to log out, also when a level-up box opened mid-loop.
 */
class ThievingAutoRepeatStopTest {
    @Test
    fun GameTestState.`a walk click during the steal delay stops auto-repeat`() =
        runGameTest(Thieving::class) {
            val stall = startLoop()
            advanceUntil({ player.isDelayed }, timeoutTicks = 8) { "never delayed mid-steal; ${state()}" }
            player.moveGameClick(player.coords.translateX(-1))
            assertLoopStops(stall)
        }

    @Test
    fun GameTestState.`a logout click during the steal delay stops auto-repeat and logs out`() =
        runGameTest(Thieving::class, LogoutTabScript::class) {
            val stall = startLoop()
            advanceUntil({ player.isDelayed }, timeoutTicks = 8) { "never delayed mid-steal; ${state()}" }
            // Mid-delay the logout itself is refused (as in OSRS), but it stops the loop...
            player.ifButton(LogoutTabComponent.logout)
            assertLoopStops(stall)
            // ...so the next click logs out.
            player.ifButton(LogoutTabComponent.logout)
            advance(ticks = 2)
            assertTrue(player.manualLogout) { "second logout click refused; ${state()}" }
        }

    @Test
    fun GameTestState.`a level-up box mid-loop does not trap the player`() =
        runGameTest(Thieving::class, LogoutTabScript::class, LevelUpScript::class) {
            val stall = setUp()
            // One steal short of level 40: the first steal opens the level-up box.
            player.statMap.setBaseLevel(stats.thieving, 39.toByte())
            player.statMap.setCurrentLevel(stats.thieving, 39.toByte())
            player.statMap.setFineXP(stats.thieving, PlayerSkillXPTable.getFineXPFromLevel(40) - 1)
            opStall(stall)
            advanceUntil({ player.ui.modals.isNotEmpty() }, timeoutTicks = 10) {
                "no level-up box after the first steal; ${state()}"
            }
            player.ifButton(LogoutTabComponent.logout)
            assertLoopStops(stall)
            player.ifButton(LogoutTabComponent.logout)
            advance(ticks = 2)
            assertTrue(player.manualLogout) { "could not log out after the level-up; ${state()}" }
        }

    private class Stall(val loc: BoundLocInfo, val op: Int)

    private fun GameTestScope.banana(): UnpackedObjType = firstObjType { it.internalName == "banana" }

    private fun GameTestScope.bananas(): Int =
        player.inv.count(banana()) + player.inv.count(objTypes.cert(banana()))

    private fun GameTestScope.setUp(): Stall {
        player.setFeature(Feature.AutoRepeatThieving, true)
        player.setFeature(Feature.NotedGathering, true)
        val type = findLocTypes { it.internalName == "mm_stall_food" }.first()
        val op =
            type.op.indexOfFirst { it?.lowercase()?.replace('-', ' ')?.trim() == "steal from" } + 1
        assertTrue(op in 1..5) { "mm_stall_food: steal op slot $op" }
        val loc = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), type)
        player.teleport(loc.coords.translateX(-1))
        player.clearInv()
        player.stats[stats.thieving] = 99
        return Stall(loc, op)
    }

    private fun GameTestScope.opStall(stall: Stall) {
        when (stall.op) {
            1 -> player.opLoc1(stall.loc)
            2 -> player.opLoc2(stall.loc)
            3 -> player.opLoc3(stall.loc)
            4 -> player.opLoc4(stall.loc)
            else -> player.opLoc5(stall.loc)
        }
    }

    /** Starts stealing and waits until auto-repeat has stolen at least twice without clicks. */
    private fun GameTestScope.startLoop(): Stall {
        val stall = setUp()
        opStall(stall)
        advanceUntil({ bananas() >= 2 }, timeoutTicks = 40) {
            "auto-repeat never repeated: ${bananas()} bananas; ${state()}"
        }
        return stall
    }

    private fun GameTestScope.assertLoopStops(stall: Stall) {
        // The steal in progress may finish; nothing after it.
        advance(ticks = 4)
        val settled = bananas()
        advance(ticks = 20)
        assertTrue(settled == bananas()) {
            "stealing kept repeating after the click ($settled -> ${bananas()}, stall=${stall.loc.coords}); ${state()}"
        }
        assertTrue(player.weakQueueList.isEmpty) { "a repeat is still queued; ${state()}" }
        assertTrue(!player.isAccessProtected) { "still busy (can't log out); ${state()}" }
    }

    private fun GameTestScope.state(): String =
        "delayed=${player.isDelayed} modals=${player.ui.modals.values} " +
            "suspended=${player.activeCoroutine?.isSuspended} weakQueued=${player.weakQueueList.isNotEmpty} " +
            "interrupts=${player.inputInterrupts}"
}
