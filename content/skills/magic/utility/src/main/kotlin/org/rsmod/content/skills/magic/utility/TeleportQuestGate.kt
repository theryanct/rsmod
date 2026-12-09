package org.rsmod.content.skills.magic.utility

import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varp.VarpType

/**
 * Teleport spells a quest unlocks (Wiki quest rewards; Ryan 12-08: quest unlocks stay locked, no
 * early access). Each is refused until its quest's varp reaches the quest's complete state, read
 * from the quest varp as [DreamMentorSpellGate] does. Kourend Castle Teleport (Client of Kourend)
 * isn't here: no spell obj for it in the cache symbols yet.
 */
internal object TeleportQuestGate {
    internal class Gate(val quest: String, val varp: () -> VarpType, val complete: Int)

    // Complete states: the quests' QuestDef `complete` (EadgarsRuse 110, PlagueCity 29,
    // Watchtower 13, MonkeyMadnessI 9).
    private val gates: Map<Int, Gate> by lazy {
        mapOf(
            MagicUtilitySpells.trollheim_teleport.id to Gate("Eadgar's Ruse", { TeleportQuestVarps.eadgars_ruse }, 110),
            MagicUtilitySpells.ardougne_teleport.id to Gate("Plague City", { TeleportQuestVarps.plague_city }, 29),
            MagicUtilitySpells.watchtower_teleport.id to Gate("Watchtower", { TeleportQuestVarps.watchtower }, 13),
            MagicUtilitySpells.ape_atoll_teleport.id to Gate("Monkey Madness I", { TeleportQuestVarps.monkey_madness }, 9),
        )
    }

    /** True (and says why) when [spellObj] needs a quest the player hasn't completed. */
    fun ProtectedAccess.teleportQuestLocked(spellObj: ObjType): Boolean {
        val gate = gates[spellObj.id] ?: return false
        if (player.vars[gate.varp()] >= gate.complete) return false
        mes("You need to complete ${gate.quest} to cast this spell.") // Authored (not Wiki).
        return true
    }
}

public object TeleportQuestVarps : VarpReferences() {
    public val eadgars_ruse = find("eadgar_quest")
    public val plague_city = find("elenaquest")
    public val watchtower = find("itwatchtower")
    public val monkey_madness = find("mm_main")
}
