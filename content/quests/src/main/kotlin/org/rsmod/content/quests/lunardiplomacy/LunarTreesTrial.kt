package org.rsmod.content.quests.lunardiplomacy

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar Diplomacy dream trial: the Ethereal Perceptive's logging race (twenty logs first). Not
 * built yet: its island stays shut.
 */
@Singleton
class LunarTreesTrial @Inject constructor() : LunarTrialPart {
    override val trial: LunarHooks.Trial = LunarHooks.Trial.Trees
    override val built: Boolean = false

    override fun ScriptContext.bind(dream: LunarHooks) {}
}
