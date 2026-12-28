package org.rsmod.content.skills.magic.utility

import org.rsmod.api.config.refs.objs
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType

/**
 * Teleport spells a quest unlocks (Wiki quest rewards; Ryan 12-08: quest unlocks stay locked, no
 * early access). Each is refused until its quest's varp reaches the quest's complete state, read
 * from the quest varp as [DreamMentorSpellGate] does. Kourend Castle Teleport (Wiki: "Completion of
 * Client of Kourend is required to cast the spell.") reads the quest's varbit `veos_progress`.
 */
public object TeleportQuestGate {
    internal class Gate(val quest: String, val progress: (Player) -> Int, val complete: Int)

    // The values the spellbook itself checks (cache proc telenexus_passed_reqs): Eadgar's Ruse
    // complete 110; Ardougne and Watchtower once their scrolls are read (30, 14), one past each
    // quest's complete state, as OSRS teaches those spells by the scroll.
    private val gates: Map<Int, Gate> by lazy {
        mapOf(
            MagicUtilitySpells.trollheim_teleport.id to Gate("Eadgar's Ruse", { it.vars[TeleportQuestVarps.eadgars_ruse] }, 110),
            MagicUtilitySpells.ardougne_teleport.id to Gate("Plague City", { it.vars[TeleportQuestVarps.plague_city] }, 30),
            MagicUtilitySpells.watchtower_teleport.id to Gate("Watchtower", { it.vars[TeleportQuestVarps.watchtower] }, 14),
            // Client of Kourend's complete state (ClientOfKourend.COMPLETE, the cache db end state 7).
            MagicUtilitySpells.kourend_castle_teleport.id to
                Gate("Client of Kourend", { it.vars[TeleportQuestVarBits.client_of_kourend] }, CLIENT_OF_KOUREND_COMPLETE),
            // Wiki: the standard-book Ape Atoll Teleport is Recipe for Disaster's (Freeing King
            // Awowogei), not Monkey Madness I's. Freeing him sets hundred_ilm_quest (RfdAwowogei).
            MagicUtilitySpells.ape_atoll_teleport.id to
                Gate("Recipe for Disaster (Freeing King Awowogei)", { it.vars[TeleportQuestVarBits.rfd_awowogei] }, RFD_AWOWOGEI_COMPLETE),
            // Wiki: "This spell can only be cast after completion of Twilight's Promise." The quest
            // (content/quests twilightspromise) sets vmq2 to 50 when it completes.
            MagicUtilitySpells.civitas_teleport.id to
                Gate("Twilight's Promise", { it.vars[TeleportQuestVarBits.twilights_promise] }, TWILIGHTS_PROMISE_COMPLETE),
            // Arceuus West Ardougne Teleport, Wiki: "Completion of Biohazard is also required to
            // cast the spell." (rsmod-backlog#1035). The quest's complete state is the cache end
            // state 16 (content/quests Biohazard.COMPLETE).
            objs.spell_westardougne_teleport.id to
                Gate("Biohazard", { it.vars[TeleportQuestVarps.biohazard] }, BIOHAZARD_COMPLETE),
            // Arceuus Salve Graveyard, Fenkenstrain's Castle and Barrows Teleports, Wiki: "Completion
            // of the quest Priest in Peril and receiving Drezel's warning is required". Drezel's
            // warning isn't a separate state here, so the quest's completion (60) is what's checked.
            objs.spell_salvegrave_teleport.id to
                Gate("Priest in Peril", { it.vars[TeleportQuestVarps.priest_in_peril] }, PRIEST_IN_PERIL_COMPLETE),
            objs.spell_fenkenstrainscastle_teleport.id to
                Gate("Priest in Peril", { it.vars[TeleportQuestVarps.priest_in_peril] }, PRIEST_IN_PERIL_COMPLETE),
            objs.spell_barrows_teleport.id to
                Gate("Priest in Peril", { it.vars[TeleportQuestVarps.priest_in_peril] }, PRIEST_IN_PERIL_COMPLETE),
            // Arceuus Ape Atoll Teleport, Wiki: "Completion of the Monkey Madness I quest is required
            // to cast this spell." (not Recipe for Disaster, unlike the standard-book one).
            objs.spell_arceuusapeatoll_teleport.id to
                Gate("Monkey Madness I", { it.vars[TeleportQuestVarps.monkey_madness] }, MONKEY_MADNESS_COMPLETE),
        )
    }

    /**
     * Twilight's Promise's complete state: cache varbit `vmq2` end state 50 (tools/quest-check
     * quest_end_states.tsv, quest_twilightspromise). Gates Civitas illa Fortis Teleport (Wiki: "This
     * spell can only be cast after completion of Twilight's Promise."). The quest's completion sets it.
     */
    public const val TWILIGHTS_PROMISE_COMPLETE: Int = 50

    /** Biohazard's complete state: cache varp `biohazard` end state 16 (content/quests Biohazard). */
    public const val BIOHAZARD_COMPLETE: Int = 16

    /** Priest in Peril's complete state on varp `priestperil` (content/quests PriestInPeril.COMPLETE). */
    public const val PRIEST_IN_PERIL_COMPLETE: Int = 60

    /** Monkey Madness I's complete state on varp `mm_main` (content/quests MonkeyMadnessI.COMPLETE). */
    public const val MONKEY_MADNESS_COMPLETE: Int = 9

    /** "Saved Awowogei" (cache proc telenexus_passed_reqs; content/quests MONKEY_FREED). */
    public const val RFD_AWOWOGEI_COMPLETE: Int = 50

    /** `veos_progress` at Client of Kourend's completion (content/quests ClientOfKourend.COMPLETE). */
    public const val CLIENT_OF_KOUREND_COMPLETE: Int = 7

    /** True (and says why) when [spellObj] needs a quest the player hasn't completed. */
    public fun ProtectedAccess.teleportQuestLocked(spellObj: ObjType): Boolean {
        val gate = gates[spellObj.id] ?: return false
        if (gate.progress(player) >= gate.complete) return false
        mes("You need to complete ${gate.quest} to cast this spell.") // Authored (not Wiki).
        return true
    }
}

public object TeleportQuestVarBits : VarBitReferences() {
    public val rfd_awowogei = find("hundred_ilm_quest")
    public val client_of_kourend = find("veos_progress")
    public val twilights_promise = find("vmq2")
}

public object TeleportQuestVarps : VarpReferences() {
    public val eadgars_ruse = find("eadgar_quest")
    public val plague_city = find("elenaquest")
    public val watchtower = find("itwatchtower")
    public val monkey_madness = find("mm_main")
    public val biohazard = find("biohazard")
    public val priest_in_peril = find("priestperil")
}
