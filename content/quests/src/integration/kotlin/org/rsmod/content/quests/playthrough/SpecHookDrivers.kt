package org.rsmod.content.quests.playthrough

import org.rsmod.map.CoordGrid

/**
 * The HookDrivers SpecPlayAllTest plays with (manager 12-09: devops writes them while world is on
 * ASoH). Each plays the scene its quest's Kotlin owns, for real, up to the edge's target state; a
 * driver that would need a quest Kotlin change is listed for world instead of faked here.
 */
internal object SpecHookDrivers {
    @Volatile private var registered = false

    fun ensure() {
        if (registered) return
        synchronized(this) {
            if (registered) return
            rovingElves()
            registered = true
        }
    }

    /** Roving Elves: the enchanted seed planted by the chalice (4 -> 5); Islwyn's reward pick completes. */
    private fun rovingElves() {
        HookDrivers.register("roving_elves", "plant_seed") { _ ->
            // Wiki {{Quest details}} items: Spade. The cavern is past Glarial's tomb (Waterfall Quest's).
            grantIfMissing("spade", why = "SUPPLY: Quest details item (Spade)")
            standAt(CHALICE_CAVERN)
            heldOp("roving_new_consecration_seed", "Plant", expectDialogue = true)
        }
        // The talk option fires the reward hook itself (RovingElvesHooks.reward completes the quest).
        HookDrivers.register("roving_elves", "roving_reward_bow") { _ -> }
        HookDrivers.register("roving_elves", "roving_reward_shield") { _ -> }
    }

    /** Beside the Chalice of Eternity (Quest Helper 2604,9911; RovingElvesHooks.CAVERN). */
    private val CHALICE_CAVERN = CoordGrid(2604, 9911, 0)
}
