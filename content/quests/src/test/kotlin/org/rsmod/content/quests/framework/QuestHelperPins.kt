package org.rsmod.content.quests.framework

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue

/**
 * Our progress numbers against Quest Helper's steps: at each number, the one step our code makes the player do next.
 * The steps come from tools/quest-check/qh_steps.tsv, generated from Quest Helper's source; [group] is its first column.
 * tools/quest-check/progress_tests.py says which quests need this.
 */
internal fun pinned(group: String, vararg ours: Pair<Int, String>) {
    val steps = checkNotNull(QUEST_HELPER[group]) { "no Quest Helper steps for $group" }
    for ((value, step) in ours) {
        val there = steps[value].orEmpty()
        assertTrue(step in there, "$group at $value: we send the player to $step, Quest Helper to $there")
    }
    val values = ours.map { it.first }
    assertEquals(values.distinct().sorted(), values, "$group only goes up")
}

private const val TABLE = "tools/quest-check/qh_steps.tsv"

/** Group -> number -> the names of Quest Helper's steps at that number. */
private val QUEST_HELPER: Map<String, Map<Int, Set<String>>> by lazy {
    val start = File(System.getProperty("user.dir")).absoluteFile
    val table =
        generateSequence(start) { it.parentFile }.map { File(it, TABLE) }.firstOrNull { it.isFile }
            ?: error("no $TABLE above $start")
    table
        .readLines()
        .filterNot { it.startsWith("#") }
        .map { it.split('\t') }
        .filter { it.size > 2 && it[1].toIntOrNull() != null }
        .groupBy { it[0] }
        .mapValues { (_, rows) -> rows.groupBy({ it[1].toInt() }, { it[2] }).mapValues { it.value.toSet() } }
}
