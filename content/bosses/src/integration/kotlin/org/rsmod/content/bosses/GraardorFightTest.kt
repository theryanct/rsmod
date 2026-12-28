@file:OptIn(InternalApi::class)

package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.obj.Obj
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript

/**
 * General Graardor (specs/general_graardor.toml) in his shared chamber, with the real combat scripts and the boss engine,
 * in the chamber's coordinates on an empty test map: three players beside him kill him [KILLS] times in a row. Each kill
 * leaves his always-drop (Wiki: big bones, "Always"), and he comes back on his spawn tile at full hitpoints after his
 * respawn time (Wiki infobox: 150 ticks, from his death's end). Over the kills, his slam (Wiki: "hitting all players in
 * the room") reaches each of the three.
 *
 * His sergeants are not spawned here: their reset with him is GodWarsSharedKeysTest's.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GraardorFightTest {
    class Deps
    @Inject
    constructor(val index: AreaIndex, val npcs: NpcList, val npcRepo: NpcRepository, val objRepo: ObjRepository)

    @Test
    fun GameTestState.`three players kill him twenty times, and each time he drops and comes back`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val fighters = setUp(deps)
            val heard = Slams()
            val previous = CombatHooks.listener
            CombatHooks.listener = heard
            try {
                repeat(KILLS) { kill -> killOnce(deps, fighters, kill + 1) }
            } finally {
                CombatHooks.listener = previous
            }
            for (p in fighters) check((heard.slams[p] ?: 0) > 0) { "${p.coords} was never slammed in $KILLS kills: ${heard.slams.values}" }
        }

    /** One kill: the three attack until he falls, his death plays out, then the bones and his respawn are checked. */
    private fun GameTestScope.killOnce(deps: Deps, fighters: List<Player>, kill: Int) {
        val boss = boss(deps) ?: error("kill $kill: he isn't in the world")
        check(boss.coords == SPAWN && boss.hitpoints == boss.baseHitpointsLvl) {
            "kill $kill: he starts at ${boss.coords} with ${boss.hitpoints}/${boss.baseHitpointsLvl}"
        }
        val before = bones(deps)
        var ticks = 0
        while (boss.isVisible && boss.hitpoints > 0) {
            check(ticks < KILL_TIMEOUT) { "kill $kill: not dead after $ticks ticks, ${boss.hitpoints} left" }
            for (p in fighters) {
                // Food: back to full each tick (his 60 and the 35 slam can't take 99 in one tick).
                p.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                if (ticks % REENGAGE == 0) p.opNpc2(boss)
            }
            advance(ticks = 1)
            ticks++
        }
        check(boss.hitpoints <= 0) { "kill $kill: the fight ended with him alive (${boss.hitpoints})" }
        // A world npc's death hides him until his respawn (NpcRepository.despawn); he keeps his slot.
        advanceUntil({ !boss.isVisible }, timeoutTicks = DEATH_TICKS) { "kill $kill: his death didn't end" }
        val after = bones(deps)
        check(after.any { (obj, n) -> n > (before[obj] ?: 0) }) { "kill $kill: no new big bones in his room (${after.values}, ${before.values} before)" }
        var gone = 0
        while (!boss.isVisible) {
            check(gone <= RESPAWN + SLACK) { "kill $kill: not back $gone ticks after his death" }
            advance(ticks = 1)
            gone++
        }
        check(gone >= RESPAWN) { "kill $kill: back after $gone ticks, under $RESPAWN" }
        println("GRAARDOR-KILL $kill: $ticks ticks, back after $gone ticks")
    }

    /** Big bones on the floor of his chamber, noted or not. */
    private fun GameTestScope.bones(deps: Deps): Map<Obj, Int> =
        // Test players have "Noted combat drops" on (PlayerFeatures.NotedDrops, default on), so NpcDeath places the
        // noted form (focused 52386206269: cert_big_bones on his tile).
        // A pile that wasn't there before the kill, or one with more in it: noted drops stack, and a drop lasts
        // lootdrop_duration (200 ticks), so kill 1's pile goes while kill 2 is fought (focused 52395257064: 1, 1 before).
        ROOM_X.flatMap { x ->
            ROOM_Z.flatMap { z -> deps.objRepo.findAll(CoordGrid(x, z, SPAWN.level)).filter { objTypes[it].internalName in BIG_BONES } }
        }.associateWith { it.count }

    private fun boss(deps: Deps): Npc? = deps.npcs.firstOrNull { it.type.internalName == GRAARDOR && it.isVisible }

    private fun GameTestScope.setUp(deps: Deps): List<Player> {
        for (dx in -16..16 step 8) for (dz in -16..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        // His chamber is multi-combat on the live map; the test map has no areas.
        val zones = HashSet<ZoneKey>()
        for (x in ROOM_X step 8) for (z in ROOM_Z step 8) zones += ZoneKey.from(CoordGrid(x, z, SPAWN.level))
        for (zone in zones) deps.index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
        val fighters = listOf(player) + SIDES.drop(1).map { registerPlayer(it) }
        for ((p, at) in fighters.zip(SIDES)) ready(p, at)
        // Past the fresh clock's 8 ticks in which a player counts as in combat (as the other boss fight tests wait).
        advance(ticks = CLOCK_WARMUP)
        val boss = Npc(npcTypes.values.first { it.internalName == GRAARDOR }, SPAWN)
        // A world spawn: he respawns (NpcRepository.add with no end).
        deps.npcRepo.add(boss, Int.MAX_VALUE)
        advance(ticks = 1)
        return fighters
    }

    private fun GameTestScope.ready(p: Player, at: CoordGrid) {
        p.placeAt(at)
        p.setBossDifficulty(BossDifficulty.Normal)
        p.setBossAutoPrayer(false)
        for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints)) {
            p.setBaseLevel(stat, PLAYER_HP)
            p.setCurrentLevel(stat, PLAYER_HP)
        }
        p.worn[Wearpos.RightHand.slot] = InvObj(objTypes.values.first { it.internalName == "abyssal_whip" })
    }

    /** His slam's hits at each player (a ranged hit from him). */
    private class Slams : CombatListener {
        val slams = HashMap<Player, Int>()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target is Player && hit.isFromNpc && hit.type == HitType.Ranged) slams[target] = (slams[target] ?: 0) + 1
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit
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
        const val GRAARDOR = "godwars_bandos_avatar"
        val BIG_BONES = setOf("big_bones", "cert_big_bones")
        const val KILLS = 20
        /** Wiki infobox "respawn = 150", from his death's end (spec respawn_ticks). */
        const val RESPAWN = 150
        /** Not sourced: the ticks between his hiding and the respawn's showing that the count may add (KrakenFightTest
         * reads its Wiki range the same way, from the tick he went). */
        const val SLACK = 2
        const val PLAYER_HP = 99
        const val REENGAGE = 4
        const val KILL_TIMEOUT = 1500
        /** His death played out well within this. */
        const val DEATH_TICKS = 20
        /** Past isInPvpCombat's 8 ticks from clock 0 (CorporealBeastFightTest waits 10 the same way). */
        const val CLOCK_WARMUP = 10
        /** His Wiki pin, his south-west tile (spec arena.spawn), on level 2. */
        val SPAWN = CoordGrid(2872, 5358, 2)
        /** Beside him (he is 4 by 4): west, east and south, all in his chamber (x 2864-2876, z 5351-5369). */
        val SIDES = listOf(CoordGrid(2871, 5359, 2), CoordGrid(2876, 5360, 2), CoordGrid(2873, 5357, 2))
        val ROOM_X = 2864..2876
        val ROOM_Z = 5351..5369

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
