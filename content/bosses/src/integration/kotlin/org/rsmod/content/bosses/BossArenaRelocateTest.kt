package org.rsmod.content.bosses

import com.google.inject.Injector
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.game.process.player.PlayerLogoutProcessor
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.registry.player.PlayerRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.map.collision.toggleLoc
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * A player leaving a boss arena (Bryophyta's: safe_logout, on_logout) takes their npc block and zone entry with them,
 * whichever way they go: a logout (through PlayerLogoutProcessor; its save ending on a later tick, or in the same tick,
 * before the zone update), a death, the exit. The tile left keeps no npc block, no zone keeps a logged-out player, and
 * one who is still in the world has their block on the tile they are on.
 *
 * Before PlayerRegistry.relocate, the logout set coords alone: the tile left kept an npc block for good (an npc could
 * never step there again; a large npc never where its body would cover it), and a save in the same tick left the
 * player's entry in the old zone (main, run 52051215605).
 */
class BossArenaRelocateTest {
    class Deps
    @Inject
    constructor(
        val injector: Injector,
        val registry: PlayerRegistry,
        val collision: CollisionFlagMap,
    )

    @Test
    fun GameTestState.`a logout whose save ends on a later tick leaves no npc block and no zone entry`() =
        runInjectedGameTest(Deps::class, null, BossArenaScript::class) { deps -> logout(deps, LATER_AT, sameTick = false) }

    @Test
    fun GameTestState.`a logout whose save ends in the same tick leaves no npc block and no zone entry`() =
        runInjectedGameTest(Deps::class, null, BossArenaScript::class) { deps -> logout(deps, SAME_AT, sameTick = true) }

    @Test
    fun GameTestState.`a death in the arena leaves no npc block, and the respawned player has theirs`() =
        runInjectedGameTest(Deps::class, null, BossArenaScript::class, PlayerHitScript::class, PlayerDeathScript::class) { deps ->
            val at = DEATH_AT
            stand(deps, at)
            player.queueHit(delay = 1, type = HitType.Typeless, damage = FATAL)
            advanceUntil({ !inArena(player.coords) }, timeoutTicks = DEATH_TICKS) { "still in the arena after a death: ${player.coords}" }
            advance()
            check(!npcBlocked(deps, at)) { "the tile died on, ${at.x},${at.z}: npc block not ok" }
            check(npcBlocked(deps, player.coords)) { "no npc block under the respawned player at ${player.coords}" }
            check(!inZone(deps, player, at)) { "the zone died in still has the player" }
            check(inZone(deps, player, player.coords)) { "the respawned player isn't in their zone" }
            // The test's own: the respawned player's block (the test world drops them without del).
            player.removeBlockWalkCollision(deps.collision, player.coords)
        }

    @Test
    fun GameTestState.`a death and a logout in the same tick leave no npc block and no zone entry`() =
        runInjectedGameTest(Deps::class, null, BossArenaScript::class, PlayerHitScript::class, PlayerDeathScript::class) { deps ->
            val at = BOTH_AT
            val leaving = player
            stand(deps, at)
            leaving.queueHit(delay = 1, type = HitType.Typeless, damage = FATAL)
            advanceUntil({ leaving.hitpoints == 0 }, timeoutTicks = DEATH_TICKS) { "the fatal hit didn't land: ${leaving.hitpoints}" }
            // The tick the hit landed: the death queued, not yet played out, and the logout with its save at once.
            deps.injector.getInstance(PlayerLogoutProcessor::class.java).process(leaving)
            val movedTo = leaving.coords
            check(movedTo == SAFE_LOGOUT) { "the arena's logout put the dying player at $movedTo" }
            deps.registry.del(leaving)
            // The death's own ticks after: nothing of theirs comes back on either tile.
            repeat(DEATH_TICKS) { advance() }
            check(!npcBlocked(deps, at)) { "the tile died and logged out on, ${at.x},${at.z}: npc block not ok" }
            check(!npcBlocked(deps, movedTo)) { "the safe_logout tile kept the logged-out player's npc block" }
            check(!inZone(deps, leaving, at)) { "the zone left still has the logged-out player (a ghost entry)" }
            check(!inZone(deps, leaving, movedTo)) { "the safe_logout's zone still has the logged-out player" }
        }

    @Test
    fun GameTestState.`a hidden player's logout puts down no npc block, and leaves no zone entry`() =
        runInjectedGameTest(Deps::class, null, BossArenaScript::class) { deps ->
            val at = HIDDEN_AT
            val leaving = player
            stand(deps, at)
            deps.registry.hide(leaving)
            check(!leaving.isVisible) { "hide left the player visible" }
            check(!npcBlocked(deps, at)) { "a hidden player kept the npc block at $at" }
            deps.injector.getInstance(PlayerLogoutProcessor::class.java).process(leaving)
            val movedTo = leaving.coords
            check(movedTo == SAFE_LOGOUT) { "the arena's logout put the hidden player at $movedTo" }
            // relocate moves no block for a hidden player: none was taken from [at], none put on the safe_logout.
            check(!npcBlocked(deps, movedTo)) { "the hidden player's logout put an npc block on the safe_logout tile" }
            check(inZone(deps, leaving, movedTo)) { "the hidden player's zone entry didn't follow them to the safe_logout" }
            deps.registry.del(leaving)
            check(!npcBlocked(deps, at)) { "the tile logged out on, ${at.x},${at.z}: npc block not ok" }
            check(!inZone(deps, leaving, at)) { "the zone left still has the hidden player (a ghost entry)" }
            check(!inZone(deps, leaving, movedTo)) { "the safe_logout's zone still has the logged-out hidden player" }
        }

    @Test
    fun GameTestState.`a leave through the exit leaves no npc block, and the player has theirs outside`() =
        runInjectedGameTest(Deps::class, null, BossArenaScript::class) { deps ->
            allocZoneCollision(EXIT_LAND)
            val type = findLocTypes { it.internalName == EXIT_LOC }.first()
            val loc = placeMapLoc(EXIT_AT, type)
            val at = EXIT_AT.translate(-1, 0)
            stand(deps, at)
            when (type.op.indexOfFirst { it.equals(EXIT_OP, ignoreCase = true) } + 1) {
                1 -> player.opLoc1(loc)
                2 -> player.opLoc2(loc)
                3 -> player.opLoc3(loc)
                else -> error("no $EXIT_OP on $EXIT_LOC: ${type.op.toList()}")
            }
            advanceUntil({ player.coords == EXIT_LAND }, timeoutTicks = EXIT_TICKS) { "the exit didn't lead out: at ${player.coords}" }
            advance()
            check(!npcBlocked(deps, at)) { "the tile left, ${at.x},${at.z}: npc block not ok" }
            check(npcBlocked(deps, EXIT_LAND)) { "no npc block under the player outside at $EXIT_LAND" }
            check(!inZone(deps, player, at)) { "the arena's zone still has the player" }
            check(inZone(deps, player, EXIT_LAND)) { "the player outside isn't in their zone" }
            // The test's own: the player's block outside and its exit loc's collision (the map is the whole JVM's).
            player.removeBlockWalkCollision(deps.collision, player.coords)
            deps.collision.toggleLoc(
                EXIT_AT, type.width, type.length, LocShape.CentrepieceStraight.id, LocAngle.West.id,
                type.blockWalk, type.blockRange, type.breakRouteFinding, add = false,
            )
        }

    /** [at] in the arena, block and zone entry down (as the probe saw them on main). */
    private fun GameTestScope.stand(deps: Deps, at: CoordGrid) {
        player.teleport(at)
        advance()
        check(npcBlocked(deps, at)) { "no npc block under the player at $at" }
        check(inZone(deps, player, at)) { "the player isn't in their zone at $at" }
    }

    /**
     * A real logout at [at]: PlayerLogoutProcessor (the logout handlers, the arena's among them, then the save queued),
     * and the save's end, AccountRegistry.handleLogout's PlayerRegistry.del, a tick later or at once.
     */
    private fun GameTestScope.logout(deps: Deps, at: CoordGrid, sameTick: Boolean) {
        val leaving = player
        stand(deps, at)
        deps.injector.getInstance(PlayerLogoutProcessor::class.java).process(leaving)
        val movedTo = leaving.coords
        check(movedTo == SAFE_LOGOUT) { "the arena's logout put them at $movedTo" }
        if (!sameTick) advance()
        deps.registry.del(leaving)
        check(!npcBlocked(deps, at)) { "the tile logged out on, ${at.x},${at.z}: npc block not ok" }
        check(!npcBlocked(deps, movedTo)) { "the safe_logout tile kept the logged-out player's npc block" }
        check(!inZone(deps, leaving, at)) { "the zone left still has the logged-out player (a ghost entry)" }
        check(!inZone(deps, leaving, movedTo)) { "the safe_logout's zone still has the logged-out player" }
    }

    private fun npcBlocked(deps: Deps, at: CoordGrid): Boolean =
        (deps.collision[at.x, at.z, at.level] and CollisionFlag.BLOCK_NPCS) != 0

    private fun inZone(deps: Deps, who: Player, at: CoordGrid): Boolean =
        deps.registry.zones[ZoneKey.from(at)]?.contains(who) == true

    private fun inArena(at: CoordGrid): Boolean = at.level == 0 && at.x in 3204..3240 && at.z in 9918..9950

    private companion object {
        /** specs/bryophyta.toml: inside her arena (area 3204-3240, 9918-9950), its safe_logout, its exit and land. */
        val LATER_AT = CoordGrid(3220, 9935, 0)
        val SAME_AT = CoordGrid(3222, 9935, 0)
        val DEATH_AT = CoordGrid(3224, 9935, 0)
        val BOTH_AT = CoordGrid(3220, 9940, 0)
        val HIDDEN_AT = CoordGrid(3222, 9940, 0)
        val EXIT_AT = CoordGrid(3226, 9938, 0)
        val SAFE_LOGOUT = CoordGrid(3174, 9900, 0)
        val EXIT_LAND = CoordGrid(3174, 9900, 0)
        const val EXIT_LOC = "gb_moss_caverock_exit"
        const val EXIT_OP = "Clamber"
        const val FATAL = 1000
        const val DEATH_TICKS = 30
        const val EXIT_TICKS = 20
    }
}
