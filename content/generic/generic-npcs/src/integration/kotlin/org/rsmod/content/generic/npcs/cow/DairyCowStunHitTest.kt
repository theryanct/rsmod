package org.rsmod.content.generic.npcs.cow

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.setThievingSuccessTenths
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.map.CoordGrid

/**
 * A failed cowbell steal (DairyCow: 15 Thieving, Cold War started) kicks for 1-2 and stuns for 4
 * ticks. The kick lands with the stun: a queued hit waited out the stun's own delay.
 */
class DairyCowStunHitTest {
    @Test
    fun GameTestState.`a failed cowbell steal kicks while still stunned`() =
        runGameTest(DairyCow::class) {
            val cow = findLocTypes { it.internalName == "fat_cow" }.first()
            // DairyCow binds Steal-cowbell as op2 of the dairy_cow content group.
            assertTrue(cow.op.getOrNull(1)?.lowercase() == "steal-cowbell") { "fat_cow ops: ${cow.op.toList()}" }
            val loc = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), cow)
            player.teleport(loc.coords.translateX(-1))
            val quest = cacheTypes.varbits.types.values.first { it.internalName == "peng_quest" }
            VarPlayerIntMapSetter.set(player, quest, 1)
            // No pin: a 0.99 pin under isolatePins never produced the fail message (must-fail
            // 49187824011), and a plain pin could go to the kick's 1-2 roll instead. The lowest
            // multiplier (0.1x: ~5% at level 15) makes the seeded roll fail.
            player.setThievingSuccessTenths(1)
            player.stats[stats.thieving] = COWBELL_LEVEL
            player.clearInv()
            player.setBaseLevel(stats.hitpoints, PLAYER_HP)
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            player.opLoc2(loc)
            // advance() clears captured messages before each tick: stop on the tick that sends it.
            // Every tick's messages are kept for the failure text (a success, a level or quest gate).
            val seen = StringBuilder()
            advanceUntil({ sent().also { seen.append(it).append('\n') }.contains(FAIL) }, timeoutTicks = FAIL_WINDOW) {
                "no fail message by t$FAIL_WINDOW; at ${player.coords} delayed=${player.isDelayed}; messages:\n$seen"
            }
            // advanceUntil checks before each advance: + 1 checks the fail tick and the next two
            // (the 4-tick stun ends after them).
            advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = HIT_WINDOW + 1) {
                "hp still ${player.hitpoints} $HIT_WINDOW ticks after the fail"
            }
            assertTrue(PLAYER_HP - player.hitpoints in 1..2) { "kick hit ${PLAYER_HP - player.hitpoints}" }
            assertTrue(player.isDelayed) { "no longer stunned when the kick landed" }
        }

    /** This tick's game messages (assertNoMessageSent's failure lists them; no rsprot in this module). */
    private fun GameTestScope.sent(): String = runCatching { assertNoMessageSent() }.exceptionOrNull()?.message ?: ""

    private companion object {
        /** DairyCow's COWBELL_LEVEL. */
        const val COWBELL_LEVEL = 15
        const val PLAYER_HP = 10
        const val FAIL_WINDOW = 16
        const val HIT_WINDOW = 2
        const val FAIL = "You fail to steal a cowbell."
    }
}
