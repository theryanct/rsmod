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
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.poison.venomDamage
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.zulrah.ZulrahFight
import org.rsmod.content.bosses.zulrah.ZulrahScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Zulrah's hook with the real combat scripts (Wiki Zulrah/Strategies): the opening cloud barrages
 * then rotation 1's red tail whip (hits and stuns a player who stays on the tile), her Ranged
 * venom, the 50 damage cap, and a kill (scales under her, the Zul-andra teleport left behind).
 */
@Execution(ExecutionMode.SAME_THREAD)
class ZulrahFightTest {
    class Deps @Inject constructor(val objRepo: ObjRepository, val locRepo: LocRepository)

    @Test
    fun GameTestState.`the opening fills the shrine with clouds then rotation 1 surfaces red and whips`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val boss = setUp(rotation = 0)
            player.opNpc2(boss)
            advanceUntil({ ZulrahFight.clouds >= 8 }, timeoutTicks = 40) { "no opening clouds: ${state(boss)}" }
            advanceUntil({ "Red" in ZulrahFight.forms.map { it.toString() } }, timeoutTicks = 40) { "never surfaced red: ${state(boss)}" }
            check(boss.visType.internalName == "snakeboss_boss_melee") { "red form is ${boss.visType.internalName}" }
            check(boss.coords == MIDDLE) { "red phase 2 is in the middle: ${boss.coords}" }
            advanceUntil({ ZulrahFight.whips >= 1 }, timeoutTicks = 40) { "the tail never hit the player on its tile: ${state(boss)}" }
        }

    @Test
    fun GameTestState.`her ranged hits envenom`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            // Rotation 3 ("Serp"): green in the east, Ranged x5, right after the opening.
            val boss = setUp(rotation = 2)
            player.setBaseLevel(stats.defence, 1)
            player.setCurrentLevel(stats.defence, 1)
            player.opNpc2(boss)
            advanceUntil({ ZulrahFight.venoms >= 1 }, timeoutTicks = 150) { "no venom: ${state(boss)}" }
            check(player.venomDamage > 0) { "venom counted but the player is not envenomed" }
        }

    @Test
    fun GameTestState.`hits over 50 deal 45 to 50`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val boss = setUp(rotation = 0)
            val hp = boss.hitpoints
            boss.queueHit(player, 1, HitType.Melee, 90)
            advance(ticks = 3)
            val dealt = hp - boss.hitpoints
            check(dealt in 45..50) { "a 90 hit dealt $dealt" }
        }

    @Test
    fun GameTestState.`a kill drops her scales and leaves the zul-andra teleport`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            val boss = setUp(rotation = 0)
            boss.hitpoints = 1
            // A real ranged kill (melee can't reach her across the water, as in OSRS): a magic
            // shortbow and rune arrows; the player clicks her again whenever she resurfaces.
            player.worn[Wearpos.RightHand.slot] = InvObj(objs.magic_shortbow)
            player.worn[Wearpos.Quiver.slot] = InvObj(objs.rune_arrow, 1000)
            player.setBaseLevel(stats.ranged, 99)
            player.setCurrentLevel(stats.ranged, 99)
            repeat(KILL_TICKS) {
                if (scales(deps) > 0) return@repeat
                boss.hitpoints = minOf(boss.hitpoints, 1)
                // Her hits and venom are not under test here: keep the player up.
                player.setCurrentLevel(stats.hitpoints, 99)
                if (player.interaction == null && boss.isSlotAssigned && boss.hitpoints > 0) player.opNpc2(boss)
                advance(ticks = 1)
            }
            check(scales(deps) > 0) { "no scales: ${state(boss)}" }
            check(locTypeNear(deps, "snakeboss_exit")) { "no Zul-andra teleport near ${player.coords}" }
        }

    private fun GameTestScope.setUp(rotation: Int): Npc {
        ZulrahFight.reset()
        ZulrahFight.forceRotation = rotation
        ZulrahFight.cloudDamage = false
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(MIDDLE.translate(dx, dz))
        player.placeAt(PLAYER_SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints, stats.prayer)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "snakeboss_boss_ranged" }
        val boss = spawnNpc(MIDDLE, type)
        boss.infoProtocol = ObservedNpcInfo
        // As if boarding the boat spawned her (spawn_mode on_entry).
        BossArenas.adopt(boss)
        return boss
    }

    private fun GameTestScope.scales(deps: Deps): Int {
        var n = 0
        for (dx in -8..8) for (dz in -8..8) {
            for (obj in deps.objRepo.findAll(MIDDLE.translate(dx, dz))) {
                if (objTypes[obj].internalName == "snakeboss_scale") n += obj.count
            }
        }
        return n
    }

    private fun GameTestScope.locTypeNear(deps: Deps, name: String): Boolean {
        val type = locTypes.values.first { it.internalName == name }
        for (dx in -1..1) for (dz in -1..1) {
            if (deps.locRepo.findExact(player.coords.translate(dx, dz), type) != null) return true
        }
        return false
    }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}, boss hp=${boss.hitpoints} at ${boss.coords} " +
            "as ${boss.visType.internalName}, started=${ZulrahFight.started} dives=${ZulrahFight.dives} " +
            "forms=${ZulrahFight.forms} clouds=${ZulrahFight.clouds} stares=${ZulrahFight.stares} " +
            "whips=${ZulrahFight.whips} venoms=${ZulrahFight.venoms}"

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
        /** A kill at 1 hp, through her dives (the opening alone is 4 barrages and a dive). */
        const val KILL_TICKS = 90
        /** Her middle spot (south-west tile). */
        val MIDDLE = CoordGrid(2266, 3072, 0)
        /** Just south of her footprint, in melee reach. */
        val PLAYER_SPOT = CoordGrid(2268, 3071, 0)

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
                ZulrahScript::class,
            )
    }
}
