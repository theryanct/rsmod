package org.rsmod.content.other.pets

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * pets.tsv boss rows with per-boss rates: Pet chaos elemental drops from the Chaos Elemental at
 * 1/300 and from the Chaos Fanatic at 1/1000 (Wiki), one pet (one saved index) for both. A unit
 * test (src/test): PetData is internal, which the integration source set can't see.
 */
class BossPetRatesTest {
    @Test
    fun `pet chaos elemental rolls at each boss's own rate`() {
        val pets = PetData.pets.filter { it.key == "pet_chaos_elemental" }
        assertEquals(1, pets.size) { "one pets.tsv row (the saved index), not one per boss" }
        val pet = pets.single()
        assertEquals(300, pet.rate)
        assertEquals(listOf("chaoselemental", "chaos_fanatic"), pet.bosses)
        assertEquals(mapOf("chaos_fanatic" to 1000), pet.bossRates)
    }

    @Test
    fun `every boss name parses without a rate suffix`() {
        val bad = PetData.pets.flatMap { it.bosses }.filter { ':' in it }
        assertEquals(emptyList<String>(), bad)
    }
}
