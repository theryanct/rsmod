package org.rsmod.content.skills.thieving

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.features.setThievingSuccessTenths
import org.rsmod.api.player.freeze.isStunned
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.map.CoordGrid

/**
 * A failed pickpocket's damage lands with the stun (thieving.tsv "Man": 8-tick stun, 1 damage).
 * Before the fix the hit was queued and then held by the stun's own delay, so it landed only when
 * the stun ended (the diag: hp still 10 at t10 after a t3 fail). The hit still goes through the
 * standard hit processing: Wiki "Redemption" fires on "any hits".
 */
class PickpocketStunHitTest {
    @Test
    fun GameTestState.`a failed man pickpocket hits for 1 while still stunned`() =
        runGameTest(Thieving::class) {
            // The test player starts at 1 hp: give room for the 1-damage stun hit.
            player.setBaseLevel(stats.hitpoints, PLAYER_HP)
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            failPickpocket()
            // Within 2 ticks of the fail, not after the 8-tick stun.
            // advanceUntil checks before each advance: + 1 checks the fail tick and the next two.
            advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = HIT_WINDOW + 1) {
                "hp still ${player.hitpoints} $HIT_WINDOW ticks after the fail"
            }
            assertEquals(PLAYER_HP - MAN_DAMAGE, player.hitpoints, "the stun hit's damage")
            assertTrue(player.isDelayed) { "no longer stunned when the hit landed" }
        }

    /**
     * Wiki "Redemption" (as StandardPlayerHitProcessorTest): a hit leaving the player under 10% of
     * Hitpoints drains prayer to zero and heals floor(base Prayer / 4). 99 Hitpoints, 49 Prayer: the
     * 1-damage stun hit takes 10 to 9 (under 9.9), healed by 12 to 21. A damage-only hit skips it.
     */
    @Test
    fun GameTestState.`the stun hit still triggers redemption`() =
        runGameTest(Thieving::class) {
            player.setBaseLevel(stats.hitpoints, REDEMPTION_BASE_HP)
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            player.setBaseLevel(stats.prayer, PRAYER)
            player.setCurrentLevel(stats.prayer, PRAYER)
            VarPlayerIntMapSetter.set(player, varbits.redemption, 1)
            failPickpocket()
            advanceUntil({ player.hitpoints != PLAYER_HP }, timeoutTicks = HIT_WINDOW + 1) {
                "hp still ${player.hitpoints} $HIT_WINDOW ticks after the fail"
            }
            assertEquals(PLAYER_HP - MAN_DAMAGE + PRAYER / 4, player.hitpoints, "redemption's heal")
            assertEquals(0, player.prayerLvl, "redemption's prayer drain")
            assertTrue(player.isDelayed) { "no longer stunned when the hit landed" }
        }

    /**
     * rsmod-backlog#1399. Wiki "Stun (status)": a failed pickpocket stuns the player, and stuns
     * "disable a player's ability to perform several game actions such as attacking and moving". The
     * stun is marked (Player.stun, what Auto Retaliate reads) for the row's stun time, not only held
     * by the script's delay.
     */
    @Test
    fun GameTestState.`a failed pickpocket marks the player stunned for the stun time`() =
        runGameTest(Thieving::class) {
            player.setBaseLevel(stats.hitpoints, PLAYER_HP)
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            failPickpocket()
            assertTrue(player.isStunned()) { "a failed pickpocket did not mark the stun (Player.stun)" }
            val left = player.stunnedUntil - player.currentMapClock
            assertTrue(left in MAN_STUN_TICKS - 1..MAN_STUN_TICKS) { "stun ticks left $left, want about $MAN_STUN_TICKS" }
            advance(ticks = MAN_STUN_TICKS)
            assertTrue(!player.isStunned()) { "still stunned $MAN_STUN_TICKS ticks after the fail" }
        }

    /** Pickpockets a level-1 man on a pinned failing roll; returns on the tick of the fail message. */
    private fun GameTestScope.failPickpocket() {
        player.setFeature(Feature.AutoRepeatThieving, false)
        player.setThievingSuccessTenths(null)
        player.stats[stats.thieving] = 1
        // The success roll is the step's first roll: 0.99 fails the ~70% level-1 chance.
        random.isolatePins = true
        random.next = 99
        val type = npcTypes.values.first { it.internalName == MAN }
        val start = CoordGrid(0, 50, 50, 20, 20)
        allocZoneCollision(start)
        player.teleport(start)
        val npc = spawnNpc(start.translateX(1), type)
        val op = type.op.indexOfFirst { it?.lowercase()?.trim() == "pickpocket" } + 1
        assertTrue(op in 1..5) { "$MAN: pickpocket op slot $op" }
        when (op) {
            1 -> player.opNpc1(npc)
            2 -> player.opNpc2(npc)
            3 -> player.opNpc3(npc)
            4 -> player.opNpc4(npc)
            else -> player.opNpc5(npc)
        }
        // advance() clears captured messages before each tick: stop on the tick that sends it.
        advanceUntil({ FAIL in sent() }, timeoutTicks = FAIL_WINDOW) { "no fail message" }
        assertTrue(STUNNED in sent()) { "no stun message; got ${sent()}" }
    }

    /** This tick's game messages (assertNoMessageSent's failure lists them; no rsprot in this module). */
    private fun GameTestScope.sent(): String = runCatching { assertNoMessageSent() }.exceptionOrNull()?.message ?: ""

    private companion object {
        /** Bound by display name to the level-1 "Man" rows (both: 8-tick stun, 1 damage). */
        const val MAN = "man"
        const val PLAYER_HP = 10
        const val REDEMPTION_BASE_HP = 99
        const val PRAYER = 49
        /** thieving.tsv "Man" damage (Wiki "Man": 1). */
        const val MAN_DAMAGE = 1
        /** thieving.tsv "Man" stun (Wiki "Man": 4.8s = 8 ticks). */
        const val MAN_STUN_TICKS = 8
        const val FAIL_WINDOW = 6
        const val HIT_WINDOW = 2
        const val FAIL = "You fail to pick the"
        const val STUNNED = "You have been stunned!"
    }
}
