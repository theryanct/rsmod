package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.grandtree.GrandTree
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.IN_AID_OF_THE_MYREQUE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyrequeTomb
import org.rsmod.content.quests.losttribe.LostTribe
import org.rsmod.content.quests.losttribe.LostTribe.Companion.LOST_TRIBE
import org.rsmod.map.CoordGrid

/**
 * QH wiring sweep (rsmod-backlog #1085), kind 3, group 4: a click that is wrong for the quest's
 * state used to return silently. Each case clicks before the quest has reached its state (the
 * quest not started) and expects the reply a player sees, not nothing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WrongStateClickGroup4Test {
    @Test
    fun GameTestState.`grand tree a twig on a pillar too early says nothing happens`() =
        runPlaythrough(
            playthrough(GRAND_TREE, GrandTree::class) {
                give("grandtree_twigt")
                useOnLoc("grandtree_twigt", "grandtree_pillart", near = CoordGrid(2486, 3464, 2), radius = 8)
                expectMessage(NOTHING)
                expectCarrying("grandtree_twigt")
            }
        )

    @Test
    fun GameTestState.`in aid of the myreque a hammer on the boards too early says nothing happens`() =
        runPlaythrough(
            playthrough(IN_AID_OF_THE_MYREQUE, InAidOfTheMyrequeTomb::class) {
                give("hammer")
                useOnLoc("hammer", "burgh_ivandis_boardedupdoor", near = InAidOfTheMyrequeTomb.BOARDS, radius = 1)
                expectMessage(NOTHING)
                expectVarbit("ivandis_tomb_boards", 0)
            }
        )

    @Test
    fun GameTestState.`lost tribe a pickaxe on the rubble too early says nothing happens`() =
        runPlaythrough(
            playthrough(LOST_TRIBE, LostTribe::class) {
                give("bronze_pickaxe")
                useOnLoc("bronze_pickaxe", "lost_tribe_cellar_hole_blocking", near = CoordGrid(3220, 9618, 0), radius = 4)
                expectMessage(NOTHING)
            }
        )

    private companion object {
        const val NOTHING = "Nothing interesting happens."
    }
}
