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
import org.rsmod.api.death.BossRewards
import org.rsmod.api.death.NpcDropReach
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.route.RouteFactory
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Boss drops land where the killer can walk (NpcDropReach, Ryan 12-06: Brutus died behind his pen
 * gate and his loot was out of reach). A fenced-in arena Brutus drops under the killer; with no
 * fence the drop stays under Brutus, as in OSRS.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossDropReachTest {
    class Deps
    @Inject
    constructor(val objRepo: ObjRepository, val routes: RouteFactory, val collision: CollisionFlagMap)

    private fun GameTestState.killBrutus(fenced: Boolean) =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
            player.placeAt(SPOT)
            player.setBossAutoPrayer(false)
            player.setFeature(Feature.NotedDrops, false)
            val type = npcTypes.values.first { it.internalName == "cowboss" }
            val bullAt = SPOT.translate(6, 0)
            if (fenced) {
                // A closed ring two tiles out from his 3x3 footprint (the pen fence + shut gate).
                for (x in bullAt.x - 2..bullAt.x + 4) for (z in bullAt.z - 2..bullAt.z + 4) {
                    val edge = x == bullAt.x - 2 || x == bullAt.x + 4 || z == bullAt.z - 2 || z == bullAt.z + 4
                    // The injected game's map (the one NpcDeath routes on): GameTestState.collision is
                    // the shared source the injector copies from, so a fence there was invisible to
                    // this test and leaked into the next one's copy (fenced/unfenced came out swapped).
                    if (edge) deps.collision.add(x, z, 0, CollisionFlag.BLOCK_WALK)
                }
            }
            val bull = spawnNpc(bullAt, type)
            BossArenas.adopt(bull)
            advance(ticks = 1)
            val deathAt = bull.coords
            // Diagnostic: the route NpcDeath's reach check takes (hero -> death tile), before the kill.
            val routeBefore = deps.routes.create(player.avatar, deathAt).let { "success=${it.success} alt=${it.alternative} wps=${it.waypoints.toList()}" }
            bull.heroPoints(player, 100)
            bull.queueHit(player, 1, HitType.Typeless, 100)
            advanceUntil({ bull.hitpoints <= 0 }, timeoutTicks = 10) { "Brutus never died" }
            advance(ticks = 8)
            val routeAfter = deps.routes.create(player.avatar, deathAt).let { "success=${it.success} alt=${it.alternative} wps=${it.waypoints.toList()}" }
            fun steakAt(c: CoordGrid) =
                deps.objRepo.findAll(c).any { objTypes[it].internalName?.removePrefix("cert_") == "raw_tbone_steak" }
            val expect = if (fenced) player.coords else deathAt
            val other = if (fenced) deathAt else player.coords
            val around =
                (-8..8).flatMap { dx -> (-8..8).map { dz -> SPOT.translate(dx, dz) } }
                    .flatMap { c -> deps.objRepo.findAll(c).map { "${objTypes[it].internalName}@${c.x - SPOT.x},${c.z - SPOT.z}" } }
            assertTrue(steakAt(expect)) {
                "fenced=$fenced: no raw t-bone steak (always drop) at $expect; eligible=${BossRewards.eligible(bull)} " +
                    "bull at ${bull.coords} (died at $deathAt), player at ${player.coords}; objs near: $around; " +
                    "reachRequired=${NpcDropReach.required(bull)} routeBefore=[$routeBefore] routeAfter=[$routeAfter]"
            }
            assertTrue(!steakAt(other)) { "fenced=$fenced: the drop also landed at $other" }
        }

    @Test
    fun GameTestState.`brutus fenced off from the killer drops under the killer`() = killBrutus(fenced = true)

    @Test
    fun GameTestState.`brutus in reach drops under himself`() = killBrutus(fenced = false)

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
