package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import java.io.File
import org.rsmod.content.bosses.spec.BossSpecFiles
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.Bosses

/**
 * Every loaded boss spec (BossSpecFiles.all) has its [Bosses.all] entry: same index, and every
 * form of the spec's npc among the entry's npcs. Without one the toolkit never registers the boss
 * (no KC, drop multiplier, auto-prayer or hit hooks), which the Wilderness bosses shipped without
 * at first (world 2026-12-07). Draft tomls not in BossSpecFiles.all are not loaded, so not checked.
 */
class BossRegistryTest {
    @Test
    fun `every spec boss is in Bosses_all`() {
        val byIndex = Bosses.all.associateBy { it.index }
        val problems = ArrayList<String>()
        for (spec in BossSpecLoader.loadAll()) {
            val def = byIndex[spec.index]
            if (def == null) {
                problems += "${spec.key} (index ${spec.index}): no Bosses.all entry"
                continue
            }
            val missing = (listOf(spec.npc.main) + spec.npc.variants).filter { it !in def.npcs }
            if (missing.isNotEmpty()) problems += "${spec.key}: Bosses.all[${spec.index}] (${def.display}) lacks npcs $missing"
        }
        // A quest's own boss must not be there: the toolkit would give it tips, auto-prayer and a kill count.
        // Nor may the engine know its npcs: their effects would come twice.
        val engines = BossSpecLoader.loadAll().flatMap { listOf(it.npc.main) + it.npc.variants }
        val quests = BossSpecLoader.loadQuestBosses().flatMap { listOf(it.npc.main) + it.npc.variants }
        val twice = (engines.distinct() + quests).groupBy { it }.filterValues { it.size > 1 }.keys
        if (twice.isNotEmpty()) problems += "npcs of a quest_boss and of another spec: $twice"
        for (spec in BossSpecLoader.loadQuestBosses()) {
            for (npc in listOf(spec.npc.main) + spec.npc.variants) {
                if (Bosses.all.any { npc in it.npcs }) problems += "${spec.key}: a quest_boss in Bosses.all ($npc)"
            }
        }
        val indexes = Bosses.all.groupBy { it.index }.filterValues { it.size > 1 }.keys
        if (indexes.isNotEmpty()) problems += "duplicate Bosses.all indexes $indexes"
        check(problems.isEmpty()) { problems.joinToString("; ") }
    }

    /**
     * Every built spec file (the .toml files in content/bosses/specs but schema.toml and "# DRAFT" files) is
     * listed in BossSpecFiles.all, or in BossSpecFiles.quest if and only if it is a quest_boss: Skotizo shipped (b189) with its toml but not the list entry, so
     * his arena and altar entry never loaded live (world 2026-12-08).
     */
    @Test
    fun `every built spec file is in BossSpecFiles_all`() {
        val dir = File("content/bosses/specs")
        check(dir.isDirectory) { "specs dir not found from ${File(".").absolutePath}" }
        val built =
            dir.listFiles { f -> f.name.endsWith(".toml") && f.name != "schema.toml" }.orEmpty()
                .filterNot { it.useLines { lines -> lines.firstOrNull().orEmpty().startsWith("# DRAFT") } }
                .map { it.name.removeSuffix(".toml") }
        val missing = built.filter { it !in BossSpecFiles.all && it !in BossSpecFiles.quest }.sorted()
        check(missing.isEmpty()) { "spec files not in BossSpecFiles.all or .quest (never loaded): $missing" }
        val misplaced = (BossSpecLoader.loadAll().filter { it.questBoss } + BossSpecLoader.loadQuestBosses().filter { !it.questBoss }).map { it.key }
        check(misplaced.isEmpty()) { "quest_boss specs belong in BossSpecFiles.quest, the others in .all: $misplaced" }
    }
}
