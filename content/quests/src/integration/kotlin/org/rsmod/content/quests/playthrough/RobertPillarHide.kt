package org.rsmod.content.quests.playthrough

import org.rsmod.api.player.vars.varMoveSpeed
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.bossHiddenFrom
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.movement.MoveSpeed
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Robert the Strong's Strong Arrow, as a player meets it (Wiki "Dragon Slayer II": "hide behind one of the four pillars";
 * "Make sure you are completely behind the pillar"). On his shout the player runs (a ctrl-click, by the client's run
 * toggle) to the nearest floor tile of his arena that none of his tiles nor the ones beside them can see past a pillar
 * (the real map's line of sight, as the hit itself judges it), stays there until the arrow has landed ([AWAY_TICKS]),
 * and then [RealFight] clicks Attack on him again. His numbers are untouched. Prints ROBERT-HIDE for each run and
 * ROBERT-HIT for each hit on the player. Pass it as [RealFight]'s `react` and as [org.rsmod.game.entity.util.CombatHooks]'s
 * listener for the fight.
 */
internal class RobertPillarHide(private val scope: GameTestScope, private val boss: Npc, collision: CollisionFlagMap) :
    CombatListener {
    private val lines = RayCastValidator(collision)
    private val flags = collision
    private var shoutAt = -1
    private var awayUntil = -1
    var hides = 0
        private set
    var strongArrows = 0
        private set
    /** The highest hit of his queued on the player (a strong arrow that got through is 50 or more). */
    var highest = 0
        private set

    private fun now(): Int = scope.mapClock.cycle

    fun react(npc: Npc): Boolean {
        if (npc !== boss) return false
        val p = scope.player
        if (shoutAt >= 0) {
            shoutAt = -1
            val to = hideAt(p.coords)
            val key = if (p.varMoveSpeed == MoveSpeed.Run) 0 else 1
            with(scope) { p.moveGameClick(to, key) }
            awayUntil = now() + AWAY_TICKS
            hides++
            println("ROBERT-HIDE ${now()}: from ${p.coords} (he at ${boss.coords}) to $to")
            return true
        }
        return now() < awayUntil
    }

    private fun hideAt(from: CoordGrid): CoordGrid = hideTile(lines, flags, boss.coords, from)

    override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
        if (source === boss && name.endsWith(STRONG_ARROW)) {
            shoutAt = now()
            strongArrows++
            println("ROBERT-SHOUT ${now()}: player at ${scope.player.coords}, he at ${boss.coords}")
        }
    }

    override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
        if (target !== scope.player || !hit.isFromNpc) return
        highest = maxOf(highest, hit.damage)
        println("ROBERT-HIT ${now()}: ${hit.type} ${hit.damage} in $delay at ${scope.player.coords}, he at ${boss.coords}")
    }

    override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {}

    override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {}

    override fun attackDelay(player: Player, cycles: Int) {}

    companion object {
        /** The floor tile of his arena nearest [from] that his tile ([him]) and the eight beside it can't see. */
        fun hideTile(lines: RayCastValidator, flags: CollisionFlagMap, him: CoordGrid, from: CoordGrid): CoordGrid {
            val his = (-1..1).flatMap { dx -> (-1..1).map { dz -> him.translate(dx, dz) } }
            val best =
                (ARENA_X).flatMap { x -> ARENA_Z.map { z -> CoordGrid(x, z, from.level) } }
                    .filter { (flags[it.x, it.z, it.level] and BLOCKS) == 0 }
                    .filter { tile -> his.all { bossHiddenFrom(lines, it, 1, tile) } }
                    .minByOrNull { it.chebyshevDistance(from) }
            return checkNotNull(best) { "no tile behind a pillar from him at $him" }
        }

        /** specs/robert_the_strong.toml: the special's name (CombatHooks names it "<spec key>:<name>"). */
        const val STRONG_ARROW = ":strong_arrow"
        /** The spec's hit lands 6 ticks after the shout: and 2 more. */
        const val AWAY_TICKS = 8
        /** His arena inside its invisible walls (the real map, read by a probe): the floor between x 1815-1833, z 5214-5232. */
        val ARENA_X = 1815..1833
        val ARENA_Z = 5214..5232
        /** A loc on the tile (the pillars) or no floor. */
        const val BLOCKS = 0x100 or 0x200000
    }
}
