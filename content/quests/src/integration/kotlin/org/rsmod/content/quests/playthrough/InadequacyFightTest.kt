package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.npc.freeze.freeze
import org.rsmod.api.npc.freeze.isFrozen
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.dreammentor.DreamMentor
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.dreammentor.DreamMentorHooks
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType

/** Dream Mentor's first fear, The Inadequacy: melee up close, ranged at who is out of reach, and a real fight in the dream. */
@Execution(ExecutionMode.SAME_THREAD)
class InadequacyFightTest {
    @Test
    fun GameTestState.`next to him it's melee, for up to 18`() {
        val hits = attacks(distance = 1, ticks = 400)
        assertEquals(setOf(HitType.Melee), hits.map { it.type }.toSet())
        assertTrue(hits.maxOf { it.damage } in 15..18, "highest of ${hits.size}: ${hits.maxOf { it.damage }}")
    }

    @Test
    fun GameTestState.`out of reach it's ranged, for up to 20`() {
        val hits = attacks(distance = FAR, ticks = 400)
        assertEquals(setOf(HitType.Ranged), hits.map { it.type }.toSet())
        assertTrue(hits.size in 90..101, "attacks in 400 ticks: ${hits.size}")
        assertTrue(hits.maxOf { it.damage } in 17..20, "highest of ${hits.size}: ${hits.maxOf { it.damage }}")
    }

    /** Wiki: he "uses its attack stat to determine its ranged accuracy". A Ranged of 1 would hardly ever hit 99 Defence. */
    @Test
    fun GameTestState.`his ranged hits land by his Attack, not by his Ranged`() {
        fun landed(change: (Npc) -> Unit): Int =
            attacks(distance = FAR, ticks = 400, defence = 99, change = change).count { it.damage > 0 }
        val withoutRanged = landed { it.rangedLvl = 1 }
        val withoutAttack = landed { it.attackLvl = 1 }
        assertTrue(withoutRanged >= 70, "of about 100 with Ranged 1: $withoutRanged")
        assertTrue(withoutAttack <= 20, "of about 100 with Attack 1: $withoutAttack")
    }

    @Test
    fun GameTestState.`Protect from Missiles stops his ranged hits`() {
        val hits = attacks(distance = FAR, ticks = 200) { VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1) }
        assertEquals(setOf(HitType.Ranged to 0), hits.map { it.type to it.damage }.toSet())
    }

    /** Wiki: immune to ice spells, Bind, Snare and Entangle. */
    @Test
    fun GameTestState.`he can't be frozen`() =
        onBossField(INADEQUACY, DreamMentor::class) { boss ->
            boss.freeze(20)
            assertFalse(boss.isFrozen(), "frozen")
        }

    @Test
    fun GameTestState.`he is beaten with the medium set, and the next fear comes`() {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        val post = DreamMentorHooks.FEAR_POST
        val kit =
            FightKit(
                CombatGear.MEDIUM_MELEE, "Wiki, Dream Mentor: combat 85 required, the medium set is 89; no prayer works in the dream", food = 21,
            )
        lateinit var scope: GameTestScope
        runPlaythrough(
            playthrough(DREAM_MENTOR, DreamMentor::class, Herblore::class, TempSpawnsScript::class, FinaleSight::class, FightWorld::class, CaveMap::class) {
                combat = true
                forceState(DreamMentorHooks.POTION)
                with(kit) { pack() }
                standAt(DreamMentorHooks.ARENA_ENTRY, teleport = true)
                // Logging in inside the dream starts the fight.
                relogHere(restart = false)
                timedRun("a logout starts the fear over") {
                    server("he is beaten") {
                        val npc = checkNotNull(FinaleSight.npc(INADEQUACY)) { "no $INADEQUACY" }
                        assertEquals(180, npc.hitpoints, "hitpoints")
                        val fight = RealFight(scope, food = kit.gear.food)
                        fight.fight(npc, kit.pray, maxTicks = 3000)
                        println("WON-FIGHT $INADEQUACY: ${fight.result}; $kit")
                    }
                    idle(8)
                    server("the next fear is here") {
                        assertEquals(0, FinaleSight.count(INADEQUACY), "of him")
                        assertEquals(1, FinaleSight.count("dream_everlasting"), "of the next")
                    }
                }
            }
        ) {
            scope = this
            CaveMap.load(map, 1792..1855, 5120..5183, post.level)
        }
    }

    /** What he queues at a player with [defence], who stands still [distance] tiles from his south-west corner. He stays put too. */
    private fun GameTestState.attacks(
        distance: Int,
        ticks: Int,
        defence: Int = 1,
        change: (Npc) -> Unit = {},
        ready: GameTestScope.() -> Unit = {},
    ): List<Hit> {
        val seen = ArrayList<Hit>()
        FinaleHits.recorded { hits ->
            onBossField(INADEQUACY, DreamMentor::class, distance) { boss ->
                player.setBaseLevel(stats.defence, defence)
                player.setCurrentLevel(stats.defence, defence)
                ready()
                change(boss)
                val home = boss.coords
                val log = fightsPlayer(boss, ticks)
                assertEquals(home, boss.coords, "he walked: $log")
                assertTrue(hits.all.isNotEmpty(), "he never attacked: $log")
                seen += hits.all
            }
        }
        return seen
    }

    private companion object {
        const val INADEQUACY = "dream_inadequacy"
        const val FAR = 6
    }
}
