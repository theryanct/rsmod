package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import org.rsmod.api.config.refs.varps
import org.rsmod.api.player.output.UpdateInventory
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.builders.inv.InvBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.enums.EnumTypeList
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.IfEvent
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
 * items their Wiki page lists (poh_costume.tsv, tools/construction/poh_costume.py) plus every item
 * the client's costume enums show for that furniture.
 *
 * Op 1 (Open / Search) opens the real costume room window (poh_costumes 675 + side 674, Ryan 12-07:
 * no chat menu). Its client scripts draw each furniture's enum (rows of sets; per piece, every
 * stored alternate) and read the stored counts from the `poh_costumes` inv sent as an "other" inv.
 * Click a piece to take it, a set's row ("Set") to take every stored piece, an inventory item (side
 * panel) to store it, or "Deposit inventory" to store everything this furniture holds. The treasure
 * chest's Tiers button switches clue tier (oak: beginner and easy, teak: + medium, mahogany: all).
 *
 * Simplified (Ryan QoL): items are kept singly, not as whole sets, and the tiers' set counts (25 /
 * 50 armour sets, capes of accomplishment, ...) don't limit storage. All furniture share one saved
 * store (inv poh_costume_storage, skilling 65600; the window's `poh_costumes` inv is only a view of
 * it), so rebuilding or upgrading keeps everything.
 */
