package org.rsmod.content.bosses

import jakarta.inject.Inject
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.repo.player.PlayerRepository
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.fightcaves.FightCaveVarBits
import org.rsmod.content.bosses.fightcaves.FightCaveVarps
import org.rsmod.content.bosses.fightcaves.FightCavesScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The TzHaar Fight Cave (FightCavesScript; Wiki "TzHaar Fight Cave"): the wave table, entering
 * starts wave 1, clearing a wave brings the next, a Tz-Kek splits, a relog restarts the wave,
 * Jad's death gives the fire cape and 8,032 Tokkul, and death is safe with the Tokkul earned.
 */
@Execution(ExecutionMode.SAME_THREAD)
class FightCavesTest {
    /** The world's npc list, set by [caveTest] for its case (JUnit makes a new instance per case). */
    private var npcList: NpcList? = null

    class Deps @Inject constructor(val players: PlayerRepository, val npcs: NpcList)

    @Test
    fun `waves follow the wiki table`() {
        fun short(wave: Int) = FightCavesScript.composition(wave).map { it.removePrefix("tzhaar_fightcave_swarm_") }
        check(short(1) == listOf("1a")) { "1: ${short(1)}" }
        check(short(2) == listOf("1a", "1b")) { "2: ${short(2)}" }
        check(short(5) == listOf("2a", "1a", "1b")) { "5: ${short(5)}" }
        check(short(13) == listOf("3a", "2a", "2b")) { "13: ${short(13)}" }
        check(short(29) == listOf("4a", "3a", "3b")) { "29: ${short(29)}" }
        check(short(30) == listOf("4a", "4b")) { "30: ${short(30)}" }
        check(short(61) == listOf("5a", "4a", "4b")) { "61: ${short(61)}" }
        check(short(62) == listOf("5a", "5b")) { "62: ${short(62)}" }
        check(short(63) == listOf("boss")) { "63: ${short(63)}" }
    }

    @Test
    fun GameTestState.`entering starts wave 1 and clearing it brings wave 2`() =
        caveTest {
            enter()
            val first = awaitWave(1)
            check(first.map { it.type.internalName } == listOf("tzhaar_fightcave_swarm_1a")) { "wave 1: ${names(first)}" }
            killAll(first)
            val second = awaitWave(2)
            check(second.size == 2 && second.all { it.type.internalName!!.startsWith("tzhaar_fightcave_swarm_1") }) {
                "wave 2: ${names(second)}"
            }
        }

    @Test
    fun GameTestState.`a tz-kek splits in two when it dies`() =
        caveTest {
            enter()
            setWave(3)
            val kek = awaitWave(3)
            check(names(kek) == listOf("tzhaar_fightcave_swarm_2a")) { "wave 3: ${names(kek)}" }
            killAll(kek)
            advanceUntil({ caveNpcs().count { it.type.internalName == "tzhaar_fightcave_swarm_2spawn" } == 2 }, timeoutTicks = 12) {
                "no split: ${names(caveNpcs())}"
            }
            check(wave() == 3) { "the wave moved on before the small ones died (wave ${wave()})" }
        }

    @Test
    fun GameTestState.`a relog restarts the wave in the middle of the cave`() =
        caveTest {
            enter()
            setWave(4)
            awaitWave(4)
            relog()
            check(caveNpcs().isEmpty()) { "monsters left after logout: ${names(caveNpcs())}" }
            check(player.coords.chebyshevDistance(CENTRE) <= 8) { "logged in at ${player.coords}" }
            val again = awaitWave(4)
            check(names(again) == listOf("tzhaar_fightcave_swarm_2a", "tzhaar_fightcave_swarm_1a")) { "wave 4 again: ${names(again)}" }
        }

    @Test
    fun GameTestState.`killing jad gives the fire cape and 8032 tokkul outside`() =
        caveTest {
            enter()
            setWave(63)
            val jad = awaitWave(63)
            check(names(jad) == listOf("tzhaar_fightcave_swarm_boss")) { "wave 63: ${names(jad)}" }
            killAll(jad)
            advanceUntil({ wave() == 0 && !inCave(player.coords) }, timeoutTicks = 20) { "no reward: at ${player.coords}, wave ${wave()}" }
            check(player.count(obj("tzhaar_cape_fire")) == 1) { "no fire cape" }
            check(player.count(obj("tzhaar_token")) == 8_032) { "tokkul ${player.count(obj("tzhaar_token"))}" }
            check(caveNpcs().isEmpty()) { "left behind: ${names(caveNpcs())}" }
        }

    /*
     * Jad's healers (Wiki "TzTok-Jad", "Yt-HurKot"; FightCavesScript.callHealers). Here no npc attacks: the tests deal
     * every hit, and a frozen healer stays where it is put.
     */

