package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.toweroflife.TowerOfLife
import org.rsmod.content.quests.toweroflife.TowerOfLife.Companion.TOWER_OF_LIFE
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.util.UncheckedType

/**
 * Regression (Ryan 2026-11-29): `::questcomplete tower of life` gave no builder's outfit. The
 * outfit and xp now come from ToL's QuestRewards grant, which both the real ending and the command
 * run: each missing piece is given, none is duplicated (a playthrough already gathered them).
 */
@OptIn(UncheckedType::class)
@Execution(ExecutionMode.SAME_THREAD)
class TowerOfLifeRewardsTest {
    private val pieces =
        listOf(
            "tol_player_construction_hardhat",
            "tol_player_construction_shirt",
            "tol_player_construction_trousers",
            "tol_player_construction_boots",
        )

    @Test
    fun GameTestState.`the reward grant gives the whole builder's outfit`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null, TowerOfLife::class) { deps ->
            player.clearInv()
            deps.protectedAccess.launch(player) { with(QuestRewards) { grant(TOWER_OF_LIFE) } }
            advance()
            for (piece in pieces) {
                val id = PlaythroughNames.obj(piece)
                assertEquals(1, player.inv.count { it?.id == id }, "$piece in the inventory")
            }
        }
    }

    @Test
    fun GameTestState.`a piece already owned in the bank is not given again`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null, TowerOfLife::class) { deps ->
            player.clearInv()
            val hat = PlaythroughNames.obj(pieces[0])
            deps.protectedAccess.launch(player) {
                bank[0] = InvObj(hat, 1)
                with(QuestRewards) { grant(TOWER_OF_LIFE) }
            }
            advance()
            assertTrue(player.inv.none { it?.id == hat }, "the banked hard hat must not be duplicated")
            val shirt = PlaythroughNames.obj(pieces[1])
            assertTrue(player.inv.any { it?.id == shirt }, "the missing shirt is still given")
        }
    }
}
