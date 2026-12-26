package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import org.rsmod.api.player.events.BossEntryOverrides
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Temporary, until Dragon Slayer II opens: the way to Vorkath (content/bosses specs/vorkath.toml) for every player,
 * without the quest. All of it goes when the quest opens and its own travel and Vorkath's quest gate come back.
 * - Torfinn's "Ungael" and "Rellekka" (op3) where the cache shows them (his travel and collect forms), both ways.
 * - Anyone else's Talk-to with Torfinn (no quest wants them) offers the trip, one Authored line and an option; on
 *   Ungael his Talk-to offers the way back the same way. The Fremennik boat on Ungael (Travel) goes back too.
 * - No fee (no entry costs), and no quest var is written: the quest's own Torfinn talk, its arrival and its Vorkath
 *   are Ds2Ungael's and run as before while the quest wants the player.
 * - A player in the quest between Brundt's word and Vorkath's defeat (`ds2_frem` 10 until 30) is refused at the ice
 *   chunks (the boss arena's entry), one Authored line: the quest's own Vorkath waits for them there.
 */
class VorkathTravel @Inject constructor(private val npcTypes: NpcTypeList) : PluginScript() {
    override fun ScriptContext.startup() {
        with(QuestTalk) {
            for (torfinn in VorkathTravelNpcs.rellekka) default(npcTypes, torfinn) { offerUngael(it) }
            for (torfinn in VorkathTravelNpcs.ungael) default(npcTypes, torfinn) { offerRellekka(it) }
        }
        for (torfinn in VorkathTravelNpcs.rellekkaTravel) onOpNpc3(torfinn) { toUngael() }
        for (torfinn in VorkathTravelNpcs.ungael) onOpNpc3(torfinn) { toRellekka() }
        onOpLoc1(VorkathTravelLocs.boat) { toRellekka() }
        BossEntryOverrides[VORKATH] = {
            if (player.vars[Ds2UngaelVarBits.frem] in Ds2Ungael.TALKED until Ds2Ungael.DEFEATED) {
                mes("Vorkath is waiting for you on the island; your quest comes first.") // Authored (not Wiki).
                true
            } else {
                false
            }
        }
    }

    private suspend fun ProtectedAccess.offerUngael(npc: Npc) {
        var go = false
        startDialogue(npc) {
            chatNpc(neutral, "I can sail you to Ungael, if you want to face the dragon there.") // Authored (not Wiki).
            go = choice2("Take me to Ungael.", true, "Not now.", false) // Authored (not Wiki).
        }
        if (go) toUngael()
    }

    private suspend fun ProtectedAccess.offerRellekka(npc: Npc) {
        var go = false
        startDialogue(npc) {
            chatNpc(neutral, "Ready to sail back to Rellekka?") // Authored (not Wiki).
            go = choice2("Yes, take me back.", true, "Not yet.", false) // Authored (not Wiki).
        }
        if (go) toRellekka()
    }

    private fun ProtectedAccess.toUngael() = telejump(Ds2Ungael.ARRIVAL)

    private fun ProtectedAccess.toRellekka() = telejump(Ds2Ungael.RELLEKKA)

    private companion object {
        /** specs/vorkath.toml's key. */
        const val VORKATH = "vorkath"
    }
}

internal object VorkathTravelNpcs : NpcReferences() {
    private val noTravel = find("torfinn_no_travel")
    private val travelRellekka = find("torfinn_travel_rellekka")
    private val collectRellekka = find("torfinn_collect_rellekka")
    private val travelUngael = find("torfinn_travel_ungael")
    private val collectUngael = find("torfinn_collect_ungael")

    /** Torfinn on the Rellekka docks, each form the cache shows. */
    val rellekka = listOf(noTravel, travelRellekka, collectRellekka)
    /** His forms with "Ungael" (op3). */
    val rellekkaTravel = listOf(travelRellekka, collectRellekka)
    /** Torfinn on Ungael, each form; each has "Rellekka" (op3). */
    val ungael = listOf(travelUngael, collectUngael)
}

internal object VorkathTravelLocs : LocReferences() {
    val boat = find("ungael_boat")
}
