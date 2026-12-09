package org.rsmod.content.minigames.intelgathering

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.inv.NpcUOpScript
import org.rsmod.api.player.interact.NpcTInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.util.UncheckedType
import org.rsmod.map.CoordGrid

/**
 * Intelligence Gathering: arriving at the meeting Ginea named spawns the player's gang (a boss and
 * 4-10 gangsters); intelligence used on Ginea becomes training manuals and the Kourend Medium task.
 */
@OptIn(UncheckedType::class)
@Execution(ExecutionMode.SAME_THREAD)
class IntelligenceGatheringTest {
    class Deps
    @Inject
    constructor(val npcT: NpcTInteractions, val npcTypes: NpcTypeList, val objTypes: ObjTypeList, val diaries: AchievementDiaries)

    @Test
    fun GameTestState.`arriving at the meeting spawns the gang`() =
        runInjectedGameTest(Deps::class, null, IntelligenceGathering::class) { _ ->
            val meeting = GangMeetings.assign(player, KOUREND_STATUE)
            val at = IntelligenceGathering.MEETINGS[KOUREND_STATUE].coords
            player.teleport(at.translateX(-20))
            player.timer(GangTimers.meeting, IntelligenceGathering.CHECK_TICKS)
            advance(ticks = 4)
            assertEquals(0, meeting.npcs.size, "nothing spawns before the player arrives")
            player.teleport(at.translateX(-2))
            advance(ticks = 4)
            val bosses = meeting.npcs.count { npc -> GangNpcs.bosses.any { it.id == npc.id } }
            assertEquals(1, bosses, "one gang boss")
            assertTrue(meeting.npcs.size - 1 in 4..10, "4-10 gangsters, got ${meeting.npcs.size - 1}")
            GangMeetings.clear(player)
        }

    @Test
    fun GameTestState.`intelligence on ginea becomes training manuals and the diary task`() =
        runInjectedGameTest(Deps::class, null, IntelligenceGathering::class, NpcUOpScript::class) { deps ->
            val ginea = spawnNpc(AT, deps.npcTypes.values.first { it.internalName == "shayzien_crime_controller" })
            val intel = deps.objTypes.values.first { it.internalName == "shayzien_gang_intelligence" }
            player.teleport(AT.translateX(-1))
            player.clearInv()
            // Intelligence doesn't stack: one document per slot.
            for (slot in 0 until 3) player.inv[slot] = InvObj(intel.id, 1)
            deps.npcT.interact(player, ginea, components.inv_items, 0, intel)
            advance(ticks = 4)
            assertNotNull(player.ui.getModalOrNull(components.chatbox_chatmodal), "the hand-over box should show")
            assertEquals(0, count(deps, "shayzien_gang_intelligence"), "the intelligence is handed over")
            assertEquals(3, count(deps, "shayzien_crime_reward"), "one training manual per document")
            val bits = deps.diaries.taskBits(player, DiaryRegion.Kourend)
            assertEquals(1L shl 18, bits, "Kourend Medium bit 18 (intelligence) only")
        }

    private fun GameTestScope.count(deps: Deps, name: String): Int {
        val id = deps.objTypes.values.first { it.internalName == name }.id
        return player.inv.objs.filterNotNull().filter { it.id == id }.sumOf { it.count }
    }

    private companion object {
        /** IntelligenceGathering.MEETINGS: the statue of King Rada outside Kourend Castle. */
        const val KOUREND_STATUE = 29
        /** An empty map square, so no real collision is in the way. */
        val AT = CoordGrid(0, 50, 50, 20, 20)
    }
}
