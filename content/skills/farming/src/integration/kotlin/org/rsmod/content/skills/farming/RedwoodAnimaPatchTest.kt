package org.rsmod.content.skills.farming

import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.inv.LocUOpScript
import org.rsmod.api.player.events.interact.NpcEvents
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.varbit.UnpackedVarBitType
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.game.type.varp.VarpTypeList
import org.rsmod.map.CoordGrid

/**
 * The Farming Guild's redwood patch (Wiki "Redwood tree (Farming)", Transcript:Alexandra) and
 * anima patch (Wiki "Kronos plant", "Attas plant"): rake, plant, grow on the skewed farming clock,
 * check health, cut a side for redwood logs (the side cuts out and comes back after 200 ticks),
 * Alexandra's protection, the spade refusal on a grown redwood, a dead anima plant cleared, the
 * attas save-a-life boost, and the level refusals. Transmit values are the cache's
 * (`farming_transmit_i` / `farming_transmit_m` multilocs).
 */
@Execution(ExecutionMode.SAME_THREAD) // skews the shared farming clock
class RedwoodAnimaPatchTest {
    class Deps @Inject constructor(val varBits: VarBitTypeList, val varps: VarpTypeList)

    @Test
    fun GameTestState.`redwood from sapling to check-health and a cut side`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val transmit = growCheckedRedwood(deps)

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
                // Wiki: the side respawns after 200 ticks (2 minutes); still out well before that.
                advance(ticks = 150)
                assertTrue(player.vars[transmit] == 41) { "side back too soon: transmit=${player.vars[transmit]}" }
                advanceUntil({ player.vars[transmit] == 18 }, timeoutTicks = 70) {
                    "side did not respawn: transmit=${player.vars[transmit]}"
                }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    @Test
    fun GameTestState.`a spade will not clear a grown redwood`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val transmit = growCheckedRedwood(deps)
                // Cache: the checked ground locs other than 0_5 have "Clear" at 18.
                val cornerType = loc("farming_redwood_tree_patch_0_4")
                val corner = placeMapLoc(REDWOOD_0_4, cornerType)
                opNamed(corner, cornerType, transmit, "Clear")
                // Wiki "Redwood tree (Farming)" (the game message, quoted in the page source).
                expectMessage(
                    "Fully grown redwood trees are too large to clear by yourself - " +
                        "Alexandra can clear it for you for a fee."
                )
                advance(ticks = 3)
                assertTrue(player.vars[transmit] == 18) { "the grown redwood was cleared: transmit=${player.vars[transmit]}" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    @Test
    fun GameTestState.`alexandra protects a growing redwood for 6 dragonfruit`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val (patch, baseType, transmit) = plantRedwood(deps)
                val dragonfruit = obj("dragonfruit")
                player.inv[5] = InvObj(dragonfruit, 6)
                val alexandra = npcTypes.values.first { it.internalName == "farming_gardener_farmguild_redwood" }
                allocZoneCollision(ALEXANDRA)
                // Held in place: a wander step would take her off the player's side.
                val npc = spawnNpc(ALEXANDRA, alexandra) { mode = NpcMode.None }
                // Cache: op3 "Pay (Redwood tree)". Transcript:Alexandra: 6 dragonfruit.
                player.opNpc3(npc)
                // DIAG (temporary, "diag: alexandra pay trace"): one line per tick.
                val stateVarp = deps.varps.values.firstOrNull { it.internalName == "farming_redwood_guild_state" }
                for (op in 1..5) {
                    val event = when (op) {
                        1 -> NpcEvents.Op1::class.java
                        2 -> NpcEvents.Op2::class.java
                        3 -> NpcEvents.Op3::class.java
                        4 -> NpcEvents.Op4::class.java
                        else -> NpcEvents.Op5::class.java
                    }
                    println(
                        "DIAG bound op$op=${eventBus.contains(event, alexandra.id)} " +
                            "owner=${eventBus.ownerOf(event, alexandra.id.toLong())} " +
                            "tier=${eventBus.tierOf(event, alexandra.id.toLong())}"
                    )
                }
                println(
                    "DIAG npc type id=${alexandra.id} ops=${alexandra.op.toList()} mode=${npc.mode} " +
                        "stateVarp=${stateVarp?.internalId}"
                )
                for (tick in 1..20) {
                    advance()
                    val messages =
                        runCatching { assertMessageSent("\u0000diag") }.exceptionOrNull()?.message
                    val v = stateVarp?.let { player.vars[it] }
                    val crop = v?.let { ((it shr 2) and 63) - 1 }
                    val protected = v?.let { (it shr 16) and 1 }
                    println(
                        "DIAG t$tick player=${player.coords} npc=${npc.coords} " +
                            "interaction=${player.interaction} coroutine=${player.activeCoroutine} " +
                            "delay=${player.delay} route=${player.routeDestination} " +
                            "modals=${player.ui.modals} topLevel=${player.ui.topLevel} " +
                            "state=$v crop=$crop protected=$protected " +
                            "dragonfruit=${player.inv.count(dragonfruit)} messages=$messages"
                    )
                }
                advanceUntil({ player.inv.count(dragonfruit) == 0 }, timeoutTicks = 20) {
                    "no dragonfruit taken: ${player.inv.count(dragonfruit)} left"
                }
                player.clearPendingAction()
                FarmingClock.skewMinutes += 6_400
                FarmingHooks.refresh(player)
                assertTrue(player.vars[transmit] == 37) { "not grown: transmit=${player.vars[transmit]}" }
                opNamed(patch, baseType, transmit, "Inspect")
                expectMessage(
                    "The redwood in this redwood tree patch is fully grown (treated with no compost). " +
                        "A gardener is looking after it."
                )
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    @Test
    fun GameTestState.`kronos plant grows to dead and clears`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                player.stats[stats.farming] = 76
                val transmit = varbit(deps, "farming_transmit_m")
                val (patch, baseType) = placeAnima()
                player.inv[0] = InvObj(obj("kronos_seed"))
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

    /**
     * Wiki "Attas plant": a living attas plant raises the chance to save a harvest life by 5% of the
     * base. Guam at Farming 99 saves 31.6% (FarmingData, Wiki "Farming" chance to save), so a pinned
     * roll of 3200 (of 10,000) loses a life without the attas (3200 >= 3160) and keeps it with it
     * (3200 < 3318): three lives would give only three herbs.
     */
    @Test
    fun GameTestState.`a living attas plant saves more harvest lives`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                player.setFeature(Feature.NotedGathering, false)
                player.stats[stats.farming] = 99
                val anima = varbit(deps, "farming_transmit_m")
                val (animaPatch, animaType) = placeAnima()
                player.inv[0] = InvObj(obj("attas_seed"))
                rake(animaPatch, animaType, anima)
                player.useOnLoc(animaPatch, 0)
                advanceUntil({ player.vars[anima] == 8 }, timeoutTicks = 10) {
                    "attas not planted: transmit=${player.vars[anima]}"
                }

                val herbs = varbit(deps, "farming_transmit_d")
                val herbType = loc("farming_herb_patch_1")
                val herbPatch = placeMapLoc(HERB, herbType)
                player.teleport(HERB_STAND)
                FarmingHooks.refresh(player)
                player.inv[0] = InvObj(obj("guam_seed"))
                rake(herbPatch, herbType, herbs)
                player.useOnLoc(herbPatch, 0)
                // Cache: guam 4 seedling, 8 grown (4 x 20 min).
                advanceUntil({ player.vars[herbs] == 4 }, timeoutTicks = 10) {
                    "guam not planted: transmit=${player.vars[herbs]}"
                }
                FarmingClock.skewMinutes += 80
                FarmingHooks.refresh(player)
                assertTrue(player.vars[herbs] == 8) { "guam not grown: transmit=${player.vars[herbs]}" }

                val guam = obj("unidentified_guam")
                random.fill(3_200, 10)
                opNamed(herbPatch, herbType, herbs, "Pick")
                advanceUntil({ player.inv.count(guam) >= 5 }, timeoutTicks = 60) {
                    "lives not saved: ${player.inv.count(guam)} herbs, transmit=${player.vars[herbs]}"
                }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    @Test
    fun GameTestState.`redwood sapling needs farming 90`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            player.stats[stats.farming] = 89
            val transmit = varbit(deps, "farming_transmit_i")
            val baseType = loc("farming_redwood_tree_patch_0_5")
            val patch = placeMapLoc(REDWOOD, baseType)
            player.teleport(REDWOOD_STAND)
            giveTools()
            val sapling = obj("plantpot_redwood_tree_sapling")
            player.inv[0] = InvObj(sapling)
            FarmingHooks.refresh(player)
            rake(patch, baseType, transmit)
            player.useOnLoc(patch, 0)
            expectMessage("You must be a Level 90 Farmer to plant those.")
            assertTrue(player.inv.count(sapling) == 1 && player.vars[transmit] == 3) { "planted below 90" }
        }

