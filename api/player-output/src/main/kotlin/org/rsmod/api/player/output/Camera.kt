package org.rsmod.api.player.output

import com.github.michaelbull.logging.InlineLogger
import net.rsprot.protocol.game.outgoing.camera.CamLookAt
import net.rsprot.protocol.game.outgoing.camera.CamMoveTo
import net.rsprot.protocol.game.outgoing.camera.CamReset
import net.rsprot.protocol.game.outgoing.camera.CamShake
import net.rsprot.protocol.game.outgoing.camera.CamSmoothReset
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

public object Camera {
    private val logger = InlineLogger()

    /**
     * Camera packets carry offsets inside the build area (0..103). A call made before the player's
     * build area moved (e.g. right after a teleport, before the rebuild) points the camera nowhere:
     * Ryan's "Demon Slayer's cutscene camera doesn't work right". Warn so it shows in the log.
     */
    private fun checkInBuildArea(player: Player, what: String, dest: CoordGrid, dx: Int, dz: Int) {
        if (dx in 0 until BUILD_AREA_SIZE && dz in 0 until BUILD_AREA_SIZE) return
        logger.warn {
            "Camera $what for ${player.username}: $dest is outside the build area " +
                "${player.buildArea} (offset $dx,$dz): called before the map rebuild?"
        }
    }

    private const val BUILD_AREA_SIZE = 104

    public fun camReset(player: Player) {
        player.client.write(CamReset)
    }

    public fun camLookAt(player: Player, dest: CoordGrid, height: Int, rate: Int, rate2: Int) {
        // TODO: Add require assertion to make sure coords is valid within build area.
        val dx = dest.x - player.buildArea.x
        val dz = dest.z - player.buildArea.z
        checkInBuildArea(player, "look-at", dest, dx, dz)
        // Rev 243 added `heightRelative`; true keeps the old ground-relative height.
        player.client.write(CamLookAt(dx, dz, height, rate, rate2, heightRelative = true))
    }

    /**
     * Shakes the camera (rsprot `CamShake`): [axis] 0-4 picks what shakes (x, height, z, yaw,
     * pitch), [random] / [amplitude] the random and sine parts, [rate] the sine speed.
     */
    public fun camShake(player: Player, axis: Int, random: Int, amplitude: Int, rate: Int) {
        player.client.write(CamShake(axis, random, amplitude, rate))
    }

    /** Eases the camera back to the player (rsprot `CamSmoothReset`). */
    public fun camSmoothReset(
        player: Player,
        moveConstant: Int,
        moveProportional: Int,
        lookConstant: Int,
        lookProportional: Int,
    ) {
        player.client.write(
            CamSmoothReset(moveConstant, moveProportional, lookConstant, lookProportional)
        )
    }

    public fun camMoveTo(player: Player, dest: CoordGrid, height: Int, rate: Int, rate2: Int) {
        // TODO: Add require assertion to make sure coords is valid within build area.
        val dx = dest.x - player.buildArea.x
        val dz = dest.z - player.buildArea.z
        checkInBuildArea(player, "move-to", dest, dx, dz)
        player.client.write(CamMoveTo(dx, dz, height, rate, rate2, heightRelative = true))
    }
}
