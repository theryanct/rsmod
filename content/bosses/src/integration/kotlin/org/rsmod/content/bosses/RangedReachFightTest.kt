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
import org.rsmod.content.bosses.tormenteddemon.TormentedDemonScript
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
 * rsmod-backlog#1626, item 1a: Skotizo's magic and the Tormented Demon's magic and ranged reach a player who isn't beside
 * them. The player attacks nothing, hitpoints refilled each tick so the count isn't cut short; every hit he queues on
 * the player is counted, with the damage it will deal (CombatHooks.hitQueued: after the player's prayer, as
 * BossFightLog; NpcAttackHitEvent carries the roll before it), as from range (more than a tile between them) or
 * beside, with the tile he stood on for his first. Each case prints REACH with those counts and the damage by style.
 * - Skotizo, in his real lair from his live spawn tile (arena.spawn): Wiki "Skotizo/Strategies": rangers "remain outside
 *   Skotizo's melee range and maintain Protect from Magic"; he "tends to prefer using melee while in melee distance".
 *   His infobox: aggressive. So he casts from range, swings only beside the player, fights anywhere in his lair.
 * - The Tormented Demon, on an open spot (no map there: TormentedDemonFightTest's spot in the temple has walls all round
 *   him, focused 52405130294). He keeps a style until his fire bomb (TormentedDemonScript). Wiki "Tormented Demon": "If
 *   they cannot reach the player when attempting to melee, they will instead randomly fire magic and ranged attacks";
 *   Strategies: "If it approaches the player, it will use melee." So in magic or ranged he fires from where he stands, in
 *   melee he walks up, out of reach he switches, and nothing goes through a wall.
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

    /* The Tormented Demon */

    @Test
    fun GameTestState.`the demon in magic casts from where he stands`() =
        runInjectedGameTest(Deps::class, FightModule, *TD_SCRIPTS) { deps ->
            val seen = watch("tormented_demon in magic", null, TD_TICKS) { demon(deps, HitType.Magic) }
            check(seen.firstGap == 5 && seen.firstAt == TD_SPOT) { "his first cast not from his tile 5 off: $seen" }
            check(td().style(seen.npc) == HitType.Magic) { "his style changed without a bomb: ${td().style(seen.npc)}; $seen" }
        }

    @Test
    fun GameTestState.`the demon in ranged fires from where he stands`() =
        runInjectedGameTest(Deps::class, FightModule, *TD_SCRIPTS) { deps ->
            val seen = watch("tormented_demon in ranged", null, TD_TICKS) { demon(deps, HitType.Ranged) }
            check(seen.firstGap == 5 && seen.firstAt == TD_SPOT) { "his first shot not from his tile 5 off: $seen" }
            check(td().style(seen.npc) == HitType.Ranged) { "his style changed without a bomb: ${td().style(seen.npc)}; $seen" }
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
            val seen = ringed(deps, 1, CollisionFlag.LOC) { watch("tormented_demon fenced off", null, TD_TICKS) { demon(deps, HitType.Melee) } }
            check(td().style(seen.npc) != HitType.Melee) { "still in melee, out of reach: $seen" }
            check(seen.far > 0) { "switched but never fired from range: $seen" }
        }

    @Test
    fun GameTestState.`the demon in magic doesn't cast through a wall`() =
        runInjectedGameTest(Deps::class, FightModule, *TD_SCRIPTS) { deps ->
            // A wall all round the player, two tiles out: he can neither see nor reach them.
            val seen = ringed(deps, 2, CollisionFlag.LOC or CollisionFlag.LOC_PROJ_BLOCKER) {
                watch("tormented_demon walled off", null, TD_TICKS) { demon(deps, HitType.Magic) }
            }
            check(seen.far == 0 && seen.near == 0) { "an attack through the wall: $seen" }
        }

    @Test
    fun GameTestState.`the demon in melee follows a player who steps 3 tiles away and stays in melee`() =
        runInjectedGameTest(Deps::class, FightModule, *TD_SCRIPTS) { deps ->
            val first = watch("tormented_demon in melee beside", null, 8) { demon(deps, HitType.Melee, beside = true) }
            check(first.near(HitType.Melee) > 0) { "no swing beside him first: $first" }
            val boss = first.npc
            // 3 tiles west of his west side, open ground: a couple of steps for him (review of 5aac63ee2: he switched).
            val seen = watch("tormented_demon in melee, the player stepped 3 off", null, TD_TICKS - 8) {
                player.placeAt(TD_SPOT.translate(-3, 1))
                boss
            }
            check(td().style(boss) == HitType.Melee) { "switched while he could walk up: ${td().style(boss)}; $seen" }
            check(seen.far == 0 && seen.near(HitType.Melee) > 0) { "not walked up and swung: $seen" }
        }

    @Test
    fun GameTestState.`the demon put in melee with the player at range walks up and stays in melee`() =
        runInjectedGameTest(Deps::class, FightModule, *TD_SCRIPTS) { deps ->
            val first = watch("tormented_demon in magic", null, 8) { demon(deps, HitType.Magic) }
            check(first.far(HitType.Magic) > 0) { "no cast from range first: $first" }
            val boss = first.npc
            // His style as his fire bomb sets it (setStyle), to melee with the player still 5 off.
            val seen = watch("tormented_demon put in melee at 5 off", null, TD_TICKS - 8) {
                td().startFight(boss, HitType.Melee)
                boss
            }
            check(td().style(boss) == HitType.Melee) { "switched while he could walk up: ${td().style(boss)}; $seen" }
            check(seen.far(HitType.Melee) == 0 && seen.near(HitType.Melee) > 0) { "not walked up and swung: $seen" }
        }

    @Test
    fun GameTestState.`the demon in melee steps round to a player diagonal to him and swings`() =
        runInjectedGameTest(Deps::class, FightModule, *TD_SCRIPTS) { deps ->
            // South-west of his south-west tile: one tile off, but no side of his to swing from.
            val seen = watch("tormented_demon in melee, the player diagonal", null, TD_TICKS) {
                demon(deps, HitType.Melee, at = TD_SPOT.translate(-1, -1))
            }
            check(td().style(seen.npc) == HitType.Melee) { "switched while he could step round: ${td().style(seen.npc)}; $seen" }
            check(seen.near(HitType.Melee) > 0) { "never swung at a player diagonal to him: $seen" }
        }

    @Test
    fun GameTestState.`the demon lets go of a player who leaves`() =
        runInjectedGameTest(Deps::class, FightModule, *TD_SCRIPTS) { deps ->
            val first = watch("tormented_demon in melee beside", null, 8) { demon(deps, HitType.Melee, beside = true) }
            check(first.near > 0) { "no swing beside him first: $first" }
            val boss = first.npc
            // Far past his chase reach: as a player who runs or teleports off.
            val seen = watch("tormented_demon, the player gone", null, 20) {
                player.placeAt(TD_SPOT.translate(-40, 1))
                boss
            }
            check(seen.hits.isEmpty()) { "hits on a player who left: $seen" }
            check(boss.interaction == null) { "still after a player who left: ${boss.interaction}; $seen" }
        }

    @Test
    fun GameTestState.`the demon in melee keeps on his player with a second player 5 tiles off`() =
        runInjectedGameTest(Deps::class, FightModule, *TD_SCRIPTS) { deps ->
            var other: Player? = null
            val seen = watch("tormented_demon in melee beside, a second player 5 off", null, TD_TICKS) {
                demon(deps, HitType.Melee, beside = true).also {
                    val second = registerPlayer(coords = TD_SPOT.translate(-5, 3))
                    second.setBaseLevel(stats.hitpoints, 99)
                    second.setCurrentLevel(stats.hitpoints, 99)
                    other = second
                }
            }
            val second = checkNotNull(other)
            check(td().style(seen.npc) == HitType.Melee) { "switched with his player beside him: ${td().style(seen.npc)}; $seen" }
            check(seen.near(HitType.Melee) > 0) { "no swing at his player: $seen" }
            check(second.hitpoints == 99) { "the second player was hit: ${second.hitpoints}; $seen" }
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

    /* The Tormented Demon: as TormentedDemonFightTest, his style set as if his first attack had been one. */

    private fun td(): TormentedDemonScript = checkNotNull(TormentedDemonScript.live) { "TD script not booted" }

    /**
     * Tiles of [flags] all round the demon's player tile (5 west of him), [ring] tiles out, for [body] only: the map is
     * one per JVM, so the next world doesn't find them.
     */
    private fun <T> GameTestScope.ringed(deps: Deps, ring: Int, flags: Int, body: () -> T): T {
        clearLeftovers(deps, TD_SPOT, 16)
        val stand = TD_SPOT.translate(-5, 1)
        val tiles = ArrayList<CoordGrid>()
        for (dx in -ring..ring) for (dz in -ring..ring) {
            if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) == ring) tiles += stand.translate(dx, dz)
        }
        for (c in tiles) deps.collision.add(c.x, c.z, c.level, flags)
        try {
            return body()
        } finally {
            for (c in tiles) deps.collision.remove(c.x, c.z, c.level, flags)
        }
    }

    /** The player 5 tiles west of his 3x3, or beside him, or at [at]. */
    private fun GameTestScope.demon(
        deps: Deps,
        style: HitType,
        beside: Boolean = false,
        at: CoordGrid = TD_SPOT.translate(if (beside) -1 else -5, 1),
    ): Npc {
        clearLeftovers(deps, TD_SPOT, 48)
        player.placeAt(at)
        advance(ticks = 10)
        val demon = spawnNpc(TD_SPOT, npcTypes.values.first { it.internalName == "tormented_demon_1" })
        demon.infoProtocol = ObservedNpcInfo
        advance(ticks = 1)
        td().startFight(demon, style)
        demon.opPlayer2(player, deps.ai)
        return demon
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
        const val SIZE = 5
        /** Skotizo's live spawn tile (skotizo.toml arena.spawn): the south-west tile of his 5x5. */
        val SKOTIZO_SPAWN = CoordGrid(2271, 5661, 0)
        /** Beside his west side, and 5 tiles off it (tiles he stood on in focused 52405130294: open floor). */
        val BESIDE = CoordGrid(2270, 5661, 0)
        val FIVE_OFF = CoordGrid(2266, 5661, 0)
        /** The altar's landing (skotizo.toml arena.entry land), 9 tiles south of his spawn tile. */
        val LANDING = CoordGrid(2272, 5652, 0)
        /** No map here: open ground. */
        val TD_SPOT = CoordGrid(6400, 6400)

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
        val TD_SCRIPTS: Array<KClass<out PluginScript>> = BASE + TormentedDemonScript::class
    }
}