    @Test
    fun GameTestState.`below 150 hitpoints jad calls four healers at the four fixed points, at 150 none`() =
        caveTest {
            val jad = jadWave()
            hitJad(jad, jad.hitpoints - 150)
            advance(3)
            check(jad.hitpoints == 150 && healers().isEmpty()) { "at ${jad.hitpoints}: ${healers().map { it.coords }}" }
            hitJad(jad, 1)
            advanceUntil({ healers().size == 4 }, timeoutTicks = 3) { "at ${jad.hitpoints}: ${healers().size} healers" }
            val found = healers()
            check(found.size == 4) { "at ${jad.hitpoints}: ${found.size} healers" }
            // Each beside its own point (the point's nearest walkable tile, then a few steps towards him).
            val points = found.map { h -> HEALER_POINTS.minBy { it.chebyshevDistance(h.coords) } }
            check(points.toSet() == HEALER_POINTS.toSet()) { "healers at ${found.map { it.coords }}" }
            check(found.all { h -> HEALER_POINTS.minOf { it.chebyshevDistance(h.coords) } <= POINT_SLACK }) { "${found.map { it.coords }}" }
        }

    /**
     * A healer's first step is on the tick it spawns, and it counts as that tick's movement: the post-tick process
     * moves it to its new zone and sends the walk to the client. Without that (a new npc's map clock was -1) the client
     * drew it a tile off for the rest of its life, and the tile lookup found it a tick late (probe run 52260318987).
     */
    @Test
    fun GameTestState.`a healer's first step on its spawn tick is sent, and the tile lookup finds all four at once`() =
        caveTest {
            val jad = jadWave()
            hitJad(jad, jad.hitpoints - 149)
            advanceUntil({ healers().isNotEmpty() }, timeoutTicks = 3) { "no healers at ${jad.hitpoints}" }
            val spawned = healers()
            val moved = spawned.filter { it.coords != it.previousCoords }
            check(spawned.size == 4 && moved.isNotEmpty()) { "${spawned.size} healers, ${moved.size} stepped on their spawn tick" }
            check(moved.all { it.hasMovedThisCycle }) { "a step not counted: ${moved.filter { !it.hasMovedThisCycle }.map { it.coords }}" }
            val byTile = caveNpcs().filter { it.type.internalName == HEALER }
            check(byTile.toSet() == spawned.toSet()) { "the tile lookup found ${byTile.size} of 4: ${byTile.map { it.coords }}" }
        }

    /** "a flat +5 (per NPC), running every 4 ticks", and none "if they are more than 5 tiles away": from his edge. */
    @Test
    fun GameTestState.`a healer heals jad 5 every 4 ticks from 5 tiles off his edge, and not from 6, on either side`() =
        caveTest {
            val jad = jadWave()
            hitJad(jad, jad.hitpoints - 149)
            advance(3)
            val (a, b) = keepTwo()
            for ((five, six) in listOf(a to b, b to a)) {
                hold(five, west(jad, 5))
                hold(six, north(jad, 6))
                check(healedIn8(jad) == 10) { "west 5 and north 6: one healer, +10 in 8 ticks" }
                hold(five, north(jad, 5))
                hold(six, west(jad, 6))
                check(healedIn8(jad) == 10) { "north 5 and west 6: one healer, +10 in 8 ticks" }
            }
        }

    /** "They can still heal if within the trigger range and in combat with the player." */
    @Test
    fun GameTestState.`a healer the player has hit still heals jad from within 5 tiles`() =
        caveTest {
            val jad = jadWave()
            hitJad(jad, jad.hitpoints - 149)
            advance(3)
            val (hit, other) = keepTwo()
            npcRepo.del(other, Int.MAX_VALUE)
            hit.queueHit(player, 1, HitType.Melee, 1)
            advance(2)
            hold(hit, west(jad, 3))
            check(healedIn8(jad) == 10) { "a healer that was hit healed ${jad.hitpoints - 100} in 8 ticks" }
        }

