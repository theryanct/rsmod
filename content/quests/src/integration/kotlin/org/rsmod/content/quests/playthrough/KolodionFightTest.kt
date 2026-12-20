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
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.poison.poisonValue
import org.rsmod.api.player.poison.setPoisonValue
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.generic.poison.Poison
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.magearena.MageArena
import org.rsmod.content.quests.magearena.MageArena.Companion.MAGE_ARENA_I
import org.rsmod.content.quests.magearena.WildernessAccess
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.endure
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.restored
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Kolodion's five forms in Mage Arena I, in the arena with its real walls. How hard and how often they hit is in
 * [QuestBossFiguresTest]. Set by hand, but for the whole fight from its start: the quest's stage, level 99 combat stats
 * and no Auto Retaliate. Hitpoints are refilled every tick in place of food.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KolodionFightTest {
    /** Wiki "Kolodion": "melee and ranged attacks cannot be used against him". Ours: recoil and poison don't hurt him either. */
    @Test
    fun GameTestState.`only magic hurts each of the five forms, and they come in turn`() = duel(MageArena.FIRST_FORM) {
        for ((index, form) in FORMS.withIndex()) {
            expectState(index + 1)
            server("every kind of hit on $form") { player ->
                val npc = boss(form)
                fun sent(type: HitType) = npc.queueHit(player, 1, type, 1, FightWorld.modifier).damage
                assertEquals(0, sent(HitType.Melee), "melee")
                assertEquals(0, sent(HitType.Ranged), "ranged")
                assertEquals(0, sent(HitType.Typeless), "recoil")
                assertEquals(0, npc.queueHit(1, HitType.Typeless, 1, FightWorld.modifier).damage, "poison")
                assertEquals(1, sent(HitType.Magic), "magic")
            }
            server("$form is beaten") { FinaleSight.hit(form, it, 200, HitType.Magic) }
            endure(KILLED_WITHIN)
            server("$form is gone") { assertNull(FinaleSight.npc(form)) }
        }
        expectState(MageArena.DEFEATED)
        expectNear(BANK, radius = 1)
    }

    /** The whole fight with clicks only: the talk that starts it, the player's own spells, and back in the bank with Kolodion. */
    @Test
    fun GameTestState.`from the talk with Kolodion through all five forms back to the bank, with the player's own spells`() = world {
        setLevel("magic", 60)
        setVarp("option_nodef", 1)
        for (rune in listOf("airrune", "firerune", "chaosrune")) give(rune, 2_000)
        idle(20)
        timedRun("a logout ends the duel") {
            talk("arenamage1", at = KOLODION, options = listOf("Can I fight here?", "Yes indeedy.", "Okay, let's fight."))
            for ((index, form) in FORMS.withIndex()) {
                expectState(index + 1)
                expectNpc(form, near = SPAWN, radius = 10)
                var target: Npc? = null
                var attacks = 0
                var ready = Int.MAX_VALUE
                val then = if (form == DEMON) emptyList<String>() else null
                fightUntil(form, "$form is beaten", CombatStats.END_GAME, at = SPAWN, maxTicks = 1_200, spawned = true, then = then) { player, npc ->
                    // Each attack sets when he is ready for the next.
                    if (npc.actionDelay > ready) attacks++
                    ready = npc.actionDelay
                    player.restored()
                    // The step itself clicks Attack, with bare hands.
                    if (npc.hitpoints > 0 && (target !== npc || player.interaction == null)) CaveMap.cast(player, "fire_bolt", npc)
                    target = npc
                    npc.hitpoints <= 0 || !npc.isSlotAssigned
                }
                if (form == DEMON) {
                    expectHeard("Well done, young adventurer; you truly are a worthy battle mage.")
                    expectHeard("Step into the magic pool.")
                    expectNotHeard("The dark energy.")
                }
                // The first has 3 hitpoints: he may not get to it.
                if (index > 0) server("$form fought back") { assertTrue(attacks >= 2, "$form attacked $attacks times") }
            }
            expectState(MageArena.DEFEATED)
            expectNear(BANK, radius = 1)
        }
    }

    /** Wiki "Mage Arena I": out by the lever "at any time"; "Kolodion will be in the form you left off at when you return". */
    @Test
    fun GameTestState.`out by the lever and back, he is in the form the player left, and attacks`() = duel(stage = 3) {
        lateinit var first: Npc
        server("hurt him") { first = boss(SPIDER).also { _ -> FinaleSight.hit(SPIDER, it, 40, HitType.Magic) } }
        endure(3)
        locOp("magearena_lever_out", "Pull", near = LEVER, radius = 1)
        expectNear(OUTSIDE, radius = 1)
        expectState(3)
        challenge(stage = 3)
        server("the same one, as hurt as he was") {
            assertEquals(1, FinaleSight.count(SPIDER), "spiders in the world")
            assertSame(first, boss(SPIDER))
            assertTrue(first.hitpoints <= 78 - 30, "${first.hitpoints} hitpoints")
            attacks(it, SPIDER)
        }
    }

    @Test
    fun GameTestState.`unhurt, he stays for as long as he attacks, and goes once left alone`() = duel(stage = 3) {
        server("his time runs out") { player ->
            val first = boss(SPIDER)
            FinaleSight.leavesIn(first, 20)
            repeat(130) { tick(player) }
            assertSame(first, FinaleSight.npc(SPIDER), FinaleSight.look(player, SPIDER))
            assertEquals(78, first.hitpoints)
            attacks(player, SPIDER)
            with(scope) { player.telejump(BANK) }
            repeat(120) { tick(player) }
            assertNull(FinaleSight.npc(SPIDER), FinaleSight.look(player, SPIDER))
        }
        expectState(3)
    }

    @Test
    fun GameTestState.`a logout takes him away, and he comes back in the same form`() = duel(stage = 3) {
        lateinit var first: Npc
        server("hurt him") { first = boss(SPIDER).also { _ -> FinaleSight.hit(SPIDER, it, 40, HitType.Magic) } }
        endure(3)
        relogHere(restart = false)
        expectState(3)
        server("he is gone") { assertNull(FinaleSight.npc(SPIDER)) }
        challenge(stage = 3)
        server("a new one, unhurt") {
            val now = boss(SPIDER)
            assertNotSame(first, now)
            assertEquals(78, now.hitpoints)
            attacks(it, SPIDER)
        }
    }

    @Test
    fun GameTestState.`after the player dies he can be fought again, in the same form`() = duel(stage = 4) {
        server("a lethal hit") { player ->
            player.setFeature(Feature.InfiniteHealth, false)
            player.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
        }
        idle(15)
        server("dead, and back in Lumbridge") { player ->
            assertTrue(player.coords.chebyshevDistance(RESPAWN) <= 2, "at ${player.coords}")
            player.setFeature(Feature.InfiniteHealth, true)
        }
        expectState(4)
        challenge(stage = 4)
        server("one ghost, who attacks") {
            assertEquals(1, FinaleSight.count(GHOST), "ghosts in the world")
            attacks(it, GHOST)
        }
    }

    /** Wiki "Mage Arena I": "players will be teleported out of the arena, and Kolodion will congratulate them". */
    @Test
    fun GameTestState.`a spell in the air when he is beaten doesn't land in the bank, and closing the chat loses nothing`() = duel(stage = 5) {
        server("beaten, with his spell on its way") { player ->
            player.queueHit(boss(DEMON), delay = 20, type = HitType.Magic, damage = 20)
            FinaleSight.hit(DEMON, player, 200, HitType.Magic)
            val ticks = (1..19).firstOrNull { tick(player); player.questState(MAGE_ARENA_I) == MageArena.DEFEATED }
            assertNotNull(ticks, "beaten before the spell lands")
            scope.advance()
            assertTrue(player.coords.chebyshevDistance(BANK) <= 1, "at ${player.coords}")
            player.restored()
            repeat(30) { scope.advance() }
            assertEquals(99, player.hitpoints, "hitpoints, 30 ticks later")
        }
        // The next step closes his chat.
        talk("arenamage1", at = KOLODION)
        expectHeard("Step into the magic pool.")
        expectState(MageArena.DEFEATED)
        locOp("magearena_waterportal1", "Step-into", near = BANK)
        expectNear(CoordGrid(2508, 4689, 0), radius = 1)
    }

    /** Being moved would cut their death short, and leave them at 0 hitpoints. */
    @Test
    fun GameTestState.`a player who is dying when he is beaten isn't moved, and has still won`() = duel(stage = 5) {
        server("beaten, with the player at 0 hitpoints") { player ->
            FinaleSight.hit(DEMON, player, 200, HitType.Magic)
            for (i in 1..KILLED_WITHIN) {
                if (player.questState(MAGE_ARENA_I) == MageArena.DEFEATED) break
                if (boss(DEMON).hitpoints <= 0) player.statMap.setCurrentLevel(stats.hitpoints, 0) else player.restored()
                scope.advance()
            }
            assertEquals(MageArena.DEFEATED, player.questState(MAGE_ARENA_I))
            assertEquals(0, player.hitpoints, "hitpoints when he was beaten")
            // They die as anyone does: from the arena to the respawn, and never in the bank.
            val seen = (1..15).map { scope.advance(); player.coords }
            assertTrue(seen.none { it.chebyshevDistance(BANK) <= 12 }, "moved: $seen")
            assertTrue(seen.last().chebyshevDistance(RESPAWN) <= 2, "where they end up: $seen")
        }
        expectState(MageArena.DEFEATED)
    }

    @Test
    fun GameTestState.`beaten after the player has left, they stay where they are, and Kolodion tells them what comes next`() = duel(stage = 5) {
        locOp("magearena_lever_out", "Pull", near = LEVER, radius = 1)
        expectNear(OUTSIDE, radius = 1)
        server("their last spell") { FinaleSight.hit(DEMON, it, 200, HitType.Magic) }
        endure(KILLED_WITHIN)
        expectState(MageArena.DEFEATED)
        expectNear(OUTSIDE, radius = 1)
        talk("arenamage1", at = KOLODION)
        expectHeard("Step into the magic pool.")
    }

    /** Wiki "Kolodion": poisonous. How often and how hard is the game's rule for every npc: 1 in 4, from 3. */
    @Test
    fun GameTestState.`his spells poison one time in four, only when they hurt, and never through Protect from Magic`() =
        FinaleHits.recorded { hits ->
            duel(stage = 5, poison = true) {
                fun spells(player: Player, ticks: Int): Pair<Int, Int> {
                    var hurt = 0
                    var poisoned = 0
                    player.setPoisonValue(0)
                    repeat(ticks) {
                        val before = hits.all.size
                        boss(DEMON).hitpoints = 107 - 10
                        tick(player)
                        val hurtNow = hits.all.drop(before).any { it.damage > 0 }
                        if (hurtNow) hurt++
                        if (player.poisonValue != 0) {
                            assertEquals(3 * 5, player.poisonValue, "3 damage, five times")
                            assertTrue(hurtNow, "poisoned without damage")
                            poisoned++
                            player.setPoisonValue(0)
                        }
                    }
                    return hurt to poisoned
                }
                server("400 spells") { player ->
                    val (hurt, poisoned) = spells(player, ticks = 1_600)
                    println("$hurt spells that hurt, $poisoned poisoned")
                    assertTrue(hurt > 250, "$hurt spells that hurt")
                    assertEquals(25.0, poisoned * 100.0 / hurt, 7.0, "% of them that poisoned")
                }
                setLevel("prayer", 99)
                pray("protect_from_magic")
                server("50 spells against the prayer") { player ->
                    val before = hits.all.size
                    assertEquals(0 to 0, spells(player, ticks = 200), "that hurt, and that poisoned")
                    assertTrue(hits.all.size - before >= 45, "${hits.all.size - before} spells")
                }
            }
        }

    /** The largest forms are 3 by 3, and the arena has skeletons in it. */
    @Test
    fun GameTestState.`there is room where his forms appear`() {
        val map = checkNotNull(realCollision()) { "no real map loaded" }
        val solid = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
        val tiles = (0..2).flatMap { dx -> (0..2).map { dz -> SPAWN.translate(dx, dz) } }
        assertEquals(emptyList<CoordGrid>(), tiles.filter { map[it.x, it.z, it.level] and solid != 0 }, "blocked")
        assertTrue(map[3105, 3938, 0] and solid != 0, "the skeleton beside it is on the map")
    }

    /* The fight */

    private fun boss(form: String): Npc = checkNotNull(FinaleSight.npc(form)) { "$form isn't here" }

    private fun tick(player: Player) {
        player.restored()
        scope.advance()
    }

    /** He goes for [player], within a few ticks. */
    private fun attacks(player: Player, form: String) {
        val seen =
            (1..ATTACKS_WITHIN).map {
                tick(player)
                FinaleSight.look(player, form)
            }
        val npc = boss(form)
        check(FinaleSight.target(form) === player && npc.actionDelay > npc.currentMapClock - SLOWEST) {
            "$form doesn't attack:\n${seen.joinToString("\n")}"
        }
    }

    /** The test world; set at the start of each playthrough (these tests run one at a time). */
    private lateinit var scope: GameTestScope

    private fun PlaythroughBuilder.challenge(stage: Int) {
        npcOp("arenamage1", "Talk-to", at = KOLODION, expectDialogue = false)
        idle(2)
        expectNpc(FORMS[stage - 1], near = SPAWN, radius = 12)
    }

    /** In the arena, against the form of this [stage], who attacks by himself. */
    private fun GameTestState.duel(stage: Int, poison: Boolean = false, block: PlaythroughBuilder.() -> Unit) = world(poison) {
        forceState(stage)
        for (stat in listOf("attack", "strength", "defence", "hitpoints", "magic", "ranged")) setLevel(stat, 99)
        setVarp("option_nodef", 1)
        // In a new test world's first ticks everyone counts as just out of a fight.
        idle(20)
        timedRun("a logout ends the duel") {
            challenge(stage)
            server("he attacks by himself") { attacks(it, FORMS[stage - 1]) }
            block()
        }
    }

    private fun GameTestState.world(poison: Boolean = false, block: PlaythroughBuilder.() -> Unit) {
        val real = realCollision()
        val scripts =
            listOf(
                MageArena::class, WildernessAccess::class, TempSpawnsScript::class, PlayerDeathScript::class,
                FinaleSight::class, FightWorld::class, CaveMap::class,
            ) + listOfNotNull(Poison::class.takeIf { poison })
        runPlaythrough(
            playthrough(MAGE_ARENA_I, *scripts.toTypedArray()) {
                combat = true
                block()
            }
        ) {
            scope = this
            val map = checkNotNull(real) { "no real map loaded" }
            CaveMap.load(map, xs = 3080..3135, zs = 3904..3967)
            CaveMap.load(map, xs = 2528..2551, zs = 4704..4727)
        }
    }

    private companion object {
        const val SPIDER = "kolspider"
        const val GHOST = "kolethereal"
        const val DEMON = "koldemon"
        /** In the Wiki's order. */
        val FORMS = listOf("kolhuman", "kologre", SPIDER, GHOST, DEMON)
        const val ATTACKS_WITHIN = 12
        const val SLOWEST = 7
        /** Ticks from his last hit to what follows, with room to spare. */
        const val KILLED_WITHIN = 15

        val SPAWN = CoordGrid(3106, 3938, 0)
        val KOLODION = coords("0_39_73_41_45")
        val BANK = CoordGrid(2538, 4716, 0)
        /** The arena's lever, on its north wall, and where it takes the player. */
        val LEVER = CoordGrid(3105, 3952, 0)
        val OUTSIDE = CoordGrid(3104, 3957, 0)
        /** PlayerDeath's default respawn (0_50_50_21_18). */
        val RESPAWN = CoordGrid(3221, 3218, 0)
    }
}
