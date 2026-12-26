package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.dragonslayer2.Ds2Dream
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType

/** Robert the Strong's fight (Wiki "Dragon Slayer II", spec robert_the_strong). Hiding behind a pillar: BossToolkitKeysTest. */
@Execution(ExecutionMode.SAME_THREAD)
class RobertTheStrongFightTest {
    /** Wiki: the special comes "approximately every twenty-five seconds"; estimate: 9 arrows, never as his first attack. */
    @Test
    fun GameTestState.`his strong arrow comes only after nine arrows, also as the fight opens`() =
        FinaleHits.recorded { hits ->
            withHim { boss ->
                var before = -1
                val seen =
                    fightsPlayer(boss, ticks = 80) {
                        if (before < 0 && STRONG_ARROW in hits.specials) before = hits.all.size
                        before >= 0
                    }
                assertTrue(before >= 0, "no strong arrow in 80 ticks: $seen")
                assertEquals(9, before, "his attacks before the first strong arrow: ${hits.all.map { it.damage }}")
                assertTrue(hits.all.all { it.type == HitType.Ranged }, "only ranged: ${hits.all.map { it.type }}")
            }
        }

    /** Wiki: "a purple arrow ... which will deal 50+ damage and deactivate any current prayer(s) if it hits". */
    @Test
    fun GameTestState.`out in the open his strong arrow hits 50 through Protect from Missiles and turns it off`() =
        FinaleHits.recorded { hits ->
            withHim { boss ->
                VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
                var on = true
                val seen =
                    fightsPlayer(boss, ticks = 80) {
                        // His plain arrows don't turn it off: until the strong arrow it stays on.
                        if (STRONG_ARROW !in hits.specials) on = on && player.vars[varbits.protect_from_missiles] == 1
                        player.vars[varbits.protect_from_missiles] == 0
                    }
                assertTrue(on, "the prayer went off before his strong arrow")
                assertEquals(0, player.vars[varbits.protect_from_missiles], "the prayer after his strong arrow: $seen")
                assertTrue(hits.all.any { it.damage == 50 }, "no hit of 50: ${hits.all.map { it.damage }}")
            }
        }

    private fun GameTestState.withHim(block: GameTestScope.(Npc) -> Unit) =
        onBossField(ROBERT, Ds2Dream::class, distance = 5, block)

    private companion object {
        const val ROBERT = "dream_robert_combat"
        const val STRONG_ARROW = "robert_the_strong:strong_arrow"
    }
}
