package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.KandarinHardScript
import org.rsmod.content.quests.curseoftheemptylord.CurseOfTheEmptyLord
import org.rsmod.content.quests.curseoftheemptylord.CurseOfTheEmptyLord.Companion.CURSE_OF_THE_EMPTY_LORD
import org.rsmod.content.quests.playthrough.spec.runSpecPlaythrough

/**
 * Curse of the Empty Lord on sequence 3, start to end: Rennard in the Big Heist Lodge, Kharrim in the Lava Maze,
 * Lennissa by the Gnome Stronghold ball field, Dhalak upstairs in the Falador Party Room, Viggora in the Edgeville
 * Dungeon. Its own class, so strict walks it (one test per class).
 */
@Execution(ExecutionMode.SAME_THREAD)
class CurseOfTheEmptyLordSequence3PlaythroughTest : CotelRoute() {
    @Test
    fun GameTestState.`curse of the empty lord sequence 3 playthrough`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class) {
            ready(sequence = 3)
            story("secret_ghost1", VALDEZ, state = 1, piece = "secret_ghost_top", backstory = 1)
            story("secret_ghost4", RENNARD_3, state = 2, piece = "secret_ghost_gloves", backstory = 2)
            story("secret_ghost10", KHARRIM_3, state = 3, piece = "secret_ghost_boots", backstory = 3)
            story("secret_ghost13", LENNISSA_3, state = 4, piece = "secret_ghost_bottom", backstory = 4)
            story("secret_ghost7", DHALAK_3, state = 5, piece = "secret_ghost_hat", backstory = 5)
            talk("secret_ghost16", options = listOf(STORY), at = VIGGORA_3)
            expectComplete()
            expectCarrying("secret_ghost_cloak")
        }
}
