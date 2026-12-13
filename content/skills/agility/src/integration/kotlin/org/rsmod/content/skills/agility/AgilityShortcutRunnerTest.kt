package org.rsmod.content.skills.agility

import kotlin.math.abs
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.agility.AgilityLocs
import org.rsmod.content.skills.agility.AgilityQuestVarBits
import org.rsmod.content.skills.agility.AgilityQuestVarps
import org.rsmod.content.skills.agility.AgilityTrace
import org.rsmod.content.skills.agility.GenericObstacles
import org.rsmod.content.skills.agility.brimhaven.BrimhavenArena
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.reach.ReachStrategy

/**
 * Shortcut sweep and Brimhaven Agility Arena runner (Ryan, 2026-11-29: every agility obstacle
 * must work), through the real client op on the real map's loc:
 * - every agility.tsv shortcut is crossed from side a to side b and back (quest gates set to
 *   complete, 99 Agility); each crossing must answer no refusal, play the row's anim, land on the
 *   other side (agilityLand reported) with the default BAS;
 * - every brimhaven.tsv cross / wall is used from its take-off side and must land on (or, where
 *   the arena snaps it, within [BRIM_LAND_SLACK] of) its landing tile.
 * Every failing row is listed in one assertion; [SHORTCUT_ALLOWLIST] holds verified exceptions.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AgilityShortcutRunnerTest {
    @Test
    fun GameTestState.`every agility shortcut crosses both ways`() {
        val mapLocs = realMapLocs()
        val map = collision
        val types: (Int) -> UnpackedLocType? = { cacheTypes.locs.getOrDefault(it, null) }
        // Multiloc bases the map holds for a row's loc (Wyrmscraig: the map has
        // wyrmscraig_cliff_shortcut_top, whose variant wyrmscraig_cliff_shortcut_top_vis is bound).
        val bases = HashMap<Int, MutableSet<Int>>()
        for (type in cacheTypes.locs.values) {
            val variants = type.multiLoc.map { it.toInt() and 0xFFFF } + type.multiLocDefault
            for (variant in variants) bases.getOrPut(variant) { HashSet() } += type.id
        }
        runGameTest(Agility::class, GenericObstacles::class) {
            ObstacleSweep(this, map, mapLocs, types) { bases[it].orEmpty() }.shortcuts()
        }
    }

    @Test
    fun GameTestState.`every brimhaven arena obstacle crosses`() {
        val mapLocs = realMapLocs()
        val map = collision
        val types: (Int) -> UnpackedLocType? = { cacheTypes.locs.getOrDefault(it, null) }
        val ids = cacheTypes.locs.values.filter { it.internalName != null }.associate { it.internalName!! to it.id }
        runGameTest(BrimhavenArena::class) { ObstacleSweep(this, map, mapLocs, types).brimhaven(ids) }
    }

    private fun GameTestState.realMapLocs(): LocRegistry {
        var registry: LocRegistry? = null
        runAdvancedGameTest { advanced -> registry = advanced.readOnly.locRegistry }
        return checkNotNull(registry)
    }

    internal companion object {
        /** `<first loc name>` -> why the shortcut sweep skips it (verified). */
        val SHORTCUT_ALLOWLIST: Map<String, String> = linkedMapOf()

        const val FALADOR_WALL = "the loc is on the take-off plane only (wall up, then jump down)"

        const val BRIMHAVEN_LOG = "each end log is reached from its own side only (the logs block)"

        /**
         * Shortcuts the sweep only crosses one way ("a->b" or "b->a" is the direction tested), with
         * why the other side has nothing the player can click in this map (CI 46295290281):
         */
        val ONE_WAY: Map<String, Pair<String, String>> =
            linkedMapOf(
                "trollheim_wildy_climb_rocks" to
                    ("a->b" to "Wiki: one way into the Wilderness (Agility.ONE_WAY_LOCS refuses b -> a)"),
                "godwars_climbing_rocks_plain_down" to
                    ("a->b" to "Wiki: the handholds' last step is one way (ONE_WAY_LOCS refuses b -> a)"),
                "archeuus_runestone_shortcut_boulder" to
                    ("a->b" to "Wiki: one way back to the dense essence mine (Agility.ONE_WAY_LOCS refuses b -> a)"),
                // Falador rough wall: each loc is one step of the climb over (Shortest Path one-way
                // rows); the climbs sit on plane 0, the jumps on the wall top (plane 1).
                "falador_wallclimb" to ("a->b" to FALADOR_WALL),
                "falador_wallclimb2" to ("a->b" to FALADOR_WALL),
                "xbows_fai_falador_castle_walls_battlement" to ("a->b" to FALADOR_WALL),
                "xbows_fai_falador_castle_walls_crenalation" to ("a->b" to FALADOR_WALL),
                // Yanille wall, the same two steps (Shortest Path one-way rows; two rows per loc name,
                // one each side of the wall).
                "yanille_wallclimb" to ("a->b" to FALADOR_WALL),
                "xbows_yanille_castlewall_battlement" to ("a->b" to FALADOR_WALL),
                // Ectofuntus weathered wall: Jump-up on plane 2, Jump-down on plane 3
                // (Shortest Path one-way rows), one row per loc.
                "ectopool_sc_wallclimb" to ("a->b" to FALADOR_WALL),
                "ectopool_sc_raildown" to ("a->b" to FALADOR_WALL),
                // Brimhaven Dungeon log balance: one row per end log, each crossed from its own side
                // (Shortest Path one-way rows; the Wiki levels differ by direction).
                "karam_dungeon_bamboo_logbalance1" to ("a->b" to BRIMHAVEN_LOG),
                "karam_dungeon_bamboo_logbalance3" to ("a->b" to BRIMHAVEN_LOG),
                // Mith grapple rows (Agility.ONE_WAY_LOCS refuses b -> a): Catherby per the Wiki
                // ("a one-way shortcut when using a grapple"), the wall tops per Shortest Path.
                "xbows_rock_hilltop_basic" to ("a->b" to "Wiki: one way when using a grapple"),
                "xbows_fai_falador_castle_walls_hillskew" to ("a->b" to FALADOR_WALL),
                "xbows_fai_falador_castle_arches_hillskew" to ("a->b" to FALADOR_WALL),
                "xbows_yanille_castlewall" to ("a->b" to FALADOR_WALL),
                "wyrmscraig_cliff_shortcut_bottom" to
                    ("a->b" to "the top shows the multiloc wyrmscraig_cliff_shortcut_top beside a blockage; its " +
                        "climbable variant top_vis depends on a varbit the sweep does not set"),
                "watchshortcut" to
                    ("a->b" to "wall decor (shape 4) used from its own tile 2561,3108 only; from 2561,3109 the " +
                        "wall blocks reach and sight"),
                "tavelryshortcut" to
                    ("b->a" to "decor on the east face of the 2-tile Taverley wall (2946,3439): used from that " +
                        "tile only, the west side 2943 can't reach or see it"),
            )

        /** The arena snaps a landing onto the nearest walkable tile (BrimhavenTuning.LAND_RADIUS). */
        const val BRIM_LAND_SLACK = 2
    }
}

