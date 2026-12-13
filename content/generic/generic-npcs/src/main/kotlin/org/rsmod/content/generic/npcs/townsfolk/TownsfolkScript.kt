package org.rsmod.content.generic.npcs.townsfolk

import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpNpc1
import org.rsmod.game.type.npc.NpcType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Talk-to for unnamed townsfolk that the OSRS Wiki gives a dialogue pool of their own. Binds op1
 * only, and only for types no other script (e.g. a quest) has bound already.
 */
class TownsfolkScript : PluginScript() {
    override fun ScriptContext.startup() {
        talkTo(townsfolk_npcs.citizensCamTorum) { citizenCamTorum() }
        talkTo(townsfolk_npcs.citizensAldarin) { citizenAldarin() }
        talkTo(townsfolk_npcs.guardsCamTorumMistrock) { guardCamTorumMistrock() }
        talkTo(townsfolk_npcs.citizensVarlamore) { citizenVarlamore() }
        talkTo(townsfolk_npcs.farmersVarlamore) { farmerVarlamore() }
        talkTo(townsfolk_npcs.gnomes) { gnome() }
        talkTo(townsfolk_npcs.childrenVarlamore) { childVarlamore() }
        talkTo(townsfolk_npcs.citizensMistrock) { citizenMistrock() }
        talkTo(townsfolk_npcs.childrenCamTorum) { childCamTorum() }
        talkTo(townsfolk_npcs.childrenMistrock) { childMistrock() }
        talkTo(townsfolk_npcs.warrensCitizens) { warrensCitizen() }
        talkTo(townsfolk_npcs.westArdougneCurseKingMan) { westArdougneCurseKingMan() }
        talkTo(townsfolk_npcs.dorgeshKaanGuards) { dorgeshKaanGuard() }
        talkTo(townsfolk_npcs.westArdougneChild) { westArdougneChild() }
        talkTo(townsfolk_npcs.musaPointMan) { musaPointMan() }
        talkTo(townsfolk_npcs.eastArdougneWoman) { eastArdougneWoman() }
        talkTo(townsfolk_npcs.farmerTalTeklan) { farmerTalTeklan() }
    }

    private fun ScriptContext.talkTo(types: List<NpcType>, pool: suspend Dialogue.() -> Unit) {
        for (type in types) {
            if (false && !isNpcOpBound(type, 1)) {
                onOpNpc1(type) { startDialogue(it.npc) { pool() } }
            }
        }
    }
}
