package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.fightarena.FightArena
import org.rsmod.content.quests.fightarena.FightArena.Companion.FIGHT_ARENA
import org.rsmod.content.quests.gertrudescat.GertrudesCat
import org.rsmod.content.quests.gertrudescat.GertrudesCat.Companion.GERTRUDES_CAT
import org.rsmod.map.CoordGrid

/**
 * QH wiring sweep (rsmod-backlog #1085), kind 3, group 3: a click that is wrong for the quest's
 * state used to return silently. Each case clicks before the quest has reached its state (the
 * quest not started) and expects the reply a player sees, not nothing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WrongStateClickGroup3Test {
    @Test
    fun GameTestState.`fight arena cell keys on sammys cell too early say nothing happens`() =
        runPlaythrough(
            playthrough(FIGHT_ARENA, FightArena::class) {
                give("khazard_cellkeys")
                useOnLoc("khazard_cellkeys", "arena_jeremydoor", near = CoordGrid(2616, 3168, 0), radius = 3)
                expectMessage(NOTHING)
                expectCarrying("khazard_cellkeys")
            }
        )

    @Test
    fun GameTestState.`gertrudes cat returning a kitten too early says nothing happens`() =
        runPlaythrough(
            playthrough(GERTRUDES_CAT, GertrudesCat::class) {
                give("gertrudekittens")
                useOnNpc("gertrudekittens", "gertrudescat", at = coords("1_51_54_46_52"), expectDialogue = false)
                expectMessage(NOTHING)
                expectCarrying("gertrudekittens")
            }
        )

    private companion object {
        const val NOTHING = "Nothing interesting happens."
    }
}
