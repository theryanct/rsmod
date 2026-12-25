package org.rsmod.content.skills.fishing.scripts

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * The Big Net / Harpoon fishing spot beside the Gemstone Crab's nests (0_19_49_memberfish, Tlati Rainforest coast at
 * 1219,3149): the existing "memberfish" kind (Wiki "Fishing spot (big net, harpoon)": mackerel, cod and bass by big
 * net, sharks by harpoon). Both of its options catch fish.
 */
class FishingTlatiSpotTest {
    @Test
    fun GameTestState.`its big net catches fish`() =
        runGameTest(Fishing::class) {
            val spot = setUp("big_net")
            caught(spot, op = 1, fish = listOf("raw_mackerel", "raw_cod", "raw_bass"))
        }

    @Test
    fun GameTestState.`its harpoon catches sharks`() =
        runGameTest(Fishing::class) {
            val spot = setUp("harpoon")
            caught(spot, op = 3, fish = listOf("raw_shark"))
        }

    private fun GameTestScope.setUp(tool: String): Npc {
        val type = npcTypes.values.first { it.internalName == SPOT }
        check(type.op[0]?.trim() == "Big Net" && type.op[2]?.trim() == "Harpoon") { "$SPOT ops: ${type.op.toList()}" }
        val npc = spawnNpc(AT, type)
        player.teleport(AT.translateX(-1))
        player.clearInv()
        player.inv[27] = InvObj(firstObjType { it.internalName == tool })
        player.stats[stats.fishing] = 99
        return npc
    }

    private fun GameTestScope.caught(spot: Npc, op: Int, fish: List<String>) {
        // A catch comes noted under the server's noted gathering (cert_<fish>), else as the fish.
        val names = fish.flatMap { listOf(it, "cert_$it") }.toSet()
        val ids = objTypes.values.filter { it.internalName in names }.map { it.id }.toSet()
        check(ids.size == names.size) { "fish types: ${objTypes.values.filter { it.internalName in names }.map { it.internalName }}" }
        if (op == 1) player.opNpc1(spot) else player.opNpc3(spot)
        advance(ticks = 1)
        random.next = 0 // Pass the catch roll.
        advanceUntil({ player.inv.any { it != null && it.id in ids } }, timeoutTicks = 40) {
            "op$op on $SPOT: none of $fish after 40 ticks; inv=${player.inv.filterNotNull().map { objTypes[it].internalName }}"
        }
    }

    private companion object {
        const val SPOT = "0_19_49_memberfish"
        /** A map square with no cache map data: allocated zones are open floor (as FishingNotedGatheringTest). */
        val AT = CoordGrid(0, 50, 50, 34, 31)
    }
}
