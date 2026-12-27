package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Crypt
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.LocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Shayzien Crypts' ladders down to Camorra's doors (Wiki: the north-east ladder, then far east), climbed as a
 * player climbs them: none has a transport row, so LadderFallback lands the player beside the paired ladder. Each
 * landing must walk on to the next ladder (and the last to Camorra's doors): the strict whole quest found the first
 * one (ds2_tomb_ladder_top_right) landing on 1524,9966,2, walled in (probe 52147252600, step 1199). Every crypt loc, and
 * the tiles around each landing that walk on, are printed for hand rows.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2CryptLaddersTest {
    @BeforeEach
    fun openRelease() {
        DragonSlayerII.Ds2Release.open = true
    }

    /** The release flag as this test found it (read before @BeforeEach): put back afterwards, on or off. */
    private val releaseFound = DragonSlayerII.Ds2Release.open

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = releaseFound
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`dragon slayer ii the crypt's ladders each land where the next one is walked to`() {
        // Strict: the live server's loc scripts (PlaythroughRunner's STRICT_LOC_SCRIPTS: LadderFallback among them).
        // Without it no handler took the climbs ("Nothing interesting happens.", probe 52151261342).
        PlaythroughMode.strict = true
        val real = checkNotNull(realCollision()) { "no real map loaded" }
        map = checkNotNull(realMapLocs()) { "no real map locs loaded" }
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *DragonSlayerIIPlaythroughTest.CRYPT_SCRIPTS) {
                with(DragonSlayerIIPlaythroughTest) { requirements() }
                setVarbit("ds2", DragonSlayerII.KEYS)
                setVarbit("ds2_zeah", Ds2Crypt.AMELIA)
                give("torch_lit")
                standAt(Ds2Crypt.CRYPT_TOP, teleport = true)
                server("every loc of the crypt, each level") { _ -> dump(checkNotNull(world)) }
                // Every leg runs: a bad landing is noted and the next leg starts beside its ladder, so one round
                // prints every landing (down and back up) and not one per round.
                val bad = mutableListOf<String>()
                for (leg in LEGS) {
                    server("before ${leg.ladder}: stand where it is walked to") { player -> toBeside(checkNotNull(world), real, player, leg.ladder, leg.near, leg.from) }
                    locOp(leg.ladder, leg.op, near = leg.near, radius = SEARCH)
                    server("${leg.ladder}'s ${leg.op} landing walks on to ${leg.nextWhat}") { player -> walksOn(checkNotNull(world), real, player, leg)?.let { bad += it } }
                }
                server("every crypt ladder lands where a player walks on") { _ -> check(bad.isEmpty()) { bad.joinToString("\n") } }
            }
        ) {
            world = this
        }
    }

    /** [from]: the hand row's origin, stood on before the climb (null: the first four legs, walked on from the last). */
    private class Leg(val ladder: String, val op: String, val near: CoordGrid, val next: String, val nextNear: CoordGrid, val nextWhat: String, val from: CoordGrid? = null)

    /**
     * The booted server's map locs ([realMapLocs]). A test scope's own registry starts empty: the runner reads a
     * locOp's target from the scope, else from this one, and copies it in (PlaythroughRunner's loc lookup). A lookup
     * in the scope alone sees no map loc (probe 52149855221 found none).
     */
    private var map: LocRegistry? = null

    /** The locs of [zone]'s zone as the runner sees them: the scope's (copied or spawned) and the real map's. */
    private fun locsIn(scope: GameTestScope, zone: CoordGrid): List<LocInfo> =
        (scope.findLocs(zone).toList() + checkNotNull(map).findAll(ZoneKey.from(zone)).toList()).distinctBy { Triple(it.coords, it.id, it.layer) }

    /** The [name] loc nearest [near] on its level, within [SEARCH]. */
    private fun find(scope: GameTestScope, name: String, near: CoordGrid): LocInfo =
        with(scope) {
            val found = zonesAround(near, SEARCH).flatMap { locsIn(scope, it) }.distinctBy { Triple(it.coords, it.id, it.layer) }
                .filter { locTypes[it].internalName == name && it.coords.level == near.level }
            checkNotNull(found.minByOrNull { it.coords.chebyshevDistance(near) }) { "no $name within $SEARCH of $near" }
        }

    private fun zonesAround(at: CoordGrid, r: Int): List<CoordGrid> =
        (at.x - r..at.x + r step 8).flatMap { x -> (at.z - r..at.z + r step 8).map { z -> CoordGrid(x, z, at.level) } } +
            listOf(CoordGrid(at.x + r, at.z + r, at.level), CoordGrid(at.x - r, at.z + r, at.level), CoordGrid(at.x + r, at.z - r, at.level), CoordGrid(at.x - r, at.z - r, at.level))

    /** The tiles a player can stand on to touch [loc]: around its footprint. */
    private fun around(scope: GameTestScope, loc: LocInfo): List<CoordGrid> {
        val t = scope.locTypes[loc]
        // The footprint as placed: an odd angle swaps width and length (the 4x2 stairs at angle 1 and 3; run 52157641612
        // read them unrotated and asked for tiles inside them).
        val odd = loc.angleId and 1 == 1
        val w = (if (odd) t.length else t.width).coerceAtLeast(1)
        val l = (if (odd) t.width else t.length).coerceAtLeast(1)
        return (-1..w).flatMap { dx -> (-1..l).map { dz -> loc.coords.translate(dx, dz) } }
            .filter { it.x !in loc.coords.x until loc.coords.x + w || it.z !in loc.coords.z until loc.coords.z + l }
    }

    private fun routes(real: CollisionFlagMap, from: CoordGrid, to: CoordGrid): Boolean {
        if (from.level != to.level) return false
        if (from == to) return true
        val r = RouteFinding(real).findRoute(level = from.level, srcX = from.x, srcZ = from.z, destX = to.x, destZ = to.z, moveNear = false)
        return r.success && !r.alternative
    }

    /**
     * Before a leg: on its hand row's origin ([Leg.from], the open tile a player climbs from), or else onto a tile beside
     * [name] that walks to it from here (the first found).
     */
    private fun toBeside(scope: GameTestScope, real: CollisionFlagMap, player: Player, name: String, near: CoordGrid, from: CoordGrid? = null) {
        if (from != null) {
            println("DS2-CRYPT before $name: from ${player.coords} onto its row's origin $from")
            with(scope) { player.teleport(from) }
            scope.advance()
            return
        }
        val loc = find(scope, name, near)
        val here = player.coords
        val beside = around(scope, loc).filter { routes(real, here, it) }
        println("DS2-CRYPT before $name at ${loc.coords}: from $here, reachable beside: $beside")
        if (beside.isEmpty()) {
            // Not walked to from here (a landing short of it): stand beside it to read the next leg; walksOn already failed.
            val any = around(scope, loc).firstOrNull { routes(real, it, it) } ?: loc.coords
            with(scope) { player.teleport(any) }
        }
        scope.advance()
    }

    /** Null when [leg]'s landing walks on, else what failed. */
    private fun walksOn(scope: GameTestScope, real: CollisionFlagMap, player: Player, leg: Leg): String? {
        val landing = player.coords
        val next = find(scope, leg.next, leg.nextNear)
        val targets = around(scope, next)
        val reaches = targets.filter { routes(real, landing, it) }
        // The tiles within 4 of the landing, on its level, that do walk on to the next one: where a hand row should land.
        val good = (-4..4).flatMap { dx -> (-4..4).map { dz -> landing.translate(dx, dz) } }
            .filter { t -> targets.any { routes(real, t, it) } }
        println("DS2-CRYPT ${leg.ladder} landed $landing; ${leg.next} at ${next.coords}; reaches=$reaches; tiles within 4 that walk on: $good")
        return if (reaches.isNotEmpty()) null else "${leg.ladder} ${leg.op} landed on $landing: no way on foot to ${leg.nextWhat} (${next.coords}); tiles that would: $good"
    }

    private fun dump(scope: GameTestScope) {
        with(scope) {
            val zones = (CRYPT_SW.x..CRYPT_NE.x step 8).flatMap { x -> (CRYPT_SW.z..CRYPT_NE.z step 8).flatMap { z -> (0..3).map { l -> CoordGrid(x, z, l) } } }
            val all = zones.flatMap { locsIn(scope, it) }.distinctBy { Triple(it.coords, it.id, it.layer) }
                .filter { locTypes[it].internalName.orEmpty().let { n -> n.startsWith("ds2_tomb") } }
            for (loc in all.sortedWith(compareBy({ it.coords.level }, { it.coords.x }, { it.coords.z }))) {
                val t = locTypes[loc]
                println("DS2-CRYPT-LOC ${t.internalName} id=${t.id} name='${t.name}' ops=${t.op.toList()} at=${loc.coords} size=${t.width}x${t.length} shape=${loc.shape} angle=${loc.angle}")
            }
            check(all.isNotEmpty()) { "no ds2_tomb loc between $CRYPT_SW and $CRYPT_NE: the crypt's map isn't loaded here" }
        }
    }

    private companion object {
        const val SEARCH = 30
        /**
         * Ds2Chapters.cryptDown's tiles: the ladder down from the top floor (3), the next (2), Camorra's doors (1); then
         * back up as a player leaves, by each ladder's paired loc (ds2_tomb_ladder under _top, _right under _top_right)
         * to the crypt's exit ladder. The up legs' nears are the down ladders' tiles a level lower (the pair stands there).
         */
        val LEGS =
            listOf(
                Leg("ds2_tomb_ladder_top_right", "Climb-down", CoordGrid(1524, 9967, 3), "ds2_tomb_ladder_top", CoordGrid(1528, 9950, 2), "the next ladder down"),
                Leg("ds2_tomb_ladder_top", "Climb-down", CoordGrid(1528, 9950, 2), "ds2_tomb_door_camorra_l", CoordGrid(1504, 9944, 1), "Camorra's doors"),
                Leg("ds2_tomb_ladder", "Climb-up", CoordGrid(1528, 9950, 1), "ds2_tomb_ladder_right", CoordGrid(1524, 9967, 2), "the next ladder up"),
                Leg("ds2_tomb_ladder_right", "Climb-up", CoordGrid(1524, 9967, 2), "ds2_tomb_exit", DragonSlayerIIPlaythroughTest.CRYPT_EXIT, "the crypt's exit ladder"),
                // Every other climb of the crypt, both ways (the cache's whole list: 6 pairs and the exit). The whole
                // quest's way out took the west ladder up and was walled in on its landing (52154686811, step 1209).
                // Its top is a real three-tile ledge: its one way on is its own ladder back down.
                Leg("ds2_tomb_ladder_left", "Climb-up", CoordGrid(1483, 9933, 2), "ds2_tomb_ladder_top_left", CoordGrid(1483, 9933, 3), "its own way back down (the ledge is a dead end)", from = CoordGrid(1484, 9933, 2)),
                Leg("ds2_tomb_ladder_top_left", "Climb-down", CoordGrid(1483, 9933, 3), "ds2_tomb_stairs", CoordGrid(1503, 9925, 2), "the south stairs up", from = CoordGrid(1483, 9934, 3)),
                Leg("ds2_tomb_stairs", "Climb-up", CoordGrid(1503, 9925, 2), "ds2_tomb_exit", DragonSlayerIIPlaythroughTest.CRYPT_EXIT, "the crypt's exit ladder", from = CoordGrid(1502, 9926, 2)),
                Leg("ds2_tomb_stairs_top", "Climb-down", CoordGrid(1503, 9927, 3), "ds2_tomb_ladder_top", CoordGrid(1479, 9950, 2), "the west ladder down", from = CoordGrid(1503, 9929, 3)),
                Leg("ds2_tomb_ladder_top", "Climb-down", CoordGrid(1479, 9950, 2), "ds2_tomb_stairs", CoordGrid(1494, 9978, 1), "the north-west stairs up", from = CoordGrid(1479, 9949, 2)),
                Leg("ds2_tomb_stairs", "Climb-up", CoordGrid(1494, 9978, 1), "ds2_tomb_stairs_top", CoordGrid(1510, 9978, 2), "the north-east stairs down", from = CoordGrid(1493, 9978, 1)),
                Leg("ds2_tomb_stairs_top", "Climb-down", CoordGrid(1510, 9978, 2), "ds2_tomb_stairs", CoordGrid(1510, 9978, 1), "the same stairs back up", from = CoordGrid(1509, 9978, 2)),
                Leg("ds2_tomb_stairs", "Climb-up", CoordGrid(1510, 9978, 1), "ds2_tomb_stairs_top", CoordGrid(1496, 9978, 2), "the north-west stairs down", from = CoordGrid(1514, 9978, 1)),
                Leg("ds2_tomb_stairs_top", "Climb-down", CoordGrid(1496, 9978, 2), "ds2_tomb_ladder", CoordGrid(1479, 9950, 1), "the west ladder up", from = CoordGrid(1497, 9977, 2)),
                Leg("ds2_tomb_ladder", "Climb-up", CoordGrid(1479, 9950, 1), "ds2_tomb_ladder_right", CoordGrid(1524, 9967, 2), "the east ladder up", from = CoordGrid(1479, 9949, 1)),
            )
        val CRYPT_SW = CoordGrid(1464, 9920, 0)
        val CRYPT_NE = CoordGrid(1544, 9984, 0)
    }
}
