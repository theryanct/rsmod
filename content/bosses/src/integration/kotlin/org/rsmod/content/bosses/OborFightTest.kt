package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.obor.OborScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Obor with the real combat scripts (Normal = exact Wiki stats). From range he throws, and Protect
 * from Missiles halves the throw (max 26 -> 13) instead of blocking it; with that prayer on he walks
 * in to melee (Wiki Mechanics). A kill drops his Wiki table (big bones always) and counts the KC.
 */
@Execution(ExecutionMode.SAME_THREAD)
class OborFightTest {
    class Deps @Inject constructor(val objRepo: ObjRepository, val ai: AiPlayerInteractions)

    @Test
    fun GameTestState.`from range his throws land at half damage under Protect from Missiles, then he walks in`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val obor = setUp(gap = 5)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            obor.opPlayer2(player, deps.ai)
            // His first attack is the throw (out of melee reach at the start); its rocks can land after
            // he has started walking in, so the first damage taken is the throw's.
            var firstHit = -1
            var hp = player.hitpoints
            var reached = false
            repeat(FIGHT_TICKS) {
                advance(ticks = 1)
                val taken = hp - player.hitpoints
                if (taken > 0 && firstHit < 0) firstHit = taken
                hp = player.hitpoints
                if (NpcAttackChoosers.meleeReach(obor, player)) reached = true
            }
            assertTrue(firstHit > 0) { "Obor's throw never hit; ${state(obor)}" }
            assertTrue(firstHit <= 13) { "a protected throw hit $firstHit (> 26 / 2); ${state(obor)}" }
            assertTrue(reached) { "Obor never walked in against Protect from Missiles; ${state(obor)}" }
        }

    @Test
    fun GameTestState.`killing him drops his Wiki table and counts the kill`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class, CollectionLogScript::class) { deps ->
            val obor = setUp(gap = 0)
            for (stat in listOf(stats.attack, stats.strength)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            obor.hitpoints = 1
            val spot = obor.coords
            player.opNpc2(obor)
            advanceUntil({ "giant_bones" in droppedAt(deps, spot) }, timeoutTicks = KILL_TICKS) {
                "no Obor loot at $spot: ${droppedAt(deps, spot)}; ${state(obor)}"
            }
            assertTrue(player.collectionLog.kills["obor"] == 1) { "Obor kill count not +1: ${player.collectionLog.kills}" }
        }

    private fun GameTestScope.setUp(gap: Int): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "hillgiant_boss" }
        val obor = spawnNpc(player.coords.translate(-type.size - gap, 0), type)
        obor.infoProtocol = ObservedNpcInfo
        // As if his lair's entry spawned him (spawn_mode on_entry).
        BossArenas.adopt(obor)
        return obor
    }

    private fun GameTestScope.droppedAt(deps: Deps, spot: CoordGrid): Set<String> {
        val names = HashSet<String>()
        for (dx in -1..3) for (dz in -1..3) {
            for (obj in deps.objRepo.findAll(spot.translate(dx, dz))) {
                objTypes[obj].internalName?.removePrefix("cert_")?.let(names::add)
            }
        }
        return names
    }

    private fun GameTestScope.state(obor: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords} missiles=${player.vars[varbits.protect_from_missiles]} " +
            "obor hp=${obor.hitpoints} at ${obor.coords} interaction=${obor.interaction}"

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
        val SPOT = CoordGrid(6400, 6400)
        const val PLAYER_HP = 99
        const val FIGHT_TICKS = 40
        const val KILL_TICKS = 60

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
                OborScript::class,
            )
    }
}
