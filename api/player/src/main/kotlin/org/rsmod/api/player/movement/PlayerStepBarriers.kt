package org.rsmod.api.player.movement

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * Per-player invisible barriers: a content script [register]s a check, and the movement processor
 * asks [blocks] before every single step of a route (each step of a run too). A vetoed step ends
 * the route where the player stands, as freeze does. Collision flags can't do this because they
 * are global; a barrier lets one player through and stops another (e.g. a guild tier gate that
 * needs a skill level).
 *
 * Cost: one call per registered barrier per step, with no allocation (an indexed loop). The
 * Farming Guild tier gates (FarmingGuildTiers) are always registered, so in production every step
 * of every player makes that call; each barrier must stay a cheap int/coord comparison.
 *
 * No per-player step check existed to reuse (checked 2026-12-13): PlayerMovementProcessor only
 * refuses movement for freeze/bind (the whole route, not a step); `AreaBlocks` (api/player/area)
 * blocks teleports and prayers, not walking; `Wilderness` (api/player/wilderness) only reports a
 * level; `onArea` / WalkTrigger events fire after a step has landed; `OpInterceptors` claims
 * interactions; `NpcHuntRules` vetoes npc hunting; engine/routefinder collision is global.
 */
@Singleton
public class PlayerStepBarriers @Inject constructor() {
    /** Returns true when [Player] may not step from the first tile to the second. */
    public fun interface Barrier {
        public fun blocks(player: Player, from: CoordGrid, to: CoordGrid): Boolean
    }

    private val barriers = ArrayList<Barrier>()

    @Synchronized
    public fun register(barrier: Barrier) {
        barriers += barrier
    }

    public fun blocks(player: Player, from: CoordGrid, to: CoordGrid): Boolean {
        // Indexed: no iterator allocated on this per-step path.
        for (i in barriers.indices) {
            if (barriers[i].blocks(player, from, to)) return true
        }
        return false
    }
}
