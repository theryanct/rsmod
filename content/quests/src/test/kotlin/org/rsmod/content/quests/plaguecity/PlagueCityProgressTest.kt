package org.rsmod.content.quests.plaguecity

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/**
 * Plague City's mud-patch numbers mean what Quest Helper's say: each bucket of water poured on the patch moves
 * [PlagueCity.PLAN] on by one, through [PlagueCity.BUCKET_1] to [PlagueCity.BUCKET_3], and the fourth softens it
 * ([PlagueCity.SOFT], dig the hole). Pinned for the progress lint (rsmod-backlog#883 made these writes readable).
 */
class PlagueCityProgressTest {
    @Test
    fun `the buckets on the mud patch follow quest helper`() =
        pinned(
            "plaguecity",
            PlagueCity.BUCKET_1 to "useWaterOnMudPatch2",
            PlagueCity.BUCKET_2 to "useWaterOnMudPatch3",
            PlagueCity.BUCKET_3 to "useWaterOnMudPatch4",
            PlagueCity.SOFT to "digHole",
        )
}
