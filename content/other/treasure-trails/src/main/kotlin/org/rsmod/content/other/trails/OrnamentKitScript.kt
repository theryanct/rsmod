package org.rsmod.content.other.trails

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.player.events.interact.HeldUEvents
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.events.EventBus
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ornament kits (Wiki "Ornament kit"; Ryan's find 2026-12-06: the occult kit didn't make the (or)
 * necklace). Every kit in ornament_kits.tsv (generated from the Wiki tables) used on its item, or
 * the item on the kit, makes the ornamented item. An ornamented item whose cache ops have
 * "Revert" splits back into the item and the kit (Wiki: "Some ornament kits allow the player to
 * revert their ornamented item and retain the kit"); the ones without it keep the kit.
 */
class OrnamentKitScript @Inject constructor(private val objTypes: ObjTypeList) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        val reverts = HashSet<Int>()
        for (row in OrnamentKits.rows) {
            val kit = OrnamentKitObjs.byName.getValue(row.kit)
            val base = OrnamentKitObjs.byName.getValue(row.base)
            val result = OrnamentKitObjs.byName.getValue(row.result)
            if (!isHeldUBound(kit, base)) onOpHeldU(kit, base) { attach(kit, base, result) }
            if (reverts.add(result.id)) {
                onOpHeldLabel(objTypes, result, "Revert") { revert(result, base, kit) }
            }
        }
        logger.debug { "Ornament kits: ${OrnamentKits.rows.size} kit/item pairs." }
    }

    private fun ScriptContext.isHeldUBound(first: ObjType, second: ObjType): Boolean =
        eventBus.contains(HeldUEvents.Type::class.java, EventBus.composeLongKey(first.id, second.id)) ||
            eventBus.contains(HeldUEvents.Type::class.java, EventBus.composeLongKey(second.id, first.id))

    private fun ProtectedAccess.attach(kit: ObjType, base: ObjType, result: ObjType) {
        if (invDel(inv, kit, count = 1).failure) return
        invReplace(inv, base, count = 1, replacement = result)
        mes("You attach the ornament kit to the ${objTypes[base].name.lowercase()}.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.revert(result: ObjType, base: ObjType, kit: ObjType) {
        if (inv.freeSpace() < 1) {
            mes("You need a free inventory space to do that.") // Authored (not Wiki).
            return
        }
        invReplace(inv, result, count = 1, replacement = base)
        invAdd(inv, kit, 1)
        mes("You remove the ornament kit from the ${objTypes[base].name.lowercase()}.") // Authored (not Wiki).
    }
}

internal object OrnamentKits {
    class Row(val kit: String, val base: String, val result: String)

    val rows: List<Row> by lazy {
        val text =
            OrnamentKitScript::class.java.getResourceAsStream("ornament_kits.tsv")?.bufferedReader()?.readText()
                ?: error("ornament_kits.tsv missing")
        text.lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
            .map { Row(it[0], it[1], it[2]) }
    }
}

internal object OrnamentKitObjs : ObjReferences() {
    val byName: Map<String, ObjType> =
        OrnamentKits.rows.flatMap { listOf(it.kit, it.base, it.result) }.distinct().associateWith { find(it) }
}
