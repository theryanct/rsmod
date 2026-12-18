package org.rsmod.api.combat

import org.junit.jupiter.api.Test

/** Every row of the OSRS Wiki table "Dragonfire/Vorkath", for all three of his dragonfires. */
class VorkathDragonfireTest {
    private data class Row(
        val shield: Boolean = false,
        val wyvern: Boolean = false,
        val prayer: Boolean = false,
        val regular: Boolean = false,
        val superior: Boolean = false,
        val burnt: Int,
        val resisted: Int = burnt,
    )

    private val wiki =
        listOf(
            Row(burnt = 80, resisted = 50),
            Row(regular = true, burnt = 70, resisted = 40),
            Row(superior = true, burnt = 60, resisted = 30),
            Row(prayer = true, burnt = 30),
            Row(wyvern = true, burnt = 25),
            Row(shield = true, burnt = 20),
            Row(wyvern = true, prayer = true, burnt = 25),
            Row(shield = true, prayer = true, burnt = 20),
            Row(prayer = true, regular = true, burnt = 20),
            Row(wyvern = true, regular = true, burnt = 15),
            Row(wyvern = true, prayer = true, regular = true, burnt = 15),
            Row(shield = true, regular = true, burnt = 10),
            Row(shield = true, prayer = true, regular = true, burnt = 10),
            Row(prayer = true, superior = true, burnt = 10),
            Row(wyvern = true, superior = true, burnt = 5),
            Row(wyvern = true, prayer = true, superior = true, burnt = 5),
            Row(shield = true, superior = true, burnt = 0),
            Row(shield = true, prayer = true, superior = true, burnt = 0),
        )

    @Test
    fun `Vorkath breath max hits match the Wiki table`() {
        val wrong = ArrayList<String>()
        for (r in wiki) {
            for (breath in VorkathBreath.entries) {
                for (resisted in listOf(false, true)) {
                    val max = breath.maxHit(r.shield, r.wyvern, r.prayer, r.regular, r.superior, resisted)
                    val want = if (resisted) r.resisted else r.burnt
                    if (max != want) wrong += "$breath resisted=$resisted $r: $max (Wiki $want)"
                }
            }
        }
        check(wrong.isEmpty()) { wrong.joinToString("\n") }
    }
}
