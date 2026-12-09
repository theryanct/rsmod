package org.rsmod.content.quests.lunardiplomacy

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.entity.Npc
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar Diplomacy's final dream challenge: the Ethereal Being sends you to fight Me (170 -> 175),
 * Me's defeat (-> 180), and the Being afterwards. Not built yet.
 */
@Singleton
class LunarMeFight @Inject constructor() {
    fun ScriptContext.bind(dream: LunarHooks) {}

    /** After the last lesson (all six trials done, still at 170). */
    suspend fun ProtectedAccess.allTrialsDone(npc: Npc) {}

    /** The Being at 175+ (before / after the fight). */
    suspend fun ProtectedAccess.talkAfterTrials(npc: Npc) {}

    /** TEMP no-op (the Me fight branch owns the real one): true when it handled an arena chop. */
    suspend fun ProtectedAccess.chopDuringFight(): Boolean = false
}
