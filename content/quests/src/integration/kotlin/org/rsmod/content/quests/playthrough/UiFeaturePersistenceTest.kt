package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot.Companion.X_MARKS_THE_SPOT

/**
 * Feature persistence (QUEST DoD / RELOG): every custom ui-range varp (65300-65499: feature
 * toggles and rates, clue trail state, gallery/fairy ring/minigame teleport memory, GotR points,
 * Family Crest progress) survives a logout. relog() fails on any saved varp that changed.
 * X Marks the Spot only hosts the run.
 */
@Execution(ExecutionMode.SAME_THREAD)
class UiFeaturePersistenceTest {
    @Test
    fun GameTestState.`ui feature varps survive a relog`() =
        runPlaythrough(
            playthrough(X_MARKS_THE_SPOT, XMarksTheSpot::class) {
                for ((index, varp) in UI_VARPS.withIndex()) setVarp(varp, index + 1)
                relog()
            }
        )

    private companion object {
        /** ui's custom varps (.data/symbols/varp.sym, 65300-65499). */
        val UI_VARPS =
            listOf(
                "feature_flags",
                "feature_flags_2",
                "feature_skillxp_attack",
                "feature_skillxp_defence",
                "feature_skillxp_strength",
                "feature_skillxp_hitpoints",
                "feature_skillxp_ranged",
                "feature_skillxp_prayer",
                "feature_skillxp_magic",
                "feature_skillxp_cooking",
                "feature_skillxp_woodcutting",
                "feature_skillxp_fletching",
                "feature_skillxp_fishing",
                "feature_skillxp_firemaking",
                "feature_skillxp_crafting",
                "feature_skillxp_smithing",
                "feature_skillxp_mining",
                "feature_skillxp_herblore",
                "feature_skillxp_agility",
                "feature_skillxp_thieving",
                "feature_skillxp_slayer",
                "feature_skillxp_farming",
                "feature_skillxp_runecrafting",
                "feature_skillxp_hunter",
                "feature_skillxp_construction",
                "feature_skillxp_sailing",
                "feature_slayer_points",
                "migration_flags",
                "trail_beginner_step",
                "trail_beginner_remaining",
                "trail_easy_remaining",
                "trail_beginner_completed",
                "trail_easy_completed",
                "trail_stash_beginner",
                "trail_stash_easy",
                "trail_medium_remaining",
                "trail_hard_remaining",
                "trail_elite_remaining",
                "trail_master_remaining",
                "trail_medium_completed",
                "trail_hard_completed",
                "trail_elite_completed",
                "trail_master_completed",
                "trail_box_solved",
                "trail_master_step",
                "trail_stash_medium",
                "trail_stash_hard",
                "trail_stash_elite",
                "trail_stash_master",
                "gallery_return",
                "fairyring_last_dest",
                "minigame_tele_last",
                "gotr_points_elemental",
                "gotr_points_catalytic",
                "gotr_searches",
                "feature_minigame_points",
                "crest_progress",
                "watchtower_progress",
            )
    }
}