    /**
     * "the healers that have died will respawn once he is reduced to below 150 health again" after a heal to full: all
     * four killed after it, four new ones; and each heal to full counts again.
     */
    @Test
    fun GameTestState.`after a heal to full the dead healers come back when jad drops below 150 again, each time`() =
        caveTest {
            val jad = jadWave()
            hitJad(jad, jad.hitpoints - 149)
            advance(3)
            var before = healers().toSet()
            repeat(2) { round ->
                check(before.size == 4) { "round $round: ${before.size} healers" }
                healToFull(jad, before.first())
                killHealers(before)
                hitJad(jad, jad.hitpoints - 148)
                advance(3)
                val now = healers().toSet()
                check(now.size == 4 && now.none { it in before }) { "round $round: ${now.size} healers, ${now.count { it in before }} old" }
                // The old ones' deaths end now (their NpcKilledEvent): it takes only their own entries, not the points
                // the new ones hold. A full heal and a drop below 150 then bring no fifth healer.
                advanceUntil({ before.none { it.isSlotAssigned } }, timeoutTicks = 20) { "round $round: the killed healers never left" }
                healToFull(jad, now.first())
                hitJad(jad, jad.hitpoints - 148)
                advance(3)
                check(healers().toSet() == now) { "round $round: after the old ones' deaths, ${healers().size} healers, ${healers().count { it !in now }} new" }
                before = now
            }
            // Two of them killed as Jad dies: at the wave's end neither the dying nor the living are left behind.
            killAll(before.take(2))
            killAll(listOf(jad))
            advanceUntil({ wave() == 0 && !inCave(player.coords) }, timeoutTicks = 20) { "no reward: wave ${wave()}" }
            check(caveNpcs().isEmpty()) { "left behind: ${names(caveNpcs())}" }
        }

    /**
     * Two killed and two living after a full heal: only the two dead come back, each at its own point ("the healers
     * that have died will respawn"; the living ones keep theirs).
     */
    @Test
    fun GameTestState.`after a heal to full only the dead healers come back, at their own points`() =
        caveTest {
            val jad = jadWave()
            hitJad(jad, jad.hitpoints - 149)
            advance(1)
            val pointOf = healers().associateWith { h -> HEALER_POINTS.minBy { it.chebyshevDistance(h.coords) } }
            check(pointOf.size == 4 && pointOf.values.toSet() == HEALER_POINTS.toSet()) { "healers at ${pointOf.keys.map { it.coords }}" }
            val (dead, living) = pointOf.keys.toList().let { it.take(2) to it.drop(2) }
            healToFull(jad, living.first())
            killHealers(dead)
            hitJad(jad, jad.hitpoints - 148)
            advance(1)
            val now = healers()
            val new = now.filter { it !in pointOf }
            check(now.size == 4 && living.all { it in now }) { "${now.size} healers; living kept: ${living.count { it in now }}" }
            val newPoints = new.map { h -> HEALER_POINTS.minBy { it.chebyshevDistance(h.coords) } }.toSet()
            check(newPoints == dead.map { pointOf.getValue(it) }.toSet()) { "new ones at ${new.map { it.coords }}, the dead ones' points ${dead.map { pointOf[it] }}" }
        }

    /*
     * Walking healers (nothing frozen). They walk to Jad by a route round the cave's rock (FightCavesScript.approach,
     * our own choice); the cave's own map is loaded, its rock included.
     */

    @Test
    fun GameTestState.`unfrozen healers from all four points reach jad in the middle and stay there healing`() =
        reachAndHeal(MIDDLE_ROTATION, CENTRE)

    @Test
    fun GameTestState.`unfrozen healers from all four points reach jad on the south-east point and stay there healing`() =
        reachAndHeal(SE_ROTATION, HEALER_POINTS[0])

    /** Jad on the south-west point: the north-west healer's straight line ends in the west wall's rock. */
    @Test
    fun GameTestState.`unfrozen healers reach jad on the south-west point, the north-west one round the rock`() =
        reachAndHeal(SW_ROTATION, HEALER_POINTS[3])

    /** The mirror: Jad on the north-west point, the south-west healer round the same rock. */
    @Test
    fun GameTestState.`unfrozen healers reach jad on the north-west point, the south-west one round the rock`() =
        reachAndHeal(NW_ROTATION, HEALER_POINTS[2])

    /**
     * An npc stands in the south healer's way after its route was made (the healer can't step onto it): stuck at its
     * next heal tick, it routes again round the npc, and reaches Jad.
     */
    @Test
    fun GameTestState.`a healer whose way an npc blocks routes again round it and reaches jad`() =
        caveTest {
            val jad = jadWave(MIDDLE_ROTATION)
            jad.frozenUntil = Int.MAX_VALUE
            hitJad(jad, jad.hitpoints - 149)
            advance(1)
            val healer = healers().minBy { it.coords.chebyshevDistance(HEALER_POINTS[1]) }
            val path = stepsAlong(healer)
            check(path.size > BLOCK_AHEAD + 1) { "the south healer at ${healer.coords} has a short route: ${healer.routeDestination}" }
            val blockAt = path[BLOCK_AHEAD - 1]
            val blocker = spawnNpc(blockAt, npcTypes.values.first { it.internalName == "tzhaar_fightcave_swarm_1a" })
            blocker.frozenUntil = Int.MAX_VALUE
            advanceUntil({ offEdge(healer, jad) <= REACHED }, timeoutTicks = WALK_TICKS) {
                "not within 5 of him: ${healer.coords}, the npc at ${blocker.coords}, route ${healer.routeDestination}"
            }
            check(blocker.coords == blockAt) { "the npc moved: ${blocker.coords}" }
        }

