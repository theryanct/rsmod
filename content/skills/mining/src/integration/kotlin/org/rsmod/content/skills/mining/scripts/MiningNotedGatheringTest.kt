package org.rsmod.content.skills.mining.scripts

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.invAddGatheredOrDrop
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.righthand
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.mining.scripts.Mining.Companion.rockOre
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/** Smoke test: mined ore is noted with "Noted gathering" on and unnoted with it off. */
class MiningNotedGatheringTest {
    @Test
    fun GameTestState.`ore is noted with noted gathering on`() =
        runGameTest(Mining::class) { mineOnce(on = true) }

    @Test
    fun GameTestState.`ore is unnoted with noted gathering off`() =
        runGameTest(Mining::class) { mineOnce(on = false) }

    @Test
    fun GameTestState.`full inventory keeps mining onto a note stack with noted gathering on`() =
        runGameTest(Mining::class) {
            player.setFeature(Feature.NotedGathering, true)
            val (rock, ore) = setUp()
            val note = objTypes.cert(ore)
            player.fillInv()
            player.inv[0] = InvObj(note, 5)
            player.opLoc1(rock)
            advance(ticks = 1)
            random.next = 1 // Miss the 1/256 gem table roll.
            random.then = 0 // Pass the ore success roll.
            advanceUntil({ player.inv.count(note) > 5 }, timeoutTicks = 30) {
                "ON + full inv + note stack: no ore after 30 ticks; inv=${invDump()}"
            }
            assertEquals(6, player.inv.count(note))
        }

    @Test
    fun GameTestState.`full inventory drops a gem with no stack to the floor with noted gathering on`() =
        runGameTest(Mining::class) {
            player.setFeature(Feature.NotedGathering, true)
            val (rock, ore) = setUp()
            player.fillInv()
            player.inv[0] = InvObj(objTypes.cert(ore), 5)
            val sapphire = firstObjType { it.internalName == "uncut_sapphire" }
            val ids = setOf(sapphire.id, objTypes.cert(sapphire).id)
            player.opLoc1(rock)
            advance(ticks = 1)
            random.next = 0 // Hit the 1/256 gem table roll.
            random.then = 80 // Gem table: sapphire (71..102 of 128).
            val log = mutableListOf<String>()
            advanceUntil(
                {
                    log += messages()
                    objRepo.findAll(player.coords).any { it.type in ids }
                },
                timeoutTicks = 30,
            ) {
                val floor = objRepo.findAll(player.coords).joinToString { "${objTypes[it.type]?.internalName}x${it.count}" }
                "ON + full inv: gem not dropped after 30 ticks; floor=[$floor] msgs=$log inv=${invDump()}"
            }
        }

    @Test
    fun GameTestState.`overflow helper drops a gathered item it cannot hold`() =
        runGameTest(Mining::class) {
            player.setFeature(Feature.NotedGathering, true)
            setUp()
            player.fillInv()
            val sapphire = firstObjType { it.internalName == "uncut_sapphire" }
            var error: Throwable? = null
            var added: Boolean? = null
            player.withProtectedAccess {
                error = runCatching { added = invAddGatheredOrDrop(objTypes, objRepo, sapphire) }.exceptionOrNull()
            }
            advance(ticks = 1)
            assertTrue(error == null) { "helper threw: ${error?.stackTraceToString()?.take(2500)}" }
            val ids = setOf(sapphire.id, objTypes.cert(sapphire).id)
            assertTrue(added == false && objRepo.findAll(player.coords).any { it.type in ids }) {
                "added=$added floor=${objRepo.findAll(player.coords).map { it.type }.toList()}"
            }
        }

    @Test
    fun GameTestState.`full inventory stops mining with noted gathering off`() =
        runGameTest(Mining::class) {
            player.setFeature(Feature.NotedGathering, false)
            val (rock, ore) = setUp()
            player.fillInv()
            player.inv[0] = InvObj(objTypes.cert(ore), 5)
            player.opLoc1(rock)
            advance(ticks = 1)
            val name = ore.name.lowercase().removeSuffix(" ore")
            assertMessageSent("Your inventory is too full to hold any more $name.")
        }

    private fun GameTestScope.setUp(): Pair<BoundLocInfo, UnpackedObjType> {
        val type = findLocTypes { it.internalName == "copperrock1" }.first()
        val rock = placeMapLoc(CoordGrid(0, 50, 50, 34, 31), type)
        player.teleport(rock.coords.translateX(-1))
        player.clearInv()
        player.righthand = InvObj(objs.bronze_pickaxe)
        player.stats[stats.mining] = 1
        val ore = objTypes[type.rockOre]
        val note = objTypes.cert(ore)
        assertTrue(note.id != ore.id) { "${ore.internalName} has no noted form" }
        return rock to ore
    }

    private fun GameTestScope.mineOnce(on: Boolean) {
        player.setFeature(Feature.NotedGathering, on)
        val (rock, ore) = setUp()
        val note = objTypes.cert(ore)
        player.opLoc1(rock)
        advance(ticks = 1)
        random.next = 1 // Miss the 1/256 gem table roll.
        random.then = 0 // Pass the ore success roll.
        advanceUntil({ player.inv.count(ore) + player.inv.count(note) > 0 }, timeoutTicks = 30) {
            "on=$on: no ore after 30 ticks; inv=${invDump()}"
        }
        val expectedNote = if (on) 1 else 0
        assertTrue(player.inv.count(note) == expectedNote && player.inv.count(ore) == 1 - expectedNote) {
            "on=$on: expected ${if (on) "noted" else "unnoted"} ore; inv=${invDump()}"
        }
    }

    private fun GameTestScope.messages(): List<String> =
        client.outgoingMessages.filter { it::class.simpleName == "MessageGame" }.map { it.toString() }

    private fun GameTestScope.invDump(): String =
        player.inv.objs.withIndex().filter { it.value != null }.joinToString {
            val obj = it.value!!
            "${it.index}=${objTypes[obj].internalName}x${obj.count}"
        }
}
