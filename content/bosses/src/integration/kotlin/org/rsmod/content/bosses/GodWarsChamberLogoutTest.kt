package org.rsmod.content.bosses

import com.google.inject.Injector
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.rsmod.api.game.process.player.PlayerLogoutProcessor
import org.rsmod.api.registry.player.PlayerRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.map.CoordGrid

/**
 * A general's chamber resets when its last player logs out in it (specs/general_graardor.toml: `reset = ["on_leave",
 * "on_logout"]`; Wiki "K'ril Tsutsaroth": "If all players leave, his health and stats will be reset."), and the logout
 * saves them at the chamber's `safe_logout`, outside the big door. The door's own way in and out is
 * GodWarsChamberResetTest's (content/quests: the door is GodWarsDungeon's, and only this module's tests reach the logout).
 */
class GodWarsChamberLogoutTest {
    class Deps
    @Inject
    constructor(
        val injector: Injector,
        val registry: PlayerRegistry,
    )

    @Test
    fun GameTestState.`graardor's chamber resets when its last player logs out in it`() =
        runInjectedGameTest(Deps::class, null, BossArenaScript::class) { deps ->
            for (c in listOf(SAFE_LOGOUT, SPAWN, CoordGrid(2870, 5366, 2))) {
                for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(c.translate(dx, dz))
            }
            val general = spawnNpc(SPAWN.translate(2, 0), npcTypes.values.first { it.internalName == "godwars_bandos_avatar" })
            player.placeAt(INSIDE)
            BossArenas.enter(player, "general_graardor")
            advance()
            general.hitpoints = general.baseHitpointsLvl / 2

            val leaving = player
            deps.injector.getInstance(PlayerLogoutProcessor::class.java).process(leaving)
            check(leaving.coords == SAFE_LOGOUT) { "the logout saved them at ${leaving.coords}, not outside the door" }
            // The reset runs in the logout itself (BossArena's onPlayerLogout): read before the next tick, in which he
            // roams his room again (Wiki: he "roams around a rectangular room"; focused 52382779477 saw him one step on).
            check(general.hitpoints == general.baseHitpointsLvl) { "not reset after the last player's logout: hp=${general.hitpoints}" }
            check(general.coords == SPAWN) { "not back on his spawn: ${general.coords}" }
            advance()
            deps.registry.del(leaving)
        }

    private companion object {
        /** specs/general_graardor.toml: a tile in his chamber, its spawn and its safe_logout (outside the big door). */
        val INSIDE = CoordGrid(2864, 5354, 2)
        val SPAWN = CoordGrid(2872, 5358, 2)
        val SAFE_LOGOUT = CoordGrid(2862, 5354, 2)
    }
}
