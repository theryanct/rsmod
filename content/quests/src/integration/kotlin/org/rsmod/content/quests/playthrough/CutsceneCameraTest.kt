package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import net.rsprot.protocol.game.outgoing.camera.CamMoveToV3
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.output.Camera
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.cutscene.CutsceneRunner
import org.rsmod.map.CoordGrid

/**
 * QUEST BLOCK 3 (cutscenes), Ryan: "Demon Slayer's cutscene camera doesn't work right". Camera
 * packets are offsets inside the build area, so a camera call after a long teleport must wait for
 * the rebuild. Driven through the real path, CutsceneRunner.play -> CutsceneScope.teleport ->
 * camMoveTo, and checked against a negative control (a camera call with no wait) that shows this
 * test can see the bug: the control's first offset must be OUT of range.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CutsceneCameraTest {
    class Deps
    @Inject
    constructor(val cutscenes: CutsceneRunner, val protectedAccess: ProtectedAccessLauncher)

    @Test
    fun GameTestState.`a scene's camera after its teleport points inside the new build area`() {
        resetQuestTalk()
        runInjectedGameTest(Deps::class, null) { deps ->
            val start = player.coords
            deps.protectedAccess.launch(player) {
                deps.cutscenes.play(this, template = null, returnTo = start) {
                    teleport(FAR)
                    camMoveTo(LOOK, height = 400)
                }
            }
            val (x, z) = firstCamera()
            assertTrue(x in 0..103 && z in 0..103, "scene camera offset ($x,$z) outside the area")
        }
    }

    /** Negative control: the same teleport with no wait gives an out-of-area camera offset. */
    @Test
    fun GameTestState.`without waiting for the rebuild the camera points outside the area`() {
        resetQuestTalk()
        runInjectedGameTest(Deps::class, null) { deps ->
            deps.protectedAccess.launch(player) {
                telejump(FAR)
                Camera.camMoveTo(player, LOOK, height = 400, rate = 2, rate2 = 2)
            }
            val (x, z) = firstCamera()
            assertTrue(
                x !in 0..103 || z !in 0..103,
                "control ($x,$z) was in range: this test can't see the rebuild-timing bug",
            )
        }
    }

    private fun GameTestScope.firstCamera(): Pair<Int, Int> {
        val sent = ArrayList<CamMoveToV3>()
        sent += client.filterIsInstance<CamMoveToV3>()
        repeat(14) {
            advance()
            sent += client.filterIsInstance<CamMoveToV3>()
        }
        assertTrue(sent.isNotEmpty(), "no camera packet was sent")
        return sent.first().x to sent.first().z
    }

    private companion object {
        /** Lumbridge: far from the test start, so the build area must move. */
        val FAR = CoordGrid(3222, 3218, 0)
        val LOOK = CoordGrid(3225, 3220, 0)
    }
}
