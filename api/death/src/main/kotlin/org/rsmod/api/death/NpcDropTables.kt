package org.rsmod.api.death

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.random.GameRandom
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType

/**
 * Npc drop tables generated from the OSRS Wiki (`tools/drop-tables/wiki_drops_to_tsv.py`) into the
 * `drop_tables.tsv` resource. Each table has:
 * - **always** drops, given on every kill (e.g. bones),
 * - **alwaysref** lines: a shared table rolled exactly once on every roll of this table, whatever the main table's
 *   rolls (e.g. Amoxliatl's frozen tears, "one roll for frozen tears" beside her two rolls),
 * - a **main** table rolled once per kill (or per the Wiki's `rolls=N`, see [rollEntries]), where
 *   each slot is an item or a shared table (gem table, rare drop table, mega-rare table) and the
 *   remaining chance is "nothing",
 * - **tertiary** drops, each rolled independently (`rolls=N` times).
 *
 * A main or tertiary line may end with a count step (the column after its rolls, which may be left empty): its count
 * is one of min, min + step, ..., max (Vorkath's shark lures, Wiki: "Only even-numbered quantities are dropped.").
 * Without the column the step is 1 and the count rolls exactly as before. A range the step doesn't divide is refused
 * at load.
 *
 * Chances are stored as fractions and converted to parts per million for rolling.
 */
