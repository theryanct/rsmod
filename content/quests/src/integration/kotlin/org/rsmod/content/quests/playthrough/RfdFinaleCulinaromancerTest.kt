package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.enterArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.finale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.readyForFinale
import org.rsmod.content.quests.recipefordisaster.finale.CulinaromancerFight
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The last fight and the end of the quest. His five minions are set as beaten at the start of every
 * test here.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdFinaleCulinaromancerTest {
    @Test
    fun GameTestState.`beating him completes the quest, pays the lamp and leaves the arena`() =
        finale(CulinaromancerFight::class) {
            combat = true
            readyForFinale(beaten = 5)
            enterArena()
            expectNpc("hundred_culinaromancer_final", near = RfdFinale.BOSS_POST, radius = 10)
            fightToDeath(
                "hundred_culinaromancer_final",
                at = RfdFinale.BOSS_POST,
                maxTicks = 1500,
                spawned = true,
                then = emptyList(),
            )
            idle(5)
            expectComplete()
            expectCarrying("hundred_rewardlamp")
            expectNear(RfdFinale.CASTLE_SIDE, radius = 2)
        }

    @Test
    fun GameTestState.`his spell hurts from afar, never for more than 25`() =
        finale(CulinaromancerFight::class, FinaleSight::class) {
            combat = true
            readyForFinale(beaten = 5)
            enterArena()
            var hurt = 0
            val seen = ArrayList<String>()
            server("real hitpoints") { it.setFeature(Feature.InfiniteHealth, false) }
            repeat(20) {
                server("heal") { it.statMap.setCurrentLevel(stats.hitpoints, 99.toByte()) }
                repeat(3) {
                    idle(1)
                    server("look") { seen += FinaleSight.look(it) }
                }
                server("one spell at most") {
                    val lost = 99 - it.hitpoints
                    assertTrue(lost <= 25, "lost $lost in one spell")
                    hurt += lost
                }
            }
            server("some of them landed") { assertTrue(hurt > 0, "no spell landed:\n${seen.joinToString("\n")}") }
        }
}

/** What the last boss is doing, for a failing test's message. */
internal class FinaleSight @Inject constructor(private val npcs: NpcList) : PluginScript() {
    override fun ScriptContext.startup() {
        current = this@FinaleSight
    }

    companion object {
        private lateinit var current: FinaleSight

        fun look(player: Player): String {
            val boss = current.npcs.firstOrNull { it.type.internalName == "hundred_culinaromancer_final" }
            return "player ${player.coords} hp ${player.hitpoints}; boss ${boss?.coords} mode ${boss?.mode} " +
                "reach ${boss?.visType?.attackRange} next ${boss?.actionDelay} now ${boss?.currentMapClock} target ${boss?.interaction}"
        }
    }
}
