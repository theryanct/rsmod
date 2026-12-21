package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.framework.blocks.QuestDropsScript
import org.rsmod.content.quests.rovingelves.RovingElves
import org.rsmod.content.quests.rovingelves.RovingElves.Companion.ROVING_ELVES
import org.rsmod.content.quests.waterfall.WaterfallQuest
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

/**
 * Roving Elves' Moss Guardian. OSRS Wiki: a blow that misses is rolled again against the player's magic defence, and then does
 * magic damage no prayer stops; Protect from Melee stops only the blow itself.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MossGuardianFightTest {
    @Test
    fun GameTestState.`a blow that misses can still hurt as magic, one hit for each attack`() {
        val hits = attacks(ticks = 600)
        val seen = hits.map { it.type to it.damage }
        assertEquals(setOf(HitType.Melee, HitType.Magic), hits.map { it.type }.toSet())
        assertTrue(hits.size in 95..101, "attacks in 600 ticks: ${hits.size}")
        for (type in listOf(HitType.Melee, HitType.Magic)) {
            assertTrue(hits.filter { it.type == type }.maxOf { it.damage } in 10..14, "$type: $seen")
        }
    }

    @Test
    fun GameTestState.`Protect from Melee stops the blow, but not the magic`() {
        val hits = attacks(ticks = 600) { VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 1) }
        val seen = hits.map { it.type to it.damage }
        assertTrue(hits.none { it.type == HitType.Melee && it.damage > 0 }, "$seen")
        assertTrue(hits.count { it.type == HitType.Magic && it.damage > 0 } >= 8, "$seen")
    }

    @Test
    fun GameTestState.`Protect from Magic doesn't stop the magic either`() {
        val hits = attacks(ticks = 600) { VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1) }
        assertTrue(hits.count { it.type == HitType.Magic && it.damage > 0 } >= 8, "${hits.map { it.type to it.damage }}")
    }

    /** With an Attack of 1 the blow itself nearly always misses, so what lands is the second roll. */
    @Test
    fun GameTestState.`the second roll is against the player's magic defence`() {
        fun magic(level: Int): Int =
            attacks(ticks = 1200, change = { it.attackLvl = 1 }) {
                    player.setBaseLevel(stats.magic, level)
                    player.setCurrentLevel(stats.magic, level)
                }
                .count { it.type == HitType.Magic && it.damage > 0 }
        val low = magic(1)
        val high = magic(99)
        assertTrue(low > high, "that hurt in about 200 attacks: $low with 1 Magic, $high with 99")
    }

    /**
     * In Glarial's tomb, which lets no weapon, armour or rune in: so no gear set, but the low set's levels, fists, food and
     * prayer potions. The Wiki advises "unarmed melee" and Protect from Melee.
     */
    @Test
    fun GameTestState.`he is beaten unarmed in the tomb, and leaves the seed`() {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        val food = CombatGear.LOW_MELEE.food
        lateinit var scope: GameTestScope
        runPlaythrough(
            playthrough(
                ROVING_ELVES, RovingElves::class, WaterfallQuest::class, QuestDropsScript::class, Herblore::class, FinaleSight::class,
                FightWorld::class, CaveMap::class,
            ) {
                combat = true
                completeOtherQuest(WATERFALL_QUEST)
                forceState(FETCH_SEED)
                setCombatStats(CombatStats.LOW)
                give(food, 17)
                give("4doseprayerrestore", 8)
                give("glarials_pebble_waterfall_quest")
                standAt(CoordGrid(2558, 3443, 0), teleport = true)
                useOnLoc("glarials_pebble_waterfall_quest", "glarials_tombstone_waterfall_quest", near = CoordGrid(2558, 3444, 0), radius = 2)
                expectNear(CoordGrid(2556, 9843, 0), 2)
                server("he is beaten") {
                    val npc = FinaleSight.npc(GUARDIAN) ?: scope.spawnNpc(POST, scope.npcTypes.values.first { it.internalName == GUARDIAN })
                    assertEquals(120, npc.hitpoints, "hitpoints")
                    val fight = RealFight(scope, food = food, unarmed = true)
                    fight.fight(npc, "protect_from_melee", maxTicks = 3000)
                    println("WON-FIGHT $GUARDIAN: ${fight.result}; the low levels, unarmed, in the tomb that refuses gear")
                }
                idle(8)
                pickUp("roving_old_consecration_seed", near = POST, radius = 20, placeIfMissing = false)
                expectCarrying("roving_old_consecration_seed")
            }
        ) {
            scope = this
            CaveMap.load(map, 2496..2559, 9792..9855)
        }
    }

    /** What he queues at a player with 99 Defence and 1 Magic next to him. */
    private fun GameTestState.attacks(ticks: Int, change: (Npc) -> Unit = {}, ready: GameTestScope.() -> Unit = {}): List<Hit> {
        val seen = ArrayList<Hit>()
        FinaleHits.recorded { hits ->
            onBossField(GUARDIAN, RovingElves::class) { boss ->
                player.setBaseLevel(stats.defence, 99)
                player.setCurrentLevel(stats.defence, 99)
                ready()
                change(boss)
                val log = fightsPlayer(boss, ticks)
                assertTrue(hits.all.isNotEmpty(), "he never attacked: $log")
                seen += hits.all
            }
        }
        return seen
    }

    private companion object {
        const val GUARDIAN = "roving_mossgiant"
        const val FETCH_SEED = 3
        val POST = CoordGrid(2533, 9843, 0)
    }
}