@Singleton
public class NpcDropTables
@Inject
constructor(private val objTypes: ObjTypeList, private val random: GameRandom) {
    private val data: DropData by lazy { DropData.load() }

    /** Returns `true` if [npcType] has a drop table. */
    public fun hasTable(npcType: Int): Boolean = npcType in data.byNpc

    /**
     * Rolls the drop table for [npcType]. Returns `null` when the npc has no table, otherwise the
     * objs to drop as (type, count) pairs - possibly empty if the main roll landed on "nothing".
     */
    public fun roll(npcType: Int): List<Pair<UnpackedObjType, Int>>? {
        val table = data.byNpc[npcType] ?: return null
        val drops = ArrayList<Pair<UnpackedObjType, Int>>()
        for (entry in rollEntries(table)) {
            drops.addDrop(entry)
        }
        return drops
    }

    /**
     * Test seam: parses [tableLines] (drop_tables.tsv syntax) and rolls [npcType]'s table once,
     * returning the dropped obj ids in order (counts are not rolled).
     */
    public fun rollObjIds(tableLines: List<String>, npcType: Int): List<Int>? =
        rollParsed(tableLines, npcType)?.map { it.obj }

    /**
     * Test seam: as [rollObjIds], each drop as `obj:min-max` (its count range, not rolled), so lines of one obj at
     * different quantities tell apart.
     */
    public fun rollObjRanges(tableLines: List<String>, npcType: Int): List<String>? =
        rollParsed(tableLines, npcType)?.map { "${it.obj}:${it.min}-${it.max}" }

    /** Test seam: as [rollObjIds], each drop's rolled count instead of its obj id. */
    public fun rollCounts(tableLines: List<String>, npcType: Int): List<Int>? =
        rollParsed(tableLines, npcType)?.map { rollCount(it) }

    /** [tableLines]' own shared tables first, then the resource's. */
    private fun rollParsed(tableLines: List<String>, npcType: Int): List<DropEntry>? {
        val parsed = DropData.parse(tableLines)
        val table = parsed.byNpc[npcType] ?: return null
        return rollEntries(table) { key -> parsed.shared[key] ?: data.shared[key] }
    }

    /**
     * The entries one kill drops, before counts are rolled: always, the main table, tertiary.
     *
     * Per-line rolls (the Wiki's DropsLine `rolls=N`, "how many rolls per kill does this drop
     * get"): a main line with rolls N gets N chances at its rate. The main table is rolled once per
     * pass, for as many passes as its highest line rolls; on pass p a line whose rolls are below p
     * still holds its share of the roll but gives nothing there. So every line gets exactly its own
     * number of chances, one main drop per pass at most. (Inferred: the Wiki lists rolls per line and
     * does not say how lines with different rolls share a roll.) A table-level `rolls N` is the
     * default for lines without their own. Tertiary lines roll their own rolls independently.
     */
    internal fun rollEntries(
        table: DropTable,
        shared: (String) -> List<MainSlot>? = { data.shared[it] },
    ): List<DropEntry> {
        val picked = ArrayList<DropEntry>()
        picked.addAll(table.always)
        // Once per roll of this table: outside the main table's passes, so its rolls don't repeat these.
        for (key in table.alwaysShared) {
            rollMain(shared(key).orEmpty(), picked, depth = 1, shared = shared)
        }
        val passes = table.main.maxOfOrNull { it.rolls ?: table.rolls } ?: table.rolls
        for (pass in 1..passes) {
            rollMain(table.main, picked, depth = 0, pass = pass, tableRolls = table.rolls, shared = shared)
        }
        for (slot in table.tertiary) {
            repeat(slot.rolls) {
                if (random.of(PPM) < slot.ppm) {
                    picked.add(slot.entry)
                }
            }
        }
        return picked
    }

    private fun rollMain(
        slots: List<MainSlot>,
        drops: MutableList<DropEntry>,
        depth: Int,
        pass: Int = 1,
        tableRolls: Int = 1,
        shared: (String) -> List<MainSlot>? = { data.shared[it] },
    ) {
        if (slots.isEmpty() || depth > MAX_SHARED_DEPTH) {
            return
        }
        val roll = random.of(PPM)
        var cumulative = 0
        for (slot in slots) {
            cumulative += slot.ppm
            if (roll >= cumulative) {
                continue
            }
            // This line has used up its rolls: its share of this pass is "nothing".
            if (depth == 0 && pass > (slot.rolls ?: tableRolls)) {
                return
            }
            val entry = slot.entry
            if (entry != null) {
                drops.add(entry)
            } else {
                val key = slot.shared ?: return
                val table = shared(key) ?: return
                rollMain(table, drops, depth + 1, shared = shared)
            }
            return
        }
    }

    private fun MutableList<Pair<UnpackedObjType, Int>>.addDrop(entry: DropEntry) {
        val base = objTypes[entry.obj] ?: return
        val type = if (entry.noted) objTypes.cert(base) else base
        val count = rollCount(entry)
        if (count > 0) {
            add(type to count)
        }
    }

    /** [entry]'s count: min to max, in steps of its [DropEntry.step] (1: any count, the same roll as before steps). */
    private fun rollCount(entry: DropEntry): Int =
        when {
            entry.max <= entry.min -> entry.min
            entry.step == 1 -> random.of(entry.min, entry.max)
            else -> entry.min + entry.step * random.of((entry.max - entry.min) / entry.step + 1)
        }

    internal class DropEntry(val obj: Int, val min: Int, val max: Int, val noted: Boolean, val step: Int = 1)

    /**
     * A main-table slot: either an [entry] or a reference to a [shared] table. [rolls] is the line's
     * own Wiki `rolls=N` (null: the table's `rolls`).
     */
    internal class MainSlot(
        val ppm: Int,
        val entry: DropEntry?,
        val shared: String?,
        val rolls: Int? = null,
    )

    /** A tertiary line, rolled [rolls] times independently (the Wiki's `rolls=N`, default 1). */
    internal class TertiarySlot(val ppm: Int, val entry: DropEntry, val rolls: Int = 1)

    internal class DropTable(
        val always: List<DropEntry>,
        val main: List<MainSlot>,
        val tertiary: List<TertiarySlot>,
        /** The Wiki's `rolls=N`: the main table is rolled this many times per kill (always/tertiary once). */
        val rolls: Int = 1,
        /** `alwaysref` lines: shared tables rolled once on every roll of this table. */
        val alwaysShared: List<String> = emptyList(),
    )

    internal class DropData(val byNpc: Map<Int, DropTable>, val shared: Map<String, List<MainSlot>>) {
        companion object {
            fun load(): DropData {
                val input =
                    NpcDropTables::class.java.getResourceAsStream(RESOURCE)
                        ?: error("Drop table resource not found: $RESOURCE")
                val lines = input.bufferedReader().use { it.readLines() }
                return parse(lines)
            }

            fun parse(lines: List<String>): DropData {
                val byNpc = HashMap<Int, DropTable>()
                val shared = HashMap<String, List<MainSlot>>()

                var npcs: List<Int>? = null
                var sharedKey: String? = null
                var always = ArrayList<DropEntry>()
                var main = ArrayList<MainSlot>()
                var tertiary = ArrayList<TertiarySlot>()
                var rolls = 1
                var alwaysShared = ArrayList<String>()

                fun flush() {
                    val table = DropTable(always, main, tertiary, rolls, alwaysShared)
                    npcs?.forEach { byNpc[it] = table }
                    sharedKey?.let { shared[it] = main }
                    npcs = null
                    sharedKey = null
                    always = ArrayList()
                    main = ArrayList()
                    tertiary = ArrayList()
                    rolls = 1
                    alwaysShared = ArrayList()
                }

                for (raw in lines) {
                    val line = raw.substringBefore('#').trim()
                    if (line.isEmpty()) {
                        continue
                    }
                    val parts = line.split('\t').map(String::trim)
                    when (parts[0]) {
                        "table" -> {
                            flush()
                            npcs = parts[1].split(',').map(String::toInt)
                        }
                        "shared" -> {
                            flush()
                            sharedKey = parts[1]
                        }
                        "rolls" -> rolls = parts[1].toInt()
                        "always" -> always.add(entry(parts, stepIndex = null))
                        "alwaysref" -> {
                            require(npcs != null) { "alwaysref outside a table: $raw" }
                            alwaysShared.add(parts[1])
                        }
                        "main" -> {
                            val chance = ppm(parts[5], parts[6])
                            main.add(MainSlot(chance, entry(parts, stepIndex = 8), null, lineRolls(parts, 7)))
                        }
                        "tertiary" -> {
                            val chance = ppm(parts[5], parts[6])
                            val n = lineRolls(parts, 7) ?: 1
                            tertiary.add(TertiarySlot(chance, entry(parts, stepIndex = 8), n))
                        }
                        "sharedref" -> {
                            val chance = ppm(parts[2], parts[3])
                            main.add(MainSlot(chance, null, parts[1], lineRolls(parts, 4)))
                        }
                        else -> error("Unknown drop table line: $raw")
                    }
                }
                flush()
                for (table in byNpc.values) {
                    for (key in table.alwaysShared) {
                        require(!shared[key].isNullOrEmpty()) { "alwaysref to an unknown or empty shared table: $key" }
                    }
                }
                return DropData(byNpc, shared)
            }

            /** [stepIndex]: the line's optional count-step column (null: the line kind has none). */
            private fun entry(parts: List<String>, stepIndex: Int?): DropEntry {
                val min = parts[2].toInt()
                val max = parts[3].toInt()
                val step = stepIndex?.let { parts.getOrNull(it) }?.takeIf { it.isNotEmpty() }?.toInt() ?: 1
                require(step >= 1) { "Drop line step must be at least 1: $parts" }
                require((max - min) % step == 0) { "Drop line range $min-$max doesn't fit its step $step: $parts" }
                return DropEntry(obj = parts[1].toInt(), min = min, max = max, noted = parts[4] == "1", step = step)
            }

            /** The optional per-line rolls column at [index] (absent: null). */
            private fun lineRolls(parts: List<String>, index: Int): Int? =
                parts.getOrNull(index)?.takeIf { it.isNotEmpty() }?.toInt()?.also {
                    require(it >= 1) { "Drop line rolls must be at least 1: $parts" }
                }

            private fun ppm(numerator: String, denominator: String): Int =
                (numerator.toLong() * PPM / denominator.toLong()).toInt()
        }
    }

    private companion object {
        const val RESOURCE = "drop_tables.tsv"
        const val PPM = 1_000_000
        const val MAX_SHARED_DEPTH = 3
    }
}