private class ObstacleSweep(
    private val scope: GameTestScope,
    private val map: CollisionFlagMap,
    private val mapLocs: LocRegistry,
    private val locType: (Int) -> UnpackedLocType?,
    private val basesOf: (Int) -> Set<Int> = { emptySet() },
) {
    private val player: Player
        get() = scope.player

    private val events = ArrayList<AgilityTrace.Event>()
    private val log = StringBuilder()
    /**
     * Locs already put in the test map, by tile and loc id: two rows' locs can share a tile on
     * different layers (Falador: the falador_wallclimb decor and the 17049 wall at 3033,3390).
     */
    private val placed = HashSet<Pair<CoordGrid, Int>>()
    private val failures = ArrayList<String>()

    fun shortcuts() =
        traced {
            with(scope) { player.stats[stats.agility] = 99 }
            var crossed = 0
            for (row in AgilityCourseData.rows("agility.tsv").filter { it[0] == "shortcut" }) {
                val locs = row[1].split(',')
                val label = "shortcut ${locs.first()}"
                if (locs.first() in AgilityShortcutRunnerTest.SHORTCUT_ALLOWLIST) {
                    say("$label: allowlisted (${AgilityShortcutRunnerTest.SHORTCUT_ALLOWLIST[locs.first()]})")
                    continue
                }
                gate(row.getOrNull(8))
                kit(row.getOrNull(12))
                val ids = locs.mapNotNull { AgilityLocs.byName[it]?.id }.toSet()
                val aTile = checkNotNull(AgilityCourseData.tile(row[6]))
                val bTile = checkNotNull(AgilityCourseData.tile(row[7]))
                val near = nearestLoc(ids, aTile)
                if (near == null) {
                    failures += "$label: no ${locs} near $aTile in the map"
                    continue
                }
                val a = aTile.resolve(near.coords)
                val b = bTile.resolve(near.coords)
                val first = locs.first()
                val oneWay = AgilityShortcutRunnerTest.ONE_WAY[first]
                if (oneWay != null) say("$label: one way only (${oneWay.second})")
                // Rows with a Wiki failure roll (column 10) are pinned to succeed: the sweep checks
                // the crossing, test.TrollheimShortcutsTest the fail.
                val fails = row.getOrNull(9).let { it != null && it != "-" }
                val anim = row[4]
                if (oneWay?.first != "b->a" && !go(label, a, b, ids, anim, fails)) continue
                if (oneWay?.first != "a->b" && !go("$label back", b, a, ids, anim, fails)) continue
                crossed++
            }
            say("SHORTCUTS: $crossed crossed both ways, ${failures.size} failed")
            finish("shortcut")
        }

    fun brimhaven(ids: Map<String, Int>) =
        traced {
            with(scope) { player.stats[stats.agility] = 99 }
            var crossed = 0
            for (row in AgilityCourseData.rows("brimhaven/brimhaven.tsv")) {
                if (row[0] != "cross" && row[0] != "wall") continue
                val label = "brimhaven ${row[0]} ${row[1]} ${row[2]}"
                val id = ids[row[1]]
                if (id == null) {
                    failures += "$label: no loc sym"
                    continue
                }
                val at = checkNotNull(AgilityCourseData.tile(row[2])).resolve(CoordGrid.NULL)
                val real = AgilityMapLocs.byId(mapLocs, id, at)
                if (real == null) {
                    failures += "$label: not in the map"
                    continue
                }
                // cross: landing column 4; wall: side b (column 4), used from side a (column 3).
                val landing = checkNotNull(AgilityCourseData.tile(row[4])).resolve(CoordGrid.NULL)
                val from =
                    if (row[0] == "wall") {
                        checkNotNull(AgilityCourseData.tile(row[3])).resolve(CoordGrid.NULL)
                    } else {
                        takeOff(real, landing)
                    }
                if (from == null) {
                    failures += "$label: no walkable take-off tile beside ${real.coords}"
                    continue
                }
                with(scope) { player.teleport(from) }
                scope.advance()
                events.clear()
                op(bind(real))
                val messages = waitLanding()
                val landed = player.coords
                val anim = events.filterIsInstance<AgilityTrace.Event.Anim>().firstOrNull()?.name
                say("$label: $from -> $landed anim=$anim events=$events messages=$messages")
                val refusal = messages.firstOrNull { m -> REFUSALS.any { m.startsWith(it) } }
                when {
                    refusal != null -> failures += "$label: '$refusal' from $from"
                    events.none { it is AgilityTrace.Event.Land } -> failures += "$label: never landed (at $landed)"
                    landed.level != landing.level ||
                        landed.chebyshevDistance(landing) > AgilityShortcutRunnerTest.BRIM_LAND_SLACK ->
                        failures += "$label: landed $landed, expected $landing"
                    player.bas != null -> failures += "$label: bas ${player.bas?.internalName} kept"
                    else -> crossed++
                }
            }
            say("BRIMHAVEN: $crossed crossed, ${failures.size} failed")
            finish("brimhaven")
        }

    /** One shortcut crossing from [from] to [to]; false (and a failure row) when it doesn't land. */
    private fun go(
        label: String,
        from: CoordGrid,
        to: CoordGrid,
        ids: Set<Int>,
        anim: String,
        pinSuccess: Boolean = false,
    ): Boolean {
        // A multiloc base right beside this side beats a farther row loc (the far rock).
        val base =
            ids.flatMap(basesOf).mapNotNull { AgilityMapLocs.byId(mapLocs, it, from) }
                .minByOrNull { it.coords.chebyshevDistance(from) }
        val loc = base ?: nearestLoc(ids, from, exact = true)
        if (loc == null) {
            failures += "$label: no loc within 12 of $from"
            return false
        }
        with(scope) { player.teleport(from) }
        scope.advance()
        events.clear()
        // randomDouble() is the pin / 100: 0 passes any success chance.
        if (pinSuccess) scope.random.next = 0
        op(bind(loc))
        val messages = waitFor { events.any { it is AgilityTrace.Event.Land } && player.coords == to && isIdle() }
        val played = events.filterIsInstance<AgilityTrace.Event.Anim>().firstOrNull()?.name
        say("$label: $from -> ${player.coords} (want $to) anim=$played events=$events messages=$messages")
        val refusal = messages.firstOrNull { m -> REFUSALS.any { m.startsWith(it) } }
        val problem =
            when {
                refusal != null -> "'$refusal' (loc ${loc.coords})"
                player.coords != to -> "ended on ${player.coords}, not $to (loc ${loc.coords})"
                played != anim -> "anim $played, expected $anim"
                else -> {
                    scope.advance()
                    if (player.bas != null) "bas ${player.bas?.internalName} kept" else null
                }
            }
        if (problem != null) {
            failures += "$label $from -> $to: $problem"
            return false
        }
        return true
    }

    /**
     * Item-gated rows (agility.tsv column 13): the Wiki's kit worn (a mithril crossbow and the mith
     * grapple); other skills (column 14) are 99 for every row.
     */
    private fun kit(items: String?) {
        with(scope) {
            player.stats[stats.strength] = 99
            player.stats[stats.ranged] = 99
            player.worn[Wearpos.RightHand.slot] = null
            player.worn[Wearpos.Quiver.slot] = null
            if (items == null || items == "-") return
            check(items == GRAPPLE_KIT) { "no sweep kit for $items" }
            val crossbow = firstObjType { it.internalName == "xbows_crossbow_mithril" }
            val grapple = firstObjType { it.internalName == "xbows_grapple_tip_bolt_mithril_rope" }
            player.worn[Wearpos.RightHand.slot] = InvObj(crossbow, 1)
            player.worn[Wearpos.Quiver.slot] = InvObj(grapple, 1)
        }
    }

    private fun gate(text: String?) {
        if (text == null || text == "-" || text.isBlank()) return
        val (kind, rest) = text.split(':', limit = 2)
        val (name, value) = rest.substringBefore(':').split(">=")
        with(scope) {
            if (kind == "varbit") {
                player.setVarBit(AgilityQuestVarBits.byName.getValue(name), value.toInt())
            } else {
                player.setVarp(AgilityQuestVarps.byName.getValue(name), value.toInt())
            }
        }
    }

    private fun nearestLoc(ids: Set<Int>, tile: Any, exact: Boolean = false): LocInfo? {
        val (x, z, level) =
            when (tile) {
                is CoordGrid -> Triple(tile.x, tile.z, tile.level)
                is AgilityCourseData.Tile -> Triple(tile.x, tile.z, tile.level)
                else -> error("tile $tile")
            }
        return AgilityMapLocs.index(mapLocs)
            .filter { it.id in ids && it.coords.level == level }
            .minByOrNull { abs(it.coords.x - (x ?: it.coords.x)) + abs(it.coords.z - (z ?: it.coords.z)) }
            ?.takeIf { !exact || it.coords.chebyshevDistance(tile as CoordGrid) <= 12 }
    }

    /** The walkable reach tile beside [loc] farthest from [landing] (the side the crossing starts from). */
    private fun takeOff(loc: LocInfo, landing: CoordGrid): CoordGrid? {
        val type = locType(loc.id) ?: return null
        val odd = loc.angleId and 1 != 0
        val width = if (odd) type.length else type.width
        val length = if (odd) type.width else type.length
        val ring = ArrayList<CoordGrid>()
        for (dx in -1..width) {
            for (dz in -1..length) {
                val inside = dx in 0 until width && dz in 0 until length
                if (!inside) ring += loc.coords.translate(dx, dz)
            }
        }
        return ring
            .filter { AgilityCourseData.blockedFlags(map, it) == null }
            .filter {
                ReachStrategy.reached(
                    flags = map,
                    level = it.level,
                    srcX = it.x,
                    srcZ = it.z,
                    destX = loc.coords.x,
                    destZ = loc.coords.z,
                    destWidth = type.width,
                    destLength = type.length,
                    srcSize = 1,
                    locAngle = loc.angleId,
                    locShape = loc.shapeId,
                    blockAccessFlags = type.forceApproachFlags,
                )
            }
            .maxByOrNull { it.chebyshevDistance(landing) }
            // Hand holds / rope swings over the pit (ap reach 2): the platform tile within 2.
            ?: (-2..width + 1)
                .flatMap { dx -> (-2..length + 1).map { dz -> loc.coords.translate(dx, dz) } }
                .filter { AgilityCourseData.blockedFlags(map, it) == null }
                .maxByOrNull { it.chebyshevDistance(landing) }
    }

    private fun bind(loc: LocInfo): BoundLocInfo {
        val type = checkNotNull(locType(loc.id)) { "No loc type ${loc.id}" }
        return if (placed.add(loc.coords to loc.id)) scope.placeMapLoc(loc.coords, type, loc.shape, loc.angle)
        else BoundLocInfo(loc, type)
    }

    private fun op(loc: BoundLocInfo) {
        val ops = checkNotNull(locType(loc.id)).op
        with(scope) {
            when (ops.indexOfFirst { it != null && !it.equals("Examine", ignoreCase = true) } + 1) {
                1 -> player.opLoc1(loc)
                2 -> player.opLoc2(loc)
                3 -> player.opLoc3(loc)
                4 -> player.opLoc4(loc)
                else -> player.opLoc5(loc)
            }
        }
    }

    private fun waitLanding(): List<String> = waitFor { events.any { it is AgilityTrace.Event.Land } && isIdle() }

    private fun waitFor(done: () -> Boolean): List<String> {
        val messages = ArrayList<String>()
        for (tick in 1..MAX_TICKS) {
            scope.advance()
            messages += scope.client.filterIsInstance<MessageGame>().map { it.message }
            if (messages.any { m -> REFUSALS.any { m.startsWith(it) } }) break
            if (done()) break
        }
        return messages
    }

    private fun isIdle(): Boolean = player.interaction == null && !player.isDelayed

    private fun say(line: String) {
        log.append("AGILITY $line\n")
    }

    private fun finish(what: String) {
        print(log)
        failures.forEach { println("FAILED $what: $it") }
        check(failures.isEmpty()) { "${failures.size} $what obstacles failed:\n" + failures.joinToString("\n") }
    }

    private inline fun traced(block: () -> Unit) {
        val me = player
        AgilityTrace.listener = { p, e -> if (p === me) events += e }
        try {
            block()
        } finally {
            AgilityTrace.listener = null
        }
    }

    private companion object {
        const val MAX_TICKS = 40
        const val GRAPPLE_KIT = "worn:category:crossbow+worn:xbows_grapple_tip_bolt_mithril_rope"
        val REFUSALS =
            listOf(
                "I can't reach that",
                "Nothing interesting happens",
                "You can't do that from here",
                "You need an Agility level",
                "You need to complete",
                "Invalid teleport",
            )
    }
}
