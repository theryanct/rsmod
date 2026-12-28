package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.spec.BossSpecFiles
import org.rsmod.content.bosses.spec.BossSpecLoader

/**
 * An attack that needs reach (`distance = "far"`, or a range above 1) on a boss whose npc has none never happens: without
 * `from_afar` the npc's own attack range decides how far off it attacks from, and at 1 it walks up first, where a far
 * attack is ruled out (Mutant Tarn's magic, the six-bosses review of b4524d640: 0 attacks in 300 ticks at 5 tiles).
 * The npc's range is the booted game's: the cache's, as api/combat's npc_attacks.tsv and npc_hybrid.tsv edit it. Every
 * listed spec is checked and all that fail are named at once.
 *
 * [OPEN]: live bosses' attacks known to fail, by boss and attack name, with their own item; each must still fail, so the
 * list only shrinks, and a new attack without reach on one of those bosses fails like any other.
 */
class BossReachTest {
    @Test
    fun GameTestState.`an attack that needs reach has an npc that reaches`() = runGameTest {
        val failing = ArrayList<String>()
        // (boss, attack) of every attack that needs reach it hasn't.
        val short = LinkedHashSet<Pair<String, String>>()
        for (key in BossSpecFiles.all) {
            val spec = BossSpecLoader.load(key)
            if (spec.npc.fromAfar != null) continue
            val needs = spec.attacks.filter { it.distance == "far" || it.range > 1 }
            if (needs.isEmpty()) continue
            val reach = spec.npc.fought.maxOf { name -> npcTypes.values.single { it.internalName == name }.attackRange }
            if (reach > 1) continue
            val unlisted = needs.filter { (key to it.name) !in OPEN_ATTACKS }
            short += needs.map { key to it.name }
            if (unlisted.isNotEmpty()) {
                failing += "$key (${spec.npc.main}, reach $reach): " + unlisted.joinToString { "${it.name} range ${it.range} ${it.distance ?: ""}".trim() }
            }
        }
        val fixed = OPEN_ATTACKS - short
        check(fixed.isEmpty()) { "no longer short of reach, take off OPEN: $fixed" }
        check(failing.isEmpty()) { "${failing.size} specs with an attack that needs reach on an npc without any:\n" + failing.joinToString("\n") }
    }

    private companion object {
        /** Live bosses' attacks that have no reach today, by spec key and attack name: their own item, rsmod-backlog#1626. */
        val OPEN: Map<String, List<String>> =
            mapOf(
                "skotizo" to listOf("magic"),
                "tormented_demon" to listOf("fireball", "ribs", "bomb"),
                "phantom_muspah" to
                    listOf("ranged", "magic", "shielded_ranged", "shielded_magic", "final_ranged", "final_magic"),
            )
        val OPEN_ATTACKS: Set<Pair<String, String>> = OPEN.flatMap { (key, attacks) -> attacks.map { key to it } }.toSet()
    }
}
