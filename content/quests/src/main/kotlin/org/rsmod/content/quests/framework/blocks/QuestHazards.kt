package org.rsmod.content.quests.framework.blocks

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.IdentityHashMap
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.content.bosses.toolkit.AoeTarget
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.spot.SpotanimType
import org.rsmod.map.CoordGrid

/**
 * A quest's timed hazards (`[quest] hazards`, v5 extension 11): something thrown at a player while their `when` holds,
 * every `every` ticks, onto the tile they stand on as it is thrown, landing `land_ticks` later. Its warning
 * (`tile_spotanim`) shows on that tile each tick until it lands; landing, `damage` hits typeless (prayer takes nothing
 * off), the first number on the tile itself and the second within one tile (AoeTarget.edgeHits, the boss toolkit's
 * rings).
 *
 * - Only the player it was thrown at is hit, whoever else stands there. The warning is a map spotanim: everyone near
 *   sees it (no per-player one exists), bystanders are never hurt.
 * - None is thrown while the player is in a chat, a jump or a scene (a modal or a delay); one already falling when they
 *   enter one lands without damage, as does one whose `when` no longer holds as it lands (the last kill, a death, an
 *   escape off the deck).
 * - Each player's timers are kept by the Player itself, so a logout ends them and a login starts clean (first throw
 *   `every` ticks after `when` first holds).
 */
@Singleton
public class QuestHazards
@Inject
constructor(
    private val players: PlayerList,
    private val ticks: QuestTicks,
    private val worldRepo: WorldRepository,
    private val clock: MapClock,
) {
    /** One bound hazard: [applies] is its `when`. */
    public class Bound(
        public val name: String,
        public val every: Int,
        public val landTicks: Int,
        public val tile: SpotanimType,
        public val land: SpotanimType?,
        public val damage: List<Int>,
        public val applies: (Player) -> Boolean,
    )

    private class Falling(val hazard: Bound, val at: CoordGrid, val landsAt: Int)

    private class State {
        val next = HashMap<String, Int>()
        val falling = ArrayList<Falling>()
    }

    init {
        live = this
    }

    private val logger = InlineLogger()
    private val bound = ArrayList<Bound>()

    // transient: a hazard's timers and what is falling, per Player object: a logout drops them, a login starts clean.
    private val states = IdentityHashMap<Player, State>()

    private var running = false

    /** Throws so far, every player's (tests read it). */
    public var thrown: Int = 0
        private set

    public fun add(hazard: Bound) {
        bound.removeIf { it.name == hazard.name }
        bound += hazard
        if (!running) {
            running = true
            ticks.add {
                tick()
                true
            }
        }
    }

    /** What is falling at [player] now (tests: a bystander has none). */
    public fun fallingAt(player: Player): List<CoordGrid> = states[player]?.falling?.map { it.at }.orEmpty()

    private fun tick() {
        val now = clock.cycle
        states.keys.removeIf { !it.isSlotAssigned || players.none { p -> p === it } }
        for (player in players) {
            if (!player.isSlotAssigned) continue
            // One player's failure (a `when` that throws, say) ends that player's state only: the loop and everyone
            // else's go on, and theirs starts clean on a later tick.
            try {
                tick(player, now)
            } catch (t: Exception) {
                states.remove(player)
                logger.error(t) { "quest hazard tick failed for $player: $t" }
            }
        }
    }

    private fun tick(player: Player, now: Int) {
        val held = bound.filter { it.applies(player) }
        val state = states[player]
        if (held.isEmpty() && state == null) return
        val s = state ?: State().also { states[player] = it }
        land(player, s, now)
        for (hazard in bound) {
            if (hazard !in held) {
                s.next.remove(hazard.name)
                continue
            }
            val next = s.next.getOrPut(hazard.name) { now + hazard.every }
            if (now < next || player.isAccessProtected) continue
            s.next[hazard.name] = now + hazard.every
            s.falling += Falling(hazard, player.coords, now + hazard.landTicks)
            thrown++
        }
        for (f in s.falling) worldRepo.spotanimMap(f.hazard.tile, f.at)
        if (s.falling.isEmpty() && s.next.isEmpty()) states.remove(player)
    }

    private fun land(player: Player, s: State, now: Int) {
        val due = s.falling.filter { it.landsAt <= now }
        if (due.isEmpty()) return
        s.falling.removeAll(due)
        for (f in due) {
            f.hazard.land?.let { worldRepo.spotanimMap(it, f.at) }
            if (player.isAccessProtected || !f.hazard.applies(player)) continue
            val onTile = f.hazard.damage[0]
            val beside = f.hazard.damage.getOrElse(1) { 0 }
            val radius = f.hazard.damage.size - 1
            for (hit in AoeTarget.edgeHits(player.coords, listOf(f.at), radius, onTile..onTile, beside..beside)) {
                if (hit.first > 0) player.queueHit(0, HitType.Typeless, hit.first)
            }
        }
    }

    public companion object {
        /** The world's hazards (tests read what is falling). */
        @Volatile public var live: QuestHazards? = null
    }
}
