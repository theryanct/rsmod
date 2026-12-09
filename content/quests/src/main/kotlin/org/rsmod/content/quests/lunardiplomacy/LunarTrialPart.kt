package org.rsmod.content.quests.lunardiplomacy

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.plugin.scripts.ScriptContext

/**
 * One of Lunar Diplomacy's six dream trials, in its own file. [LunarHooks] owns the centre (the
 * Being, the spring platforms, waking); a part binds its island's npc and locs in [bind] and calls
 * `with(dream) { finishTrial(trial) }` when the trial is won (the progress varbit at Quest Helper's
 * threshold first: see [LunarHooks.Trial.done]).
 */
interface LunarTrialPart {
    val trial: LunarHooks.Trial

    /** The island's platform springs only once the trial is built. */
    val built: Boolean

    fun ScriptContext.bind(dream: LunarHooks)

    /** Stepping back onto the island's platform mid-trial (true: leave; the Wiki may ask first). */
    suspend fun ProtectedAccess.leaving(): Boolean = true

    /** Half-done trial state is cleared when the player next enters the dream. */
    fun ProtectedAccess.reset() {}
}
