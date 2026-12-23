package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossPrayerSwitch
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

/**
 * [BossPrayerSwitch] with its own parameters (not the Tormented Demon's): the switch comes at exactly the threshold,
 * to the style of the hit that reached it, with the pause; a typeless hit counts but keeps his prayer; a style he
 * can't pray against counts but keeps it too; the count starts again after a switch.
 */
class BossPrayerSwitchTest {
    @Test
    fun GameTestState.`switches at exactly the threshold to the last style, with the pause`() = runGameTest {
        val npc = anyNpc()
        val switch = BossPrayerSwitch(listOf(HitType.Melee, HitType.Magic), switchAfterDamage = 100, pauseTicks = 3)
        switch.start(npc, HitType.Melee)
        check(switch.blocks(npc, HitType.Melee) && !switch.blocks(npc, HitType.Magic) && !switch.blocks(npc, HitType.Typeless))
        check(!switch.hurt(npc, HitType.Magic, 99) && switch.protecting(npc) == HitType.Melee) { "switched before 100" }
        val clock = npc.currentMapClock
        check(switch.hurt(npc, HitType.Magic, 1)) { "no switch at exactly 100" }
        check(switch.protecting(npc) == HitType.Magic && switch.taken(npc) == 0) { "${switch.protecting(npc)}, ${switch.taken(npc)}" }
        check(npc.actionDelay >= clock + 3) { "no 3-tick pause: ${npc.actionDelay} at $clock" }
    }

    @Test
    fun GameTestState.`a typeless hit or a style he can't pray counts but keeps his prayer`() = runGameTest {
        val npc = anyNpc()
        val switch = BossPrayerSwitch(listOf(HitType.Melee, HitType.Magic), switchAfterDamage = 50, pauseTicks = 0)
        switch.start(npc, HitType.Magic)
        check(switch.hurt(npc, HitType.Typeless, 50) && switch.protecting(npc) == HitType.Magic) { "typeless picked a style" }
        check(switch.hurt(npc, HitType.Ranged, 60) && switch.protecting(npc) == HitType.Magic) { "ranged isn't one of his styles" }
        check(!switch.hurt(npc, HitType.Melee, 0) && switch.taken(npc) == 0) { "a 0 counted" }
        switch.stop(npc)
        check(switch.protecting(npc) == null && !switch.hurt(npc, HitType.Melee, 99)) { "stopped, still counting" }
    }

    /** Demonic gorillas' numbers: 70 damage is not enough without 4 hits that dealt damage, and the reverse. */
    @Test
    fun GameTestState.`with minHits both the hits and the damage are needed`() = runGameTest {
        val npc = anyNpc()
        val switch = BossPrayerSwitch(listOf(HitType.Melee, HitType.Ranged, HitType.Magic), switchAfterDamage = 70, pauseTicks = 0, minHits = 4)
        switch.start(npc, HitType.Melee)
        check(!switch.hurt(npc, HitType.Ranged, 69)) { "switched on one hit" }
        check(!switch.hurt(npc, HitType.Ranged, 10) && !switch.hurt(npc, HitType.Ranged, 10)) { "switched on 3 hits, 89 damage" }
        check(!switch.hurt(npc, HitType.Ranged, 0) && switch.hits(npc) == 3) { "a 0 counted as a hit: ${switch.hits(npc)}" }
        check(switch.hurt(npc, HitType.Magic, 1) && switch.protecting(npc) == HitType.Magic) { "no switch on the 4th hit at 90" }
        check(switch.hits(npc) == 0 && switch.taken(npc) == 0) { "the counts didn't start again" }
        // The reverse: 4 small hits, under 70.
        repeat(4) { check(!switch.hurt(npc, HitType.Melee, 5)) { "switched under 70 damage" } }
        check(switch.hurt(npc, HitType.Melee, 50) && switch.protecting(npc) == HitType.Melee) { "no switch at 5 hits, 70 damage" }
        // The default (1) is the Tormented Demon's: damage alone.
        val td = BossPrayerSwitch(listOf(HitType.Melee, HitType.Magic), switchAfterDamage = 70, pauseTicks = 0)
        td.start(npc, HitType.Melee)
        check(td.hurt(npc, HitType.Magic, 70)) { "the default needs more than one hit" }
    }

    private fun GameTestScope.anyNpc(): Npc {
        allocZoneCollision(SPOT)
        return spawnNpc(SPOT, npcTypes.values.first { it.internalName == "tormented_demon_quest_1" })
    }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)
    }
}
