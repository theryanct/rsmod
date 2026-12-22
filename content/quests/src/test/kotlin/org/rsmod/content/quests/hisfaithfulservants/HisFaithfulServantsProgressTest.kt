package org.rsmod.content.quests.hisfaithfulservants

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned
import org.rsmod.content.quests.framework.spec.QuestSpecs

/**
 * His Faithful Servants' saved progress numbers mean what Quest Helper's say. The spec writes them: the Strange Old
 * Man's first talk sets [HisFaithfulServants.STARTED] (kill the six brothers, search the chest), handing in the icon
 * completes it. Quest Helper's 4 is treated like 2 (no source for what sets it); its 6 and 8 are resume points of an
 * interrupted hand-in, where ours restarts the talk (HisFaithfulServantsPartsTest, rsmod-backlog#1431):
 * progress_tests_allow.tsv. HisFaithfulServantsPlaythroughTest reaches both our numbers in game.
 */
class HisFaithfulServantsProgressTest {
    @Test
    fun `the strange old man's start follows quest helper`() =
        pinned("hisfaithfulservants", HisFaithfulServants.STARTED to "searchChest")

    @Test
    fun `the spec sets the pinned number`() {
        val spec = QuestSpecs.load(HisFaithfulServants.SPEC)
        val starts = spec.talks.flatMap { it.rules }.filter { it.start }.flatMap { it.then }
        assertEquals(listOf("set_state:${HisFaithfulServants.STARTED}"), starts)
    }
}
