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
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.idesofmilk.IdesOfMilk
import org.rsmod.content.quests.idesofmilk.IdesOfMilk.Companion.IDES_OF_MILK
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.endure
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.restored
import org.rsmod.content.quests.playthrough.IdesOfMilkPlaythroughTest.Companion.PEN_GATE
import org.rsmod.content.quests.playthrough.IdesOfMilkPlaythroughTest.Companion.afterBull
import org.rsmod.content.quests.playthrough.IdesOfMilkPlaythroughTest.Companion.releaseBull
import org.rsmod.content.quests.playthrough.IdesOfMilkPlaythroughTest.Companion.toBull
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

/**
 * The bull's fight in The Ides of Milk, in the cow field with its real fences. How hard and how often he hits is in
 * [QuestBossFiguresTest]. Set by hand, but for the whole quest: the quest's stage, level 99 combat stats and no Auto
 * Retaliate. Hitpoints are refilled every tick in place of food.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BullFightTest {
    /** Wiki "The Ides of Milk": both are avoided by "stepping two tiles to either side", the stomp also by one tile back. */
    @Test
    fun GameTestState.`each special hits a player who stays, and misses one who steps aside after the warning`() = field {
        for (name in listOf("charge", "slam")) {
            server("$name: stays") { player ->
                until(player, name)
                val before = hits.all.size
                repeat(LANDED) { tick(player) }
                val damage = special(hits.all.drop(before))
                assertTrue(damage.size == 1 && damage.single() in 15..19, "$damage")
            }
            for (side in listOf(-1, 1)) {
                server("$name: to the side ($side)") { player ->
                    until(player, name)
                    player.jump(beside(player.coords, side))
                    missed(player)
                }
            }
        }
        server("slam: one tile back") { player ->
            until(player, "slam")
            val (dx, dz) = towards(player.coords)
            player.jump(player.coords.translate(dx, dz))
            missed(player)
        }
    }

    /** Wiki "The Ides of Milk": "Low level players can expect to be hit for around 30-40% of their health". */
    @Test
    fun GameTestState.`a player with 15 hitpoints survives a special`() = field {
        setLevel("hitpoints", 15)
        server("unhurt, and hit by both") { player ->
            for (name in listOf("charge", "slam")) {
                until(player, name, hitpoints = 15)
                val before = hits.all.size
                repeat(LANDED) { scope.advance() }
                val damage = special(hits.all.drop(before))
                assertTrue(damage.size == 1 && damage.single() in 4..6, "$name: $damage")
                assertTrue(player.hitpoints > 0, "dead")
            }
        }
    }

    /** Wiki "The Ides of Milk": "they will always hit for 0 if the player is at 1 Hitpoint". */
    @Test
    fun GameTestState.`his melee never kills`() = field {
        fun melee(player: Player, hitpoints: Int): List<Int> {
            val before = hits.all.size
            repeat(800) {
                player.hitpointsTo(hitpoints)
                scope.advance()
            }
            return hits.all.drop(before).filter { it.type == HitType.Melee }.map { it.damage }
        }
        server("at 1, 2 and 99 hitpoints") { player ->
            // His specials can kill: at 1 hitpoint one of them would end this.
            player.setFeature(Feature.InfiniteHealth, true)
            // Without defence he hits often enough to tell.
            player.statMap.setCurrentLevel(stats.defence, 1)
            for ((hitpoints, most) in listOf(1 to 0, 2 to 1, 99 to 3)) {
                val damage = melee(player, hitpoints)
                assertTrue(damage.size >= 40, "${damage.size} attacks")
                assertEquals(most, damage.max(), "the most at $hitpoints hitpoints")
            }
            player.setFeature(Feature.InfiniteHealth, false)
        }
    }

    /**
     * rsmod-backlog#1353: his melee's "cannot kill" is worked out when his hit is queued. Another hit that lands in the same
     * tick (here 1 from nobody, at 2 hitpoints) must still leave the player alive. His specials can kill, so the player is
     * at 99 from each warning until it has landed.
     */
    @Test
    fun GameTestState.`his melee doesn't kill with another hit landing in the same tick`() = field {
        server("at 2 hitpoints, hit for 1 each tick") { player ->
            var tried = 0
            var held = 0
            var specials = hits.specials.size
            for (i in 1..2_000) {
                if (tried >= 10) break
                player.statMap.setCurrentLevel(stats.defence, 1)
                val before = hits.all.size
                if (held > 0) {
                    held--
                    player.hitpointsTo(99)
                    scope.advance()
                    // A swing at 99 is capped at 98: it must land here, not at 2 hitpoints.
                    if (hits.all.drop(before).any { it.type == HitType.Melee && it.damage > 0 }) held = maxOf(held, 1)
                    continue
                }
                player.hitpointsTo(2)
                player.queueHit(delay = 1, type = HitType.Typeless, damage = 1)
                scope.advance()
                if (hits.specials.size != specials) {
                    specials = hits.specials.size
                    held = LANDED + 1
                }
                val melee = hits.all.drop(before).filter { it.type == HitType.Melee && it.damage > 0 }
                // The 1 alone leaves 1; only his melee landing with it can take the last.
                assertTrue(player.hitpoints > 0, "at 2 hitpoints with 1 more each tick, his melee ${melee.map { it.damage }} this tick: dead")
                if (melee.isNotEmpty()) tried++
            }
            assertTrue(tried >= 10, "$tried of his hits landed with another")
            player.hitpointsTo(99)
        }
    }

    @Test
    fun GameTestState.`unhurt, he stays for as long as he attacks, and goes once left alone`() = field {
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
    fun GameTestState.`when his time runs out during a special he stays`() = field {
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
    fun GameTestState.`released twice there is one bull, as hurt as he was, who attacks`() = field {
        lateinit var first: Npc
        server("hurt him") { first = boss().also { _ -> FinaleSight.hit(BOSS, it, 20) } }
        endure(3)
        release()
        server("the same one, and only one") {
            assertEquals(1, FinaleSight.count(BOSS), "bulls in the world")
            assertSame(first, boss())
            assertTrue(first.hitpoints <= FULL - 15, "${first.hitpoints} hitpoints")
            attacks(it)
        }
    }

    @Test
    fun GameTestState.`a logout takes him away, and the gate brings a new one`() = field {
        lateinit var first: Npc
        server("hurt him") { first = boss().also { _ -> FinaleSight.hit(BOSS, it, 20) } }
        endure(3)
        relogHere(restart = false)
        expectState(IdesOfMilk.BULL_TASK)
        server("he is gone") { assertNull(FinaleSight.npc(BOSS)) }
        release()
        server("a new one, unhurt") { aNewOne(first, it) }
    }

    @Test
    fun GameTestState.`after the player dies he can be fought again`() = field {
        server("a lethal hit") { player ->
            player.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
        }
        idle(15)
        server("dead, and back in Lumbridge") { player ->
            assertTrue(player.coords.chebyshevDistance(RESPAWN) <= 2, "at ${player.coords}")
        }
        expectState(IdesOfMilk.BULL_TASK)
        release()
        server("one of him, who attacks") {
            assertEquals(1, FinaleSight.count(BOSS), "of him in the world")
            attacks(it)
        }
    }

    @Test
    fun GameTestState.`a kill that is mostly another player's gives nobody the quest, and he can be fought again`() = field {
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
        expectState(IdesOfMilk.BULL_TASK)
        server("nothing for the other player") { assertEquals(0, other.questState(IDES_OF_MILK)) }
        release()
        server("a new one, unhurt") { aNewOne(first, it) }
    }

    /** He used to appear in the pen, whose gate stays shut. Where he appears now is ours. */
    @Test
    fun GameTestState.`the player can walk to him from the gate, and not into the pen`() {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        for (from in listOf(PEN_GATE, OPEN)) {
            assertTrue(map.walksUpTo(from, APPEARS, size = 3), "from $from")
            assertFalse(map.walksUpTo(from, IN_THE_PEN, size = 3), "into the pen from $from")
        }
        field {
            server("he is out") { assertTrue(boss().coords.z < IN_THE_PEN.z, "at ${boss().coords}") }
        }
    }

    /** Wiki "Brutus": during the quest he "does not drop anything". */
    @Test
    fun GameTestState.`killed, he leaves nothing on the ground`() = field {
        server("the last hit") { player ->
            attacks(player)
            val at = boss().coords
            val before = FinaleSight.anythingOnFloorNear(at, radius = 6)
            FinaleSight.hit(BOSS, player, 200)
            repeat(15) { tick(player) }
            assertNull(FinaleSight.npc(BOSS))
            assertEquals(before, FinaleSight.anythingOnFloorNear(at, radius = 6), "things near $at")
        }
        expectState(IdesOfMilk.BULL_KILLED)
    }

    /** The whole quest, and in it him, with clicks only and the attacks of a player with level 30 stats. */
    @Test
    fun GameTestState.`the quest from start to end, with the real fight`() = world {
        give("iron_scimitar")
        wear("iron_scimitar")
        toBull()
        var hurt = 0
        fightUntil(BOSS, "he is dead", LEVEL_30, at = PEN_GATE, maxTicks = 1_500, spawned = true) { player, bull ->
            if (player.hitpoints < 30) hurt++
            player.hitpointsTo(30)
            bull.hitpoints <= 0 || !bull.isSlotAssigned
        }
        server("he fought back, also with his specials") {
            assertTrue(hurt >= 3, "he hurt the player $hurt times")
            assertTrue(hits.specials.any { it.startsWith("bull:") }, "specials: ${hits.specials}")
        }
        afterBull()
    }

    /* The fight */

    /** The test world and its hits; set at the start of each playthrough (these tests run one at a time). */
    private lateinit var scope: GameTestScope
    private lateinit var hits: FinaleHits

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

    /** From the open field until he warns of [name], which comes in turn with the other and hits within [LANDED] ticks. */
    private fun until(player: Player, name: String, hitpoints: Int = 99) {
        repeat(LANDED * 3) {
            player.restored()
            scope.advance()
        }
        player.jump(OPEN)
        val from = hits.specials.size
        for (i in 1..SPECIAL_WITHIN) {
            player.restored()
            player.hitpointsTo(hitpoints)
            scope.advance()
            val new = hits.specials.drop(from)
            if (new.lastOrNull() == "bull:$name") return
        }
        error("no $name in $SPECIAL_WITHIN ticks: ${hits.specials.drop(from)} ${FinaleSight.look(player, BOSS)}")
    }

    /** From his warning to when it lands, no special hits the player, and he did do it. */
    private fun missed(player: Player) {
        val before = hits.all.size
        repeat(LANDED) { tick(player) }
        assertEquals(emptyList<Int>(), special(hits.all.drop(before)))
    }

    /** Which way [from] is from his 3 by 3 tiles: the player is next to him, not diagonally. */
    private fun towards(from: CoordGrid): Pair<Int, Int> {
        val at = boss().coords
        fun side(value: Int, low: Int): Int = if (value < low) -1 else if (value > low + 2) 1 else 0
        return side(from.x, at.x) to side(from.z, at.z)
    }

    /** The nearest tile out of his way to one [side] of him: two steps from the middle of the three in front of him. */
    private fun beside(from: CoordGrid, side: Int): CoordGrid {
        val at = boss().coords
        val (dx, dz) = towards(from)
        check((dx == 0) != (dz == 0)) { "player $from, bull $at" }
        val out = if (side < 0) -1 else 3
        return if (dx != 0) CoordGrid(from.x, at.z + out, 0) else CoordGrid(at.x + out, from.z, 0)
    }

    private fun PlaythroughBuilder.release() {
        releaseBull()
        expectNpc(BOSS, near = PEN_GATE, radius = 30)
    }

    /** At the pen's gate, with him released: he attacks by himself. */
    private fun GameTestState.field(block: PlaythroughBuilder.() -> Unit) = world {
        forceState(IdesOfMilk.BULL_TASK)
        for (stat in listOf("attack", "strength", "defence", "hitpoints", "magic", "ranged")) setLevel(stat, 99)
        setVarp("option_nodef", 1)
        // In a new test world's first ticks everyone counts as just out of a fight.
        idle(20)
        timedRun("a logout takes him away") {
            release()
            server("he attacks by himself") { attacks(it) }
            block()
        }
    }

    private fun GameTestState.world(block: PlaythroughBuilder.() -> Unit) {
        val real = realCollision()
        FinaleHits.recorded { recorded ->
            hits = recorded
            runPlaythrough(
                playthrough(
                    IDES_OF_MILK, IdesOfMilk::class, BossArenaScript::class, TempSpawnsScript::class, PlayerDeathScript::class,
                    FinaleSight::class, FightWorld::class, CaveMap::class,
                ) {
                    combat = true
                    block()
                }
            ) {
                scope = this
                CaveMap.load(checkNotNull(real) { "no real map loaded" }, xs = 3232..3279, zs = 3248..3311)
            }
        }
    }

    private companion object {
        const val BOSS = "cowboss_unnamed"
        const val FULL = 58
        const val ATTACKS_WITHIN = 40
        const val SPECIAL_WITHIN = 300
        /** The charge comes 3 ticks after its warning and the stomp 4; a second stomp no sooner than 8. */
        const val LANDED = 5
        val LEVEL_30 = CombatStats(attack = 30, strength = 30, defence = 30, hitpoints = 30, ranged = 1, magic = 1, prayer = 1)

        /** `IdesOfMilk.BULL_SPAWN`, and where he used to appear. */
        val APPEARS = CoordGrid(3262, 3290, 0)
        val IN_THE_PEN = CoordGrid(3263, 3297, 0)
        /** With room to charge on every side, and nothing between here and the gate for him to get caught on. */
        val OPEN = CoordGrid(3259, 3281, 0)
        /** PlayerDeath's default respawn (0_50_50_21_18). */
        val RESPAWN = CoordGrid(3221, 3218, 0)
    }
}
