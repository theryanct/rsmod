package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.skillXpRate
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.naturespirit.NatureSpirit
import org.rsmod.content.quests.naturespirit.NatureSpirit.Companion.NATURE_SPIRIT
import org.rsmod.map.CoordGrid

/**
 * The broken bridge to the Nature Grotto (Wiki "Bridge (Nature Grotto)"): success "about 24% at
 * level 1, and 99% at level 99" (NatureSpirit.BRIDGE_LOW/HIGH: 61/256 and 253/256); 15 Agility XP;
 * "Failing the jump will still place the player on the other side of the bridge", with "1-7
 * damage and 2 experience".
 *
 * The success roll is `randomDouble()`, the pin / 100: each level is driven just under and just
 * over its rate, so both bounds are pinned down.
 */
@Execution(ExecutionMode.SAME_THREAD)
class NatureGrottoBridgeTest {
    @Test
    fun GameTestState.`level 1 jumps under 24 percent`() = jump(level = 1, pins = intArrayOf(23), fails = false)

    @Test
    fun GameTestState.`level 1 slips at 24 percent and still lands on the island`() =
        jump(level = 1, pins = intArrayOf(24, 7), fails = true, damage = 7)

    @Test
    fun GameTestState.`level 99 jumps under 99 percent`() = jump(level = 99, pins = intArrayOf(98), fails = false)

    @Test
    fun GameTestState.`level 99 slips at 99 percent and still lands on the island`() =
        jump(level = 99, pins = intArrayOf(99, 1), fails = true, damage = 1)

    private fun GameTestState.jump(level: Int, pins: IntArray, fails: Boolean, damage: Int = 0) {
        var xpBefore = 0
        var hpBefore = 0
        runPlaythrough(
            // PlayerHitScript: the slip's queued hit lands only with it loaded.
            playthrough(NATURE_SPIRIT, NatureSpirit::class, PlayerHitScript::class) {
                setLevel("agility", level)
                // Enough to take the full hit (the test world's player starts at 1 Hitpoints).
                setLevel("hitpoints", 99)
                standAt(SWAMP_SIDE, teleport = true)
                server("before the jump") {
                    xpBefore = it.statMap.getXP(stats.agility)
                    hpBefore = it.hitpoints
                }
                pinRandom(*pins)
                locOp("druidjump_loc", "Jump", near = BRIDGE, radius = 0, from = SWAMP_SIDE)
                if (fails) expectMessage("You slip and fall into the swamp!")
                expectNear(ISLAND_SIDE, radius = 0)
                server("xp and damage") {
                    val xp = if (fails) 2.0 else 15.0
                    val expected = (xp * it.skillXpRate(stats.agility) * it.globalXpRate).toInt()
                    val gained = it.statMap.getXP(stats.agility) - xpBefore
                    check(gained == expected) { "agility +$gained xp, expected $expected" }
                    val lost = hpBefore - it.hitpoints
                    check(lost == damage) { "lost $lost hitpoints, expected $damage" }
                }
            }
        )
    }

    private companion object {
        /** NatureSpirit's jump ends: the swamp side and the island side of the bridge. */
        val SWAMP_SIDE = CoordGrid(3440, 3328, 0)
        val ISLAND_SIDE = CoordGrid(3440, 3332, 0)
        /**
         * The swamp-side jump loc, next to [SWAMP_SIDE] (real map `druidjump_loc` at 3440/3441 x
         * 3329 and 3331: the island-side pair can't be reached from the swamp).
         */
        val BRIDGE = CoordGrid(3440, 3329, 0)
    }
}
