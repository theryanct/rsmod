package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.builders.inv.InvBuilder
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.inv.InvScope
import org.rsmod.game.type.inv.InvStackType
import org.rsmod.game.type.inv.InvTypeList
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Costume room storage (Construction P2a, OSRS Wiki "<furniture> space" pages): the cape rack,
 * magic wardrobe, toy box, treasure chest, costume (fancy dress) box and armour case each store the
 * items their Wiki page lists (poh_costume.tsv, tools/construction/poh_costume.py). Op 1 (Open /
 * Search) on any built tier offers Store all (every listed item in the inventory goes in) and Take
 * (a list of what that furniture holds; one at a time back to the inventory).
 *
 * Simplified (Ryan QoL): items are kept singly, not as whole sets, and the tiers' set counts (25 /
 * 50 armour sets, capes of accomplishment, ...) don't limit storage; the treasure chest keeps its
 * clue tiers (oak: beginner and easy, teak: + medium, mahogany: all). All furniture share one saved
 * store (inv poh_costume_storage, skilling 65600), so rebuilding or upgrading keeps everything.
 */
class PohCostumeRoom
@Inject
constructor(private val objTypes: ObjTypeList, private val invTypes: InvTypeList) : PluginScript() {
    override fun ScriptContext.startup() {
        for ((kind, tiers) in PohCostumeLocs.byKind) {
            for ((index, variants) in tiers.withIndex()) {
                for (loc in variants) {
                    if (!isLocOpBound(loc, 1)) onOpLoc1(loc) { open(kind, index + 1) }
                }
            }
        }
    }

    private suspend fun ProtectedAccess.open(kind: String, tier: Int) {
        val allowed = PohCostumeData.storable(kind, tier)
        val store = player.invMap.getOrPut(invTypes[PohCostumeInvs.storage])
        when (choice3("Store all", 1, "Take", 2, "Cancel", 0, title = TITLES.getValue(kind))) {
            1 -> storeAll(store, allowed)
            2 -> take(store, allowed)
        }
    }

    private fun ProtectedAccess.storeAll(store: Inventory, allowed: Set<Int>) {
        var stored = 0
        for (slot in inv.indices) {
            val obj = inv[slot] ?: continue
            if (obj.id !in allowed) continue
            val type = objTypes[obj]
            if (invAdd(store, type, count = obj.count, strict = false).success) {
                invDel(inv, type, count = obj.count, slot = slot, strict = false)
                stored++
            }
        }
        mes(if (stored == 0) "You have nothing to store here." else "You store your items.") // Authored.
    }

    private suspend fun ProtectedAccess.take(store: Inventory, allowed: Set<Int>) {
        val held = store.indices.mapNotNull { store[it] }.filter { it.id in allowed }.map { objTypes[it] }.distinctBy { it.id }
        if (held.isEmpty()) {
            mes("There's nothing stored here.") // Authored.
            return
        }
        val picked = menu("Take what?", hotkeys = true, choices = held.map { it.name } + "Cancel")
        val type: ObjType = held.getOrNull(picked) ?: return
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        if (invDel(store, type, count = 1, strict = false).success) invAdd(inv, type)
    }

    private companion object {
        val TITLES =
            mapOf(
                "cape_rack" to "Cape rack",
                "magic_wardrobe" to "Magic wardrobe",
                "toy_box" to "Toy box",
                "treasure_chest" to "Treasure chest",
                "fancy_dress_box" to "Costume box",
                "armour_case" to "Armour case",
            )
    }
}

internal object PohCostumeData {
    /** (furniture, min tier, obj sym) rows from poh_costume.tsv. */
    private val rows: List<Triple<String, Int, String>> by lazy {
        val stream = PohCostumeData::class.java.getResourceAsStream("poh_costume.tsv") ?: error("poh_costume.tsv")
        stream.bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map {
            val p = it.split('\t')
            Triple(p[0], p[1].toInt(), p[2])
        }
    }

    val syms: List<String> by lazy { rows.map { it.third }.distinct() }

    /** Obj ids [kind] furniture of [tier] stores. */
    fun storable(kind: String, tier: Int): Set<Int> =
        rows.filter { it.first == kind && it.second <= tier }.mapNotNull { PohCostumeObjs.byName[it.third]?.id }.toSet()
}

internal object PohCostumeObjs : ObjReferences() {
    val byName: Map<String, ObjType> = PohCostumeData.syms.associateWith { find(it) }
}

/** Built costume room furniture by kind, per tier: the closed loc and (if any) the open one. */
internal object PohCostumeLocs : LocReferences() {
    private fun tiers(kind: String, materials: List<String>, open: Boolean): List<List<LocType>> =
        materials.map { m ->
            listOfNotNull(find("poh_cos_room_${kind}_$m"), if (open) find("poh_cos_room_${kind}_open_$m") else null)
        }

    private val WOOD = listOf("oak", "teak", "mahogany")

    val byKind: Map<String, List<List<LocType>>> =
        mapOf(
            "cape_rack" to
                tiers("cape_rack", listOf("oak", "teak", "mahogany", "mahogany_gilded", "marble", "magic_stone"), open = false),
            "magic_wardrobe" to
                tiers(
                    "magic_wardrobe",
                    listOf("oak", "carved_oak", "teak", "carved_teak", "mahogany", "mahogany_gilded", "marble"),
                    open = true,
                ),
            "toy_box" to tiers("toy_box", WOOD, open = true),
            "treasure_chest" to tiers("tresure_chest", WOOD, open = true),
            "fancy_dress_box" to tiers("fancy_dress_box", WOOD, open = true),
            "armour_case" to tiers("armour_case", WOOD, open = true),
        )
}

internal object PohCostumeInvBuilds : InvBuilder() {
    init {
        build("poh_costume_storage") {
            scope = InvScope.Perm
            stack = InvStackType.Always
            size = STORAGE_SIZE
        }
    }
}

internal object PohCostumeInvs : InvReferences() {
    val storage = find("poh_costume_storage")
}

/** Room for every storable item (poh_costume.tsv lists 1,790). */
private const val STORAGE_SIZE = 2000
