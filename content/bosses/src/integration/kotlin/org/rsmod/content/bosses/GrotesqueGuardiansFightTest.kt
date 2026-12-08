package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.inv.NpcUOpScript
import org.rsmod.api.player.interact.NpcTInteractions
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.grotesqueguardians.GgFight
import org.rsmod.content.bosses.grotesqueguardians.GgVarbits
import org.rsmod.content.bosses.grotesqueguardians.GgVarps
import org.rsmod.content.bosses.grotesqueguardians.GrotesqueGuardiansScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Grotesque Guardians with the real combat scripts: the brittle key's one-time unlock and the
 * 75 Slayer entrance, the bell waking both, Dusk taking no damage while he's immune (phase 1), the
 * phase changes at 55%, the final Dusk's prison dragging the player in (and guarding him), and the
 * rock hammer finishing each guardian below 10 health (used on Dawn; the Gargoyle Smasher unlock on
 * the final Dusk), with the second roll on the main table.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GrotesqueGuardiansFightTest {
    class Deps @Inject constructor(val npcs: NpcList, val npcT: NpcTInteractions)

    @Test
    fun GameTestState.`a brittle key unlocks the roof entrance for good`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            allocAround(ENTRANCE)
            player.placeAt(ENTRANCE.translate(0, -1))
            player.inv[0] = InvObj(obj("slayer_roof_key"))
            val locked = placeMapLoc(ENTRANCE, locType("slayer_roof_entrance_locked"))
            player.opLoc2(locked)
            advanceUntil({ player.vars[GgVarbits.unlocked_roof] == 1 }, timeoutTicks = 15) {
                "not unlocked: at ${player.coords}, inv ${player.inv[0]}"
            }
            assertTrue(player.inv[0] == null) { "the key was not absorbed: ${player.inv[0]}" }
        }

    @Test
    fun GameTestState.`75 Slayer takes the player through to the roof`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            allocAround(ENTRANCE)
            allocRoof()
            player.placeAt(ENTRANCE.translate(0, -1))
            player.setBaseLevel(stats.slayer, 75)
            player.setCurrentLevel(stats.slayer, 75)
            val open = placeMapLoc(ENTRANCE, locType("slayer_roof_entrance_unlocked"))
            player.opLoc1(open)
            advanceUntil({ player.coords.x in 1680..1710 && player.coords.z in 4562..4587 }, timeoutTicks = 15) {
                "not on the roof: at ${player.coords}"
            }
        }

    @Test
    fun GameTestState.`the bell wakes them and Dusk takes no damage while he's immune`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val (dusk, dawn) = start(deps)
            val hp = dusk.hitpoints
            for (delay in 1..3) dusk.queueHit(player, delay, HitType.Melee, 20)
            dusk.queueHit(player, 2, HitType.Ranged, 20)
            advanceHealing(6)
            assertTrue(dusk.hitpoints == hp) { "Dusk took damage while immune ($hp -> ${dusk.hitpoints}): ${state(dusk, dawn)}" }
            // Dawn is the one to hit: from range she takes it, and below 55% she ascends.
            dawn.hitpoints = dawn.baseHitpointsLvl * 56 / 100
            dawn.queueHit(player, 1, HitType.Ranged, 10)
            advanceUntil({ 2 in GgFight.phases }, timeoutTicks = 10) { "no phase 2: ${state(dusk, dawn)}" }
            assertTrue(dusk.visType.internalName == "gargboss_dusk_phase2_attacking") { "Dusk didn't wake: ${dusk.visType.internalName}" }
        }

    @Test
    fun GameTestState.`the final Dusk drags the player into his prison, and a hammer finishes each guardian`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val (dusk, dawn) = start(deps)
            val hammer = obj("slayer_rock_hammer")
            player.inv[0] = InvObj(hammer)
            // Phase 1 -> 2 -> 3.
            dawn.hitpoints = dawn.baseHitpointsLvl * 56 / 100
            dawn.queueHit(player, 1, HitType.Ranged, 10)
            advanceUntil({ 2 in GgFight.phases }, timeoutTicks = 10) { "no phase 2: ${state(dusk, dawn)}" }
            dusk.hitpoints = dusk.baseHitpointsLvl * 56 / 100
            dusk.queueHit(player, 1, HitType.Melee, 10)
            advanceUntil({ 3 in GgFight.phases }, timeoutTicks = 10) { "no phase 3: ${state(dusk, dawn)}" }
            // Out of the vortex on the player's tile.
            player.placeAt(player.coords.translate(if (player.coords.x < 1695) 4 else -4, 0))
            advanceHealing(14)
            assertTrue(dawn.visType.internalName == "gargboss_dawn_phase3") { "Dawn didn't come back: ${state(dusk, dawn)}" }
            // The rock hammer used on Dawn below 10 health shatters her; Dusk absorbs her and drags
            // the player into his prison.
            dawn.hitpoints = 9
            player.placeAt(dawn.coords.translate(-1, 0))
            deps.npcT.interact(player, dawn, components.inv_items, 0, hammer)
            var dragged = false
            advanceUntil({
                if (GgFight.lastPrison != null && player.coords == GgFight.lastPrison) dragged = true
                4 in GgFight.phases && dragged
            }, timeoutTicks = 20) { "no phase 4 / drag: smashed=${GgFight.smashed} prison=${GgFight.lastPrison} ${state(dusk, dawn)}" }
            assertTrue(GgFight.smashed == 1) { "the hammer didn't finish Dawn: smashed=${GgFight.smashed}" }
            assertTrue(GgFight.prisons == 1) { "prisons: ${GgFight.prisons}" }
            val final = deps.npcs.first { it.type.internalName == "gargboss_dusk_phase4" && it.hitpoints > 0 }
            // He can't be hurt during the first prison.
            val hp = final.hitpoints
            final.queueHit(player, 1, HitType.Melee, 15)
            advanceHealing(2)
            assertTrue(final.hitpoints >= hp) { "the final Dusk took damage in his prison ($hp -> ${final.hitpoints})" }
            advanceHealing(6)
            // Then the Gargoyle Smasher unlock (with the hammer held): a hit below 10 health smashes.
            VarPlayerIntMapSetter.set(player, GgVarps.slayer_unlocks, 1)
            final.hitpoints = 10
            final.heroPoints(player, 10)
            final.queueHit(player, 1, HitType.Melee, 1)
            advanceUntil({ GgFight.secondRolls == 1 }, timeoutTicks = 20) {
                "no kill: smashed=${GgFight.smashed} final hp=${final.hitpoints} ${state(final, dawn)}"
            }
            assertTrue(GgFight.smashed == 2) { "smashed: ${GgFight.smashed}" }
        }

    /* Helpers */

    private fun GameTestScope.start(deps: Deps): Pair<Npc, Npc> {
        GgFight.reset()
        allocRoof()
        player.placeAt(BELL.translate(0, -1))
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.ranged)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        heal()
        VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 1)
        advance(ticks = 2)
        val bell = placeMapLoc(BELL, locType("slayer_roof_bell_noquickstart"))
        player.opLoc1(bell)
        advanceUntil({ GgFight.started == 1 }, timeoutTicks = 15) { "the bell didn't wake them: at ${player.coords}" }
        val dusk = deps.npcs.first { it.type.internalName == "gargboss_dusk_phase1_defensive" && it.hitpoints > 0 }
        val dawn = deps.npcs.first { it.type.internalName == "gargboss_dawn_phase1" && it.hitpoints > 0 }
        dusk.infoProtocol = ObservedNpcInfo
        dawn.infoProtocol = ObservedNpcInfo
        return dusk to dawn
    }

    private fun GameTestScope.heal() {
        player.setBaseLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.hitpoints, 99)
    }

    /** Advances [ticks], topping the player up each tick (the checks aren't about surviving). */
    private fun GameTestScope.advanceHealing(ticks: Int) {
        repeat(ticks) {
            heal()
            advance(ticks = 1)
        }
    }

    private fun GameTestScope.allocRoof() {
        for (x in 1672..1720 step 8) for (z in 4552..4596 step 8) allocZoneCollision(CoordGrid(x, z, 0))
    }

    private fun GameTestScope.allocAround(c: CoordGrid) {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(c.translate(dx, dz))
    }

    private fun GameTestScope.obj(name: String) = objTypes.values.first { it.internalName == name }

    private fun GameTestScope.locType(name: String) = findLocTypes { it.internalName == name }.first()

    private fun GameTestScope.state(dusk: Npc, dawn: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}; dusk ${dusk.visType.internalName} hp=${dusk.hitpoints} " +
            "at ${dusk.coords}; dawn ${dawn.visType.internalName} hp=${dawn.hitpoints} at ${dawn.coords}; " +
            "phases=${GgFight.phases} prisons=${GgFight.prisons}"

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }

    private companion object {
        val ENTRANCE = CoordGrid(3426, 3542, 2)
        val BELL = CoordGrid(1695, 4583, 0)

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.$name").kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("PvNCombatScript"),
                script("NvPCombatScript"),
                script("NpcRetaliateScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                PrayerTabScript::class,
                BossToolkitScript::class,
                GrotesqueGuardiansScript::class,
                NpcUOpScript::class,
            )
    }
}
