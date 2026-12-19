package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.MONKEY_MADNESS_I
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding

/**
 * The Elder Guard and Awowogei's throne with no later quest claiming them (AwowogeiAudience): what
 * they did before the claim existed, during and after Monkey Madness I.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AwowogeiAudienceTest {
    @Test
    fun GameTestState.`during monkey madness the guard and the throne wait for Kruk`() =
        runPlaythrough(
            playthrough(MONKEY_MADNESS_I, MonkeyMadnessI::class) {
                disguise()
                forceState(MonkeyMadnessI.DISGUISED)
                setVarbit("mm_garkor", 3)
                waitsForKruk()
            }
        )

    @Test
    fun GameTestState.`after monkey madness the guard and the throne still wait for Kruk`() =
        runPlaythrough(
            playthrough(MONKEY_MADNESS_I, MonkeyMadnessI::class) {
                disguise()
                forceState(MonkeyMadnessI.COMPLETE)
                waitsForKruk()
            }
        )

    @Test
    fun GameTestState.`once Kruk has vouched the guard lets you in and Awowogei talks`() =
        runPlaythrough(
            playthrough(MONKEY_MADNESS_I, MonkeyMadnessI::class) {
                disguise()
                forceState(MonkeyMadnessI.COMPLETE)
                setVarp("mm1_progress", KRUK_DONE)
                talk(GUARD, at = GUARD_AT)
                expectHeard("Go on through.")
                expectNear(THRONE_ROOM, radius = 2, walkable = true)
                locOp("mm_throne", "Talk-to", near = THRONE_ROOM, radius = 8, expectDialogue = true)
            }
        )

    /** The guard only lets you in: the way out is the doorway, on foot. */
    @Test
    fun GameTestState.`the throne room's doorway leads outside on the real map`() =
        runAdvancedGameTest { advanced ->
            val route =
                RouteFinding(advanced.readOnly.collision)
                    .findRoute(
                        level = THRONE_ROOM.level,
                        srcX = THRONE_ROOM.x,
                        srcZ = THRONE_ROOM.z,
                        destX = OUTSIDE.x,
                        destZ = OUTSIDE.z,
                        moveNear = false,
                    )
            assertTrue(route.success && !route.alternative) { "no way out of the throne room" }
        }

    private fun PlaythroughBuilder.disguise() {
        give(AMULET)
        wear(AMULET)
        give(GREEGREE)
        heldOp(GREEGREE, "Hold")
    }

    private fun PlaythroughBuilder.waitsForKruk() {
        talk(GUARD, at = GUARD_AT)
        expectHeard("Only the Captain of the Monkey Guard")
        expectNear(GUARD_AT, radius = 2)
        standAt(THRONE_ROOM, teleport = true)
        locOp("mm_throne", "Talk-to", near = THRONE_ROOM, radius = 8)
        expectMessage("Awowogei ignores you.")
    }

    private companion object {
        const val GUARD = "mm_elder_guard_1"
        const val AMULET = "mm_amulet_of_monkey_speak"
        const val GREEGREE = "mm_monkey_greegree_for_normal_monkey"
        const val KRUK_DONE = 1 shl 21

        val GUARD_AT = coords("0_43_43_50_7")
        val THRONE_ROOM = CoordGrid(2802, 2763, 0)
        val OUTSIDE = CoordGrid(2802, 2756, 0)
    }
}
