package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.route.RayCastValidator
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.SpecSpecial
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.Hit
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * A quest boss's specials that come when a player's hit lands on him (SCHEMA.md): `hit_from_afar` (Dessous, Treus Dayth:
 * whoever hits him from afar finds him beside them) and `hp_below_once` (Treus: once, low on health, he goes elsewhere
 * in the room). Each [QuestBossFight] has its own.
 */
public class BossHitSpecials
@Inject
constructor(
    private val random: GameRandom,
    private val players: PlayerList,
    private val npcRepo: NpcRepository,
    private val collision: CollisionFlagMap,
    private val lines: RayCastValidator,
    private val room: RoomBeside,
    private val attacks: BossSpecAttacks,
) {
    /** Per boss npc: how often he came to a player who hit him from afar. */
    private val fromAfar = java.util.IdentityHashMap<Npc, Int>()

    /** Per boss npc: the `hp_below_once` specials he has had. */
    private val onceDone = java.util.IdentityHashMap<Npc, MutableSet<String>>()

    /** Per boss npc: the tick of his last move, so two hits in one tick move him once. */
    private val movedAt = java.util.IdentityHashMap<Npc, Int>()

    /** On each hit that lands on him (his npc's one `onNpcHit`, in [QuestBossFight]). */
    internal fun landed(spec: BossSpec, npc: Npc, hit: Hit) {
        // TRACE (two reds on 50679294468), removed before review.
        println("TRACE-AFAR landed ${spec.key} hp ${npc.hitpoints}/${npc.baseHitpointsLvl} at ${npc.coords} slot ${npc.isSlotAssigned} fromPlayer ${hit.isFromPlayer} source ${if (hit.isFromPlayer) hit.resolvePlayerSource(players)?.coords else null} clock ${npc.currentMapClock} moved ${movedAt[npc]}")
        if (npc.hitpoints <= 0 || !npc.isSlotAssigned) return
        if (!hit.isFromPlayer) return
        val player = hit.resolvePlayerSource(players) ?: return
        if (player.coords.level != npc.coords.level) return
        for (special in spec.specials) {
            when {
                HIT_FROM_AFAR in special.trigger -> {
                    val tiles = (special.trigger[HIT_FROM_AFAR] as Number).toInt()
                    if (distance(npc, player.coords) > tiles && moves(npc)) {
                        if (!appearBeside(spec, special, npc, player)) return
                    }
                }
                HP_BELOW_ONCE in special.trigger -> {
                    val percent = (special.trigger[HP_BELOW_ONCE] as Number).toInt()
                    if (npc.hitpoints * 100 >= npc.baseHitpointsLvl * percent) continue
                    if (!onceDone.getOrPut(npc) { HashSet() }.add(special.name)) continue
                    if (moves(npc)) teleportNear(spec, special, npc)
                }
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
        val to = room.find(player.coords, npc.type.size)
        println("TRACE-AFAR beside ${player.coords} -> $to")
        to ?: return true
        PathingEntityCommon.telejump(npc, collision, to)
        return true
    }

    /** `teleport_near`: a free tile at most `within` from where he stands that he could walk to in a line. */
    private fun teleportNear(spec: BossSpec, special: SpecSpecial, npc: Npc) {
        val within = (special.params["within"] as? Number)?.toInt() ?: return
        val size = npc.type.size
        val from = npc.coords
        repeat(TRIES) {
            val to = from.translate(random.of(-within, within), random.of(-within, within))
            if (to == from) return@repeat
            if (!covered(to, size).all { free(it) }) return@repeat
            if (!lines.hasLineOfWalk(from, to, srcWidth = size, srcLength = size, destWidth = size, destLength = size)) return@repeat
            attacks.happens(spec, special, npc)
            PathingEntityCommon.telejump(npc, collision, to)
            println("TRACE-AFAR near $from -> $to")
            return
        }
        println("TRACE-AFAR near $from: no tile in $TRIES tries")
    }

    private fun covered(at: CoordGrid, size: Int): List<CoordGrid> =
        (0 until size).flatMap { dx -> (0 until size).map { dz -> at.translate(dx, dz) } }

    private fun free(tile: CoordGrid): Boolean = collision[tile.x, tile.z, tile.level] and TAKEN == 0

    private fun forget(npc: Npc) {
        fromAfar -= npc
        onceDone -= npc
        movedAt -= npc
    }

    /** A dead boss's counts go (a new one starts afresh). */
    internal fun died(npc: Npc): Unit = forget(npc)

    internal companion object {
        const val HIT_FROM_AFAR: String = "hit_from_afar"
        const val HP_BELOW_ONCE: String = "hp_below_once"
        private const val TRIES = 20
        private const val TAKEN =
            CollisionFlag.BLOCK_WALK or CollisionFlag.LOC or CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS
    }
}