    /** "attacking them will cause them to stop healing and immediately attempt to target the player": it follows them. */
    @Test
    fun GameTestState.`a healer that is hit follows the player far from its point and heals only within 5 tiles`() =
        caveTest {
            val (jad, healer) = oneHealerBeside(MIDDLE_ROTATION)
            val point = HEALER_POINTS.minBy { it.chebyshevDistance(healer.spawnCoords) }
            healer.queueHit(player, 1, HitType.Melee, 1)
            player.placeAt(east(jad, FAR))
            advanceUntil({ healer.coords.chebyshevDistance(player.coords) <= 1 }, timeoutTicks = 40) {
                "it didn't follow: at ${healer.coords}, the player at ${player.coords}, mode ${healer.mode}"
            }
            check(healer.coords.chebyshevDistance(point) > LURED_FROM_POINT) { "it stayed by its point: at ${healer.coords}" }
            check(healer.mode == NpcMode.OpPlayer2) { "it gave up: mode ${healer.mode}" }
            check(healedIn8(jad) == 0) { "${offEdge(healer, jad)} off his edge, it healed him" }
            player.placeAt(east(jad, NEAR))
            advanceUntil({ healer.coords.chebyshevDistance(player.coords) <= 1 }, timeoutTicks = 20) { "it didn't follow back: ${healer.coords}" }
            check(offEdge(healer, jad) <= 5) { "${offEdge(healer, jad)} off his edge" }
            check(healedIn8(jad) == 10) { "in combat within 5 tiles: +10 in 8 ticks" }
        }

    /**
     * "If the player is too far from the Yt-HurKot after attacking them, they will quickly lose aggression and re-target
     * Jad." The game drops a target it can't attack (here: the player hidden, its own check), and the healer walks back.
     */
    @Test
    fun GameTestState.`a lured healer whose fight ends walks back to jad and heals him`() =
        caveTest { deps ->
            val (jad, healer) = oneHealerBeside(MIDDLE_ROTATION)
            healer.queueHit(player, 1, HitType.Melee, 1)
            player.placeAt(east(jad, FAR))
            advanceUntil({ healer.coords.chebyshevDistance(player.coords) <= 1 }, timeoutTicks = 40) { "it didn't follow: ${healer.coords}" }
            deps.players.hide(player)
            advanceUntil({ healer.mode != NpcMode.OpPlayer2 }, timeoutTicks = 5) { "the game kept its fight: mode ${healer.mode}" }
            deps.players.reveal(player)
            advanceUntil({ offEdge(healer, jad) <= REACHED }, timeoutTicks = 40) { "not back: ${healer.coords}, ${offEdge(healer, jad)} off his edge" }
            check(healer.mode != NpcMode.OpPlayer2) { "fighting again: ${healer.mode}" }
            check(healedIn8(jad) == 10) { "back within 5 of him: +10 in 8 ticks" }
        }

    /** "If they are distracted before healing him to full health, they will not respawn when killed." */
    @Test
    fun GameTestState.`without a heal to full killed healers don't come back and lured ones stay as they are`() =
        caveTest {
            val jad = jadWave()
            hitJad(jad, jad.hitpoints - 149)
            advance(3)
            val all = healers()
            val lured = all.take(2)
            for (h in lured) h.queueHit(player, 1, HitType.Melee, 1)
            killHealers(all.drop(2))
            // Up again, though not to full, and down below 150 once more.
            jad.hitpoints = 200
            hitJad(jad, 60)
            advance(3)
            val now = healers().toSet()
            check(now == lured.toSet()) { "${now.size} healers; the lured ones: ${lured.count { it in now }}" }
        }

    @Test
    fun GameTestState.`dying is safe and pays the tokkul for the waves cleared`() =
        caveTest {
            enter()
            setWave(11)
            awaitWave(11)
            player.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
            // Death sequence (~6 ticks), then the reward queue.
            advanceUntil({ player.count(obj("tzhaar_token")) > 0 }, timeoutTicks = 30) { "no tokkul after death; at ${player.coords}" }
            check(!inCave(player.coords)) { "still in the cave at ${player.coords}" }
            // 10 waves cleared: 10 x 11.
            check(player.count(obj("tzhaar_token")) == 110) { "tokkul ${player.count(obj("tzhaar_token"))}" }
            check(wave() == 0) { "state left: wave ${wave()}" }
            check(caveNpcs().isEmpty()) { "left behind: ${names(caveNpcs())}" }
        }

