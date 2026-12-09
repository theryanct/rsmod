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
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.BossRewards
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Brutus is `spawn_mode = on_entry`: the boss engine (specials, KC, pet, boss drops) applies only to
 * the cowboss his arena spawned. The Ides of Milk quest spawns the same npc for its own fight: that
 * bull gets no specials, no boss drops and no boss rewards.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossArenaOwnershipTest {
    class Deps @Inject constructor(val objRepo: ObjRepository)

    @Test
    fun GameTestState.`a quest-spawned cowboss gets no boss specials, drops or rewards`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            BossSpecEngine.fired.clear()
            BossSpecEngine.alwaysTrigger = true
            try {
                for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
                player.placeAt(SPOT)
                player.setBossAutoPrayer(false)
                // Weak hits (max 1) so the bull lives through 25 ticks of his own attacks.
                for (stat in listOf(stats.hitpoints, stats.defence)) {
                    player.setBaseLevel(stat, 99)
                    player.setCurrentLevel(stat, 99)
                }
                advance(ticks = 10)
                val type = npcTypes.values.first { it.internalName == "cowboss" }
                // What the quest does: a plain spawn, not the arena's.
                val bull = spawnNpc(player.coords.translate(-type.size, 0), type)
                bull.infoProtocol = ObservedNpcInfo
                assertTrue(!BossArenas.isBoss(bull)) { "a quest cowboss counts as the boss" }
                assertTrue(!BossRewards.eligible(bull)) { "a quest cowboss earns boss rewards" }
                player.opNpc2(bull)
                // He attacks back several times: with forced triggers the boss would special at once.
                advance(ticks = 25)
                assertTrue(BossSpecEngine.fired.isEmpty()) { "quest bull used boss specials: ${BossSpecEngine.fired}" }
                bull.hitpoints = 1
                val spot = bull.coords
                advanceUntil({ bull.hitpoints <= 0 }, timeoutTicks = 30) { "the bull never died" }
                advance(ticks = 6)
                val dropped = (-1..3).flatMap { dx -> (-1..3).flatMap { dz -> deps.objRepo.findAll(spot.translate(dx, dz)).toList() } }
                    .mapNotNull { objTypes[it].internalName?.removePrefix("cert_") }
                assertTrue("raw_tbone_steak" !in dropped) { "quest bull rolled Brutus's boss table: $dropped" }
            } finally {
                BossSpecEngine.alwaysTrigger = false
            }
        }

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
                BossSpecEngineScript::class,
                BossArenaScript::class,
            )
    }
}
