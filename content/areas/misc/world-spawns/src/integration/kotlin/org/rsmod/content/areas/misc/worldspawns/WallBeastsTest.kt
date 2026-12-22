package org.rsmod.content.areas.misc.worldspawns

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.freeze.isStunned
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid

/**
 * Wall beasts (Wiki): the hole grabs a player who stops in front of it without a spiny helmet;
 * with one, "Your helmet repels the wall beast!" and it becomes the wall beast (backlog: the world
 * spawned the combat form, which just attacked anyone).
 */
@Execution(ExecutionMode.SAME_THREAD)
class WallBeastsTest {
    @Test
    fun GameTestState.`no helmet - the hole grabs and stays a hole`() =
        runGameTest(WallBeasts::class) {
            val hole = spawnNpc(HOLE, npcTypes.values.first { it.internalName == "swamp_wallbeast" })
            // Base too: the grab hit now lands at once, and a headbar over a base of 1 overflows.
            player.setBaseLevel(stats.hitpoints, PLAYER_HP)
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            player.placeAt(HOLE.translate(1, 0))
            // advance() clears captured messages before each tick: stop on the tick that sends it.
            advanceUntil({ "A giant hand appears and grabs your head." in client.mapOf<MessageGame, String> { it.message } }, timeoutTicks = 4)
            assertEquals("swamp_wallbeast", hole.visType.internalName, "the hole emerged without a helmet")
        }

    @Test
    fun GameTestState.`the grab's damage lands during the stun, not after it`() =
        runGameTest(WallBeasts::class) {
            spawnNpc(HOLE, npcTypes.values.first { it.internalName == "swamp_wallbeast" })
            player.setBaseLevel(stats.hitpoints, PLAYER_HP)
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            player.placeAt(HOLE.translate(1, 0))
            advanceUntil({ "A giant hand appears and grabs your head." in client.mapOf<MessageGame, String> { it.message } }, timeoutTicks = 4)
            // A queued hit waited out the 3-tick stun delay; check the grab tick and the next one.
            advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = 2) {
                "hp still ${player.hitpoints} a tick after the grab"
            }
            assertTrue(PLAYER_HP - player.hitpoints in 1..GRAB_MAX_HIT) { "grab hit ${PLAYER_HP - player.hitpoints}" }
            assertTrue(player.isDelayed) { "no longer stunned when the hit landed" }
        }

    /**
     * rsmod-backlog#1399. Wiki (Wall beast): the player is "grabbed and hurt without a chance to
     * retaliate": the grab marks the stun (Player.stun, what Auto Retaliate reads) for its 3 ticks
     * (Authored, WallBeasts.STUN_TICKS), not only the script's delay.
     */
    @Test
    fun GameTestState.`the grab marks the player stunned`() =
        runGameTest(WallBeasts::class) {
            spawnNpc(HOLE, npcTypes.values.first { it.internalName == "swamp_wallbeast" })
            player.setBaseLevel(stats.hitpoints, PLAYER_HP)
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            player.placeAt(HOLE.translate(1, 0))
            advanceUntil({ "A giant hand appears and grabs your head." in client.mapOf<MessageGame, String> { it.message } }, timeoutTicks = 4)
            assertTrue(player.isStunned()) { "the grab did not mark the stun (Player.stun)" }
            advance(ticks = STUN_TICKS)
            assertTrue(!player.isStunned()) { "still stunned $STUN_TICKS ticks after the grab" }
        }

    @Test
    fun GameTestState.`spiny helmet - repelled, the wall beast emerges`() =
        runGameTest(WallBeasts::class) {
            val hole = spawnNpc(HOLE, npcTypes.values.first { it.internalName == "swamp_wallbeast" })
            val helmet = objTypes.values.first { it.internalName == "wallbeast_spike_helmet" }
            player.worn[Wearpos.Hat.slot] = InvObj(helmet, 1)
            player.setBaseLevel(stats.hitpoints, PLAYER_HP)
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            player.placeAt(HOLE.translate(1, 0))
            // advance() clears captured messages before each tick: stop on the tick that sends it.
            advanceUntil({ "Your helmet repels the wall beast!" in client.mapOf<MessageGame, String> { it.message } }, timeoutTicks = 4)
            assertEquals("swamp_wallbeast_combat", hole.visType.internalName, "no wall beast")
        }

    private companion object {
        val HOLE = CoordGrid(0, 49, 149, 25, 11)
        const val PLAYER_HP = 99
        /** WallBeasts.GRAB_MAX_HIT (Wiki max hit 18). */
        const val GRAB_MAX_HIT = 18
        /** WallBeasts.STUN_TICKS (Authored). */
        const val STUN_TICKS = 3
    }
}
