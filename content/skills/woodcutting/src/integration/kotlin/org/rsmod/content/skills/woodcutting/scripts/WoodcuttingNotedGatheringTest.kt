package org.rsmod.content.skills.woodcutting.scripts

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.content
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.righthand
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting.Companion.treeLevelReq
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting.Companion.treeLogs
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/** Smoke test: cut logs are noted with "Noted gathering" on and unnoted with it off. */
class WoodcuttingNotedGatheringTest {
    @Test
    fun GameTestState.`logs are noted with noted gathering on`() =
        runGameTest(Woodcutting::class) { cutOnce(on = true) }

    @Test
    fun GameTestState.`logs are unnoted with noted gathering off`() =
        runGameTest(Woodcutting::class) { cutOnce(on = false) }

    @Test
    fun GameTestState.`full inventory keeps cutting onto a note stack with noted gathering on`() =
        runGameTest(Woodcutting::class) {
            player.setFeature(Feature.NotedGathering, true)
            val (tree, logs) = setUp()
            val note = objTypes.cert(logs)
            player.fillInv()
            player.inv[0] = InvObj(note, 5)
            player.opLoc1(tree)
            advance(ticks = 1)
            random.next = 0 // Pass the log success roll.
            random.then = 1 // No bird's nest.
            advanceUntil({ player.inv.count(note) > 5 }, timeoutTicks = 30) {
                "ON + full inv + note stack: no logs after 30 ticks; inv=${invDump()}"
            }
            assertEquals(6, player.inv.count(note))
        }

    @Test
    fun GameTestState.`full inventory stops cutting with noted gathering off`() =
        runGameTest(Woodcutting::class) {
            player.setFeature(Feature.NotedGathering, false)
            val (tree, logs) = setUp()
            player.fillInv()
            player.inv[0] = InvObj(objTypes.cert(logs), 5)
            player.opLoc1(tree)
            advance(ticks = 1)
            assertMessageSent("Your inventory is too full to hold any more ${logs.name.lowercase()}.")
        }

    /** A timed-despawn tree (no deplete roll), as in the green timed-despawn script test. */
    private fun GameTestScope.setUp(): Pair<BoundLocInfo, UnpackedObjType> {
        val type = findLocType(content.tree) { it.hasParam(params.despawn_time) }
        val tree = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), type)
        player.teleport(tree.coords.translateX(-1))
        player.clearInv()
        player.righthand = InvObj(objs.bronze_axe)
        player.stats[stats.woodcutting] = type.treeLevelReq
        val logs = objTypes[type.treeLogs]
        assertTrue(objTypes.cert(logs).id != logs.id) { "${logs.internalName} has no noted form" }
        return tree to logs
    }

    private fun GameTestScope.cutOnce(on: Boolean) {
        player.setFeature(Feature.NotedGathering, on)
        val (tree, logs) = setUp()
        val note = objTypes.cert(logs)
        player.opLoc1(tree)
        advance(ticks = 1)
        random.next = 0 // Pass the log success roll.
        random.then = 1 // No bird's nest.
        advanceUntil({ player.inv.count(logs) + player.inv.count(note) > 0 }, timeoutTicks = 30) {
            "on=$on: no logs after 30 ticks; inv=${invDump()}"
        }
        val expectedNote = if (on) 1 else 0
        assertTrue(player.inv.count(note) == expectedNote && player.inv.count(logs) == 1 - expectedNote) {
            "on=$on: expected ${if (on) "noted" else "unnoted"} logs; inv=${invDump()}"
        }
    }

    private fun GameTestScope.invDump(): String =
        player.inv.objs.withIndex().filter { it.value != null }.joinToString {
            val obj = it.value!!
            "${it.index}=${objTypes[obj].internalName}x${obj.count}"
        }
}
