package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.rsmod.api.death.ClueDrops
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.Bosses

/**
 * Every [Bosses.all] boss drops clue scrolls (a row in api/death clue_drops.tsv for its main npc),
 * except [NO_WIKI_CLUE]: bosses whose Wiki drop table has no clue (the Barrows brothers' clues come
 * from the chest). The first clue_drops.tsv run predated most boss tables, so Obor, Bryophyta,
 * Brutus, the Dagannoth Kings, Sarachnis, KBD, the Mole and KQ shipped without clues (fixed
 * 2026-12-07). A new boss needs its clue row (or an entry here with the reason).
 */
class BossClueDropsTest {
    @Test
    fun GameTestState.`every boss has its clue drop rows`() = runBasicGameTest {
        val withClue = HashSet<Int>()
        val stream = checkNotNull(ClueDrops::class.java.getResourceAsStream("clue_drops.tsv"))
        stream.bufferedReader().useLines { lines ->
            for (raw in lines) {
                val parts = raw.substringBefore('#').trim().split('\t')
                if (parts.size < 3 || parts[0] != "clue") continue
                parts[2].split(',').forEach { withClue += it.trim().toInt() }
            }
        }
        val byName = cacheTypes.npcs.values.associateBy { it.internalName }
        val missing = ArrayList<String>()
        for (boss in Bosses.all) {
            if (boss.display in NO_WIKI_CLUE) continue
            val main = boss.npcs.first()
            val type = checkNotNull(byName[main]) { "${boss.display}: no npc '$main'" }
            if (type.id !in withClue) missing += "${boss.display} ($main ${type.id})"
        }
        check(missing.isEmpty()) { "bosses without clue_drops.tsv rows: $missing" }
    }

    private companion object {
        val NO_WIKI_CLUE =
            setOf(
                "Ahrim the Blighted",
                "Dharok the Wretched",
                "Guthan the Infested",
                "Karil the Tainted",
                "Torag the Corrupted",
                "Verac the Defiled",
                // He never dies; his shell's Wiki drop table is the eight uncut gems, no clue.
                "Gemstone Crab",
                // Wiki "Hespori", Drops: the anima seeds, the seed table and the Tangleroot pet; no clue scroll.
                "Hespori",
                // Wiki "Crystalline Hunllef": drops "Nothing"; the elite clue (1/25) is the Gauntlet's reward chest's.
                "Crystalline Hunllef",
                // Wiki The_Mimic: his drops are a reward casket's (no DropsLineClue): he comes out of a clue's casket.
                "The Mimic",
                // Wiki "Lunar Chest": the Moons drop nothing themselves; the chest's table has no clue scroll.
                "Blue Moon",
                "Eclipse Moon",
                "Blood Moon",
                // Wiki "Galvek": the page lists no drops, no clue scroll; after the quest he is fought again only in the
                // Myths' Guild's Pool of Dreams, a safe instance whose Dream List keeps his kill count and fastest time.
                "Galvek",
            )
    }
}
