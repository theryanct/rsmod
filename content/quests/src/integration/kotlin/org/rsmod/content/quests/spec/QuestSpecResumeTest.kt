package org.rsmod.content.quests.spec

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.spec.QuestSpecException
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.content.quests.twilightspromise.TwilightsPromise

/**
 * Resume points (`marks`, `from`), opt-in: the loader refuses a marks line its section doesn't say, a from line it
 * says no times or twice, marks that do more than move the stage, and either one without a section. [QuestDialogue.from]
 * picks a section up at its line as the section itself would have gone on. `until` (a scene that breaks part-way) stops
 * after a top-level line said once; it is refused inside a menu, without a section or with `from`.
 */
class QuestSpecResumeTest {
    private val dialogue = QuestDialogue.load(TwilightsPromise::class.java, "twilights_promise")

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
            dialogue = "twilights_promise"
            [[talk]]
            npcs = ["vmq2_ennius_vis"]
            [[talk.rules]]
            when = ["state=28"]
            $rule
            """.trimIndent(),
        )

    private val twins = "section = \"Talking to the Tullus twins (2)\""

    @Test
    fun `a rule without marks or from has no resume errors`() {
        assertEquals(emptyList<String>(), QuestSpecs.resumeErrors(spec(twins), dialogue))
    }

    @Test
    fun `a marks line the section says is fine, one it doesn't say is refused`() {
        val good = spec("$twins\nmarks = { \"You killed him!\" = [\"set_state:32\"] }")
        assertEquals(emptyList<String>(), QuestSpecs.resumeErrors(good, dialogue))
        val bad = spec("$twins\nmarks = { \"Farewell.\" = [\"set_state:32\"] }")
        val errors = QuestSpecs.resumeErrors(bad, dialogue)
        assertTrue(errors.singleOrNull()?.contains("has no such line") == true) { errors.toString() }
    }

    @Test
    fun `a from line said once is fine, said nowhere or twice is refused`() {
        assertEquals(emptyList<String>(), QuestSpecs.resumeErrors(spec("$twins\nfrom = \"You killed him!\""), dialogue))
        val none = QuestSpecs.resumeErrors(spec("$twins\nfrom = \"Farewell.\""), dialogue)
        assertTrue(none.singleOrNull()?.contains("says it 0 times") == true) { none.toString() }
        // "Talking to Metzli, Teokan of Ranul" says "Farewell." twice.
        val twice = QuestSpecs.resumeErrors(spec("section = \"Talking to Metzli, Teokan of Ranul\"\nfrom = \"Farewell.\""), dialogue)
        assertTrue(twice.singleOrNull()?.contains("says it 2 times") == true) { twice.toString() }
    }

    @Test
    fun `marks may only set the stage, and marks or from need a section`() {
        for (bad in listOf("[\"give:coins\"]", "[\"set_state:32\", \"complete\"]", "[]")) {
            val error = assertThrows<QuestSpecException>(bad) { spec("$twins\nmarks = { \"You killed him!\" = $bad }") }
            assertTrue("may only set_state" in error.message.orEmpty()) { error.message.orEmpty() }
        }
        for (bare in listOf("marks = { \"You killed him!\" = [\"set_state:32\"] }", "from = \"You killed him!\"")) {
            val error = assertThrows<QuestSpecException>(bare) { spec("then = [\"set_state:34\"]\n$bare") }
            assertTrue("need a section" in error.message.orEmpty()) { error.message.orEmpty() }
        }
    }

    @Test
    fun `from picks the section up at its line and goes on as the section would`() {
        fun texts(nodes: List<QuestDialogue.Node>): List<String> =
            nodes.flatMap { n -> listOfNotNull((n as? QuestDialogue.Node.Line)?.text) + texts(n.children) }
        val judged = texts(dialogue.from("Talking to the Tullus twins (2)", "You killed him!"))
        assertEquals("You killed him!", judged.first())
        assertEquals("Alright, I'll go and see Regulus.", judged.last())
        assertTrue("Velam, step forward." !in judged) { judged.toString() }
        // Inside an option: the rest of that branch, never the other option's ("No.") lines.
        val started =
            texts(dialogue.from("Talking to either Ennius or Furia Tullus", "Hey I recognise you two! You were part of the delegation to Varrock!"))
        assertEquals("Indeed.", started.last())
        assertTrue("Er... I'll leave you to it." !in started) { started.toString() }
        assertTrue("Is this the one?" !in started) { started.toString() }
    }

    @Test
    fun `an until line said once at the top is fine, said nowhere, twice or inside a menu is refused`() {
        assertEquals(emptyList<String>(), QuestSpecs.resumeErrors(spec("$twins\nuntil = \"You killed him!\""), dialogue))
        val none = QuestSpecs.resumeErrors(spec("$twins\nuntil = \"Farewell.\""), dialogue)
        assertTrue(none.singleOrNull()?.contains("says it 0 times") == true) { none.toString() }
        val twice = QuestSpecs.resumeErrors(spec("section = \"Talking to Metzli, Teokan of Ranul\"\nuntil = \"Farewell.\""), dialogue)
        assertTrue(twice.singleOrNull()?.contains("says it 2 times") == true) { twice.toString() }
        // Said once, but under an option: stopping there would cut the menu in half.
        val nested =
            QuestSpecs.resumeErrors(
                spec("section = \"Talking to either Ennius or Furia Tullus\"\nuntil = \"Hey I recognise you two! You were part of the delegation to Varrock!\""),
                dialogue,
            )
        assertTrue(nested.singleOrNull()?.contains("inside a menu or branch") == true) { nested.toString() }
    }

    @Test
    fun `until needs a section and can't be set with from`() {
        val bare = assertThrows<QuestSpecException> { spec("then = [\"set_state:34\"]\nuntil = \"You killed him!\"") }
        assertTrue("need a section" in bare.message.orEmpty()) { bare.message.orEmpty() }
        val both = assertThrows<QuestSpecException> { spec("$twins\nfrom = \"Velam, step forward.\"\nuntil = \"You killed him!\"") }
        assertTrue("from and until both set" in both.message.orEmpty()) { both.message.orEmpty() }
    }

    @Test
    fun `before takes where the chat happens, and only with a section`() {
        val ok = spec("$twins\nbefore = [\"tele:3222,3480,0\", \"mes:You enter.\"]")
        assertEquals(listOf("tele:3222,3480,0", "mes:You enter."), ok.talks.single().rules.single().before)
        // A stage move or an item before the chat could be lost by closing it: refused.
        for (bad in listOf("set_state:30", "give:coins", "take:coins", "hook:x", "section:Talking to the Tullus twins (2)")) {
            val error = assertThrows<QuestSpecException>(bad) { spec("$twins\nbefore = [\"$bad\"]") }
            assertTrue("before '$bad': only" in error.message.orEmpty()) { error.message.orEmpty() }
        }
        val bare = assertThrows<QuestSpecException> { spec("then = [\"set_state:34\"]\nbefore = [\"tele:3222,3480,0\"]") }
        assertTrue("before needs a section" in bare.message.orEmpty()) { bare.message.orEmpty() }
    }

    @Test
    fun `until stops the section after its line`() {
        val texts = dialogue.until("Talking to the Tullus twins (2)", "You killed him!").mapNotNull { (it as? QuestDialogue.Node.Line)?.text }
        assertEquals("You killed him!", texts.last())
        assertTrue("Velam, step forward." in texts) { texts.toString() }
        assertTrue("Alright, I'll go and see Regulus." !in texts) { texts.toString() }
    }
}
