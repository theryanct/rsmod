package org.rsmod.api.combat

import org.junit.jupiter.api.Test

/** Every row of the OSRS Wiki table "Dragonfire/Vorkath", for all three of his dragonfires. */
class VorkathDragonfireTest {
    private data class Row(
        val shield: Boolean = false,
        val wyvern: Boolean = false,
        val prayer: Boolean = false,
        val antifire: Dragonfire.Antifire = Dragonfire.Antifire.None,
        val burnt: Int,
        val resisted: Int = burnt,
    )

    private val regular = Dragonfire.Antifire.Regular
    private val superior = Dragonfire.Antifire.Super

    private val wiki =
        listOf(
            Row(burnt = 80, resisted = 50),
            Row(antifire = regular, burnt = 70, resisted = 40),
            Row(antifire = superior, burnt = 60, resisted = 30),
            Row(prayer = true, burnt = 30),
            Row(wyvern = true, burnt = 25),
            Row(shield = true, burnt = 20),
            Row(wyvern = true, prayer = true, burnt = 25),
            Row(shield = true, prayer = true, burnt = 20),
            Row(prayer = true, antifire = regular, burnt = 20),
            Row(wyvern = true, antifire = regular, burnt = 15),
            Row(wyvern = true, prayer = true, antifire = regular, burnt = 15),
            Row(shield = true, antifire = regular, burnt = 10),
            Row(shield = true, prayer = true, antifire = regular, burnt = 10),
            Row(prayer = true, antifire = superior, burnt = 10),
            Row(wyvern = true, antifire = superior, burnt = 5),
            Row(wyvern = true, prayer = true, antifire = superior, burnt = 5),
            Row(shield = true, antifire = superior, burnt = 0),
            Row(shield = true, prayer = true, antifire = superior, burnt = 0),
        )

    @Test
    fun `Vorkath breath max hits match the Wiki table`() {
        val wrong = ArrayList<String>()
        for (r in wiki) {
            for (breath in VorkathBreath.entries) {
                for (resisted in listOf(false, true)) {
                    val max = breath.maxHit(r.shield, r.wyvern, r.prayer, r.antifire, resisted)
                    val want = if (resisted) r.resisted else r.burnt
                    if (max != want) wrong += "$breath resisted=$resisted $r: $max (Wiki $want)"
                }
            }
        }
        check(wrong.isEmpty()) { wrong.joinToString("\n") }
    }
}
