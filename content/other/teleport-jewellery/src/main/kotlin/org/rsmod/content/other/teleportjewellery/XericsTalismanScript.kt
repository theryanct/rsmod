package org.rsmod.content.other.teleportjewellery

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.intVarp
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.script.onOpHeld5
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpWorn2
import org.rsmod.api.script.onOpWorn3
import org.rsmod.api.script.onOpWorn4
import org.rsmod.api.script.onOpWorn5
import org.rsmod.api.script.onOpWorn6
import org.rsmod.api.script.onOpWorn7
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Wiki "Xeric's talisman" (skilling 2026-12-07, side content for the Kourend & Kebos Hard diary):
 * - "Lizardman fangs can be added to give one charge per fang ... The talisman can hold a maximum
 *   of 1,000 charges." A fang used on the inert talisman makes it the charged one.
 * - Rub (held) or the worn ops teleport to Xeric's Lookout, Glade, Inferno or Heart for a charge
 *   (JewelleryBoxScript.XERIC's map pins). Xeric's Honour needs an ancient tablet (Chambers of
 *   Xeric, not built): it's refused without using a charge ("no longer deducts charges when you
 *   attempt to teleport to a destination you've not unlocked").
 * - Uncharge returns the fangs and makes it inert again; Check tells the charges.
 *
 * Simplified: the charges live in one player varp (`xeric_talisman_charges`), not on the item, so
 * two charged talismans share them (the Wiki: "the charges are not shared").
 *
 * Kourend & Kebos Hard: "Teleport to Xeric's Heart using Xeric's Talisman."
 */
class XericsTalismanScript @Inject constructor(private val diaries: AchievementDiaries) :
    PluginScript() {
    private var ProtectedAccess.charges by intVarp(XericVarps.charges)

    override fun ScriptContext.startup() {
        onOpHeldU(XericObjs.fang, XericObjs.inert) { addFangs() }
        onOpHeldU(XericObjs.fang, XericObjs.charged) { addFangs() }
        onOpHeld3(XericObjs.inert) { mes("Your talisman has no charges.") } // Authored (not Wiki).
        onOpHeld3(XericObjs.charged) { rub(worn = false) }
        onOpHeld4(XericObjs.charged) { check() }
        onOpHeld5(XericObjs.charged) { uncharge() }
        // Worn ops: Remove is op 1, then the destinations in the talisman's order, then Check.
        onOpWorn2(XericObjs.charged) { teleport(DESTS[0], worn = true) }
        onOpWorn3(XericObjs.charged) { teleport(DESTS[1], worn = true) }
        onOpWorn4(XericObjs.charged) { teleport(DESTS[2], worn = true) }
        onOpWorn5(XericObjs.charged) { teleport(DESTS[3], worn = true) }
        onOpWorn6(XericObjs.charged) { teleport(DESTS[4], worn = true) }
        onOpWorn7(XericObjs.charged) { check() }
    }

    private fun ProtectedAccess.addFangs() {
        val room = MAX_CHARGES - charges
        if (room <= 0) {
            mes("Your talisman can't hold any more charges.") // Authored (not Wiki).
            return
        }
        val fangs = minOf(room, invTotal(inv, XericObjs.fang))
        if (fangs <= 0) return
        invDel(inv, XericObjs.fang, fangs)
        charges += fangs
        swapTalisman(inv, XericObjs.inert.id, XericObjs.charged)
        mes(
            "You add $fangs lizardman fangs to your talisman. It now has $charges charges."
        ) // Authored (not Wiki).
    }

    private fun ProtectedAccess.check() {
        mes("Your talisman has $charges charges.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.uncharge() {
        val fangs = charges
        if (fangs <= 0) return
        if (inv.freeSpace() == 0 && invTotal(inv, XericObjs.fang) == 0) {
            mes("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        charges = 0
        swapTalisman(inv, XericObjs.charged.id, XericObjs.inert)
        invAdd(inv, XericObjs.fang, fangs)
        mes("You remove $fangs lizardman fangs from your talisman.") // Authored (not Wiki).
    }

    /**
     * Rub: the real menu interface (187), as the mounted talisman uses (RuneLite's teleport plugins
     * read its title), not chat options: those only fit five lines, which dropped Xeric's Honour.
     */
    private suspend fun ProtectedAccess.rub(worn: Boolean) {
        val picked =
            menu(
                JewelleryBoxScript.XERIC_MENU_TITLE,
                hotkeys = true,
                choices = DESTS.map { it.label },
            )
        val dest = DESTS.getOrNull(picked) ?: return
        teleport(dest, worn)
    }

    private suspend fun ProtectedAccess.teleport(dest: JewelleryDest, worn: Boolean) {
        if (org.rsmod.api.player.area.AreaBlocks.teleportBlocked(player)) return
        if (dest === HONOUR) {
            mes("You haven't unlocked this teleport yet.") // Authored (not Wiki).
            return
        }
        if (charges <= 0) {
            mes("Your talisman has no charges.") // Authored (not Wiki).
            return
        }
        if (TeleportJewelleryScript.wildernessLevel(player.coords) > dest.maxWilderness) {
            mes("You can't use this teleport after level ${dest.maxWilderness} Wilderness.")
            return
        }
        anim(JewellerySeqs.teleport)
        spotanim(JewellerySpots.teleport, height = SPOT_HEIGHT)
        soundSynth(JewellerySynths.teleport)
        delay(TELEPORT_DELAY)
        telejumpNear(dest.coords)
        resetAnim()
        spotanim(null)
        charges -= 1
        if (charges == 0) {
            swapTalisman(if (worn) this.worn else inv, XericObjs.charged.id, XericObjs.inert)
            if (worn) rebuildAppearance()
        }
        if (dest === HEART) diaries.complete(player, DiaryTask.KourendXericHeart)
    }

    private fun swapTalisman(inventory: Inventory, from: Int, to: ObjType) {
        val slot = inventory.indices.firstOrNull { inventory[it]?.id == from } ?: return
        inventory[slot] = InvObj(to)
    }

    private companion object {
        const val MAX_CHARGES = 1000
        const val TELEPORT_DELAY = 3
        const val SPOT_HEIGHT = 92
        val DESTS = JewelleryBoxScript.XERIC
        val HEART = DESTS[3]
        val HONOUR = DESTS[4]
    }
}

internal object XericObjs : ObjReferences() {
    val charged = find("xeric_talisman")
    val inert = find("xeric_talisman_empty")
    val fang = find("lizardman_fang")
}

internal object XericVarps : VarpReferences() {
    val charges = find("xeric_talisman_charges")
}
