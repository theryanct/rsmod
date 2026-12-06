package org.rsmod.content.bosses

import java.util.Random
import org.junit.jupiter.api.Test
import org.rsmod.content.bosses.barrows.BarrowsDoors
import org.rsmod.content.bosses.barrows.PUZZLES

/** Barrows tunnels: the door layout always leads to the chest; the puzzle data follows its rule. */
class BarrowsTunnelTest {
    @Test
    fun `every layout opens one chest door and reaches the chest from every ladder room`() {
        repeat(500) { seed ->
            val rng = Random(seed.toLong())
            val open = BarrowsDoors.layout { rng.nextInt(it) }
            val chestDoors = open.filter { it in BarrowsDoors.CHEST_DOORS }
            check(chestDoors.size == 1) { "seed $seed: chest doors open $chestDoors" }
            for (corner in listOf("NW", "NE", "SW", "SE")) {
                val reach = BarrowsDoors.reachable(open, corner)
                check("C" in reach) { "seed $seed: no way from $corner to the chest (open $open)" }
            }
        }
    }

    @Test
    fun `each puzzle's answer is the first sequence model minus 3`() {
        for (p in PUZZLES) check(p.sequence[0] - 3 in p.answers) { "puzzle ${p.sequence}: no answer in ${p.answers}" }
    }
}
