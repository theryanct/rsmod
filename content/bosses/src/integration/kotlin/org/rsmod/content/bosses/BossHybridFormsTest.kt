package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.rsmod.content.bosses.spec.BossSpecLoader

/**
 * Every form of a loaded spec boss that attacks from range has an attack range. The range lives on
 * the npc type (npc_hybrid.tsv or npc_attacks.tsv), and combat reads the VISIBLE form, so a
 * transmogged form without its own row only has melee range. The risen Kraken never attacked
 * because of this (CI 48183868769). The rule: if the spec has a ranged or magic attack, or any of
 * its forms has a row, then every form needs one, unless [MELEE_ONLY] lists it with the reason.
 */
class BossHybridFormsTest {
    @Test
    fun `every ranged boss form has an attack range`() {
        val ranged = rows("npc_hybrid.tsv", "hybrid") + rows("npc_attacks.tsv", "attack")
        val problems = ArrayList<String>()
        for (spec in BossSpecLoader.loadAll()) {
            val forms = listOf(spec.npc.main) + spec.npc.variants
            val farStyles = spec.attacks.any { it.style == "magic" || it.style == "ranged" }
            if (!farStyles && forms.none { it in ranged }) continue
            val missing = forms.filter { it !in ranged && it !in MELEE_ONLY }
            if (missing.isNotEmpty()) problems += "${spec.key}: no npc_hybrid/npc_attacks row for $missing"
        }
        check(problems.isEmpty()) { problems.joinToString("; ") }
    }

    private fun rows(file: String, kind: String): Set<String> {
        val input =
            checkNotNull(javaClass.getResourceAsStream("/org/rsmod/api/combat/$file")) { "$file not found" }
        return input.bufferedReader().use { it.readLines() }
            .map { it.split('\t') }
            .filter { it.size > 1 && it[0] == kind }
            .map { it[1] }
            .toSet()
    }

    private companion object {
        /** Forms that never attack from range, with the reason. */
        val MELEE_ONLY: Map<String, String> =
            mapOf(
                "gargboss_dusk_phase1_defensive" to "Dusk melees only in phases 1-3 (Wiki Strategies)",
                "gargboss_dusk_phase2_attacking" to "Dusk melees only in phases 1-3 (Wiki Strategies)",
                "gargboss_dusk_phase3_defensive" to "Dusk melees only in phases 1-3 (Wiki Strategies)",
                // GWD generals: their ranged/magic room attacks are chosen only from melee reach
                // (GodWarsGenerals.choose); Kree'arra, who fights from range, has his row.
                "godwars_bandos_avatar" to "room attack only from melee reach",
                "godwars_saradomin_avatar" to "room attack only from melee reach",
                "godwars_zamorak_avatar" to "room attack only from melee reach",
                // Live gap (world 12-08, reported to the manager): the spec lists his magic, but
                // Skotizo.kt has no chooser, so he only melees. Remove this line when it's built.
                "cata_boss" to "magic from range not built yet (BACKLOG)",
            )
    }
}
