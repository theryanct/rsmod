package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.recruitmentdrive.RecruitmentDrive.Companion.RECRUITMENT_DRIVE
import org.rsmod.content.quests.wanted.Wanted
import org.rsmod.content.quests.wanted.Wanted.Companion.WANTED

/**
 * QUEST BLOCK 4 (HandIns): Use-item-on-npc runs the same hand-in as Talk-to. Example migration:
 * Wanted!'s Sir Amik (Asgarnian Ale). Before the block, using the ale on him said "Nothing
 * interesting happens" (handin_use_on.py PENDING row).
 */
@Execution(ExecutionMode.SAME_THREAD)
class HandInsBlockTest {
    @Test
    fun GameTestState.`using the ale on sir amik hands it in like talking does`() =
        runPlaythrough(
            playthrough(WANTED, Wanted::class) {
                completeOtherQuest(RECRUITMENT_DRIVE)
                forceState(Wanted.AMIK_VISITED)
                setVarbit("wanted_joke_option", 1)
                give("asgarnian_ale")
                useOnNpc("asgarnian_ale", "sir_amik_varze", at = AMIK)
                expectNotCarrying("asgarnian_ale")
            }
        )

    /** The Talk-to route still works and takes the same item (same handler). */
    @Test
    fun GameTestState.`talking to sir amik with the ale hands it in`() =
        runPlaythrough(
            playthrough(WANTED, Wanted::class) {
                completeOtherQuest(RECRUITMENT_DRIVE)
                forceState(Wanted.AMIK_VISITED)
                setVarbit("wanted_joke_option", 1)
                give("asgarnian_ale")
                talk("sir_amik_varze", at = AMIK)
                expectNotCarrying("asgarnian_ale")
            }
        )

    /** Without Recruitment Drive, Amik won't start Wanted!: using the ale doesn't bypass that. */
    @Test
    fun GameTestState.`using the ale before the requirements does not hand it in`() =
        runPlaythrough(
            playthrough(WANTED, Wanted::class) {
                forceState(Wanted.AMIK_VISITED)
                setVarbit("wanted_joke_option", 1)
                give("asgarnian_ale")
                useOnNpc("asgarnian_ale", "sir_amik_varze", at = AMIK, expectDialogue = false)
                expectCarrying("asgarnian_ale")
            }
        )

    private companion object {
        val AMIK = coords("2_46_52_16_9")
    }
}
