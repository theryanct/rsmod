package org.rsmod.content.skills.farming

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.inv.LocUOpScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.interact.LocTInteractions
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.runes.combo.ComboRuneRepository
import org.rsmod.api.spells.runes.combo.ComboRuneScript
import org.rsmod.api.spells.runes.compact.CompactRuneRepository
import org.rsmod.api.spells.runes.compact.CompactRuneScript
import org.rsmod.api.spells.runes.fake.FakeRuneRepository
import org.rsmod.api.spells.runes.fake.FakeRuneScript
import org.rsmod.api.spells.runes.staves.StaffSubstituteRepository
import org.rsmod.api.spells.runes.staves.StaffSubstituteScript
import org.rsmod.api.spells.runes.subs.RuneSubstituteRepository
import org.rsmod.api.spells.runes.subs.RuneSubstituteScript
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneRepository
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.varbit.UnpackedVarBitType
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid

/**
 * Disease cures (Wiki "Disease (Farming)", "Plant cure", "Secateurs", "Cure Plant"): a plant cure
 * heals a diseased herb and it grows on, Cure without one is refused, secateurs prune a diseased
 * maple 75% of the time (both sides of the roll), and the Lunar Cure Plant spell heals a herb with
 * its Wiki xp (and on a compost bin gives the Wiki's bin line). Stage values: the cache multilocs (guam 4 seed, 5/6 stages 1/2, 128 diseased stage
 * 1; maple 24 seed, 25 stage 1, 89 diseased stage 1).
 */
@Execution(ExecutionMode.SAME_THREAD) // skews the shared farming clock
class FarmingCureTest {
    class Deps @Inject constructor(val varBits: VarBitTypeList, val locT: LocTInteractions)

