package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.camera.CamMoveTo
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.output.Camera
import org.rsmod.api.testing.GameTestState
import org.rsmod.map.CoordGrid

/**
 * QUEST BLOCK 3 (cutscenes), Ryan: "Demon Slayer's cutscene camera doesn't work right". Camera
 * packets are offsets inside the build area, so a camera call after a long teleport must wait for
 * the rebuild (CutsceneScope.teleport now uses loadDelay). This asserts the first camera packet
 * after teleport + loadDelay points inside the NEW build area (0..103).
 */
@Execution(ExecutionMode.SAME_THREAD)
class CutsceneCameraTest {
    @Test
    fun GameTestState.`the camera after a long teleport points inside the new build area`() {
        resetQuestTalk()
        runInjectedGameTest(PlaythroughDeps::class, null) { deps ->
            val far = CoordGrid(3222, 3218, 0) // Lumbridge: far from the test start
            val look = far.translate(3, 2)
            deps.protectedAccess.launch(player) {
                telejump(far)
                loadDelay()
                Camera.camMoveTo(player, look, height = 400, rate = 2, rate2 = 2)
            }
            client.clearOutgoing()
            val sent = ArrayList<CamMoveTo>()
            repeat(12) {
                sent += client.filterIsInstance<CamMoveTo>()
                advance()
            }
            sent += client.filterIsInstance<CamMoveTo>()
            assertTrue(sent.isNotEmpty(), "no camera packet was sent")
            val first = sent.first()
            val x = first.destinationXInBuildArea
            val z = first.destinationZInBuildArea
            assertTrue(x in 0..103 && z in 0..103, "camera offset ($x,$z) is outside the build area")
        }
    }
}
