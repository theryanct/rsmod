package org.rsmod.content.quests.misthalinmystery

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/**
 * Misthalin Mystery's note numbers mean what Quest Helper's say. Reading each murderer's note moves the quest on to
 * the next lock: [MisthalinMystery.NOTE_1_READ] (knife on the marked painting), [MisthalinMystery.NOTE_2_READ] (the
 * piano tune), [MisthalinMystery.NOTE_3_READ] (knife on the fireplace). The progress_tests gate asks for these pins:
 * readNote now writes each as a constant, so the lint can read the quest (rsmod-backlog#1643).
 * MisthalinMysteryPlaythroughTest reaches all three in game.
 */
class MisthalinMysteryProgressTest {
    @Test
    fun `the three notes follow quest helper`() =
        pinned(
            "misthalinmystery",
            MisthalinMystery.NOTE_1_READ to "useKnifeOnPainting",
            MisthalinMystery.NOTE_2_READ to "playD",
            MisthalinMystery.NOTE_3_READ to "useKnifeOnFireplace",
        )
}
