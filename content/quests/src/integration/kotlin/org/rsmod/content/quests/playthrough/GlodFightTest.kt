package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.grimtales.GrimTalesBeanstalk
import org.rsmod.game.hit.HitType

/**
 * Glod (boss spec glod): his old hand-written turns now come from the spec's hook glod_turn. On his first attack he calls
 * on the gods and gains Attack and Strength (Wiki, Transcript); his blows reach 25 at most (Wiki).
 */
@Execution(ExecutionMode.SAME_THREAD)
class GlodFightTest {
    @Test
    fun GameTestState.`Glod boosts himself on his first attack and hits 25 at most`() =
        FinaleHits.recorded { hits ->
            onBossField(GLOD, GrimTalesBeanstalk::class) { boss ->
                val attack = boss.attackLvl
                val messages = ArrayList<String>()
                fightsPlayer(boss, ticks = 200) {
                    messages += client.filterIsInstance<MessageGame>().map { it.message }
                    false
                }
                assertTrue(messages.any { "more Strength and Attack power" in it }, "the boost's message: $messages")
                assertTrue(boss.attackLvl > attack, "Attack from $attack to ${boss.attackLvl}")
                val blows = hits.all.filter { it.type == HitType.Melee }.map { it.damage }
                assertTrue(blows.size >= 10, "his blows: ${hits.all}")
                assertTrue(blows.all { it <= 25 }, "25 at most: $blows")
            }
        }

    private companion object {
        const val GLOD = "grim_glod"
    }
}
