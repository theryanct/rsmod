package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ardougne Achievement Diary, Hard tier: "Recharge some Jewellery at the Totem in the Legends
 * Guild." (OSRS Wiki "Totem Pole (Legends' Guild)"): after Legends' Quest its Recharge-jewellery
 * charges every skills necklace and combat bracelet carried or worn to 4 uses (the Fountain of
 * Rune's 6 is higher; pieces at 4 or more are left alone).
 *
 * Authored (no Wiki transcript): the messages. Legends' Quest is world's (lands in b181); until then
 * the quest check keeps the totem inert.
 */
class ArdougneHardScript
@Inject
constructor(private val locTypes: LocTypeList, private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        for (totem in TotemLocs.totems) {
            onLocOpLabel(locTypes, totem, "Recharge-jewellery") { recharge() }
        }
        // The desktop totem only has Look (cache): there the jewellery is used on it (Wiki: "It can
        // be used to recharge skills necklaces and combat bracelets").
        for (totem in TotemLocs.all) {
            for (jewellery in TotemObjs.chargeable) onOpLocU(totem, jewellery) { recharge() }
        }
    }

    private fun ProtectedAccess.recharge() {
        if (!legendsDone()) {
            mes("Nothing interesting happens.") // Authored (not Wiki).
            return
        }
        val charged = chargeAll(inv) + chargeAll(worn)
        if (charged == 0) {
            mes("You have no jewellery that the totem pole can recharge.") // Authored (not Wiki).
            return
        }
        mes("The totem pole recharges your jewellery.") // Authored (not Wiki).
        diaries.complete(player, DiaryTask.ArdyTotemRecharge)
    }

    /** Legends' Quest (world's branch) completes at varp legendsquest = 75. */
    private fun ProtectedAccess.legendsDone(): Boolean = player.vars[TotemVarps.legends_quest] >= LEGENDS_COMPLETE

    /** Recharges every skills necklace / combat bracelet below 4 uses in [inv]; returns how many. */
    private fun chargeAll(inv: Inventory): Int {
        var n = 0
        for (slot in inv.indices) {
            val obj = inv[slot] ?: continue
            val full = TotemObjs.fullFor(obj) ?: continue
            inv[slot] = InvObj(full, obj.count)
            n++
        }
        return n
    }

    private companion object {
        const val LEGENDS_COMPLETE = 75
    }
}

internal object TotemVarps : VarpReferences() {
    val legends_quest = find("legendsquest")
}

internal object TotemLocs : LocReferences() {
    /** The children of `lg_totem_pole_legends` (desktop / mobile versions). */
    val totems = listOf(find("lg_totem_pole_legends_desktop"), find("lg_totem_pole_legends_osm"))
    /** The map's multiloc and both children (use-on binds whichever type the click resolves to). */
    val all = totems + find("lg_totem_pole_legends")
}

internal object TotemObjs : ObjReferences() {
    private val necklace_4 = find("jewl_necklace_of_skills_4")
    private val bracelet_4 = find("jewl_bracelet_of_combat_4")
    private val necklaces_below =
        listOf(
            find("jewl_necklace_of_skills_3"),
            find("jewl_necklace_of_skills_2"),
            find("jewl_necklace_of_skills_1"),
            find("jewl_necklace_of_skills"),
        )
    private val bracelets_below =
        listOf(
            find("jewl_bracelet_of_combat_3"),
            find("jewl_bracelet_of_combat_2"),
            find("jewl_bracelet_of_combat_1"),
            find("jewl_bracelet_of_combat"),
        )

    val chargeable: List<ObjType> get() = necklaces_below + bracelets_below

    fun fullFor(obj: InvObj): ObjType? =
        when {
            necklaces_below.any { it.id == obj.id } -> necklace_4
            bracelets_below.any { it.id == obj.id } -> bracelet_4
            else -> null
        }
}
