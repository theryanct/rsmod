package org.rsmod.content.quests.losttribe

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node

/**
 * Audit B2-20: the transcript heading "Talking to the NPC who saw the goblin" was lost (R1), so the
 * witness account ran on inside "Asking Donie or Gee" and a non-witness Donie or Gee recited the
 * goblin sighting. Their own section must hold no witness line; the account lives in its section.
 */
class LostTribeWitnessDialogueTest {
    private val dialogue = QuestDialogue.load(LostTribe::class.java, "lost_tribe")

    @Test
    fun `a non-witness Donie or Gee doesn't tell the goblin account`() {
        val speakers = lines(dialogue.section("Asking Donie or Gee")).map { it.speaker }.toSet()
        assertEquals(setOf("Donie/Gee", "Player"), speakers)
    }

    @Test
    fun `the witness account is its own section`() {
        val account = lines(dialogue.section(LostTribe.WITNESS_SECTION)).filter { it.speaker == "NPC" }
        assertTrue(account.any { it.text.startsWith("Last night I was in the kitchen") })
    }

    private fun lines(nodes: List<Node>): List<Node.Line> =
        nodes.flatMap { node -> listOfNotNull(node as? Node.Line) + lines(node.children) }
}
