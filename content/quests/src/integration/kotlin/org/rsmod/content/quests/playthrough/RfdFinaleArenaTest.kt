package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.horrorfromthedeep.HorrorFromTheDeep.Companion.HORROR_FROM_THE_DEEP
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.restored
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.EXIT
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.PORTAL
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.allButTheFinale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.enterArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.finale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.jumpTo
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.leaveArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.readyForFinale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.scope
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.startFight
import org.rsmod.content.quests.recipefordisaster.finale.AgrithNaNa
import org.rsmod.content.quests.recipefordisaster.finale.Karamel
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.game.hit.HitType

/**
 * The Culinaromancer's arena: who may enter, what starts a fight, and what leaving keeps. The main
 * quest's stage, the required quests and the quest points are set at the start of every test here.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdFinaleArenaTest {
    @Test
    fun GameTestState.`the portal wants 175 quest points and both quests`() =
        finale(AgrithNaNa::class) {
            allButTheFinale()
            standAt(RfdFinale.CASTLE_SIDE, teleport = true)
            // One short each time, everything else done.
            for (quest in listOf(DESERT_TREASURE, HORROR_FROM_THE_DEEP)) {
                setOtherQuestState(quest, quest.complete - 1)
                locOp("hundred_portal_multi", "Use", near = PORTAL, radius = 2)
                expectMessage(REFUSED)
                expectNear(RfdFinale.CASTLE_SIDE, radius = 2)
                completeOtherQuest(quest)
            }
            setQuestPoints(174)
            locOp("hundred_portal_multi", "Use", near = PORTAL, radius = 2)
            expectMessage(REFUSED)
            expectNear(RfdFinale.CASTLE_SIDE, radius = 2)
        }

    @Test
    fun GameTestState.`leaving or logging out keeps the beaten bosses and brings the next one back`() =
        finale(AgrithNaNa::class) {
            readyForFinale(beaten = 2)
            enterArena()
            expectNpc("hundred_minion3", near = RfdFinale.BOSS_POST, radius = 10)
            leaveArena()
            expectNpc("hundred_minion3", near = RfdFinale.BOSS_POST, radius = 12, present = false)
            expectVarbit("hundred_minionskilled_tally", 2)

            enterArena()
            expectNotHeard("I must warn you")
            // In the fight, then again with the Culinaromancer's chat open.
            relogHere()
            idle(3)
            relogHere()
            startFight()
            expectVarbit("hundred_minionskilled_tally", 2)
            expectNpc("hundred_minion3", near = RfdFinale.BOSS_POST, radius = 12)
        }

    /** Wiki (changes, 16 May 2013). */
    @Test
    fun GameTestState.`a hit still in the air doesn't follow the player out`() =
        finale(AgrithNaNa::class) {
            combat = true
            readyForFinale(beaten = 2)
            enterArena()
            server("by the way out, with real hitpoints") {
                it.setFeature(Feature.InfiniteHealth, false)
                it.jumpTo(EXIT.translate(2, 0))
            }
            server("a hit that takes a while to land") {
                it.restored()
                it.queueHit(delay = 30, type = HitType.Typeless, damage = 40)
            }
            leaveArena()
            server("out") { it.restored() }
            idle(40)
            server("unhurt") { assertEquals(99, it.hitpoints, "hitpoints") }
        }

    /**
     * As a teleport spell: 4 ticks of casting, then the jump. Her hit comes due while the player casts, so it
     * waits and lands on arrival: within the arena it must, outside it must not. Inside, at most 1 hitpoint
     * comes back by itself (50 left), and her own spells, at most 3 of 14 in that time, take 42 (57 left
     * without the hit, and 7 with it).
     */
    @Test
    fun GameTestState.`a hit that comes due during a teleport spell stays in the arena`() =
        finale(AgrithNaNa::class, Karamel::class) {
            combat = true
            readyForFinale(beaten = 2)
            enterArena()
            server("with real hitpoints") { it.setFeature(Feature.InfiniteHealth, false) }
            for ((to, lands) in listOf(RfdFinale.ARRIVAL to true, RfdFinale.CASTLE_SIDE to false)) {
                server("cast, with a hit of 50 on its way") { player ->
                    player.restored()
                    val karamel = checkNotNull(FinaleSight.npc("hundred_minion3")) { "no boss" }
                    with(scope) {
                        player.withProtectedAccess {
                            delay(4)
                            telejump(to)
                        }
                    }
                    player.queueHit(karamel, delay = 2, type = HitType.Magic, damage = 50)
                }
                idle(5)
                server("arrived") {
                    assertEquals(!lands, !RfdFinale.inArena(it.coords), "out of the arena, at ${it.coords}")
                    if (lands) {
                        assertTrue(it.hitpoints <= 50, "inside, the hit lands: ${it.hitpoints} hitpoints")
                    } else {
                        assertEquals(99, it.hitpoints, "hitpoints outside")
                    }
                }
            }
        }

    /** Wiki, each boss's infobox; a bonus of 0 isn't written in npcs.toml. */
    @Test
    fun GameTestState.`the bosses have the wiki's attack bonus and ranged defences`() =
        finale(AgrithNaNa::class) {
            server("melee attack, then defence against light, standard and heavy ranged") {
                val mother = listOf("air", "melee", "water", "fire", "ranged", "earth").map { form -> "hundred_minion5_$form" }
                val wiki =
                    mapOf(
                        "hundred_minion1" to listOf(100, 100, 100, 60),
                        "hundred_minion2" to listOf(100, 50, 50, 50),
                        "hundred_minion3" to listOf(0, 150, 150, 150),
                        "hundred_minion4" to listOf(50, 0, 0, 0),
                        "hundred_culinaromancer_final" to listOf(0, -10, -10, -10),
                    ) + mother.associateWith { listOf(0, 50, 50, 50) }
                assertEquals(wiki, wiki.mapValues { (boss, _) -> FinaleSight.bonuses(boss) })
            }
        }

    private companion object {
        const val REFUSED =
            "You need 175 quest points, and to have completed Desert Treasure I and Horror from the Deep, to face the Culinaromancer."
    }
}
