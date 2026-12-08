package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.events.interact.HeldEquipEvents
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Varrock Hard content that had no home elsewhere.
 * - Asyff's Fur Clothing (Wiki "Fancy Clothes Store", Custom Fur Clothing: the 20 Hunter garments,
 *   their furs and coin fees). Simplified: a menu of the garments whose furs the player carries
 *   stands in for the interface. Messages are Authored.
 * - Varrock Hard: "Trade furs with the Fancy Dress Seller for a spottier cape and equip it."
 *   (equipping a spottier cape completes it; its 66 Hunter is the cape's own wear requirement).
 */
class VarrockHardScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private class FurClothing(val product: String, val label: String, val furs: List<Pair<String, Int>>, val coins: Int)

    override fun ScriptContext.startup() {
        onNpcOpLabel(npcTypes, VarrockHardNpcs.asyff, "Fur Clothing") { furClothing() }
        onEvent<HeldEquipEvents.WearposChange> { equipped(player, wearpos, objType) }
    }

    private suspend fun ProtectedAccess.furClothing() {
        val offer = CLOTHING.filter { c -> c.furs.all { (fur, _) -> invTotal(inv, obj(fur)) > 0 } }
        if (offer.isEmpty()) {
            mes("Asyff can make hunting clothes from kebbit, weasel, devil and big cat furs.") // Authored.
            return
        }
        val labels = offer.map { c -> "${c.label} (${c.furs.joinToString(" + ") { (f, n) -> "$n ${objTypes[obj(f)].name.lowercase()}" }}, ${c.coins} coins)" }
        val picked = menu("What would you like made?", hotkeys = false, choices = labels + "Nothing")
        val choice = offer.getOrNull(picked) ?: return
        if (choice.furs.any { (f, n) -> invTotal(inv, obj(f)) < n }) {
            mes("You don't have enough fur for that.") // Authored.
            return
        }
        if (invTotal(inv, obj("coins")) < choice.coins) {
            mes("You need ${choice.coins} coins for that.") // Authored.
            return
        }
        for ((f, n) in choice.furs) invDel(inv, obj(f), n)
        if (choice.coins > 0) invDel(inv, obj("coins"), choice.coins)
        invAdd(inv, obj(choice.product))
        mes("Asyff makes you a ${choice.label.lowercase()}.") // Authored.
    }

    private fun equipped(player: Player, wearpos: Wearpos, type: UnpackedObjType) {
        if (wearpos != Wearpos.Back || type.id != obj("hunting_lighter_cape").id) return
        // WearposChange also fires on unequip: credit only a cape that is now worn.
        if (player.worn[Wearpos.Back.slot]?.id != type.id) return
        diaries.complete(player, DiaryTask.VarrockSpottierCape)
    }

    private fun obj(name: String): ObjType = VarrockHardObjs.byName.getValue(name)

    private companion object {
        /** Wiki "Fancy Clothes Store" Custom Fur Clothing (product, furs, coins). */
        val CLOTHING =
            listOf(
            FurClothing("hunting_camoflauge_robe_polar", "Polar camo top", listOf("huntingbeast_polar_fur" to 2), 20),
            FurClothing("hunting_trousers_polar", "Polar camo legs", listOf("huntingbeast_polar_fur" to 2), 20),
            FurClothing("hunting_camoflauge_robe_wood", "Wood camo top", listOf("huntingbeast_woodland_fur" to 2), 20),
            FurClothing("hunting_trousers_wood", "Wood camo legs", listOf("huntingbeast_woodland_fur" to 2), 20),
            FurClothing("hunting_camoflauge_robe_jungle", "Jungle camo top", listOf("huntingbeast_jungle_fur" to 2), 20),
            FurClothing("hunting_trousers_jungle", "Jungle camo legs", listOf("huntingbeast_jungle_fur" to 2), 20),
            FurClothing("hunting_camoflauge_robe_desert", "Desert camo top", listOf("huntingbeast_desert_fur" to 2), 20),
            FurClothing("hunting_trousers_desert", "Desert camo legs", listOf("huntingbeast_desert_fur" to 2), 20),
            FurClothing("hunting_hat_jaguar", "Larupia hat", listOf("hunting_fur_jaguar_perfect" to 1), 500),
            FurClothing("hunting_torso_jaguar", "Larupia top", listOf("hunting_fur_jaguar_perfect" to 1, "hunting_fur_jaguar_shabby" to 1), 100),
            FurClothing("hunting_trousers_jaguar", "Larupia legs", listOf("hunting_fur_jaguar_perfect" to 1, "hunting_fur_jaguar_shabby" to 1), 100),
            FurClothing("hunting_hat_leopard", "Graahk headdress", listOf("hunting_fur_leopard_perfect" to 1), 750),
            FurClothing("hunting_torso_leopard", "Graahk top", listOf("hunting_fur_leopard_perfect" to 1, "hunting_fur_leopard_shabby" to 1), 150),
            FurClothing("hunting_trousers_leopard", "Graahk legs", listOf("hunting_fur_leopard_perfect" to 1, "hunting_fur_leopard_shabby" to 1), 150),
            FurClothing("hunting_hat_tiger", "Kyatt hat", listOf("hunting_fur_tiger_perfect" to 1), 1000),
            FurClothing("hunting_torso_tiger", "Kyatt top", listOf("hunting_fur_tiger_perfect" to 1, "hunting_fur_tiger_shabby" to 1), 200),
            FurClothing("hunting_trousers_tiger", "Kyatt legs", listOf("hunting_fur_tiger_perfect" to 1, "hunting_fur_tiger_shabby" to 1), 200),
            FurClothing("hunting_silent_gloves", "Gloves of silence", listOf("huntingbeast_silent_fur" to 2), 600),
            FurClothing("hunting_light_cape", "Spotted cape", listOf("huntingbeast_speedy_fur" to 2), 400),
            FurClothing("hunting_lighter_cape", "Spottier cape", listOf("huntingbeast_speedy2_fur" to 2), 800),
            )
    }
}

internal object VarrockHardNpcs : NpcReferences() {
    val asyff = find("tailorp")
}

internal object VarrockHardObjs : ObjReferences() {
    val byName: Map<String, ObjType> = listOf(
        "coins",
        "hunting_camoflauge_robe_desert",
        "hunting_camoflauge_robe_jungle",
        "hunting_camoflauge_robe_polar",
        "hunting_camoflauge_robe_wood",
        "hunting_fur_jaguar_perfect",
        "hunting_fur_jaguar_shabby",
        "hunting_fur_leopard_perfect",
        "hunting_fur_leopard_shabby",
        "hunting_fur_tiger_perfect",
        "hunting_fur_tiger_shabby",
        "hunting_hat_jaguar",
        "hunting_hat_leopard",
        "hunting_hat_tiger",
        "hunting_light_cape",
        "hunting_lighter_cape",
        "hunting_silent_gloves",
        "hunting_torso_jaguar",
        "hunting_torso_leopard",
        "hunting_torso_tiger",
        "hunting_trousers_desert",
        "hunting_trousers_jaguar",
        "hunting_trousers_jungle",
        "hunting_trousers_leopard",
        "hunting_trousers_polar",
        "hunting_trousers_tiger",
        "hunting_trousers_wood",
        "huntingbeast_desert_fur",
        "huntingbeast_jungle_fur",
        "huntingbeast_polar_fur",
        "huntingbeast_silent_fur",
        "huntingbeast_speedy2_fur",
        "huntingbeast_speedy_fur",
        "huntingbeast_woodland_fur",
    ).associateWith { find(it) }
}