    /*
     * Karamja Elite's daily resurrection (PlayerDeath.Reprieve). Manager 12-08: shared death code,
     * so a normal death must behave exactly as before; it fires only in the cave, once a day.
     */

    @Test
    fun GameTestState.`the elite resurrection spares one death in the cave, the next is a normal safe death`() =
        caveTest {
            player.setVarBit(FightCaveVarBits.eliteClaimed, 1)
            enter()
            setWave(11)
            awaitWave(11)
            val pack = carry()
            kill()
            advanceUntil({ player.vars[FightCaveVarBits.resurrection] == 1 }, timeoutTicks = 10) { "not resurrected; at ${player.coords}" }
            advance(10)
            check(inCave(player.coords)) { "left the cave at ${player.coords}" }
            check(player.hitpoints == player.baseHitpointsLvl) { "hitpoints ${player.hitpoints}/${player.baseHitpointsLvl}" }
            check(wave() == 11) { "wave ${wave()}" }
            check(caveNpcs().isNotEmpty()) { "the wave's monsters were removed" }
            check(player.count(obj("tzhaar_token")) == 0) { "paid out on a spared death" }
            check(snapshot() == pack) { "pack changed: ${snapshot()} vs $pack" }
            check(day() == today()) { "day stamp ${day()} != ${today()}" }
            // The same day: an ordinary safe death (out with the Tokkul), pack untouched.
            kill()
            advanceUntil({ player.count(obj("tzhaar_token")) > 0 }, timeoutTicks = 30) { "no tokkul after the second death; at ${player.coords}" }
            check(!inCave(player.coords)) { "still in the cave at ${player.coords}" }
            check(wave() == 0) { "state left: wave ${wave()}" }
            check(withoutTokkul() == pack) { "pack changed: ${snapshot()} vs $pack" }
        }

    @Test
    fun GameTestState.`without the elite claim a cave death is the normal safe death`() =
        caveTest {
            enter()
            setWave(11)
            awaitWave(11)
            val pack = carry()
            kill()
            advanceUntil({ player.count(obj("tzhaar_token")) > 0 }, timeoutTicks = 30) { "no tokkul after death; at ${player.coords}" }
            check(!inCave(player.coords)) { "still in the cave at ${player.coords}" }
            check(player.vars[FightCaveVarBits.resurrection] == 0) { "resurrection used without the claim" }
            check(player.count(obj("tzhaar_token")) == 110) { "tokkul ${player.count(obj("tzhaar_token"))}" }
            check(withoutTokkul() == pack) { "pack changed: ${snapshot()} vs $pack" }
        }

    @Test
    fun GameTestState.`the elite resurrection never fires outside the cave`() =
        caveTest {
            player.setVarBit(FightCaveVarBits.eliteClaimed, 1)
            for (dx in -16..16 step 8) for (dz in -16..16 step 8) {
                allocZoneCollision(OUTSIDE_TEST.translate(dx, dz))
                allocZoneCollision(LUMBRIDGE.translate(dx, dz))
            }
            player.placeAt(OUTSIDE_TEST)
            val pack = carry()
            kill()
            advanceUntil({ player.coords.chebyshevDistance(LUMBRIDGE) <= 2 }, timeoutTicks = 20) { "no Lumbridge respawn; at ${player.coords}" }
            check(player.vars[FightCaveVarBits.resurrection] == 0) { "resurrection used outside the cave" }
            check(snapshot() == pack) { "pack changed: ${snapshot()} vs $pack" }
        }

    @Test
    fun GameTestState.`yesterday's resurrection is available again today`() =
        caveTest {
            player.setVarBit(FightCaveVarBits.eliteClaimed, 1)
            player.setVarBit(FightCaveVarBits.resurrection, 1)
            enter()
            setWave(5)
            setDay((today() - 1 + 8192) % 8192)
            awaitWave(5)
            kill()
            advanceUntil({ day() == today() }, timeoutTicks = 10) { "not resurrected; day ${day()}, at ${player.coords}" }
            advance(10)
            check(inCave(player.coords)) { "left the cave at ${player.coords}" }
            check(wave() == 5) { "wave ${wave()}" }
            check(player.count(obj("tzhaar_token")) == 0) { "paid out on a spared death" }
        }

    /* Healers */

    private fun GameTestScope.jadWave(): Npc {
        enter()
        setWave(63)
        return awaitWave(63).single()
    }

