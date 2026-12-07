package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.misc.player.RunClientScript
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.interfaces.gameframe.script.WorldMapScript
import org.rsmod.content.quests.framework.QuestJournal
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.ui.Component
import org.rsmod.map.CoordGrid

/**
 * Ryan (b142): the quest list's "Show on map" (cs2 questlist_draw op 3) did nothing. It opens the
 * world map with its flag marker (cs2 worldmap_transmitdata's clue coord) at the quest's start,
 * from the cache dbrow column quest:startcoord.
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestShowOnMapTest {
    @Test
    fun GameTestState.`show on map flags each quest's start on the world map`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null, QuestJournal::class, WorldMapScript::class) { deps ->
            val list = deps.componentTypes[Component(PlaythroughNames.component("questlist:list"))]
            // quest:id (quest_ids.txt) -> the start coord in the cache's quest dbrow.
            val starts =
                listOf(
                    1 to CoordGrid(3207, 3214, 0), // Cook's Assistant: the Lumbridge kitchen
                    5 to CoordGrid(3189, 3272, 0), // Sheep Shearer: Fred's farm
                    2 to CoordGrid(3204, 3424, 0), // Demon Slayer: Gypsy Aris
                )
            for ((quest, start) in starts) {
                client.clearOutgoing()
                eventBus.publish(IfOverlayButton(player, list, quest, null, IfButtonOp.Op3))
                val sent = client.filterIsInstance<RunClientScript>().toMutableList()
                advance()
                sent += client.filterIsInstance<RunClientScript>()
                val data = sent.lastOrNull { it.id == TRANSMIT_DATA }
                assertTrue(data != null, "quest $quest: worldmap_transmitdata (cs2 $TRANSMIT_DATA) was not sent")
                assertEquals(
                    listOf<Any>(player.coords.packed, start.packed, -1),
                    data!!.values,
                    "quest $quest: you-are-here, flag (start), gravestone",
                )
                assertTrue(WORLDMAP in player.ui.overlays.values, "quest $quest: the world map is not open")
            }
        }
    }

    private companion object {
        /** `[clientscript,worldmap_transmitdata]`. */
        const val TRANSMIT_DATA = 1749
        /** Interface `worldmap`. */
        const val WORLDMAP = 595
    }
}
