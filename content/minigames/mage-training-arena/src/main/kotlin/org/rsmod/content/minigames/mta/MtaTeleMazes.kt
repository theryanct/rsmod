package org.rsmod.content.minigames.mta

import org.rsmod.map.CoordGrid

// Authored: this whole file is new for branch 5 (feat/mta-telekinetic).

/** The four ways the statue can be pulled; [bit] is the matching wall bit in [MtaMaze.walls]. */
internal enum class MtaTeleDir(val dx: Int, val dz: Int, val bit: Int) {
    North(0, 1, 1),
    East(1, 0, 2),
    South(0, -1, 4),
    West(-1, 0, 8),
}

/**
 * One Telekinetic Theatre maze: a 10x10 floor whose south-west tile is ([x0], [z0]) on [level].
 *
 * [walls] are the cache map's magictraining_miniwall locs in region 13463 (straight and L-shaped
 * walls; the diagonal corner pieces don't block a straight slide), as one hex digit per tile with
 * the bits N=1 E=2 S=4 W=8, rows listed from the north. [pad] is the maze's
 * magictraining_mini_statue_pitfall loc. [start] is the statue's start tile from the Wiki's
 * solution images (every start's shortest solution matches the Wiki's cast counts, see
 * MtaTeleRulesTest). [mat] is the floor mat in front of the maze room's Exit Teleport.
 */
internal class MtaMaze(
    val level: Int,
    val x0: Int,
    val z0: Int,
    val pad: CoordGrid,
    val start: CoordGrid,
    val mat: CoordGrid,
    walls: List<String>,
) {
    private val bits: IntArray =
        IntArray(SIZE * SIZE) { index ->
            val row = walls[SIZE - 1 - index / SIZE]
            row[index % SIZE].digitToInt(16)
        }

    val x1: Int
        get() = x0 + SIZE - 1

    val z1: Int
        get() = z0 + SIZE - 1

    fun contains(x: Int, z: Int): Boolean = x in x0..x1 && z in z0..z1

    /** True when the wall on tile (x, z)'s [dir] side stops the statue. */
    fun blocked(x: Int, z: Int, dir: MtaTeleDir): Boolean =
        (bits[(z - z0) * SIZE + (x - x0)] and dir.bit) != 0

    /** The middle of the floor (the Observe camera looks at it). */
    val centre: CoordGrid
        get() = CoordGrid(x0 + SIZE / 2, z0 + SIZE / 2, level)

    companion object {
        const val SIZE = 10
    }
}

/** The maze rules (no cache refs, so they are unit tested on their own). */
internal object MtaTeleRules {
    const val POINTS = 2
    const val BONUS_POINTS = 8
    const val XP = 250.0
    const val BONUS_XP = 1000.0
    const val BONUS_LAWS = 10
    const val BONUS_EVERY = 5

    /**
     * The side of the maze someone at ([x], [z]) pulls the statue towards: north, east, south or
     * west of the floor; `null` in a corner (the Wiki: the cast is wasted) or on the floor.
     */
    fun side(maze: MtaMaze, x: Int, z: Int): MtaTeleDir? {
        val west = x < maze.x0
        val east = x > maze.x1
        val south = z < maze.z0
        val north = z > maze.z1
        if ((west || east) && (south || north)) return null
        return when {
            west -> MtaTeleDir.West
            east -> MtaTeleDir.East
            south -> MtaTeleDir.South
            north -> MtaTeleDir.North
            else -> null
        }
    }

    /** Where the statue at [from] stops when pulled [dir]: the last tile before a wall. */
    fun slide(maze: MtaMaze, from: CoordGrid, dir: MtaTeleDir): CoordGrid {
        var x = from.x
        var z = from.z
        while (!maze.blocked(x, z, dir) && maze.contains(x + dir.dx, z + dir.dz)) {
            x += dir.dx
            z += dir.dz
        }
        return CoordGrid(x, z, maze.level)
    }

    /** The fewest casts from [from] to the pad (breadth-first over the four pulls). */
    fun fewestCasts(maze: MtaMaze, from: CoordGrid = maze.start): Int? {
        val seen = HashMap<CoordGrid, Int>()
        val queue = ArrayDeque<CoordGrid>()
        seen[from] = 0
        queue += from
        while (queue.isNotEmpty()) {
            val at = queue.removeFirst()
            val casts = seen.getValue(at)
            if (at == maze.pad) return casts
            for (dir in MtaTeleDir.entries) {
                val next = slide(maze, at, dir)
                if (next !in seen) {
                    seen[next] = casts + 1
                    queue += next
                }
            }
        }
        return null
    }

    /** Base points for the maze that makes the streak [streak] (1-based): 2, or 10 every fifth. */
    fun points(streak: Int): Int = if (streak % BONUS_EVERY == 0) POINTS + BONUS_POINTS else POINTS

    fun xp(streak: Int): Double = if (streak % BONUS_EVERY == 0) XP + BONUS_XP else XP

    fun isBonus(streak: Int): Boolean = streak % BONUS_EVERY == 0

