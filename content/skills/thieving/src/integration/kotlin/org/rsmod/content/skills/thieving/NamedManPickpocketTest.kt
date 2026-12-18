package org.rsmod.content.skills.thieving

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.THIEVING_NEVER_FAIL
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.features.setThievingSuccessTenths
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.map.CoordGrid

/**
 * thieving_extra.tsv "Man (named)": the named men the Wiki gives a man's pickpocket (level 1,
 * 8 xp, 3 coins; stun and damage of the Wiki "Man" page). Cuffs (Falador) succeeds; Hengel
 * (Rimmington) fails on a pinned roll and stuns. Without the table row neither npc has a handler.
 */
class NamedManPickpocketTest {
    @Test
    fun GameTestState.`cuffs pickpocket gives 8 xp and a citizen coin pouch`() =
        runGameTest(Thieving::class) {
            player.setFeature(Feature.AutoRepeatThieving, false)
            player.setThievingSuccessTenths(THIEVING_NEVER_FAIL)
            player.stats[stats.thieving] = 1
            // A normal Man's 3 coins come as the citizen coin pouch (3 coins when opened).
            val pouch = cacheTypes.objs.values.first { it.internalName == "pickpocket_coin_pouch_citizen" }
            player.clearInv()
            val xpBefore = player.statMap.getFineXP(stats.thieving)
            pickpocket(spawn("falador_doric_area_man1"))
            advanceUntil({ player.inv.any { it?.id == pouch.id } }, timeoutTicks = 8) { "no coin pouch from Cuffs" }
            val held = player.inv.filterNotNull().filter { it.id == pouch.id }.sumOf { it.count }
            assertTrue(held == 1) { "Cuffs gave $held coin pouches" }
            val coins = cacheTypes.objs.values.first { it.internalName == "coins" }
            assertTrue(player.inv.none { it?.id == coins.id }) { "Cuffs gave plain coins" }
            val gained = player.statMap.getFineXP(stats.thieving) - xpBefore
            assertTrue(gained == 80) { "Cuffs gave $gained tenths of xp, not 8 xp" }
        }

    @Test
    fun GameTestState.`a failed hengel pickpocket stuns`() =
        runGameTest(Thieving::class) {
            player.setFeature(Feature.AutoRepeatThieving, false)
            player.setThievingSuccessTenths(null)
            player.stats[stats.thieving] = 1
            // The success roll is the step's first roll: 0.99 fails the ~70% level-1 chance.
            random.isolatePins = true
            random.next = 99
            // The test player starts at 1 hp: give room for the 1-damage stun hit (as the boss tests do).
            player.setBaseLevel(stats.hitpoints, PLAYER_HP)
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            pickpocket(spawn("rimmington_hengel"))
            // advance() clears the capture client each tick: collect the messages tick by tick
            // (assertNoMessageSent's failure lists them; no rsprot import in this module).
            val seen = StringBuilder()
            repeat(STUN_CHECK_TICK) {
                seen.append(runCatching { assertNoMessageSent() }.exceptionOrNull()?.message ?: "").append('\n')
                advance()
            }
            seen.append(runCatching { assertNoMessageSent() }.exceptionOrNull()?.message ?: "")
            assertTrue(FAIL_MESSAGE in seen) { "no fail message; got $seen" }
            assertTrue(STUNNED in seen) { "no stun message; got $seen" }
            assertTrue(player.statMap.getFineXP(stats.thieving) == 0) { "a failed pick gave xp" }
            // Past the normal 2-tick pick: still held by the 8-tick stun.
            assertTrue(player.isDelayed) { "not stunned (delayed) at t$STUN_CHECK_TICK" }
            // Wiki "Man": 1 damage, landing with the stun and not after it.
            assertEquals(PLAYER_HP - MAN_DAMAGE, player.hitpoints, "the stun hit's damage")
        }

    private fun GameTestScope.spawn(name: String): Npc {
        val type = npcTypes.values.first { it.internalName == name }
        val start = CoordGrid(0, 50, 50, 20, 20)
        allocZoneCollision(start)
        player.teleport(start)
        return spawnNpc(start.translateX(1), type)
    }

    private fun GameTestScope.pickpocket(npc: Npc) {
        val op = npc.type.op.indexOfFirst { it?.lowercase()?.trim() == "pickpocket" } + 1
        assertTrue(op == 3) { "${npc.type.internalName}: pickpocket op slot $op" }
        player.opNpc3(npc)
    }

    private companion object {
        const val PLAYER_HP = 10
        const val MAN_DAMAGE = 1
        const val STUN_CHECK_TICK = 6
        const val FAIL_MESSAGE = "You fail to pick the hengel's pocket."
        const val STUNNED = "You have been stunned!"
    }
}
