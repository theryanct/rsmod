package org.rsmod.content.other.teleportjewellery

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.params
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.events.interact.WornObjEvents
import org.rsmod.api.player.interact.HeldSubOps
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpWorn2
import org.rsmod.api.script.onOpWorn3
import org.rsmod.api.script.onOpWorn4
import org.rsmod.api.script.onOpWorn5
import org.rsmod.api.script.onOpWorn6
import org.rsmod.api.script.onOpWorn7
import org.rsmod.api.script.onOpWorn8
import org.rsmod.api.script.onOpWorn9
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.synth.SynthReferences
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Teleport jewellery (Ryan: "Rub on a games necklace does nothing"): games necklace, ring of
 * dueling, amulet of glory (+ eternal), skills necklace, combat bracelet, digsite pendant, burning
 * amulet, ring of wealth, necklace of passage and slayer ring. Data: jewellery.tsv (OSRS Wiki
 * destinations + every charge variant in the rev 243 cache).
 * - Inventory "Rub": the destination menu ("Where would you like to teleport to?"), paged past 5.
 * - Worn: each cache wear op (params wear_op1..8, shown as ops 2..9) whose label names a
 *   destination teleports straight there.
 * - A use swaps the obj for its next-charge variant, or it crumbles; eternal ones never run out.
 * - Wilderness: 20 (30 for the families the Wiki allows) is the deepest a teleport works from.
 * - Slayer ring (Ryan QoL #25): an extra "Slayer masters" page with every Slayer master.
 *
 * Teleport anim/gfx: the standard jewellery teleport (human_castteleport + teleport_casting).
 * Destinations in unbuilt areas still teleport.
 */
class TeleportJewelleryScript
@Inject
constructor(private val objTypes: ObjTypeList, private val diaries: AchievementDiaries) :
    PluginScript() {
    override fun ScriptContext.startup() {
        for (item in JewelleryData.items) {
            val type = item.obj
            val family = JewelleryData.families[item.family] ?: continue
            if (!onOpHeldLabel(objTypes, type, "Rub") { rub(item, family) }) {
                logger.error { "BOOTCHECK ERROR Teleport jewellery: ${item.sym} has no free Rub op." }
            }
            // Rev 243 inventory Rub > <destination> sub-menu: teleport straight there (Ryan
            // 2026-11-29: inventory Rub did nothing; the sub-op packet had no handler).
            HeldSubOps.register(type) { _, label ->
                val dest = family.dests.firstOrNull { it.matches(label) }
                if (dest != null && item.charges != 0) teleport(item, dest, worn = false)
                dest != null && item.charges != 0
            }
            // The slayer ring's inventory "Teleport" opens the same menu (Wiki: Rub and Teleport).
            if (family.name == SLAYER) onOpHeldLabel(objTypes, type, "Teleport") { rub(item, family) }
            bindWornOps(item, family)
        }
    }

    private fun ScriptContext.bindWornOps(item: JewelleryItem, family: JewelleryFamily) {
        val unpacked = objTypes[item.obj]
        var bound = 0
        for ((index, param) in WEAR_OPS.withIndex()) {
            val label = unpacked.paramOrNull(param) ?: continue
            val dest = family.dests.firstOrNull { it.matches(label) }
            // A worn "Teleport"/"Rub" op without a destination in its label (the slayer ring)
            // opens the same destination menu as Rub.
            val menu = dest == null && MENU_LABELS.any { label.equals(it, ignoreCase = true) }
            if (dest == null && !menu) continue
            val op = index + 2
            // Label-scan binder: never take an op another script already owns (a second handler
            // for one op id crash-loops the boot).
            if (eventBus.isClaimed(WORN_EVENTS.getValue(op), item.obj.id)) continue
            bound++
            val action: suspend ProtectedAccess.() -> Unit =
                if (dest != null) {
                    { teleport(item, dest, worn = true) }
                } else {
                    { rub(item, family, worn = true) }
                }
            when (op) {
                2 -> onOpWorn2(item.obj) { action() }
                3 -> onOpWorn3(item.obj) { action() }
                4 -> onOpWorn4(item.obj) { action() }
                5 -> onOpWorn5(item.obj) { action() }
                6 -> onOpWorn6(item.obj) { action() }
                7 -> onOpWorn7(item.obj) { action() }
                8 -> onOpWorn8(item.obj) { action() }
                9 -> onOpWorn9(item.obj) { action() }
            }
        }
        if (bound == 0 && item.charges != 0) {
            logger.error { "BOOTCHECK ERROR Teleport jewellery: ${item.sym}'s worn ops match no destination label." }
        }
    }

    private suspend fun ProtectedAccess.rub(item: JewelleryItem, family: JewelleryFamily, worn: Boolean = false) {
        if (item.charges == 0) {
            mes("The ${item.name.lowercase()} has no charges left.") // Authored (not Wiki).
            return
        }
        val choices = ArrayList<Pair<String, Any?>>()
        // Destinations still locked (JewelleryGates: a quest unlock) aren't offered.
        family.dests.filter { JewelleryGates.blocked(player, family.name, it.label) == null }.mapTo(choices) { it.label to it }
        if (family.name == SLAYER) choices += SLAYER_MASTERS_LABEL to SLAYER_MASTERS
        // Esc closes the menu anyway: only add a way out when it doesn't push a page break.
        if (choices.size < MENU_PAGE) choices += "Nothing." to null
        val picked = pick(choices, "Where would you like to teleport to?")
        // Close the menu before the teleport's delay (see MinigameTeleportScript.pickAndCast).
        ifClose()
        if (picked === SLAYER_MASTERS) {
            val masters = ArrayList<Pair<String, Any?>>()
            JewelleryData.masters.mapTo(masters) { it.label to it }
            if (masters.size < MENU_PAGE) masters += "Nothing." to null
            val master = pick(masters, "Which Slayer master?") as? JewelleryDest ?: return
            ifClose()
            teleport(item, master, worn)
            return
        }
        val dest = picked as? JewelleryDest ?: return
        teleport(item, dest, worn)
    }

    /** A chatbox menu over any number of options: 4 per page plus "More..." past 5. */
    private suspend fun ProtectedAccess.pick(options: List<Pair<String, Any?>>, title: String): Any? {
        var start = 0
        while (true) {
            val rest = options.size - start
            if (rest <= 5) return show(options.subList(start, options.size), title)
            val chosen = show(options.subList(start, start + 4) + (MORE to MORE_MARKER), title)
            if (chosen !== MORE_MARKER) return chosen
            start += 4
        }
    }

    private suspend fun ProtectedAccess.show(options: List<Pair<String, Any?>>, title: String): Any? {
        val o = options
        return when (o.size) {
            1 -> o[0].second
            2 -> choice2(o[0].first, o[0].second, o[1].first, o[1].second, title = title)
            3 -> choice3(o[0].first, o[0].second, o[1].first, o[1].second, o[2].first, o[2].second, title = title)
            4 ->
                choice4(
                    o[0].first, o[0].second, o[1].first, o[1].second,
                    o[2].first, o[2].second, o[3].first, o[3].second,
                    title = title,
                )
            else ->
                choice5(
                    o[0].first, o[0].second, o[1].first, o[1].second,
                    o[2].first, o[2].second, o[3].first, o[3].second,
                    o[4].first, o[4].second,
                    title = title,
                )
        }
    }

    private suspend fun ProtectedAccess.teleport(item: JewelleryItem, dest: JewelleryDest, worn: Boolean) {
        if (org.rsmod.api.player.area.AreaBlocks.teleportBlocked(player)) return
        if (item.charges == 0) {
            mes("The ${item.name.lowercase()} has no charges left.") // Authored (not Wiki).
            return
        }
        JewelleryGates.blocked(player, item.family, dest.label)?.let {
            mes(it)
            return
        }
        val level = wildernessLevel(player.coords)
        if (level > dest.maxWilderness) {
            mes("You can't use this teleport after level ${dest.maxWilderness} Wilderness.")
            return
        }
        // The item may have moved (banked, swapped) while the menu was open.
        val inventory: Inventory = if (worn) this.worn else inv
        val slot = inventory.indices.firstOrNull { inventory[it]?.id == item.obj.id }
        if (slot == null) return
        anim(JewellerySeqs.teleport)
        spotanim(JewellerySpots.teleport, height = SPOT_HEIGHT)
        soundSynth(JewellerySynths.teleport)
        delay(TELEPORT_DELAY)
        telejumpNear(dest.coords)
        resetAnim()
        spotanim(null)
        useCharge(item, inventory, slot, worn)
        // Varrock Medium: "Teleport to the digsite using a Digsite pendant."
        if (item.family == "digsite_pendant" && dest.label.contains("Digsite", ignoreCase = true)) {
            diaries.complete(player, DiaryTask.VarrockDigsitePendant)
        }
    }

    private fun ProtectedAccess.useCharge(item: JewelleryItem, inventory: Inventory, slot: Int, worn: Boolean) {
        if (item.charges < 0) return
        val nextObj = item.nextObj
        if (nextObj == null) {
            inventory[slot] = null
            if (worn) rebuildAppearance()
            mes(item.crumbleMessage)
            return
        }
        inventory[slot] = InvObj(nextObj)
        if (worn) rebuildAppearance()
        val left = item.next?.charges ?: 0
        mes(item.chargeMessage(left))
    }

    internal companion object {
        val logger = InlineLogger()
        const val SLAYER = "slayer_ring"
        private val MENU_LABELS = listOf("Teleport", "Rub")
        const val SLAYER_MASTERS_LABEL = "Slayer masters"
        const val MORE = "More..."
        val MORE_MARKER = Any()
        val SLAYER_MASTERS = Any()
        const val TELEPORT_DELAY = 3
        const val SPOT_HEIGHT = 92
        const val MENU_PAGE = 5

        val WORN_EVENTS =
            mapOf(
                2 to WornObjEvents.Op2::class.java,
                3 to WornObjEvents.Op3::class.java,
                4 to WornObjEvents.Op4::class.java,
                5 to WornObjEvents.Op5::class.java,
                6 to WornObjEvents.Op6::class.java,
                7 to WornObjEvents.Op7::class.java,
                8 to WornObjEvents.Op8::class.java,
                9 to WornObjEvents.Op9::class.java,
            )

        val WEAR_OPS =
            listOf(
                params.wear_op1,
                params.wear_op2,
                params.wear_op3,
                params.wear_op4,
                params.wear_op5,
                params.wear_op6,
                params.wear_op7,
                params.wear_op8,
            )

        /** Surface wilderness (x 2944-3391, z 3520-3967) and its dungeons (z 9920+). */
        fun wildernessLevel(coords: CoordGrid): Int {
            if (coords.x !in 2944..3391) return 0
            return when (coords.z) {
                in 3520..3967 -> (coords.z - 3520) / 8 + 1
                in 9920..10367 -> (coords.z - 9920) / 8 + 1
                else -> 0
            }
        }
    }
}

internal object JewellerySeqs : SeqReferences() {
    val teleport = find("human_castteleport")
}

internal object JewellerySpots : SpotanimReferences() {
    val teleport = find("teleport_casting")
}

internal object JewellerySynths : SynthReferences() {
    val teleport = find("teleport_all")
}

internal class JewelleryDest(
    val label: String,
    val coords: CoordGrid,
    val maxWilderness: Int,
    /** Other words the cache's worn op may use for this destination. */
    private val aliases: List<String> = emptyList(),
) {
    fun matches(op: String): Boolean {
        val wanted = op.trim().lowercase()
        return label.lowercase() == wanted || aliases.any { it.lowercase() == wanted }
    }
}

internal class JewelleryFamily(val name: String, val dests: List<JewelleryDest>)

internal class JewelleryItem(
    val sym: String,
    val family: String,
    val obj: ObjType,
    /** Charges this variant has; -1 = unlimited (eternal). */
    val charges: Int,
    /** The obj after one use (another charge variant, or e.g. the slayer ring's enchanted gem). */
    val nextObj: ObjType?,
    val nextSym: String?,
    val name: String,
    /** "use" or "charge", as the game words it for this family. */
    private val unit: String,
    /** The name without the "(n)" suffix. */
    private val base: String,
) {
    /** Set after load: the obj after one use (null = crumbles). */
    var next: JewelleryItem? = null

    val crumbleMessage: String
        get() = "Your ${base.lowercase()} crumbles to dust."

    fun chargeMessage(left: Int): String =
        when (left) {
            0 -> "Your ${base.lowercase()} has run out of ${unit}s."
            1 -> "Your ${base.lowercase()} has one $unit left."
            else -> "Your ${base.lowercase()} has ${left.word()} ${unit}s left."
        }

    private fun Int.word(): String = WORDS.getOrElse(this) { toString() }

    private companion object {
        val WORDS =
            listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight")
    }
}
