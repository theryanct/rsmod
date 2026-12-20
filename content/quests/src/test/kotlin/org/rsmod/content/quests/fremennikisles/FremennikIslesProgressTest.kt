package org.rsmod.content.quests.fremennikisles

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/**
 * The progress numbers The Fremennik Isles writes with a constant mean what Quest Helper's TheFremennikIsles.java says: at
 * each, a step the player does next. (Thakkrad's payments and the two reward choices were written through a parameter and
 * `state + 1` until the Ice Troll King's spec touched this quest; now the progress lint reads them.)
 */
class FremennikIslesProgressTest {
    @Test
    fun `the fremennik isles' kotlin follows quest helper`() =
        pinned(
            "thefremennikisles",
            FremennikIslesNeitiznot.LOGS_ASKED to "talkToMawnisWithLogs",
            FremennikIslesBridges.REPAIRING to "repairBridge1",
            FremennikIsles.BRIDGES_DONE to "talkToGjukiToReport",
            FremennikIslesNeitiznot.ONE_CHOSEN to "finishQuestGivenHead",
            FremennikIslesNeitiznot.BOTH_CHOSEN to "finishQuestGivenHead",
        )
}
