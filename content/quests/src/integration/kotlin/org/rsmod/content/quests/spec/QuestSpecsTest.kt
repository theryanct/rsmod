package org.rsmod.content.quests.spec

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rsmod.content.quests.framework.spec.QuestSpecException
import org.rsmod.content.quests.framework.spec.QuestSpecs

/**
 * Every quest spec (the .toml files in content/quests/specs) loads (schema version, built vocabulary, named
 * sets), and every transcript section, `cond` and option it names is in its `.dialogue` file.
 */
class QuestSpecsTest {
    @Test
    fun `every spec loads and names only real transcript lines`() {
        val specs = specsDir().listFiles { f -> f.name.endsWith(".toml") }.orEmpty().sortedBy { it.name }
        assertTrue(specs.isNotEmpty()) { "no specs in ${specsDir().absolutePath}" }
        val problems = ArrayList<String>()
        for (file in specs) {
            val key = file.name.removeSuffix(".toml")
            val spec =
                try {
                    QuestSpecs.load(key)
                } catch (e: QuestSpecException) {
                    problems += e.message.orEmpty()
                    continue
                }
            val dialogue = dialogueFile(spec.dialogue)
            if (dialogue == null) {
                problems += "$key: no ${spec.dialogue}.dialogue under src/main/resources"
                continue
            }
            val lines = dialogue.readLines().map { it.split('\t') }
            val sections = lines.filter { it.getOrNull(1) == "section" }.mapNotNull { it.getOrNull(2) }.toSet()
            val conds = lines.filter { it.getOrNull(1) == "cond" }.mapNotNull { it.getOrNull(2) }.toSet()
            val options = lines.filter { it.getOrNull(1) == "option" }.mapNotNull { it.getOrNull(2) }.toSet()
            val ruleLists = spec.talks.map { it.rules } + spec.interacts.map { it.rules }
            for (rules in ruleLists) {
                for (rule in rules) {
                    val named = listOfNotNull(rule.section) +
                        (rule.then + rule.after.flatMap { it.actions })
                            .filter { it.startsWith("section:") }
                            .map { it.removePrefix("section:") }
                    for (s in named) if (s !in sections) problems += "$key: no section '$s' in ${dialogue.name}"
                }
            }
            spec.requirements.refuse?.let {
                if (it !in sections) problems += "$key: no refuse section '$it' in ${dialogue.name}"
            }
            for (talk in spec.talks) {
                for (c in talk.conditions.keys) if (c !in conds) problems += "$key: no cond '$c' in ${dialogue.name}"
                for (o in talk.options.keys) if (o !in options) problems += "$key: no option '$o' in ${dialogue.name}"
            }
        }
        assertTrue(problems.isEmpty()) { problems.joinToString("\n") }
    }

    @Test
    fun `vocabulary the runner doesn't build fails the load`() {
        val spec =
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
            [[talk]]
            npcs = ["wizard_mizgog_quest"]
            [[talk.rules]]
            when = ["moon_is_full"]
            section = "Talking to Wizard Mizgog"
            """.trimIndent()
        val error = assertThrows<QuestSpecException> { QuestSpecs.parseText("x", spec) }
        assertTrue("moon_is_full" in error.message.orEmpty()) { error.message.orEmpty() }
    }

    @Test
    fun `v4 reads requirements combat and item-on-item interacts`() {
        val spec = QuestSpecs.parseText("x", v4Spec("""obj = "spade"
            use = ["bucket_empty"]"""))
        assertEquals(85, spec.requirements.combat)
        assertEquals("spade", spec.interacts.single().obj)
        val withOp = assertThrows<QuestSpecException> { QuestSpecs.parseText("x", v4Spec("""obj = "spade"
            op = "Dig"""")) }
        assertTrue("obj takes use" in withOp.message.orEmpty()) { withOp.message.orEmpty() }
        val twoTargets = assertThrows<QuestSpecException> { QuestSpecs.parseText("x", v4Spec("""obj = "spade"
            loc = "fountain"
            use = ["bucket_empty"]""")) }
        assertTrue("exactly one of loc / npc / obj" in twoTargets.message.orEmpty()) { twoTargets.message.orEmpty() }
    }

    private fun v4Spec(interact: String): String =
        """
        schema_version = 4
        [quest]
        key = "x"
        name = "X"
        wiki_page = "X"
        varp = "imp"
        complete = 2
        quest_points = 1
        scroll_obj = "amulet_of_accuracy"
        dialogue = "imp_catcher"
        [requirements]
        combat = 85
        [[interact]]
        $interact
        [[interact.rules]]
        when = ["not_started"]
        start = true
        then = ["mes:Authored test line."]
        """.trimIndent()

    private fun specsDir(): File =
        listOf(File("specs"), File("content/quests/specs")).firstOrNull { it.isDirectory } ?: File("specs")

    private fun dialogueFile(name: String): File? {
        val root =
            listOf(File("src/main/resources"), File("content/quests/src/main/resources")).firstOrNull { it.isDirectory }
                ?: return null
        return root.walkTopDown().firstOrNull { it.isFile && it.name == "$name.dialogue" }
    }
}