    /** Wave 63 with the run's rotation [rotation]: Jad stands on CYCLE[(rotation + 62) % 15] (FightCavesScript.startWave). */
    private fun GameTestScope.jadWave(rotation: Int): Npc {
        enter()
        val state = player.vars[FightCaveVarps.state]
        player.setVarp(FightCaveVarps.state, (state and (0x7f or (0xf shl 7)).inv()) or 63 or (rotation shl 7))
        val jad = awaitWave(63).single()
        // No natural regen (NpcRegenProcessor): what healedIn8 counts is the healers' alone.
        jad.regenClock = Int.MAX_VALUE
        return jad
    }

    /** Jad on [anchor]'s tile (rotation [rotation]), below 150: all four reach him (within 5) and stay there, healing. */
    private fun GameTestState.reachAndHeal(rotation: Int, anchor: CoordGrid) {
        val map = collision
        caveTest {
            check(map[ROCK.x, ROCK.z, ROCK.level] != 0) { "the cave's rock at $ROCK isn't loaded: every walk would be open" }
            val jad = jadWave(rotation)
            check(jad.coords.chebyshevDistance(anchor) <= POINT_SLACK) { "Jad at ${jad.coords}, not by $anchor" }
            jad.frozenUntil = Int.MAX_VALUE
            hitJad(jad, jad.hitpoints - 149)
            advanceUntil({ healers().size == 4 && healers().all { offEdge(it, jad) <= REACHED } }, timeoutTicks = WALK_TICKS) {
                "not all within 5 of him: ${healers().map { "${it.coords} ${offEdge(it, jad)} off" }}"
            }
            check(healedIn8(jad) == 40) { "four healers within 5 of him: +40 in 8 ticks" }
            advance(STAY_TICKS)
            check(healers().size == 4 && healers().all { offEdge(it, jad) <= REACHED }) {
                "they moved off: ${healers().map { "${it.coords} ${offEdge(it, jad)} off" }}"
            }
            check(healedIn8(jad) == 40) { "still all four healing: +40 in 8 ticks" }
        }
    }

    /** Jad (rotation [rotation], held) below 150 with one healer, the north-west one, walked up beside him. */
    private fun GameTestScope.oneHealerBeside(rotation: Int): Pair<Npc, Npc> {
        val jad = jadWave(rotation)
        jad.frozenUntil = Int.MAX_VALUE
        hitJad(jad, jad.hitpoints - 149)
        advance(1)
        val all = healers()
        check(all.size == 4) { "${all.size} healers" }
        val healer = all.minBy { it.coords.chebyshevDistance(HEALER_POINTS[2]) }
        for (h in all) if (h !== healer) npcRepo.del(h, Int.MAX_VALUE)
        // Beside him, at the end of its route: from there the chase to the player's tiles is a clear line (an npc that
        // follows steps straight and stops against Jad's 5x5).
        advanceUntil({ offEdge(healer, jad) <= 1 && healer.routeDestination.isEmpty() }, timeoutTicks = WALK_TICKS) { "not beside him: ${healer.coords}" }
        return jad to healer
    }

    /** The tiles [npc] steps through along its route (towards each waypoint: diagonal, then straight). */
    private fun stepsAlong(npc: Npc): List<CoordGrid> {
        val out = ArrayList<CoordGrid>()
        var at = npc.coords
        for (wp in npc.routeDestination.toList()) {
            while (at != wp) {
                at = at.translate(Integer.signum(wp.x - at.x), Integer.signum(wp.z - at.z))
                out += at
            }
        }
        return out
    }

    /** [d] tiles east of his east edge, on his south row (open floor east of the middle point). */
    private fun east(jad: Npc, d: Int): CoordGrid = jad.coords.translate(jad.visType.size - 1 + d, 0)

    /** How far [npc] stands off Jad's nearest edge. */
    private fun offEdge(npc: Npc, jad: Npc): Int {
        val size = jad.visType.size
        val dx = maxOf(jad.coords.x - npc.coords.x, npc.coords.x - (jad.coords.x + size - 1), 0)
        val dz = maxOf(jad.coords.z - npc.coords.z, npc.coords.z - (jad.coords.z + size - 1), 0)
        return maxOf(dx, dz)
    }

    private fun GameTestScope.hitJad(jad: Npc, damage: Int) {
        jad.queueHit(player, 1, HitType.Melee, damage)
        advance(1)
    }

    /**
     * Jad's living healers, through the npc list: it holds every npc at once. The tile lookup goes through the zone
     * registry; that it finds them on the same tick is its own case (a healer's first step on its spawn tick ...).
     */
    private fun GameTestScope.healers(): List<Npc> =
        checkNotNull(npcList) { "not in a caveTest" }
            .filter { it.isSlotAssigned && it.type.internalName == HEALER && it.hitpoints > 0 && inCave(it.coords) }
            .toList()

