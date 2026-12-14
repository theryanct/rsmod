package org.rsmod.content.areas.misc.tarswamp

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.inv.LocUOpScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.righthand
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.varp.VarpLifetime
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Tar Swamp (#922): one test per mechanic; each fails without its binding (the data check at the
 * end passes without one). Random rolls are pinned inside each roll's real range, right before the
 * action, with ticker pins isolated.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TarSwampTest {
    class NoDeps @Inject constructor()

    /** One AttackTypes per test, so WeaponAttackTypesScript's load is the one HoopSnakes reads (as WikiAggressionTest). */
    private object CombatTypesModule : AbstractModule() {
        override fun configure() {
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
        }
    }

    // --- Sulliuscep ---

    @Test
    fun GameTestState.`cutting the grown sulliuscep gives a mushroom and woodcutting xp`() =
        runGameTest(Sulliuscep::class) {
            val cep = growCepAndAxe()
            val xpBefore = player.statMap.getFineXP(stats.woodcutting)
            player.opLoc1(cep)
            // statRandom win (0/100), numulite miss (100 of 175), the four fossil misses, mushroom
            // (0 of 100), no nest (1 of 256), no deplete (1 of 16).
            pin(0, 100, 100, 100, 100, 100, 0, 1, 1)
            advanceUntil({ player.inv.count(TarSwampObjs.mushroom) > 0 }, timeoutTicks = 8) {
                "no mushroom from the sulliuscep"
            }
            assertTrue(player.statMap.getFineXP(stats.woodcutting) > xpBefore) { "no woodcutting xp" }
            assertEquals(0, player.vars[TarSwampVarBits.cep], "the sulliuscep moved without a deplete")
        }

    @Test
    fun GameTestState.`a yield can drop a bird nest`() =
        runGameTest(Sulliuscep::class) {
            val cep = growCepAndAxe()
            player.opLoc1(cep)
            // As above, then a nest (0 of 256), its table roll (50 of 100: seeds), no deplete.
            pin(0, 100, 100, 100, 100, 100, 0, 0, 50, 1)
            val heard = ArrayList<String>()
            repeat(8) {
                advance()
                heard += client.mapOf(MessageGame::message)
            }
            assertTrue(Sulliuscep.NEST_MESSAGE in heard) { "no nest; heard $heard" }
        }

    @Test
    fun GameTestState.`the numulite pre-roll comes before the main table`() =
        runGameTest(Sulliuscep::class) {
            val cep = growCepAndAxe()
            player.opLoc1(cep)
            // statRandom win, numulite hit (0 of 175), 5 numulites (5..16), no nest (1 of 256), no
            // deplete (1 of 16).
            pin(0, 0, Sulliuscep.NUMULITE_MIN, 1, 1)
            advanceUntil({ player.inv.count(TarSwampObjs.numulite) > 0 }, timeoutTicks = 8) {
                "no numulite from the pre-roll"
            }
            assertEquals(Sulliuscep.NUMULITE_MIN, player.inv.count(TarSwampObjs.numulite))
            assertEquals(0, player.inv.count(TarSwampObjs.mushroom), "the main table rolled after a pre-roll hit")
        }

    @Test
    fun GameTestState.`a depleting yield grows the next sulliuscep`() =
        runGameTest(Sulliuscep::class) {
            val cep = growCepAndAxe()
            // Resources never deplete defaults ON for test players; this test checks the deplete.
            player.setFeature(Feature.ResourcesNeverDeplete, false)
            player.opLoc1(cep)
            // As the first test, then a deplete (0 of 16).
            pin(0, 100, 100, 100, 100, 100, 0, 1, 0)
            advanceUntil({ player.vars[TarSwampVarBits.cep] == 1 }, timeoutTicks = 8) {
                "the sulliuscep did not deplete; cep=${player.vars[TarSwampVarBits.cep]}"
            }
            assertEquals(1, player.inv.count(TarSwampObjs.mushroom))
        }

    @Test
    fun GameTestState.`injecting kills the sulliuscep for a proboscis and a spray charge`() =
        runGameTest(Sulliuscep::class) {
            val cep = growCepAndAxe()
            player.inv[1] = InvObj(TarSwampObjs.proboscis)
            player.inv[2] = InvObj(TarSwampObjs.sprays[10])
            player.opLoc2(cep)
            advanceUntil({ player.vars[TarSwampVarBits.cep] == 1 }, timeoutTicks = 6) { "inject did not kill it" }
            assertEquals(0, player.inv.count(TarSwampObjs.proboscis), "the proboscis was kept")
            assertEquals(0, player.inv.count(TarSwampObjs.sprays[10]), "the full spray was kept")
            assertEquals(1, player.inv.count(TarSwampObjs.sprays[9]), "no 9-charge spray")
        }

    // --- Mud pit ---

    @Test
    fun GameTestState.`nine mushrooms fill the mud pit and eight are refused`() =
        runGameTest(TarSwamp::class) {
            val pit = placeAt(PIT, TarSwampLocs.mud_pit_multi)
            player.teleport(PIT.translateX(-1))
            player.clearInv()
            repeat(TarSwamp.BED_MUSHROOMS - 1) { player.inv[it] = InvObj(TarSwampObjs.mushroom) }
            player.opLoc1(pit)
            val heard = advanceCollecting(4)
            assertTrue("You need 9 mushrooms to fill the mud pit." in heard) { "no refusal; heard $heard" }
            assertEquals(0, player.vars[TarSwampVarBits.mushroom_bed], "filled with eight")

            player.inv[TarSwamp.BED_MUSHROOMS - 1] = InvObj(TarSwampObjs.mushroom)
            player.opLoc1(pit)
            advanceUntil({ player.vars[TarSwampVarBits.mushroom_bed] == 1 }, timeoutTicks = 4) { "not filled" }
            assertEquals(0, player.inv.count(TarSwampObjs.mushroom), "mushrooms kept")
        }

    @Test
    fun GameTestState.`the mushy bed and the grown sulliuscep survive a relog`() =
        runGameTest(TarSwamp::class) {
            val varp = cacheTypes.varps.values.first { it.internalName == "fossil_perm_transmit" }
            assertTrue(varp.scope == VarpLifetime.Perm) { "fossil_perm_transmit is ${varp.scope}" }
            val pit = placeAt(PIT, TarSwampLocs.mud_pit_multi)
            player.teleport(PIT.translateX(-1))
            player.clearInv()
            repeat(TarSwamp.BED_MUSHROOMS) { player.inv[it] = InvObj(TarSwampObjs.mushroom) }
            player.setVarBit(TarSwampVarBits.cep, 3)
            player.opLoc1(pit)
            advanceUntil({ player.vars[TarSwampVarBits.mushroom_bed] == 1 }, timeoutTicks = 4) { "not filled" }
            relog()
            assertEquals(1, player.vars[TarSwampVarBits.mushroom_bed], "the mushy bed was lost on relog")
            assertEquals(3, player.vars[TarSwampVarBits.cep], "the grown sulliuscep moved on relog")
        }

    // --- Hoop snakes ---

    @Test
    fun GameTestState.`an unarmed stun then pick-up gives a hoop snake`() =
        runInjectedGameTest(NoDeps::class, CombatTypesModule, HoopSnakes::class, WeaponAttackTypesScript::class) { _ ->
            val snake = snakeBesidePlayer(SNAKES[0])
            pin(1) // 1 of STUN_FAIL_ONE_IN: not the miss.
            player.opNpc3(snake)
            advanceUntil({ snake.visType.id == STUNNED_ID }, timeoutTicks = 6) { "the snake was not stunned" }
            player.opNpc3(snake)
            advanceUntil({ player.inv.count(TarSwampObjs.hoop_snake) == 1 }, timeoutTicks = 6) {
                "no hoop snake picked up"
            }
        }

    @Test
    fun GameTestState.`a stun can miss`() =
        runInjectedGameTest(NoDeps::class, CombatTypesModule, HoopSnakes::class, WeaponAttackTypesScript::class) { _ ->
            val snake = snakeBesidePlayer(SNAKES[1])
            pin(0) // 0 of STUN_FAIL_ONE_IN: the miss.
            player.opNpc3(snake)
            val heard = advanceCollecting(4)
            assertTrue("The movement of the snake causes you to miss." in heard) { "no miss; heard $heard" }
            assertTrue(snake.visType.id != STUNNED_ID) { "stunned on a miss" }
        }

    @Test
    fun GameTestState.`a stun needs a blunt attack`() =
        runInjectedGameTest(NoDeps::class, CombatTypesModule, HoopSnakes::class, WeaponAttackTypesScript::class) { _ ->
            val snake = snakeBesidePlayer(SNAKES[2])
            player.righthand = InvObj(TarSwampObjs.bronze_axe) // Chop: a slash style.
            player.opNpc3(snake)
            val heard = advanceCollecting(4)
            assertTrue("You need to use a blunt attack to stun the snake." in heard) { "no refusal; heard $heard" }
            assertTrue(snake.visType.id != STUNNED_ID) { "stunned with a slash attack" }
        }

    // --- Paths ---

    @Test
    fun GameTestState.`an axe chops through thick vine, thick vines and tendrils`() =
        runInjectedGameTest(MapDeps::class, null, TarSwamp::class) { deps ->
            // Each at one of its own cache placements. Thick vine(s) become their chopped stumps;
            // tendrils are taken away and their tiles open. Either way the loc is back after the
            // Wiki's 49-tick respawn. No forced crossing.
            val cases =
                listOf(
                    THICK_VINE to TarSwampLocs.thick_vine_stump,
                    THICK_VINES to TarSwampLocs.thick_vines_stump,
                    TENDRILS to null,
                )
            for ((real, stump) in cases) {
                val type = locTypes.types.getValue(real.id)
                val loc = placeReal(real, type)
                player.clearInv()
                player.inv[0] = InvObj(TarSwampObjs.bronze_axe)
                player.teleport(besideOf(deps.collision, real, type))
                advance(ticks = 1)
                val xpBefore = player.statMap.getFineXP(stats.woodcutting)
                player.opLoc1(loc)
                advanceUntil({ !locExists(loc) }, timeoutTicks = 8) { "${real.id} still standing after the chop" }
                assertTrue(player.statMap.getFineXP(stats.woodcutting) > xpBefore) { "no woodcutting xp at ${real.id}" }
                if (stump != null) {
                    assertTrue(locExists(real.coords, stump)) { "no stump ${stump.id} after chopping ${real.id}" }
                } else {
                    assertTrue(footprintOpen(deps.collision, real, type)) { "${real.id}'s tiles still blocked" }
                }
                advance(ticks = TarSwamp.RESPAWN_TICKS + 1)
                assertTrue(locExists(real.coords, type)) { "${real.id} not back after the respawn time" }
            }
        }

    @Test
    fun GameTestState.`a rake clears the vines`() =
        runInjectedGameTest(MapDeps::class, null, TarSwamp::class) { deps ->
            val type = locTypes.types.getValue(VINES.id)
            val loc = placeReal(VINES, type)
            player.clearInv()
            player.inv[0] = InvObj(TarSwampObjs.rake)
            player.teleport(besideOf(deps.collision, VINES, type))
            advance(ticks = 1)
            val xpBefore = player.statMap.getFineXP(stats.farming)
            player.opLoc1(loc)
            advanceUntil({ !locExists(loc) }, timeoutTicks = 8) { "the vines still stand after clearing" }
            assertTrue(player.statMap.getFineXP(stats.farming) > xpBefore) { "no farming xp" }
            assertTrue(footprintOpen(deps.collision, VINES, type)) { "the cleared vine tile is still blocked" }
            advance(ticks = TarSwamp.RESPAWN_TICKS + 1)
            assertTrue(locExists(VINES.coords, type)) { "the vines are not back after the respawn time" }
        }

    @Test
    fun GameTestState.`the decaying trunk is climbed over`() =
        runGameTest(TarSwamp::class) {
            val loc = placeReal(TRUNK, locTypes.types.getValue(TRUNK.id))
            player.teleport(TRUNK_SIDES[1])
            advance(ticks = 1)
            player.opLoc1(loc)
            advanceUntil({ player.coords == TRUNK_SIDES[0] }, timeoutTicks = 6) { "not over the trunk: ${player.coords}" }
        }

    // --- Bellshroom and Charles ---

    @Test
    fun GameTestState.`the bellshroom is investigated, fed breadcrumbs to enter and exited`() =
        runGameTest(TarSwamp::class, LocUOpScript::class) {
            allocZoneCollision(TarSwamp.INSIDE)
            allocZoneCollision(TarSwamp.OUTSIDE)
            val bell = placeAt(BELL, TarSwampLocs.bellshroom)
            player.clearInv()
            player.teleport(BELL.translateX(-1))
            advance(ticks = 1)
            player.opLoc1(bell)
            val heard = advanceCollecting(3)
            assertTrue("Maybe it's hungry..." in heard) { "no investigate line; heard $heard" }

            player.inv[0] = InvObj(TarSwampObjs.breadcrumbs, 2)
            player.useOnLoc(bell, invSlot = 0)
            advanceUntil({ player.coords.chebyshevDistance(TarSwamp.INSIDE) <= 2 }, timeoutTicks = 6) {
                "not taken inside: ${player.coords}"
            }
            assertEquals(1, player.inv.count(TarSwampObjs.breadcrumbs), "no breadcrumb paid")

            // 3x4 from z 3751 reaches the next zone up.
            allocZoneCollision(TarSwamp.INSIDE.translateZ(6))
            val exit = placeAt(TarSwamp.INSIDE.translateZ(2), TarSwampLocs.bellshroom_exit)
            player.opLoc1(exit)
            advanceUntil({ player.coords.chebyshevDistance(TarSwamp.OUTSIDE) <= 2 }, timeoutTicks = 8) {
                "not taken back out: ${player.coords}"
            }
        }

    @Test
    fun GameTestState.`searching charles gives the diary once`() =
        runGameTest(TarSwamp::class) {
            player.clearInv()
            allocZoneCollision(CHARLES)
            player.teleport(CHARLES)
            val charles = spawnNpc(CHARLES.translateX(1), npcTypes[TarSwampNpcs.charles])
            advance(ticks = 1)
            player.opNpc1(charles)
            advanceUntil({ player.inv.count(TarSwampObjs.diary) == 1 }, timeoutTicks = 6) { "no diary" }
            player.opNpc1(charles)
            val heard = advanceCollecting(4)
            assertTrue("Doesn't look like he knows I'm here." in heard) { "no repeat line; heard $heard" }
            assertEquals(1, player.inv.count(TarSwampObjs.diary), "a second diary")
        }

    /**
     * Data check (passes without the bindings): the locs sit where they were read off the cache
     * map, and every authored landing is walkable on the real map.
     */
    @Test
    fun GameTestState.`the tar swamp landings are walkable on the real map`() =
        runAdvancedGameTest { advanced ->
            val real = advanced.readOnly.collision
            val locs = advanced.readOnly.locRegistry
            val bad = ArrayList<String>()
            for ((coords, id) in REAL_LOCS) if (locs.findType(coords, id) == null) bad += "no loc $id at $coords"
            for (obstacle in OBSTACLES) {
                if (locs.findType(obstacle.coords, obstacle.id) == null) bad += "no loc ${obstacle.id} at ${obstacle.coords}"
            }
            for (tile in listOf(TarSwamp.INSIDE, TarSwamp.OUTSIDE) + TRUNK_SIDES) {
                if (!walkable(real, tile)) bad += "$tile is not walkable"
            }
            check(bad.isEmpty()) { bad.joinToString("\n") }
        }

    // --- helpers ---

    private fun GameTestScope.growCepAndAxe(): BoundLocInfo {
        random.isolatePins = true
        val cep = placeAt(CEP, TarSwampLocs.cep_spots[0])
        player.setVarBit(TarSwampVarBits.cep, 0)
        // Noted gathering defaults ON for test players; these tests count unnoted yields.
        player.setFeature(Feature.NotedGathering, false)
        player.setBaseLevel(stats.woodcutting, Sulliuscep.LEVEL)
        player.setCurrentLevel(stats.woodcutting, Sulliuscep.LEVEL)
        player.clearInv()
        player.inv[0] = InvObj(TarSwampObjs.bronze_axe)
        player.teleport(CEP.translateX(-1))
        advance(ticks = 1)
        return cep
    }

    private fun GameTestScope.snakeBesidePlayer(spot: CoordGrid): Npc {
        random.isolatePins = true
        player.clearInv()
        allocZoneCollision(spot)
        player.teleport(spot)
        val snake = spawnNpc(spot.translateX(1), npcTypes[TarSwampNpcs.hoop_snake])
        advance(ticks = 1)
        return snake
    }

    private fun GameTestScope.placeAt(coords: CoordGrid, type: LocType): BoundLocInfo {
        allocZoneCollision(coords)
        return placeMapLoc(coords, type)
    }

    private fun GameTestScope.pin(vararg values: Int) {
        for (value in values) random.next = value
    }

    private fun GameTestScope.advanceCollecting(ticks: Int): List<String> {
        val seen = mutableListOf<String>()
        repeat(ticks) {
            advance()
            seen += client.mapOf(MessageGame::message)
        }
        return seen
    }

    private fun walkable(map: CollisionFlagMap, c: CoordGrid): Boolean =
        map.isZoneAllocated(c.x, c.z, c.level) && map[c.x, c.z, c.level] and BLOCKING == 0

    /** The booted server's collision map (the cache map), to pick a crossing's ends. */
    class MapDeps @Inject constructor(val collision: CollisionFlagMap)

    /** A cache map placement of loc [id]; [angle] is its map rotation. */
    data class RealLoc(val coords: CoordGrid, val id: Int, val angle: Int)

    /** Re-places [real] as the cache map has it, so the test holds a bound loc for it. */
    private fun GameTestScope.placeReal(real: RealLoc, type: UnpackedLocType): BoundLocInfo =
        placeMapLoc(real.coords, type, angle = LocAngle[real.angle])

    /** A loc's width and length on the map: swapped at an odd rotation. */
    private fun footprint(real: RealLoc, type: UnpackedLocType): Pair<Int, Int> =
        if (real.angle and 1 == 1) type.length to type.width else type.width to type.length

    /** A walkable tile touching [real]'s footprint on the cache collision, to op it from. */
    private fun besideOf(map: CollisionFlagMap, real: RealLoc, type: UnpackedLocType): CoordGrid {
        val (w, l) = footprint(real, type)
        val o = real.coords
        val ring =
            (0 until w).flatMap { listOf(o.translate(it, -1), o.translate(it, l)) } +
                (0 until l).flatMap { listOf(o.translate(-1, it), o.translate(w, it)) }
        return checkNotNull(ring.firstOrNull { walkable(map, it) }) { "no open tile beside ${real.id} at $o" }
    }

    /** Every tile of [real]'s footprint is walkable on [map]. */
    private fun footprintOpen(map: CollisionFlagMap, real: RealLoc, type: UnpackedLocType): Boolean {
        val (w, l) = footprint(real, type)
        return (0 until w).all { dx -> (0 until l).all { dz -> walkable(map, real.coords.translate(dx, dz)) } }
    }

    private companion object {
        const val STUNNED_ID = 7803
        /** Test spots inside one zone each (zone-aligned bases), so a landing's zone is allocated. */
        val CEP = CoordGrid(3682, 3762, 0)
        val PIT = CoordGrid(3690, 3762, 0)
        /** Each test its own spot: the collision map and locs/npcs stay shared across tests. */
        val CHARLES = CoordGrid(3698, 3762, 0)
        val SNAKES = listOf(CoordGrid(3698, 3770, 0), CoordGrid(3698, 3778, 0), CoordGrid(3698, 3786, 0))
        val BELL = CoordGrid(3665, 3744, 0)
        /** Cache placements in 14650 the landings were read against. */
        val REAL_LOCS =
            listOf(
                CoordGrid(3666, 3735, 0) to 30670,
                CoordGrid(3655, 3751, 0) to 30671,
                CoordGrid(3682, 3716, 0) to 31842,
            )
        /**
         * Every cache map placement (squares 14650, 14651) of the vines 30644, tendrils 30645,
         * thick vine 30646, thick vines 30648 and the decaying trunk 31842, read from the map's
         * loc files: coords, id, rotation.
         */
        val OBSTACLES =
            listOf(
                RealLoc(CoordGrid(3674, 3771, 0), 30644, 1),
                RealLoc(CoordGrid(3675, 3771, 0), 30644, 2),
                RealLoc(CoordGrid(3671, 3802, 0), 30644, 3),
                RealLoc(CoordGrid(3673, 3771, 0), 30645, 2),
                RealLoc(CoordGrid(3678, 3746, 0), 30645, 3),
                RealLoc(CoordGrid(3679, 3742, 0), 30645, 2),
                RealLoc(CoordGrid(3668, 3745, 0), 30646, 3),
                RealLoc(CoordGrid(3678, 3743, 0), 30646, 2),
                RealLoc(CoordGrid(3672, 3801, 0), 30646, 3),
                RealLoc(CoordGrid(3669, 3746, 0), 30648, 2),
                RealLoc(CoordGrid(3671, 3760, 0), 30648, 1),
                RealLoc(CoordGrid(3672, 3764, 0), 30648, 1),
                RealLoc(CoordGrid(3666, 3788, 0), 30648, 3),
                RealLoc(CoordGrid(3670, 3792, 0), 30648, 3),
                RealLoc(CoordGrid(3672, 3780, 0), 30648, 0),
                RealLoc(CoordGrid(3682, 3716, 0), 31842, 3),
            )
        /** North and south of the decaying trunk (the Authored Climb landing; see TarSwamp). */
        val TRUNK_SIDES = listOf(CoordGrid(3682, 3717, 0), CoordGrid(3682, 3715, 0))
        /** The placements the mechanic tests use (one test each: the map is shared). */
        val VINES = OBSTACLES[0]
        val TENDRILS = OBSTACLES[4]
        val THICK_VINE = OBSTACLES[7]
        val THICK_VINES = OBSTACLES[10]
        val TRUNK = OBSTACLES[15]
        val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}
