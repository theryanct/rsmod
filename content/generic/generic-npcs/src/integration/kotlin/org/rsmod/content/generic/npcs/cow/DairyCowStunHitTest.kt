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
            val origin = CoordGrid(0, 50, 50, 34, 31)
            allocZoneCollision(origin)
            val loc = placeMapLoc(origin, cow)
            val quest = cacheTypes.varbits.types.values.first { it.internalName == "peng_quest" }
            VarPlayerIntMapSetter.set(player, quest, 1)
            player.setThievingSuccessTenths(null)
            player.stats[stats.thieving] = COWBELL_LEVEL
            player.clearInv()
            player.setBaseLevel(stats.hitpoints, PLAYER_HP)
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            // The steal roll is the step's first roll: 0.99 fails the ~53% level-15 chance. A
            // refused reach rolls nothing, so the pin waits for the side that reaches.
            random.isolatePins = true
            random.next = 99
            // The cow is a loc (no wander). Its approach side isn't known here (from the west:
            // "I can't reach that!"), so try the middle of each side until one reaches.
            val sides =
                listOf(
                    loc.coords.translate(-1, 0),
                    loc.coords.translate(loc.width, 0),
                    loc.coords.translate(0, -1),
                    loc.coords.translate(0, loc.length),
                )
            val seen = StringBuilder()
            var failed = false
            for (tile in sides) {
                player.teleport(tile)
                player.opLoc2(loc)
                var refused = false
                // advance() clears captured messages before each tick: stop on the tick that sends it.
                for (tick in 0 until FAIL_WINDOW) {
                    advance()
                    val text = sent()
                    seen.append(tile).append(": ").append(text).append('\n')
                    if (FAIL in text) failed = true
                    if (CANT_REACH in text) refused = true
                    if (failed || refused) break
                }
                if (failed || !refused) break
            }
            assertTrue(failed) { "no fail message; at ${player.coords} delayed=${player.isDelayed}; messages:\n$seen" }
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
        const val CANT_REACH = "I can't reach that!"
    }
}
