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
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.muspah.MuspahNpcEditor
import org.rsmod.content.bosses.muspah.PhantomMuspahScript
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * rsmod-backlog#1626 item 1b: Phantom Muspah fights a player anywhere on his lair's floor, in each form. His arena's spawn
 * as PhantomMuspahFightTest's enter(), left to act; the player attacks nothing and only his hunt starts the fight.
 * Every hit he queues on the player (after prayer) is printed as MUSPAH with its form, the tile he stood on and the gap.
 * Before (focused 52421726391): nothing on the landing, far west or far south-west in 60 ticks, any form.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MuspahReachFightTest {
    class Deps @Inject constructor(val npcs: NpcList, val collision: CollisionFlagMap, val lines: RayCastValidator)

    @Test
    fun GameTestState.`muspah's chase and hunt reach his whole lair in every form`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) {
            // His lair's reach (LAIR_REACH: the arena's farthest open tile with a line to him, checked below).
            val far = MuspahNpcEditor.LAIR_REACH
            for (name in FORMS) {
                val type = npcTypes.values.first { it.internalName == name }
                println("MUSPAH type $name: maxRange=${type.maxRange} attackRange=${type.attackRange} huntRange=${type.huntRange} lair=$far")
                check(type.maxRange + type.attackRange == far) { "$name: chase ${type.maxRange} + ${type.attackRange} vs his lair's $far" }
                check(type.huntRange == far) { "$name: hunt ${type.huntRange} vs his lair's $far" }
            }
        }

    @Test
    fun GameTestState.`muspah attacks a player beside him (the control)`() =
        fight("ranged beside", CoordGrid(2847, 4255), PhantomMuspahScript.State.Ranged)

    @Test
    fun GameTestState.`muspah in ranged form fights a player on the entry landing`() =
        fight("ranged landing", LANDING, PhantomMuspahScript.State.Ranged)

    @Test
    fun GameTestState.`muspah in ranged form fights a player in the far west`() =
        fight("ranged far west", CoordGrid(2838, 4258), PhantomMuspahScript.State.Ranged)

    @Test
    fun GameTestState.`muspah in ranged form fights a player in the far south-west`() =
        fight("ranged far south-west", CoordGrid(2837, 4249), PhantomMuspahScript.State.Ranged)

    @Test
    fun GameTestState.`muspah in melee form comes for a player on the entry landing`() =
        fight("melee landing", LANDING, PhantomMuspahScript.State.Melee)

    @Test
    fun GameTestState.`muspah keeps on a player on the entry landing after a form change`() =
        fight("ranged then melee landing", LANDING, PhantomMuspahScript.State.Ranged, then = PhantomMuspahScript.State.Melee)

    @Test
    fun GameTestState.`muspah shielded fights a player on the entry landing`() =
        fight("shielded landing", LANDING, PhantomMuspahScript.State.Shielded)

    @Test
    fun GameTestState.`no tile outside muspah's arena in his chase reach has a line to him`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            clear(deps)
            val reach = MuspahNpcEditor.LAIR_REACH
            // His arena's area (the spec): its walkable tiles are his lair. Its farthest open tile with a line to him is
            // his reach, exactly (focused 52427592203: 14 off his spawn tile).
            val arena = BossSpecLoader.load("phantom_muspah").arena
            val sw = checkNotNull(arena.southWest)
            val ne = checkNotNull(arena.northEast)
            val open = ArrayList<CoordGrid>()
            var farthest = 0
            for (x in sw.x..ne.x) for (z in sw.z..ne.z) {
                if (!deps.collision.isZoneAllocated(x, z, SPAWN.level)) continue
                if ((deps.collision[x, z, SPAWN.level] and CollisionFlag.BLOCK_WALK) != 0) continue
                val far = maxOf(kotlin.math.abs(x - SPAWN.x), kotlin.math.abs(z - SPAWN.z))
                if (deps.lines.hasLineOfSight(CoordGrid(x, z, SPAWN.level), SPAWN, destWidth = SIZE, destLength = SIZE)) {
                    farthest = maxOf(farthest, far)
                }
            }
            println("MUSPAH his arena's farthest open tile with a line to him: $farthest off his spawn tile")
            check(farthest == reach) { "his arena's farthest open tile with a line to him is $farthest off, his reach $reach" }
            for (x in SPAWN.x - reach..SPAWN.x + reach) for (z in SPAWN.z - reach..SPAWN.z + reach) {
                if (x in sw.x..ne.x && z in sw.z..ne.z) continue
                if (!deps.collision.isZoneAllocated(x, z, SPAWN.level)) continue
                if ((deps.collision[x, z, SPAWN.level] and CollisionFlag.BLOCK_WALK) != 0) continue
                val c = CoordGrid(x, z, SPAWN.level)
                if (!deps.lines.hasLineOfSight(c, SPAWN, destWidth = SIZE, destLength = SIZE)) continue
                open += c
            }
            println("MUSPAH outside his arena within $reach: ${open.size} open with a line to him: ${open.take(20).joinToString { "${it.x},${it.z}" }}")
            check(open.isEmpty()) { "tiles outside his arena a player can fight him from: ${open.take(20)}" }
        }

    /** No npc or player of an earlier world still standing in his lair's flags (one map per JVM). */
    private fun GameTestScope.clear(deps: Deps) {
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        for (x in SPAWN.x - 24 until SPAWN.x + 32) for (z in SPAWN.z - 24 until SPAWN.z + 32) {
            deps.collision.remove(x, z, SPAWN.level, CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS)
        }
    }

    /** He is put in [form] (and, [then], after 10 ticks in [then]); the player at [aim] must be attacked. */
    private fun GameTestState.fight(
        name: String,
        aim: CoordGrid,
        form: PhantomMuspahScript.State,
        then: PhantomMuspahScript.State? = null,
    ) =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            clear(deps)
            player.setBossDifficulty(BossDifficulty.Normal)
            player.setBossAutoPrayer(false)
            player.setBaseLevel(stats.hitpoints, 99)
            player.setCurrentLevel(stats.hitpoints, 99)
            advance(ticks = 10)
            val stand = walkableNear(deps, aim)
            player.placeAt(stand)
            BossArenas.enter(player, PhantomMuspahScript.KEY)
            player.placeAt(stand)
            val boss =
                checkNotNull(deps.npcs.firstOrNull { it.type.internalName == PhantomMuspahScript.MAIN && it.isSlotAssigned && it.hitpoints > 0 }) {
                    "no Muspah spawned"
                }
            boss.infoProtocol = ObservedNpcInfo
            val script = checkNotNull(PhantomMuspahScript.live) { "Muspah's script not booted" }
            script.force(boss, form)
            val queued = Queued(player)
            val old = CombatHooks.listener
            CombatHooks.listener = queued
            val lines = ArrayList<String>()
            try {
                repeat(TICKS) { t ->
                    val before = queued.hits.size
                    if (then != null && t == 10) script.force(boss, then)
                    advance()
                    player.setCurrentLevel(stats.hitpoints, 99)
                    player.setCurrentLevel(stats.prayer, 99)
                    for (h in queued.hits.drop(before)) {
                        lines += "t=$t ${h.type} ${h.damage} [${PhantomMuspahScript.live?.fightOf(boss)?.state}] from ${boss.coords.x},${boss.coords.z} gap ${gap(boss)}"
                    }
                }
            } finally {
                CombatHooks.listener = old
            }
            println("MUSPAH $name player at ${stand.x},${stand.z}: ${lines.size} hits: ${lines.joinToString("; ")}; " +
                "specials ${queued.specials}; end ${tick(boss)}")
            check(lines.isNotEmpty()) { "$name: no attack on the player at ${stand.x},${stand.z} in $TICKS ticks: ${tick(boss)}" }
            if (then != null) {
                val after = queued.hits.size
                check(after > 0 && lines.any { it.contains("[$then]") }) { "$name: no attack after the change to $then: ${lines.joinToString("; ")}" }
            }
        }

    private fun GameTestScope.tick(npc: Npc): String {
        val i = npc.interaction
        val fromSpawn = maxOf(kotlin.math.abs(npc.spawnCoords.x - player.coords.x), kotlin.math.abs(npc.spawnCoords.z - player.coords.z))
        return "mode=${npc.mode} inter=${i?.javaClass?.simpleName} ap=${i?.apRange} type=${npc.type.internalName}/" +
            "${npc.type.attackRange} vis=${npc.visType.internalName}/${npc.visType.attackRange} max=${npc.type.maxRange} " +
            "spawn=${npc.spawnCoords.x},${npc.spawnCoords.z} fromspawn=$fromSpawn at=${npc.coords.x},${npc.coords.z} gap=${gap(npc)} " +
            "state=${PhantomMuspahScript.live?.fightOf(npc)?.state}"
    }

    private fun GameTestScope.gap(npc: Npc): Int {
        val size = npc.visType.size
        val dx = maxOf(npc.coords.x - player.coords.x, player.coords.x - (npc.coords.x + size - 1), 0)
        val dz = maxOf(npc.coords.z - player.coords.z, player.coords.z - (npc.coords.z + size - 1), 0)
        return maxOf(dx, dz)
    }

    private fun walkableNear(deps: Deps, aim: CoordGrid): CoordGrid {
        val candidates =
            (-3..3).flatMap { dx -> (-3..3).map { dz -> aim.translate(dx, dz) } }
                .filter { it.x !in SPAWN.x until SPAWN.x + 5 || it.z !in SPAWN.z until SPAWN.z + 5 }
                .filter { (deps.collision[it.x, it.z, it.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0 }
        return checkNotNull(candidates.minByOrNull { maxOf(kotlin.math.abs(it.x - aim.x), kotlin.math.abs(it.z - aim.z)) }) {
            "no walkable tile within 3 of $aim"
        }
    }

    private class Queued(val player: Player) : CombatListener {
        val hits = ArrayList<Hit>()
        val specials = ArrayList<String>()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target === player && hit.isFromNpc) hits += hit
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {}

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {}

        override fun attackDelay(player: Player, cycles: Int) {}

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
            specials += name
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
        const val SIZE = 5
        /** phantom_muspah.toml arena.spawn: the south-west tile of his 5x5. */
        val SPAWN = CoordGrid(2845, 4256)
        /** The entry's landing (arena.entry land). */
        val LANDING = CoordGrid(2858, 4259)
        val FORMS = listOf("muspah", "muspah_melee", "muspah_teleport", "muspah_soulsplit", "muspah_final")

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
                BossMovesScript::class,
                PhantomMuspahScript::class,
            )
    }
}
