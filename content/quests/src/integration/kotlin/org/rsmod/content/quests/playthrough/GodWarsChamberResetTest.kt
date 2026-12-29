package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.quests.godwars.GodWarsDungeon
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

/**
 * A general's chamber resets once its last player is out (specs/general_graardor.toml: `reset = ["on_leave", "on_logout"]`; Wiki
 * "K'ril Tsutsaroth": "If all players leave, his health and stats will be reset."), entered by the big door
 * (GodWarsDungeon.generalDoor -> BossArenas.enter). Graardor's door, from the chamber's tiles in GodWarsDungeon.Chamber.
 */
class GodWarsChamberResetTest {
    @Test
    fun GameTestState.`graardor's chamber resets when the last player is out, not before`() =
        // PlayerHitScript: the queued 200 below lands only through it (hit_queues.standard); without it the other
        // never died and stayed inside (focused 52382779477).
        runGameTest(GodWarsDungeon::class, BossArenaScript::class, PlayerDeathScript::class, PlayerHitScript::class) {
            val door = setUp()
            val general = npc("godwars_bandos_avatar", SPAWN.translate(2, 0))
            val sergeants = SERGEANTS.map { (name, at) -> npc(name, at) }
            val other = registerPlayer(OUTSIDE, uuid = 778L)
            for (p in listOf(player, other)) {
                p.setBaseLevel(stats.hitpoints, 99)
                p.setCurrentLevel(stats.hitpoints, 99)
                p.placeAt(OUTSIDE)
                goThrough(p, door, to = INSIDE)
            }
            hurt(general, sergeants)

            // The first one out by the door: the other is still inside, so nothing resets.
            goThrough(player, door, to = OUTSIDE)
            advance(ticks = WAIT_TICKS)
            check(general.hitpoints < general.baseHitpointsLvl) { "reset with a player still inside: hp=${general.hitpoints}" }
            check(sergeants.all { it.hitpoints == 1 }) { "a sergeant reset with a player still inside: ${sergeants.map { it.hitpoints }}" }

            // The other dies inside: now nobody is, so he and his sergeants are fresh.
            other.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
            advanceUntil({ general.hitpoints == general.baseHitpointsLvl }, timeoutTicks = DEATH_TICKS) {
                "not reset after the last player's death: hp=${general.hitpoints}; the other at ${other.coords}"
            }
            check(general.coords == SPAWN) { "not back on his spawn: ${general.coords}" }
            check(sergeants.all { it.hitpoints == it.baseHitpointsLvl }) { "sergeants not reset: ${sergeants.map { it.hitpoints }}" }

            // One player alone, in and out by the door.
            hurt(general, sergeants)
            goThrough(player, door, to = INSIDE)
            goThrough(player, door, to = OUTSIDE)
            advanceUntil({ general.hitpoints == general.baseHitpointsLvl }, timeoutTicks = WAIT_TICKS) {
                "not reset after the only player left by the door: hp=${general.hitpoints}"
            }
            check(sergeants.all { it.hitpoints == it.baseHitpointsLvl }) { "sergeants not reset: ${sergeants.map { it.hitpoints }}" }
        }

    private fun GameTestScope.setUp(): BoundLocInfo {
        for (c in listOf(OUTSIDE, SPAWN, CoordGrid(2870, 5366, 2))) {
            for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(c.translate(dx, dz))
        }
        val type = findLocTypes { it.internalName == "godwars_dungeon_door_normal" }.first()
        return placeMapLoc(DOOR, type, LocShape.CentrepieceStraight, LocAngle.West)
    }

    private fun GameTestScope.npc(name: String, at: CoordGrid): Npc =
        spawnNpc(at, npcTypes.values.first { it.internalName == name })

    private fun hurt(general: Npc, sergeants: List<Npc>) {
        general.hitpoints = general.baseHitpointsLvl / 2
        for (s in sergeants) s.hitpoints = 1
    }

    /** [p] uses the door's Open and lands on [to]. */
    private fun GameTestScope.goThrough(p: Player, door: BoundLocInfo, to: CoordGrid) {
        val type = locTypes[door]
        val slot = type.op.indexOfFirst { it.equals("Open", ignoreCase = true) } + 1
        when (slot) {
            1 -> p.opLoc1(door)
            2 -> p.opLoc2(door)
            3 -> p.opLoc3(door)
            else -> error("the door has no Open op: ${type.op.toList()}")
        }
        advanceUntil({ p.coords == to }, timeoutTicks = 10) { "Open didn't take ${p.uuid} to $to: at ${p.coords}" }
    }

    private companion object {
        /** GodWarsDungeon.Chamber.Bandos. */
        val DOOR = CoordGrid(2863, 5354, 2)
        val OUTSIDE = CoordGrid(2862, 5354, 2)
        val INSIDE = CoordGrid(2864, 5354, 2)
        /** specs/general_graardor.toml's arena spawn. */
        val SPAWN = CoordGrid(2872, 5358, 2)
        /** His three sergeants, on tiles in his chamber (x 2864-2876, z 5351-5369). */
        val SERGEANTS =
            listOf(
                "godwars_sergeant_goblin1" to CoordGrid(2869, 5361, 2),
                "godwars_sergeant_goblin2" to CoordGrid(2875, 5361, 2),
                "godwars_sergeant_goblin3" to CoordGrid(2872, 5364, 2),
            )
        /** The arena's inside check (every 4 ticks) twice over. */
        const val WAIT_TICKS = 10
        /** A player's death and respawn, then the check. */
        const val DEATH_TICKS = 20
    }
}
