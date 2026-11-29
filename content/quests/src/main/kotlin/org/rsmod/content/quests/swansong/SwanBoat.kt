package org.rsmod.content.quests.swansong

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.swansong.SwanSong.Companion.SWAN_SONG
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Kathy Corkat's rowing boat between the river west of the Tree Gnome Stronghold and the
 * Piscatoris Fishing Colony (OSRS Wiki "Kathy Corkat"): 50 coins north before Swan Song (free with
 * the Ring of Charos(a) worn), free once the quest is started (her multinpc gets "Travel" from
 * stage 5) and back down the river. A Swan Song reward ("Use Kathy Corkat's boat for free").
 */
class SwanBoat @Inject constructor(private val npcTypes: NpcTypeList) : PluginScript() {
    override fun ScriptContext.startup() {
        with(QuestTalk) {
            forwardBase(npcTypes, BoatNpcs.base, BoatNpcs.kathy)
            register(npcTypes, BoatNpcs.kathy, SWAN_SONG, wants = { true }) { talkKathy(it) }
        }
        onOpNpc3(BoatNpcs.base) { row(it.npc) }
    }

    private fun northSide(npc: Npc): Boolean = npc.coords.z > RIVER_SPLIT_Z

    private suspend fun ProtectedAccess.talkKathy(npc: Npc) {
        val north = northSide(npc)
        val free = player.swanStage > 0
        var paid = !free
        var row = false
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Alright, I'll pay." to { paid = pay() },
                        "Yes please." to { paid = true },
                    ),
                boxes =
                    mapOf(
                        "Kathy Corkat rows you down the river to the sea..." to {
                            row = paid
                            if (!paid) mes("You don't have enough coins.") // authored
                            !paid
                        },
                        "Kathy Corkat rows you up the river..." to {
                            row = true
                            false
                        },
                    ),
            )
        val section =
            when {
                !free && !north -> "Standard dialogue near Eagles' Peak"
                !free -> "Standard dialogue near Piscatoris Fishing Colony"
                !north -> "Standard dialogue near Eagles' Peak (2)"
                else -> "Standard dialogue near Piscatoris Fishing Colony (2)"
            }
        swanSection(npc, section, hooks, dialogue = SwanDialogue.kathy, speakers = emptyMap())
        if (row) cross(north)
    }

    /** "Travel" (from stage 5): straight across. */
    private suspend fun ProtectedAccess.row(npc: Npc) {
        cross(northSide(npc))
    }

    private fun ProtectedAccess.pay(): Boolean {
        if (worn.objs.any { it?.id == BoatObjs.ring_charos.id }) return true
        if (!carries(BoatObjs.coins, FARE)) return false
        invDel(inv, BoatObjs.coins, FARE)
        return true
    }

    private suspend fun ProtectedAccess.cross(fromNorth: Boolean) {
        delay(1)
        telejumpNear(if (fromNorth) RIVER_LANDING else COLONY_LANDING, radius = 3)
    }

    private companion object {
        const val FARE = 50
        /** Her two spawns: 2369,3486 (river) and 2357,3640 (Piscatoris). */
        const val RIVER_SPLIT_Z = 3560
        val RIVER_LANDING = CoordGrid(2368, 3487, 0)
        val COLONY_LANDING = CoordGrid(2356, 3641, 0)
    }
}

internal object BoatNpcs : NpcReferences() {
    /** Op-less base: `swan_boatwoman_1` (Talk-to) to stage 4, `swan_boatwoman_2` (+ Travel) after. */
    val base = find("swan_boat_boatwoman")
    val kathy = find("swan_boatwoman_1")
}

internal object BoatObjs : ObjReferences() {
    val coins = find("coins")
    val ring_charos = find("ring_of_charos_unlocked")
}
