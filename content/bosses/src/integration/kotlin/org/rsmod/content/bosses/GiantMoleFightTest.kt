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
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.giantmole.GiantMoleScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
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
 * Fights the Giant Mole with the real combat scripts (Normal difficulty = exact Wiki stats): the
 * player's Attack op starts the fight, the mole's melee hits land, the auto protection prayer turns
 * Protect from Melee on and then blocks every hit, and a kill rolls her Wiki drop table (big bones,
 * a mole claw and mole skin always drop).
 */
@Execution(ExecutionMode.SAME_THREAD)
class GiantMoleFightTest {
    class Deps @Inject constructor(val objRepo: ObjRepository, val varpTypes: org.rsmod.game.type.varp.VarpTypeList)

    @Test
    fun GameTestState.`the mole hits back when auto-prayer is off`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val mole = setUp(autoPrayer = false)
            player.opNpc2(mole)
            advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = FIGHT_TICKS) {
                "the Giant Mole never damaged the player; ${state(mole)}"
            }
        }

    @Test
    fun GameTestState.`auto protection prayer turns on and blocks her melee`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val mole = setUp(autoPrayer = true)
            player.opNpc2(mole)
            advanceUntil({ player.vars[varbits.protect_from_melee] == 1 }, timeoutTicks = FIGHT_TICKS) {
                "auto-prayer never turned Protect from Melee on; ${state(mole)}"
            }
            val hp = player.hitpoints
            advance(ticks = FIGHT_TICKS)
            assertTrue(player.vars[varbits.protect_from_melee] == 1) { "the prayer went off; ${state(mole)}" }
            assertTrue(player.hitpoints == hp) { "melee hits got through Protect from Melee ($hp -> ${player.hitpoints}); ${state(mole)}" }
        }

    @Test
    fun GameTestState.`killing her rolls the Wiki drop table and counts the kill`() =
        // With the arena (BossRewards filter) and the collection log loaded: the world-spawned
        // mole (spawn_mode world) still gets her drops and kill count.
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class, CollectionLogScript::class) { deps ->
            val mole = setUp(autoPrayer = true)
            for (stat in listOf(stats.attack, stats.strength)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            // Below 5% she can't burrow: one landed hit kills her.
            mole.hitpoints = 1
            val spot = mole.coords
            player.opNpc2(mole)
            val drops = setOf("big_bones", "mole_claw", "mole_skin")
            advanceUntil({ droppedAt(deps, spot).containsAll(drops) }, timeoutTicks = KILL_TICKS) {
                "no Giant Mole loot at $spot: ${droppedAt(deps, spot)}; ${state(mole)}"
            }
            assertTrue(player.collectionLog.kills["giant mole"] == 1) {
                "Giant Mole kill count not +1: ${player.collectionLog.kills}"
            }
            // The Summary tab's "Collections Logged" reads collection_count_highscores (client
            // script 3310), not collection_count (Ryan 12-06: 0/1742 with 9 items logged).
            fun varp(name: String) = player.vars[deps.varpTypes.types.values.first { it.internalName == name }]
            val logged = varp("collection_count")
            assertTrue(logged >= 2 && varp("collection_count_highscores") == logged) {
                "collection_count=$logged collection_count_highscores=${varp("collection_count_highscores")} " +
                    "log=${player.collectionLog.obtained}"
            }
        }

    private fun GameTestScope.setUp(autoPrayer: Boolean): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(autoPrayer)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        // Past the single-way combat delay on a fresh map clock.
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "mole_giant" }
        val mole = spawnNpc(player.coords.translate(-type.size, 0), type)
        mole.infoProtocol = ObservedNpcInfo
        return mole
    }

    private fun GameTestScope.droppedAt(deps: Deps, spot: CoordGrid): Set<String> {
        val names = HashSet<String>()
        for (dx in -1..3) for (dz in -1..3) {
            for (obj in deps.objRepo.findAll(spot.translate(dx, dz))) {
                // "Noted combat drops" (on by default) spawns the noted form.
                objTypes[obj].internalName?.removePrefix("cert_")?.let(names::add)
            }
        }
        return names
    }

    private fun GameTestScope.state(mole: Npc): String =
        "player hp=${player.hitpoints} prayer=${player.vars[varbits.protect_from_melee]} " +
            "mole hp=${mole.hitpoints} at ${mole.coords} interaction=${player.interaction}"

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
        /** Off the real map: the test allocates empty, walkable zones. */
        val SPOT = CoordGrid(6400, 6400)
        const val PLAYER_HP = 99
        const val FIGHT_TICKS = 30
        const val KILL_TICKS = 60

        /** The combat scripts are internal to api:combat:combat-scripts; load them by name. */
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
                GiantMoleScript::class,
            )
    }
}