    /** The ten mazes (cache map region 13463, levels 0-2). */
    val MAZES: List<MtaMaze> =
        listOf(
            // Solution image 3 (7 casts).
            MtaMaze(
                level = 0,
                x0 = 3338,
                z0 = 9675,
                pad = CoordGrid(3342, 9684, 0),
                start = CoordGrid(3343, 9680, 0),
                mat = CoordGrid(3354, 9690, 0),
                walls =
                    listOf(
                        "9555395553",
                        "a91382913a",
                        "a80282802a",
                        "ac46c2c46a",
                        "c111381112",
                        "9444044442",
                        "a91383913a",
                        "a80282802a",
                        "ac4682c46a",
                        "c557c45556",
                    ),
            ),
            // Solution image 10 (10 casts).
            MtaMaze(
                level = 0,
                x0 = 3338,
                z0 = 9705,
                pad = CoordGrid(3347, 9714, 0),
                start = CoordGrid(3343, 9705, 0),
                mat = CoordGrid(3336, 9718, 0),
                walls =
                    listOf(
                        "9555555557",
                        "a9557953bb",
                        "ae953abaea",
                        "c56faaec56",
                        "d1552c5553",
                        "bad7ed5552",
                        "a85551553a",
                        "aa9152d7aa",
                        "eac6bad56a",
                        "fc556ed556",
                    ),
            ),
            // Solution image 6 (8 casts).
            MtaMaze(
                level = 0,
                x0 = 3366,
                z0 = 9711,
                pad = CoordGrid(3367, 9720, 0),
                start = CoordGrid(3368, 9712, 0),
                mat = CoordGrid(3379, 9716, 0),
                walls =
                    listOf(
                        "f911111153",
                        "94004002fe",
                        "af82f8003f",
                        "8104104007",
                        "c02f86f82f",
                        "f8412f9043",
                        "92f80502fa",
                        "84102f8012",
                        "af80010002",
                        "c544444446",
                    ),
            ),
            // Solution image 9 (10 casts).
            MtaMaze(
                level = 0,
                x0 = 3369,
                z0 = 9673,
                pad = CoordGrid(3375, 9682, 0),
                start = CoordGrid(3373, 9677, 0),
                mat = CoordGrid(3374, 9696, 0),
                walls =
                    listOf(
                        "9795579113",
                        "83a913c402",
                        "aea8003b82",
                        "c52802c442",
                        "9546ac113a",
                        "a915690006",
                        "802938446b",
                        "c46aa85512",
                        "9556aa912a",
                        "c557ec4446",
                    ),
            ),
            // Solution image 5 (8 casts).
            MtaMaze(
                level = 1,
                x0 = 3341,
                z0 = 9708,
                pad = CoordGrid(3341, 9708, 1),
                start = CoordGrid(3350, 9717, 1),
                mat = CoordGrid(3362, 9713, 1),
                walls =
                    listOf(
                        "d55553957b",
                        "95553a813a",
                        "ad552aaaaa",
                        "81396c2aaa",
                        "c2aa97aaaa",
                        "baaaa92aaa",
                        "aaaaa82aaa",
                        "aa84406aaa",
                        "aeabbebaaa",
                        "c56ec56ec6",
                    ),
            ),
            // Solution image 4 (8 casts).
            MtaMaze(
                level = 1,
                x0 = 3346,
                z0 = 9680,
                pad = CoordGrid(3353, 9680, 1),
                start = CoordGrid(3351, 9684, 1),
                mat = CoordGrid(3355, 9693, 1),
                walls =
                    listOf(
                        "911513953b",
                        "a805040102",
                        "8029012a82",
                        "8000004002",
                        "8000001002",
                        "80002e8002",
                        "ea84010282",
                        "9001002c46",
                        "c040000113",
                        "d4544446c6",
                    ),
            ),
            // Solution image 1 (7 casts).
            MtaMaze(
                level = 1,
                x0 = 3374,
                z0 = 9713,
                pad = CoordGrid(3383, 9713, 1),
                start = CoordGrid(3374, 9713, 1),
                mat = CoordGrid(3378, 9706, 1),
                walls =
                    listOf(
                        "9113911113",
                        "82c2ac042a",
                        "82baababaa",
                        "86aaaaaaea",
                        "856aa82aba",
                        "813aec2aaa",
                        "82a83902aa",
                        "82a82802aa",
                        "86a8282a82",
                        "c56c446c46",
                    ),
            ),
            // Solution image 2 (7 casts).
            MtaMaze(
                level = 1,
                x0 = 3376,
                z0 = 9677,
                pad = CoordGrid(3385, 9686, 1),
                start = CoordGrid(3376, 9686, 1),
                mat = CoordGrid(3382, 9698, 1),
                walls =
                    listOf(
                        "9111113913",
                        "8000002802",
                        "8000402802",
                        "8280102802",
                        "8000000002",
                        "8000000002",
                        "8040000002",
                        "8010000002",
                        "8000000002",
                        "c4446c6c46",
                    ),
            ),
            // Solution image 8 (9 casts).
            MtaMaze(
                level = 2,
                x0 = 3339,
                z0 = 9674,
                pad = CoordGrid(3339, 9683, 2),
                start = CoordGrid(3348, 9674, 2),
                mat = CoordGrid(3368, 9680, 2),
                walls =
                    listOf(
                        "9391139113",
                        "aaaaaaaaaa",
                        "aaaaaaaaaa",
                        "aaaaaaaaaa",
                        "aaaaaaaaaa",
                        "aaaaaaaaaa",
                        "aaaaaaaaaa",
                        "aaaaaaaaaa",
                        "aaa8446aaa",
                        "c46c557eee",
                    ),
            ),
            // Solution image 7 (9 casts).
            MtaMaze(
                level = 2,
                x0 = 3343,
                z0 = 9709,
                pad = CoordGrid(3345, 9718, 2),
                start = CoordGrid(3346, 9718, 2),
                mat = CoordGrid(3359, 9701, 2),
                walls =
                    listOf(
                        "b93bd15393",
                        "aa801012aa",
                        "82804402aa",
                        "86805502ea",
                        "c542d78056",
                        "bb94150017",
                        "aa81290007",
                        "e842a80443",
                        "9412a8013a",
                        "c7c4446c6e",
                    ),
            ),
        )
}
