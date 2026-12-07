package org.rsmod.content.skills.crafting

import jakarta.inject.Inject
import java.util.WeakHashMap
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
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
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Tanners' "Trade" (OSRS Wiki "Tanner"): the tanning interface (324), an if1 interface whose "Tan
 * 1/5/X/All" text buttons (buttontype 1, four stacked per slot) arrive as If1Button and are
 * dispatched as modal button events. Slots a-d (top row): soft leather, hard leather, snakeskin
 * (snake hide), snakeskin (swamp snake hide); e-h: green/blue/red/black dragon leather. Prices are
 * per tanner (Wiki "Tanner" price columns): Ellis (Al Kharid) and the Crafting Guild tanner
 * 1/3/15/20/20; Sbott (Canifis) and Chouani (Auburnvale) 2/5/25/45/45; Eodan (Forthos, "Tan-hides")
 * 10/30/200/150/200, each Kourend & Kebos Diary tier taking off a fifth (Wiki "Eodan"; read from
 * the kourend_*_reward varbits, so the base prices until diaries exist). Tanning is instant: it
 * tans as many hides as asked for that the player has and can pay for, then closes the interface.
 * Mary (Kebos Lowlands) is Getting Ahead's.
 */
class Tanning @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    /** The price table of the tanner whose interface the player has open (buttons are global). */
    private val openPrices = WeakHashMap<Player, IntArray>()
    /** The tanner whose interface the player has open (Sbott counts for Morytania Easy). */
    private val openTanner = WeakHashMap<Player, NpcType>()

    override fun ScriptContext.startup() {
        for ((npc, tier) in TanningNpcs.tiers) {
            if (!isNpcOpBound(npc, 3)) onOpNpc3(npc) { open(tier, npc) }
        }
        for ((index, slot) in TanningData.slots.withIndex()) {
            val comps = TanningComponents.slots[index]
            onIfModalButton(comps.one) { tan(index, slot, 1) }
            onIfModalButton(comps.five) { tan(index, slot, 5) }
            onIfModalButton(comps.all) { tan(index, slot, Int.MAX_VALUE) }
            onIfModalButton(comps.x) { tan(index, slot, countDialog()) }
        }
    }

    private fun ProtectedAccess.open(tier: TanningData.Tier, tanner: NpcType) {
        val prices = TanningData.prices(tier, diaryTiers())
        openPrices[player] = prices
        openTanner[player] = tanner
        ifOpenMainModal(TanningInterfaces.tanner)
        for ((index, slot) in TanningData.slots.withIndex()) {
            val comps = TanningComponents.slots[index]
            player.ifSetObj(comps.model, slot.leather, MODEL_ZOOM)
            player.ifSetText(comps.text, slot.name)
            val price = prices[index]
            player.ifSetText(comps.price, if (price == 1) "1 coin" else "$price coins")
        }
    }

    private fun ProtectedAccess.diaryTiers(): Int =
        TanningVarBits.kourend_rewards.count { player.vars[it] != 0 }

    private fun ProtectedAccess.tan(index: Int, slot: TanningData.Slot, requested: Int) {
        if (requested <= 0) return
        val price = openPrices[player]?.get(index) ?: TanningData.STANDARD[index]
        val hides = invTotal(inv, slot.hide)
        if (hides == 0) {
            mes("You don't have any of those hides to tan.") // Authored.
            return
        }
        val affordable = invTotal(inv, TanningObjs.coins) / price
        if (affordable == 0) {
            mes("You haven't got enough coins to pay for ${slot.name.lowercase()}.") // Authored.
            return
        }
        val count = minOf(requested, hides, affordable)
        if (invDel(inv, TanningObjs.coins, count * price).failure) return
        invDel(inv, slot.hide, count)
        invAdd(inv, slot.leather, count)
        ifClose()
        // Morytania Easy: "Have Sbott in Canifis tan something for you."
        if (openTanner[player]?.let { it.id == TanningNpcs.sbott.id } == true) {
            diaries.complete(player, DiaryTask.MorytaniaSbott)
        }
        mes(
            if (count == 1) "The tanner tans your hide."
            else "The tanner tans $count hides for you."
        ) // Authored.
        if (count < minOf(requested, hides)) {
            mes("You haven't got enough coins to pay for any more.") // Authored.
        }
    }

    private companion object {
        const val MODEL_ZOOM = 250
    }
}

internal object TanningData {
    class Slot(val hide: ObjType, val leather: ObjType, val name: String)

    enum class Tier {
        Standard,
        Premium,
        Eodan,
    }

    /** Wiki "Tanner" price columns, slots a-h. */
    val STANDARD = intArrayOf(1, 3, 15, 20, 20, 20, 20, 20)
    val PREMIUM = intArrayOf(2, 5, 25, 45, 45, 45, 45, 45)
    /** Wiki "Eodan", no diary; each completed Kourend & Kebos tier takes off a fifth of this. */
    val EODAN = intArrayOf(10, 30, 200, 150, 200, 200, 200, 200)

    fun prices(tier: Tier, diaryTiers: Int = 0): IntArray =
        when (tier) {
            Tier.Standard -> STANDARD
            Tier.Premium -> PREMIUM
            Tier.Eodan -> IntArray(EODAN.size) { EODAN[it] * (5 - diaryTiers.coerceIn(0, 4)) / 5 }
        }

    val slots: List<Slot> by lazy {
        val o = TanningObjs
        listOf(
            Slot(o.cow_hide, o.leather, "Soft leather"),
            Slot(o.cow_hide, o.hard_leather, "Hard leather"),
            Slot(o.snake_hide, o.snake_skin, "Snakeskin"),
            Slot(o.swamp_snake_hide, o.snake_skin, "Snakeskin"),
            Slot(o.dragonhide_green, o.dragon_leather, "Green d'hide"),
            Slot(o.dragonhide_blue, o.dragon_leather_blue, "Blue d'hide"),
            Slot(o.dragonhide_red, o.dragon_leather_red, "Red d'hide"),
            Slot(o.dragonhide_black, o.dragon_leather_black, "Black d'hide"),
        )
    }
}

object TanningObjs : ObjReferences() {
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
    private val ellis = find("ellis_tanner")
    private val crafting_guild = find("tanner")
    val sbott = find("werewolftanner")
    private val eodan = find("hosdun_eodan")
    private val chouani = find("auburn_tanner")

    val tiers: List<Pair<NpcType, TanningData.Tier>> =
        listOf(
            ellis to TanningData.Tier.Standard,
            crafting_guild to TanningData.Tier.Standard,
            sbott to TanningData.Tier.Premium,
            eodan to TanningData.Tier.Eodan,
            chouani to TanningData.Tier.Premium,
        )
}

internal object TanningVarBits : VarBitReferences() {
    val kourend_rewards =
        listOf(
            find("kourend_easy_reward"),
            find("kourend_medium_reward"),
            find("kourend_hard_reward"),
            find("kourend_elite_reward"),
        )
}

object TanningInterfaces : InterfaceReferences() {
    val tanner = find("tanner")
}

object TanningComponents : ComponentReferences() {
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
