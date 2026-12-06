package org.rsmod.api.combat

import org.junit.jupiter.api.Test

/** Every row of the OSRS Wiki table "Dragonfire/King Black Dragon" (fiery, special breaths). */
class KbdDragonfireTest {
    private data class Row(
        val shield: Boolean = false,
        val wyvern: Boolean = false,
        val prayer: Boolean = false,
        val antifire: Boolean = false,
        val superAntifire: Boolean = false,
        val fire: Int,
        val special: Int,
    )

    private val wiki =
        listOf(
            Row(fire = 65, special = 50),
            Row(antifire = true, fire = 50, special = 50),
            Row(superAntifire = true, fire = 0, special = 50),
            Row(prayer = true, fire = 20, special = 15),
            Row(wyvern = true, fire = 18, special = 12),
            Row(shield = true, fire = 15, special = 10),
            Row(wyvern = true, prayer = true, fire = 18, special = 12),
            Row(shield = true, prayer = true, fire = 15, special = 10),
            Row(prayer = true, antifire = true, fire = 5, special = 15),
            Row(prayer = true, superAntifire = true, fire = 0, special = 15),
            Row(wyvern = true, antifire = true, fire = 3, special = 12),
            Row(wyvern = true, superAntifire = true, fire = 0, special = 12),
            Row(shield = true, antifire = true, fire = 0, special = 10),
            Row(shield = true, superAntifire = true, fire = 0, special = 10),
            Row(wyvern = true, prayer = true, antifire = true, fire = 3, special = 12),
            Row(wyvern = true, prayer = true, superAntifire = true, fire = 0, special = 12),
            Row(shield = true, prayer = true, antifire = true, fire = 0, special = 10),
            Row(shield = true, prayer = true, superAntifire = true, fire = 0, special = 10),
        )

    @Test
    fun `KBD breath max hits match the Wiki table`() {
        val wrong = ArrayList<String>()
        for (r in wiki) {
            for (breath in KbdBreath.entries) {
                val max = breath.maxHit(r.shield, r.wyvern, r.prayer, r.antifire, r.superAntifire)
                val want = if (breath == KbdBreath.Fire) r.fire else r.special
                if (max != want) wrong += "$breath $r: $max (Wiki $want)"
            }
        }
        check(wrong.isEmpty()) { wrong.joinToString("\n") }
    }
}
