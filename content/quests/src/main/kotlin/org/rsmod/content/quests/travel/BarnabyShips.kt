package org.rsmod.content.quests.travel

import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.QuestDialogue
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
 * docks (the transcript's lines, `captain_barnaby.dialogue`); the Brimhaven / Rimmington / Ardougne
 * ops sail straight there. Karamja Easy: "Travel to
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
    private enum class Dock(val label: String, val arrival: CoordGrid, val section: String) {
        Ardougne("Ardougne", CoordGrid(2683, 3268, 0), "East Ardougne"),
        Rimmington("Rimmington", CoordGrid(2913, 3225, 0), "Rimmington"),
        Brimhaven("Brimhaven", CoordGrid(2772, 3227, 0), "Brimhaven"),
    }

    private val dialogue by lazy { QuestDialogue.load(BarnabyShips::class.java, "captain_barnaby") }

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

    /** Transcript:Captain Barnaby, "If the player is on the dock in <here>". */
    private suspend fun ProtectedAccess.talk(npc: Npc, here: Dock) {
        var dest: Dock? = null
        // The option picked in this conversation (the coin condition reads it).
        var pending: Dock? = null
        val others = Dock.entries - here
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have 30 coins:" to { pending?.let { !canPay(here, it) } ?: false },
                        // Not built: the Ring of Charos(a) [Charm] option.
                        "If wearing the Ring of Charos(a):" to { false },
                    ),
                options = others.associate { dock -> "I'd like to go to ${dock.label}." to suspend { pending = dock } },
                // The sail itself prints this box's message (sailTo) once the fare is paid.
                boxes =
                    others.associate { dock ->
                        "You board the ship and sail to ${dock.label}." to suspend {
                            if (canPay(here, dock)) dest = dock
                            true
                        }
                    },
            )
        runQuestSection(npc, dialogue, "If the player is on the dock in ${here.section}", hooks)
        dest?.let { sail(here, it) }
    }

    private fun ProtectedAccess.canPay(from: Dock, to: Dock): Boolean = invTotal(inv, objs.coins) >= fare(from, to)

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
