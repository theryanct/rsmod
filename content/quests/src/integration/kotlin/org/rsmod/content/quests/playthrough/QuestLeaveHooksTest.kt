package org.rsmod.content.quests.playthrough

import java.util.Collections
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestLeaveHooks
import org.rsmod.content.quests.framework.spec.QuestLeaveHooks.Moment
import org.rsmod.content.quests.framework.spec.QuestLeaveHooksScript
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

/**
 * `[quest.leave_hooks]` (QUEST_SCHEMA.md) as the game runs them: each of a logout, a login and a death runs a hook once;
 * a quest without the key has none; a hook that throws or sets a stage stops no logout, login or respawn, and its
 * stage is put back. The voyage's own use is Ds2VoyagePlaythroughTest's.
 *
 * Same-thread: [QuestLeaveHooks] is global.
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestLeaveHooksTest {
    @AfterEach
    fun reset() {
        for (name in listOf(COUNTS, THROWS, SETS_STAGE)) QuestLeaveHooks.remove(IMP_CATCHER, name)
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`a logout, a login and a death each run a leave hook once`() {
        val seen = Collections.synchronizedList(ArrayList<Moment>())
        runPlaythrough(
            playthrough(IMP_CATCHER, *SCRIPTS) {
                combat = true
                server("a quest without the key has no leave hook") { _ ->
                    check(QuestLeaveHooks.registered(IMP_CATCHER).isEmpty()) { "Imp Catcher has ${QuestLeaveHooks.registered(IMP_CATCHER)}" }
                }
                server("a counting leave hook") { _ -> QuestLeaveHooks.register(QuestLeaveHooks.Entry(IMP_CATCHER, COUNTS, { true }) { _, moment -> seen += moment }) }
                relog()
                server("a relog: one logout, then one login") { _ -> check(seen == listOf(Moment.Logout, Moment.Login)) { "ran on $seen" } }
                server("a hit nobody survives") { player -> player.queueHit(1, HitType.Typeless, FATAL) }
                idle(DEATH_TICKS)
                server("a death: once more") { _ -> check(seen == listOf(Moment.Logout, Moment.Login, Moment.Death)) { "ran on $seen" } }
            }
        )
    }

    @Test
    fun GameTestState.`a leave hook that throws or sets a stage stops no logout and no respawn`() {
        runPlaythrough(
            playthrough(IMP_CATCHER, *SCRIPTS) {
                combat = true
                server("a leave hook that throws, and one that sets the stage") { _ ->
                    QuestLeaveHooks.register(QuestLeaveHooks.Entry(IMP_CATCHER, THROWS, { true }) { _, moment -> error("a broken leave hook on $moment") })
                    QuestLeaveHooks.register(QuestLeaveHooks.Entry(IMP_CATCHER, SETS_STAGE, { true }) { player, _ -> player.setQuestState(IMP_CATCHER, 1) })
                }
                standAt(AWAY, teleport = true)
                relog()
                expectNear(AWAY, radius = 0)
                expectState(0)
                server("a hit nobody survives") { player -> player.queueHit(1, HitType.Typeless, FATAL) }
                idle(DEATH_TICKS)
                server("respawned in full, away from the death") { player ->
                    check(player.hitpoints == player.baseHitpointsLvl) { "hitpoints ${player.hitpoints} after the death" }
                    check(player.coords.chebyshevDistance(AWAY) > RESPAWN_FAR) { "still at ${player.coords}" }
                }
                expectState(0)
            }
        )
    }

    /** An Error (not an Exception) after the hook set a stage: the stage is put back and the death's restore still runs. */
    @Test
    fun GameTestState.`a leave hook that throws an error after setting a stage still lets the death restore the stats`() {
        val ran = Collections.synchronizedList(ArrayList<Moment>())
        runPlaythrough(
            playthrough(IMP_CATCHER, *SCRIPTS) {
                combat = true
                server("a leave hook that sets the stage, then throws an Error") { _ ->
                    QuestLeaveHooks.register(
                        QuestLeaveHooks.Entry(IMP_CATCHER, THROWS, { true }) { player, moment ->
                            player.setQuestState(IMP_CATCHER, 1)
                            throw Error("a broken leave hook on $moment")
                        }
                    )
                    QuestLeaveHooks.register(QuestLeaveHooks.Entry(IMP_CATCHER, COUNTS, { true }) { _, moment -> ran += moment })
                }
                standAt(AWAY, teleport = true)
                server("a hit nobody survives") { player -> player.queueHit(1, HitType.Typeless, FATAL) }
                idle(DEATH_TICKS)
                server("respawned in full, the stage put back, the other hook run") { player ->
                    check(player.hitpoints == player.baseHitpointsLvl) { "hitpoints ${player.hitpoints} after the death" }
                    check(player.coords.chebyshevDistance(AWAY) > RESPAWN_FAR) { "still at ${player.coords}" }
                    check(ran == listOf(Moment.Death)) { "the other hook ran on $ran" }
                }
                expectState(0)
                relog()
                expectState(0)
            }
        )
    }

    companion object {
        val SCRIPTS = arrayOf(ImpCatcher::class, QuestLeaveHooksScript::class, PlayerDeathScript::class)
        const val COUNTS = "test_counts"
        const val THROWS = "test_throws"
        const val SETS_STAGE = "test_sets_stage"
        const val FATAL = 1000
        const val DEATH_TICKS = 12
        const val RESPAWN_FAR = 50
        /** Varrock square: far from where a death puts you. */
        val AWAY = CoordGrid(3213, 3428, 0)
    }
}
