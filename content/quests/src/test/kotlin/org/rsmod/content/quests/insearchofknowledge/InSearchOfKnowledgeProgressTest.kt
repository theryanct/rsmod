package org.rsmod.content.quests.insearchofknowledge

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/**
 * In Search of Knowledge's progress numbers mean what Quest Helper's InSearchOfKnowledge.java says: the step the
 * player does next. The spec (in_search_of_knowledge.toml) runs the hooks that write them; the anchor holds the
 * constants.
 */
class InSearchOfKnowledgeProgressTest {
    @Test
    fun `in search of knowledge follows quest helper`() =
        pinned(
            "insearchofknowledge",
            InSearchOfKnowledge.STARTED to "searchBookcasesForSun",
            InSearchOfKnowledge.HANDED to "talkToLogosia",
        )
}
