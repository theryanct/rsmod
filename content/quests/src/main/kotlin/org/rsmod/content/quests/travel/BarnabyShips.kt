package org.rsmod.content.quests.travel

import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.content.travel.ships.sailTo
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Captain Barnaby's ships between East Ardougne, Rimmington and Brimhaven (Transcript:Captain
 * Barnaby): 30 coins a trip, 15 between Brimhaven and Ardougne wearing Karamja gloves (Wiki
 * "Karamja gloves": "Brimhaven–Ardougne ... 15 coins instead of 30"). Talk-to offers the two other
 * docks; the Brimhaven / Rimmington / Ardougne ops sail straight there. Karamja Easy: "Travel to
 * Ardougne via the port near Brimhaven." Not built: the Ring of Charos(a) [Charm] option.
 *
 * The Ardougne Barnaby is `captain_barnaby` (its visible child `captain_barnaby_ardougne_model`
 * while `myarm_barnabyswap` is 0); My Arm's Big Adventure's form is the `myarm_barnaby` spawn on
 * the same tile.
 */
class BarnabyShips
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val collision: CollisionFlagMap,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private enum class Dock(val label: String, val arrival: CoordGrid) {
        Ardougne("Ardougne", CoordGrid(2683, 3268, 0)),
        Rimmington("Rimmington", CoordGrid(2913, 3225, 0)),
        Brimhaven("Brimhaven", CoordGrid(2772, 3227, 0)),
    }

    override fun ScriptContext.startup() {
        val captains =
            listOf(
                BarnabyNpcs.ardougne to Dock.Ardougne,
                BarnabyNpcs.rimmington to Dock.Rimmington,
                BarnabyNpcs.brimhaven to Dock.Brimhaven,
            )
        with(QuestTalk) {
            forwardBase(npcTypes, BarnabyNpcs.ardougne_base, BarnabyNpcs.ardougne)
            for ((npc, here) in captains) default(npcTypes, npc) { talk(it, here) }
        }
        // Op events key on the spawned npc: Ardougne's base and its visible child both get the ops
        // (onNpcOpLabel skips a type without that label).
        for ((npc, here) in captains + (BarnabyNpcs.ardougne_base to Dock.Ardougne)) {
            for (dock in Dock.entries - here) onNpcOpLabel(npcTypes, npc, dock.label) { sail(here, dock) }
        }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc, here: Dock) {
        val (a, b) = (Dock.entries - here).let { it[0] to it[1] }
        var dest: Dock? = null
        startDialogue(npc) {
            chatNpc(
                happy,
                "Hello there. Would you like to travel somewhere? I can take you to ${a.label} or ${b.label} for 30 coins.",
            )
            val pick =
                choice3("I'd like to go to ${a.label}.", a, "I'd like to go to ${b.label}.", b, "I'm good thanks.", null)
            if (pick == null) {
                chatPlayer(neutral, "I'm good thanks.")
                return@startDialogue
            }
            chatPlayer(neutral, "I'd like to go to ${pick.label}.")
            if (access.invTotal(access.inv, objs.coins) < fare(here, pick)) {
                chatNpc(neutral, "Come back when you've got 30 coins for me.")
                return@startDialogue
            }
            dest = pick
        }
        dest?.let { sail(here, it) }
    }

    private fun ProtectedAccess.fare(from: Dock, to: Dock): Int {
        val karamjaRoute = setOf(from, to) == setOf(Dock.Brimhaven, Dock.Ardougne)
        val gloves = BarnabyObjs.karamja_gloves.any { invTotal(worn, it) > 0 }
        return if (karamjaRoute && gloves) GLOVES_FARE else FARE
    }

    private suspend fun ProtectedAccess.sail(from: Dock, to: Dock) {
        val fare = fare(from, to)
        val arrival = collision.nearestWalkable(to.arrival, ARRIVAL_RADIUS)
        val sailed = sailTo(arrival, fare, "You board the ship and sail to ${to.label}.", collision)
        if (sailed && from == Dock.Brimhaven && to == Dock.Ardougne) diaries.complete(player, DiaryTask.KaramjaBoatArdougne)
    }

    private companion object {
        const val FARE = 30
        const val GLOVES_FARE = 15
        const val ARRIVAL_RADIUS = 3
    }
}

internal object BarnabyNpcs : NpcReferences() {
    val ardougne_base: NpcType = find("captain_barnaby")
    val ardougne: NpcType = find("captain_barnaby_ardougne_model")
    val rimmington: NpcType = find("captain_barnaby_rimmington")
    val brimhaven: NpcType = find("captain_barnaby_karamja")
}

internal object BarnabyObjs : ObjReferences() {
    val karamja_gloves =
        listOf(find("atjun_gloves_easy"), find("atjun_gloves_med"), find("atjun_gloves_hard"), find("atjun_gloves_elite"))
}