class PohCostumeRoom
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val invTypes: InvTypeList,
    private val enumTypes: EnumTypeList,
) : PluginScript() {
    private class Session(val kind: String, val tier: Int, val enumId: Int)

    private val sessions = HashMap<Int, Session>()

    private val enums: PohCostumeLayout.Enums by lazy { CacheCostumeEnums(enumTypes) }

    override fun ScriptContext.startup() {
        for ((kind, tiers) in PohCostumeLocs.byKind) {
            for ((index, variants) in tiers.withIndex()) {
                for (loc in variants) {
                    if (!isLocOpBound(loc, 1)) onOpLoc1(loc) { open(kind, index + 1) }
                }
            }
        }
        val comps = PohCostumeComponents
        onIfModalButton(comps.items) {
            when (it.op) {
                IfButtonOp.Op1 -> clickRow(it.comsub)
                IfButtonOp.Op10 -> examineRow(it.comsub)
                else -> Unit
            }
        }
        onIfModalButton(comps.side_items) {
            when (it.op) {
                IfButtonOp.Op1 -> storeSlot(it.comsub)
                IfButtonOp.Op10 -> objExamine(inv, it.comsub)
                else -> Unit
            }
        }
        onIfModalButton(comps.depositall) { depositAll() }
        onIfModalButton(comps.tier) { switchTier(it.op.slot) }
        // Deposit mode and search are client-side (the toggle var and the search box).
        onIfModalButton(comps.mode) {}
        onIfModalButton(comps.search) {}
    }

    /* Opening */

    private fun ProtectedAccess.open(kind: String, tier: Int) {
        val enumId = PohCostumeEnums.first(kind)
        sessions[player.uid.packed] = Session(kind, tier, enumId)
        vars[varps.if2] = PohCostumeEnums.highestTier(kind, tier)
        ifOpenMainSidePair(PohCostumeInterfaces.main, PohCostumeInterfaces.side)
        draw(enumId, resetScroll = true)
        interfaceInvInit(
            inv = inv,
            target = PohCostumeComponents.side_items,
            objRowCount = 4,
            objColCount = 7,
            op1 = "Store<col=ff9040>",
        )
        ifSetEvents(PohCostumeComponents.side_items, inv.indices, IfEvent.Op1, IfEvent.Op10)
    }

    /** Sends the stored view and (re)runs the window's init for [enumId]. */
    private fun ProtectedAccess.draw(enumId: Int, resetScroll: Boolean) {
        sendView()
        runClientScript(POH_COSTUMES_INIT, enumId, 1, if (resetScroll) 1 else 0)
        val rows = enumTypes[enumId]?.primitiveMap?.size ?: 0
        ifSetEvents(
            PohCostumeComponents.items,
            0 until rows * PohCostumeLayout.ROW_SIZE,
            IfEvent.Op1,
            IfEvent.Op10,
        )
    }

    /**
     * The window draws inv `poh_costumes` (read as an "other" inv): this furniture's stored items.
     */
    private fun ProtectedAccess.sendView() {
        val session = sessions[player.uid.packed] ?: return
        val allowed = storable(session)
        val view = Inventory.create(invTypes[PohCostumeInvs.view])
        var slot = 0
        for (obj in store()) {
            if (obj == null || obj.id !in allowed || slot >= view.size) continue
            view[slot++] = obj
        }
        UpdateInventory.updateInvOtherFull(player, view)
    }

    private fun ProtectedAccess.switchTier(op: Int) {
        val session = sessions[player.uid.packed] ?: return
        // Op 1 is the "Tiers" label; ops 2-7 are beginner..master.
        val index = op - 2
        if (
            session.kind != "treasure_chest" ||
                index < 0 ||
                index > PohCostumeEnums.highestTier(session.kind, session.tier)
        ) {
            return
        }
        val enumId = PohCostumeEnums.TREASURE_CHEST[index]
        sessions[player.uid.packed] = Session(session.kind, session.tier, enumId)
        draw(enumId, resetScroll = true)
    }

    /* Taking */

    private fun ProtectedAccess.layout(comsub: Int): Pair<Session, PohCostumeLayout.Row>? {
        val session = sessions[player.uid.packed] ?: return null
        val rowObj =
            enumTypes[session.enumId]?.primitiveMap?.get(comsub / PohCostumeLayout.ROW_SIZE) as? Int
                ?: return null
        val stored = storedCounts(session)
        return session to PohCostumeLayout.row(rowObj, enums) { stored[it] ?: 0 }
    }

    private fun ProtectedAccess.clickRow(comsub: Int) {
        val (session, row) = layout(comsub) ?: return
        val slot = comsub % PohCostumeLayout.ROW_SIZE
        val take =
            if (slot == PohCostumeLayout.SET_SLOT) {
                row.slots.values.distinct()
            } else {
                listOfNotNull(row.slots[slot])
            }
        val allowed = storable(session)
        var full = false
        for (obj in take) {
            if (obj !in allowed) continue
            if (!takeOne(obj)) {
                full = true
                break
            }
        }
        if (full) mes("You don't have enough inventory space.")
        sendView()
    }

    /** Moves [obj] (a stackable's whole stack, else one) from the store to the inventory. */
    private fun ProtectedAccess.takeOne(obj: Int): Boolean {
        val type = objTypes[obj] ?: return true
        val stored = invTotal(store(), type)
        if (stored == 0) return true
        val count = if (type.isStackable) stored else 1
        // Strict: with a full backpack a lenient add "succeeds" with 0 added and the item is lost.
        if (invAdd(inv, type, count = count).failure) return false
        invDel(store(), type, count = count, strict = false)
        return true
    }

    private fun ProtectedAccess.examineRow(comsub: Int) {
        val (_, row) = layout(comsub) ?: return
        val obj = row.slots[comsub % PohCostumeLayout.ROW_SIZE] ?: return
        val type = objTypes[obj] ?: return
        mes(type.desc)
    }

    /* Storing */

    private fun ProtectedAccess.storeSlot(slot: Int) {
        val session = sessions[player.uid.packed] ?: return
        val obj = inv[slot] ?: return
        if (obj.id !in storable(session)) {
            mes("You can't store that here.") // Authored.
            return
        }
        store(slot)
        sendView()
    }

    private fun ProtectedAccess.depositAll() {
        val session = sessions[player.uid.packed] ?: return
        val allowed = storable(session)
        var stored = 0
        for (slot in inv.indices) {
            val obj = inv[slot] ?: continue
            if (obj.id in allowed && store(slot)) stored++
        }
        mes(
            if (stored == 0) "You have nothing to store here." else "You store your items."
        ) // Authored.
        sendView()
    }

    private fun ProtectedAccess.store(slot: Int): Boolean {
        val obj = inv[slot] ?: return false
        val type = objTypes[obj]
        if (invAdd(store(), type, count = obj.count, strict = false).failure) return false
        invDel(inv, type, count = obj.count, slot = slot, strict = false)
        return true
    }

    /* Data */

    private fun ProtectedAccess.store(): Inventory =
        player.invMap.getOrPut(invTypes[PohCostumeInvs.storage])

    private fun ProtectedAccess.storedCounts(session: Session): Map<Int, Int> {
        val allowed = storable(session)
        val counts = HashMap<Int, Int>()
        for (obj in store()) {
            if (obj != null && obj.id in allowed) counts.merge(obj.id, obj.count, Int::plus)
        }
        return counts
    }

    /** The tsv's list for this tier plus what the client shows for every enum this tier opens. */
    private fun storable(session: Session): Set<Int> =
        PohCostumeData.storable(session.kind, session.tier) +
            PohCostumeEnums.forTier(session.kind, session.tier).flatMap { enumId ->
                enumTypes[enumId]?.primitiveMap?.values.orEmpty().filterIsInstance<Int>().flatMap {
                    PohCostumeLayout.reachable(it, enums)
                }
            }

    private companion object {
        const val POH_COSTUMES_INIT = 3532
    }
}

