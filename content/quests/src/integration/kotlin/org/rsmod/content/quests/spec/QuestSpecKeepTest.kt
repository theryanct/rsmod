package org.rsmod.content.quests.spec

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rsmod.content.quests.framework.spec.QuestSpec
import org.rsmod.content.quests.framework.spec.QuestSpecException
import org.rsmod.content.quests.framework.spec.QuestSpecs

/**
 * `[rewards] keep` (QuestRewards.keepItems from a spec): items got mid-quest that the player keeps. The reader takes
 * obj, count (from 1, default 1) and always; it refuses an item also in `items` (the ending would pay a second one),
 * one listed twice and a count below 1. An obj the cache doesn't have fails the boot (the runner resolves every name).
 */
class QuestSpecKeepTest {
    private fun spec(rewards: String) =
        """
        schema_version = 1
        [quest]
        key = "x"
        name = "X"
        wiki_page = "X"
        varp = "imp"
        complete = 2
        quest_points = 1
        scroll_obj = "amulet_of_accuracy"
        dialogue = "imp_catcher"
        [rewards]
        lines = ["1 Quest Point"]
        $rewards
        """.trimIndent()

    @Test
    fun `keep reads obj, count and always`() {
        val spec = QuestSpecs.parseText("x", spec("""keep = [{ obj = "ds2_orb" }, { obj = "coins", count = 500, always = true }]"""))
        assertEquals(listOf(QuestSpec.Kept("ds2_orb", 1, false), QuestSpec.Kept("coins", 500, true)), spec.rewards.keep)
        assertEquals(emptyList<QuestSpec.Item>(), spec.rewards.items)
    }

    @Test
    fun `no keep is no kept items`() {
        assertEquals(emptyList<QuestSpec.Kept>(), QuestSpecs.parseText("x", spec("")).rewards.keep)
    }

    @Test
    fun `keep refuses an item also paid, listed twice, or a count below 1`() {
        val bad =
            mapOf(
                """items = [{ obj = "ds2_orb", count = 1 }]
                  |keep = [{ obj = "ds2_orb" }]""".trimMargin() to "in both items and keep",
                """keep = [{ obj = "ds2_orb" }, { obj = "ds2_orb" }]""" to "duplicate keep items",
                """keep = [{ obj = "ds2_orb", count = 0 }]""" to "count must be >= 1",
            )
        for ((rewards, why) in bad) {
            val error = assertThrows<QuestSpecException>(rewards) { QuestSpecs.parseText("x", spec(rewards)) }
            assertTrue(why in error.message.orEmpty()) { "$rewards: ${error.message}" }
        }
    }
}
