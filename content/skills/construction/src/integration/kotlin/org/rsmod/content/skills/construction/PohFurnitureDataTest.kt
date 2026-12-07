package org.rsmod.content.skills.construction

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Ryan's P0/P1 (2026-12-07): Build on 27 hotspot groups did nothing because they had no furniture
 * options. Every hotspot group in the room data must offer something to build.
 */
class PohFurnitureDataTest {
    @Test
    fun `every hotspot group has furniture options`() {
        // ConstructionData is internal to main: read its generated rows directly.
        val rows =
            checkNotNull(PohFurnitureDataTest::class.java.getResourceAsStream("poh_rooms.tsv"))
                .bufferedReader()
                .readLines()
                .map { it.trimEnd('\r').split('\t') }
        val options = rows.filter { it[0] == "option" }.map { it[1] to it[2] }.toSet()
        val groups = rows.filter { it[0] == "spot" }.map { it[1] to it[3] }.distinct()
        val missing = groups.filter { it !in options }
        assertTrue(missing.isEmpty()) { "hotspot groups with nothing to build: $missing" }
    }
}
