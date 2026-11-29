package org.rsmod.content.other.teleportjewellery

import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.map.CoordGrid

/**
 * jewellery.tsv (tab-separated, `#` comments), from the OSRS Wiki + the rev 243 obj syms:
 * - `ITEM family obj_sym charges next_obj_sym display_name`: next is `CRUMBLE` (it disappears)
 *   or `-` (unlimited, charges -1).
 * - `DEST family menu_index label x z level max_wilderness notes`
 * - `SLAYER_MASTER name x z level location`
 *
 * Refs are resolved eagerly here (a `find()` inside a lazy never resolves).
 */
internal object JewelleryData : ObjReferences() {
    /** Families whose charges the game calls "uses" (declared first: object init order). */
    private val USES = setOf("games_necklace", "ring_of_dueling", "digsite_pendant", "necklace_of_passage")

    private val rows: List<List<String>> =
        checkNotNull(JewelleryData::class.java.getResourceAsStream("jewellery.tsv")) {
                "jewellery.tsv missing"
            }
            .bufferedReader()
            .useLines { lines ->
                lines
                    .map { it.trimEnd('\r') }
                    .filter { it.isNotBlank() && !it.startsWith("#") }
                    .map { it.split('\t') }
                    .toList()
            }

    val items: List<JewelleryItem> =
        rows
            .filter { it[0] == "ITEM" }
            .map { r ->
                val family = r[1]
                val name = r.getOrElse(5) { r[2] }
                val base = name.substringBefore('(').trim()
                JewelleryItem(
                    sym = r[2],
                    family = family,
                    obj = find(r[2]),
                    charges = r[3].trim().toInt(),
                    nextObj = r[4].trim().takeUnless { it == "CRUMBLE" || it == "-" }?.let { find(it) },
                    nextSym = r[4].trim().takeUnless { it == "CRUMBLE" || it == "-" },
                    name = name,
                    unit = if (family in USES) "use" else "charge",
                    base = base,
                )
            }

    val families: Map<String, JewelleryFamily> =
        rows
            .filter { it[0] == "DEST" }
            .groupBy { it[1] }
            .mapValues { (family, dests) ->
                JewelleryFamily(
                    family,
                    dests
                        .sortedBy { it[2].trim().toInt() }
                        .map { r ->
                            JewelleryDest(
                                label = r[3].trim(),
                                coords = CoordGrid(r[4].trim().toInt(), r[5].trim().toInt(), r[6].trim().toInt()),
                                maxWilderness = r[7].trim().toIntOrNull() ?: DEFAULT_WILDERNESS,
                            )
                        },
                )
            }

    val masters: List<JewelleryDest> =
        rows
            .filter { it[0] == "SLAYER_MASTER" }
            .map { r ->
                JewelleryDest(
                    label = r[1].trim(),
                    coords = CoordGrid(r[2].trim().toInt(), r[3].trim().toInt(), r[4].trim().toInt()),
                    maxWilderness = SLAYER_WILDERNESS,
                )
            }

    init {
        val bySym = items.associateBy { it.sym }
        for (item in items) {
            item.next = item.nextSym?.let { bySym[it] }
        }
    }

    private const val DEFAULT_WILDERNESS = 20
    private const val SLAYER_WILDERNESS = 20
}
