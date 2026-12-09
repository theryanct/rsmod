package org.rsmod.content.quests.dreammentor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node

/**
 * Cyrisus' spirit talks run one conversation at a time out of the transcript's "Possible
 * conversations" (DreamMentorHooks.conversations). The Wiki markup there is uneven (a stage note
 * before the first menu, an option without its menu title, a line one level too deep), so pin the
 * split: 14 conversations (dream_spirit_ques has 4 bits), each a menu with exactly one positive answer.
 */
class DreamMentorConversationsTest {
    private val dialogue = QuestDialogue.load(DreamMentorHooks::class.java, DreamMentorHooks.DIALOGUE)

    @Test
    fun `possible conversations split into 14 menus`() {
        val sets = DreamMentorHooks.conversations(dialogue)
        assertEquals(14, sets.size)
        for ((i, set) in sets.withIndex()) {
            assertTrue(set.first() is Node.Select, "conversation $i starts with its menu")
            assertTrue(set.count { it is Node.Option } >= 2, "conversation $i offers a choice")
        }
    }

    @Test
    fun `every conversation has exactly one positive answer`() {
        val sets = DreamMentorHooks.conversations(dialogue)
        val positives = sets.map { set -> labels(set).count { it in DreamMentorHooks.POSITIVE } }
        assertEquals(List(sets.size) { 1 }, positives)
        val all = sets.flatMap { labels(it) }.toSet()
        assertEquals(emptySet<String>(), DreamMentorHooks.POSITIVE - all, "positive answers not in the transcript")
    }

    private fun labels(nodes: List<Node>): List<String> =
        nodes.flatMap { node -> (if (node is Node.Option) listOf(node.label) else emptyList()) + labels(node.children) }
}
