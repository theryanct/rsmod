package org.rsmod.content.travel.charter

import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Player

/**
 * Charter ports a quest unlocks (Wiki "Charter ship", Destinations; Ryan 12-08: quest unlocks stay
 * locked, no early access), behind [Feature.QuestGates]. Keyed by charter.tsv's destination key;
 * only arriving is checked, so nobody already at a port is held there.
 *
 * Left open: Prifddinas ("Song of the Elves completed"): the quest isn't built and the charter is
 * the only way in to the Gauntlet and the city's skilling (held for Ryan, as Harmony Island). The
 * visit-unlocked ports wait for a visited state (backlog).
 *
 * Public for the strict walker (content/quests integration StrictTransports), which plans a
 * charter leg only when this same check lets the player sail there.
 */
object CharterQuestGates {
    private class Gate(val quest: String, val progress: (Player) -> Int, val needed: Int)

    fun missingQuest(player: Player, destination: String): String? {
        if (!player.isFeatureOn(Feature.QuestGates)) return null
        val gate = gates[destination] ?: return null
        return if (gate.progress(player) >= gate.needed) null else gate.quest
    }

    private val gates: Map<String, Gate> by lazy {
        val v = CharterQuestVarps
        val cots = Gate("Children of the Sun", { it.vars[CharterQuestVarBits.children_of_the_sun] }, 24)
        mapOf(
            // "Mos Le'Harmless; Cabin Fever completed" (cache varp fever_quest end state 140).
            "mos_le_harmless" to Gate("Cabin Fever", { it.vars[v.cabin_fever] }, 140),
            // "Karamja Shipyard; completed the Shipyard portion of Monkey Madness I": mm_main past
            // STARTED (1, the shipyard and G.L.O. Caranock), i.e. at TRIP (2) or later.
            "karamja_shipyard" to Gate("the shipyard part of Monkey Madness I", { it.vars[v.monkey_madness] }, 2),
            // "Port Tyras; Regicide completed" (varp regicide_quest end state 15).
            "port_tyras" to Gate("Regicide", { it.vars[v.regicide] }, 15),
            // "Port Phasmatys; entered Morytania (unlocked after Priest in Peril)" (priestperil 60).
            "port_phasmatys" to Gate("Priest in Peril", { it.vars[v.priest_in_peril] }, 60),
            // "entered Varlamore (unlocked after Children of the Sun)" (varbit vmq1 end state 24).
            "civitas_illa_fortis" to cots,
            "aldarin" to cots,
            "sunset_coast" to cots,
        )
    }
}

internal object CharterQuestVarps : VarpReferences() {
    val cabin_fever = find("fever_quest")
    val monkey_madness = find("mm_main")
    val regicide = find("regicide_quest")
    val priest_in_peril = find("priestperil")
}

internal object CharterQuestVarBits : VarBitReferences() {
    val children_of_the_sun = find("vmq1")
}
