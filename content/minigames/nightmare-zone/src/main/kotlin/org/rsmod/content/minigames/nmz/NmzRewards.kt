package org.rsmod.content.minigames.nmz

import jakarta.inject.Inject
import java.time.LocalDate
import java.time.ZoneOffset
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.ui.IfModalButton
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onOpLoc1
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.enums.EnumTypeList
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.inv.InvTypeList
import org.rsmod.game.type.inv.UnpackedInvType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.util.UncheckedType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dom Onion's Reward Shop (the lobby chest, Search; OSRS Wiki: Nightmare Zone, Rewards), the cache
 * interface nzone_rewards. Its cs2 draws the lists itself: Resources from enum 709, Benefits from
 * enum 814, Upgrades from the pack (enum 815: unimbued -> imbued); prices come from two server
 * invs ([NmzInvs]): exact points, else thousands. Points are nzone_rewardpoints.
 * - Resources: Buy-1/5/10/50/X (child sub = index * 2), Wiki prices; herb boxes max 15 a day.
 * - Upgrades: Imbue (child sub = pack slot * 2), Wiki prices (salve 800k, black mask / slayer
 *   helm 1.25m, suffering 725k, rings 650k, granite 500k); the ring of the gods also needs a holy
 *   wrench in the pack.
 * Not built: Benefits (potion doses go into Dominic's barrels, whose potions aren't built).
 */
