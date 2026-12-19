package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.enterArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.finale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.readyForFinale
import org.rsmod.content.quests.recipefordisaster.finale.Karamel
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale

/**
 * Karamel. The two bosses before her are set as beaten at the start of every test here.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdFinaleKaramelTest {
    @Test
    fun GameTestState.`she can be beaten, and dessourt is next`() =
        finale(Karamel::class) {
            combat = true
            readyForFinale(beaten = 2)
            enterArena()
            fightToDeath("hundred_minion3", at = RfdFinale.BOSS_POST, maxTicks = 1500, spawned = true, then = emptyList())
            expectVarbit("hundred_minionskilled_tally", 3)
            idle(3)
            expectNpc("hundred_minion4", near = RfdFinale.BOSS_POST, radius = 10)
        }

    /** Both checks allow for the little that comes back by itself between two spells. */
    @Test
    fun GameTestState.`her spell from afar drains the stats and empties both energies`() =
        finale(Karamel::class) {
            combat = true
            readyForFinale(beaten = 2)
            enterArena()
            server("full energies") {
                it.runEnergy = 10_000
                VarPlayerIntMapSetter.set(it, varps.sa_energy, 1000)
            }
            idle(8)
            server("both energies are gone") {
                assertTrue(it.runEnergy < 1000, "run energy ${it.runEnergy}")
                assertTrue(it.vars[varps.sa_energy] < 1000, "special energy ${it.vars[varps.sa_energy]}")
            }
            val seen = ArrayList<String>()
            repeat(140) {
                server("look, and heal: she stops when the player dies") {
                    seen += "attack ${it.stat(stats.attack)}; ${FinaleSight.look(it, "hundred_minion3")}"
                    it.statMap.setCurrentLevel(stats.hitpoints, 99.toByte())
                }
            }
            server("the combat stats are nearly gone, and never 0") {
                for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.magic)) {
                    assertTrue(it.stat(stat) in 1..6, "a 99 stat is at ${it.stat(stat)}:\n${seen.joinToString("\n")}")
                }
            }
        }

    /** Two ticks at a time, so no more than one of her spells (one every 3 ticks) lands in each. */
    @Test
    fun GameTestState.`her spell from afar hurts, never for more than two 7s`() =
        finale(Karamel::class) {
            combat = true
            readyForFinale(beaten = 2)
            enterArena()
            var hurt = 0
            server("real hitpoints") { it.setFeature(Feature.InfiniteHealth, false) }
            repeat(30) {
                server("heal") { it.statMap.setCurrentLevel(stats.hitpoints, 99.toByte()) }
                idle(1)
                server("one spell at most") {
                    val lost = 99 - it.hitpoints
                    assertTrue(lost <= 14, "lost $lost in one spell")
                    hurt += lost
                }
            }
            server("some of them landed") { assertTrue(hurt > 0, "no spell landed") }
        }
}
