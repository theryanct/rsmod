package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.plaguecity.PlagueCity
import org.rsmod.content.quests.plaguecity.PlagueCity.Companion.PLAGUE_CITY
import org.rsmod.game.inv.InvObj

/**
 * Reading Plague City's scroll learns Ardougne Teleport (30). Saves that finished under the old
 * code sit at 29 with the scroll used up: the login migration learns it for them. A save still
 * holding the scroll stays at 29 until the scroll is read. (Called directly: the runner's relog
 * step rejects any varp a login changes.)
 */
@Execution(ExecutionMode.SAME_THREAD)
class PlagueCityScrollMigrationTest {
    @Test
    fun GameTestState.`a finished save without the scroll learns ardougne teleport`() =
        runGameTest {
            player.clearInv()
            player.setQuestState(PLAGUE_CITY, PlagueCity.COMPLETE)
            PlagueCity.migrateScrollRead(player)
            assertEquals(PlagueCity.SCROLL_READ, player.questState(PLAGUE_CITY))
        }

    @Test
    fun GameTestState.`a finished save still holding the scroll stays until it is read`() =
        runGameTest {
            player.clearInv()
            player.inv[0] = InvObj(firstObjType { it.internalName == "ardougnescroll" })
            player.setQuestState(PLAGUE_CITY, PlagueCity.COMPLETE)
            PlagueCity.migrateScrollRead(player)
            assertEquals(PlagueCity.COMPLETE, player.questState(PLAGUE_CITY))
        }

    @Test
    fun GameTestState.`an unfinished save is left alone`() =
        runGameTest {
            player.clearInv()
            player.setQuestState(PLAGUE_CITY, PlagueCity.COMPLETE - 1)
            PlagueCity.migrateScrollRead(player)
            assertEquals(PlagueCity.COMPLETE - 1, player.questState(PLAGUE_CITY))
        }
}
