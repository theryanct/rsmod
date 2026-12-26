package org.rsmod.content.quests.spec

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.spec.QuestSpecException
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII

/**
 * Resume points (`marks`, `from`), opt-in: the loader refuses a marks line its section doesn't say, a from line it
 * says no times or twice, marks that do more than move the stage, and either one without a section. [QuestDialogue.from]
 * picks a section up at its line as the section itself would have gone on. `until` (a scene that breaks part-way) stops
 * after a top-level line said once; it is refused inside a menu, without a section or with `from`.
 */
class QuestSpecResumeTest {
    private val dialogue = QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii")

    private fun spec(rule: String) =
        QuestSpecs.parseText(
            "x",
            """
            schema_version = 1
            [quest]
            key = "x"
            name = "X"
            wiki_page = "X"
            varp = "imp"
            complete = 50
            quest_points = 1
            scroll_obj = "amulet_of_accuracy"
            dialogue = "dragon_slayer_ii"
            [[talk]]
            npcs = ["dallas_jones"]
            [[talk.rules]]
            when = ["state=5"]
            $rule
            """.trimIndent(),
        )

    private val twins = "section = \"Talking to Dallas Jones\""

    @Test
    fun `a rule without marks or from has no resume errors`() {
        assertEquals(emptyList<String>(), QuestSpecs.resumeErrors(spec(twins), dialogue))
    }

    @Test
    fun `a marks line the section says is fine, one it doesn't say is refused`() {
        val good = spec("$twins\nmarks = { \"You're the Hero of Crandor? Amazing!\" = [\"set_state:32\"] }")
        assertEquals(emptyList<String>(), QuestSpecs.resumeErrors(good, dialogue))
        val bad = spec("$twins\nmarks = { \"Farewell.\" = [\"set_state:32\"] }")
        val errors = QuestSpecs.resumeErrors(bad, dialogue)
        assertTrue(errors.singleOrNull()?.contains("has no such line") == true) { errors.toString() }
    }

    @Test
    fun `a from line said once is fine, said nowhere or twice is refused`() {
        assertEquals(emptyList<String>(), QuestSpecs.resumeErrors(spec("$twins\nfrom = \"You're the Hero of Crandor? Amazing!\""), dialogue))
        val none = QuestSpecs.resumeErrors(spec("$twins\nfrom = \"Farewell.\""), dialogue)
        assertTrue(none.singleOrNull()?.contains("says it 0 times") == true) { none.toString() }
        // "Talking to Dallas Jones" says "Sounds good. See you there." twice (once in each option).
        val twice = QuestSpecs.resumeErrors(spec("section = \"Talking to Dallas Jones\"\nfrom = \"Sounds good. See you there.\""), dialogue)
        assertTrue(twice.singleOrNull()?.contains("says it 2 times") == true) { twice.toString() }
    }

    @Test
    fun `marks may only set the stage, and marks or from need a section`() {
        for (bad in listOf("[\"give:coins\"]", "[\"set_state:32\", \"complete\"]", "[]")) {
            val error = assertThrows<QuestSpecException>(bad) { spec("$twins\nmarks = { \"You're the Hero of Crandor? Amazing!\" = $bad }") }
            assertTrue("may only set_state" in error.message.orEmpty()) { error.message.orEmpty() }
        }
        for (bare in listOf("marks = { \"You're the Hero of Crandor? Amazing!\" = [\"set_state:32\"] }", "from = \"You're the Hero of Crandor? Amazing!\"")) {
            val error = assertThrows<QuestSpecException>(bare) { spec("then = [\"set_state:34\"]\n$bare") }
            assertTrue("need a section" in error.message.orEmpty()) { error.message.orEmpty() }
        }
    }

