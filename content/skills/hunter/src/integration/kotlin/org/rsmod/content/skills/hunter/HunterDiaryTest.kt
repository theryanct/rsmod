package org.rsmod.content.skills.hunter

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.righthand
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Fremennik Medium: "Catch a Snowy knight." The butterfly is netted through the client's NPC op
 * (its "Catch" slot), and the region's task varps then hold exactly bit 17 (Quest Helper
 * FremennikMedium).
 */
class HunterDiaryTest {
    @Test
    fun GameTestState.`17 catching a snowy knight`() =
        runGameTest(Hunter::class) {
            val type = npcTypes.values.first { it.internalName == "butterfly_snowy" }
            NpcWanderRules.holdInPlace(type.id)
            val op = type.op.indexOfFirst { it.equals("Catch", ignoreCase = true) } + 1
            assertTrue(op in 1..4) { "butterfly_snowy: catch op slot $op" }
            val npc = spawnNpc(SNOWY_KNIGHTS, type)
            player.teleport(npc.coords.translateX(-1))
            player.clearInv()
            player.setFeature(Feature.NotedGathering, false) // The jar stays unnoted.
            player.righthand = InvObj(firstObjType { it.internalName == "hunting_butterfly_net" })
            player.stats[stats.hunter] = 99
            player.inv[0] = InvObj(firstObjType { it.internalName == "butterfly_jar" })
            when (op) {
                1 -> player.opNpc1(npc)
                2 -> player.opNpc2(npc)
                3 -> player.opNpc3(npc)
                else -> player.opNpc4(npc)
            }
            random.next = 0 // Pass the catch roll.
            val jarred = firstObjType { it.internalName == "butterfly_jar_snowy" }
            advanceUntil({ player.inv.count(jarred) > 0 }, timeoutTicks = 30) { "no snowy knight caught" }
            val bits = AchievementDiaries().taskBits(player, DiaryRegion.Fremennik)
            assertEquals(1L shl DiaryTask.FremennikSnowyKnight.bit, bits) { "Fremennik task bits" }
        }

    private companion object {
        /** HunterNotedGatheringTest's butterfly tile (the task has no area condition). */
        val SNOWY_KNIGHTS = CoordGrid(0, 50, 50, 34, 31)
    }
}
