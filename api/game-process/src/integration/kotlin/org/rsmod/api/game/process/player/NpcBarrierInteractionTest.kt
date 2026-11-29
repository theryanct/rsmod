package org.rsmod.api.game.process.player

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.rsmod.api.config.constants
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.factory.npcTypeFactory
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NpcBarrierRules
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Npcs behind a counter (NpcBarrierRules): every op runs its normal op handler from the barrier
 * range with line of sight, not just the one that had an ap (Ryan, live: the Varrock Sawmill
 * operator's Trade said "I can't reach that!" while Buy-plank worked across the hut counter).
 *
 * The clerk stands at [CLERK] boxed in by locs (blockwalk, not blockrange) on three sides and a
 * plain (non-projectile) wall on the south, the counter; the player stands just south of it.
 */
class NpcBarrierInteractionTest {
    @Test
    fun GameTestState.`every op runs across a flagged counter`() {
        val flags = collision
        runGameTest(BarrierTestScript::class) {
            buildCounter(flags)
            val npc = spawnNpc(CLERK, clerk)
            NpcBarrierRules.interactAcross(clerk.id, 2)
            try {
                for ((index, label) in LABELS.withIndex()) {
                    player.teleport(STAND)
                    clickOp(npc, index + 1)
                    val seen = advanceCollecting(ticks = 3)
                    assertTrue("clerk: $label" in seen)
                    assertFalse(constants.dm_reach in seen)
                    assertEquals(STAND, player.coords)
                }
            } finally {
                NpcBarrierRules.remove(clerk.id)
            }
        }
    }

    @Test
    fun GameTestState.`an unflagged npc behind the counter can't be reached`() {
        val flags = collision
        runGameTest(BarrierTestScript::class) {
            buildCounter(flags)
            val npc = spawnNpc(CLERK, clerk)
            player.teleport(STAND)
            player.opNpc2(npc)
            val seen = advanceCollecting(ticks = 5)
            assertFalse("clerk: Trade" in seen)
            assertTrue(constants.dm_reach in seen)
        }
    }

    @Test
    fun GameTestState.`a flagged npc out of line of sight is not reached`() {
        val flags = collision
        runGameTest(BarrierTestScript::class) {
            buildCounter(flags)
            // A projectile-blocking wall instead of the plain counter: no line of sight.
            flags.add(STAND.x, STAND.z, STAND.level, CollisionFlag.WALL_NORTH_PROJ_BLOCKER)
            flags.add(CLERK.x, CLERK.z, CLERK.level, CollisionFlag.WALL_SOUTH_PROJ_BLOCKER)
            val npc = spawnNpc(CLERK, clerk)
            NpcBarrierRules.interactAcross(clerk.id, 2)
            try {
                player.teleport(STAND)
                player.opNpc2(npc)
                val seen = advanceCollecting(ticks = 5)
                assertFalse("clerk: Trade" in seen)
                assertTrue(constants.dm_reach in seen)
            } finally {
                NpcBarrierRules.remove(clerk.id)
            }
        }
    }

    /** The game messages of the next [ticks] ticks (the capture client keeps one tick's). */
    private fun GameTestScope.advanceCollecting(ticks: Int): List<String> {
        val seen = ArrayList<String>()
        repeat(ticks) {
            advance()
            seen += client.filterIsInstance<MessageGame>().map { it.message }
        }
        return seen
    }

    private fun GameTestScope.buildCounter(flags: CollisionFlagMap) {
        allocZoneCollision(CLERK)
        allocZoneCollision(STAND)
        // The counter: a plain wall between the stand tile and the clerk (blocks walking only).
        flags.add(STAND.x, STAND.z, STAND.level, CollisionFlag.WALL_NORTH)
        flags.add(CLERK.x, CLERK.z, CLERK.level, CollisionFlag.WALL_SOUTH)
        // The rest of the hut: locs that block walking but not sight.
        for ((dx, dz) in listOf(-1 to 0, 1 to 0, 0 to 1, -1 to 1, 1 to 1, -1 to -1, 1 to -1)) {
            flags.add(CLERK.x + dx, CLERK.z + dz, CLERK.level, CollisionFlag.LOC)
        }
    }

    private fun GameTestScope.clickOp(npc: Npc, slot: Int) {
        when (slot) {
            1 -> player.opNpc1(npc)
            2 -> player.opNpc2(npc)
            3 -> player.opNpc3(npc)
        }
    }

    private class BarrierTestScript : PluginScript() {
        override fun ScriptContext.startup() {
            onOpNpc1(clerk) { mes("clerk: ${LABELS[0]}") }
            onOpNpc2(clerk) { mes("clerk: ${LABELS[1]}") }
            onOpNpc3(clerk) { mes("clerk: ${LABELS[2]}") }
        }
    }

    private companion object {
        val LABELS = listOf("Talk-to", "Trade", "Buy-plank")

        /** Factory id 0 like the other test npcs; each test removes its rule again. */
        val clerk =
            npcTypeFactory.create {
                name = "Clerk"
                op[0] = LABELS[0]
                op[1] = LABELS[1]
                op[2] = LABELS[2]
                size = 1
                wanderRange = 0
            }

        val CLERK = CoordGrid(0, 50, 50, 20, 20)
        val STAND = CLERK.translateZ(-1)
    }
}
