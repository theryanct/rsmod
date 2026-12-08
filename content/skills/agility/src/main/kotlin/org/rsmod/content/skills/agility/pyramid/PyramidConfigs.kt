package org.rsmod.content.skills.agility.pyramid

import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.map.CoordGrid

/** A coordinate where `null` x/z means "keep the player's current value" (as in agility.tsv). */
internal class PyramidTarget(val x: Int?, val z: Int?, val level: Int)

internal enum class FailClass {
    /** Ledges, planks, hanging gaps and low walls (Wiki: none fail from 69). */
    Cross,
    /** Jump gaps (Wiki: the only failable obstacle at 69, none fail from 75). */
    Jump,
}

internal class PyramidObstacle(
    val loc: String,
    val tile: CoordGrid,
    val xp: Double,
    val anim: String,
    val ticks: Int,
    val a: PyramidTarget,
    val b: PyramidTarget,
    val failClass: FailClass,
    /** True: a failure drops the player a level; false: damage only (low walls). */
    val falls: Boolean,
    val damage: Int,
)

internal class PyramidStairs(val loc: String, val tile: CoordGrid, val dest: CoordGrid)

/** Rows of `pyramid.tsv` (see its header). */
internal object PyramidData {
    private class Parsed(val obstacles: List<PyramidObstacle>, val stairs: List<PyramidStairs>)

    private val parsed: Parsed by lazy { load() }

    val obstacles: List<PyramidObstacle>
        get() = parsed.obstacles

    val stairs: List<PyramidStairs>
        get() = parsed.stairs

    private fun coords(text: String): CoordGrid {
        val p = text.split(',')
        return CoordGrid(p[0].toInt(), p[1].toInt(), p[2].toInt())
    }

    private fun target(text: String): PyramidTarget {
        val p = text.split(',')
        return PyramidTarget(p[0].toIntOrNull(), p[1].toIntOrNull(), p[2].toInt())
    }

    private fun load(): Parsed {
        val input =
            PyramidData::class.java.getResourceAsStream("pyramid.tsv")
                ?: error("Agility resource not found: pyramid.tsv")
        val lines = input.bufferedReader().use { it.readLines() }
        val obstacles = ArrayList<PyramidObstacle>()
        val stairs = ArrayList<PyramidStairs>()
        for (raw in lines) {
            val line = raw.trimEnd()
            if (line.isBlank() || line.startsWith("#")) {
                continue
            }
            val p = line.split('\t')
            when (p[0]) {
                "obstacle" ->
                    obstacles.add(
                        PyramidObstacle(
                            loc = p[1],
                            tile = coords(p[2]),
                            xp = p[3].toDouble(),
                            anim = p[4],
                            ticks = p[5].toInt(),
                            a = target(p[6]),
                            b = target(p[7]),
                            failClass = if (p[8] == "jump") FailClass.Jump else FailClass.Cross,
                            falls = p[9] == "fall",
                            damage = p[10].toInt(),
                        )
                    )
                "stairs" -> stairs.add(PyramidStairs(p[1], coords(p[2]), coords(p[3])))
                else -> error("Unknown pyramid line: $raw")
            }
        }
        return Parsed(obstacles, stairs)
    }
}

/**
 * Authored fail rules (the Wiki gives only rough rates: "at 50 expect 6-12 fails a climb, at 69
 * only the jump gaps fail, from 75 nothing fails"). The chance falls linearly from [CROSS_MAX] /
 * [JUMP_MAX] at level 30 to zero at the no-fail level.
 */
internal object PyramidTuning {
    const val LEVEL = 30
    const val CROSS_NO_FAIL = 69
    const val JUMP_NO_FAIL = 75
    const val CROSS_MAX = 0.25
    const val JUMP_MAX = 0.35

    /** Completion bonus: 300 + 8 per Agility level, capped at 1,000 (Wiki, Feb 2016). */
    const val BONUS_BASE = 300
    const val BONUS_PER_LEVEL = 8
    const val BONUS_CAP = 1000

    /** Simon Templeton pays 10,000 coins per pyramid top (Wiki, up from 1,000 in Feb 2016). */
    const val TOP_PRICE = 10_000

    /** `agility_pyramid_top` varbit value once this lap's top is taken (multiloc 1 = bare top). */
    const val TOP_TAKEN = 1

