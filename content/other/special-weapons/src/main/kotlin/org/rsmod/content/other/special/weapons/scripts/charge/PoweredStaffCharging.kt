package org.rsmod.content.other.special.weapons.scripts.charge

import jakarta.inject.Inject
import kotlin.math.min
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.varobjs
import org.rsmod.api.obj.charges.ObjChargeManager
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.righthand
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpWorn1
import org.rsmod.api.script.onOpWorn2
import org.rsmod.api.script.onOpWorn3
import org.rsmod.api.script.onOpWorn4
import org.rsmod.api.script.onOpWorn5
import org.rsmod.api.utils.format.formatAmount
import org.rsmod.content.other.special.weapons.magic.PoweredStaffSpec
import org.rsmod.content.other.special.weapons.magic.PoweredStaffSpecs
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Charging the powered staves: use a charge material on the staff (Wiki: runes/coins/scales on a
 * trident, blood runes on the sanguinesti staff, ether on the sceptres, earth/chaos runes on the
 * warped sceptre), Check, and Uncharge (refunds [PoweredStaffSpec.refunded] only). Messages are
 * authored (no Wiki text for them).
 */
class PoweredStaffCharging
@Inject
constructor(
    private val charges: ObjChargeManager,
    private val objRepo: ObjRepository,
    private val objTypes: ObjTypeList,
) : PluginScript() {
    override fun ScriptContext.startup() {
        for (spec in PoweredStaffSpecs.all) {
            val staves = spec.charged + spec.uncharged
            val pairs = HashSet<Pair<Int, Int>>()
            for (staff in staves) {
                for ((material, _) in spec.materials) {
                    // onOpHeldU is order-agnostic: bind each unordered pair once.
                    if (!pairs.add(minOf(staff.id, material.id) to maxOf(staff.id, material.id))) continue
                    onOpHeldU(staff, material) { charge(spec, staff) }
                }
                onOpHeldLabel(objTypes, staff, "Check") { check(spec, staff) }
                onOpHeldLabel(objTypes, staff, "Uncharge") { uncharge(spec, staff) }
            }
            for (staff in spec.charged) bindWornCheck(spec, staff)
        }
    }

    private fun ScriptContext.bindWornCheck(spec: PoweredStaffSpec, staff: ObjType) {
        val type = objTypes[staff]
        val ops = listOf(params.wear_op1, params.wear_op2, params.wear_op3, params.wear_op4, params.wear_op5)
        val slot = ops.indexOfFirst { type.paramOrNull(it).equals("Check", ignoreCase = true) } + 1
        val action: suspend ProtectedAccess.() -> Unit = { checkCharges(spec, player.righthand) }
        when (slot) {
            1 -> onOpWorn1(staff) { action() }
            2 -> onOpWorn2(staff) { action() }
            3 -> onOpWorn3(staff) { action() }
            4 -> onOpWorn4(staff) { action() }
            5 -> onOpWorn5(staff) { action() }
        }
    }

    private fun ProtectedAccess.slotOf(staff: ObjType): Int? =
        inv.indexOfFirst { it?.id == staff.id }.takeIf { it >= 0 }

    private suspend fun ProtectedAccess.charge(spec: PoweredStaffSpec, staff: ObjType) {
        val slot = slotOf(staff) ?: return
        val missing = spec.materials.firstOrNull { (obj, count) -> invTotal(inv, obj) < count }
        if (missing != null) {
            mes("You need ${spec.materialsText()} for each charge of your ${spec.name}.")
            return
        }
        val current = charges.getCharges(inv[slot], varobjs.charges_32767)
        if (current >= spec.maxCharges) {
            mes("Your ${spec.name} is already fully charged.")
            return
        }
        val affordable = spec.materials.minOf { (obj, count) -> invTotal(inv, obj) / count }
        val most = min(spec.maxCharges - current, affordable)
        val requested = min(countDialog("How many charges do you want to apply? (Up to $most)"), most)
        if (requested <= 0) return
        // The dialog suspends: re-check the staff and the materials before taking anything.
        if (slotOf(staff) != slot) return
        if (spec.materials.any { (obj, count) -> invTotal(inv, obj) < count * requested }) return
        for ((obj, count) in spec.materials) invDel(inv, obj, count * requested)
        charges.addCharges(inv, slot, requested, varobjs.charges_32767, spec.maxCharges)
        val total = charges.getCharges(inv[slot], varobjs.charges_32767)
        mes("You apply ${requested.formatAmount} charges to your ${spec.name}. It now has ${total.formatAmount}.")
    }

    private fun ProtectedAccess.check(spec: PoweredStaffSpec, staff: ObjType) {
        val slot = slotOf(staff) ?: return
        checkCharges(spec, inv[slot])
    }

    private fun ProtectedAccess.checkCharges(spec: PoweredStaffSpec, obj: InvObj?) {
        val count = charges.getCharges(obj, varobjs.charges_32767)
        val deposit = if (spec.deposit > 0) " (the first ${spec.deposit.formatAmount} are its activation deposit)" else ""
        mes("Your ${spec.name} has ${count.formatAmount} charges$deposit.")
    }

    private suspend fun ProtectedAccess.uncharge(spec: PoweredStaffSpec, staff: ObjType) {
        val slot = slotOf(staff) ?: return
        val current = charges.getCharges(inv[slot], varobjs.charges_32767)
        if (current == 0) {
            mes("Your ${spec.name} has no charges to remove.")
            return
        }
        val newStacks = spec.refunded.count { it !in inv }
        if (inv.freeSpace() < newStacks) {
            mes("You don't have enough inventory space to uncharge your ${spec.name}.")
            return
        }
        val confirm = choice2("Proceed.", true, "Cancel.", false, title = "Uncharge all the charges from your ${spec.name}?")
        if (!confirm || slotOf(staff) != slot) return
        val removed = charges.removeAllCharges(inv, slot, varobjs.charges_32767)
        if (removed <= 0) return
        for ((obj, count) in spec.materials) {
            if (obj in spec.refunded) invAddOrDrop(objRepo, obj, count * removed)
        }
        mes("You uncharge your ${spec.name}, regaining ${spec.refundText(removed)}.")
    }

    private fun PoweredStaffSpec.materialsText(): String =
        materials.joinToString(", ") { (obj, count) -> "$count ${objTypes[obj].name.lowercase()}" }

    private fun PoweredStaffSpec.refundText(removed: Int): String =
        materials
            .filter { it.first in refunded }
            .joinToString(" and ") { (obj, count) -> "${(count * removed).formatAmount} ${objTypes[obj].name.lowercase()}" }
}
