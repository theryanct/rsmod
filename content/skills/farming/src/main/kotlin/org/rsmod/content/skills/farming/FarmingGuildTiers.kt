package org.rsmod.content.skills.farming

import jakarta.inject.Inject
import org.rsmod.api.player.movement.PlayerStepBarriers
import org.rsmod.api.player.stat.farmingLvl
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Farming Guild's tier gates (Wiki "Farming Guild"): "The intermediate tier comprises the
 * guild's west wing, requiring 65 Farming to enter" and "The advanced tier comprises the guild's
 * north wing, requiring 85 Farming to enter". "A boost can be used to enter", so the current
 * (boosted) level counts. "Once inside, dropping to below 65 [85] will not result in your
 * expulsion", so the barrier only stops a player walking in; walking out is always allowed.
 *
 * Mechanism: the Wiki's changelog (17 January 2019) says "doors within the Farming Guild were
 * changed to now remain open with invisible barriers instead". The barriers stand in the gateways
 * of the cache's open tier gates (map square 4922): `kebos_farming_guild_gate_t2_left/right_open`
 * at 1243,3729-3730 between the gate-side walls at 1243,3728 and 1243,3731 (the west wing lies to
 * the west), and `kebos_farming_guild_gate_t3_left/right_open` at 1248-1249,3745 between the
 * gate-side walls at 1247,3744 and 1250,3744 (the north wing lies to the north). A step onto a
 * gate tile from the central side is refused below the tier's level ([PlayerStepBarriers]).
 *
 * Interactions are not gated: the Wiki's 24 January 2019 change allows "interaction with things
 * in different tiers of the guild without being stopped at the door".
 *
 * Unsourced: no refusal message (none found on the Wiki), so the player is stopped silently.
 *
 * Logout (Wiki): "logging out while in the advanced tier will cause the player to be moved to the
 * central area". The landing tile is the Wiki infobox's map marker for the guild, 1249,3737, in the
 * central courtyard (unsourced as an exact tile; nothing stands on it in the cache).
 */
class FarmingGuildTiers @Inject constructor(private val barriers: PlayerStepBarriers) : PluginScript() {
    override fun ScriptContext.startup() {
        barriers.register { player, from, to -> blocks(player, from, to) && from.level < 0 } // SABOTAGE
        onPlayerLogout { moveOutOfAdvanced(player) }
        // A crash skips the logout handlers: the login check catches it.
        onPlayerLogin { moveOutOfAdvanced(player) }
    }

    private fun moveOutOfAdvanced(player: Player) {
        if (inAdvanced(player.coords)) player.coords = CENTRAL
    }

    companion object {
        /** Wiki "Farming Guild": the west wing (intermediate tier) needs 65 Farming. */
        const val INTERMEDIATE_LEVEL = 65

        /** Wiki "Farming Guild": the north wing (advanced tier) needs 85 Farming. */
        const val ADVANCED_LEVEL = 85

        /** The Wiki infobox's map marker (1249,3737), in the central courtyard. */
        val CENTRAL = CoordGrid(1249, 3737, 0)

        /** t2 gate tiles (x 1243, z 3729-3730); its gateway runs between z 3728 and 3731. */
        private const val T2_GATE_X = 1243
        private val T2_GATE_Z = 3728..3731

        /** t3 gate tiles (z 3745, x 1248-1249); its gateway runs between x 1247 and 1250. */
        private const val T3_GATE_Z = 3745
        private val T3_GATE_X = 1247..1250

        /** True when [from] -> [to] walks into a tier [player]'s current Farming level can't enter. */
        fun blocks(player: Player, from: CoordGrid, to: CoordGrid): Boolean {
            if (from.level != 0 || to.level != 0) return false
            val intoT2 = from.x > T2_GATE_X && to.x <= T2_GATE_X && to.z in T2_GATE_Z && from.z in T2_GATE_Z
            if (intoT2) return player.farmingLvl < INTERMEDIATE_LEVEL
            val intoT3 = from.z < T3_GATE_Z && to.z >= T3_GATE_Z && to.x in T3_GATE_X && from.x in T3_GATE_X
            if (intoT3) return player.farmingLvl < ADVANCED_LEVEL
            return false
        }

        /**
         * The advanced tier, kept strictly inside the cache walls (an edge tile missed is better
         * than moving a player standing outside the guild, so the diagonal corners are left out):
         * the north wing (walls at x 1239 and 1258, z 3746 to 3763), and the fenced redwood yard
         * west of it (`kebos_farming_guild_t3_fence`, x 1220 to 1238, z 3744 to 3765), on both
         * levels (the redwood ladders at 1224 and 1233,3755 lead to level 1).
         */
        fun inAdvanced(coords: CoordGrid): Boolean {
            val x = coords.x
            val z = coords.z
            if (coords.level == 0 && x in 1242..1255 && z in 3747..3760) return true
            return coords.level in 0..1 && x in 1222..1236 && z in 3748..3761
        }
    }
}