    /** Main pyramid middle (level-1 ring spans x 3354-3376, z 2831-2852); falls go outwards. */
    val MAIN_CENTRE = CoordGrid(3365, 2841, 0)
    /** Upper area (levels 4 and top) middle. */
    val UPPER_CENTRE = CoordGrid(3045, 4697, 0)
    /** Upper area is everything west of this x (the main pyramid is at x >= 3350). */
    const val UPPER_MAX_X = 3200
    /** A fall from level 4 lands back on level 3, by its up-stairs (guess). */
    val LEVEL4_FALL = CoordGrid(3360, 2836, 3)
    /** Fall distance outwards: each level is inset two tiles from the one below. */
    const val FALL_OUT = 2
    const val LAND_RADIUS = 3

    /** The bottom doorway (3364-3365, 2830), on its south side. */
    val BOTTOM = CoordGrid(3364, 2829, 0)

    /** Stone block (Wiki "Stone block (Agility Pyramid)"): 12 xp; a fall costs 6, going backwards 1. */
    const val TILT_XP = 12.0
    const val TILT_FAIL_DAMAGE = 6
    const val TILT_BACKWARDS_DAMAGE = 1
    /** The throw over a stone block (authored: two tiles over two ticks). */
    const val TILT_THROW_TICKS = 2

    /** Pyramid block (Wiki): a 15-tick cycle, obstructing for 5 of them; a push costs 8. */
    const val BLOCK_CYCLE = 15
    const val BLOCK_OBSTRUCT = 5
    const val BLOCK_DAMAGE = 8

    /** Hazard ticks run while the player is inside these boxes (main pyramid levels 1-3, upper area). */
    fun inPyramid(c: CoordGrid): Boolean =
        (c.level >= 1 && c.x in 3350..3380 && c.z in 2828..2856) ||
            (c.level >= 2 && c.x in 3030..3060 && c.z in 4683..4710)
}

internal enum class PyramidDir(val dx: Int, val dz: Int) {
    North(0, 1),
    South(0, -1),
    East(1, 0),
    West(-1, 0),
}

/**
 * A stone block (`agility_pyramid_tilting_floor_multi_<index>`, varbit `agility_pyramid_tilt_<index>`).
 * The loc sits one level below the walkway it shows on; on the walkway its 2x2 footprint is split by
 * an `inviswall_serverside` line, so walking the course runs onto the near half ([forward] side) and
 * stops at the wall: the block then rolls and throws the player over (or drops them a level). A
 * player who steps onto the far half (walking the course backwards) always falls (Wiki).
 */
internal class TiltingFloor(val index: Int, val origin: CoordGrid, val forward: PyramidDir) {
    fun contains(c: CoordGrid): Boolean =
        c.level == origin.level && c.x in origin.x..origin.x + 1 && c.z in origin.z..origin.z + 1

    fun isNearHalf(c: CoordGrid): Boolean =
        when (forward) {
            PyramidDir.North -> c.z == origin.z
            PyramidDir.South -> c.z == origin.z + 1
            PyramidDir.East -> c.x == origin.x
            PyramidDir.West -> c.x == origin.x + 1
        }

    /** Two tiles on from the near half: the first tile past the block. */
    fun landing(c: CoordGrid): CoordGrid = c.translate(2 * forward.dx, 2 * forward.dz)
}

/**
 * A moving pyramid block (npc `agility_pyramid_penny_waterfall_npc_<name>`, spawned by world-spawns
 * inside the pyramid wall): every [PyramidTuning.BLOCK_CYCLE] ticks it slides out over the 2x2
 * walkway [zone] in front of it for [PyramidTuning.BLOCK_OBSTRUCT] ticks and pushes anyone there off
 * the level. [offset] keeps the two blocks out of step (Wiki: not synchronised).
 */
internal class PyramidBlock(val npcTile: CoordGrid, val zone: CoordGrid, val offset: Int, val north: Boolean) {
    fun inZone(c: CoordGrid): Boolean =
        c.level == zone.level && c.x in zone.x..zone.x + 1 && c.z in zone.z..zone.z + 1

    fun phase(cycle: Int): Int = Math.floorMod(cycle + offset, PyramidTuning.BLOCK_CYCLE)

    fun obstructing(cycle: Int): Boolean = phase(cycle) < PyramidTuning.BLOCK_OBSTRUCT
}

internal object PyramidHazards {
    /** Positions from the cache map (squares 52_44, 47_73); forward = the course direction. */
    val floors =
        listOf(
            TiltingFloor(1, CoordGrid(3354, 2841, 1), PyramidDir.North),
            TiltingFloor(2, CoordGrid(3368, 2849, 2), PyramidDir.East),
            TiltingFloor(3, CoordGrid(3374, 2835, 1), PyramidDir.South),
            TiltingFloor(4, CoordGrid(3048, 4699, 2), PyramidDir.South),
            TiltingFloor(5, CoordGrid(3044, 4699, 3), PyramidDir.East),
        )

