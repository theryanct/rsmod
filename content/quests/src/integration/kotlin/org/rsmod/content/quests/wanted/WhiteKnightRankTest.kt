package org.rsmod.content.quests.wanted

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.map.CoordGrid

/** The White Knight kill score (Wiki "White equipment", Knight rankings) and its promotions. */
class WhiteKnightRankTest {
    private val promotions = ArrayList<String>()

    private fun GameTestScope.kill(name: String, times: Int = 1) {
        val type = npcTypes.values.first { it.internalName == name }
        repeat(times) {
            val npc = spawnNpc(SPOT, type)
            eventBus.publish(NpcKilledEvent(npc, player))
            note()
            advance()
            note()
        }
    }

    private fun GameTestScope.note() {
        promotions += client.mapOf<MessageGame, String> { it.message }.filter { it.startsWith("Congratulations! You are now") }
        client.clearOutgoing()
    }

    private fun GameTestScope.score(): Int = WhiteKnightArmoury.score(player)

    @Test
    fun GameTestState.`kills count only once deputised in Wanted`() =
        runGameTest(WhiteKnightArmoury::class) {
            kill("black_knight")
            assertEquals(0, score(), "before Wanted!")
            player.setQuestState(Wanted.WANTED, Wanted.DEPUTISED)
            kill("black_knight")
            kill("elite_dark_warrior_1")
            kill("elite_black_knight_1")
            assertEquals(1 + 6 + 12, score())
            kill("white_knight")
            assertEquals(18, score(), "a White Knight kill takes one off")
        }

    @Test
    fun GameTestState.`each rank is announced once and the score stops at master`() =
        runGameTest(WhiteKnightArmoury::class) {
            player.setQuestState(Wanted.WANTED, Wanted.DEPUTISED)
            WhiteKnightArmoury.add(player, 99)
            kill("black_knight")
            assertEquals(listOf("Congratulations! You are now a White Knight Novice!"), promotions)
            kill("white_knight")
            kill("black_knight")
            assertEquals(1, promotions.size, "no message for regaining a rank")
            WhiteKnightArmoury.add(player, 2_000)
            note()
            assertEquals(1_300, score())
            assertEquals(
                listOf("Novice", "Peon", "Page", "Noble", "Adept", "Master").map { "Congratulations! You are now a White Knight $it!" },
                promotions,
            )
            kill("white_knight")
            assertEquals(1_300, score(), "a Master doesn't lose score")
            assertEquals(WhiteKnightRank.Master, WhiteKnightRank.of(score()))
            assertEquals(null, WhiteKnightRank.of(99))
        }

    private companion object {
        val SPOT = CoordGrid(3221, 3218, 0)
    }
}
