package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader

/**
 * Static checks on every boss spec: it matches schema.toml (unknown keys/enums fail), every cache
 * name it uses resolves (npcs, seqs), boss indexes are unique, and a typo is rejected. Wiki drift is
 * checked by tools/bosses/wiki_boss_spec.py --check --offline in batch-boot.
 */
class BossSpecLoadTest {
    @Test
    fun GameTestState.`every spec loads and its cache names resolve`() = runGameTest {
        val specs = BossSpecLoader.loadAll()
        val npcs = cacheTypes.npcs.values.mapNotNull { it.internalName }.toSet()
        val seqs = cacheTypes.seqs.values.mapNotNull { it.internalName }.toSet()
        val missing = ArrayList<String>()
        for (spec in specs) {
            for (n in listOf(spec.npc.main) + spec.npc.variants) {
                if (n !in npcs) missing += "${spec.key}: npc $n"
            }
            val anims =
                spec.attacks.mapNotNull { it.anim } +
                    spec.specials.flatMap {
                        listOfNotNull(
                            it.telegraphAnim,
                            it.params["out_anim"] as? String,
                            it.params["in_anim"] as? String,
                        )
                    }
            for (a in anims) if (a !in seqs) missing += "${spec.key}: seq $a"
        }
        check(missing.isEmpty()) { "unresolved cache names: $missing" }
        // Combat runs off the cache npc type: Normal (exact Wiki) must equal it, or the fight
        // differs from the spec. A mismatch is a source decision for the manager, not an override.
        val mismatched = ArrayList<String>()
        for (spec in specs) {
            val type = cacheTypes.npcs.values.first { it.internalName == spec.npc.main }
            val cache =
                mapOf(
                    "hitpoints" to type.hitpoints,
                    "attack" to type.attack,
                    "strength" to type.strength,
                    "defence" to type.defence,
                    "ranged" to type.ranged,
                    "magic" to type.magic,
                )
            for ((k, v) in cache) {
                val wiki = (spec.normal[k] as? Number)?.toInt() ?: continue
                if (wiki != v && "${spec.key}.$k" !in WIKI_CACHE_DIFFS) {
                    mismatched += "${spec.key}.$k wiki=$wiki cache=$v"
                }
            }
            if (spec.npc.size != type.size) mismatched += "${spec.key}.size wiki=${spec.npc.size} cache=${type.size}"
        }
        check(mismatched.isEmpty()) { "spec vs cache npc: $mismatched" }
        val dupes = specs.groupBy { it.index }.filterValues { it.size > 1 }.keys
        check(dupes.isEmpty()) { "duplicate boss index: $dupes" }
    }

    @Test
    fun `a typo in a spec fails`() {
        val bad =
            """
            key = "x"
            index = 99
            display = "X"
            kc_key = "x"
            wiki_page = "X"
            [arena]
            reset = ["on_deth"]
            [npc]
            main = "x"
            sizee = 3
            """
                .trimIndent()
        val error = runCatching { BossSpecLoader.parseText("typo", bad) }.exceptionOrNull()
        check(error is BossSpecException) { "a typo spec loaded: $error" }
        check("on_deth" in error.message!! && "sizee" in error.message!!) { error.message!! }
    }

    private companion object {
        /**
         * Known Wiki-vs-cache differences: the spec keeps the Wiki value (the drift gate checks it
         * against the Wiki snapshot). The Wiki infoboxes give 255; the cache npc has 254.
         */
        val WIKI_CACHE_DIFFS = setOf("dagannoth_prime.magic", "dagannoth_supreme.ranged")
    }
}