/** The costume window's enums: one per furniture, the treasure chest one per clue tier. */
object PohCostumeEnums {
    val TREASURE_CHEST = listOf(3293, 3294, 3295, 3296, 3297, 3298)
    private val SINGLE =
        mapOf(
            "magic_wardrobe" to 3289,
            "armour_case" to 3290,
            "fancy_dress_box" to 3291,
            "cape_rack" to 3292,
            "toy_box" to 3299,
        )

    fun first(kind: String): Int = SINGLE[kind] ?: TREASURE_CHEST.first()

    /** The treasure chest's highest clue tier index (%if2: the Tiers button), else -1 (hidden). */
    fun highestTier(kind: String, tier: Int): Int =
        if (kind != "treasure_chest") -1
        else
            when (tier) {
                1 -> 1
                2 -> 2
                else -> TREASURE_CHEST.lastIndex
            }

    fun forTier(kind: String, tier: Int): List<Int> =
        SINGLE[kind]?.let(::listOf) ?: TREASURE_CHEST.take(highestTier(kind, tier) + 1)
}

/**
 * Server copy of the window's slot layout (cs2 poh_costumes_drawalternates): row r (the enum's r-th
 * obj, unsorted index) owns comsubs r * 44 until (r + 1) * 44; slot 0 is the row's backing ("Set"),
 * 1-3 decoration, 4.. the pieces. Each member (enum 3077 of the row obj, else the obj) draws its
 * stored alternates (enum 3304 from the last, or the enum 3303 alt) then itself; a piece not drawn
 * still takes its slot unless the member is one-of (enum 3305: stops at the first stored
 * alternate).
 */
object PohCostumeLayout {
    const val ROW_SIZE = 44
    const val SET_SLOT = 0
    private const val FIRST_PIECE = 4

    interface Enums {
        fun members(obj: Int): List<Int>?

        fun alternates(obj: Int): List<Int>?

        fun alternate(obj: Int): Int?

        fun oneOf(obj: Int): Boolean
    }

    /** [slots]: piece slot (4..43) -> obj drawn there (stored, or greyed when not). */
    class Row(val slots: Map<Int, Int>)

    fun row(rowObj: Int, enums: Enums, stored: (Int) -> Int): Row {
        val slots = LinkedHashMap<Int, Int>()
        var slot = FIRST_PIECE
        fun put(obj: Int) {
            if (slot < ROW_SIZE) slots[slot] = obj
            slot++
        }
        for (member in enums.members(rowObj) ?: listOf(rowObj)) {
            val oneOf = enums.oneOf(member)
            var drawn = false
            var stop = false
            // The 3304 list is walked from its last entry.
            val alts =
                enums.alternates(member)?.asReversed() ?: listOfNotNull(enums.alternate(member))
            for (alt in alts) {
                if (stored(alt) > 0) {
                    put(alt)
                    drawn = true
                    if (oneOf) {
                        stop = true
                        break
                    }
                } else if (!oneOf) {
                    slot++
                }
            }
            if (stop) continue
            // The member itself: drawn (greyed when not stored) unless a stored alternate stands
            // in.
            if (!drawn || stored(member) > 0) put(member) else slot++
        }
        return Row(slots)
    }

    /** Every obj a row of [rowObj] can show (members and their alternates). */
    fun reachable(rowObj: Int, enums: Enums): Set<Int> {
        val out = LinkedHashSet<Int>()
        for (member in enums.members(rowObj) ?: listOf(rowObj)) {
            out += member
            enums.alternates(member)?.let(out::addAll)
            enums.alternate(member)?.let(out::add)
        }
        return out
    }
}

