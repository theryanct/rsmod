package org.rsmod.content.minigames.castlewars

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.events.CastleWarsBarrageEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.minigames.castlewars.CastleWarsScript.Companion.LOBBY
import org.rsmod.content.minigames.castlewars.CastleWarsScript.Companion.WIN_TICKETS
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Castle Wars, Fishing Trawler style (Ryan 2026-12-08): talking to Lanthus is a won game (tickets
 * and the Ardougne Elite Ice Barrage credit); a login inside the old arena lands in the lobby.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CastleWarsTest {
    @Test
    fun GameTestState.`talking to Lanthus pays a shut-out win and the barrage credit`() =
        runGameTest(CastleWarsScript::class, BarrageRecorder::class) {
            BarrageRecorder.seen.clear()
            allocZoneCollision(LOBBY)
            player.clearInv()
            player.teleport(LOBBY)
            val lanthus = spawnNpc(LOBBY.translate(1, 0), npcTypes.values.first { it.internalName == "castlewars_judge_model" })
            player.opNpc1(lanthus)
            advance(ticks = 3)
            assertEquals(WIN_TICKETS, player.inv.count(ticket()))
            assertEquals(1, BarrageRecorder.seen.size)
        }

    @Test
    fun GameTestState.`a login inside the old arena lands in the lobby without the cloak`() =
        runGameTest(CastleWarsScript::class) {
            allocZoneCollision(LOBBY)
            player.placeAt(ARENA_RESPAWN)
            player.worn[Wearpos.Back.slot] = InvObj(cloak())
            eventBus.publish(SessionStateEvent.Login(player))
            advance(ticks = 1)
            assertEquals(LOBBY, player.coords)
            assertNull(player.worn[Wearpos.Back.slot])
        }

    class BarrageRecorder : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<CastleWarsBarrageEvent> { seen += this }
        }

        companion object {
            val seen = ArrayList<CastleWarsBarrageEvent>()
        }
    }

    private fun GameTestScope.cloak(): UnpackedObjType = firstObjType {
        it.internalName == "castlewars_cloak_saradomin"
    }

    private fun GameTestScope.ticket(): UnpackedObjType = firstObjType {
        it.internalName == "castlewars_ticket"
    }

    private companion object {
        /** Saradomin's respawn room (the old game's spawn ladders' floor). */
        val ARENA_RESPAWN = CoordGrid(2427, 3076, 1)
    }
}