    /** Two healers kept; the other two taken away (not killed: no kill, nothing comes back for them). */
    private fun GameTestScope.keepTwo(): Pair<Npc, Npc> {
        val all = healers()
        check(all.size == 4) { "${all.size} healers" }
        for (h in all.drop(2)) npcRepo.del(h, Int.MAX_VALUE)
        return all[0] to all[1]
    }

    /** [healer] put on [at] and held there. */
    private fun hold(healer: Npc, at: CoordGrid) {
        healer.abortRoute()
        healer.coords = at
        healer.frozenUntil = Int.MAX_VALUE
    }

    /** [d] tiles west of his west edge, by his middle row. */
    private fun west(jad: Npc, d: Int): CoordGrid = jad.coords.translate(-d, jad.visType.size / 2)

    /** [d] tiles north of his north edge, by his middle column. */
    private fun north(jad: Npc, d: Int): CoordGrid = jad.coords.translate(jad.visType.size / 2, jad.visType.size - 1 + d)

    /** What Jad gets back in 8 ticks from 100 hitpoints: two heals of each healer that heals him. */
    private fun GameTestScope.healedIn8(jad: Npc): Int {
        jad.hitpoints = 100
        advance(8)
        return jad.hitpoints - 100
    }

    /** [healer] held beside him heals him from 3 short of full to full. */
    private fun GameTestScope.healToFull(jad: Npc, healer: Npc) {
        hold(healer, west(jad, 1))
        jad.hitpoints = jad.baseHitpointsLvl - 3
        advanceUntil({ jad.hitpoints == jad.baseHitpointsLvl }, timeoutTicks = 10) { "not healed to full: ${jad.hitpoints}" }
    }

    private fun GameTestScope.killHealers(healers: Collection<Npc>) {
        killAll(healers.toList())
        advanceUntil({ healers().none { it in healers } }, timeoutTicks = 20) { "healers still alive" }
    }

    private fun GameTestScope.kill() {
        player.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
    }

    /** A pack worth checking: a whip, a coin stack, a shark, gaps between them. */
    private fun GameTestScope.carry(): List<InvObj?> {
        player.inv[0] = InvObj(obj("abyssal_whip"))
        player.inv[1] = InvObj(obj("coins"), 5000)
        player.inv[3] = InvObj(obj("shark"))
        return snapshot()
    }

    private fun GameTestScope.snapshot(): List<InvObj?> = player.inv.objs.toList()

    /** The pack with the Tokkul a death pays taken out (its slot back to empty). */
    private fun GameTestScope.withoutTokkul(): List<InvObj?> {
        val tokkul = obj("tzhaar_token").id
        return snapshot().map { if (it?.id == tokkul) null else it }
    }

    private fun GameTestScope.day(): Int = (player.vars[FightCaveVarps.state] ushr 11) and 0x1fff

    private fun GameTestScope.setDay(day: Int) {
        val state = player.vars[FightCaveVarps.state]
        player.setVarp(FightCaveVarps.state, (state and (0x1fff shl 11).inv()) or (day shl 11))
    }

    /** FightCavesScript.resurrect's day: UTC epoch day mod 8192. */
    private fun today(): Int = (LocalDate.now(ZoneOffset.UTC).toEpochDay() % 8192).toInt()

    /* Helpers */

    /**
     * A case in the cave. At its end every Fight Cave npc still there is deleted (npcRepo.del takes its walk block off
     * the map): the test worlds share one collision map, and a healer left standing blocked the next case's healers
     * for good (probe 52257840961; rsmod-backlog#1494).
     */
    private fun GameTestState.caveTest(body: GameTestScope.(Deps) -> Unit) =
        runInjectedGameTest(Deps::class, null, *SCRIPTS) { deps ->
            npcList = deps.npcs
            try {
                body(deps)
            } finally {
                val left = deps.npcs.filter { it.isSlotAssigned && it.type.internalName?.startsWith("tzhaar_fightcave_swarm") == true }
                for (npc in left) npcRepo.del(npc, Int.MAX_VALUE)
            }
        }

