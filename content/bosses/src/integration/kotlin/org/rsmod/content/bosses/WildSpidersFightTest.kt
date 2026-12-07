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
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.wildspiders.WildSpiders
import org.rsmod.content.bosses.wildspiders.WildSpidersScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.hit.HitType
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Venenatis with the real combat scripts (Normal = exact Wiki stats), hook WildSpidersScript (Wiki
 * "Venenatis", "Venenatis/Strategies"): protection prayers fully block her ranged attacks until
 * spiderlings are summoned, which let her hit through it; the sticky web damages
 * and drains prayer and run energy of a player standing in it.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WildSpidersFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions, val npcRepo: NpcRepository, val npcs: NpcList)

    @Test
    fun GameTestState.`protect from missiles blocks her ranged attacks without spiderlings`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            WildSpiders.forcePhase = HitType.Ranged
            try {
                val spider = setUp()
                VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
                spider.opPlayer2(player, deps.ai)
                var summons = 0
                repeat(WATCH_TICKS) {
                    advance(ticks = 1)
                    // The cycle's first ranged attack summons two; kill them at once ("without
                    // spiderlings"), so her hits stay fully blocked.
                    if (WildSpiders.lastSpiderlings.isNotEmpty()) {
                        summons++
                        despawn(deps, WildSpiders.lastSpiderlings)
                        WildSpiders.lastSpiderlings.clear()
                    }
                    check(player.hitpoints == PLAYER_HP) { "a ranged hit went through Protect from Missiles; ${state(spider)}" }
                }
                check(summons <= 1) { "spiderlings were summoned outside the cycle's first attack" }
            } finally {
                cleanUp(deps)
            }
        }

    @Test
    fun GameTestState.`spiderlings let her hit through protect from missiles`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            WildSpiders.forcePhase = HitType.Ranged
            WildSpiders.forceSpiderlings = true
            try {
                val spider = setUp()
                VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
                spider.opPlayer2(player, deps.ai)
                advanceUntil({ WildSpiders.lastSpiderlings.isNotEmpty() }, timeoutTicks = FIGHT_TICKS) { "no spiderlings were summoned; ${state(spider)}" }
                check(WildSpiders.lastSpiderlings.size == 2) { "expected two spiderlings, got ${WildSpiders.lastSpiderlings.size}" }
                // The test map is single-way combat, so the spiderlings can't attack the player she's
                // fighting (NvPCombatScript.canAttack); the chasm is multi. Their own prayer drain
                // (NpcAttackHitEvent) isn't reachable here: her pierced hits are.
                advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = FIGHT_TICKS) {
                    "with spiderlings alive her ranged hits should go through Protect from Missiles; ${state(spider)}"
                }
            } finally {
                cleanUp(deps)
            }
        }

    @Test
    fun GameTestState.`the sticky web hurts and drains prayer and run energy`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            WildSpiders.forcePhase = HitType.Magic
            WildSpiders.forceWeb = true
            try {
                val spider = setUp()
                player.runEnergy = FULL_RUN
                spider.opPlayer2(player, deps.ai)
                advanceUntil({ WildSpiders.lastWeb.isNotEmpty() }, timeoutTicks = FIGHT_TICKS) { "she never cast the web; ${state(spider)}" }
                check(player.coords in WildSpiders.lastWeb) { "the web (${WildSpiders.lastWeb.size} tiles) missed the player at ${player.coords}" }
                check(WildSpiders.lastWeb.size <= 35) { "the web is 7x5, got ${WildSpiders.lastWeb.size} tiles" }
                advanceUntil({ player.runEnergy < FULL_RUN }, timeoutTicks = WEB_TICKS) { "the web never drained run energy; ${state(spider)}" }
                check(player.prayerLvl <= PRAYER - 3) { "the web should drain 3 prayer, prayer is ${player.prayerLvl}" }
                check(player.hitpoints < PLAYER_HP) { "the web should deal 3 damage" }
            } finally {
                cleanUp(deps)
            }
        }

    private fun despawn(deps: Deps, npcs: Collection<Npc>) {
        for (npc in npcs.toList()) if (npc.isSlotAssigned) deps.npcRepo.del(npc, Int.MAX_VALUE)
    }

    /** Nothing outlives a test: her and her spiderlings would keep attacking the next player. */
    private fun cleanUp(deps: Deps) {
        despawn(deps, WildSpiders.lastSpiderlings)
        despawn(deps, deps.npcs.filter { it.type.internalName in SPIDER_NAMES })
        reset()
    }

    private fun reset() {
        WildSpiders.forcePhase = null
        WildSpiders.forceSpiderlings = false
        WildSpiders.forceWeb = false
        WildSpiders.lastSpiderlings.clear()
        WildSpiders.lastWeb.clear()
    }

    private fun GameTestScope.setUp(): Npc {
        // Not reset(): the test set its forced phase / spiderlings / web just before.
        WildSpiders.lastSpiderlings.clear()
        WildSpiders.lastWeb.clear()
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setBaseLevel(stats.prayer, PRAYER)
        player.setCurrentLevel(stats.prayer, PRAYER)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "venenatis" }
        val spider = spawnNpc(player.coords.translate(-type.size - GAP, 0), type)
        spider.infoProtocol = ObservedNpcInfo
        // As if the chasm's entry spawned her (spawn_mode on_entry).
        BossArenas.adopt(spider)
        return spider
    }

    private fun GameTestScope.state(spider: Npc): String =
        "player hp=${player.hitpoints} prayer=${player.prayerLvl} run=${player.runEnergy} at ${player.coords} " +
            "venenatis hp=${spider.hitpoints} at ${spider.coords} interaction=${spider.interaction} spiderlings=${WildSpiders.lastSpiderlings.size}"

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
        const val FIGHT_TICKS = 60
        const val WATCH_TICKS = 30
        const val WEB_TICKS = 12
        /** The player stands this many tiles east of her footprint: out of melee reach. */
        const val GAP = 5
        const val PRAYER = 99
        const val FULL_RUN = 10_000
        val SPIDER_NAMES = setOf("venenatis", "venenatis_spiderling")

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
                WildSpidersScript::class,
            )
    }
}