    @Test
    fun GameTestState.`anima seed needs farming 76`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            player.stats[stats.farming] = 75
            val transmit = varbit(deps, "farming_transmit_m")
            val (patch, baseType) = placeAnima()
            val seed = obj("attas_seed")
            player.inv[0] = InvObj(seed)
            rake(patch, baseType, transmit)
            player.useOnLoc(patch, 0)
            expectMessage("You must be a Level 76 Farmer to plant those.")
            assertTrue(player.inv.count(seed) == 1 && player.vars[transmit] == 3) { "planted below 76" }
        }

    private data class Planted(val patch: BoundLocInfo, val type: UnpackedLocType, val transmit: UnpackedVarBitType)

    /** Rakes the redwood patch and plants the sapling (Farming 90): transmit 8, 230 xp. */
    private fun GameTestScope.plantRedwood(deps: Deps): Planted {
        player.setFeature(Feature.NotedGathering, false)
        player.stats[stats.farming] = 90
        player.stats[stats.woodcutting] = 90
        val transmit = varbit(deps, "farming_transmit_i")
        val baseType = loc("farming_redwood_tree_patch_0_5")
        val patch = placeMapLoc(REDWOOD, baseType)
        player.teleport(REDWOOD_STAND)
        giveTools()
        player.inv[0] = InvObj(obj("plantpot_redwood_tree_sapling"))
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
        return Planted(patch, baseType, transmit)
    }

    /** [plantRedwood], grown (Wiki: 10 x 640 min) and health-checked (22,450 xp): transmit 18. */
    private fun GameTestScope.growCheckedRedwood(deps: Deps): UnpackedVarBitType {
        val (patch, baseType, transmit) = plantRedwood(deps)
        FarmingClock.skewMinutes += 6_400
        FarmingHooks.refresh(player)
        assertTrue(player.vars[transmit] == 37) { "not grown: transmit=${player.vars[transmit]}" }
        val checkXp = player.statMap.getFineXP(stats.farming)
        opNamed(patch, baseType, transmit, "Check-health")
        advanceUntil({ player.vars[transmit] == 18 }, timeoutTicks = 10) {
            "not checked: transmit=${player.vars[transmit]}"
        }
        assertTrue(player.statMap.getFineXP(stats.farming) - checkXp >= 224_500) { "no check-health xp" }
        return transmit
    }

    private fun GameTestScope.placeAnima(): Pair<BoundLocInfo, UnpackedLocType> {
        val baseType = loc("farming_anima_patch_1")
        val patch = placeMapLoc(ANIMA, baseType)
        player.teleport(ANIMA_STAND)
        giveTools()
        FarmingHooks.refresh(player)
        return patch to baseType
    }

    private fun GameTestScope.giveTools() {
        player.clearInv()
        player.inv[1] = InvObj(obj("rake"))
        player.inv[2] = InvObj(obj("spade"))
        player.inv[3] = InvObj(obj("dibber"))
        player.inv[4] = InvObj(obj("bronze_axe"))
    }

    private fun varbit(deps: Deps, name: String): UnpackedVarBitType =
        deps.varBits.values.first { it.internalName == name }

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
        /** Cache map: farming_redwood_tree_patch_0_4 (2x2), west of the centre. */
        val REDWOOD_0_4 = CoordGrid(1225, 3754, 0)
        /** Between 0_4 and 0_5. */
        val REDWOOD_STAND = CoordGrid(1227, 3754, 0)
        /**
         * Next to [REDWOOD_STAND] (where 0_4 stands in the spade test; not placed in the Pay test),
         * as other npc-op tests spawn: two tiles off, the test player never walked to her (CI
         * 49165672496: REACH_REFUSED from the stand tile).
         */
        val ALEXANDRA = CoordGrid(1226, 3754, 0)
        /** Cache map: farming_redwood_tree_patch_1_2 (2x2), a side on the level-1 platform. */
        val REDWOOD_SIDE = CoordGrid(1228, 3756, 1)
        val REDWOOD_SIDE_STAND = CoordGrid(1227, 3756, 1)
        /** Cache map: farming_anima_patch_1 (3x3). */
        val ANIMA = CoordGrid(1231, 3722, 0)
        val ANIMA_STAND = CoordGrid(1230, 3722, 0)
        /** Cache map: farming_herb_patch_1, Falador's herb patch. */
        val HERB = CoordGrid(3058, 3311, 0)
        val HERB_STAND = CoordGrid(3057, 3311, 0)
    }
}
