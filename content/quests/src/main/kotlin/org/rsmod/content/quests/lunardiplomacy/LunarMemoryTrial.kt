package org.rsmod.content.quests.lunardiplomacy

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar Diplomacy dream trial: the Ethereal Guide's dream puffs across the chasm. Not built yet:
 * its island stays shut.
 */
@Singleton
class LunarMemoryTrial @Inject constructor() : LunarTrialPart {
    override val trial: LunarHooks.Trial = LunarHooks.Trial.Memory
    override val built: Boolean = false

    override fun ScriptContext.bind(dream: LunarHooks) {}
}
