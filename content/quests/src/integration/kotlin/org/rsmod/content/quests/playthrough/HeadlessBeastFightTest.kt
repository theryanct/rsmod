package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.gettingahead.GettingAhead
import org.rsmod.content.quests.gettingahead.GettingAhead.Companion.GETTING_AHEAD
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.endure
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.restored
import org.rsmod.content.quests.playthrough.GettingAheadPlaythroughTest.Companion.BEAST
import org.rsmod.content.quests.playthrough.GettingAheadPlaythroughTest.Companion.CAVE
import org.rsmod.content.quests.playthrough.GettingAheadPlaythroughTest.Companion.afterBeast
import org.rsmod.content.quests.playthrough.GettingAheadPlaythroughTest.Companion.toBeast
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Headless Beast's fight in Getting Ahead, in his lair with its real walls. How hard and how often he hits is in
 * [QuestBossFiguresTest]. Set by hand, but for the whole quest: the quest's stage, level 99 combat stats and no Auto
 * Retaliate. Hitpoints are refilled every tick in place of food.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HeadlessBeastFightTest {
    /** Wiki "Headless Beast": a rock "onto the player's current location, dealing 12-16 damage", avoided "by moving one tile away". */
    @Test
    fun GameTestState.`the rock hits a player who stays, and misses one who moves a single tile`() = lair {
        server("stays") { player ->
            untilRock(player)
            val at = boss().coords
            val (before, ticks) = hits.all.size to LANDS_AFTER
            repeat(ticks - 1) { tick(player) }
            assertEquals(emptyList<Int>(), special(hits.all.drop(before)), "before it lands")
            tick(player)
            val rock = special(hits.all.drop(before))
            assertTrue(rock.size == 1 && rock.single() in 12..16, "$ticks ticks after the stomp: $rock")
            assertEquals(at, boss().coords, "he stands still")
            attacks(player)
        }
        server("one tile, each way there is room") { player ->
            val ways = linkedMapOf((1 to 0) to 0, (-1 to 0) to 0, (0 to 1) to 0, (0 to -1) to 0)
            repeat(8) {
                untilRock(player)
                val free = ways.keys.filter { (dx, dz) -> isFree(player.coords.translate(dx, dz)) }
                val way = checkNotNull(free.minByOrNull { ways.getValue(it) }) { "no room around ${player.coords}" }
                ways[way] = ways.getValue(way) + 1
                val before = hits.all.size
                player.jump(player.coords.translate(way.first, way.second))
                repeat(LANDS_AFTER) { tick(player) }
                assertEquals(emptyList<Int>(), special(hits.all.drop(before)), "moved $way")
                attacks(player)
            }
            assertTrue(ways.values.count { it > 0 } >= 3, "moved $ways")
        }
    }

    /** Wiki "Getting Ahead": the safespots around the pond, where he "will never perform the special attack". */
    @Test
    fun GameTestState.`behind the pond nothing hits the player`() = lair {
        server("100 ticks there") { player ->
            attacks(player)
            player.jump(BEHIND_THE_POND)
            repeat(10) { tick(player) }
            val before = hits.all.size to hits.specials.size
            repeat(100) { tick(player) }
            assertEquals(before, hits.all.size to hits.specials.size, "hits and rocks")
            assertSame(player, FinaleSight.target(BOSS), "he still wants to: ${FinaleSight.look(player, BOSS)}")
        }
        server("back in the open he hits again") { player ->
            player.jump(OPEN)
            attacks(player)
        }
    }

    @Test
    fun GameTestState.`unhurt, he stays for as long as he attacks, and goes once left alone`() = lair {
        server("his time runs out") { player ->
            val first = boss()
            FinaleSight.leavesIn(first, 20)
            repeat(130) { tick(player) }
            assertSame(first, FinaleSight.npc(BOSS), FinaleSight.look(player, BOSS))
            assertEquals(FULL, first.hitpoints)
            attacks(player)
            player.jump(RESPAWN)
            FinaleSight.leavesIn(first, 20)
            repeat(130) { tick(player) }
            assertNull(FinaleSight.npc(BOSS), FinaleSight.look(player, BOSS))
        }
    }

    @Test
    fun GameTestState.`when his time runs out during a special he stays`() = lair {
        server("300 ticks, always nearly out of time") { player ->
            val first = boss()
            val before = hits.specials.size
            FinaleSight.timeRunsOutInSpecials(first, 300) { tick(player) }
            assertTrue(hits.specials.size - before >= 3, "specials: ${hits.specials.drop(before)}")
            assertSame(first, boss())
            attacks(player)
        }
    }

    @Test
    fun GameTestState.`out of the cave and back, he is as hurt as he was, and attacks`() = lair {
        lateinit var first: Npc
        server("hurt him") { first = boss().also { _ -> FinaleSight.hit(BOSS, it, 40) } }
        endure(3)
        locOp("ga_cave_out", "Exit", near = CAVE_OUT, radius = 2)
        expectNear(OUTSIDE, radius = 1)
        enter()
        server("the same one, and only one") {
            assertEquals(1, FinaleSight.count(BOSS), "of him in the world")
            assertSame(first, boss())
            assertTrue(first.hitpoints <= FULL - 30, "${first.hitpoints} hitpoints")
            attacks(it)
        }
    }

    @Test
    fun GameTestState.`a logout takes him away, and the cave brings a new one`() = lair {
        lateinit var first: Npc
        server("hurt him") { first = boss().also { _ -> FinaleSight.hit(BOSS, it, 20) } }
        endure(3)
        relogHere(restart = false)
        expectState(GettingAhead.FLOURED)
        server("he is gone") { assertNull(FinaleSight.npc(BOSS)) }
        enter()
        server("a new one, unhurt") { aNewOne(first, it) }
    }

    @Test
    fun GameTestState.`after the player dies he can be fought again`() = lair {
        server("a lethal hit") { player ->
            player.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
        }
        idle(15)
        server("dead, and back in Lumbridge") { player ->
            assertTrue(player.coords.chebyshevDistance(RESPAWN) <= 2, "at ${player.coords}")
        }
        expectState(GettingAhead.FLOURED)
        enter()
        server("one of him, who attacks") {
            assertEquals(1, FinaleSight.count(BOSS), "of him in the world")
            attacks(it)
        }
    }

    @Test
    fun GameTestState.`a kill that is mostly another player's gives nobody the quest, and he can be fought again`() = lair {
        lateinit var first: Npc
        lateinit var other: Player
        server("another player does most of it") { player ->
            first = boss()
            first.hitpoints = FULL
            other = scope.registerPlayer(player.coords.translate(-2, 0), uuid = 777L)
            FinaleSight.hit(BOSS, other, FULL - 10)
            FinaleSight.hit(BOSS, player, 10)
        }
        endure(12)
        server("he is dead") { assertNull(FinaleSight.npc(BOSS), FinaleSight.look(it, BOSS)) }
        expectState(GettingAhead.FLOURED)
        server("nothing for the other player") { assertEquals(0, other.questState(GETTING_AHEAD)) }
        enter()
        server("a new one, unhurt") { aNewOne(first, it) }
    }

    /** He is 3 by 3, and the pond is beside him. */
    @Test
    fun GameTestState.`there is room where he appears, and the player can walk to him`() {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        val solid = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
        val tiles = (0..2).flatMap { dx -> (0..2).map { dz -> BEAST.translate(dx, dz) } }
        assertEquals(emptyList<CoordGrid>(), tiles.filter { map[it.x, it.z, it.level] and solid != 0 }, "blocked")
        assertTrue(map[1191, 10020, 0] and solid != 0, "the pond is on the map")
        assertTrue(map.walksUpTo(ARRIVES, BEAST, size = 3), "from the cave's entrance")
        assertFalse(map.walksUpTo(CAVE, BEAST, size = 3), "from outside the cave")
    }

    /** The whole quest, and in it him, with clicks only and the player's own attacks. */
    @Test
    fun GameTestState.`the quest from start to end, with the real fight`() = world {
        toBeast()
        give("rune_scimitar")
        wear("rune_scimitar")
        var hurt = 0
        fightUntil(BOSS, "he is dead", CombatStats.END_GAME, at = BEAST, maxTicks = 600, spawned = true) { player, beast ->
            if (player.hitpoints < 99) hurt++
            player.restored()
            beast.hitpoints <= 0 || !beast.isSlotAssigned
        }
        server("he fought back") { assertTrue(hurt >= 3, "he hurt the player $hurt times") }
        afterBeast()
    }

    /* The fight */

    /** The test world and its hits; set at the start of each playthrough (these tests run one at a time). */
    private lateinit var scope: GameTestScope
    private lateinit var hits: FinaleHits
    private lateinit var map: CollisionFlagMap

    private fun boss(): Npc = checkNotNull(FinaleSight.npc(BOSS)) { "he isn't here" }

    private fun Player.hitpointsTo(value: Int) = statMap.setCurrentLevel(stats.hitpoints, value.toByte())

    private fun Player.jump(to: CoordGrid) = with(scope) { telejump(to) }

    private fun tick(player: Player) {
        player.restored()
        scope.advance()
    }

    /** He goes for [player] and hits at them, also if it misses. A special can hold him for 12 ticks. */
    private fun attacks(player: Player) {
        val before = hits.all.size
        val seen = ArrayList<String>()
        for (i in 1..ATTACKS_WITHIN) {
            tick(player)
            seen += FinaleSight.look(player, BOSS)
            if (hits.all.size > before) break
        }
        check(FinaleSight.target(BOSS) === player && hits.all.size > before) { "he doesn't attack:\n${seen.joinToString("\n")}" }
    }

    private fun aNewOne(old: Npc, player: Player) {
        val now = boss()
        assertEquals(1, FinaleSight.count(BOSS), "of him in the world")
        assertNotSame(old, now)
        assertEquals(FULL, now.hitpoints)
        attacks(player)
    }

    private fun special(hits: List<Hit>): List<Int> = hits.filter { it.type == HitType.Typeless }.map { it.damage }

    /** Until he stomps: the rock is in the air, and lands [LANDS_AFTER] ticks later. */
    private fun untilRock(player: Player) {
        val before = hits.specials.size
        for (i in 1..ROCK_WITHIN) {
            tick(player)
            if (hits.specials.size > before) return
        }
        error("no rock in $ROCK_WITHIN ticks: ${FinaleSight.look(player, BOSS)}")
    }

    /** Not a wall or the pond, and not under him: in tests he steps off a player to the south only. */
    private fun isFree(tile: CoordGrid): Boolean {
        val at = boss().coords
        if (tile.x in at.x..at.x + 2 && tile.z in at.z..at.z + 2) return false
        return map[tile.x, tile.z, tile.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK) == 0
    }

    private fun PlaythroughBuilder.enter() {
        locOp("ga_cave", "Enter", near = CAVE)
        expectNpc(BOSS, near = BEAST, radius = 12)
    }

    /** In the cave, where he attacks by himself. */
    private fun GameTestState.lair(block: PlaythroughBuilder.() -> Unit) = world {
        forceState(GettingAhead.FLOURED)
        for (stat in listOf("attack", "strength", "defence", "hitpoints", "magic", "ranged")) setLevel(stat, 99)
        setVarp("option_nodef", 1)
        // In a new test world's first ticks everyone counts as just out of a fight.
        idle(20)
        timedRun("a logout takes him away") {
            enter()
            server("he attacks by himself") { attacks(it) }
            block()
        }
    }

    private fun GameTestState.world(block: PlaythroughBuilder.() -> Unit) {
        map = checkNotNull(realCollision()) { "no real map loaded" }
        FinaleHits.recorded { recorded ->
            hits = recorded
            runPlaythrough(
                playthrough(
                    GETTING_AHEAD, GettingAhead::class, TempSpawnsScript::class, PlayerDeathScript::class,
                    FinaleSight::class, FightWorld::class, CaveMap::class,
                ) {
                    combat = true
                    block()
                }
            ) {
                scope = this
                CaveMap.load(map, xs = 1152..1215, zs = 9984..10047)
            }
        }
    }

    private companion object {
        const val BOSS = "ga_beast"
        const val FULL = 100
        const val ATTACKS_WITHIN = 25
        const val ROCK_WITHIN = 60
        /** Wiki "Headless Beast" gives no number; the spec says where this comes from. */
        const val LANDS_AFTER = 5

        /** In the middle of the cave's northern half, with room on every side. */
        val OPEN = CoordGrid(1189, 10024, 0)
        val BEHIND_THE_POND = CoordGrid(1194, 10013, 0)
        /** Where the cave's entrance puts the player. */
        val ARRIVES = CoordGrid(1191, 10026, 0)
        val CAVE_OUT = CoordGrid(1189, 10029, 0)
        val OUTSIDE = CoordGrid(1213, 3649, 0)
        /** PlayerDeath's default respawn (0_50_50_21_18). */
        val RESPAWN = CoordGrid(3221, 3218, 0)
    }
}
