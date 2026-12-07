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
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Chaos Elemental (specs/chaos_elemental.toml) with the real combat scripts: Discord hits from
 * range; Confusion (player_teleport) lands the player farther from it; Madness (unequip) moves worn
 * items into free inventory slots, and a full inventory blocks it. Specials forced on through
 * [BossSpecEngine.alwaysTrigger].
 */
@Execution(ExecutionMode.SAME_THREAD)
class ChaosElementalFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions)

    @Test
    fun GameTestState.`confusion teleports the player away and madness unequips into free slots`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            player.worn[Wearpos.Hat.slot] = InvObj(obj("bronze_full_helm"))
            player.worn[Wearpos.Torso.slot] = InvObj(obj("bronze_platebody"))
            val start = player.coords
            val distance = { player.coords.chebyshevDistance(boss.coords) }
            val before = distance()
            BossSpecEngine.fired.clear()
            BossSpecEngine.alwaysTrigger = true
            try {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ "chaos_elemental:confusion" in BossSpecEngine.fired }, timeoutTicks = FIGHT_TICKS) {
                    "confusion never fired; ${state(boss)} fired=${BossSpecEngine.fired}"
                }
            } finally {
                BossSpecEngine.alwaysTrigger = false
            }
            assertTrue(player.coords != start && distance() > before) { "not moved away: $start -> ${player.coords}; ${state(boss)}" }
            assertTrue("chaos_elemental:madness" in BossSpecEngine.fired) { "madness never fired: ${BossSpecEngine.fired}" }
            assertTrue(player.worn.none { it != null }) { "still wearing ${player.worn.filterNotNull()}" }
            assertTrue(player.inv.count { it != null } == 2) { "unequipped items not in the pack: ${player.inv.filterNotNull()}" }
        }

    @Test
    fun GameTestState.`a full inventory blocks madness`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            player.worn[Wearpos.Hat.slot] = InvObj(obj("bronze_full_helm"))
            player.fillInv()
            BossSpecEngine.fired.clear()
            BossSpecEngine.alwaysTrigger = true
            try {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ "chaos_elemental:madness" in BossSpecEngine.fired }, timeoutTicks = FIGHT_TICKS) {
                    "madness never rolled; ${state(boss)}"
                }
            } finally {
                BossSpecEngine.alwaysTrigger = false
            }
            assertTrue(player.worn.any { it != null }) { "a full pack still lost the helm" }
        }

    private fun GameTestScope.setUp(): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "chaoselemental" }
        val boss = spawnNpc(player.coords.translate(-type.size - GAP, 0), type)
        boss.infoProtocol = ObservedNpcInfo
        BossArenas.adopt(boss)
        return boss
    }

    private fun GameTestScope.obj(name: String) = objTypes.values.first { it.internalName == name }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}; boss hp=${boss.hitpoints} at ${boss.coords}"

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
        const val GAP = 3
        const val FIGHT_TICKS = 40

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
            )
    }
}
