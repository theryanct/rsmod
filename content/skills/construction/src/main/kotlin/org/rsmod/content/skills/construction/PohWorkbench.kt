package org.rsmod.content.skills.construction

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.constructionLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Workshop workbenches (Construction P2a, OSRS Wiki "Workbench" / "Flatpack"): "Work-at" makes a
 * flatpack of a piece of furniture: the furniture's materials, Construction level and xp (the
 * same as building it), a hammer and saw, and the bench's level cap (wooden 20, oak 40, steel
 * framed 60, with vice 80, with lathe 99). A flatpack builds that furniture in the house without
 * materials or xp ([Construction]'s build). The furniture list comes from the generated room data
 * (an option's flatpack column).
 *
 * Simplified (Authored, not Wiki): the furniture-type and item interfaces are menus.
 */
class PohWorkbench
@Inject
constructor(private val locTypes: LocTypeList, private val xpMods: XpModifiers) : PluginScript() {
    /** Flatpack options by type label (one entry per flatpack obj), in data order. */
    private val byType: Map<String, List<ConstructionData.Option>> by lazy {
        ConstructionData.options
            .filter { it.flatpack != null }
            .distinctBy { it.flatpack }
            .groupBy { typeLabel(it.flatpack!!) }
    }

    override fun ScriptContext.startup() {
        for ((index, bench) in PohWorkbenchLocs.benches.withIndex()) {
            val op = locTypes[bench].op.indexOfFirst { it.equals("Work-at", ignoreCase = true) } + 1
            if (op == 0 || isLocOpBound(bench, op)) continue
            val cap = BENCH_CAPS[index]
            when (op) {
                1 -> onOpLoc1(bench) { workAt(cap) }
                2 -> onOpLoc2(bench) { workAt(cap) }
                3 -> onOpLoc3(bench) { workAt(cap) }
            }
        }
    }

    private suspend fun ProtectedAccess.workAt(cap: Int) {
        val types = byType.keys.toList()
        val type = types.getOrNull(menu("What would you like to make?", hotkeys = true, choices = types + "Cancel")) ?: return
        val items = byType.getValue(type).filter { it.level <= cap }
        if (items.isEmpty()) {
            mes("You can't make any of those at this workbench.") // Authored (not Wiki).
            return
        }
        val labels = items.map { "${it.name} (level ${it.level})" }
        val furniture = items.getOrNull(menu("Which one?", hotkeys = true, choices = labels + "Cancel")) ?: return
        make(furniture)
    }

    private suspend fun ProtectedAccess.make(furniture: ConstructionData.Option) {
        if (player.constructionLvl < furniture.level) {
            mes("You need a Construction level of ${furniture.level} to make that.")
            return
        }
        if (!player.hasTool(PohWorkbenchObjs.hammer) || !player.hasTool(PohWorkbenchObjs.saw)) {
            mes("You need a hammer and a saw to make a flatpack.") // Authored (not Wiki).
            return
        }
        // A material may name alternatives ("a|b", Construction): the first one carried is used.
        val materials =
            furniture.materials.map { (name, count) ->
                val options = name.split('|').map { ConstructionObjs.byName.getValue(it) }
                (options.firstOrNull { invTotal(inv, it) >= count } ?: options.first()) to count
            }
        if (materials.any { (obj, count) -> invTotal(inv, obj) < count } || nails() < furniture.nails) {
            mes("You don't have the materials to make that.") // Authored (not Wiki).
            return
        }
        for ((obj, count) in materials) invDel(inv, obj, count)
        takeNails(furniture.nails)
        anim(ConstructionSeqs.build)
        delay(MAKE_TICKS)
        invAdd(inv, PohFlatpackObjs.byName.getValue(furniture.flatpack!!))
        statAdvance(stats.construction, furniture.xp * xpMods.get(player, stats.construction))
        mes("You make a flatpack of a ${furniture.name.lowercase()}.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.nails(): Int =
        ConstructionData.nails.sumOf { invTotal(inv, ConstructionObjs.byName.getValue(it)) }

    private fun ProtectedAccess.takeNails(count: Int) {
        var left = count
        for (name in ConstructionData.nails) {
            if (left <= 0) return
            val obj = ConstructionObjs.byName.getValue(name)
            val take = minOf(left, invTotal(inv, obj))
            if (take > 0) invDel(inv, obj, take)
            left -= take
        }
    }

    private companion object {
        /** Wiki "Workbench": wooden, oak, steel framed, with vice, with lathe. */
        val BENCH_CAPS = listOf(20, 40, 60, 80, 99)
        const val MAKE_TICKS = 3

        /** The flatpack obj's family (its name without the tier digits) as a menu label. */
        val TYPE_LABELS =
            mapOf(
                "armchair" to "Chairs", "bookcase" to "Bookcases", "beerbarrel" to "Barrels",
                "kitchentable" to "Kitchen tables", "diningtable" to "Dining tables", "diningchair" to "Dining benches",
                "bed" to "Beds", "clock" to "Clocks", "dresser" to "Dressers", "wardrobe" to "Wardrobes",
                "lecturn" to "Lecterns", "globe" to "Globes", "crystalball" to "Crystal balls", "telescope" to "Telescopes",
                "cape_rack" to "Cape racks", "magic_wardrobe" to "Magic wardrobes", "toy_box" to "Toy boxes",
                "treasure_chest" to "Treasure chests", "fancy_dress_box" to "Fancy dress boxes", "armour_case" to "Armour cases",
            )

        fun typeLabel(flatpack: String): String {
            val base = flatpack.removePrefix("poh_flatpack_").trimEnd { it.isDigit() }
            return TYPE_LABELS[base] ?: base
        }
    }
}

/** Every flatpack the room data names, by obj name. */
internal object PohFlatpackObjs : ObjReferences() {
    val byName: Map<String, ObjType> =
        ConstructionData.options.mapNotNull { it.flatpack }.distinct().associateWith { find(it) }
}

internal object PohWorkbenchObjs : ObjReferences() {
    val hammer = find("hammer")
    val saw = find("poh_saw")
}

internal object PohWorkbenchLocs : LocReferences() {
    /** Wooden, oak, steel framed, with vice, with lathe. */
    val benches: List<LocType> = (1..5).map { find("poh_workbench_$it") }
}
