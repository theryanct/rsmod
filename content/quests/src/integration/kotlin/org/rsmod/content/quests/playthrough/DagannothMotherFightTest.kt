package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.barcrawl.Barcrawl.Companion.BARCRAWL
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep.Companion.HORROR_FROM_THE_DEEP
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/** The test world's cave with its real walls, and nobody in it: earlier tests leave the tiles they stood on blocked. */
internal class CaveMap @Inject constructor(private val collision: CollisionFlagMap) : PluginScript() {
    override fun ScriptContext.startup() {
        current = this@CaveMap
    }

    private fun copy(real: CollisionFlagMap) {
        val standing = CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS
        for (x in 2504..2535) {
            for (z in 10000..10031) {
                if (!real.isZoneAllocated(x, z, 0)) continue
                collision.allocateIfAbsent(x, z, 0)
                collision.remove(x, z, 0, standing)
                collision.add(x, z, 0, real[x, z, 0] and standing.inv())
            }
        }
    }

    companion object {
        private lateinit var current: CaveMap

        fun load(real: CollisionFlagMap) = current.copy(real)
    }
}

/**
 * The Dagannoth Mother's fight in Horror from the Deep, in her own cave. Set by hand: the quest's stage, the
 * Barcrawl, level 99 combat stats, no Auto Retaliate, and the player's place at the top of the cave's ladder.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DagannothMotherFightTest {
    /**
     * Next to the player she attacks exactly as she did before she had colours ([BossFightLog]): the same
     * animations, hits, damage and speed. Left out, because it is new: her colours and what she says.
     */
    @Test
    fun GameTestState.next_to_the_player_she_attacks_as_recorded() =
        BossBaseline.check("dagannoth_mother", SERIES.map { fight(it) })

    private fun GameTestState.fight(series: FightSeries): BossFightLog {
        var log: BossFightLog? = null
        mother {
            server("record ${series.name}") {
                val boss = checkNotNull(FinaleSight.npc(MOTHER)) { "the mother isn't here" }
                log = BossFightLog(scope, boss, FightWorld.repo, series, away = emptyList()).record()
            }
        }
        return checkNotNull(log) { "${series.name} wasn't recorded" }
    }

    /** The test world; set at the start of each playthrough (these tests run one at a time). */
    private lateinit var scope: GameTestScope

    /** Down the cave's ladder with the first dagannoth dead: she comes by herself. */
    private fun GameTestState.mother(block: PlaythroughBuilder.() -> Unit) {
        val real = realCollision()
        runPlaythrough(
            playthrough(
                HORROR_FROM_THE_DEEP, HorrorFromTheDeep::class, TempSpawnsScript::class, FinaleSight::class, FightWorld::class,
                CaveMap::class,
            ) {
                timedRun("a logout in the cave takes her away") {
                    combat = true
                    completeOtherQuest(BARCRAWL)
                    forceState(HorrorFromTheDeep.BABY_DEAD)
                    for (stat in listOf("attack", "strength", "defence", "hitpoints", "magic", "ranged")) setLevel(stat, 99)
                    setVarp("option_nodef", 1)
                    // In a new test world's first ticks everyone counts as just out of a fight, and the cave is single combat.
                    idle(20)
                    standAt(LADDER_TOP, teleport = true)
                    locOp(
                        HorrorFromTheDeepPlaythroughTest.CAVE_LADDER, "Climb",
                        near = HorrorFromTheDeepPlaythroughTest.CAVE_LADDER_TOP, radius = 1,
                    )
                    expectNpc(MOTHER, near = HorrorFromTheDeepPlaythroughTest.JOSSIK_CAVE, radius = 8)
                    server("she attacks by herself") { player ->
                        val seen =
                            (1..ATTACKS_WITHIN).map {
                                scope.advance()
                                FinaleSight.look(player, MOTHER)
                            }
                        seen.forEach(::println)
                        val boss = checkNotNull(FinaleSight.npc(MOTHER)) { "the mother isn't here" }
                        check(boss.actionDelay > 0) { "she didn't attack:\n${seen.joinToString("\n")}" }
                    }
                    block()
                }
            }
        ) {
            scope = this
            CaveMap.load(checkNotNull(real) { "no real map loaded" })
        }
    }

    private companion object {
        const val MOTHER = "horror_dagganoth_air"
        const val ATTACKS_WITHIN = 12
        val LADDER_TOP = CoordGrid(2515, 10005, 0)

        val LOW_DEFENCE = CombatStats(attack = 60, strength = 60, defence = 1, hitpoints = 99, ranged = 60, magic = 1, prayer = 60)
        val ARMOURED = CombatStats(attack = 75, strength = 75, defence = 75, hitpoints = 99, ranged = 75, magic = 75, prayer = 75)
        val RUNE =
            mapOf(
                Wearpos.Hat to "rune_full_helm",
                Wearpos.Torso to "rune_platebody",
                Wearpos.Legs to "rune_platelegs",
                Wearpos.LeftHand to "rune_kiteshield",
                Wearpos.RightHand to "abyssal_whip",
            )
        val NEW = listOf("boss form", "shout", "message")

        /** The starts are a million random numbers apart: separate stretches. */
        val SERIES =
            listOf(
                FightSeries("near, no defence, from start 1", near = true, attacks = 400, levels = LOW_DEFENCE, leftOut = NEW),
                FightSeries("near, no defence, from start 2", near = true, attacks = 400, levels = LOW_DEFENCE, start = 1_000_000, leftOut = NEW),
                FightSeries("near, no defence, from start 3", near = true, attacks = 400, levels = LOW_DEFENCE, start = 2_000_000, leftOut = NEW),
                FightSeries("near, rune armour, levels 75", near = true, attacks = 200, levels = ARMOURED, worn = RUNE, leftOut = NEW),
                FightSeries("near, protection prayers", near = true, attacks = 100, levels = LOW_DEFENCE, protected = true, leftOut = NEW),
            )
    }
}
