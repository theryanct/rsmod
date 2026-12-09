package org.rsmod.content.quests.lunardiplomacy

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar Diplomacy dream trial: the Ethereal Mimic's emotes (five). Not built yet: its island stays
 * shut.
 */
@Singleton
class LunarMimicTrial @Inject constructor() : LunarTrialPart {
    override val trial: LunarHooks.Trial = LunarHooks.Trial.Mimic
    override val built: Boolean = false

    override fun ScriptContext.bind(dream: LunarHooks) {}
}
