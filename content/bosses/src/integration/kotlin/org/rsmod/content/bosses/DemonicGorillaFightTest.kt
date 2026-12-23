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
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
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
import org.rsmod.content.bosses.demonicgorilla.DemonicGorillaScript
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Demonic gorillas (specs/demonic_gorilla.toml, demonicgorilla/DemonicGorilla.kt) with the real combat scripts and the
 * boss engine, on an empty test map (Wiki "Demonic gorilla", "Demonic gorilla/Strategies"):
 * - each of his colour's three ids draws its own protection overhead (the cache), so his id is his prayer;
 * - his prayer switches after four hits that did damage and 70 damage, to the last style, and he becomes that id, still
 *   himself (hitpoints, his spawn id) and the players attacking him stop;
 * - three misses in a row change his attack style, with his scream; a hit that lands starts the count again;
 * - the boulder lands on the tile he threw it at for 33% of current hitpoints; a player who stepped off takes nothing;
 * - killed in another prayer's id he counts and drops as himself, and respawns as his own id.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DemonicGorillaFightTest {
    class Deps @Inject constructor(val modifier: NpcHitModifier, val objRepo: ObjRepository, val ai: AiPlayerInteractions)

    @Test
    fun GameTestState.`each of his colour's ids draws its own protection overhead`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val icons = mutableMapOf<String, String>()
            for (colour in 1..2) {
                val seen = mutableSetOf<String>()
                for ((style, index) in listOf("melee" to 0, "ranged" to 1, "magic" to 2)) {
                    val name = "mm2_demon_gorilla_${colour}_$style"
                    val type = npcTypes.values.first { it.internalName == name }
                    val icon = "${type.headIconGraphic.contentToString()}/${type.headIconIndex.contentToString()}"
                    icons[name] = icon
                    seen += icon
                    // The prayer overheads (sprite 440): Protect from Melee, Missiles, Magic in that order (read from the
                    // laptop's enriched cache 12-22: index 0, 1, 2; the decoder may store them one up, so relative to melee's).
                    val melee = npcTypes.values.first { it.internalName == "mm2_demon_gorilla_${colour}_melee" }
                    check(type.headIconGraphic.contentEquals(intArrayOf(PRAYER_ICONS))) { "$name: not the prayer overheads: $icons" }
                    check(type.headIconIndex.size == 1 && type.headIconIndex[0] == melee.headIconIndex[0] + index) {
                        "$name doesn't draw ${style}'s overhead: $icons"
                    }
                }
                check(seen.size == 3) { "colour $colour's ids share an overhead: $icons" }
            }
            println("Demonic gorilla overheads (graphic/index): $icons")
        }

    @Test
    fun GameTestState.`his prayer switches after four damaging hits and 70 damage and he becomes that id`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val g = setUp("mm2_demon_gorilla_1_melee")
            val prayer = script().prayerSwitch
            check(prayer.protecting(g) == HitType.Melee) { "spawned as his melee id, not praying melee: ${state(g)}" }
            check(hit(deps, g, HitType.Melee, 40) == 0) { "melee got through his Protect from Melee" }
            // 70 damage in one hit: not yet, four hits are needed.
            check(hit(deps, g, HitType.Magic, 70) == 70)
            check(hit(deps, g, HitType.Magic, 1) == 1 && hit(deps, g, HitType.Magic, 1) == 1)
            check(prayer.protecting(g) == HitType.Melee && prayer.hits(g) == 3) { "switched before the 4th hit: ${state(g)}" }
            opNpc2Interaction(g)
            check(hit(deps, g, HitType.Ranged, 1) == 1)
            check(prayer.protecting(g) == HitType.Ranged) { "no switch at 4 hits and 73: ${state(g)}" }
            check(g.visType.internalName == "mm2_demon_gorilla_1_ranged") { "not his ranged id: ${state(g)}" }
            check(g.type.internalName == "mm2_demon_gorilla_1_melee") { "his own id changed: ${state(g)}" }
            check(g.hitpoints == g.baseHitpointsLvl - 73) { "his hitpoints didn't carry over: ${state(g)}" }
            check(player.interaction == null) { "the player attacking him didn't stop" }
            check(hit(deps, g, HitType.Ranged, 30) == 0) { "ranged got through his new prayer" }
        }

    @Test
    fun GameTestState.`three misses in a row change his style with his scream and a landed hit starts again`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val g = setUp("mm2_demon_gorilla_2_magic")
            val s = script()
            s.startStyle(g, HitType.Ranged)
            attack(g, HitType.Ranged, 0)
            attack(g, HitType.Ranged, 0)
            attack(g, HitType.Ranged, 5)
            check(s.style(g) == HitType.Ranged && s.misses(g) == 0) { "a landed hit didn't start the count again: ${state(g)}" }
            // Prayed against: a miss even with damage rolled.
            pray(HitType.Ranged)
            attack(g, HitType.Ranged, 12)
            attack(g, HitType.Ranged, 0)
            check(s.style(g) == HitType.Ranged && s.misses(g) == 2) { "changed before the 3rd miss: ${state(g)}" }
            attack(g, HitType.Ranged, 0)
            check(s.style(g) != HitType.Ranged && s.style(g) != null) { "no change after three misses: ${state(g)}" }
            check(s.misses(g) == 0) { "the count didn't start again after the change" }
        }

    /**
     * Strategies: he "uses all three combat styles"; his rock and orb (spec range 10) fly from afar. His ids had the
     * cache's reach 1, so every style walked him up to the player first. Now in ranged or magic he attacks a player 6
     * tiles away from where he stands, and in melee he still walks in.
     */
    @Test
    fun GameTestState.`in ranged or magic he attacks from afar and in melee he walks in`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val g = setUp("mm2_demon_gorilla_1_melee")
            val s = script()
            // Melee last: it moves him.
            for (style in listOf(HitType.Ranged, HitType.Magic, HitType.Melee)) {
                s.startStyle(g, style)
                val spot = g.coords.translate(-AFAR, 0)
                player.placeAt(spot)
                g.opPlayer2(player, deps.ai)
                var hurtFrom = -1
                var ticks = 0
                while (hurtFrom < 0 && ticks < AFAR_WAIT) {
                    advance(ticks = 1)
                    if (player.hitpoints < PLAYER_HP) hurtFrom = footprintDistance(g)
                    player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                    if (player.coords != spot) player.placeAt(spot)
                    ticks++
                }
                check(hurtFrom >= 0) { "$style: no hit in $AFAR_WAIT ticks; ${state(g)}" }
                if (style == HitType.Melee) {
                    check(hurtFrom == 1) { "melee from $hurtFrom tiles; ${state(g)}" }
                } else {
                    check(hurtFrom == AFAR) { "$style: he walked in to $hurtFrom tiles first; ${state(g)}" }
                }
            }
        }

    /** Tiles from his 2x2 to the player (1 = beside him). */
    private fun GameTestScope.footprintDistance(g: Npc): Int {
        val dx = maxOf(g.coords.x - player.coords.x, 0, player.coords.x - (g.coords.x + 1))
        val dz = maxOf(g.coords.z - player.coords.z, 0, player.coords.z - (g.coords.z + 1))
        return maxOf(dx, dz)
    }

    @Test
    fun GameTestState.`the boulder isn't one of his misses and comes only in ranged or magic`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val g = setUp("mm2_demon_gorilla_1_magic")
            val s = script()
            for (style in listOf(HitType.Melee, HitType.Ranged, HitType.Magic)) {
                s.startStyle(g, style)
                val allowed = checkNotNull(BossAttackLimits.of(g)) { "no attack limit in $style" }
                check(("boulder" in allowed) == (style != HitType.Melee)) { "$style allows $allowed" }
            }
            // Strategies: "The boulder toss does not count towards these missed hits".
            s.startStyle(g, HitType.Ranged)
            attack(g, HitType.Ranged, 0)
            attack(g, HitType.Ranged, 0)
            boulder(g)
            check(s.misses(g) == 2 && s.style(g) == HitType.Ranged) { "the boulder counted: ${state(g)}" }
            attack(g, HitType.Ranged, 0)
            check(s.style(g) != HitType.Ranged) { "no change at the third miss after a boulder: ${state(g)}" }
        }

    @Test
    fun GameTestState.`the boulder takes a third of current hitpoints on its tile and nothing off it`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val g = setUp("mm2_demon_gorilla_1_ranged")
            val land = (BossSpecLoader.loadAll().first { it.key == DemonicGorillaScript.KEY }.estimates.getValue("boulder_land_ticks") as Number).toInt()
            // His own attacks blocked (all three prayers on, as only a test can): only the boulder, typeless, gets through.
            for (bit in listOf(varbits.protect_from_melee, varbits.protect_from_missiles, varbits.protect_from_magic)) VarPlayerIntMapSetter.set(player, bit, 1)
            player.setCurrentLevel(stats.hitpoints, 90)
            boulder(g)
            advance(ticks = land + 2)
            check(player.hitpoints == 90 - 90 * DemonicGorillaScript.BOULDER_PERCENT / 100) { "the boulder did ${90 - player.hitpoints} of 90" }
            player.setCurrentLevel(stats.hitpoints, 90)
            boulder(g)
            player.placeAt(player.coords.translate(0, -1))
            advance(ticks = land + 2)
            check(player.hitpoints == 90) { "the boulder hit a player who had stepped off: ${90 - player.hitpoints}" }
        }

    @Test
    fun GameTestState.`killed in another prayer's id he counts and drops as himself and respawns as his own id`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class, CollectionLogScript::class) { deps ->
            val g = setUp("mm2_demon_gorilla_2_melee")
            g.respawns = true
            val prayer = script().prayerSwitch
            repeat(4) { hit(deps, g, HitType.Magic, 20) }
            check(g.visType.internalName == "mm2_demon_gorilla_2_magic") { "not in his magic id: ${state(g)}" }
            val spot = g.coords
            // The last blow from the player's own attack (as BryophytaFightTest: the kill is the hero's): melee, which his
            // magic prayer lets through.
            for (stat in listOf(stats.attack, stats.strength)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            g.hitpoints = 1
            player.placeAt(spot.translate(-1, 0))
            player.opNpc2(g)
            advanceUntil({ player.collectionLog.kills["demonic gorilla"] == 1 }, timeoutTicks = KILL_TICKS) { "no kill counted: ${player.collectionLog.kills}; ${state(g)}" }
            val dropped = {
                (-1..3).flatMap { dx -> (-1..3).flatMap { dz -> deps.objRepo.findAll(spot.translate(dx, dz)).toList() } }
                    .mapNotNull { objTypes[it].internalName?.removePrefix("cert_") }
            }
            advanceUntil({ "malicious_ashes" in dropped() }, timeoutTicks = DROP_TICKS) { "his table didn't drop: ${dropped()}" }
            advanceUntil({ g.isSlotAssigned && g.hitpoints == g.baseHitpointsLvl }, timeoutTicks = RESPAWN_WAIT) { "no respawn in $RESPAWN_WAIT ticks" }
            check(g.visType.internalName == "mm2_demon_gorilla_2_melee") { "respawned in another id: ${state(g)}" }
            check(prayer.protecting(g) == HitType.Melee && prayer.hits(g) == 0) { "his prayer didn't start again: ${state(g)}" }
            check(script().style(g) != null && script().misses(g) == 0) { "no style after the respawn: ${state(g)}" }
            // The engine clears attack limits on a spawn: his style's is back before his first attack.
            advance(ticks = 2)
            val style = checkNotNull(script().style(g))
            val allowed = checkNotNull(BossAttackLimits.of(g)) { "no attack limit after the respawn: ${state(g)}" }
            check(("boulder" in allowed) == (style != HitType.Melee)) { "after the respawn $style allows $allowed" }
        }

    /* Helpers */

    private fun GameTestScope.script(): DemonicGorillaScript = checkNotNull(DemonicGorillaScript.live) { "gorilla script not booted" }

    /** A player hit of [type] for [damage], landed: what he took (his hitpoints aren't put back). */
    private fun GameTestScope.hit(deps: Deps, g: Npc, type: HitType, damage: Int): Int {
        val before = g.hitpoints
        g.queueHit(player, 1, type, damage, deps.modifier)
        advance(ticks = HIT_TICKS)
        return before - g.hitpoints
    }

    /** One of his attacks of [type] for [damage] (before the player's prayer), as the combat script reports it. */
    private fun GameTestScope.attack(g: Npc, type: HitType, damage: Int) {
        eventBus.publish(NpcAttackHitEvent(g, player, type, damage, damage > 0))
    }

    private fun GameTestScope.boulder(g: Npc) {
        val event = BossHookEvent(g, player, DemonicGorillaScript.BOULDER_HOOK)
        eventBus.publish(event)
        check(event.answered) { "gorilla_boulder wasn't answered" }
    }

    private fun GameTestScope.pray(style: HitType) {
        VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, if (style == HitType.Melee) 1 else 0)
        VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, if (style == HitType.Ranged) 1 else 0)
        VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, if (style == HitType.Magic) 1 else 0)
    }

    /** The player clicks him (an interaction with him), as a player attacking him has. */
    private fun GameTestScope.opNpc2Interaction(g: Npc) {
        player.opNpc2(g)
        advance(ticks = 1)
        check(player.interaction != null) { "the click didn't start an interaction" }
    }

    private fun GameTestScope.setUp(name: String): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT.translate(-6, 0))
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = 10)
        val g = spawnNpc(SPOT, npcTypes.values.first { it.internalName == name })
        g.infoProtocol = ObservedNpcInfo
        advance(ticks = 1)
        return g
    }

    private fun GameTestScope.state(g: Npc): String {
        val p = script().prayerSwitch
        return "gorilla ${g.type.internalName} as ${g.visType.internalName} hp=${g.hitpoints} prays=${p.protecting(g)} " +
            "hits=${p.hits(g)} taken=${p.taken(g)} style=${script().style(g)} misses=${script().misses(g)}; " +
            "player hp=${player.hitpoints} at ${player.coords}"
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
        /** In the Crash Site Cavern's range of pins (the Wiki's 2072-2157, 5641-5681). */
        val SPOT = CoordGrid(2110, 5660)
        const val PLAYER_HP = 99
        /** The cache's prayer overhead sprites (BossPrayerSwitch's PRAYER_HEAD_ICONS). */
        const val PRAYER_ICONS = 440
        const val HIT_TICKS = 2
        /** His cache respawn (100) and room to spare. */
        const val RESPAWN_WAIT = 150
        /** One hp, a 99 player's punches: room for misses. */
        const val KILL_TICKS = 100
        /** His death animation and the drop. */
        const val DROP_TICKS = 15
        /** The player's distance from his 2x2, west. */
        const val AFAR = 6
        /** Up to three of his attacks (every 5 ticks), with room for misses. */
        const val AFAR_WAIT = 40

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
                DemonicGorillaScript::class,
            )
    }
}
