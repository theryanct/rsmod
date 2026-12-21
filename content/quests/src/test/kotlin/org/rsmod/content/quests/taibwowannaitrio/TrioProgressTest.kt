package org.rsmod.content.quests.taibwowannaitrio

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/**
 * The quest's saved progress numbers mean what Quest Helper's TaiBwoWannaiTrio.java says, but for one: with two of the three
 * brothers home we save 4, where Quest Helper already goes back to Timfraku (rsmod-backlog#1377).
 */
class TrioProgressTest {
    @Test
    fun `the quest follows quest helper`() =
        pinned(
            "taibwowannaitrio",
            TaiBwoWannaiTrio.ONE_HOME to "talkToTamayu1",
            TaiBwoWannaiTrio.TWO_HOME to "talkToTimfrakuEnd",
            TaiBwoWannaiTrio.ALL_HOME to "talkToTimfrakuEnd",
        )
}
