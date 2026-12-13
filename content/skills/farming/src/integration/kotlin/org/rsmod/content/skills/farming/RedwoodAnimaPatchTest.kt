package org.rsmod.content.skills.farming

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.inv.LocUOpScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.varbit.UnpackedVarBitType
import org.rsmod.map.CoordGrid

/**
 * The Farming Guild's redwood patch (Wiki "Redwood tree (Farming)") and anima patch (Wiki "Kronos
 * plant"): rake, plant, grow on the skewed farming clock, check health, cut a side for redwood
 * logs (the side cuts out and comes back), clear a dead anima plant, and the level refusals.
 * Transmit values are the cache's (`farming_transmit_i` / `farming_transmit_m` multilocs).
 */
@Execution(ExecutionMode.SAME_THREAD) // skews the shared farming clock
class RedwoodAnimaPatchTest {
    @Test
    fun GameTestState.`redwood from sapling to check-health and a cut side`() =
        runGameTest(Farming::class, LocUOpScript::class) {
            try {
                player.setFeature(Feature.NotedGathering, false)
                player.stats[stats.farming] = 90
                player.stats[stats.woodcutting] = 90
                val transmit = varbit("farming_transmit_i")
                val baseType = loc("farming_redwood_tree_patch_0_5")
                val patch = placeMapLoc(REDWOOD, baseType)
                player.teleport(REDWOOD_STAND)
                player.clearInv()
                player.inv[0] = InvObj(obj("plantpot_redwood_tree_sapling"))
                player.inv[1] = InvObj(obj("rake"))
                player.inv[2] = InvObj(obj("spade"))
                player.inv[3] = InvObj(obj("bronze_axe"))
                FarmingHooks.refresh(player)

                rake(patch, baseType, transmit)
                val farmingXp = player.statMap.getFineXP(stats.farming)
                player.useOnLoc(patch, 0)
                advanceUntil({ player.vars[transmit] == 8 }, timeoutTicks = 10) {
                    "not planted: transmit=${player.vars[transmit]}"
                }
                assertTrue(player.inv.count(obj("plantpot_redwood_tree_sapling")) == 0) { "sapling still carried" }
                // Wiki: 230 planting xp (fine xp is xp x 10).
                assertTrue(player.statMap.getFineXP(stats.farming) - farmingXp >= 2_300) { "no planting xp" }

                // Wiki: 10 stages x 640 min.
                FarmingClock.skewMinutes += 6_400
                FarmingHooks.refresh(player)
                assertTrue(player.vars[transmit] == 37) { "not grown: transmit=${player.vars[transmit]}" }

                val checkXp = player.statMap.getFineXP(stats.farming)
                opNamed(patch, baseType, transmit, "Check-health")
                advanceUntil({ player.vars[transmit] == 18 }, timeoutTicks = 10) {
                    "not checked: transmit=${player.vars[transmit]}"
                }
                // Wiki: 22,450 check-health xp.
                assertTrue(player.statMap.getFineXP(stats.farming) - checkXp >= 224_500) { "no check-health xp" }

                // Level 1: the 1_2 side has "Cut" once checked.
                val sideType = loc("farming_redwood_tree_patch_1_2")
                val side = placeMapLoc(REDWOOD_SIDE, sideType)
                player.teleport(REDWOOD_SIDE_STAND)
                FarmingHooks.refresh(player)
                assertTrue(player.vars[transmit] == 18) { "level 1 refresh: transmit=${player.vars[transmit]}" }
                val logs = obj("redwood_logs")
                val woodcuttingXp = player.statMap.getFineXP(stats.woodcutting)
                // The next two rolls 0: the cut succeeds (statRandom reads 0.0) and the 1/11 side
                // roll cuts the side out.
                random.fill(0, 2)
                opNamed(side, sideType, transmit, "Cut")
                advanceUntil({ player.inv.count(logs) > 0 }, timeoutTicks = 20) { "no redwood logs" }
                // Woodcutting: the redwood tree's 380 xp.
                assertTrue(player.statMap.getFineXP(stats.woodcutting) - woodcuttingXp >= 3_800) { "no woodcutting xp" }
                // Cache: 40 + the mask of cut-out sides (bit 0 = the 1_2 side).
                advanceUntil({ player.vars[transmit] == 41 }, timeoutTicks = 5) {
                    "side not cut out: transmit=${player.vars[transmit]}"
                }
                // Wiki: the side respawns after 200 ticks (2 minutes).
                FarmingClock.skewMinutes += 3
                FarmingHooks.refresh(player)
                assertTrue(player.vars[transmit] == 18) { "side did not respawn: transmit=${player.vars[transmit]}" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    @Test
    fun GameTestState.`kronos plant grows to dead and clears`() =
        runGameTest(Farming::class, LocUOpScript::class) {
            try {
                player.stats[stats.farming] = 76
                val transmit = varbit("farming_transmit_m")
                val baseType = loc("farming_anima_patch_1")
                val patch = placeMapLoc(ANIMA, baseType)
                player.teleport(ANIMA_STAND)
                player.clearInv()
                player.inv[0] = InvObj(obj("kronos_seed"))
                player.inv[1] = InvObj(obj("rake"))
                player.inv[2] = InvObj(obj("spade"))
                player.inv[3] = InvObj(obj("dibber"))
                FarmingHooks.refresh(player)

                rake(patch, baseType, transmit)
                val farmingXp = player.statMap.getFineXP(stats.farming)
                player.useOnLoc(patch, 0)
                // Cache: kronos 26 seedling .. 34 dead.
                advanceUntil({ player.vars[transmit] == 26 }, timeoutTicks = 10) {
                    "not planted: transmit=${player.vars[transmit]}"
                }
                // Wiki: 100 planting xp.
                assertTrue(player.statMap.getFineXP(stats.farming) - farmingXp >= 1_000) { "no planting xp" }

                // Wiki: 8 stages x 640 min, then it dies.
                FarmingClock.skewMinutes += 5_120
                FarmingHooks.refresh(player)
                assertTrue(player.vars[transmit] == 34) { "not dead: transmit=${player.vars[transmit]}" }

                opNamed(patch, baseType, transmit, "Clear")
                advanceUntil({ player.vars[transmit] == 3 }, timeoutTicks = 10) {
                    "not cleared: transmit=${player.vars[transmit]}"
                }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    @Test
    fun GameTestState.`redwood sapling needs farming 90`() =
        runGameTest(Farming::class, LocUOpScript::class) {
            player.stats[stats.farming] = 89
            val transmit = varbit("farming_transmit_i")
            val baseType = loc("farming_redwood_tree_patch_0_5")
            val patch = placeMapLoc(REDWOOD, baseType)
            player.teleport(REDWOOD_STAND)
            player.clearInv()
            val sapling = obj("plantpot_redwood_tree_sapling")
            player.inv[0] = InvObj(sapling)
            player.inv[1] = InvObj(obj("rake"))
            player.inv[2] = InvObj(obj("spade"))
            FarmingHooks.refresh(player)
            rake(patch, baseType, transmit)
            player.useOnLoc(patch, 0)
            expectMessage("You must be a Level 90 Farmer to plant those.")
            assertTrue(player.inv.count(sapling) == 1 && player.vars[transmit] == 3) { "planted below 90" }
        }

    @Test
    fun GameTestState.`anima seed needs farming 76`() =
        runGameTest(Farming::class, LocUOpScript::class) {
            player.stats[stats.farming] = 75
            val transmit = varbit("farming_transmit_m")
            val baseType = loc("farming_anima_patch_1")
            val patch = placeMapLoc(ANIMA, baseType)
            player.teleport(ANIMA_STAND)
            player.clearInv()
            val seed = obj("attas_seed")
            player.inv[0] = InvObj(seed)
            player.inv[1] = InvObj(obj("rake"))
            player.inv[3] = InvObj(obj("dibber"))
            FarmingHooks.refresh(player)
            rake(patch, baseType, transmit)
            player.useOnLoc(patch, 0)
            expectMessage("You must be a Level 76 Farmer to plant those.")
            assertTrue(player.inv.count(seed) == 1 && player.vars[transmit] == 3) { "planted below 76" }
        }

    private fun GameTestScope.varbit(name: String): UnpackedVarBitType =
        cacheTypes.varbits.types.values.first { it.internalName == name }

    private fun GameTestScope.loc(name: String): UnpackedLocType = findLocTypes { it.internalName == name }.first()

    private fun GameTestScope.obj(name: String) = firstObjType { it.internalName == name }

    /** Rakes the fresh (weedy) patch clear: transmit 3. */
    private fun GameTestScope.rake(patch: BoundLocInfo, base: UnpackedLocType, transmit: UnpackedVarBitType) {
        opNamed(patch, base, transmit, "Rake")
        advanceUntil({ player.vars[transmit] == 3 }, timeoutTicks = 100) {
            "not raked: transmit=${player.vars[transmit]}"
        }
    }

    /** The op named [label] on the stage loc the transmit value shows (the client's multiloc). */
    private fun GameTestScope.opNamed(
        patch: BoundLocInfo,
        base: UnpackedLocType,
        transmit: UnpackedVarBitType,
        label: String,
    ) {
        val value = player.vars[transmit]
        val childId = base.multiLoc.getOrNull(value)?.let { it.toInt() and 0xFFFF }
        val child = childId?.let { locTypes[it] }
        checkNotNull(child) { "${base.internalName}: no stage loc for transmit $value" }
        val op = child.op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        assertTrue(op in 1..5) { "${child.internalName} (transmit $value): no \"$label\" op" }
        when (op) {
            1 -> player.opLoc1(patch)
            2 -> player.opLoc2(patch)
            3 -> player.opLoc3(patch)
            4 -> player.opLoc4(patch)
            else -> player.opLoc5(patch)
        }
    }

    /** [advance] clears captured messages each tick: look for [text] as the ticks go by. */
    private fun GameTestScope.expectMessage(text: String) {
        advanceUntil({ runCatching { assertMessageSent(text) }.isSuccess }, timeoutTicks = 10) {
            "no message \"$text\""
        }
    }

    private companion object {
        /** Cache map: farming_redwood_tree_patch_0_5 (2x2), the redwood patch's centre loc. */
        val REDWOOD = CoordGrid(1228, 3754, 0)
        val REDWOOD_STAND = CoordGrid(1227, 3754, 0)
        /** Cache map: farming_redwood_tree_patch_1_2 (2x2), a side on the level-1 platform. */
        val REDWOOD_SIDE = CoordGrid(1228, 3756, 1)
        val REDWOOD_SIDE_STAND = CoordGrid(1227, 3756, 1)
        /** Cache map: farming_anima_patch_1 (3x3). */
        val ANIMA = CoordGrid(1231, 3722, 0)
        val ANIMA_STAND = CoordGrid(1230, 3722, 0)
    }
}
