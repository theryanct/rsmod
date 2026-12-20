package org.rsmod.content.quests.playthrough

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
    private fun GameTestState.mother(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                HORROR_FROM_THE_DEEP, HorrorFromTheDeep::class, TempSpawnsScript::class, FinaleSight::class, FightWorld::class,
            ) {
                timedRun("a logout in the cave takes her away") {
                    combat = true
                    completeOtherQuest(BARCRAWL)
                    forceState(HorrorFromTheDeep.BABY_DEAD)
                    for (stat in listOf("attack", "strength", "defence", "hitpoints", "magic", "ranged")) setLevel(stat, 99)
                    setVarp("option_nodef", 1)
                    standAt(LADDER_TOP, teleport = true)
                    locOp(
                        HorrorFromTheDeepPlaythroughTest.CAVE_LADDER, "Climb",
                        near = HorrorFromTheDeepPlaythroughTest.CAVE_LADDER_TOP, radius = 1,
                    )
                    expectNpc(MOTHER, near = HorrorFromTheDeepPlaythroughTest.JOSSIK_CAVE, radius = 8)
                    block()
                }
            }
        ) {
            scope = this
        }

    private companion object {
        const val MOTHER = "horror_dagganoth_air"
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
