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
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.skotizo.SkotizoFight
import org.rsmod.content.bosses.skotizo.SkotizoScript
import org.rsmod.content.bosses.tormenteddemon.TormentedDemonScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * rsmod-backlog#1626: bosses whose ranged or magic attacks must reach a player who isn't beside them. The player stands
 * 5 tiles off on open ground (no map here), attacking nothing, hitpoints refilled each tick so the count isn't cut short;
 * every attack that lands is counted as from range (more than a tile between them) or beside. Each prints REACH-PROOF
 * with those counts and the damage by style.
 * - Skotizo (Wiki "Skotizo/Strategies"): rangers "remain outside Skotizo's melee range and maintain Protect from Magic".
 * - The Tormented Demon keeps a style until his fire bomb (TormentedDemonScript). Wiki "Tormented Demon": "If they cannot
 *   reach the player when attempting to melee, they will instead randomly fire magic and ranged attacks"; Strategies:
 *   "If it approaches the player, it will use melee." So in melee he walks up, out of reach he switches, and in magic or
 *   ranged he fires from where he is, but not through a wall.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BossReachProofTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions, val collision: CollisionFlagMap)

    @Test
    fun GameTestState.`skotizo casts at a player out of his melee range`() =
        runInjectedGameTest(Deps::class, FightModule, *SKOTIZO_SCRIPTS) { deps ->
            val bare = watch("skotizo", null, TICKS) { skotizo(deps) }
            check(bare.far > 0) { "Skotizo never attacked from range: $bare" }
        }

    @Test
    fun GameTestState.`skotizo attacks a player beside him (the control)`() =
        runInjectedGameTest(Deps::class, FightModule, *SKOTIZO_SCRIPTS) { deps ->
            val seen = watch("skotizo beside", null, TICKS) { skotizo(deps, beside = true) }
            check(seen.near > 0) { "Skotizo never attacked a player beside him: the setup starts no fight: $seen" }
        }

    @Test
    fun GameTestState.`protect from magic stops skotizo's magic at range`() =
        runInjectedGameTest(Deps::class, FightModule, *SKOTIZO_SCRIPTS) { deps ->
            val prayed = watch("skotizo", varbits.protect_from_magic, TICKS) { skotizo(deps) }
            check(prayed.far > 0 && prayed.farDamage(HitType.Magic) == 0) { "Protect from Magic at range: $prayed" }
        }

    @Test
    fun GameTestState.`the demon in magic keeps casting at a player 5 tiles off`() =
        runInjectedGameTest(Deps::class, FightModule, *TD_SCRIPTS) { deps ->
            val seen = watch("tormented_demon in magic", null, TD_TICKS) { demon(deps, HitType.Magic) }
            check(seen.far > 0) { "he never cast from range: $seen" }
            check(td().style(seen.npc) == HitType.Magic) { "his style changed without a bomb: ${td().style(seen.npc)}; $seen" }
        }

    @Test
    fun GameTestState.`the demon in melee attacks a player beside him (the control)`() =
        runInjectedGameTest(Deps::class, FightModule, *TD_SCRIPTS) { deps ->
            val seen = watch("tormented_demon in melee beside", null, TD_TICKS) { demon(deps, HitType.Melee, beside = true) }
            check(seen.near > 0) { "the demon never attacked a player beside him: the setup starts no fight: $seen" }
        }

    @Test
    fun GameTestState.`the demon in melee walks up to a player 5 tiles off and stays in melee`() =
        runInjectedGameTest(Deps::class, FightModule, *TD_SCRIPTS) { deps ->
            val seen = watch("tormented_demon in melee", null, TD_TICKS) { demon(deps, HitType.Melee) }
            check(seen.far == 0 && seen.near > 0) { "not walked up and swung: $seen" }
            check(td().style(seen.npc) == HitType.Melee) { "switched while he could reach: ${td().style(seen.npc)}; $seen" }
        }

    @Test
    fun GameTestState.`the demon in melee who can't reach the player switches and fires over the fence`() =
        runInjectedGameTest(Deps::class, FightModule, *TD_SCRIPTS) { deps ->
            // A fence all round the player: no tile beside them to stand on, nothing in the way of a cast.
            val seen = watch("tormented_demon fenced off", null, TD_TICKS) { demon(deps, HitType.Melee, ring = 1, flags = CollisionFlag.LOC) }
            check(td().style(seen.npc) != HitType.Melee) { "still in melee, out of reach: $seen" }
            check(seen.far > 0) { "switched but never fired from range: $seen" }
        }

    @Test
    fun GameTestState.`the demon in magic doesn't cast through a wall`() =
        runInjectedGameTest(Deps::class, FightModule, *TD_SCRIPTS) { deps ->
            // A wall all round the player, two tiles out: he can neither see nor reach them.
            val seen = watch("tormented_demon walled off", null, TD_TICKS) {
                demon(deps, HitType.Magic, ring = 2, flags = CollisionFlag.LOC or CollisionFlag.LOC_PROJ_BLOCKER)
            }
            check(seen.far == 0 && seen.near == 0) { "an attack through the wall: $seen" }
        }

    private class Watched(val npc: Npc, val name: String, val prayer: String, val ticks: Int, val far: Int, val near: Int, val hits: List<Pair<Boolean, NpcAttackHitEvent>>) {
        fun farDamage(type: HitType): Int = hits.filter { it.first && it.second.type == type }.sumOf { it.second.damage }

        override fun toString(): String {
            val damage = hits.sumOf { it.second.damage }
            val byType = hits.groupBy { it.second.type }.map { (t, l) -> "$t ${l.size} for ${l.sumOf { it.second.damage }}" }
            return "$name ($prayer): $far attacks from range, $near beside, $damage damage in $ticks ticks (${byType.joinToString()})"
        }
    }

    /** [boss] starts a fight against the player; [prayer] kept on throughout, if any. */
    private fun GameTestScope.watch(name: String, prayer: VarBitType?, ticks: Int, boss: GameTestScope.() -> Npc): Watched {
        Recorder.hits.clear()
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.hitpoints, 99)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        for (v in listOf(varbits.protect_from_magic, varbits.protect_from_missiles, varbits.protect_from_melee)) {
            VarPlayerIntMapSetter.set(player, v, if (v == prayer) 1 else 0)
        }
        val npc = boss()
        val hits = ArrayList<Pair<Boolean, NpcAttackHitEvent>>()
        repeat(ticks) {
            val before = Recorder.hits.size
            advance()
            player.setCurrentLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.prayer, 99)
            for (e in Recorder.hits.drop(before)) if (e.npc === npc) hits += (gap(npc) > 1) to e
        }
        val watched = Watched(npc, name, prayer?.internalName ?: "no prayer", ticks, hits.count { it.first }, hits.count { !it.first }, hits)
        println("REACH-PROOF $watched")
        return watched
    }

    /** Tiles between the player and the nearest tile of [npc]'s footprint (1: beside him). */
    private fun GameTestScope.gap(npc: Npc): Int {
        val size = npc.type.size
        val dx = maxOf(npc.coords.x - player.coords.x, player.coords.x - (npc.coords.x + size - 1), 0)
        val dz = maxOf(npc.coords.z - player.coords.z, player.coords.z - (npc.coords.z + size - 1), 0)
        return maxOf(dx, dz)
    }

    /* Skotizo: as SkotizoFightTest, the altar's entry (spawn_mode on_entry) adopted by hand. */

    private fun GameTestScope.skotizo(deps: Deps, beside: Boolean = false): Npc {
        SkotizoFight.reset()
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SKOTIZO_SPAWN.translate(dx, dz))
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == "cata_boss" }
        val boss = spawnNpc(SKOTIZO_SPAWN.translate(-type.size, 0), type)
        // A test world shows npcs to nobody, and an npc nobody sees does nothing (NpcInfoProtocol.isActive): as
        // SkotizoFightTest's. Without it the first run (focused 52388080648) measured no attack at all.
        boss.infoProtocol = ObservedNpcInfo
        BossArenas.adopt(boss)
        // 5 tiles east of his footprint (x SPAWN-size .. SPAWN-1), or on the tile beside it.
        player.placeAt(SKOTIZO_SPAWN.translate(if (beside) 0 else 4, 0))
        boss.opPlayer2(player, deps.ai)
        return boss
    }

    /* The Tormented Demon: as TormentedDemonFightTest, his style set as if his first attack had been one. */

    private fun td(): TormentedDemonScript = checkNotNull(TormentedDemonScript.live) { "TD script not booted" }

    /** The player 5 tiles west of his 3x3; with [ring] > 0, tiles of [flags] all round the player [ring] tiles out. */
    private fun GameTestScope.demon(deps: Deps, style: HitType, ring: Int = 0, flags: Int = 0, beside: Boolean = false): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(TD_SPOT.translate(dx, dz))
        val stand = TD_SPOT.translate(if (beside) -1 else -5, 1)
        player.placeAt(stand)
        if (ring > 0) {
            for (dx in -ring..ring) for (dz in -ring..ring) {
                if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) != ring) continue
                val c = stand.translate(dx, dz)
                deps.collision.add(c.x, c.z, c.level, flags)
            }
        }
        advance(ticks = 10)
        val demon = spawnNpc(TD_SPOT, npcTypes.values.first { it.internalName == "tormented_demon_1" })
        demon.infoProtocol = ObservedNpcInfo
        advance(ticks = 1)
        td().startFight(demon, style)
        demon.opPlayer2(player, deps.ai)
        return demon
    }

    /** Every attack's hit (NvPCombat's NpcAttackHitEvent). */
    class Recorder : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<NpcAttackHitEvent> { hits += this }
        }

        companion object {
            val hits = ArrayList<NpcAttackHitEvent>()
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
        const val TICKS = 60
        /** Five of his attacks at speed 6, well before his 10th (the fire bomb, which changes his style). */
        const val TD_TICKS = 36
        /** SkotizoFightTest's spawn tile (he stands west of it). */
        val SKOTIZO_SPAWN = CoordGrid(2271, 5661, 0)
        /** TormentedDemonFightTest's spot in the Ancient Guthixian Temple's range of pins. */
        val TD_SPOT = CoordGrid(4100, 4400)

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.$name").kotlin as KClass<out PluginScript>

        val BASE: Array<KClass<out PluginScript>> =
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
                Recorder::class,
            )
        val SKOTIZO_SCRIPTS: Array<KClass<out PluginScript>> = BASE + SkotizoScript::class
        val TD_SCRIPTS: Array<KClass<out PluginScript>> = BASE + arrayOf(BossSpecEngineScript::class, TormentedDemonScript::class)
    }
}
