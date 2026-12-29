package org.rsmod.content.skills.smithing.scripts

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.input.ResumePauseButtonInput
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Blast Furnace relog safety (relog() saves through the production pipelines and reloads): the
 * foreman's paid time, the coffer and the pot/dispenser contents survive a logout. The paid time
 * used to live in an in-memory map (lost on a server restart); it is now Perm varp 65979.
 */
class BlastFurnaceRelogTest {
    @Test
    fun GameTestState.`paid foreman time survives a relog`() =
        runGameTest(BlastFurnace::class) {
            val foreman = setUpForeman()
            player.setBaseLevel(stats.smithing, 1)
            player.setCurrentLevel(stats.smithing, 1)
            player.clearInv()
            player.inv[0] = InvObj(firstObjType { it.internalName == "coins" }, FEE)
            opNpcLabel(foreman, "Pay")
            // Pay asks first (Transcript:Blast Furnace Foreman): "Pay 2,500 coins to use the Blast Furnace?" Yes.
            advanceUntil({ player.activeCoroutine?.isAwaiting(ResumePauseButtonInput::class) == true }, timeoutTicks = 10)
            player.resumeActiveCoroutine(ResumePauseButtonInput(components.chatmenu_pbutton, 1))
            // Then his "Okay, you can use the furnace for ten minutes." line, clicked through.
            assertTrue(player.activeCoroutine?.isAwaiting(ResumePauseButtonInput::class) == true) { "no foreman line after Yes" }
            player.resumeActiveCoroutine(ResumePauseButtonInput(components.chat_left_pbutton, -1))
            advance(ticks = 1)
            val untilVarp = cacheTypes.varps.getValue(FOREMAN_UNTIL)
            val paid = player.vars[untilVarp]
            val coins = firstObjType { it.internalName == "coins" }
            assertEquals(0, player.inv.count(coins))
            assertTrue(paid > nowFeeSeconds()) { "Pay set no expiry: $paid (now ${nowFeeSeconds()})" }

            relog()
            advance(ticks = 1)
            assertEquals(paid, player.vars[untilVarp])
            assertTrue(player.vars[untilVarp] > nowFeeSeconds()) { "Paid time gone after relog" }
        }

    @Test
    fun GameTestState.`coffer and furnace contents survive a relog in the basement`() =
        runGameTest(BlastFurnace::class) {
            allocZoneCollision(BASEMENT)
            player.teleport(BASEMENT)
            advance(ticks = 1)
            val coffer = cacheTypes.varps.getValue(COFFER)
            val coal = cacheTypes.varps.getValue(COAL)
            val steelBars = cacheTypes.varps.getValue(STEEL_BARS)
            player.setVarp(coffer, 50_000)
            player.setVarp(coal, 27)
            player.setVarp(steelBars, 13)

            relog()
            assertEquals(50_000, player.vars[coffer])
            assertEquals(27, player.vars[coal])
            assertEquals(13, player.vars[steelBars])
            advance(ticks = 1)
            // Login sync re-mirrors the saved varps onto the cache varbits the HUD reads.
            val coalMirror = cacheTypes.varbits.values.first { it.internalName == "blast_furnace_coal" }
            assertEquals(27, player.vars[coalMirror])
        }

    private fun GameTestScope.setUpForeman(): Npc {
        val type = npcTypes.values.first { it.internalName == "blast_furnace_instructor" }
        allocZoneCollision(BASEMENT)
        val npc = spawnNpc(BASEMENT.translateX(2), type)
        player.teleport(BASEMENT)
        advance(ticks = 1)
        return npc
    }

    private fun GameTestScope.opNpcLabel(npc: Npc, label: String) {
        val op = npc.type.op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        assertTrue(op in 1..5) { "${npc.type.internalName}: no '$label' op" }
        when (op) {
            1 -> player.opNpc1(npc)
            2 -> player.opNpc2(npc)
            3 -> player.opNpc3(npc)
            4 -> player.opNpc4(npc)
            5 -> player.opNpc5(npc)
        }
    }

    private companion object {
        val BASEMENT = CoordGrid(1940, 4958, 0)
        const val FEE = 2500
        const val COFFER = 65541
        const val COAL = 65542
        const val STEEL_BARS = 65553
        const val FOREMAN_UNTIL = 65979
        const val FEE_EPOCH_SECONDS = 1_767_225_600L

        fun nowFeeSeconds(): Int = (System.currentTimeMillis() / 1000L - FEE_EPOCH_SECONDS).toInt()
    }
}
