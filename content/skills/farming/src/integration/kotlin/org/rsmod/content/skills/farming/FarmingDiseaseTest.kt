package org.rsmod.content.skills.farming

import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.inv.LocUOpScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.varbit.UnpackedVarBitType
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.game.type.varp.UnpackedVarpType
import org.rsmod.game.type.varp.VarpTypeList
import org.rsmod.map.CoordGrid

/**
 * Farming disease (Wiki "Disease (Farming)"): rolls on the seeded game random as a growth cycle
 * ends, compost lowers the odds (the Wiki table), a paid farmer prevents it, crops without a Wiki
 * rate never catch it, a diseased crop stops growing and dies when its (one tier slower) diseased
 * cycle ends, and the state bits
 * survive a save. Stage values: the cache multilocs (guam 4 seed .. 8 grown, 128-130 diseased,
 * 170-172 dead).
 */
@Execution(ExecutionMode.SAME_THREAD) // skews the shared farming clock
class FarmingDiseaseTest {
    class Deps @Inject constructor(val varBits: VarBitTypeList, val varps: VarpTypeList)

    @Test
    fun GameTestState.`a seeded roll makes a herb diseased and it stops growing`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val herbs = plantGuam(deps, compost = false)
                // Stage 1's cycle ends at +40 min (guam: 4 x 20): one roll, pinned to 0 (< 27/128).
                FarmingClock.skewMinutes += 40
                random.fill(0, 1)
                FarmingHooks.refresh(player)
                // Diseased at stage 1 (128), not grown on to stage 2 (healthy guam: 6).
                assertTrue(player.vars[herbs.transmit] == 128) { "not diseased: transmit=${player.vars[herbs.transmit]}" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    @Test
    fun GameTestState.`an uncured diseased herb dies the next cycle and clears`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val herbs = plantGuam(deps, compost = false)
                FarmingClock.skewMinutes += 40
                random.fill(0, 1)
                FarmingHooks.refresh(player)
                assertTrue(player.vars[herbs.transmit] == 128) { "not diseased: transmit=${player.vars[herbs.transmit]}" }
                // Wiki: the diseased cycle is one growth tick tier slower (herbs 20 -> 40 minutes),
                // so at +60 it is still diseased and at +80 it has died.
                FarmingClock.skewMinutes += 20
                FarmingHooks.refresh(player)
                assertTrue(player.vars[herbs.transmit] == 128) { "died too soon: transmit=${player.vars[herbs.transmit]}" }
                FarmingClock.skewMinutes += 20
                FarmingHooks.refresh(player)
                // Cache: dead herbs at stage 1 = 170 ("Clear").
                assertTrue(player.vars[herbs.transmit] == 170) { "not dead: transmit=${player.vars[herbs.transmit]}" }
                opNamed(herbs.patch, herbs.type, herbs.transmit, "Clear")
                advanceUntil({ player.vars[herbs.transmit] == 3 }, timeoutTicks = 10) {
                    "dead herbs not cleared: transmit=${player.vars[herbs.transmit]}"
                }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /**
     * Wiki: "While diseased, the crop stops growing". Rolls 127, 127, 0: diseased on the stage-3
     * roll at +80, when a healthy guam is grown. Frozen at stage 3 it still takes compost (a grown
     * crop "doesn't need compost now").
     */
    @Test
    fun GameTestState.`a diseased herb stays at its stage instead of growing`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val herbs = plantGuam(deps, compost = false)
                FarmingClock.skewMinutes += 80
                random.next = 127
                random.then = 127
                random.then = 0
                FarmingHooks.refresh(player)
                // Cache: guam diseased stage 3 = 130.
                assertTrue(player.vars[herbs.transmit] == 130) { "not diseased at 3: transmit=${player.vars[herbs.transmit]}" }
                player.inv[5] = InvObj(obj("bucket_compost"))
                player.useOnLoc(herbs.patch, 5)
                expectMessage("You treat the herb patch with compost.")
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /** Wiki table: herbs 27/128, with compost 14/128. A roll of 14 diseases only an uncomposted herb. */
    @Test
    fun GameTestState.`compost lowers the disease chance`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val herbs = plantGuam(deps, compost = true)
                FarmingClock.skewMinutes += 40
                random.fill(14, 1)
                FarmingHooks.refresh(player)
                assertTrue(player.vars[herbs.transmit] == 6) { "composted herb diseased: transmit=${player.vars[herbs.transmit]}" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /** The other side of 14/128: a roll of 13 still diseases a composted herb. */
    @Test
    fun GameTestState.`a composted herb still catches disease below its chance`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val herbs = plantGuam(deps, compost = true)
                FarmingClock.skewMinutes += 40
                random.fill(13, 1)
                FarmingHooks.refresh(player)
                assertTrue(player.vars[herbs.transmit] == 128) { "composted herb healthy: transmit=${player.vars[herbs.transmit]}" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /**
     * Wiki "Iasor seed": a living iasor cuts the chance to 20% (herbs 27 -> 5 of 128, rounded
     * down). Roll 5 leaves the guam healthy on its stage-1 roll; roll 4 diseases it on stage 2.
     */
    @Test
    fun GameTestState.`a living iasor lowers the disease chance`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                player.stats[stats.farming] = 76
                val anima = varbit(deps, "farming_transmit_m")
                val animaType = loc("farming_anima_patch_1")
                val animaPatch = placeMapLoc(ANIMA, animaType)
                player.teleport(ANIMA.translateX(-1))
                giveTools()
                player.inv[0] = InvObj(obj("iasor_seed"))
                FarmingHooks.refresh(player)
                rake(animaPatch, animaType, anima)
                player.useOnLoc(animaPatch, 0)
                advanceUntil({ player.vars[anima] > 3 }, timeoutTicks = 10) {
                    "iasor not planted: transmit=${player.vars[anima]}"
                }
                val herbs = plantGuam(deps, compost = false)
                FarmingClock.skewMinutes += 40
                random.fill(5, 1)
                FarmingHooks.refresh(player)
                // Healthy guam after its stage-1 cycle = 6 (as in the compost test).
                assertTrue(player.vars[herbs.transmit] == 6) { "iasor-guarded guam diseased: transmit=${player.vars[herbs.transmit]}" }
                FarmingClock.skewMinutes += 20
                random.fill(4, 1)
                FarmingHooks.refresh(player)
                // Cache: guam diseased stage 2 = 129.
                assertTrue(player.vars[herbs.transmit] == 129) { "guam not diseased: transmit=${player.vars[herbs.transmit]}" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /**
     * A farmer won't take payment for a diseased crop (it could not "grow to completion"): no fee
     * is taken and the patch is not protected. Apple at Brimhaven (Wiki fee: 9 sweetcorn).
     */
    @Test
    fun GameTestState.`a farmer refuses to protect a diseased tree`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                player.stats[stats.farming] = 27
                val transmit = varbit(deps, "farming_transmit_a")
                val type = loc("farming_fruit_tree_patch_3")
                val patch = placeMapLoc(FRUIT, type)
                player.teleport(FRUIT_STAND)
                giveTools()
                player.inv[0] = InvObj(obj("plantpot_apple_sapling"))
                FarmingHooks.refresh(player)
                rake(patch, type, transmit)
                player.useOnLoc(patch, 0)
                // Cache: apple 8 seedling, diseased stage 1 = 21 (160-minute cycles).
                advanceUntil({ player.vars[transmit] == 8 }, timeoutTicks = 10) {
                    "apple not planted: transmit=${player.vars[transmit]}"
                }
                FarmingClock.skewMinutes += 320
                random.fill(0, 1)
                FarmingHooks.refresh(player)
                assertTrue(player.vars[transmit] == 21) { "apple not diseased: transmit=${player.vars[transmit]}" }
                val sweetcorn = obj("sweetcorn")
                for (slot in 5..13) player.inv[slot] = InvObj(sweetcorn)
                val gardener = npcTypes.values.first { it.internalName == "farming_gardener_fruit_1" }
                allocZoneCollision(GARDENER)
                val npc = spawnNpc(GARDENER, gardener) { mode = NpcMode.None }
                // Cache: op3 "Pay".
                player.opNpc3(npc)
                // The gardener answers (the refusal) in a dialogue.
                advanceUntil({ player.ui.modals.isNotEmpty() }, timeoutTicks = 20) { "the gardener never answered" }
                assertTrue(player.inv.count(sweetcorn) == 9) { "fee taken: ${player.inv.count(sweetcorn)} sweetcorn left" }
                val state = varp(deps, "farming_fruit_brimhaven_state")
                assertTrue(player.vars[state] and (1 shl 16) == 0) { "diseased apple protected" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /**
     * Wiki: a farmer paid to watch the patch "ensure[s] that it grows to completion". Maple: 1 basket
     * of oranges (Wiki "Maple tree (Farming)"), paid to Taverley's gardener.
     */
    @Test
    fun GameTestState.`a protected tree never catches disease`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                player.stats[stats.farming] = 45
                val transmit = varbit(deps, "farming_transmit_a")
                val type = loc("farming_tree_patch_1")
                val patch = placeMapLoc(TREE, type)
                player.teleport(TREE.translateX(-1))
                giveTools()
                player.inv[0] = InvObj(obj("plantpot_maple_sapling"))
                FarmingHooks.refresh(player)
                rake(patch, type, transmit)
                player.useOnLoc(patch, 0)
                // Cache: maple 24 seedling .. 32 grown (8 x 40 min).
                advanceUntil({ player.vars[transmit] == 24 }, timeoutTicks = 10) {
                    "maple not planted: transmit=${player.vars[transmit]}"
                }
                val basket = obj("basket_orange_5")
                player.inv[5] = InvObj(basket)
                val gardener = npcTypes.values.first { it.internalName == "farming_gardener_tree_1" }
                allocZoneCollision(TREE_GARDENER)
                val npc = spawnNpc(TREE_GARDENER, gardener) { mode = NpcMode.None }
                // Cache: op3 "Pay".
                player.opNpc3(npc)
                advanceUntil({ player.inv.count(basket) == 0 }, timeoutTicks = 20) { "no basket of oranges taken" }
                player.clearPendingAction()
                val state = varp(deps, "farming_tree_taverley_state")
                assertTrue(player.vars[state] and (1 shl 16) != 0) { "paid maple not protected" }
                // Every roll that could come would disease it (0 < 13/128); none may come.
                FarmingClock.skewMinutes += 320
                random.fill(0, 10)
                FarmingHooks.refresh(player)
                assertTrue(player.vars[transmit] == 32) { "protected maple not grown: transmit=${player.vars[transmit]}" }
                // The fill stands for "a roll, if one were made": unread is the point here.
                random.clearQueued()
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /**
     * The Gnome Stronghold's tree and fruit tree patches share one area: with both planted, each
     * gardener takes the fee for, and protects, only their own patch.
     */
    @Test
    fun GameTestState.`the gnome stronghold gardeners each protect their own patch`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            player.stats[stats.farming] = 45
            giveTools()
            plantSapling(deps, GNOME_TREE, GNOME_TREE_STAND, "farming_tree_patch_5", "farming_transmit_a", "plantpot_maple_sapling")
            plantSapling(deps, GNOME_FRUIT, GNOME_FRUIT_STAND, "farming_fruit_tree_patch_1", "farming_transmit_b", "plantpot_apple_sapling")
            val tree = varp(deps, "farming_tree_gnome_state")
            val fruit = varp(deps, "farming_fruit_gnome_stronghold_state")
            val sweetcorn = obj("sweetcorn")
            val basket = obj("basket_orange_5")
            for (slot in 5..13) player.inv[slot] = InvObj(sweetcorn)
            player.inv[14] = InvObj(basket)
            fun isProtected(varp: UnpackedVarpType) = player.vars[varp] and (1 shl 16) != 0
            // Bolongo (fruit tree): 9 sweetcorn for the apple, not the maple's basket.
            payGardener("farming_gardener_fruit_1", GNOME_FRUIT_STAND)
            advanceUntil({ player.inv.count(sweetcorn) == 0 }, timeoutTicks = 20) { "no sweetcorn taken" }
            assertTrue(player.inv.count(basket) == 1) { "Bolongo took the maple's fee" }
            assertTrue(isProtected(fruit)) { "apple not protected" }
            assertTrue(!isProtected(tree)) { "Bolongo protected the maple" }
            player.clearPendingAction()
            // Prissy Scilla (tree): the maple's basket of oranges.
            player.teleport(GNOME_TREE_STAND)
            payGardener("farming_gardener_tree_gnome", GNOME_TREE_STAND)
            advanceUntil({ player.inv.count(basket) == 0 }, timeoutTicks = 20) { "no basket taken" }
            assertTrue(isProtected(tree)) { "maple not protected" }
        }

    private fun GameTestScope.plantSapling(
        deps: Deps,
        at: CoordGrid,
        stand: CoordGrid,
        loc: String,
        transmitName: String,
        sapling: String,
    ) {
        val transmit = varbit(deps, transmitName)
        val type = loc(loc)
        val patch = placeMapLoc(at, type)
        player.teleport(stand)
        player.inv[0] = InvObj(obj(sapling))
        FarmingHooks.refresh(player)
        rake(patch, type, transmit)
        player.useOnLoc(patch, 0)
        advanceUntil({ player.vars[transmit] > 3 }, timeoutTicks = 10) {
            "$sapling not planted: transmit=${player.vars[transmit]}"
        }
    }

    /** Op 3 "Pay" (cache) on a gardener held one tile from [stand]. */
    private fun GameTestScope.payGardener(name: String, stand: CoordGrid) {
        val at = stand.translateZ(-1)
        allocZoneCollision(at)
        val npc = spawnNpc(at, npcTypes.values.first { it.internalName == name }) { mode = NpcMode.None }
        player.opNpc3(npc)
    }

    /**
     * Wiki "Disease-free patches": the My Arm (Troll Stronghold) and Harmony Island herb patches. The
     * same planting as Falador's guam, copied to both: only Falador's catches disease.
     */
    @Test
    fun GameTestState.`the troll stronghold and harmony herb patches never catch disease`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                plantGuam(deps, compost = false)
                val immune = listOf("herb_troll_stronghold", "herb_harmony")
                for (key in immune) copyPatch(deps, "falador_herb", key)
                val before = immune.map { player.vars[varp(deps, "farming_${it}_state")] }
                FarmingClock.skewMinutes += 40
                random.fill(0, 3)
                FarmingHooks.refresh(player)
                assertTrue(isDiseased(deps, "falador_herb")) { "the control (Falador) is healthy" }
                val after = immune.map { player.vars[varp(deps, "farming_${it}_state")] }
                assertTrue(after == before) { "an immune patch was rolled for: $before -> $after" }
                random.clearQueued()
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /** Wiki: "With the elite tier of the Falador Diary complete", Falador Park's tree never catches it. */
    @Test
    fun GameTestState.`the falador elite diary protects the park tree`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                player.stats[stats.farming] = 45
                giveTools()
                plantSapling(deps, TREE, TREE.translateX(-1), "farming_tree_patch_1", "farming_transmit_a", "plantpot_maple_sapling")
                copyPatch(deps, "tree_taverley", "tree_falador")
                val reward = varbit(deps, "falador_elite_reward")
                VarPlayerIntMapSetter.set(player, reward, 1)
                FarmingClock.skewMinutes += 80
                random.fill(0, 2)
                FarmingHooks.refresh(player)
                assertTrue(isDiseased(deps, "tree_taverley")) { "the control (Taverley) is healthy" }
                assertTrue(!isDiseased(deps, "tree_falador")) { "diseased with the elite diary" }
                random.clearQueued()
                // Without the diary the same tree catches it.
                VarPlayerIntMapSetter.set(player, reward, 0)
                random.fill(0, 1)
                FarmingHooks.refresh(player)
                assertTrue(isDiseased(deps, "tree_falador")) { "healthy without the elite diary" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /**
     * Every disease-rated crop's stage values against the cache: the diseased stage locs have the
     * cure op (herbs "Cure", trees "Prune"), the dead ones "Clear".
     */
    @Test
    fun GameTestState.`every diseased and dead stage has its cache op`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) {
            fun check(patch: String, values: IntRange, op: String) {
                for (value in values) {
                    val child = stageLoc(loc(patch), value)
                    assertTrue(child.op.any { it.equals(op, ignoreCase = true) }) {
                        "$patch $value (${child.internalName}): no \"$op\" op"
                    }
                }
            }
            // 14 herbs x 3 stages; one set of dead herbs.
            check("farming_herb_patch_1", 128..169, "Cure")
            check("farming_herb_patch_1", 170..172, "Clear")
            // Apple, banana, orange, curry, pineapple, papaya, palm, dragonfruit: stages 1-4.
            for (seed in listOf(8, 35, 72, 99, 136, 163, 200, 227)) {
                check("farming_fruit_tree_patch_1", seed + 13..seed + 16, "Prune")
                check("farming_fruit_tree_patch_1", seed + 19..seed + 22, "Clear")
            }
            // Maple stages 1-7, magic 1-11.
            check("farming_tree_patch_1", 89..95, "Prune")
            check("farming_tree_patch_1", 153..159, "Clear")
            check("farming_tree_patch_1", 113..123, "Prune")
            check("farming_tree_patch_1", 177..187, "Clear")
        }

    /** The same planting (crop, compost, time) in another patch's save fields. */
    private fun GameTestScope.copyPatch(deps: Deps, from: String, to: String) {
        for (field in listOf("state", "time")) {
            VarPlayerIntMapSetter.set(player, varp(deps, "farming_${to}_$field"), player.vars[varp(deps, "farming_${from}_$field")])
        }
    }

    private fun GameTestScope.isDiseased(deps: Deps, key: String): Boolean =
        player.vars[varp(deps, "farming_${key}_state")] and (1 shl 18) != 0

    /** Potatoes have no Wiki disease rate: disease stays off for them. */
    @Test
    fun GameTestState.`a crop with no wiki rate never catches disease`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val transmit = varbit(deps, "farming_transmit_a")
                val type = loc("farming_veg_patch_1")
                val patch = placeMapLoc(VEG, type)
                player.teleport(VEG.translateX(-1))
                giveTools()
                player.inv[0] = InvObj(obj("potato_seed"), 3)
                FarmingHooks.refresh(player)
                rake(patch, type, transmit)
                player.useOnLoc(patch, 0)
                advanceUntil({ player.vars[transmit] > 3 }, timeoutTicks = 10) {
                    "potatoes not planted: transmit=${player.vars[transmit]}"
                }
                FarmingClock.skewMinutes += 1_000
                random.fill(0, 10)
                FarmingHooks.refresh(player)
                val child = stageLoc(type, player.vars[transmit])
                assertTrue(child.op.any { it.equals("Harvest", ignoreCase = true) }) {
                    "potatoes not grown: transmit=${player.vars[transmit]} (${child.internalName})"
                }
                // The fill stands for "a roll, if one were made": unread is the point here.
                random.clearQueued()
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /**
     * Save: a crop from an older save (no disease bits) is never rolled for, so it grows on
     * healthy; the disease bits of a new planting survive a relog (the production save).
     */
    @Test
    fun GameTestState.`old saves load healthy and disease bits survive a relog`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val herbs = plantGuam(deps, compost = false)
                val state = varp(deps, "farming_falador_herb_state")
                // An older save: the same planting without bits 18+.
                val old = player.vars[state] and 0x3FFFF
                VarPlayerIntMapSetter.set(player, state, old)
                FarmingClock.skewMinutes += 80
                random.fill(0, 10)
                FarmingHooks.refresh(player)
                assertTrue(player.vars[herbs.transmit] == 8) { "old-save guam not grown: transmit=${player.vars[herbs.transmit]}" }
                assertTrue(player.vars[state] == old) { "old save changed: ${player.vars[state]} vs $old" }
                // As in the tree test: the 0 fill is the roll that must never come.
                random.clearQueued()
                relog()
                assertTrue(player.vars[state] == old) { "old save not loaded as saved: ${player.vars[state]} vs $old" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    @Test
    fun GameTestState.`a diseased herb is still diseased after a relog`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val herbs = plantGuam(deps, compost = false)
                val state = varp(deps, "farming_falador_herb_state")
                FarmingClock.skewMinutes += 40
                random.fill(0, 1)
                FarmingHooks.refresh(player)
                assertTrue(player.vars[herbs.transmit] == 128) { "not diseased: transmit=${player.vars[herbs.transmit]}" }
                val saved = player.vars[state]
                assertTrue(saved and (1 shl 18) != 0) { "no diseased bit: $saved" }
                relog()
                assertTrue(player.vars[state] == saved) { "state after relog ${player.vars[state]} vs $saved" }
                FarmingHooks.refresh(player)
                assertTrue(player.vars[herbs.transmit] == 128) { "relogged herb: transmit=${player.vars[herbs.transmit]}" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    private class Planted(val patch: BoundLocInfo, val type: UnpackedLocType, val transmit: UnpackedVarBitType)

    /** Falador's herb patch: rake, optionally compost, plant a guam seed (transmit 4). */
    private fun GameTestScope.plantGuam(deps: Deps, compost: Boolean): Planted {
        player.setFeature(Feature.NotedGathering, false)
        player.stats[stats.farming] = 9
        val transmit = varbit(deps, "farming_transmit_d")
        val type = loc("farming_herb_patch_1")
        val patch = placeMapLoc(HERB, type)
        player.teleport(HERB.translateX(-1))
        giveTools()
        player.inv[0] = InvObj(obj("guam_seed"))
        FarmingHooks.refresh(player)
        rake(patch, type, transmit)
        if (compost) {
            player.inv[5] = InvObj(obj("bucket_compost"))
            player.useOnLoc(patch, 5)
            advanceUntil({ player.inv.count(obj("bucket_compost")) == 0 }, timeoutTicks = 10) { "compost not used" }
        }
        player.useOnLoc(patch, 0)
        advanceUntil({ player.vars[transmit] == 4 }, timeoutTicks = 10) {
            "guam not planted: transmit=${player.vars[transmit]}"
        }
        return Planted(patch, type, transmit)
    }

    private fun GameTestScope.giveTools() {
        player.clearInv()
        player.inv[1] = InvObj(obj("rake"))
        player.inv[2] = InvObj(obj("spade"))
        player.inv[3] = InvObj(obj("dibber"))
    }

    private fun varbit(deps: Deps, name: String): UnpackedVarBitType =
        deps.varBits.values.first { it.internalName == name }

    private fun varp(deps: Deps, name: String): UnpackedVarpType = deps.varps.values.first { it.internalName == name }

    private fun GameTestScope.loc(name: String): UnpackedLocType = findLocTypes { it.internalName == name }.first()

    private fun GameTestScope.obj(name: String) = firstObjType { it.internalName == name }

    private fun GameTestScope.rake(patch: BoundLocInfo, base: UnpackedLocType, transmit: UnpackedVarBitType) {
        opNamed(patch, base, transmit, "Rake")
        advanceUntil({ player.vars[transmit] == 3 }, timeoutTicks = 100) {
            "not raked: transmit=${player.vars[transmit]}"
        }
    }

    private fun GameTestScope.stageLoc(base: UnpackedLocType, value: Int): UnpackedLocType {
        val childId = base.multiLoc.getOrNull(value)?.let { it.toInt() and 0xFFFF }
        val child = childId?.let { locTypes[it] }
        return checkNotNull(child) { "${base.internalName}: no stage loc for transmit $value" }
    }

    /** The op named [label] on the stage loc the transmit value shows (the client's multiloc). */
    private fun GameTestScope.opNamed(
        patch: BoundLocInfo,
        base: UnpackedLocType,
        transmit: UnpackedVarBitType,
        label: String,
    ) {
        val value = player.vars[transmit]
        val child = stageLoc(base, value)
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
        /** Cache map: farming_herb_patch_1, Falador's herb patch. */
        val HERB = CoordGrid(3058, 3311, 0)
        /** Cache map: farming_tree_patch_1, Taverley's tree patch. */
        val TREE = CoordGrid(2935, 3437, 0)
        /** Next to the player's tile west of [TREE]. */
        val TREE_GARDENER = CoordGrid(2933, 3437, 0)
        /** Cache map: farming_tree_patch_5 and farming_fruit_tree_patch_1, the Gnome Stronghold. */
        val GNOME_TREE = CoordGrid(2435, 3414, 0)
        val GNOME_TREE_STAND = CoordGrid(2434, 3414, 0)
        val GNOME_FRUIT = CoordGrid(2475, 3445, 0)
        val GNOME_FRUIT_STAND = CoordGrid(2474, 3445, 0)
        /** Cache map: farming_anima_patch_1 (3x3), the Farming Guild. */
        val ANIMA = CoordGrid(1231, 3722, 0)
        /** Cache map: farming_fruit_tree_patch_3, Brimhaven (as KaramjaDiaryMediumTest). */
        val FRUIT = CoordGrid(2764, 3212, 0)
        val FRUIT_STAND = CoordGrid(2766, 3212, 0)
        /** Next to [FRUIT_STAND] (an npc op from an adjacent tile, as the redwood Pay test). */
        val GARDENER = CoordGrid(2767, 3212, 0)
        /** Cache map: farming_veg_patch_1, Falador's west allotment. */
        val VEG = CoordGrid(3050, 3307, 0)
    }
}
