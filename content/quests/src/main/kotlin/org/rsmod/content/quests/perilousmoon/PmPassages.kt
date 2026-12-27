package org.rsmod.content.quests.perilousmoon

import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.content.generic.locs.transports.TransportPassages
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.perilousmoon.PerilousMoons.Companion.PERILOUS_MOONS
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * Perilous Moons on the Neypotzli passages. The rows themselves stay generic-locs' (loc_transports_hand.tsv);
 * [TransportPassages] lets us refuse one before it starts and tells us the player went through.
 *
 * Stage moves (Quest Helper): through the surface passage into Cam Torum 5 -> 6, through Cam Torum's north passage
 * into the ruins 7 -> 8; only from exactly those stages.
 *
 * Refusals (Transcript), only the ways in, only with the player's quest gates on and the quest not done; every way
 * out and every other passage is never refused, so a player already inside is never shut in:
 * - the surface passage below 5: Attala, "Attempting to pass-through the entrance";
 * - Cam Torum's north passage below 7: Jessamine, "Attempting to enter the ruins before talking to Jessamine";
 * - the ruins' three corner passages below 10: "Attempting to enter any entrance before speaking to anyone"; at 10-11
 *   with no building supplies in the inventory: "Attempting to enter an entrance without the building supplies";
 * - the caverns' four passages to the Moons' antechambers below 28: "Attempting to enter a boss entrance"; from 30
 *   (the Moons subdued) until the quest is done: "Attempting to enter the boss chambers".
 * A refusal is its lines and nothing else: the passage only starts when none applies, so closing the chat, walking
 * off or logging out during the lines leaves the player where they are.
 */
internal object PmPassages {
    /** The surface passage's row (1435,3129 -> 1439,9509, Cam Torum's gate). */
    val SURFACE: CoordGrid = CoordGrid(1435, 3129, 0)

    /** Cam Torum's north passage's row (1439,9600 -> 1440,9615, the ruins). */
    val RUINS: CoordGrid = CoordGrid(1439, 9600, 1)

    /** The ruins' corner passages (pmoon_telebox_diagonal): south-west, north-west, north-east. */
    val CORNERS: List<CoordGrid> = listOf(CoordGrid(1421, 9613, 1), CoordGrid(1421, 9650, 1), CoordGrid(1458, 9650, 1))

    /** The caverns' passages to the Moons' antechambers: Blood (two tiles), Eclipse (pmoon_telebox), Blue (3x3). */
    val BOSS: List<CoordGrid> = listOf(CoordGrid(1388, 9589, 0), CoordGrid(1388, 9591, 0), CoordGrid(1509, 9673, 0))
    val BOSS_BLUE: CoordGrid = CoordGrid(1404, 9703, 0)

    const val ENTRANCE = "Attempting to pass-through the entrance"
    const val RUINS_EARLY = "Attempting to enter the ruins before talking to Jessamine"
    const val NOBODY_YET = "Attempting to enter any entrance before speaking to anyone"
    const val NO_SUPPLIES = "Attempting to enter an entrance without the building supplies"
    const val BOSS_EARLY = "Attempting to enter a boss entrance"
    const val BOSS_DONE = "Attempting to enter the boss chambers"

    private val dialogue by lazy { QuestDialogue.load(PerilousMoons::class.java, PerilousMoons.SPEC) }
    private val SPEAKERS by lazy { mapOf("Attala" to PmNpcs.attala_vis, "Jessamine" to PmNpcs.jessamine_vis) }
    private val NO_HOOKS = object : QuestDialogueHooks {}

    fun register() {
        val telebox = PmLocs.telebox.id
        TransportPassages.register(
            OWNER, telebox, SURFACE,
            arrived = { move(it, PerilousMoons.CAM_TORUM, PerilousMoons.CAM_TORUM_2) },
            refuse = { refuseWith(surface(player)) },
        )
        TransportPassages.register(
            OWNER, telebox, RUINS,
            arrived = { move(it, PerilousMoons.TO_NEYPOTZLI, PerilousMoons.MURALS) },
            refuse = { refuseWith(ruins(player)) },
        )
        for (at in CORNERS) {
            TransportPassages.register(OWNER, PmLocs.telebox_diagonal.id, at, refuse = { refuseWith(corner(player, suppliesHeld())) })
        }
        for (at in BOSS) TransportPassages.register(OWNER, telebox, at, refuse = { refuseWith(boss(player)) })
        TransportPassages.register(OWNER, PmLocs.telebox_3x3.id, BOSS_BLUE, refuse = { refuseWith(boss(player)) })
    }

    /** The Transcript section refusing [player] at the surface passage, or null to let them through. */
    fun surface(player: Player): String? = gated(player) { if (it < PerilousMoons.CAM_TORUM) ENTRANCE else null }

    fun ruins(player: Player): String? = gated(player) { if (it < PerilousMoons.TO_NEYPOTZLI) RUINS_EARLY else null }

    fun corner(player: Player, suppliesHeld: Int): String? =
        gated(player) {
            when {
                it < PerilousMoons.CAMPS -> NOBODY_YET
                it < PerilousMoons.CAMPS_BUILT && suppliesHeld == 0 -> NO_SUPPLIES
                else -> null
            }
        }

    fun boss(player: Player): String? =
        gated(player) {
            when {
                it < PerilousMoons.TO_MOONS -> BOSS_EARLY
                it >= PerilousMoons.MOONS_DONE -> BOSS_DONE
                else -> null
            }
        }

    private inline fun gated(player: Player, rule: (Int) -> String?): String? =
        if (!player.isFeatureOn(Feature.QuestGates) || player.isQuestComplete(PERILOUS_MOONS)) {
            null
        } else {
            rule(player.questState(PERILOUS_MOONS))
        }

    private fun ProtectedAccess.suppliesHeld(): Int = invTotal(inv, PmBuildObjs.supplies)

    private suspend fun ProtectedAccess.refuseWith(section: String?): Boolean {
        if (section == null) return false
        startDialogue { QuestDialogueRunner(NO_HOOKS, SPEAKERS).run(this, dialogue.section(section)) }
        return true
    }

    private fun move(player: Player, from: Int, to: Int) {
        if (player.questState(PERILOUS_MOONS) == from) player.setQuestState(PERILOUS_MOONS, to)
    }

    private const val OWNER = "Perilous Moons"
}
