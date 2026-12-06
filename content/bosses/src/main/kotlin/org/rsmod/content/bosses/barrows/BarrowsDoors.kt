package org.rsmod.content.bosses.barrows

/**
 * The Barrows tunnel door layout. Rooms: a 3x3 grid (NW, N, NE, W, C = chest, E, SW, S, SE) and R,
 * the outer corridor ring. Each door letter (`barrows_door_<letter>` varbit, 0 = open) drives both
 * doorways of its corridor; a, b, h and p each join two corner rooms to the ring.
 *
 * A run's layout: the chest room gets exactly one open door; the other rooms get a random spanning
 * tree (every ladder room can reach every other room, so the chest's open door is reachable) plus
 * extra open doors at [EXTRA_OPEN_PERCENT]%.
 */
public object BarrowsDoors {
    public val EDGES: Map<Char, List<String>> =
        mapOf(
            'a' to listOf("NW", "NE", "R"), 'b' to listOf("NW", "SW", "R"),
            'h' to listOf("NE", "SE", "R"), 'p' to listOf("SW", "SE", "R"),
            'c' to listOf("NW", "W"), 'd' to listOf("NW", "N"), 'e' to listOf("N", "C"),
            'f' to listOf("N", "NE"), 'g' to listOf("NE", "E"), 'i' to listOf("W", "C"),
            'j' to listOf("C", "E"), 'k' to listOf("W", "SW"), 'l' to listOf("C", "S"),
            'm' to listOf("E", "SE"), 'n' to listOf("SW", "S"), 'o' to listOf("S", "SE"),
        )

    public val CHEST_DOORS: List<Char> = listOf('e', 'i', 'j', 'l')

    public const val EXTRA_OPEN_PERCENT: Int = 30

    /** The open door letters. [random] (bound) returns 0 until bound - 1. */
    public fun layout(random: (Int) -> Int): Set<Char> {
        val open = HashSet<Char>()
        open += CHEST_DOORS[random(CHEST_DOORS.size)]
        val others = EDGES.keys.filter { it !in CHEST_DOORS }.toMutableList()
        // Fisher-Yates with the game's random.
        for (i in others.indices.reversed()) {
            val j = random(i + 1)
            val t = others[i]
            others[i] = others[j]
            others[j] = t
        }
        val parent = HashMap<String, String>()
        fun find(x: String): String {
            var r = x
            while (parent[r] != null && parent[r] != r) r = parent.getValue(r)
            return r
        }
        for (letter in others) {
            val roots = EDGES.getValue(letter).map(::find).toSet()
            if (roots.size > 1) {
                val top = roots.first()
                for (r in roots) if (r != top) parent[r] = top
                open += letter
            } else if (random(100) < EXTRA_OPEN_PERCENT) {
                open += letter
            }
        }
        return open
    }

    /** Rooms reachable from [start] through [open] doors. */
    public fun reachable(open: Set<Char>, start: String): Set<String> {
        val seen = hashSetOf(start)
        var grew = true
        while (grew) {
            grew = false
            for (letter in open) {
                val rooms = EDGES.getValue(letter)
                if (rooms.any { it in seen } && seen.addAll(rooms)) grew = true
            }
        }
        return seen
    }
}