    private fun GameTestScope.enter() {
        for (x in 2360..2440 step 8) for (z in 5048..5128 step 8) allocZoneCollision(CoordGrid(x, z, 0))
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(ENTRANCE.translate(dx, dz))
        val type = findLocTypes { it.internalName == "tzhaar_fightcave_wall_entrance" }.first()
        val loc = placeMapLoc(ENTRANCE, type)
        // South of the loc's footprint (placeMapLoc adds its collision).
        player.placeAt(ENTRANCE.translate(0, -1))
        when (type.op.indexOfFirst { it.equals("Enter", ignoreCase = true) } + 1) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            else -> player.opLoc5(loc)
        }
        advanceUntil({ inCave(player.coords) }, timeoutTicks = 15) { "did not enter: at ${player.coords}, ops ${type.op.toList()}" }
    }

    private fun GameTestScope.wave(): Int = player.vars[FightCaveVarps.state] and 0x7f

    /** Before the first wave spawns: start at [wave] instead (rotation kept). */
    private fun GameTestScope.setWave(wave: Int) {
        val state = player.vars[FightCaveVarps.state]
        player.setVarp(FightCaveVarps.state, (state and 0x7f.inv()) or wave)
    }

    private fun GameTestScope.awaitWave(wave: Int): List<Npc> {
        val expected = FightCavesScript.composition(wave).size
        advanceUntil({ wave() == wave && caveNpcs().size == expected }, timeoutTicks = 20) {
            "wave $wave not spawned: state wave ${wave()}, npcs ${names(caveNpcs())}"
        }
        return caveNpcs()
    }

    private fun GameTestScope.killAll(npcs: List<Npc>) {
        for (npc in npcs) {
            // The combat manager credits the hero; a bare test hit must too, or no kill event fires.
            npc.heroPoints(player, npc.hitpoints)
            npc.queueHit(player, 1, HitType.Melee, npc.hitpoints)
        }
    }

    private fun GameTestScope.caveNpcs(): List<Npc> {
        val out = ArrayList<Npc>()
        for (x in 2368..2431) for (z in 5056..5119) {
            out += npcRepo.findAll(CoordGrid(x, z, 0)).filter { it.type.internalName?.startsWith("tzhaar_fightcave_swarm") == true }
        }
        return out.sortedByDescending { it.type.internalName }.sortedBy { order(it) }
    }

    /** Highest monster first, as the script spawns them. */
    private fun order(npc: Npc): Int =
        when {
            npc.type.internalName!!.endsWith("boss") -> 0
            else -> 9 - (npc.type.internalName!!.removePrefix("tzhaar_fightcave_swarm_").first().digitToIntOrNull() ?: 9)
        }

    private fun names(npcs: List<Npc>): List<String?> = npcs.map { it.type.internalName }

    private fun GameTestScope.obj(name: String) = objTypes.values.first { it.internalName == name }

    private fun inCave(c: CoordGrid): Boolean = FightCavesScript.inCave(c)

    private companion object {
        val ENTRANCE = CoordGrid(2437, 5166, 0)
        val CENTRE = CoordGrid(2400, 5088, 0)
        /** PlayerDeath's default respawn (0_50_50_21_18). */
        val LUMBRIDGE = CoordGrid(50 * 64 + 21, 50 * 64 + 18, 0)
        /** Somewhere outside the cave (Varrock square). */
        val OUTSIDE_TEST = CoordGrid(3212, 3428, 0)

        const val HEALER = "tzhaar_fightcave_swarm_boss_cleric"

        /** The healers' points: SE, S, NW, SW (FightCavesScript's wave anchors). */
        val HEALER_POINTS = listOf(CoordGrid(2419, 5071, 0), CoordGrid(2400, 5067, 0), CoordGrid(2379, 5106, 0), CoordGrid(2379, 5071, 0))

        /** The point's walkable tile (up to 8 off) and at most 2 ticks of walking towards him. */
        const val POINT_SLACK = 10

        /** Rotations putting Jad (wave 63) on the middle point and on the SE, SW and NW points: CYCLE[(r + 62) % 15]. */
        const val MIDDLE_ROTATION = 0
        const val SE_ROTATION = 13
        const val SW_ROTATION = 2
        const val NW_ROTATION = 1

        /** A tile of the west wall's rock between the NW and SW points (the cache's collision). */
        val ROCK = CoordGrid(2382, 5088, 0)

        /** Reached: within the heal rule's 5 tiles of his edge (Wiki "Yt-HurKot"). */
        const val REACHED = 5

        /** The npc put in the south healer's way: this many steps along its route. */
        const val BLOCK_AHEAD = 4

        /** The longest walk (round the rock, about 45 tiles) and some. */
        const val WALK_TICKS = 70

        /** Beside him, they stay: no wandering back towards their points. */
        const val STAY_TICKS = 24

        /** The lured healer's player: 12 tiles off his edge (beyond 5), then 3 (within). */
        const val FAR = 12
        const val NEAR = 3

        /** maxRange 7 + reach 1 from its spawn: the old drop, which it must now be beyond. */
        const val LURED_FROM_POINT = 8

        /** No npc combat: the monsters stand still, the tests deal every hit. */
        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                PlayerDeathScript::class,
                FightCavesScript::class,
            )
    }
}
