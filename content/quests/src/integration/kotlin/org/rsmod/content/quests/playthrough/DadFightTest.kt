package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.freeze.isStunned
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.deathplateau.DeathPlateau.Companion.DEATH_PLATEAU
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.restored
import org.rsmod.content.quests.trollstronghold.TrollStronghold
import org.rsmod.content.quests.trollstronghold.TrollStronghold.Companion.TROLL_STRONGHOLD
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.map.CoordGrid

/**
 * Dad's fight in Troll Stronghold, in the troll arena with its real walls (content/bosses/specs/dad.toml). Set by hand:
 * the quest's stage and Death Plateau; for the fights about what comes after, level 99 combat stats, no Auto Retaliate
 * and hitpoints refilled every tick in place of food. The three fights with a gear set are real ones, with its food.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DadFightTest {
    /* Beaten, he begs: both answers go on with the quest */

    @Test
    fun GameTestState.`beaten, he begs, and after "I'll be going now" he won't fight again`() = arena {
        beat(then = listOf("I'll be going now."))
        expectState(TrollStronghold.DAD)
        server("he is unhurt and lets the player be") { player -> standsDown(player) }
        npcOp(DAD, "Attack", at = DAD_SPAWN, expectDialogue = false)
        expectMessage("You don't need to fight him again.")
        server("no new fight") { player -> assertTrue(FinaleSight.target(DAD) !== player, FinaleSight.look(player, DAD)) }
    }

    @Test
    fun GameTestState.`"I'm not done yet" lets the player kill him, with what the blow left him, and the quest goes on`() = arena {
        beat(then = listOf("I'm not done yet! Prepare to die!"))
        // With what the blow left him (at most 10) the player's next hits kill him; the first run saw him at 0 straight after.
        server("he dies of the player's next blows") { player ->
            val dad = dad()
            assertTrue(dad.hitpoints <= GIVES_UP_AT, "${dad.hitpoints} hitpoints: the blow's hitpoints weren't kept")
            var t = 0
            while (t++ < DIES_WITHIN && FinaleSight.npc(DAD)?.let { it.isSlotAssigned && it.hitpoints > 0 } == true) tick(player)
            assertTrue(FinaleSight.npc(DAD)?.let { !it.isSlotAssigned || it.hitpoints <= 0 } ?: true, FinaleSight.look(player, DAD))
        }
        expectState(TrollStronghold.DAD)
    }

    /**
     * rsmod-backlog#1386: while one player finishes him, another player's attack is refused (the engine's single-combat
     * rule, "Someone else is fighting that."): a blow of theirs would make him give up again, back at full health, and
     * take the first player's kill. Green on main from the start; it keeps it so.
     */
    @Test
    fun GameTestState.`while one player finishes him another can't attack him, and the kill stays the first player's`() = arena {
        beat(then = listOf("I'm not done yet! Prepare to die!"))
        server("another player attacks him all the while; the first player's blows kill him") { player ->
            val other = scope.registerPlayer(DAD_SPAWN.translate(-2, 0), uuid = OTHER_UUID)
            with(scope) {
                for (stat in listOf(stats.hitpoints, stats.attack, stats.strength, stats.defence)) other.setBaseLevel(stat, 99)
            }
            other.restored()
            var t = 0
            while (t++ < DIES_WITHIN && FinaleSight.npc(DAD)?.let { it.isSlotAssigned && it.hitpoints > 0 } == true) {
                val dad = dad()
                assertTrue(dad.hitpoints <= GIVES_UP_AT, "${dad.hitpoints} hitpoints after $t ticks: he gave up again, healed")
                if (other.interaction == null) with(scope) { other.opNpc2(dad) }
                other.restored()
                tick(player)
            }
            assertTrue(FinaleSight.npc(DAD)?.let { !it.isSlotAssigned || it.hitpoints <= 0 } ?: true, FinaleSight.look(player, DAD))
        }
        expectState(TrollStronghold.DAD)
    }

    /** A blow from above 10 that takes all his hitpoints: he gives up all the same, and isn't left dead without the progress. */
    @Test
    fun GameTestState.`a big blow from above 10 doesn't kill him or skip the quest step`() = FinaleHits.recorded { hits -> arena {
        // In the arena: run 50679953829 had the player still in Lumbridge, 600 tiles away, and the blow queued at him (60)
        // never landed there. The blow in one step, the ticks as steps of their own (as ArrgFightTest).
        server("one blow of 60 at 40 hitpoints, from next to him") { player ->
            with(scope) { player.telejump(OPEN) }
            dad().hitpoints = 40
            FinaleSight.hit(DAD, player, 60)
        }
        idle(3)
        server("he gave up, unhurt, and the step is done") { player ->
            val dad = dad()
            val seen = "state ${player.questState(TROLL_STRONGHOLD)}; queued at him ${hits.atNpcs.map { it.damage }}; ${FinaleSight.look(player, DAD)}"
            assertEquals(FULL, dad.hitpoints, "he gave up and is unhurt: $seen")
            assertEquals(TrollStronghold.DAD, player.questState(TROLL_STRONGHOLD), seen)
        }
        idle(10)
        server("still alive") { player -> assertEquals(FULL, dad().hitpoints, FinaleSight.look(player, DAD)) }
    } }

    /* Leaving him while he begs */

    @Test
    fun GameTestState.`a logout while he begs keeps the progress, and he won't fight again`() = arena {
        beat(then = null)
        relogHere(restart = false)
        expectState(TrollStronghold.DAD)
        server("unhurt, and he lets the player be") { player -> standsDown(player) }
        npcOp(DAD, "Attack", at = DAD_SPAWN, expectDialogue = false)
        expectMessage("You don't need to fight him again.")
    }

    @Test
    fun GameTestState.`dying while he begs keeps the progress`() = arena {
        beat(then = null)
        server("a lethal hit") { player ->
            player.setFeature(Feature.InfiniteHealth, false)
            player.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
        }
        idle(15)
        server("dead, and back in Lumbridge") { player ->
            assertTrue(player.coords.chebyshevDistance(RESPAWN) <= 2, "at ${player.coords}")
            player.setFeature(Feature.InfiniteHealth, true)
        }
        expectState(TrollStronghold.DAD)
    }

    @Test
    fun GameTestState.`walking off while he begs keeps the progress, and the north gate lets the player out`() = arena {
        beat(then = null)
        server("away from him, to the gate") { player -> with(scope) { player.telejump(BY_GATE) } }
        idle(10)
        expectState(TrollStronghold.DAD)
        server("he doesn't follow") { player -> standsDown(player) }
        locOp("troll_stronghold_arena_exit_left", "Open", near = ARENA_GATE, radius = 1, side = Side.South)
        server("out of the arena") { player -> assertTrue(player.coords.z > GATE_Z, "at ${player.coords}") }
    }

    /* The north gate before he is beaten */

    /** Wiki "Troll Stronghold": "No human pass through arena without defeating Dad!", and he attacks. */
    @Test
    fun GameTestState.`the north gate before he is beaten, he shouts and attacks, and the gate stays shut`() = arena {
        val shouts = ArrayList<String>()
        server("listen to him, and go to the gate") { player ->
            val dad = dad()
            val old = dad.infoProtocol
            dad.infoProtocol =
                object : NpcInfoProtocol by old {
                    override fun setSay(text: String) {
                        shouts += text
                        old.setSay(text)
                    }
                }
            with(scope) { player.telejump(BY_GATE) }
        }
        locOp("troll_stronghold_arena_exit_left", "Open", near = ARENA_GATE, radius = 1, side = Side.South)
        server("he comes for the player, who is still inside") { player ->
            repeat(GATE_TICKS) { tick(player) }
            assertEquals(listOf("No human pass through arena without defeating Dad!"), shouts)
            assertTrue(FinaleSight.target(DAD) === player, FinaleSight.look(player, DAD))
            assertTrue(player.coords.z <= GATE_Z, "at ${player.coords}")
        }
        expectState(TrollStronghold.STARTED)
    }

    /* His giant swing: every attack throws here (BossSpecEngine.alwaysTrigger) */

    @Test
    fun GameTestState.`in the open his swing throws the player 3 tiles straight away from him and stuns`() = throws(OPEN) { player, from, to ->
        assertEquals(3, from.chebyshevDistance(to), "from $from to $to")
        val dx = to.x - from.x
        val dz = to.z - from.z
        assertTrue((dx == 0 || kotlin.math.abs(dx) == 3) && (dz == 0 || kotlin.math.abs(dz) == 3), "straight: from $from to $to")
        assertTrue(inArena(to), "$to is outside the arena")
        val dad = dad()
        val centre = dad.coords.translate(1, 1)
        assertTrue(to.chebyshevDistance(centre) > from.chebyshevDistance(centre), "away from him at ${dad.coords}")
        stunned(player)
    }

    /** Wiki: next to a wall he doesn't knock the player back, but the stun stays. */
    @Test
    fun GameTestState.`against the arena's wall the player isn't moved, but is stunned`() = throws(SOUTH_TIP, moves = false) { player, from, to ->
        assertEquals(from, to)
        stunned(player)
    }

    @Test
    fun GameTestState.`by the north gate the throw never ends behind it`() = throws(BY_GATE, moves = null) { player, _, to ->
        assertTrue(to.z <= GATE_Z, "behind the gate: $to")
        assertTrue(inArena(to), "$to is outside the arena")
        stunned(player)
    }

    /** Wiki "Stun (status)": no walking and no attacking, but eating still works. */
    @Test
    fun GameTestState.`stunned, the player can still eat`() = throws(OPEN, food = true) { player, _, _ ->
        assertTrue(player.isFrozen() && player.actionDelay > player.currentMapClock, "not stunned")
        val before = sharks(player)
        eat(player)
        tick(player)
        val after = sharks(player)
        assertEquals(before - 1, after, "a shark eaten while stunned")
    }

    /** Ours (the Wiki doesn't say): Protect from Melee blocks his hits, not his throw. */
    @Test
    fun GameTestState.`Protect from Melee blocks his hits but not his throw`() = throws(OPEN, prayer = true) { player, from, to ->
        assertEquals(3, from.chebyshevDistance(to), "from $from to $to")
        stunned(player)
    }

    /**
     * Wiki "Stun (status)": "Stuns disable a player's ability to perform several game actions such as attacking and moving."
     * With Auto Retaliate on, his hit doesn't start an attack from where the swing threw the player (rsmod-backlog#1395:
     * "A magical force stops you from moving." and "I can't reach that!" after every swing).
     */
    @Test
    fun GameTestState.`stunned, the player doesn't retaliate`() = throws(OPEN, retaliate = true) { player, from, to ->
        assertEquals(3, from.chebyshevDistance(to), "from $from to $to")
        stunned(player)
    }

    /* The whole fight with each set of gear: real attacks, real food */

    @Test
    fun GameTestState.`with low melee gear he can be beaten`() = withGear(CombatGear.LOW_MELEE)

    @Test
    fun GameTestState.`with medium melee gear he can be beaten`() = withGear(CombatGear.MEDIUM_MELEE)

    @Test
    fun GameTestState.`with end game melee gear he can be beaten`() = withGear(CombatGear.END_GAME_MELEE)

    private fun GameTestState.withGear(gear: CombatGear) = FinaleHits.recorded { hits -> world {
        completeOtherQuest(DEATH_PLATEAU)
        forceState(TrollStronghold.STARTED)
        worldNpc(DAD, at = DAD_SPAWN)
        putOn(gear)
        give(gear.food, EXTRA_FOOD)
        setVarp("option_nodef", 1)
        idle(20)
        fightUntil(DAD, "he gives up", gear.stats, at = DAD_SPAWN, maxTicks = GEAR_TICKS, spawned = true, food = gear.food,
            then = listOf("I'll be going now.")) { player, _ ->
            player.questState(TROLL_STRONGHOLD) >= TrollStronghold.DAD
        }
        // His swings, whatever they hit for: with the better sets the fight can end before one does damage.
        server("he fought back") {
            assertTrue(hits.all.isNotEmpty(), "he never attacked the player")
            // The long fight with the low set: his hits land and do damage (the first run had him hurt the player here).
            if (gear == CombatGear.LOW_MELEE) assertTrue(hits.all.any { it.damage > 0 }, "no hit of his did damage: ${hits.all.map { it.damage }}")
        }
        expectState(TrollStronghold.DAD)
        server("he lives, unhurt") { assertEquals(FULL, dad().hitpoints) }
    } }

    /* Helpers */

    /** Brings him low by hand, then the player's own attack makes him give up; [then]: the answer, or none (left open). */
    private fun PlaythroughBuilder.beat(then: List<String>?) {
        server("nearly beaten") { dad().hitpoints = NEARLY }
        fightUntil(DAD, "he gives up", CombatStats.END_GAME, at = DAD_SPAWN, spawned = true, then = then) { player, _ ->
            player.restored()
            player.questState(TROLL_STRONGHOLD) >= TrollStronghold.DAD
        }
    }

    private fun standsDown(player: Player) {
        repeat(ATTACKS_WITHIN) { tick(player) }
        val dad = dad()
        assertEquals(FULL, dad.hitpoints, "his hitpoints")
        assertTrue(FinaleSight.target(DAD) !== player, FinaleSight.look(player, DAD))
    }

    /**
     * [at]: where the player waits for him. [moves]: whether the throw has to move the player (null: either). [check] gets
     * the tile before and after the first throw, on the tick after it.
     */
    private fun GameTestState.throws(
        at: CoordGrid,
        moves: Boolean? = true,
        food: Boolean = false,
        prayer: Boolean = false,
        retaliate: Boolean = false,
        check: (Player, CoordGrid, CoordGrid) -> Unit,
    ) = FinaleHits.recorded { hits ->
        BossSpecEngine.alwaysTrigger = true
        try {
            arena {
                if (food) give(FOOD, 2)
                if (prayer) pray("protect_from_melee")
                if (retaliate) setVarp("option_nodef", 0)
                server("he comes and swings") { player ->
                    with(scope) { player.telejump(at) }
                    tick(player)
                    FinaleSight.strike(DAD, player, 0)
                    var thrown: Pair<CoordGrid, CoordGrid>? = null
                    val heard = mutableListOf<String>()
                    for (t in 1..SWING_TICKS) {
                        val before = player.coords
                        val seen = hits.specials.count { it == SWING }
                        tick(player)
                        heard += scope.client.filterIsInstance<MessageGame>().map { it.message }
                        if (hits.specials.count { it == SWING } > seen) {
                            thrown = before to player.coords
                            break
                        }
                    }
                    val (from, to) = checkNotNull(thrown) { "no giant swing: ${FinaleSight.look(player, DAD)}" }
                    if (moves != null) assertEquals(moves, from != to, "moved from $from to $to")
                    check(player, from, to)
                    if (retaliate) {
                        // The rest of the stun: it ends with the player still where the swing threw him.
                        repeat(STUN_TICKS) {
                            tick(player)
                            heard += scope.client.filterIsInstance<MessageGame>().map { it.message }
                        }
                        val refused = heard.filter { it == "I can't reach that!" || it == "A magical force stops you from moving." }
                        assertTrue(refused.isEmpty(), "a stunned player tried to retaliate: $heard")
                    }
                    if (prayer) assertTrue(hits.all.all { it.damage == 0 }, "hits through the prayer: ${hits.all.map { it.damage }}")
                }
            }
        } finally {
            BossSpecEngine.alwaysTrigger = false
        }
    }

    private fun stunned(player: Player) {
        assertTrue(player.isFrozen(), "can walk")
        assertTrue(player.isStunned(), "not stunned (only bound)")
        assertTrue(player.actionDelay > player.currentMapClock, "can attack (action delay ${player.actionDelay}, now ${player.currentMapClock})")
        assertNull(player.interaction, "still attacking")
    }

    private fun sharks(player: Player): Int = player.inv.indices.count { player.inv[it]?.id == PlaythroughNames.obj(FOOD) }

    private fun eat(player: Player) {
        val type = scope.objTypes.types.getValue(PlaythroughNames.obj(FOOD))
        val slot = player.inv.indices.first { player.inv[it]?.id == type.id }
        scope.eventBus.publish(IfOverlayButton(player, components.inv_items, slot, type, IfButtonOp.Op2))
    }

    private fun inArena(c: CoordGrid): Boolean = c.x in 2897..2924 && c.z in 3598..GATE_Z && c.level == 0

    private fun dad(): Npc = checkNotNull(FinaleSight.npc(DAD)) { "Dad isn't here" }

    private fun tick(player: Player) {
        player.restored()
        scope.advance()
    }

    /** The test world; set at the start of each playthrough (these tests run one at a time). */
    private lateinit var scope: GameTestScope

    /** In the arena, the quest started, Dad at his place. */
    private fun GameTestState.arena(block: PlaythroughBuilder.() -> Unit) = world {
        completeOtherQuest(DEATH_PLATEAU)
        forceState(TrollStronghold.STARTED)
        for (stat in listOf("attack", "strength", "defence", "hitpoints", "magic", "ranged", "prayer")) setLevel(stat, 99)
        give("rune_scimitar")
        wear("rune_scimitar")
        setVarp("option_nodef", 1)
        worldNpc(DAD, at = DAD_SPAWN)
        // In a new test world's first ticks everyone counts as just out of a fight.
        idle(20)
        block()
    }

    private fun GameTestState.world(block: PlaythroughBuilder.() -> Unit) {
        val real = realCollision()
        runPlaythrough(
            playthrough(
                TROLL_STRONGHOLD, TrollStronghold::class, PlayerDeathScript::class, FinaleSight::class, FightWorld::class,
                CaveMap::class,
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
        const val DAD = "troll_champion"
        const val SWING = "dad:giant_swing"
        const val FULL = 120
        const val GIVES_UP_AT = 10
        /** Above where he gives up, so the player's own blow ends it. */
        const val NEARLY = 15
        const val FOOD = "shark"
        const val EXTRA_FOOD = 12
        const val ATTACKS_WITHIN = 20
        const val DIES_WITHIN = 40
        /** A second player's account number; not the default, which is the first player's own. */
        const val OTHER_UUID = 777L
        const val GATE_TICKS = 30
        const val SWING_TICKS = 60
        /** dad.toml giant_swing stun_ticks. */
        const val STUN_TICKS = 3
        const val GEAR_TICKS = 1500

        /** His world spawn (the quest's npcs.toml, 0_45_56_31_28). */
        val DAD_SPAWN = CoordGrid(2911, 3612, 0)
        /** Open ground south-east of him, 3 tiles free in every direction. */
        val OPEN = CoordGrid(2915, 3606, 0)
        /** The arena's southern tip: walls to the south, west and east. */
        val SOUTH_TIP = CoordGrid(2909, 3598, 0)
        /** Inside the north gate (2916,3629); z above [GATE_Z] is outside. */
        val BY_GATE = CoordGrid(2916, 3627, 0)
        val ARENA_GATE = CoordGrid(2916, 3629, 0)
        const val GATE_Z = 3628
        /** PlayerDeath's default respawn (0_50_50_21_18). */
        val RESPAWN = CoordGrid(3221, 3218, 0)
    }
}