    @Test
    fun `from picks the section up at its line and goes on as the section would`() {
        fun texts(nodes: List<QuestDialogue.Node>): List<String> =
            nodes.flatMap { n -> listOfNotNull((n as? QuestDialogue.Node.Line)?.text) + texts(n.children) }
        val judged = texts(dialogue.from("Talking to Dallas Jones", "You're the Hero of Crandor? Amazing!"))
        assertEquals("You're the Hero of Crandor? Amazing!", judged.first())
        assertEquals("Sounds good. See you there.", judged.last())
        assertTrue("Er... yes?" !in judged) { judged.toString() }
        // Inside an option: the rest of that branch, never the other option's ("Yes I know it well.") lines.
        val started =
            texts(dialogue.from("Talking to Dallas Jones", "Remind me."))
        assertEquals("Sounds good. See you there.", started.last())
        assertTrue("Wonderful. I won't waste your time with it then." !in started) { started.toString() }
        assertTrue("You're the Hero of Crandor? Amazing!" !in started) { started.toString() }
    }

    @Test
    fun `an until line said once at the top is fine, said nowhere, twice or inside a menu is refused`() {
        assertEquals(emptyList<String>(), QuestSpecs.resumeErrors(spec("$twins\nuntil = \"You're the Hero of Crandor? Amazing!\""), dialogue))
        val none = QuestSpecs.resumeErrors(spec("$twins\nuntil = \"Farewell.\""), dialogue)
        assertTrue(none.singleOrNull()?.contains("says it 0 times") == true) { none.toString() }
        val twice = QuestSpecs.resumeErrors(spec("section = \"Talking to Dallas Jones\"\nuntil = \"Sounds good. See you there.\""), dialogue)
        assertTrue(twice.singleOrNull()?.contains("says it 2 times") == true) { twice.toString() }
        // Said once, but under an option: stopping there would cut the menu in half.
        val nested =
            QuestSpecs.resumeErrors(
                spec("section = \"Talking to Dallas Jones\"\nuntil = \"Remind me.\""),
                dialogue,
            )
        assertTrue(nested.singleOrNull()?.contains("inside a menu or branch") == true) { nested.toString() }
    }

    @Test
    fun `until needs a section and can't be set with from`() {
        val bare = assertThrows<QuestSpecException> { spec("then = [\"set_state:34\"]\nuntil = \"You're the Hero of Crandor? Amazing!\"") }
        assertTrue("need a section" in bare.message.orEmpty()) { bare.message.orEmpty() }
        val both = assertThrows<QuestSpecException> { spec("$twins\nfrom = \"Er... yes?\"\nuntil = \"You're the Hero of Crandor? Amazing!\"") }
        assertTrue("from and until both set" in both.message.orEmpty()) { both.message.orEmpty() }
    }

    @Test
    fun `before takes where the chat happens, and only with a section`() {
        val ok = spec("$twins\nbefore = [\"tele:3222,3480,0\", \"mes:You enter.\"]")
        assertEquals(listOf("tele:3222,3480,0", "mes:You enter."), ok.talks.single().rules.single().before)
        // A stage move or an item before the chat could be lost by closing it: refused.
        for (bad in listOf("set_state:30", "give:coins", "take:coins", "hook:x", "section:Talking to Dallas Jones")) {
            val error = assertThrows<QuestSpecException>(bad) { spec("$twins\nbefore = [\"$bad\"]") }
            assertTrue("before '$bad': only" in error.message.orEmpty()) { error.message.orEmpty() }
        }
        val bare = assertThrows<QuestSpecException> { spec("then = [\"set_state:34\"]\nbefore = [\"tele:3222,3480,0\"]") }
        assertTrue("before needs a section" in bare.message.orEmpty()) { bare.message.orEmpty() }
    }

    @Test
    fun `until stops the section after its line`() {
        val texts = dialogue.until("Talking to Dallas Jones", "You're the Hero of Crandor? Amazing!").mapNotNull { (it as? QuestDialogue.Node.Line)?.text }
        assertEquals("You're the Hero of Crandor? Amazing!", texts.last())
        assertTrue("Er... yes?" in texts) { texts.toString() }
        assertTrue("I take it you know her story very well then?" !in texts) { texts.toString() }
    }
}
