package org.rsmod.content.generic.locs.transports

import jakarta.inject.Inject
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.game.type.varp.VarpTypeList

/**
 * The rules a loc transport row is used by: its gates (quests, vars, held items) and fare, its skill levels, then its
 * fare taken. [TransportFallback] and [BankStones] both go by them.
 */
internal class TransportRules
@Inject
constructor(
    private val statTypes: StatTypeList,
    private val objTypes: ObjTypeList,
    private val varBitTypes: VarBitTypeList,
    private val varpTypes: VarpTypeList,
) {
    /** Whether every gate of [row] holds for [player] and its fare is in the inventory. */
    fun passes(player: Player, row: LocTransport): Boolean {
        val questGates = player.isFeatureOn(Feature.QuestGates)
        for (gate in row.gates) {
            if (gate.questDerived && !questGates) continue
            val ok =
                when (gate) {
                    is TransportGate.QuestDone ->
                        TransportQuests[gate.name]?.let { it.state(player) >= it.complete } == true
                    is TransportGate.QuestStage ->
                        TransportQuests[gate.name]?.let { gate.cmp.test(it.state(player), gate.value) } == true
                    is TransportGate.VarBit ->
                        varBitTypes[gate.id]?.let { gate.cmp.test(player.vars[it], gate.value) } == true
                    is TransportGate.Varp ->
                        varpTypes[gate.id]?.let { gate.cmp.test(player.vars[it], gate.value) } == true
                    is TransportGate.Held -> held(player.inv, gate.ids) + held(player.worn, gate.ids) >= gate.count
                    TransportGate.Never -> false
                }
            if (!ok) return false
        }
        val fare = row.fare ?: return true
        return held(player.inv, setOf(fare.obj)) >= fare.count
    }

    /** The line for the first skill level of [row] the player is short of, or null when they have them all. */
    fun ProtectedAccess.skillRefusal(row: LocTransport): String? {
        for ((level, skill) in row.skills) {
            val stat = statTypes.types.values.firstOrNull { it.displayName.equals(skill, ignoreCase = true) }
            if (stat != null && stat(stat) < level) {
                val article = if (stat.displayName.first().lowercaseChar() in "aeiou") "an" else "a"
                return "You need $article ${stat.displayName} level of $level to do that."
            }
        }
        return null
    }

    /** Takes [row]'s fare from the inventory; false when it can't be taken (the row is then not used). */
    fun ProtectedAccess.takeFare(row: LocTransport): Boolean {
        val fare = row.fare ?: return true
        val coins = objTypes[fare.obj] ?: return false
        return invDel(player.inv, coins, fare.count).success
    }

    private fun held(inv: Inventory, ids: Set<Int>): Int = inv.objs.sumOf { if (it != null && it.id in ids) it.count else 0 }
}
