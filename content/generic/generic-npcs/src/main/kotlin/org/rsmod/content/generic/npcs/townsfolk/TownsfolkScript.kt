package org.rsmod.content.generic.npcs.townsfolk

import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpNpc1
import org.rsmod.content.generic.npcs.person.personDialogue
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.map.CoordGrid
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
        talkToSpawn(townsfolk_npcs.varrockMen) { npc -> varrockMan(npc) }
        talkToSpawn(townsfolk_npcs.faladorMen) { npc -> faladorMan(npc) }
        talkTo(townsfolk_npcs.guardsDarkfrost) { guardDarkfrost() }
        // Guard_(Burthorpe).wiki L53: {{mes|The guard won't talk whilst on duty.}}
        talkToSpawn(townsfolk_npcs.guardsBurthorpe) { mes("The guard won't talk whilst on duty.") }
    }

    private fun ScriptContext.talkTo(types: List<NpcType>, pool: suspend Dialogue.() -> Unit) =
        talkToSpawn(types) { npc -> startDialogue(npc) { pool() } }

    private fun ScriptContext.talkToSpawn(
        types: List<NpcType>,
        talk: suspend ProtectedAccess.(Npc) -> Unit,
    ) {
        for (type in types) {
            if (!isNpcOpBound(type, 1)) {
                onOpNpc1(type) { talk(it.npc) }
            }
        }
    }

    /** The suited man upstairs in the Blue Moon Inn or Jolly Boar Inn; elsewhere a plain Man. */
    private suspend fun ProtectedAccess.varrockMan(npc: Npc) {
        if (npc.spawnCoords in DRUNK_SUITED_MEN) {
            startDialogue(npc) { drunkSuitedMan() }
        } else {
            personDialogue(npc)
        }
    }

    /** The two Falador house men; the third Falador spawn (2959,3307) is a plain Man. */
    private suspend fun ProtectedAccess.faladorMan(npc: Npc) {
        when (npc.spawnCoords) {
            FANCILY_CLAD_MAN -> startDialogue(npc) { fancilyCladMan() }
            PINK_CAP_MAN -> startDialogue(npc) { pinkCapMan() }
            else -> personDialogue(npc)
        }
    }

    private companion object {
        /*
         * Man.wiki LocLine 'Varrock (1st floor)': 3234,3385 / 3231,3399 / 3231,3395 / 3277,3495
         * (= the level-1 varrock_man1 spawns in world-spawns npcs.toml). Inside the Blue Moon
         * Inn.wiki polygon (x 3216-3234, y 3393-3404): 3231,3395 and 3231,3399; inside the Jolly
         * Boar Inn.wiki polygon (x 3272-3289, y 3486-3507): 3277,3495. 3234,3385 is south of the
         * inn and stays a plain Man, as do the ground-floor spawns.
         */
        val DRUNK_SUITED_MEN =
            setOf(CoordGrid(3231, 3395, 1), CoordGrid(3231, 3399, 1), CoordGrid(3277, 3495, 1))

        /*
         * Man.wiki LocLine 'Falador': 3029,3352 / 3047,3365 / 2959,3307 (= the falador_man2 and
         * falador_man3 spawns). 3029,3352 (falador_man2) is south-east of the Falador Park.wiki
         * polygon (its south-east edge runs x 3025-3032, y 3367-3375). 3047,3365 (falador_man3,
         * the pink 'Falador, 2' chathead) is just south of the Falador Party Room.wiki polygon
         * (x 3036-3056, y 3371-3386), as his own line says ("the party room just north of here").
         */
        val FANCILY_CLAD_MAN = CoordGrid(3029, 3352, 0)
        val PINK_CAP_MAN = CoordGrid(3047, 3365, 0)
    }
}
