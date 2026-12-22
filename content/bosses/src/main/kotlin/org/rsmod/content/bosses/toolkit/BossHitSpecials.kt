package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.SpecSpecial
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.Hit
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * A quest boss's specials that come when a player's hit lands on him (SCHEMA.md): `hit_from_afar` (Dessous: whoever hits
 * him from afar finds him beside them). Each [QuestBossFight] has its own.
 */
public class BossHitSpecials
@Inject
constructor(
    private val players: PlayerList,
    private val npcRepo: NpcRepository,
    private val collision: CollisionFlagMap,
    private val room: RoomBeside,
    private val attacks: BossSpecAttacks,
    private val interactions: AiPlayerInteractions,
) {
    /** Per boss npc: how often he came to a player who hit him from afar. */
    private val fromAfar = java.util.IdentityHashMap<Npc, Int>()

    /** Per boss npc: the tick of his last move, so two hits in one tick move him once. */
    private val movedAt = java.util.IdentityHashMap<Npc, Int>()

    /** On each hit that lands on him (his npc's one `onNpcHit`, in [QuestBossFight]). */
    internal fun landed(spec: BossSpec, npc: Npc, hit: Hit) {
        // A boss gone some other way (the quest's timer, a player who left) leaves no count behind.
        fromAfar.keys.removeIf { !it.isSlotAssigned }
        movedAt.keys.removeIf { !it.isSlotAssigned }
        if (npc.hitpoints <= 0 || !npc.isSlotAssigned) return
        if (!hit.isFromPlayer) return
        val player = hit.resolvePlayerSource(players) ?: return
        if (player.coords.level != npc.coords.level) return
        for (special in spec.specials) {
            if (HIT_FROM_AFAR !in special.trigger) continue
            val tiles = (special.trigger[HIT_FROM_AFAR] as Number).toInt()
            if (distance(npc, player.coords) > tiles && moves(npc)) {
                if (!appearBeside(spec, special, npc, player)) return
            }
        }
    }

    /** False once a move was made this tick. */
    private fun moves(npc: Npc): Boolean = movedAt.put(npc, npc.currentMapClock) != npc.currentMapClock

    /** The tiles between [tile] and the nearest tile under [npc] (0 = on him, 1 = beside him). */
    private fun distance(npc: Npc, tile: CoordGrid): Int {
        val size = npc.type.size
        val x = tile.x.coerceIn(npc.coords.x, npc.coords.x + size - 1)
        val z = tile.z.coerceIn(npc.coords.z, npc.coords.z + size - 1)
        return maxOf(kotlin.math.abs(tile.x - x), kotlin.math.abs(tile.z - z))
    }

    /**
     * `appear_beside`: he stands next to [player] at once. `goes_after = N`: the Nth time he goes instead, after
     * `goes_say`, for good (the quest calls him up again). False when he went.
     */
    private fun appearBeside(spec: BossSpec, special: SpecSpecial, npc: Npc, player: Player): Boolean {
        val times = (fromAfar[npc] ?: 0) + 1
        fromAfar[npc] = times
        attacks.happens(spec, special, npc)
        val goesAfter = (special.params["goes_after"] as? Number)?.toInt()
        if (goesAfter != null && times >= goesAfter) {
            (special.params["goes_say"] as? String)?.let { npc.say(it) }
            forget(npc)
            npcRepo.del(npc, Int.MAX_VALUE)
            return false
        }
        val to = room.find(player.coords, npc.type.size) ?: return true
        npc.abortRoute()
        PathingEntityCommon.telejump(npc, collision, to)
        // He came to fight them (trace 50680327285: left alone he walked off the way he had been going).
        npc.opPlayer2(player, interactions)
        return true
    }

    private fun forget(npc: Npc) {
        fromAfar -= npc
        movedAt -= npc
    }

    /** A dead boss's counts go (a new one starts afresh). */
    internal fun died(npc: Npc): Unit = forget(npc)

    internal companion object {
        const val HIT_FROM_AFAR: String = "hit_from_afar"
    }
}
