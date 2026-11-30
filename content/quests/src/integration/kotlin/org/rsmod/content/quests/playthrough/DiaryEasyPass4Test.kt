package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.bigchompy.BigChompy
import org.rsmod.content.quests.bigchompy.BigChompy.Companion.BIG_CHOMPY
import org.rsmod.content.quests.bigchompy.ChompyHats
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid

/**
 * Pass 4 of the Easy diaries (skilling 2026-11-30): the small parked content, each through its real
 * hook (Rantz's chompy hats, ...).
 */
@Execution(ExecutionMode.SAME_THREAD)
class DiaryEasyPass4Test {
    private fun PlaythroughBuilder.expectOnlyBit(region: DiaryRegion, bit: Int) {
        server("$region task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, region), "bits")
        }
    }

    @Test
    fun GameTestState.`rantz gives the ogre bowman hat at 30 chompy kills`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, BigChompy::class, ChompyHats::class) {
                completeOtherQuest(BIG_CHOMPY)
                setVarp("chompy_kills", 28)
                npcKilled("chompybird", at = RANTZ)
                give("ogre_bow")
                talk("rantz", at = RANTZ, options = listOf("Can I have a hat please?"))
                expectNotCarrying("cbhat1")
                npcKilled("chompybird", at = RANTZ)
                talk("rantz", at = RANTZ, options = listOf("Can I have a hat please?"))
                expectCarrying("cbhat1")
                expectNotCarrying("cbhat2")
                expectOnlyBit(DiaryRegion.Western, 6)
                // Claimed once: asking again gives nothing new.
                talk("rantz", at = RANTZ, options = listOf("Can I have a hat please?"))
                expectCarrying("cbhat1", 1)
            }
        )

    @Test
    fun GameTestState.`a scarecrow made and placed in the morytania flower patch`() =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class,
                org.rsmod.content.skills.farming.Farming::class, org.rsmod.content.skills.farming.Scarecrow::class,
            ) {
                setLevel("farming", 23)
                give("sack_empty")
                give("bronze_spear")
                give("watermelon")
                useOnLoc("sack_empty", "haystack3", near = HAYSTACK, radius = 3)
                expectCarrying("scarecrow_torso")
                useOnHeld("bronze_spear", "scarecrow_torso")
                expectCarrying("scarecrow_torso_spear")
                useOnHeld("watermelon", "scarecrow_torso_spear")
                expectCarrying("scarecrow_complete")
                give("rake")
                locOp("farming_flower_patch_4", "Rake", near = MORYTANIA_FLOWERS, radius = 3)
                idle(40)
                useOnLoc("scarecrow_complete", "farming_flower_patch_4", near = MORYTANIA_FLOWERS, radius = 3)
                idle(2)
                expectNotCarrying("scarecrow_complete")
                expectOnlyBit(DiaryRegion.Morytania, 8)
                // A spade takes it back.
                give("spade")
                useOnLoc("spade", "farming_flower_patch_4", near = MORYTANIA_FLOWERS, radius = 3)
                idle(2)
                expectCarrying("scarecrow_complete")
            }
        )

    @Test
    fun GameTestState.`a gnome ball goal`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, org.rsmod.content.minigames.gnomeball.GnomeBall::class) {
                setLevel("ranged", 99)
                talk("gnomereferee", at = REFEREE, options = listOf("Okay then, I'll have a go."))
                expectCarrying("ball_gnomeball_game")
                locOp("goal_gnomeball_game", "Shoot", near = GOAL, radius = 2)
                idle(4)
                expectNotCarrying("ball_gnomeball_game")
                // Each shot uses the ball; a goal (85% at Ranged 99 beside the net) within five more.
                repeat(5) {
                    talk("gnomereferee", at = REFEREE, options = listOf("I just want to play."))
                    locOp("goal_gnomeball_game", "Shoot", near = GOAL, radius = 2)
                    idle(4)
                }
                expectOnlyBit(DiaryRegion.Western, 5)
            }
        )

    private companion object {
        val RANTZ = coords("0_41_46_6_37")
        val REFEREE = CoordGrid(2382, 3489, 0)
        val GOAL = CoordGrid(2404, 3488, 0)
        val HAYSTACK = CoordGrid(3151, 3302, 0)
        val MORYTANIA_FLOWERS = CoordGrid(3601, 3525, 0)
    }
}