/** [PohCostumeLayout.Enums] from the cache (enums 3077, 3303, 3304, 3305). */
private class CacheCostumeEnums(private val enumTypes: EnumTypeList) : PohCostumeLayout.Enums {
    private fun lookup(enumId: Int, key: Int): Any? = enumTypes[enumId]?.primitiveMap?.get(key)

    private fun list(enumId: Int?): List<Int>? {
        val map = enumTypes[enumId ?: return null]?.primitiveMap ?: return null
        return (0 until map.size).mapNotNull { map[it] as? Int }
    }

    override fun members(obj: Int): List<Int>? = list(lookup(SETS, obj) as? Int)

    override fun alternates(obj: Int): List<Int>? = list(lookup(ALTERNATES, obj) as? Int)

    override fun alternate(obj: Int): Int? = lookup(ALTERNATE, obj) as? Int

    override fun oneOf(obj: Int): Boolean =
        when (val v = lookup(ONE_OF, obj)) {
            is Boolean -> v
            is Int -> v == 1
            else -> false
        }

    private companion object {
        const val SETS = 3077
        const val ALTERNATE = 3303
        const val ALTERNATES = 3304
        const val ONE_OF = 3305
    }
}

object PohCostumeData {
    /** (furniture, min tier, obj sym) rows from poh_costume.tsv. */
    private val rows: List<Triple<String, Int, String>> by lazy {
        val stream =
            PohCostumeData::class.java.getResourceAsStream("poh_costume.tsv")
                ?: error("poh_costume.tsv")
        stream
            .bufferedReader()
            .readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map {
                val p = it.split('\t')
                Triple(p[0], p[1].toInt(), p[2])
            }
    }

    val syms: List<String> by lazy { rows.map { it.third }.distinct() }

    /** Obj ids [kind] furniture of [tier] stores. */
    fun storable(kind: String, tier: Int): Set<Int> =
        rows
            .filter { it.first == kind && it.second <= tier }
            .mapNotNull { PohCostumeObjs.byName[it.third]?.id }
            .toSet()
}

internal object PohCostumeObjs : ObjReferences() {
    val byName: Map<String, ObjType> = PohCostumeData.syms.associateWith { find(it) }
}

/** Built costume room furniture by kind, per tier: the closed loc and (if any) the open one. */
object PohCostumeLocs : LocReferences() {
    private fun tiers(kind: String, materials: List<String>, open: Boolean): List<List<LocType>> =
        materials.map { m ->
            listOfNotNull(
                find("poh_cos_room_${kind}_$m"),
                if (open) find("poh_cos_room_${kind}_open_$m") else null,
            )
        }

    private val WOOD = listOf("oak", "teak", "mahogany")

    val byKind: Map<String, List<List<LocType>>> =
        mapOf(
            "cape_rack" to
                tiers(
                    "cape_rack",
                    listOf("oak", "teak", "mahogany", "mahogany_gilded", "marble", "magic_stone"),
                    open = false,
                ),
            "magic_wardrobe" to
                tiers(
                    "magic_wardrobe",
                    listOf(
                        "oak",
                        "carved_oak",
                        "teak",
                        "carved_teak",
                        "mahogany",
                        "mahogany_gilded",
                        "marble",
                    ),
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
            // Like the bank: items move while its window is open (rsmod-backlog#1712).
            protect = false
            size = STORAGE_SIZE
        }
    }
}

internal object PohCostumeInvs : InvReferences() {
    val storage = find("poh_costume_storage")
    /** The client inv the costume window reads (a view of [storage], sent as an "other" inv). */
    val view = find("poh_costumes")
}

internal object PohCostumeInterfaces : InterfaceReferences() {
    val main = find("poh_costumes")
    val side = find("poh_costumes_side")
}

internal object PohCostumeComponents : ComponentReferences() {
    val items = find("poh_costumes:items")
    val depositall = find("poh_costumes:depositall")
    val tier = find("poh_costumes:tier")
    val mode = find("poh_costumes:mode")
    val search = find("poh_costumes:search")
    val side_items = find("poh_costumes_side:items")
}

/** Room for every storable item (poh_costume.tsv lists 1,790). */
private const val STORAGE_SIZE = 2000
