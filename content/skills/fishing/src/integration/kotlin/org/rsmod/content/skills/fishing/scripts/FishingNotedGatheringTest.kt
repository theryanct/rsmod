package org.rsmod.content.skills.fishing.scripts

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/** Smoke test: small-net shrimps are noted with "Noted gathering" on and unnoted with it off. */
class FishingNotedGatheringTest {
    @Test
    fun GameTestState.`fish are noted with noted gathering on`() =
        runGameTest(Fishing::class) { fishOnce(on = true) }

    @Test
    fun GameTestState.`fish are unnoted with noted gathering off`() =
        runGameTest(Fishing::class) { fishOnce(on = false) }

    @Test
    fun GameTestState.`full inventory keeps fishing onto a note stack with noted gathering on`() =
        runGameTest(Fishing::class) {
            player.setFeature(Feature.NotedGathering, true)
            val spot = setUp()
            val note = objTypes.cert(shrimps())
            player.fillInv()
            player.inv[0] = InvObj(note, 5)
            player.inv[1] = InvObj(smallNet())
            opSpot(spot)
            advance(ticks = 1)
            random.next = 0 // Pass the shrimp success roll.
            advanceUntil({ player.inv.count(note) > 5 }, timeoutTicks = 30) {
                "ON + full inv + note stack: no fish after 30 ticks; inv=${invDump()}"
            }
            assertEquals(6, player.inv.count(note))
        }

    @Test
    fun GameTestState.`full inventory stops when a rollable catch has no note stack with noted gathering on`() =
        runGameTest(Fishing::class) {
            player.setFeature(Feature.NotedGathering, true)
            val spot = setUp()
            // Level 15 can also roll anchovies, which have no note stack to grow.
            player.stats[stats.fishing] = 15
            player.fillInv()
            player.inv[0] = InvObj(objTypes.cert(shrimps()), 5)
            player.inv[1] = InvObj(smallNet())
            opSpot(spot)
            advance(ticks = 1)
            assertMessageSent("You can't carry any more fish.")
        }

    @Test
    fun GameTestState.`full inventory stops fishing with noted gathering off`() =
        runGameTest(Fishing::class) {
            player.setFeature(Feature.NotedGathering, false)
            val spot = setUp()
            player.fillInv()
            player.inv[0] = InvObj(objTypes.cert(shrimps()), 5)
            player.inv[1] = InvObj(smallNet())
            opSpot(spot)
            advance(ticks = 1)
            assertMessageSent("You can't carry any more fish.")
        }

    /** A spawned small-net sea spot and the op slot of its "Net" option. */
    private class Spot(val npc: Npc, val op: Int)

    private fun GameTestScope.smallNet(): UnpackedObjType = firstObjType { it.internalName == "net" }

    private fun GameTestScope.shrimps(): UnpackedObjType =
        firstObjType { it.internalName == "raw_shrimp" }

    private fun GameTestScope.setUp(): Spot {
        val type =
            npcTypes.values.first { type ->
                val ops = type.op.mapNotNull { it?.trim()?.lowercase() }.toSet()
                val internal = type.internalName.orEmpty()
                type.name.equals("Fishing spot", ignoreCase = true) &&
                    ("net" in ops || "small net" in ops) &&
                    "harpoon" !in ops &&
                    "big net" !in ops &&
                    EXCLUDED.none { internal.contains(it) }
            }
        val op =
            type.op.indexOfFirst {
                val label = it?.trim()?.lowercase()
                label == "net" || label == "small net"
            } + 1
        assertTrue(op in 1..4) { "${type.internalName}: net op slot $op" }
        val npc = spawnNpc(CoordGrid(0, 50, 50, 34, 31), type)
        player.teleport(npc.coords.translateX(-1))
        player.clearInv()
        player.inv[27] = InvObj(smallNet())
        player.stats[stats.fishing] = 1
        val fish = shrimps()
        assertTrue(objTypes.cert(fish).id != fish.id) { "raw_shrimp has no noted form" }
        return Spot(npc, op)
    }

    private fun GameTestScope.fishOnce(on: Boolean) {
        player.setFeature(Feature.NotedGathering, on)
        val spot = setUp()
        val fish = shrimps()
        val note = objTypes.cert(fish)
        opSpot(spot)
        advance(ticks = 1)
        random.next = 0 // Pass the shrimp success roll.
        advanceUntil({ player.inv.count(fish) + player.inv.count(note) > 0 }, timeoutTicks = 30) {
            "on=$on: no fish after 30 ticks; inv=${invDump()}"
        }
        val expectedNote = if (on) 1 else 0
        assertTrue(player.inv.count(note) == expectedNote && player.inv.count(fish) == 1 - expectedNote) {
            "on=$on: expected ${if (on) "noted" else "unnoted"} shrimps; inv=${invDump()}"
        }
    }

    private fun GameTestScope.opSpot(spot: Spot) {
        when (spot.op) {
            1 -> player.opNpc1(spot.npc)
            2 -> player.opNpc2(spot.npc)
            3 -> player.opNpc3(spot.npc)
            else -> player.opNpc4(spot.npc)
        }
    }

    private fun GameTestScope.invDump(): String =
        player.inv.objs.withIndex().filter { it.value != null }.joinToString {
            val obj = it.value!!
            "${it.index}=${objTypes[obj].internalName}x${obj.count}"
        }

    private companion object {
        /** Spot types the generic small-net mapping skips or maps to another method. */
        val EXCLUDED =
            listOf(
                "memberfish",
                "karambwan",
                "cavefish",
                "minnow",
                "camdozaal",
                "tempoross",
                "lanternfish",
                "fairy2_fakefish",
                "aldarin_special",
                "0_41_53_",
            )
    }
}