    @Test
    fun GameTestState.`a plant cure heals a diseased herb and it grows again`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val herbs = diseasedGuam(deps)
                player.inv[5] = InvObj(obj("plant_cure"))
                opNamed(herbs.patch, herbs.type, herbs.transmit, "Cure")
                advanceUntil({ player.vars[herbs.transmit] == 5 }, timeoutTicks = 10) {
                    "not cured: transmit=${player.vars[herbs.transmit]}"
                }
                assertTrue(player.inv.count(obj("vial_empty")) == 1) { "no empty vial" }
                // Its stage-1 cycle runs again from the cure; the roll at its end reads 127 (healthy).
                FarmingClock.skewMinutes += 20
                random.fill(127, 1)
                FarmingHooks.refresh(player)
                assertTrue(player.vars[herbs.transmit] == 6) { "cured guam not growing: transmit=${player.vars[herbs.transmit]}" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /** Wiki: a cured crop "may become diseased again": the cured stage's own roll is made again. */
    @Test
    fun GameTestState.`a cured herb can catch disease again at the same stage`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val herbs = diseasedGuam(deps)
                player.inv[5] = InvObj(obj("plant_cure"))
                opNamed(herbs.patch, herbs.type, herbs.transmit, "Cure")
                advanceUntil({ player.vars[herbs.transmit] == 5 }, timeoutTicks = 10) {
                    "not cured: transmit=${player.vars[herbs.transmit]}"
                }
                FarmingClock.skewMinutes += 20
                random.fill(0, 1)
                FarmingHooks.refresh(player)
                assertTrue(player.vars[herbs.transmit] == 128) { "stage 1 not rolled again: transmit=${player.vars[herbs.transmit]}" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    @Test
    fun GameTestState.`cure without a plant cure is refused`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val herbs = diseasedGuam(deps)
                opNamed(herbs.patch, herbs.type, herbs.transmit, "Cure")
                expectMessage("You need a plant cure to cure this herb patch.")
                assertTrue(player.vars[herbs.transmit] == 128) { "cured without a plant cure: transmit=${player.vars[herbs.transmit]}" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /** Wiki: 75% success. Out of 100, a roll of 74 prunes it (and drops 1 maple leaves). */
    @Test
    fun GameTestState.`secateurs prune a diseased maple on a roll under 75`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val tree = diseasedMaple(deps)
                random.next = 74
                opNamed(tree.patch, tree.type, tree.transmit, "Prune")
                expectMessage("You have successfully removed all the diseased leaves.")
                assertTrue(player.vars[tree.transmit] == 25) { "not pruned: transmit=${player.vars[tree.transmit]}" }
                assertTrue(player.inv.count(obj("leaves_maple")) == 1) { "no maple leaves" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /** Wiki "Leaves" / "Apple tree": a pruned fruit tree drops 1 plain leaves, Always. */
    @Test
    fun GameTestState.`pruning a diseased apple tree gives leaves`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val tree = diseasedApple(deps)
                random.next = 74
                opNamed(tree.patch, tree.type, tree.transmit, "Prune")
                expectMessage("You have successfully removed all the diseased leaves.")
                assertTrue(player.vars[tree.transmit] == 9) { "not pruned: transmit=${player.vars[tree.transmit]}" }
                val leaves = player.inv.count(obj("leaves"))
                assertTrue(leaves == 1) { "$leaves leaves, not 1" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    @Test
    fun GameTestState.`pruning without secateurs is refused`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val tree = diseasedMaple(deps)
                player.inv[4] = null
                opNamed(tree.patch, tree.type, tree.transmit, "Prune")
                expectMessage("You need a pair of secateurs to prune this.")
                assertTrue(player.vars[tree.transmit] == 89) { "pruned bare-handed: transmit=${player.vars[tree.transmit]}" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /** Wiki "Plant cure" / "Farming" tools: not for trees and bushes; nothing is used up. */
    @Test
    fun GameTestState.`a plant cure does nothing to a diseased tree`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val tree = diseasedMaple(deps)
                player.inv[5] = InvObj(obj("plant_cure"))
                player.useOnLoc(tree.patch, 5)
                expectMessage("Nothing interesting happens.")
                assertTrue(player.vars[tree.transmit] == 89) { "tree changed: transmit=${player.vars[tree.transmit]}" }
                assertTrue(player.inv.count(obj("plant_cure")) == 1) { "plant cure used up" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /** Wiki "Plant cure": "This will not work on dead plants." Nothing is used up. */
    @Test
    fun GameTestState.`a plant cure does not work on a dead herb`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val herbs = diseasedGuam(deps)
                FarmingClock.skewMinutes += 400
                FarmingHooks.refresh(player)
                assertTrue(player.vars[herbs.transmit] == 170) { "not dead: transmit=${player.vars[herbs.transmit]}" }
                player.inv[5] = InvObj(obj("plant_cure"))
                player.useOnLoc(herbs.patch, 5)
                expectMessage("That's not diseased.")
                assertTrue(player.vars[herbs.transmit] == 170) { "dead guam changed: transmit=${player.vars[herbs.transmit]}" }
                assertTrue(player.inv.count(obj("plant_cure")) == 1) { "plant cure used up" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /** The other side: a roll of 75 leaves the leaves (Wiki's 25% message), still diseased. */
    @Test
    fun GameTestState.`pruning fails on a roll of 75`() =
        runInjectedGameTest(Deps::class, null, Farming::class, LocUOpScript::class) { deps ->
            try {
                val tree = diseasedMaple(deps)
                random.next = 75
                opNamed(tree.patch, tree.type, tree.transmit, "Prune")
                expectMessage("There are still some diseased leaves left.")
                assertTrue(player.vars[tree.transmit] == 89) { "pruned on 75: transmit=${player.vars[tree.transmit]}" }
                assertTrue(player.inv.count(obj("leaves_maple")) == 0) { "leaves on a failed prune" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }

    /** Wiki "Cure Plant": cures the patch, 60 Magic and 91.5 Farming xp. */
    @Test
    fun GameTestState.`cure plant cures a diseased herb`() {
        val spell = cacheTypes.components.values.first { it.internalName == "magic_spellbook:cure_plant" }
        runInjectedGameTest(
            Deps::class,
            SpellTestModule,
            Farming::class,
            LocUOpScript::class,
            ComboRuneScript::class,
            CompactRuneScript::class,
            FakeRuneScript::class,
            StaffSubstituteScript::class,
            RuneSubstituteScript::class,
            UnlimitedRuneScript::class,
        ) { deps ->
            try {
                val herbs = diseasedGuam(deps)
                player.setBaseLevel(stats.magic, 66)
                player.setCurrentLevel(stats.magic, 66)
                player.setFeature(Feature.InfiniteRunes, true)
                VarPlayerIntMapSetter.set(player, varbits.spellbook, Spellbook.Lunars.varValue)
                val magicXp = player.statMap.getFineXP(stats.magic)
                val farmingXp = player.statMap.getFineXP(stats.farming)
                deps.locT.interact(player, herbs.patch, herbs.type, null, spell, -1)
                advanceUntil({ player.vars[herbs.transmit] == 5 }, timeoutTicks = 10) {
                    "not cured: transmit=${player.vars[herbs.transmit]}"
                }
                val magicGain = player.statMap.getFineXP(stats.magic) - magicXp
                assertTrue(magicGain == 600) { "magic xp gain (tenths): $magicGain, not 600" }
                val farmingGain = player.statMap.getFineXP(stats.farming) - farmingXp
                assertTrue(farmingGain == 915) { "farming xp gain (tenths): $farmingGain, not 915" }
                // Healthy now: the Wiki's refusal, and no more xp.
                deps.locT.interact(player, herbs.patch, herbs.type, null, spell, -1)
                expectMessage("It's growing just fine.")
                assertTrue(player.statMap.getFineXP(stats.magic) - magicXp == 600) { "xp for a refused cast" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }
    }

    /** Wiki "Cure Plant" trivia: a dead plant is refused, with no xp, and stays dead. */
    @Test
    fun GameTestState.`cure plant is refused on a dead herb`() {
        val spell = cacheTypes.components.values.first { it.internalName == "magic_spellbook:cure_plant" }
        runInjectedGameTest(
            Deps::class,
            SpellTestModule::class,
            Farming::class,
            LocUOpScript::class,
            ComboRuneScript::class,
            CompactRuneScript::class,
            FakeRuneScript::class,
            StaffSubstituteScript::class,
            RuneSubstituteScript::class,
            UnlimitedRuneScript::class,
        ) { deps ->
            try {
                val herbs = diseasedGuam(deps)
                FarmingClock.skewMinutes += 400
                FarmingHooks.refresh(player)
                val dead = player.vars[herbs.transmit]
                assertTrue(dead != 128) { "guam still diseased, not dead" }
                player.setBaseLevel(stats.magic, 66)
                player.setCurrentLevel(stats.magic, 66)
                player.setFeature(Feature.InfiniteRunes, true)
                VarPlayerIntMapSetter.set(player, varbits.spellbook, Spellbook.Lunars.varValue)
                val magicXp = player.statMap.getFineXP(stats.magic)
                deps.locT.interact(player, herbs.patch, herbs.type, null, spell, -1)
                expectMessage(
                    "It says 'Cure' not 'Resurrect'. Although death may arise from disease, it is not in " +
                        "itself a disease and hence cannot be cured. So there."
                )
                assertTrue(player.vars[herbs.transmit] == dead) { "dead guam changed: transmit=${player.vars[herbs.transmit]}" }
                assertTrue(player.statMap.getFineXP(stats.magic) == magicXp) { "xp for a refused cast" }
            } finally {
                FarmingClock.skewMinutes = 0
            }
        }
    }

    /** Wiki "Cure Plant" trivia: cast on a compost bin, "Bins don't often get diseased." */
    @Test
    fun GameTestState.`cure plant on a compost bin`() {
        val spell = cacheTypes.components.values.first { it.internalName == "magic_spellbook:cure_plant" }
        runInjectedGameTest(
            Deps::class,
            SpellTestModule,
            Farming::class,
            LocUOpScript::class,
            ComboRuneScript::class,
            CompactRuneScript::class,
            FakeRuneScript::class,
            StaffSubstituteScript::class,
            RuneSubstituteScript::class,
            UnlimitedRuneScript::class,
        ) { deps ->
            val type = loc("farming_compost_bin_1")
            val bin = placeMapLoc(BIN, type)
            player.teleport(BIN.translateX(-1))
            player.setBaseLevel(stats.magic, 66)
            player.setCurrentLevel(stats.magic, 66)
            player.setFeature(Feature.InfiniteRunes, true)
            VarPlayerIntMapSetter.set(player, varbits.spellbook, Spellbook.Lunars.varValue)
            deps.locT.interact(player, bin, type, null, spell, -1)
            expectMessage("Bins don't often get diseased.")
        }
    }

    private class Planted(val patch: BoundLocInfo, val type: UnpackedLocType, val transmit: UnpackedVarBitType)

    /** Falador's guam, diseased on its stage-1 roll (0 < 27/128): transmit 128. */
    private fun GameTestScope.diseasedGuam(deps: Deps): Planted {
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
        player.useOnLoc(patch, 0)
        advanceUntil({ player.vars[transmit] == 4 }, timeoutTicks = 10) { "guam not planted: transmit=${player.vars[transmit]}" }
        FarmingClock.skewMinutes += 40
        random.fill(0, 1)
        FarmingHooks.refresh(player)
        assertTrue(player.vars[transmit] == 128) { "guam not diseased: transmit=${player.vars[transmit]}" }
        return Planted(patch, type, transmit)
    }

    /** Taverley's maple, diseased on its stage-1 roll (0 < 13/128) at +80: transmit 89. */
    private fun GameTestScope.diseasedMaple(deps: Deps): Planted {
        player.setFeature(Feature.NotedGathering, false)
        player.stats[stats.farming] = 45
        val transmit = varbit(deps, "farming_transmit_a")
        val type = loc("farming_tree_patch_1")
        val patch = placeMapLoc(TREE, type)
        player.teleport(TREE.translateX(-1))
        giveTools()
        player.inv[0] = InvObj(obj("plantpot_maple_sapling"))
        player.inv[4] = InvObj(obj("secateurs"))
        FarmingHooks.refresh(player)
        rake(patch, type, transmit)
        player.useOnLoc(patch, 0)
        advanceUntil({ player.vars[transmit] == 24 }, timeoutTicks = 10) { "maple not planted: transmit=${player.vars[transmit]}" }
        FarmingClock.skewMinutes += 80
        random.fill(0, 1)
        FarmingHooks.refresh(player)
        assertTrue(player.vars[transmit] == 89) { "maple not diseased: transmit=${player.vars[transmit]}" }
        return Planted(patch, type, transmit)
    }

    /** The Gnome Stronghold's apple tree, diseased on its stage-1 roll (0 < 18/128) at +320: transmit 21. */
    private fun GameTestScope.diseasedApple(deps: Deps): Planted {
        player.setFeature(Feature.NotedGathering, false)
        player.stats[stats.farming] = 27
        val transmit = varbit(deps, "farming_transmit_b")
        val type = loc("farming_fruit_tree_patch_1")
        val patch = placeMapLoc(FRUIT, type)
        player.teleport(FRUIT.translateX(-1))
        giveTools()
        player.inv[0] = InvObj(obj("plantpot_apple_sapling"))
        player.inv[4] = InvObj(obj("secateurs"))
        FarmingHooks.refresh(player)
        rake(patch, type, transmit)
        player.useOnLoc(patch, 0)
        advanceUntil({ player.vars[transmit] == 8 }, timeoutTicks = 10) { "apple not planted: transmit=${player.vars[transmit]}" }
        FarmingClock.skewMinutes += 320
        random.fill(0, 1)
        FarmingHooks.refresh(player)
        assertTrue(player.vars[transmit] == 21) { "apple not diseased: transmit=${player.vars[transmit]}" }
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

    private fun GameTestScope.loc(name: String): UnpackedLocType = findLocTypes { it.internalName == name }.first()

    private fun GameTestScope.obj(name: String) = firstObjType { it.internalName == name }

    private fun GameTestScope.rake(patch: BoundLocInfo, base: UnpackedLocType, transmit: UnpackedVarBitType) {
        opNamed(patch, base, transmit, "Rake")
        advanceUntil({ player.vars[transmit] == 3 }, timeoutTicks = 100) { "not raked: transmit=${player.vars[transmit]}" }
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

    private object SpellTestModule : AbstractModule() {
        override fun configure() {
            install(MagicSpellModule())
            bind(ComboRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(CompactRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(FakeRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(RuneSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(StaffSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(UnlimitedRuneRepository::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private companion object {
        /** Cache map: farming_herb_patch_1, Falador's herb patch. */
        val HERB = CoordGrid(3058, 3311, 0)
        /** Cache map: farming_tree_patch_1, Taverley's tree patch. */
        val TREE = CoordGrid(2935, 3437, 0)
        /** Cache map: farming_fruit_tree_patch_1, the Gnome Stronghold's fruit tree patch. */
        val FRUIT = CoordGrid(2475, 3445, 0)
        /** Cache map: farming_compost_bin_1, Falador's compost bin. */
        val BIN = CoordGrid(3056, 3312, 0)
    }
}
