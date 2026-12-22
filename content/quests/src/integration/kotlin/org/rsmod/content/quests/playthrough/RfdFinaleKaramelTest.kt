package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.freeze.isStunned
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.beat
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.endure
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.restored
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.enterArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.finale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.readyForFinale
import org.rsmod.content.quests.recipefordisaster.finale.Karamel
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.game.hit.HitType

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
            beat("hundred_minion3", maxTicks = 3000)
            expectVarbit("hundred_minionskilled_tally", 3)
            idle(3)
            expectNpc("hundred_minion4", near = RfdFinale.BOSS_POST, radius = 10)
            expectNotOnFloor("bones", near = RfdFinale.BOSS_POST, radius = 14)
            pickUp("elid_choc_ice", near = RfdFinale.BOSS_POST, radius = 14, placeIfMissing = false)
            expectCarrying("elid_choc_ice")
        }

    /** Both checks allow for the little that comes back by itself between two spells. */
    @Test
    fun GameTestState.`her spell from afar drains the stats and empties both energies`() =
        finale(Karamel::class) {
            combat = true
            readyForFinale(beaten = 2)
            setLevel("ranged", 99)
            setLevel("prayer", 99)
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
                for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.ranged, stats.magic, stats.prayer)) {
                    assertTrue(it.stat(stat) in 1..6, "a 99 stat is at ${it.stat(stat)}:\n${seen.joinToString("\n")}")
                }
            }
        }

    @Test
    fun GameTestState.`her spell from afar is two hits of up to 7`() =
        FinaleHits.recorded { hits ->
            finale(Karamel::class) {
                combat = true
                readyForFinale(beaten = 2)
                enterArena()
                endure(100)
                server("only the spell, in pairs") {
                    val spell = hits.of(HitType.Magic)
                    assertTrue(hits.of(HitType.Ranged).isEmpty() && hits.of(HitType.Melee).isEmpty(), "${hits.all}")
                    assertTrue(spell.size >= 50 && spell.size % 2 == 0, "${spell.size} hits")
                    assertTrue(spell.max() in 5..7, "the hardest hit was ${spell.max()}")
                }
            }
        }

    @Test
    fun GameTestState.`next to her she uses the crossbow too`() =
        FinaleHits.recorded { hits ->
            finale(Karamel::class) {
                combat = true
                readyForFinale(beaten = 2)
                enterArena()
                standAt(RfdFinale.BOSS_POST.translate(-1, 0), teleport = true)
                server("only what she does from here on") { hits.all.clear() }
                endure(300)
                server("both attacks") {
                    // The odds are KaramelRulesTest's.
                    val bolts = hits.of(HitType.Ranged)
                    val spells = hits.of(HitType.Magic).size / 2
                    assertTrue(spells > 2 && bolts.size > 2, "${bolts.size} bolts, $spells spells")
                    assertTrue(bolts.max() <= 20, "a bolt hit ${bolts.max()}")
                }
            }
        }

    @Test
    fun GameTestState.`her spell freezes the player and stops their attack`() =
        finale(Karamel::class) {
            combat = true
            readyForFinale(beaten = 2)
            enterArena()
            var attacking = false
            fightUntil("hundred_minion3", "the attack is stopped", CombatStats.END_GAME, at = RfdFinale.BOSS_POST, maxTicks = 100, spawned = true) { player, _ ->
                player.restored()
                // rsmod-backlog#1399. Wiki "Karamel": her magic "will also briefly stun the player" (Player.stun, not only bound).
                val stopped = attacking && player.interaction == null && player.isFrozen() && player.isStunned()
                attacking = player.interaction != null
                stopped
            }
        }
}
