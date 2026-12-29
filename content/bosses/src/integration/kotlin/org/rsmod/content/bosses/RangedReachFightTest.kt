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
import org.rsmod.api.config.refs.huntmodes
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
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.skotizo.SkotizoFight
import org.rsmod.content.bosses.skotizo.SkotizoScript
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * rsmod-backlog#1626, item 1a: Skotizo's magic reaches a player who isn't beside him (the Tormented Demon's part waits:
 * his diagonal melee is open, #1626). The player attacks nothing, hitpoints refilled each tick so the count isn't cut short; every hit he queues on
 * the player is counted, with the damage it will deal (CombatHooks.hitQueued: after the player's prayer, as
 * BossFightLog; NpcAttackHitEvent carries the roll before it), as from range (more than a tile between them) or
 * beside, with the tile he stood on for his first. Each case prints REACH with those counts and the damage by style.
 * - Skotizo, in his real lair from his live spawn tile (arena.spawn): Wiki "Skotizo/Strategies": rangers "remain outside
 *   Skotizo's melee range and maintain Protect from Magic"; he "tends to prefer using melee while in melee distance".
 *   His infobox: aggressive. So he casts from range, swings only beside the player, fights anywhere in his lair.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RangedReachFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions, val collision: CollisionFlagMap, val lines: RayCastValidator)

    /* Skotizo */

    @Test
    fun GameTestState.`skotizo's chase and hunt reach his whole lair and no farther`() =
        runInjectedGameTest(Deps::class, FightModule, *SKOTIZO_SCRIPTS) {
            val type = npcTypes.values.first { it.internalName == "cata_boss" }
            val arena = BossSpecLoader.load("skotizo").arena
            val sw = checkNotNull(arena.southWest)
            val ne = checkNotNull(arena.northEast)
            val far = maxOf(SKOTIZO_SPAWN.x - sw.x, ne.x - SKOTIZO_SPAWN.x, SKOTIZO_SPAWN.z - sw.z, ne.z - SKOTIZO_SPAWN.z)
            println("REACH skotizo type: maxRange=${type.maxRange} attackRange=${type.attackRange} huntRange=${type.huntRange} lair=$far")
            check(type.attackRange == 10) { "npc_hybrid's reach not on him: ${type.attackRange}" }
            check(type.maxRange + type.attackRange == far) { "chase ${type.maxRange} + ${type.attackRange} vs the lair's $far" }
            check(type.huntRange == far) { "hunt ${type.huntRange} vs the lair's $far" }
        }

    @Test
    fun GameTestState.`no tile outside skotizo's lair in his chase reach has a line to him`() =
        runInjectedGameTest(Deps::class, FightModule, *SKOTIZO_SCRIPTS) { deps ->
            // His chase reach (maxRange + attackRange, from his spawn tile) is the lair's farthest side, so it passes the
            // lair's box on its nearer sides (review of 5aac63ee2: 2 in the west, 5 in the south). A player there
            // would keep him fighting outside his lair only if they could stand there with a line to him.
            clearLeftovers(deps, SKOTIZO_SPAWN, 24)
            val type = npcTypes.values.first { it.internalName == "cata_boss" }
            val arena = BossSpecLoader.load("skotizo").arena
            val sw = checkNotNull(arena.southWest)
            val ne = checkNotNull(arena.northEast)
            val reach = type.maxRange + type.attackRange
            val open = ArrayList<CoordGrid>()
            var outside = 0
            for (x in SKOTIZO_SPAWN.x - reach..SKOTIZO_SPAWN.x + reach) for (z in SKOTIZO_SPAWN.z - reach..SKOTIZO_SPAWN.z + reach) {
                if (x in sw.x..ne.x && z in sw.z..ne.z) continue
                outside++
                val c = CoordGrid(x, z, SKOTIZO_SPAWN.level)
                if (!deps.collision.isZoneAllocated(x, z, c.level)) continue
                if ((deps.collision[x, z, c.level] and CollisionFlag.BLOCK_WALK) != 0) continue
                if (!deps.lines.hasLineOfSight(c, SKOTIZO_SPAWN, destWidth = SIZE, destLength = SIZE)) continue
                open += c
            }
            println("REACH skotizo outside his lair within $reach: $outside tiles, ${open.size} open with a line to him: " +
                open.take(20).joinToString { "${it.x},${it.z}" })
            check(open.isEmpty()) { "tiles outside his lair a player can fight him from: ${open.take(20)}" }
        }

    @Test
    fun GameTestState.`skotizo attacks a player beside him (the control)`() =
        runInjectedGameTest(Deps::class, FightModule, *SKOTIZO_SCRIPTS) { deps ->
            val seen = watch("skotizo beside", null, TICKS) { skotizo(deps, BESIDE) }
            check(seen.near > 0) { "Skotizo never attacked a player beside him: the setup starts no fight: $seen" }
            check(seen.near(HitType.Melee) > 0) { "never his melee beside the player: $seen" }
        }

    @Test
    fun GameTestState.`skotizo casts at a player out of his melee range and never swings from there`() =
        runInjectedGameTest(Deps::class, FightModule, *SKOTIZO_SCRIPTS) { deps ->
            val seen = watch("skotizo at range", null, TICKS) { skotizo(deps, FIVE_OFF) }
            check(seen.far(HitType.Magic) > 0) { "Skotizo never cast from range: $seen" }
            check(seen.far(HitType.Melee) == 0) { "a melee hit from more than a tile: $seen" }
        }

    @Test
    fun GameTestState.`protect from magic stops skotizo's magic at range`() =
        runInjectedGameTest(Deps::class, FightModule, *SKOTIZO_SCRIPTS) { deps ->
            val seen = watch("skotizo at range", varbits.protect_from_magic, TICKS) { skotizo(deps, FIVE_OFF) }
            check(seen.far(HitType.Magic) > 0) { "no cast to stop: $seen" }
            check(seen.damage(HitType.Magic) == 0) { "magic damage through Protect from Magic: $seen" }
            check(seen.far(HitType.Melee) == 0) { "a melee hit from more than a tile: $seen" }
        }

    @Test
    fun GameTestState.`protect from melee stops skotizo's melee beside him`() =
        runInjectedGameTest(Deps::class, FightModule, *SKOTIZO_SCRIPTS) { deps ->
            val seen = watch("skotizo beside", varbits.protect_from_melee, TICKS) { skotizo(deps, BESIDE) }
            check(seen.near(HitType.Melee) > 0) { "no swing to stop: $seen" }
            check(seen.damage(HitType.Melee) == 0) { "melee damage through Protect from Melee: $seen" }
        }

    @Test
    fun GameTestState.`skotizo comes for a player on the altar's landing`() =
        runInjectedGameTest(Deps::class, FightModule, *SKOTIZO_SCRIPTS) { deps ->
            val type = npcTypes.values.first { it.internalName == "cata_boss" }
            // As the live server's WikiAggression (aggressive_npcs.tsv: cata_boss melee), with his own hunt range.
            NpcHuntRules.setHunt(type.id, huntmodes.constant_melee.id, type.huntRange)
            try {
                val seen = watch("skotizo hunts the landing", null, TICKS) { skotizo(deps, LANDING, attack = false) }
                check(seen.hits.isNotEmpty()) { "he never came for a player on the landing: $seen" }
            } finally {
                NpcHuntRules.clearHunt(type.id)
            }
        }

    @Test
    fun GameTestState.`skotizo fights a player in his lair's far south-west`() = cornerCase(0)

    @Test
    fun GameTestState.`skotizo fights a player in his lair's far south-east`() = cornerCase(1)

    @Test
    fun GameTestState.`skotizo fights a player in his lair's far north-west`() = cornerCase(2)

    @Test
    fun GameTestState.`skotizo fights a player in his lair's far north-east`() = cornerCase(3)

    private fun GameTestState.cornerCase(corner: Int) =
        runInjectedGameTest(Deps::class, FightModule, *SKOTIZO_SCRIPTS) { deps ->
            val stand = corner(deps, corner)
            val seen = watch("skotizo corner $corner", null, TICKS) { skotizo(deps, stand) }
            check(seen.hits.isNotEmpty()) { "corner $corner: no attack: $seen" }
            check(seen.far(HitType.Melee) == 0) { "corner $corner: a melee hit from more than a tile: $seen" }
        }

    private class Landed(val far: Boolean, val type: HitType, val damage: Int)

    /** Every npc hit queued on [player], as it will land (one boss in each case's world). */
    private class Queued(val player: Player) : CombatListener {
        val hits = ArrayList<Hit>()

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target === player && hit.isFromNpc) hits += hit
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {}

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {}

        override fun attackDelay(player: Player, cycles: Int) {}

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {}
    }

    private class Watched(
        val npc: Npc,
        val name: String,
        val prayer: String,
        val ticks: Int,
        val stand: CoordGrid,
        val hits: List<Landed>,
        val firstAt: CoordGrid?,
        val firstGap: Int?,
    ) {
        val far: Int get() = hits.count { it.far }
        val near: Int get() = hits.count { !it.far }

        fun far(type: HitType): Int = hits.count { it.far && it.type == type }

        fun near(type: HitType): Int = hits.count { !it.far && it.type == type }

        fun damage(type: HitType): Int = hits.filter { it.type == type }.sumOf { it.damage }

        override fun toString(): String {
            val byType = hits.groupBy { it.type }.map { (t, l) -> "$t ${l.size} for ${l.sumOf { it.damage }}" }
            val first = firstAt?.let { "first from ${it.x},${it.z}, $firstGap off" } ?: "no attack"
            return "$name ($prayer), player at ${stand.x},${stand.z}: $far attacks from range, $near beside, " +
                "${hits.sumOf { it.damage }} damage in $ticks ticks (${byType.joinToString()}); $first"
        }
    }

    /** [boss] starts a fight against the player; [prayer] kept on throughout, if any. */
    private fun GameTestScope.watch(name: String, prayer: VarBitType?, ticks: Int, boss: GameTestScope.() -> Npc): Watched {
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
        val stand = player.coords
        val hits = ArrayList<Landed>()
        var firstAt: CoordGrid? = null
        var firstGap: Int? = null
        val queued = Queued(player)
        val old = CombatHooks.listener
        CombatHooks.listener = queued
        try {
            repeat(ticks) {
                val before = queued.hits.size
                advance()
                player.setCurrentLevel(stats.hitpoints, 99)
                player.setCurrentLevel(stats.prayer, 99)
                for (h in queued.hits.drop(before)) {
                    val gap = gap(npc)
                    if (firstAt == null) {
                        firstAt = npc.coords
                        firstGap = gap
                    }
                    hits += Landed(gap > 1, h.type, h.damage)
                }
            }
        } finally {
            CombatHooks.listener = old
        }
        val watched = Watched(npc, name, prayer?.internalName ?: "no prayer", ticks, stand, hits, firstAt, firstGap)
        println("REACH $watched")
        return watched
    }

    /** Tiles between the player and the nearest tile of [npc]'s footprint (1: beside him). */
    private fun GameTestScope.gap(npc: Npc): Int {
        val size = npc.type.size
        val dx = maxOf(npc.coords.x - player.coords.x, player.coords.x - (npc.coords.x + size - 1), 0)
        val dz = maxOf(npc.coords.z - player.coords.z, player.coords.z - (npc.coords.z + size - 1), 0)
        return maxOf(dx, dz)
    }

    /** No npc or player of an earlier world still standing in [zones]' flags (one map per JVM; rsmod-backlog#1638). */
    private fun GameTestScope.clearLeftovers(deps: Deps, centre: CoordGrid, radius: Int) {
        for (dx in -radius..radius step 8) for (dz in -radius..radius step 8) allocZoneCollision(centre.translate(dx, dz))
        for (x in centre.x - radius until centre.x + radius + 8) for (z in centre.z - radius until centre.z + radius + 8) {
            deps.collision.remove(x, z, centre.level, CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS)
        }
    }

    /*
     * Skotizo: as SkotizoFightTest, the altar's entry (spawn_mode on_entry) adopted by hand, on his live spawn tile.
     * [attack]: he starts on the player as when they hit him first; without it only his hunt can.
     */
    private fun GameTestScope.skotizo(deps: Deps, stand: CoordGrid, attack: Boolean = true): Npc {
        SkotizoFight.reset()
        clearLeftovers(deps, SKOTIZO_SPAWN, 24)
        advance(ticks = 10)
        player.placeAt(stand)
        val boss = spawnNpc(SKOTIZO_SPAWN, npcTypes.values.first { it.internalName == "cata_boss" })
        // A test world shows npcs to nobody, and an npc nobody sees does nothing (NpcInfoProtocol.isActive), the hunt
        // too: as SkotizoFightTest's.
        boss.infoProtocol = ObservedNpcInfo
        BossArenas.adopt(boss)
        if (attack) boss.opPlayer2(player, deps.ai)
        return boss
    }

    /**
     * [corner] 0..3 (south-west, south-east, north-west, north-east): the lair's tile farthest from his spawn tile on
     * that side that a player can stand on and walk to him from in a line, with a line of sight to him.
     */
    private fun GameTestScope.corner(deps: Deps, corner: Int): CoordGrid {
        clearLeftovers(deps, SKOTIZO_SPAWN, 24)
        val arena = BossSpecLoader.load("skotizo").arena
        val sw = checkNotNull(arena.southWest)
        val ne = checkNotNull(arena.northEast)
        val east = corner % 2 == 1
        val north = corner >= 2
        val xs = if (east) SKOTIZO_SPAWN.x + SIZE..ne.x else sw.x until SKOTIZO_SPAWN.x
        val zs = if (north) SKOTIZO_SPAWN.z + SIZE..ne.z else sw.z until SKOTIZO_SPAWN.z
        var best: CoordGrid? = null
        var bestFar = -1
        for (x in xs) for (z in zs) {
            val c = CoordGrid(x, z, SKOTIZO_SPAWN.level)
            if ((deps.collision[x, z, c.level] and CollisionFlag.BLOCK_WALK) != 0) continue
            if (!deps.lines.hasLineOfWalk(c, SKOTIZO_SPAWN, destWidth = SIZE, destLength = SIZE)) continue
            if (!deps.lines.hasLineOfSight(c, SKOTIZO_SPAWN, destWidth = SIZE, destLength = SIZE)) continue
            val far = maxOf(kotlin.math.abs(x - SKOTIZO_SPAWN.x), kotlin.math.abs(z - SKOTIZO_SPAWN.z))
            if (far > bestFar) {
                bestFar = far
                best = c
            }
        }
        val found = checkNotNull(best) { "corner $corner: no open tile in his lair" }
        println("REACH skotizo corner $corner: ${found.x},${found.z}, $bestFar from his spawn tile")
        return found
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
        /** Skotizo's live spawn tile (skotizo.toml arena.spawn): the south-west tile of his 5x5. */
        val SKOTIZO_SPAWN = CoordGrid(2271, 5661, 0)
        /** Beside his west side, and 5 tiles off it (tiles he stood on in focused 52405130294: open floor). */
        val BESIDE = CoordGrid(2270, 5661, 0)
        val FIVE_OFF = CoordGrid(2266, 5661, 0)
        /** The altar's landing (skotizo.toml arena.entry land), 9 tiles south of his spawn tile. */
        val LANDING = CoordGrid(2272, 5652, 0)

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
                BossSpecEngineScript::class,
            )
        val SKOTIZO_SCRIPTS: Array<KClass<out PluginScript>> = BASE + SkotizoScript::class
    }
}
