package org.rsmod.content.skills.crafting

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.ui.ifSetObj
import org.rsmod.api.player.ui.ifSetText
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Tanners' "Trade" (OSRS Wiki "Tanner"): the tanning interface (324), slots a-h in the Wiki order
 * with the Wiki prices: soft leather 1, hard leather 3, snakeskin 15 (snake hide) / 20 (swamp
 * snake hide), green/blue/red/black dragon leather 20 each. Tanning is instant; it tans as many
 * hides as asked for that the player has and can pay for. Ellis (Al Kharid), the Crafting Guild
 * tanner, Sbott (Canifis), Eodan (Hosidius, "Tan-hides") and the Auburnvale tanner.
 */
class Tanning : PluginScript() {
    override fun ScriptContext.startup() {
        for (npc in TanningNpcs.all) {
            if (!isNpcOpBound(npc, 3)) onOpNpc3(npc) { open() }
        }
        for ((index, slot) in TanningData.slots.withIndex()) {
            val comps = TanningComponents.slots[index]
            onIfModalButton(comps.one) { tan(slot, 1) }
            onIfModalButton(comps.five) { tan(slot, 5) }
            onIfModalButton(comps.all) { tan(slot, Int.MAX_VALUE) }
            onIfModalButton(comps.x) { tan(slot, countDialog()) }
        }
    }

    private fun ProtectedAccess.open() {
        ifOpenMainModal(TanningInterfaces.tanner)
        for ((index, slot) in TanningData.slots.withIndex()) {
            val comps = TanningComponents.slots[index]
            player.ifSetObj(comps.model, slot.leather, MODEL_ZOOM)
            player.ifSetText(comps.text, slot.name)
            val coins = if (slot.price == 1) "1 coin" else "${slot.price} coins"
            player.ifSetText(comps.price, coins)
        }
    }

    private fun ProtectedAccess.tan(slot: TanningData.Slot, requested: Int) {
        if (requested <= 0) return
        val hides = invTotal(inv, slot.hide)
        if (hides == 0) {
            mes("You don't have any of those hides to tan.") // Authored.
            return
        }
        val affordable = invTotal(inv, TanningObjs.coins) / slot.price
        if (affordable == 0) {
            mes("You haven't got enough coins to pay for ${slot.name.lowercase()}.") // Authored.
            return
        }
        val count = minOf(requested, hides, affordable)
        if (invDel(inv, TanningObjs.coins, count * slot.price).failure) return
        invDel(inv, slot.hide, count)
        invAdd(inv, slot.leather, count)
        mes(if (count == 1) "The tanner tans your hide." else "The tanner tans $count hides for you.") // Authored.
    }

    private companion object {
        const val MODEL_ZOOM = 250
    }
}

internal object TanningData {
    class Slot(val hide: ObjType, val leather: ObjType, val price: Int, val name: String)

    val slots: List<Slot> by lazy {
        val o = TanningObjs
        listOf(
            Slot(o.cow_hide, o.leather, 1, "Soft leather"),
            Slot(o.cow_hide, o.hard_leather, 3, "Hard leather"),
            Slot(o.snake_hide, o.snake_skin, 15, "Snakeskin"),
            Slot(o.swamp_snake_hide, o.snake_skin, 20, "Snakeskin"),
            Slot(o.dragonhide_green, o.dragon_leather, 20, "Green d'hide"),
            Slot(o.dragonhide_blue, o.dragon_leather_blue, 20, "Blue d'hide"),
            Slot(o.dragonhide_red, o.dragon_leather_red, 20, "Red d'hide"),
            Slot(o.dragonhide_black, o.dragon_leather_black, 20, "Black d'hide"),
        )
    }
}

internal object TanningObjs : ObjReferences() {
    val coins = find("coins")
    val cow_hide = find("cow_hide")
    val leather = find("leather")
    val hard_leather = find("hard_leather")
    val snake_hide = find("village_snake_hide")
    val swamp_snake_hide = find("templetrek_swamp_snake_hide")
    val snake_skin = find("village_snake_skin")
    val dragonhide_green = find("dragonhide_green")
    val dragonhide_blue = find("dragonhide_blue")
    val dragonhide_red = find("dragonhide_red")
    val dragonhide_black = find("dragonhide_black")
    val dragon_leather = find("dragon_leather")
    val dragon_leather_blue = find("dragon_leather_blue")
    val dragon_leather_red = find("dragon_leather_red")
    val dragon_leather_black = find("dragon_leather_black")
}

internal object TanningNpcs : NpcReferences() {
    val all =
        listOf(
            find("ellis_tanner"),
            find("tanner"),
            find("werewolftanner"),
            find("hosdun_eodan"),
            find("auburn_tanner"),
        )
}

internal object TanningInterfaces : InterfaceReferences() {
    val tanner = find("tanner")
}

internal object TanningComponents : ComponentReferences() {
    class SlotComponents(
        val model: ComponentType,
        val text: ComponentType,
        val price: ComponentType,
        val one: ComponentType,
        val five: ComponentType,
        val x: ComponentType,
        val all: ComponentType,
    )

    val slots: List<SlotComponents> =
        ('a'..'h').map {
            SlotComponents(
                model = find("tanner:tanning_${it}_model"),
                text = find("tanner:tanning_${it}_text"),
                price = find("tanner:tanning_${it}_price"),
                one = find("tanner:tanning_${it}_1"),
                five = find("tanner:tanning_${it}_5"),
                x = find("tanner:tanning_${it}_x"),
                all = find("tanner:tanning_${it}_all"),
            )
        }
}
