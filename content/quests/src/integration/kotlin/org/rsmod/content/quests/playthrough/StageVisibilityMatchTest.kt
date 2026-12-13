package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The stage-visibility spawn match (#299 review round 1 #8): Quest Helper's own npc check, by id, so
 * no name-token false greens (Watchtower 4: ogre_guard2 stood in for QH's ogre_guard3). No game needed.
 */
class StageVisibilityMatchTest {
    private val ids: Map<String, Int> by lazy {
        File(repoRoot(), ".data/symbols/npc.sym").readLines()
            .map { it.split('\t') }.filter { it.size >= 2 }.associate { it[1].lowercase() to it[0].toInt() }
    }

    private fun id(name: String): Int = ids.getValue(name)

    private fun match(base: String, shown: String, vararg targets: String): Boolean =
        qhNpcMatch(id(base), id(shown), targets.map(::id).toSet())

    @Test
    fun `must-fail - a sibling form with the same name tokens (ogre_guard2 for ogre_guard3)`() {
        assertFalse(match("ogre_guard2", "ogre_guard2", "ogre_guard3"))
    }

    @Test
    fun `must-fail - a guard is not a guardian (substring)`() {
        assertFalse(match("city_guard", "city_guard", "wyvern_cave_guardian"))
        assertFalse(match("wyvern_cave_guardian", "wyvern_cave_guardian", "city_guard"))
    }

    @Test
    fun `must-fail - a renamed sym is a different npc (shade_level1 for shadeshadow_level1)`() {
        assertFalse(match("shade_level1", "shade_level1", "shadeshadow_level1"))
    }

    @Test
    fun `must-fail - a step naming no npc matches nothing`() {
        assertFalse(qhNpcMatch(id("city_guard"), id("city_guard"), emptySet()))
    }

    @Test
    fun `must-fail - a target name with no npc type drops out and matches nothing`() {
        // qhTargetIds drops an unresolved name; all-unresolved is the empty set above. Here: the only
        // id left is someone else's.
        assertFalse(qhNpcMatch(id("city_guard"), id("city_guard"), setOf(id("ogre_guard3"))))
    }

    @Test
    fun `pass - the npc itself`() {
        assertTrue(match("ogre_guard3", "ogre_guard3", "ogre_guard3"))
    }

    @Test
    fun `pass - the shown multinpc form is QH's id (QH getId)`() {
        assertTrue(match("ibanmonk", "ibanmonk_vis", "ibanmonk_vis"))
    }

    @Test
    fun `pass - the base type is QH's id (QH getComposition getId)`() {
        assertTrue(match("ibanmonk_vis", "ibanmonk", "ibanmonk_vis"))
    }

    @Test
    fun `pass - one of several QH ids (alternate npcs)`() {
        assertTrue(match("ogre_guard3", "ogre_guard3", "city_guard", "ogre_guard3"))
    }

    @Test
    fun `every Quest Helper npc-step target resolves to one of our npc syms`() {
        // The id match relies on QH's gameval names being our syms; an unresolved name could never match.
        val missing =
            File(repoRoot(), "tools/quest-check/qh_steps.tsv").readLines()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { it.split('\t') }
                .filter { it.size >= 7 && it[3] == "NpcStep" && it[1].toIntOrNull() != null }
                .flatMap { r -> r[4].split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() } }
                .filter { it !in ids }
                .distinct()
        assertEquals(emptyList<String>(), missing)
    }

    private fun repoRoot(): File =
        generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, "content/quests").isDirectory }
}
