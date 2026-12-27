package org.rsmod.content.quests.spec

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rsmod.content.quests.framework.spec.QuestSpec
import org.rsmod.content.quests.framework.spec.QuestSpecException
import org.rsmod.content.quests.framework.spec.QuestSpecs

/**
 * `[[kills]] wait` (opt-in): the kill's lines for a player busy at the kill (a level-up's box, an interface) play once
 * they are free, while its `when` holds, for at most its `ticks`. The reader takes when and ticks; absent, the kill has
 * none (as before: a busy player's lines are lost). It refuses a wait with no lines to wait with, no when, ticks outside
 * 1..MAX_KILL_WAIT_TICKS, with share, not a table, or with any other key.
 */
class QuestSpecKillWaitTest {
    private fun spec(kill: String) =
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
        [[kills]]
        npc = "imp"
        $kill
        """.trimIndent()

    @Test
    fun `wait reads when and ticks`() {
        val kill =
            QuestSpecs.parseText("x", spec("""do = ["set_state:1", "mes:Done."]
                |wait = { when = ["state=1"], ticks = 50 }""".trimMargin())).kills.single()
        assertEquals(QuestSpec.KillWait(listOf("state=1"), 50), kill.wait)
    }

    @Test
    fun `no wait is none`() {
        assertNull(QuestSpecs.parseText("x", spec("""do = ["set_state:1", "mes:Done."]""")).kills.single().wait)
    }

    @Test
    fun `wait refuses no lines, no when, bad ticks, share, a non-table and other keys`() {
        val max = QuestSpecs.MAX_KILL_WAIT_TICKS
        val bad =
            mapOf(
                """do = ["set_state:1"]
                  |wait = { when = ["state=1"], ticks = 50 }""".trimMargin() to "wait needs a section or mes",
                """do = ["set_state:1", "mes:Done."]
                  |wait = { when = [], ticks = 50 }""".trimMargin() to "wait needs a when",
                """do = ["set_state:1", "mes:Done."]
                  |wait = { when = ["state=1"], ticks = 0 }""".trimMargin() to "wait ticks must be 1..$max",
                """do = ["set_state:1", "mes:Done."]
                  |wait = { when = ["state=1"], ticks = ${max + 1} }""".trimMargin() to "wait ticks must be 1..$max",
                """do = ["set_state:1", "mes:Done."]
                  |share = true
                  |wait = { when = ["state=1"], ticks = 50 }""".trimMargin() to "wait can't go with share",
                """do = ["set_state:1", "mes:Done."]
                  |wait = 50""".trimMargin() to "wait must be a table",
                """do = ["set_state:1", "mes:Done."]
                  |wait = { when = ["state=1"], ticks = 50, again = true }""".trimMargin() to "unknown keys [again]",
            )
        for ((kill, why) in bad) {
            val error = assertThrows<QuestSpecException>(kill) { QuestSpecs.parseText("x", spec(kill)) }
            assertTrue(why in error.message.orEmpty()) { "$kill: ${error.message}" }
        }
    }
}
