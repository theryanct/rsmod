package org.rsmod.content.quests.lunardiplomacy

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar Diplomacy dream trial: the Ethereal Numerator's number sequences (six, Quest Helper's
 * curseq table). Not built yet: its island stays shut.
 */
@Singleton
class LunarNumbersTrial @Inject constructor() : LunarTrialPart {
    override val trial: LunarHooks.Trial = LunarHooks.Trial.Numbers
    override val built: Boolean = false

    override fun ScriptContext.bind(dream: LunarHooks) {}
}
