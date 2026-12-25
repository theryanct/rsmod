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

    /**
     * The Hunllef's (Wiki: "Every sixth off-prayer attack ... including attacks which deal zero damage"): with
     * countsZeros, six hits switch him whatever they dealt, zeros included. Without it the same six zeros do nothing.
     */
    @Test
    fun GameTestState.`counting zeros, the sixth hit switches him whatever it dealt`() = runGameTest {
        val npc = anyNpc()
        val switch = BossPrayerSwitch(listOf(HitType.Melee, HitType.Ranged, HitType.Magic), switchAfterDamage = 0, pauseTicks = 0, minHits = 6, countsZeros = true)
        switch.start(npc, HitType.Magic)
        // Hits into his prayer (magic) never count, zeros or not.
        repeat(7) { check(!switch.hurt(npc, HitType.Magic, if (it % 2 == 0) 0 else 20)) { "a hit into his prayer switched him" } }
        check(switch.hits(npc) == 0) { "hits into his prayer counted: ${switch.hits(npc)}" }
        repeat(5) { check(!switch.hurt(npc, HitType.Ranged, 0)) { "switched on zero number ${it + 1}" } }
        check(switch.hits(npc) == 5) { "5 zeros counted ${switch.hits(npc)}" }
        check(switch.hurt(npc, HitType.Melee, 0) && switch.protecting(npc) == HitType.Melee) { "the sixth didn't switch him to its style" }
        check(switch.hits(npc) == 0) { "the count didn't start again" }
        val plain = BossPrayerSwitch(listOf(HitType.Melee, HitType.Ranged, HitType.Magic), switchAfterDamage = 1, pauseTicks = 0, minHits = 6)
        plain.start(npc, HitType.Magic)
        repeat(6) { check(!plain.hurt(npc, HitType.Melee, 0)) { "a zero counted without countsZeros" } }
        check(plain.protecting(npc) == HitType.Magic && plain.hits(npc) == 0) { "zeros moved the plain switch" }
        // Refused: countsZeros with a damage threshold, or with one hit.
        check(runCatching { BossPrayerSwitch(listOf(HitType.Melee), 10, 0, minHits = 6, countsZeros = true) }.isFailure) { "damage threshold accepted" }
        check(runCatching { BossPrayerSwitch(listOf(HitType.Melee), 0, 0, minHits = 1, countsZeros = true) }.isFailure) { "minHits 1 accepted" }
    }

    private fun GameTestScope.anyNpc(): Npc {
        allocZoneCollision(SPOT)
        return spawnNpc(SPOT, npcTypes.values.first { it.internalName == "tormented_demon_quest_1" })
    }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)
    }
}
