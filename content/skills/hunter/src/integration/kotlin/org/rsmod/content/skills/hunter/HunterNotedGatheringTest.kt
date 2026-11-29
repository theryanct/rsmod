package org.rsmod.content.skills.hunter

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.righthand
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * Smoke test: a netted ruby harvest butterfly (jarred) is noted with "Noted gathering" on and
 * unnoted with it off. The empty jar's slot takes the catch, so a full inventory never stops
 * butterfly netting (no "too full" message in either mode).
 */
class HunterNotedGatheringTest {
    @Test
    fun GameTestState.`butterfly jar is noted with noted gathering on`() =
        runGameTest(Hunter::class) { catchOnce(on = true, fullInv = false) }

    @Test
    fun GameTestState.`butterfly jar is unnoted with noted gathering off`() =
        runGameTest(Hunter::class) { catchOnce(on = false, fullInv = false) }

    @Test
    fun GameTestState.`full inventory keeps netting onto a note stack with noted gathering on`() =
        runGameTest(Hunter::class) { catchOnce(on = true, fullInv = true) }

    @Test
    fun GameTestState.`full inventory still nets into the jar slot with noted gathering off`() =
        runGameTest(Hunter::class) { catchOnce(on = false, fullInv = true) }

    private class Butterfly(val npc: Npc, val op: Int)

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private fun GameTestScope.setUp(): Butterfly {
        val type = npcTypes.values.first { it.internalName == "butterfly_ruby" }
        NpcWanderRules.holdInPlace(type.id)
        val op = type.op.indexOfFirst { it.equals("Catch", ignoreCase = true) } + 1
        assertTrue(op in 1..4) { "butterfly_ruby: catch op slot $op" }
        val npc = spawnNpc(CoordGrid(0, 50, 50, 34, 31), type)
        player.teleport(npc.coords.translateX(-1))
        player.clearInv()
        player.righthand = InvObj(obj("hunting_butterfly_net"))
        player.stats[stats.hunter] = 99
        val jarred = obj("butterfly_jar_ruby")
        assertTrue(objTypes.cert(jarred).id != jarred.id) { "butterfly_jar_ruby has no noted form" }
        return Butterfly(npc, op)
    }

    private fun GameTestScope.catchOnce(on: Boolean, fullInv: Boolean) {
        player.setFeature(Feature.NotedGathering, on)
        val butterfly = setUp()
        val jarred = obj("butterfly_jar_ruby")
        val note = objTypes.cert(jarred)
        val notesBefore = if (fullInv && on) 5 else 0
        if (fullInv) {
            player.fillInv()
            if (on) player.inv[0] = InvObj(note, notesBefore)
        }
        player.inv[27] = InvObj(obj("butterfly_jar"))
        when (butterfly.op) {
            1 -> player.opNpc1(butterfly.npc)
            2 -> player.opNpc2(butterfly.npc)
            3 -> player.opNpc3(butterfly.npc)
            else -> player.opNpc4(butterfly.npc)
        }
        random.next = 0 // Pass the catch roll.
        val label = "on=$on fullInv=$fullInv"
        val log = mutableListOf<String>()
        advanceUntil(
            {
                log += client.outgoingMessages.filter { it::class.simpleName == "MessageGame" }.map { it.toString() }
                player.inv.count(jarred) + player.inv.count(note) > notesBefore
            },
            timeoutTicks = 30,
        ) {
            "$label: no butterfly after 30 ticks; player=${player.coords} npc=${butterfly.npc.coords} " +
                "msgs=$log inv=${invDump()}"
        }
        val expectedNote = if (on) notesBefore + 1 else 0
        assertTrue(player.inv.count(note) == expectedNote && player.inv.count(jarred) == (if (on) 0 else 1)) {
            "$label: expected ${if (on) "noted" else "unnoted"} butterfly jar; inv=${invDump()}"
        }
    }

    private fun GameTestScope.invDump(): String =
        player.inv.objs.withIndex().filter { it.value != null }.joinToString {
            val obj = it.value!!
            "${it.index}=${objTypes[obj].internalName}x${obj.count}"
        }
}
