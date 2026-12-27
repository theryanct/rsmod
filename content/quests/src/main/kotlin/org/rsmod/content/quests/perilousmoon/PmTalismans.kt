package org.rsmod.content.quests.perilousmoon

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.config.refs.invs
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList

/**
 * Chapter 6's talismans (12 -> 17), the parts the spec can't say:
 * - `hook:pm_enchant` (Nahta's "Actually, I've been sent by Attala.", 15 -> 16): the earth and water talismans become
 *   enchanted ones; without both the Transcript's "misplaced them" branch plays (its condition: still 15);
 * - `hook:pm_infuse` (the blacksmith's "Can you help?", 16 -> 17): the enchanted ones become infused, the same way;
 * - the reclaims (Nahta at 16, the blacksmith at 17): `pm_lost_*` say which of the pair the player no longer has
 *   anywhere (inventory, worn or bank), `pm_regive` hands back only those, and only when there is room for all of them.
 *   So a lost, dropped or destroyed talisman can always be had again, never a second one.
 *
 * Swapping happens at the option, before the lines that tell it, so a chat closed after it keeps the stage it reached.
 * The plain talismans are not replaced (Transcript: Attala, "you'll need to find some more yourself"); both drop
 * from monsters across the world.
 */
@Singleton
class PmTalismans @Inject constructor(private val objTypes: ObjTypeList) {
    fun QuestSpecHooks.talismanHooks() {
        action("pm_enchant") { swap(PerilousMoons.NAHTA, PmTalismanObjs.plain, PmTalismanObjs.enchanted) }
        action("pm_infuse") { swap(PerilousMoons.BLACKSMITH, PmTalismanObjs.enchanted, PmTalismanObjs.infused) }
        predicate("pm_lost_any") { missing(it).isNotEmpty() }
        predicate("pm_lost_one") { missing(it).size == 1 }
        predicate("pm_lost_both") { missing(it).size == 2 }
        predicate("pm_no_room") { it.inv.freeSpace() < missing(it).size }
        predicate("pm_regive_earth") { roomFor(it) && pair(it)?.first in missing(it) }
        predicate("pm_regive_water") { roomFor(it) && pair(it)?.second in missing(it) }
        action("pm_regive") { regive() }
    }

    private fun ProtectedAccess.swap(at: Int, from: Pair<ObjType, ObjType>, to: Pair<ObjType, ObjType>) {
        if (player.questState(PERILOUS_MOONS) != at) return
        if (invTotal(inv, from.first) == 0 || invTotal(inv, from.second) == 0) return
        invDel(inv, from.first, 1)
        invDel(inv, from.second, 1)
        invAdd(inv, to.first, 1)
        invAdd(inv, to.second, 1)
        player.setQuestState(PERILOUS_MOONS, at + 1)
    }

    private fun ProtectedAccess.regive() {
        val lost = missing(player)
        if (lost.isEmpty() || inv.freeSpace() < lost.size) return
        for (obj in lost) invAdd(inv, obj, 1)
    }

    /** The pair the player should hold now: enchanted while going to the blacksmith, infused for the search (17-18). */
    private fun pair(player: Player): Pair<ObjType, ObjType>? =
        when (player.questState(PERILOUS_MOONS)) {
            PerilousMoons.BLACKSMITH -> PmTalismanObjs.enchanted
            PerilousMoons.SEARCH, PerilousMoons.EYATLALLI_FOUND -> PmTalismanObjs.infused
            else -> null
        }

    /** Earth first, then water: the ones of the pair the player has nowhere. */
    private fun missing(player: Player): List<ObjType> {
        val (earth, water) = pair(player) ?: return emptyList()
        return listOf(earth, water).filter { owned(player, it) == 0 }
    }

    private fun roomFor(player: Player): Boolean = player.inv.freeSpace() >= missing(player).size

    private fun owned(player: Player, obj: ObjType): Int {
        val type = objTypes[obj]
        return player.inv.count(type) + player.worn.count(type) + (player.invMap[invs.bank]?.count(type) ?: 0)
    }
}

internal object PmTalismanObjs : ObjReferences() {
    private val earth = find("earth_talisman")
    private val water = find("water_talisman")
    private val enchanted_earth = find("enchanted_earth_talisman")
    private val enchanted_water = find("enchanted_water_talisman")
    private val infused_earth = find("infused_earth_talisman")
    private val infused_water = find("infused_water_talisman")

    /** Earth, then water. */
    val plain: Pair<ObjType, ObjType>
        get() = earth to water
    val enchanted: Pair<ObjType, ObjType>
        get() = enchanted_earth to enchanted_water
    val infused: Pair<ObjType, ObjType>
        get() = infused_earth to infused_water
}
