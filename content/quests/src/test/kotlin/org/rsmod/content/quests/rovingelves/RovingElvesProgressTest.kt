package org.rsmod.content.quests.rovingelves

import org.junit.jupiter.api.Test
import org.rsmod.content.quests.framework.pinned

/**
 * The one progress number Roving Elves saves in Kotlin means what Quest Helper's RovingElves.java says: the step the player
 * does next. The spec (roving_elves.toml) sets the others: tools/quest-check/progress_tests_allow.tsv lists them.
 */
class RovingElvesProgressTest {
    @Test
    fun `roving elves' kotlin follows quest helper`() = pinned("rovingelves", RovingElvesHooks.PLANTED to "returnToIslwyn")
}