class NmzRewards
@Inject
constructor(
    private val enumTypes: EnumTypeList,
    private val invTypes: InvTypeList,
    private val objTypes: ObjTypeList,
) : PluginScript() {
    /** enum 709 order: obj id -> exact price. */
    private val resources: List<Pair<Int, Int>> by lazy {
        val objs = enumObjs(RESOURCES_ENUM)
        objs.mapIndexed { i, obj -> obj to RESOURCE_PRICES.getOrElse(i) { 0 } }.filter { it.second > 0 }
    }

    /** enum 815: unimbued obj id -> imbued obj id. */
    private val upgrades: Map<Int, Int> by lazy {
        val enum = enumTypes[UPGRADES_ENUM] ?: return@lazy emptyMap()
        enum.primitiveMap.entries.mapNotNull { (k, v) -> ((k as? Int) ?: return@mapNotNull null) to ((v as? Int) ?: return@mapNotNull null) }.toMap()
    }

    override fun ScriptContext.startup() {
        onOpLoc1(NmzLocs.chest) { openShop() }
        onIfModalButton(NmzComponents.resources) { buyResource(it) }
        onIfModalButton(NmzComponents.upgrades) { imbue(it) }
        // Authored (not Wiki).
        onIfModalButton(NmzComponents.benefits) { mes("Dominic's barrels aren't stocked yet.") }
    }

    private fun enumObjs(id: Int): List<Int> {
        val enum = enumTypes[id] ?: return emptyList()
        return enum.primitiveMap.entries.sortedBy { it.key as Int }.mapNotNull { it.value as? Int }
    }

    private fun ProtectedAccess.openShop() {
        transmitPrices(player)
        invTransmit(inv)
        ifOpenMainModal(NmzInterfaces.rewards)
        ifSetEvents(NmzComponents.resources, 0..resources.size * 2, IfEvent.Op1, IfEvent.Op2, IfEvent.Op3, IfEvent.Op4, IfEvent.Op5, IfEvent.Op10)
        ifSetEvents(NmzComponents.upgrades, 0..inv.size * 2, IfEvent.Op1, IfEvent.Op10)
        ifSetEvents(NmzComponents.benefits, 0..12, IfEvent.Op1, IfEvent.Op2, IfEvent.Op3, IfEvent.Op4, IfEvent.Op5, IfEvent.Op10)
    }

    private fun ProtectedAccess.transmitPrices(player: Player) {
        // Both are Shared-scope cache invs (the cs2 reads 464 / 108): a transmitted shared inv must
        // not already sit in invMap, so a reopen stops the old copy first (CI 48073617611).
        val exact = freshShared(player, invTypes[NmzInvs.prices])
        val thousands = freshShared(player, invTypes[NmzInvs.prices_k])
        fill(exact, resources)
        // The client prices slayer helm variants as the plain helm (param 385) and the recoil
        // ring of suffering at a fixed 725: they get no slot (23 entries, the inv's 23 slots).
        val shown = upgrades.keys.sorted().filter { obj -> objTypes.types[obj]?.internalName?.let(::clientListed) == true }
        fill(thousands, shown.mapNotNull { obj -> upgradeK(obj)?.let { obj to it } })
        invTransmit(exact)
        invTransmit(thousands)
    }

    private fun ProtectedAccess.freshShared(player: Player, type: UnpackedInvType): Inventory {
        player.invMap[type]?.let { invStopTransmit(it) }
        return Inventory.create(type)
    }

    @OptIn(UncheckedType::class)
    private fun fill(inv: Inventory, prices: List<Pair<Int, Int>>) {
        for (slot in inv.indices) inv[slot] = null
        for ((slot, price) in prices.withIndex()) {
            if (slot >= inv.size) break
            inv[slot] = InvObj(price.first, price.second)
        }
    }

    private fun clientListed(name: String): Boolean =
        !(name.startsWith("slayer_helm_") || name == "zenyte_ring_enchanted_recoil")

    /** Imbue price in thousands (Template:Nightmare Zone upgrades). */
    private fun upgradeK(obj: Int): Int? {
        val name = objTypes.types[obj]?.internalName ?: return null
        return when {
            name == "crystalshard_necklace" || name == "lotr_crystalshard_necklace_upgrade" -> 800
            name.startsWith("harmless_black_mask") -> 1250
            name.startsWith("slayer_helm") -> 1250
            name.startsWith("zenyte_ring_enchanted") -> 725
            name == "granite_ring" -> 500
            name in RINGS -> 650
            else -> null
        }
    }

    private fun points(player: Player): Int = player.vars[NmzVarps.reward_points]

    private fun spend(player: Player, cost: Int) {
        VarPlayerIntMapSetter.set(player, NmzVarps.reward_points, points(player) - cost)
    }

    /* Resources */

    private suspend fun ProtectedAccess.buyResource(event: IfModalButton) {
        val index = event.comsub / 2
        val (obj, price) = resources.getOrNull(index) ?: return
        val type = objTypes.types[obj] ?: return
        val wanted =
            when (event.op) {
                IfButtonOp.Op1 -> 1
                IfButtonOp.Op2 -> 5
                IfButtonOp.Op3 -> 10
                IfButtonOp.Op4 -> 50
                IfButtonOp.Op5 -> countDialog()
                IfButtonOp.Op10 -> {
                    mes(type.desc)
                    return
                }
                else -> return
            }
        if (wanted <= 0) return
        var count = wanted
        val herbBox = type.internalName == "nzone_herbbox"
        if (herbBox) {
            val left = HERB_BOX_DAILY - herbBoxesToday(player)
            if (left <= 0) {
                // Authored (not Wiki).
                mes("You can only buy $HERB_BOX_DAILY herb boxes a day.")
                return
            }
            count = minOf(count, left)
        }
        val affordable = points(player) / price
        if (affordable <= 0) {
            // Authored (not Wiki).
            mes("You don't have enough points to buy that.")
            return
        }
        count = minOf(count, affordable)
        val stackable = type.stackable || type.certtemplate > 0
        if (!stackable) count = minOf(count, inv.freeSpace())
        if (count <= 0 || !invAdd(inv, type, count).success) {
            mes("You don't have enough inventory space.")
            return
        }
        spend(player, count * price)
        if (herbBox) {
            VarPlayerIntMapSetter.set(player, NmzVarBits.herbboxes, herbBoxesToday(player) + count)
        }
    }

    /** Herb boxes bought today (nzone_herbboxes_purchased, reset when the UTC day changes). */
    private fun herbBoxesToday(player: Player): Int {
        val today = LocalDate.now(ZoneOffset.UTC).toEpochDay().toInt()
        if (player.vars[NmzVarps.herbbox_day] != today) {
            VarPlayerIntMapSetter.set(player, NmzVarps.herbbox_day, today)
            VarPlayerIntMapSetter.set(player, NmzVarBits.herbboxes, 0)
        }
        return player.vars[NmzVarBits.herbboxes]
    }

    /* Upgrades */

    @OptIn(UncheckedType::class)
    private fun ProtectedAccess.imbue(event: IfModalButton) {
        val slot = event.comsub / 2
        val held = inv[slot] ?: return
        val type = objTypes.types[held.id] ?: return
        if (event.op == IfButtonOp.Op10) {
            mes(type.desc)
            return
        }
        if (event.op != IfButtonOp.Op1) return
        val imbued = upgrades[held.id] ?: return
        val cost = (upgradeK(held.id) ?: return) * 1000
        if (held.id == objTypes[NmzObjs.rotg].id && inv.objs.none { it?.id == objTypes[NmzObjs.holy_wrench].id }) {
            // Authored (not Wiki).
            mes("You need a holy wrench in your inventory to imbue the ring of the gods.")
            return
        }
        if (points(player) < cost) {
            // Authored (not Wiki).
            mes("You need $cost points to imbue that.")
            return
        }
        val into = objTypes.types[imbued] ?: return
        inv[slot] = InvObj(into.id, held.count)
        spend(player, cost)
        // Authored (not Wiki).
        mes("Dominic imbues your ${type.name}.")
    }

    private fun Inventory.freeSpace(): Int = objs.count { it == null }

    internal companion object {
        const val RESOURCES_ENUM = 709
        const val UPGRADES_ENUM = 815
        const val HERB_BOX_DAILY = 15

        /**
         * Wiki prices in enum 709 order: flax, bucket of sand, seaweed, supercompost (4), air /
         * water / earth / fire runes, rune essence, pure essence, herb box, vial of water, scroll
         * of redirection.
         */
        val RESOURCE_PRICES = listOf(75, 200, 200, 5000, 25, 25, 25, 25, 60, 70, 9500, 145, 775)

        val RINGS =
            setOf("seer_ring", "ranger_ring", "warrior_ring", "berzerker_ring", "rotg", "heavy_ring", "sharp_ring")
    }
}

