package org.rsmod.api.player.ui

import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences

/**
 * One option of the POH furniture build menu (interface `poh_furniture_creation`).
 *
 * @param row the option's `furniture` dbrow id: the rev 243 client draws the model (column
 *   `model_obj`) and the op name (column `name`) from it.
 * @param name the entry's title line (the furniture name).
 * @param materials material lines, already colour-tagged by the caller (one per line).
 * @param available `false` greys the entry out (the client draws its "can't build" overlay).
 */
public data class FurnitureMenuEntry(
    val row: Int,
    val name: String,
    val level: Int,
    val materials: List<String>,
    val available: Boolean,
)

/**
 * Client script 1404 (rev 243 cache): args (slot, furniture dbrow, level, unavailable 0/1, text).
 * - `slot` is 1-based: enum 1461 maps 1..31 to the row layers `poh_furniture_creation:01..31`
 *   (slot 0 has no row and the script returns without drawing anything).
 * - `text` is split at its first `|`: the left part is the orange title line, the right part the
 *   material lines under it.
 * - The row gets "Build" / "Examine" ops; "Build" runs script 1405, which resumes a pause button on
 *   `poh_furniture_creation:contents` with sub = slot (a child 1406 creates per drawn slot).
 */
internal const val FURNITURE_ENTRY_SCRIPT = 1404

/**
 * Client script 1406 (rev 243 cache): args (count, mode). Run after every [FURNITURE_ENTRY_SCRIPT]
 * call: it unhides and lays out the drawn rows (sorted by level), sizes the scroll list, creates the
 * `contents` children that "Build" resumes on, and sets the "Select a piece of furniture to build."
 * title. Mode 0 also gives the rows their number-key shortcuts (script 1631; same resume).
 */
internal const val FURNITURE_LAYOUT_SCRIPT = 1406

/** [FURNITURE_LAYOUT_SCRIPT] mode with the number-key shortcuts. */
internal const val FURNITURE_LAYOUT_KEYS = 0

/** Max entries the menu takes (enum 1461 names 31 rows; the list scrolls). */
public const val FURNITURE_MENU_MAX_ENTRIES: Int = 31

internal object FurnitureMenuRefs : InterfaceReferences() {
    val menu = find("poh_furniture_creation")
}

internal object FurnitureMenuComponents : ComponentReferences() {
    val contents = find("poh_furniture_creation:contents")
}