    /** East block (level 1, slides east over x 3374-3375) and north block (level 3, slides north). */
    val blocks =
        listOf(
            PyramidBlock(CoordGrid(3372, 2847, 1), CoordGrid(3374, 2847, 1), offset = 0, north = false),
            PyramidBlock(CoordGrid(3366, 2845, 3), CoordGrid(3366, 2847, 3), offset = 7, north = true),
        )
}

/**
 * Test hook: the full-climb runner freezes the moving blocks (they are timing hazards with their
 * own test); the live game never sets it.
 */
object PyramidBlockClock {
    @Volatile var frozen: Boolean = false
}

/**
 * Starts the per-tick hazard check ([PyramidTimers.tick]); Pyramid.kt does on every pyramid op and
 * on login on the pyramid. Public for the runner, which starts on level 1 while the ground steps
 * are missing from the server map.
 */
object PyramidHazardTick {
    fun start(player: Player) {
        player.softTimer(PyramidTimers.tick, 1)
    }
}

internal object PyramidLocs : LocReferences() {
    val byName: Map<String, LocType> =
        (PyramidData.obstacles.map { it.loc } + PyramidData.stairs.map { it.loc })
            .distinct()
            .associateWith { find(it) }
    val wall_rocks = find("agility_pyramid_wall_rocks")
    val door = find("agility_pyramid_door_hotspot")
    val door_mirror = find("agility_pyramid_door_hotspot_mirror")
}

internal object PyramidSeqs : SeqReferences() {
    val byName: Map<String, SeqType> =
        PyramidData.obstacles.map { it.anim }.distinct().associateWith { find(it) }
    val top_climb = find("agility_pyramid_top_climb")
    val jump_fall = find("agility_pyramid_gap_jump_fall")
    val ledge_fall = find("agility_pyramid_ledge_fall_left")
    val stumble = find("human_walk_logbalance_stumble")
    val tilt_fall = find("agility_pyramid_tilt_fall")
    val block_push_1 = find("agility_pyramid_block_push_1")
    val block_push_2 = find("agility_pyramid_block_push_2")
}

internal object PyramidObjs : ObjReferences() {
    val top = find("agility_pyramid_gold_pyramid")
    val coins = find("coins")

    /** Pyramid Plunder artefacts and Simon's prices (Wiki "Simon Templeton"). */
    private val artefactsPairs =
        listOf(
            find("ntk_ivory_comb") to 50,
            find("ntk_scarab_pottery") to 75,
            find("ntk_statuette_pottery") to 100,
            find("ntk_seal_stone") to 150,
            find("ntk_scarab_stone") to 175,
            find("ntk_statuette_stone") to 200,
            find("ntk_seal_gold") to 750,
            find("ntk_scarab_gold") to 1_000,
            find("ntk_statuette_gold") to 1_250,
        )

    /** Built after type resolution (hashed type keys are unresolved at init). */
    val artefacts: Map<ObjType, Int> by lazy { artefactsPairs.toMap() }

    /** Their banknotes (sold through dialogue once Desert Easy is done). */
    private val notePairs =
        listOf(
            "ntk_ivory_comb", "ntk_scarab_pottery", "ntk_statuette_pottery", "ntk_seal_stone",
            "ntk_scarab_stone", "ntk_statuette_stone", "ntk_seal_gold", "ntk_scarab_gold",
            "ntk_statuette_gold",
        ).map { find(it) to find("cert_$it") }

    /** Built after type resolution (hashed type keys are unresolved at init). */
    val notes: Map<ObjType, ObjType> by lazy { notePairs.toMap() }
}

internal object PyramidNpcs : NpcReferences() {
    val simon = find("agility_pyramid_simon")
    val block_north = find("agility_pyramid_penny_waterfall_npc_north")
    val block_east = find("agility_pyramid_penny_waterfall_npc_east")
}

internal object PyramidVarBits : VarBitReferences() {
    /** Drives `agility_pyramid_top_multiloc` (the capstone at 3044, 4697, 3). */
    val top = find("agility_pyramid_top")
    val tilt_1 = find("agility_pyramid_tilt_1")
    val tilt_2 = find("agility_pyramid_tilt_2")
    val tilt_3 = find("agility_pyramid_tilt_3")
    val tilt_4 = find("agility_pyramid_tilt_4")
    val tilt_5 = find("agility_pyramid_tilt_5")
}

internal object PyramidTimers : TimerReferences() {
    /** Custom timer (65509, skilling range): stone blocks and moving blocks, every tick on the pyramid. */
    val tick = find("agility_pyramid_tick")
}
