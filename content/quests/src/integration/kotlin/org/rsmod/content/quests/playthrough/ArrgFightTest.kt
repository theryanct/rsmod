package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.endure
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.restored
import org.rsmod.content.quests.playthrough.TrollRomancePlaythroughTest.Companion.toArrg
import org.rsmod.content.quests.trollromance.TrollRomance
import org.rsmod.content.quests.trollromance.TrollRomance.Companion.TROLL_ROMANCE
import org.rsmod.content.quests.trollstronghold.TrollStronghold.Companion.TROLL_STRONGHOLD
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

/**
 * Arrg's fight in Troll Romance, in the troll arena with its real walls. How hard and how often he hits is in
 * [QuestBossFiguresTest]. Set by hand, but for the whole quest: the quest's stage, Troll Stronghold, level 99 combat
 * stats and no Auto Retaliate. Hitpoints are refilled every tick in place of food.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ArrgFightTest {
    /** Wiki "Troll Romance": onto the raised land in the north-west, then to the west gate: the mountain holds him. */
    @Test
    fun GameTestState.`at the west gate he gets stuck behind the mountain and can't hit the player`() =
        FinaleHits.recorded { hits ->
            arena {
                server("he follows onto the raised land") { player ->
                    with(scope) { player.telejump(RAISED_LAND) }
                    repeat(25) { tick(player) }
                    attacks(player)
                }
                server("stuck, and no hit for 100 ticks") { player ->
                    with(scope) { player.telejump(WEST_GATE) }
                    // A hit that was already on its way.
                    repeat(10) { tick(player) }
                    val (before, at) = hits.all.size to boss().coords
                    repeat(100) { tick(player) }
                    println(FinaleSight.look(player, ARRG))
                    assertEquals(at, boss().coords, "where he is")
                    assertEquals(0, hits.all.size - before, "hits on the player")
                    assertSame(player, FinaleSight.target(ARRG), "he still wants to")
                }
                server("back in the open he hits again") { player ->
                    with(scope) { player.telejump(ARENA) }
                    repeat(25) { tick(player) }
                    attacks(player)
                }
            }
        }

    @Test
    fun GameTestState.`challenged again, the same Arrg is there, as hurt as he was`() = arena {
        lateinit var first: Npc
        server("hurt him") { first = boss().also { _ -> FinaleSight.hit(ARRG, it, 60) } }
        endure(3)
        challenge()
        server("the same one, and only one") {
            assertEquals(1, FinaleSight.count(ARRG), "Arrgs in the world")
            assertSame(first, boss())
            assertTrue(first.hitpoints <= FULL - 50, "${first.hitpoints} hitpoints")
            attacks(it)
        }
    }

    /** Wiki "Troll Romance": "he will disappear after a few minutes". Ours: not while he is hurt and fighting. */
    @Test
    fun GameTestState.`unhurt, he leaves when his time is up, and can be challenged again`() = arena {
        lateinit var first: Npc
        server("his time is up") { player ->
            first = boss()
            FinaleSight.leavesIn(first, 20)
            repeat(25) { tick(player) }
            assertNull(FinaleSight.npc(ARRG), FinaleSight.look(player, ARRG))
        }
        expectState(TrollRomance.FLOWER_GIVEN)
        challenge()
        server("a new one, unhurt") { aNewOne(first, it) }
    }

    @Test
    fun GameTestState.`a logout takes him away, and a new challenge brings a new one`() = arena {
        lateinit var first: Npc
        server("hurt him") { first = boss().also { _ -> FinaleSight.hit(ARRG, it, 60) } }
        endure(3)
        relogHere(restart = false)
        expectState(TrollRomance.FLOWER_GIVEN)
        server("he is gone") { assertNull(FinaleSight.npc(ARRG)) }
        challenge()
        server("a new one, unhurt") { aNewOne(first, it) }
    }

    @Test
    fun GameTestState.`after the player dies he can be challenged again`() = arena {
        server("a lethal hit") { player ->
            player.setFeature(Feature.InfiniteHealth, false)
            player.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
        }
        idle(15)
        server("dead, and back in Lumbridge") { player ->
            assertTrue(player.coords.chebyshevDistance(RESPAWN) <= 2, "at ${player.coords}")
            player.setFeature(Feature.InfiniteHealth, true)
        }
        expectState(TrollRomance.FLOWER_GIVEN)
        challenge()
        server("one Arrg, who attacks") {
            assertEquals(1, FinaleSight.count(ARRG), "Arrgs in the world")
            attacks(it)
        }
    }

    @Test
    fun GameTestState.`a kill that is mostly another player's gives nobody the quest, and he can be challenged again`() = arena {
        lateinit var first: Npc
        lateinit var other: Player
        server("another player does most of it") { player ->
            first = boss()
            first.hitpoints = FULL
            other = scope.registerPlayer(ARENA.translate(-3, 0), uuid = 777L)
            FinaleSight.hit(ARRG, other, FULL - 20)
            FinaleSight.hit(ARRG, player, 20)
        }
        endure(12)
        server("he is dead") { assertNull(FinaleSight.npc(ARRG), FinaleSight.look(it, ARRG)) }
        expectState(TrollRomance.FLOWER_GIVEN)
        server("nothing for the other player") { assertEquals(0, other.questState(TROLL_ROMANCE)) }
        challenge()
        server("a new one, unhurt") { aNewOne(first, it) }
    }

    /** Wiki "Troll Romance": "he will dramatically shout his name and fall to the ground"; Wiki "Arrg": always bones. */
    @Test
    fun GameTestState.`killed, he shouts his name before he falls, and leaves bones`() = arena {
        server("the last hit") { player ->
            val arrg = boss()
            val shouts = ArrayList<String>()
            val old = arrg.infoProtocol
            arrg.infoProtocol =
                object : NpcInfoProtocol by old {
                    override fun setSay(text: String) {
                        // Still there to say it.
                        if (FinaleSight.npc(ARRG) === arrg) shouts += text
                        old.setSay(text)
                    }
                }
            val before = bonesNear(arrg.coords)
            repeat(3) { tick(player) }
            assertEquals(emptyList<String>(), shouts, "before he dies")
            val at = arrg.coords
            FinaleSight.hit(ARRG, player, 200)
            repeat(12) { tick(player) }
            assertEquals(listOf("Arrg!"), shouts)
            assertNull(FinaleSight.npc(ARRG))
            assertEquals(1, bonesNear(at) - before, "bones near $at")
        }
        expectState(TrollRomance.ARRG_DEAD)
    }

    /** The whole quest, and then him, with clicks only and the player's own attacks. */
    @Test
    fun GameTestState.`the quest from start to end, with the real fight`() = world {
        toArrg()
        give("rune_scimitar")
        wear("rune_scimitar")
        challenge()
        var hurt = 0
        fightUntil(ARRG, "he is dead", CombatStats.END_GAME, at = ARENA, maxTicks = 400, spawned = true) { player, arrg ->
            if (player.hitpoints < 99) hurt++
            player.restored()
            arrg.hitpoints <= 0 || !arrg.isSlotAssigned
        }
        server("he fought back") { assertTrue(hurt >= 3, "he hurt the player $hurt times") }
        expectState(TrollRomance.ARRG_DEAD)
        talk("trollromance_ug", at = UG)
        expectComplete()
        expectCarrying("uncut_diamond")
    }

    /* His fight */

    private fun boss(): Npc = checkNotNull(FinaleSight.npc(ARRG)) { "Arrg isn't here" }

    /** As they are or noted: the server can give drops as notes. */
    private fun bonesNear(at: CoordGrid): Int = listOf("bones", "cert_bones").sumOf { FinaleSight.onFloorNear(it, at, radius = 4) }

    private fun tick(player: Player) {
        player.restored()
        scope.advance()
    }

    /** He goes for [player], within a few ticks. */
    private fun attacks(player: Player) {
        val seen =
            (1..ATTACKS_WITHIN).map {
                tick(player)
                FinaleSight.look(player, ARRG)
            }
        val arrg = boss()
        check(FinaleSight.target(ARRG) === player && arrg.actionDelay > arrg.currentMapClock - SPEED) {
            "he doesn't attack:\n${seen.joinToString("\n")}"
        }
    }

    private fun aNewOne(old: Npc, player: Player) {
        val now = boss()
        assertEquals(1, FinaleSight.count(ARRG), "Arrgs in the world")
        assertNotSame(old, now)
        assertEquals(FULL, now.hitpoints)
        assertNotNull(now.interaction, "who he fights")
        attacks(player)
    }

    /* Where it happens */

    /** The test world; set at the start of each playthrough (these tests run one at a time). */
    private lateinit var scope: GameTestScope

    private fun PlaythroughBuilder.challenge() {
        talk("trollromance_arrg", at = STRONGHOLD_ARRG, options = listOf("I am here to kill you!"))
        expectNpc(ARRG, near = ARENA, radius = 12)
    }

    /** In the arena, challenged: he attacks by himself. */
    private fun GameTestState.arena(block: PlaythroughBuilder.() -> Unit) = world {
        completeOtherQuest(TROLL_STRONGHOLD)
        forceState(TrollRomance.FLOWER_GIVEN)
        for (stat in listOf("attack", "strength", "defence", "hitpoints", "magic", "ranged")) setLevel(stat, 99)
        setVarp("option_nodef", 1)
        // In a new test world's first ticks everyone counts as just out of a fight.
        idle(20)
        timedRun("a logout takes him away") {
            challenge()
            server("he attacks by himself") { attacks(it) }
            block()
        }
    }

    private fun GameTestState.world(block: PlaythroughBuilder.() -> Unit) {
        val real = realCollision()
        runPlaythrough(
            playthrough(
                TROLL_ROMANCE, TrollRomance::class, TempSpawnsScript::class, PlayerDeathScript::class,
                FinaleSight::class, FightWorld::class, CaveMap::class,
            ) {
                combat = true
                block()
            }
        ) {
            scope = this
            CaveMap.load(checkNotNull(real) { "no real map loaded" }, xs = 2888..2935, zs = 3592..3639)
        }
    }

    private companion object {
        const val ARRG = "trollromance_arrg_attackable"
        const val FULL = 140
        const val SPEED = 4
        const val ATTACKS_WITHIN = 12

        /** Where the challenge takes the player; he starts 4 tiles to the north. */
        val ARENA = CoordGrid(2915, 3610, 0)
        val RAISED_LAND = CoordGrid(2904, 3622, 0)
        val WEST_GATE = CoordGrid(2897, 3619, 0)
        /** By Aga, on the stronghold's middle floor (the quest's npcs.toml). */
        val STRONGHOLD_ARRG = CoordGrid(2828, 10095, 1)
        val UG = CoordGrid(2827, 10065, 1)
        /** PlayerDeath's default respawn (0_50_50_21_18). */
        val RESPAWN = CoordGrid(3221, 3218, 0)
    }
}
