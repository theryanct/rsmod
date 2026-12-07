package org.rsmod.content.quests.clientofkourend

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.content.quests.framework.QuestAudit
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot.Companion.X_MARKS_THE_SPOT
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Veos's boat (free, after X Marks the Spot): the Port Sarim Veos's travel variant
 * (`veos_visible_travel`, shown at `veos_sarim_vis` 4) sails to Port Piscarilius or Land's End;
 * the Piscarilius one (`veos_vis`) back to Port Sarim or to Land's End. Clicks arrive on the op-less
 * spawned bases (`veos_sarim`, `veos`), so the ops are bound there by the variant's labels. A short
 * fade, then the player lands beside the other Veos (Land's End: its dock).
 */
class VeosBoat
@Inject
constructor(private val npcTypes: NpcTypeList, private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        bindTravel(BoatNpcs.veos_sarim, BoatNpcs.veos_visible_travel)
        bindTravel(BoatNpcs.veos_pisc, BoatNpcs.veos_vis)
    }

    private fun ScriptContext.bindTravel(base: NpcType, shown: NpcType) {
        val ops = npcTypes[shown].op
        for ((index, label) in ops.withIndex()) {
            val dest = VeosTravel.destination(label) ?: continue
            QuestAudit.record(QuestAudit.Kind.Npc, base, "op${index + 1} $label (VeosBoat)")
            val action: suspend ProtectedAccess.() -> Unit = { with(VeosTravel) { sail(dest, diaries) } }
            when (index + 1) {
                1 -> onOpNpc1(base) { action() }
                2 -> onOpNpc2(base) { action() }
                3 -> onOpNpc3(base) { action() }
                4 -> onOpNpc4(base) { action() }
                5 -> onOpNpc5(base) { action() }
            }
        }
    }
}

/** Veos's sailing, shared by his travel ops and Talk-to's "Can you take me somewhere?". */
internal object VeosTravel {
    class Destination(val label: String, val landing: CoordGrid)

    private const val SAIL_TICKS = 4
    private const val LANDS_END = "Land's End"

    /**
     * Landings: beside each dock's Veos spawn (Port Sarim 3054,3253; Port Piscarilius
     * 1824,3690), and the Land's End dock (charter.tsv, OSRS Wiki).
     */
    private val DESTINATIONS =
        listOf(
            Destination("Port Piscarilius", CoordGrid(1824, 3691, 0)),
            Destination("Port Sarim", CoordGrid(3054, 3252, 0)),
            Destination(LANDS_END, CoordGrid(1495, 3403, 0)),
        )

    fun destination(label: String?): Destination? =
        DESTINATIONS.firstOrNull { it.label.equals(label, ignoreCase = true) }

    /** "Can you take me somewhere?": the two places this dock's Veos sails to. */
    suspend fun ProtectedAccess.askAndSail(diaries: AchievementDiaries) {
        if (!player.isQuestComplete(X_MARKS_THE_SPOT)) return
        val inKourend = player.coords.x < KOUREND_EAST_EDGE
        val first = if (inKourend) "Port Sarim" else "Port Piscarilius"
        var picked: String? = null
        startDialogue {
            // authored: Veos boat destinations, not in the quest transcript
            picked = choice3(first, first, "Land's End", "Land's End", "Nowhere, thanks.", null)
        }
        destination(picked)?.let { sail(it, diaries) }
    }

    suspend fun ProtectedAccess.sail(dest: Destination, diaries: AchievementDiaries) {
        if (!player.isQuestComplete(X_MARKS_THE_SPOT)) {
            mes("You need to complete X Marks the Spot before Veos will take you anywhere.")
            return
        }
        mes("You board the ship.")
        fadeOverlay(startColour = 0, startTransparency = 255, endColour = 0, endTransparency = 0, clientDuration = 50)
        delay(SAIL_TICKS)
        telejumpNear(dest.landing, radius = 3)
        delay(1)
        fadeOverlay(startColour = 0, startTransparency = 0, endColour = 0, endTransparency = 255, clientDuration = 50)
        closeFadeOverlay()
        mes("The ship arrives at ${dest.label}.")
        // Kourend & Kebos Easy: "Take a boat to Land's End." (Veos from Port Sarim or Piscarilius;
        // Cabin Boy Herbert's boat isn't built).
        if (dest.label == LANDS_END) diaries.complete(player, DiaryTask.KourendLandsEnd)
    }

    /** Everything west of this is Zeah. */
    private const val KOUREND_EAST_EDGE = 2000
}

internal object BoatNpcs : NpcReferences() {
    val veos_sarim = find("veos_sarim")
    val veos_visible_travel = find("veos_visible_travel")
    val veos_pisc = find("veos")
    val veos_vis = find("veos_vis")
}
