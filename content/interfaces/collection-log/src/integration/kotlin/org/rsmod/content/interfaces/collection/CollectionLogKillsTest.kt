package org.rsmod.content.interfaces.collection

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.KillCounts
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc

/**
 * The collection log counts a kill under the npc's name in lower case (the boss kill count's key). A multinpc base the
 * cache leaves nameless (the Blue Moon's pmoon_boss_blue_moon: "null") counts under its first named child's name, the
 * one players see ("Blue Moon").
 */
@Execution(ExecutionMode.SAME_THREAD)
class CollectionLogKillsTest {
    @Test
    fun GameTestState.`a nameless multinpc's kill counts under its child's name`() =
        runGameTest(CollectionLogScript::class) {
            kill("pmoon_boss_blue_moon")
            assertEquals(1, player.collectionLog.kills["blue moon"]) { "kills: ${player.collectionLog.kills}" }
            assertEquals(null, player.collectionLog.kills["null"]) { "counted as null: ${player.collectionLog.kills}" }
        }

    @Test
    fun GameTestState.`a named npc's kill counts under its own name`() =
        runGameTest(CollectionLogScript::class) {
            kill("goblin_armed")
            assertEquals(1, player.collectionLog.kills["goblin"]) { "kills: ${player.collectionLog.kills}" }
        }

    /** A form a registered filter keeps out (Dragon Slayer II's Vorkath beside the boss's) counts nowhere. */
    @Test
    fun GameTestState.`a kill a kill-count filter refuses isn't counted`() =
        runGameTest(CollectionLogScript::class) {
            KillCounts.register { it.type.internalName != "goblin_armed" }
            kill("goblin_armed")
            assertEquals(null, player.collectionLog.kills["goblin"]) { "kills: ${player.collectionLog.kills}" }
        }

    private fun GameTestScope.kill(name: String) {
        val type = npcTypes.values.first { it.internalName == name }
        eventBus.publish(NpcKilledEvent(Npc(type, player.coords), player))
        advance(ticks = 1)
    }
}
