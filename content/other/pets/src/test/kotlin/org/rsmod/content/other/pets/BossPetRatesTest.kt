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

    /**
     * A boss pet drops only through pets.tsv (rolled with dupe protection, SCHEMA.md [drops]); a drop_tables.tsv row
     * for it would roll it a second time, without the protection (Scurrius's Scurry did, W2 review 12-22).
     */
    @Test
    fun `no pet is also a drop table row`() {
        val rows =
            checkNotNull(javaClass.classLoader.getResourceAsStream(DROP_TABLES)) { "$DROP_TABLES not found" }
                .bufferedReader()
                .use { it.readLines() }
        val items = PetData.pets.map { it.item }.toSet()
        val bad = rows.filter { line -> line.substringAfter("# ", "").trim().substringBefore(' ') in items }
        assertEquals(emptyList<String>(), bad)
    }

    @Test
    fun `scurry drops from scurrius at the wiki's 1 in 3000`() {
        val pet = PetData.pets.single { it.key == "scurry" }
        assertEquals("scurriuspet", pet.item)
        assertEquals(3000, pet.rate)
        assertEquals(listOf("rat_boss_instance", "rat_boss_normal"), pet.bosses)
    }

    /** One row a pet: a second row (Corp's pet_dark_core, added again by hand 12-23) would roll it twice a kill. */
    @Test
    fun `no pet is listed twice`() {
        val twice = PetData.pets.groupBy { it.key }.filterValues { it.size > 1 }.keys
        assertEquals(emptySet<String>(), twice)
    }

    @Test
    fun `every boss name parses without a rate suffix`() {
        val bad = PetData.pets.flatMap { it.bosses }.filter { ':' in it }
        assertEquals(emptyList<String>(), bad)
    }

    private companion object {
        const val DROP_TABLES = "org/rsmod/api/death/drop_tables.tsv"
    }
}
