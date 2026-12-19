package org.rsmod.content.quests.framework

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.opentest4j.AssertionFailedError

private const val TABLE = "tools/quest-check/qh_steps.tsv"

/**
 * Each saved progress number in [ours] means the step Quest Helper has the player do next at that
 * value, by its name in tools/quest-check/qh_steps.tsv (generated from its source; [quest] is the
 * first column). No game world.
 */
internal fun pinned(quest: String, vararg ours: Pair<Int, String>) {
    val steps = questHelperSteps(quest)
    for ((value, step) in ours) {
        val there = steps[value].orEmpty()
        assertTrue(step in there, "$quest at $value: we send the player to $step, Quest Helper to $there")
    }
    val values = ours.map { it.first }
    assertEquals(values.distinct().sorted(), values, "$quest only goes up")
}

/** [pinned] fails for each of these numbers we used to save: proof that it would have caught them. */
internal fun caught(quest: String, vararg old: Pair<Int, String>) {
    for (number in old) {
        assertThrows(AssertionFailedError::class.java, { pinned(quest, number) }, "$quest $number")
    }
}

private fun questHelperSteps(quest: String): Map<Int, Set<String>> {
    val start = File(System.getProperty("user.dir")).absoluteFile
    val table =
        generateSequence(start) { it.parentFile }.map { File(it, TABLE) }.firstOrNull { it.isFile }
            ?: error("no $TABLE above $start")
    val rows = table.readLines().map { it.split('\t') }.filter { it[0] == quest && it[1] != "-" }
    check(rows.isNotEmpty()) { "no Quest Helper steps for $quest" }
    return rows.groupBy({ it[1].toInt() }, { it[2] }).mapValues { it.value.toSet() }
}
