package org.rsmod.content.skills.magic.utility

import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.spells.SpellQuestGates
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.type.obj.ObjType

/**
 * Teleport spells a quest unlocks (Ryan 12-08: quest unlocks stay locked, no early access). The
 * table is [SpellQuestGates] (api/spells), the one the Arceuus tablets and the house portal nexus
 * ask too; this refuses the cast before any rune is taken.
 */
public object TeleportQuestGate {
    public const val TWILIGHTS_PROMISE_COMPLETE: Int = SpellQuestGates.TWILIGHTS_PROMISE_COMPLETE
    public const val BIOHAZARD_COMPLETE: Int = SpellQuestGates.BIOHAZARD_COMPLETE
    public const val PRIEST_IN_PERIL_COMPLETE: Int = SpellQuestGates.PRIEST_IN_PERIL_COMPLETE
    public const val MONKEY_MADNESS_COMPLETE: Int = SpellQuestGates.MONKEY_MADNESS_COMPLETE
    public const val RFD_AWOWOGEI_COMPLETE: Int = SpellQuestGates.RFD_AWOWOGEI_COMPLETE
    public const val CLIENT_OF_KOUREND_COMPLETE: Int = SpellQuestGates.CLIENT_OF_KOUREND_COMPLETE

    /** True (and says why) when [spellObj] needs a quest the player hasn't completed. */
    public fun ProtectedAccess.teleportQuestLocked(spellObj: ObjType): Boolean {
        val quest = SpellQuestGates.missingQuest(player, spellObj.id) ?: return false
        mes("You need to complete $quest to cast this spell.") // Authored (not Wiki).
        return true
    }
}

/** The quest vars the gates read (tests set them through these; [SpellQuestGates] reads the same). */
public object TeleportQuestVarBits : VarBitReferences() {
    public val rfd_awowogei = find("hundred_ilm_quest")
    public val client_of_kourend = find("veos_progress")
    public val twilights_promise = find("vmq2")
    public val desert_treasure = find("deserttreasure")
    public val lunar_diplomacy = find("lunar_quest_main")
}

public object TeleportQuestVarps : VarpReferences() {
    public val eadgars_ruse = find("eadgar_quest")
    public val plague_city = find("elenaquest")
    public val watchtower = find("itwatchtower")
    public val monkey_madness = find("mm_main")
    public val biohazard = find("biohazard")
    public val priest_in_peril = find("priestperil")
}
