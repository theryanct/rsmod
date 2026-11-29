package org.rsmod.content.minigames.mta

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.setMinigamePointMultiplier
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.ui.IfOverlayButton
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
import org.rsmod.content.minigames.mta.MtaGraveyardScript
import org.rsmod.content.skills.magic.utility.MagicUtilityScript
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid

/**
 * The Creature Graveyard end to end: a bone pile's bone through Bones to Bananas into a food chute
 * (points credited through the minigame point multiplier), falling bones, and leaving the room
 * taking the room's items and paying the owed runes.
 */
class MtaGraveyardTest {
    @Test
    fun GameTestState.`bone pile to bananas to chute credits points through minigamePoints`() =
        runInjectedGameTest(
            NoDependencies::class,
            SpellTestModule,
            MtaGraveyardScript::class,
            MagicUtilityScript::class,
            ComboRuneScript::class,
            CompactRuneScript::class,
            FakeRuneScript::class,
            StaffSubstituteScript::class,
            RuneSubstituteScript::class,
            UnlimitedRuneScript::class,
        ) {
            val pile = placeMapLoc(PILE, loc("magictraining_bones_pile1"))
            val chute = placeMapLoc(CHUTE, loc("magictraining_grave_foodshute"))
            enterRoom()

            player.opLoc1(pile)
            advance(ticks = 2)
            val bones = (1..4).map { obj("magictraining_bones$it") }
            val type = bones.indexOfFirst { player.inv.count(it) > 0 }
            assertTrue(type >= 0) { "Grab gave no room bones: ${player.inv.objs.filterNotNull()}" }
            assertEquals(1, bones.sumOf { player.inv.count(it) })

            val button =
                cacheTypes.components.values.first { it.internalName == "magic_spellbook:bones_bananas" }
            castBonesToBananas(button)
            val banana = obj("banana")
            // The room's bone types are worth 1..4 fruit each.
            assertEquals(type + 1, player.inv.count(banana))
            assertEquals(0, player.inv.count(bones[type]))

            // Exactly 16 portions = exactly one point (no random remainder).
            addObjs(banana, POINT_PORTIONS - (type + 1))
            player.setMinigamePointMultiplier(MULTIPLIER)
            val pointsVarbit = cacheTypes.varbits.getValue(POINTS_GRAVE_VARBIT)
            val before = player.vars[pointsVarbit]
            player.opLoc1(chute)
            advance(ticks = 3)
            assertEquals(0, player.inv.count(banana))
            println("MTA GRAVE: bone type ${type + 1}, points $before -> ${player.vars[pointsVarbit]}")
            // 1 base point x the 5x multiplier: proves the credit goes through minigamePoints.
            assertEquals(before + MULTIPLIER, player.vars[pointsVarbit])
        }

    @Test
    fun GameTestState.`falling bones hit for 2 while you stand still`() =
        runGameTest(MtaGraveyardScript::class, PlayerHitScript::class) {
            enterRoom()
            player.setBaseLevel(stats.hitpoints, 50)
            player.setCurrentLevel(stats.hitpoints, 50)
            advanceUntil({ player.hitpoints < 50 }, timeoutTicks = 100) { "No falling bone hit in 100 ticks" }
            assertEquals(48, player.hitpoints)
        }

    @Test
    fun GameTestState.`leaving takes the room's items and pays the owed runes`() =
        runGameTest(MtaGraveyardScript::class) {
            val chute = placeMapLoc(CHUTE, loc("magictraining_grave_foodshute"))
            enterRoom()
            val banana = obj("banana")
            val bones = obj("magictraining_bones3")
            val peach = obj("peach")
            addObjs(banana, POINT_PORTIONS)
            player.opLoc1(chute)
            advance(ticks = 3)
            assertEquals(0, player.inv.count(banana))
            addObjs(bones, 2)
            addObjs(peach, 1)
            addObjs(banana, 1)
            advance(ticks = 1)

            player.teleport(LOBBY)
            advance(ticks = 2)
            assertEquals(0, player.inv.count(bones))
            assertEquals(0, player.inv.count(peach))
            assertEquals(0, player.inv.count(banana))
            val runes = listOf("waterrune", "earthrune", "naturerune", "deathrune", "bloodrune").map { obj(it) }
            println("MTA GRAVE: runes after leaving ${runes.map { it.internalName to player.inv.count(it) }}")
            assertEquals(1, runes.sumOf { player.inv.count(it) })
        }

    private fun GameTestScope.enterRoom() {
        allocZoneCollision(START)
        player.teleport(START)
        player.clearInv()
        advance(ticks = 1)
    }

    private fun GameTestScope.castBonesToBananas(button: ComponentType) {
        player.setBaseLevel(stats.magic, 99)
        player.setCurrentLevel(stats.magic, 99)
        addObjs(obj("waterrune"), 2)
        addObjs(obj("earthrune"), 2)
        addObjs(obj("naturerune"), 1)
        // The spellbook button's own event (the client-side tab plumbing isn't under test here).
        eventBus.publish(IfOverlayButton(player, button, -1, null, IfButtonOp.Op1))
        advance(ticks = 3)
    }

    private fun GameTestScope.addObjs(type: UnpackedObjType, count: Int) {
        if (type.isStackable) {
            val slot = player.inv.indices.first { player.inv[it] == null }
            player.inv[slot] = InvObj(type, count)
            return
        }
        repeat(count) {
            val slot = player.inv.indices.first { player.inv[it] == null }
            player.inv[slot] = InvObj(type)
        }
    }

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private fun GameTestScope.loc(name: String) = findLocTypes { it.internalName == name }.first()

    class NoDependencies @Inject constructor()

    /** The live server's spell and rune bindings (the test injector has neither by default). */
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
        /** In the Creature Graveyard (level 1). */
        val START = CoordGrid(3363, 9636, 1)
        val PILE = CoordGrid(3364, 9636, 1)
        /** The chute is 2 wide: (3361..3362, 9636). */
        val CHUTE = CoordGrid(3361, 9636, 1)
        /** In front of the Graveyard portal in the lobby. */
        val LOBBY = CoordGrid(3365, 3318, 0)

        const val POINT_PORTIONS = 16
        const val MULTIPLIER = 5

        /** magictraining_points_grave (an unnamed cache varbit named in varbit.sym by MTA core). */
        const val POINTS_GRAVE_VARBIT = 1489
    }
}
