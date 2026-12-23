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
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.toolkit.bossHiddenFrom
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.PrayerRepository
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerDrainScript
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * A solo kill of Duke Sucellus (specs/duke_sucellus.toml) with ordinary gear for his level, played as the Wiki's
 * strategy page says (Duke_Sucellus_Strategies: melee him, he is weakest to slash; Protect from Melee beside him, from Magic away; step
 * off the icicles before the slam; for the gaze "directly behind the pillars on either side of Duke", the one off the gas;
 * off the gas): 90 Attack, Strength, Defence and
 * Hitpoints, 70 Prayer; an abyssal whip (the page's lowest melee weapon), rune armour, an amulet of glory and dragon
 * boots. Moving between tiles costs the ticks a running player needs (two tiles a tick) before they are placed there.
 * Sharks and prayer potions at the Wiki's numbers (this test world has no food or potion scripts: rsmod-backlog#1469).
 * Kill time, food, prayer and gear are printed for the manager (the owner's call on the numbers); the kill must come within 15
 * minutes and on one inventory.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DukeSucellusKillTest {
    class Deps @Inject constructor(val prayers: PrayerRepository, val collision: CollisionFlagMap)

    @Test
    fun GameTestState.`a solo kill with ordinary gear for his level`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            // The tiles behind the pillars beside him that his sight doesn't reach in this world (the placed pillars).
            val lines = RayCastValidator(deps.collision)
            val hides =
                HIDE_SIDES.mapNotNull { side ->
                    side.filter { bossHiddenFrom(lines, boss.coords, SIZE, it) }.minByOrNull { kotlin.math.abs(it.z - BESIDE_Z) * 10 + kotlin.math.abs(it.x - boss.coords.x - SIZE / 2) }
                }
            check(hides.size == 2) { "behind the pillars beside him: hidden $hides of ${HIDE_SIDES.flatten()}" }
            println("Duke Sucellus hides: $hides")
            for (name in GEAR) wear(name.first, name.second)
            var tile = WEST_BESIDE
            player.placeAt(tile)
            player.opNpc2(boss)
            BossSpecEngine.fired.clear()
            // Every hit he lands on the player, after the protection prayers: its type, what it did, the prayer up.
            // By source, on the test's own tick count (the map clock moves on only after a tick's phases, so inside a
            // tick it reads the tick before): his gaze is the typeless hit in the tick GAZE_LANDS after it starts, the
            // gas's the other typeless ones; his icicles the melee hit queued as they fire, the slam the later one.
            val hits = ArrayList<Triple<String, Int, String>>()
            var now = 0
            var gazeTick = Int.MIN_VALUE
            var gazeHits = 0
            PlayerHitModifiers.register { target ->
                if (target === player && isFromNpc) {
                    val prayer =
                        when {
                            player.vars[varbits.protect_from_melee] != 0 -> "melee"
                            player.vars[varbits.protect_from_magic] != 0 -> "magic"
                            else -> "none"
                        }
                    val source =
                        when (type) {
                            HitType.Typeless -> if (now == gazeTick + GAZE_LANDS) "gaze" else "gas"
                            HitType.Melee -> if (BossSpecEngine.fired.lastOrNull() == ICICLES) "icicles" else "slam"
                            else -> "$type".lowercase()
                        }
                    if (source == "gaze") gazeHits++
                    hits += Triple(source, damage, prayer)
                }
            }
            var ticks = 0
            var sharks = 0
            var doses = 0
            var drained = 0
            var lastPrayer = player.prayerLvl
            var gazes = 0
            var slamHits = 0
            var lostBeside = 0
            var lostAway = 0
            var lostInGas = 0
            /** A pending move: the tile and the tick the player gets there. */
            var moving: Pair<CoordGrid, Int>? = null
            var hidingUntil = -1
            var gazeLands = -1
            var gas: Set<CoordGrid> = emptySet()
            var gasUntil = -1
            var slamOn: Pair<CoordGrid, Int>? = null
            // Where the ticks go, and his and the player's attacks (an attack sets the attacker's action delay).
            var hidingTicks = 0
            var movingTicks = 0
            var besideTicks = 0
            var idleTicks = 0
            var playerAttacks = 0
            var playerHits = 0
            var dealtToHim = 0
            var bossAttacks = 0
            // Per gaze: the ticks on a hide tile from his gaze to its landing, and whether the player was on one as it
            // was judged.
            val hiddenPerGaze = ArrayList<Int>()
            var hiddenThisGaze = 0
            var hiddenAtJudge = 0
            var eatDelays = 0
            while (player.collectionLog.kills[KC] != 1 && ticks < KILL_TICKS) {
                val coordsBefore = player.coords
                // Protect from Melee beside him, from Magic behind a pillar (diagonal to him: he casts there).
                clickProtect(deps, if (player.coords.z == BESIDE_Z && player.coords !in hides) varbits.protect_from_melee else varbits.protect_from_magic)
                val before = BossSpecEngine.fired.size
                val hpBefore = player.hitpoints
                val bossHpBefore = boss.hitpoints
                val playerDelay = player.actionDelay
                val bossDelay = boss.actionDelay
                now = ticks + 1
                advance(ticks = 1)
                ticks++
                if (player.actionDelay > playerDelay) playerAttacks++
                if (boss.actionDelay > bossDelay) bossAttacks++
                if (boss.hitpoints < bossHpBefore) {
                    playerHits++
                    dealtToHim += bossHpBefore - boss.hitpoints
                }
                when {
                    player.coords in hides -> hidingTicks++
                    moving != null -> movingTicks++
                    else -> besideTicks++
                }
                if (player.interaction == null) idleTicks++
                val fired = BossSpecEngine.fired.drop(before)
                if (gazeTick >= 0 && ticks in gazeTick + 1..gazeTick + GAZE_LANDS) {
                    if (player.coords in hides) hiddenThisGaze++
                    // Judged as tick GAZE_LANDS begins: where the player stood after the tick before.
                    if (ticks == gazeTick + GAZE_LANDS && coordsBefore in hides) hiddenAtJudge++
                    if (ticks == gazeTick + GAZE_LANDS) {
                        hiddenPerGaze += hiddenThisGaze
                        hiddenThisGaze = 0
                    }
                }
                val lost = maxOf(0, hpBefore - player.hitpoints)
                when {
                    player.coords in gas -> lostInGas += lost
                    player.coords.z == BESIDE_Z -> lostBeside += lost
                    else -> lostAway += lost
                }
                if (ticks > gasUntil) gas = emptySet()
                if (FLARE in fired) {
                    gas = gasTiles(player.coords, if (boss.hitpoints * 2 < boss.baseHitpointsLvl) 2 else 1)
                    gasUntil = ticks + GAS_FORMS + GAS_TICKS
                }
                if (ICICLES in fired) slamOn = player.coords to ticks + SLAM_LANDS
                if (GAZE in fired) {
                    gazes++
                    gazeTick = ticks
                    val hide = hides.filter { it !in gas }.ifEmpty { hides }.minBy { maxOf(kotlin.math.abs(it.x - player.coords.x), kotlin.math.abs(it.z - player.coords.z)) }
                    moving = hide to ticks + runTicks(player.coords, hide)
                    gazeLands = ticks + GAZE_LANDS
                    hidingUntil = gazeLands + 1
                }
                val landed = slamOn
                if (landed != null && ticks == landed.second) {
                    if (player.coords == landed.first && hpBefore - player.hitpoints > 0) slamHits++
                    slamOn = null
                }
                // Off the slam's tile and off the gas, to the nearest open tile beside him; back from the pillar.
                val target =
                    when {
                        ticks < hidingUntil -> null
                        player.coords in hides -> safeBeside(tile, gas, slamOn?.first, leaving = false)
                        player.coords == slamOn?.first || player.coords in gas -> safeBeside(player.coords, gas, slamOn?.first, leaving = true)
                        else -> null
                    }
                if (target != null && moving == null) moving = target to ticks + runTicks(player.coords, target)
                val move = moving
                if (move != null && ticks >= move.second) {
                    player.placeAt(move.first)
                    // Behind the pillar the player stops attacking (he would walk back into his sight to melee him) and
                    // stands there: no route left over from before the step.
                    if (move.first in hides) {
                        player.abortRoute()
                        player.clearInteraction()
                    } else {
                        tile = move.first
                        player.opNpc2(boss)
                    }
                    moving = null
                }
                if (player.hitpoints < EAT_BELOW) {
                    sharks++
                    player.setCurrentLevel(stats.hitpoints, minOf(LEVEL, player.hitpoints + SHARK_HEALS))
                    // Wiki (Food): eating delays the next attack by 3 ticks.
                    player.actionDelay = maxOf(player.actionDelay, mapClock.cycle) + EAT_DELAY
                    eatDelays++
                }
                drained += maxOf(0, lastPrayer - player.prayerLvl)
                if (player.prayerLvl * 3 < PRAYER_LEVEL) {
                    doses++
                    player.setCurrentLevel(stats.prayer, minOf(PRAYER_LEVEL, player.prayerLvl + 7 + PRAYER_LEVEL / 4))
                }
                lastPrayer = player.prayerLvl
                check(player.hitpoints > 0) { "the player died at tick $ticks; ${state(boss)}" }
            }
            val potions = (doses + 3) / 4
            val minutes = ticks * 0.6 / 60
            for ((key, list) in hits.groupBy { "${it.first} prayer ${it.third}" }.toSortedMap()) {
                val dealt = list.map { it.second }
                println(
                    "Duke Sucellus hits: $key: ${list.size} hits (${"%.1f".format(list.size / minutes)} a minute), " +
                        "${dealt.sum()} damage, max ${dealt.max()}, ${dealt.count { it == 0 }} zeros",
                )
            }
            println(
                "Duke Sucellus ticks: $hidingTicks hiding, $movingTicks moving, $besideTicks beside him, $idleTicks with no target; " +
                    "player: $playerAttacks attacks, $playerHits hit ($dealtToHim damage, ${if (playerHits > 0) dealtToHim / playerHits else 0} a hit); " +
                    "his attacks $bossAttacks; $sharks sharks eaten",
            )
            println("Duke Sucellus gazes: hidden ticks each $hiddenPerGaze, $hiddenAtJudge of $gazes hidden as judged; $eatDelays eats delayed an attack")
            val avoidable = hits.filter { it.first in setOf("gaze", "slam", "gas") }
            println("Duke Sucellus avoidable: ${avoidable.size} hits, ${avoidable.sumOf { it.second }} damage (gaze, slam, gas)")
            println(
                "Duke Sucellus solo kill: $ticks ticks (${ticks * 6 / 10} s), $sharks sharks, $doses prayer potion doses " +
                    "($potions potions), $drained prayer drained, $gazes gazes ($gazeHits landed), $slamHits slams landed; " +
                    "hitpoints lost $lostBeside beside him, $lostAway away, $lostInGas in gas; " +
                    "levels 90 attack/strength/defence/hitpoints, $PRAYER_LEVEL prayer; gear ${GEAR.map { it.second }}",
            )
            // Behind a pillar as each gaze is judged (Wiki: behind it 5 ticks after; getting there takes 1 to 3 of them).
            check(gazes > 0 && hiddenAtJudge == gazes && hiddenPerGaze.all { it > 0 }) {
                "hidden as judged for $hiddenAtJudge of $gazes gazes, hidden ticks each $hiddenPerGaze"
            }
            // Beside him the player attacks at least two thirds as often as the whip allows (eating's delays included).
            check(playerAttacks * WHIP_SPEED * 3 >= besideTicks * 2) { "$playerAttacks attacks in $besideTicks ticks beside him, $idleTicks with no target" }
            check(player.collectionLog.kills[KC] == 1) { "no kill in $KILL_TICKS ticks ($sharks sharks, $doses doses); ${state(boss)}" }
            check(drained > 0) { "the prayers never drained: not clicked on" }
            check(sharks + potions <= INVENTORY) { "$sharks sharks and $potions prayer potions: more than one inventory" }
        }

    /**
     * The beside tile nearest [from] off [gas] and off [slam] (his south row: the only side the cache leaves open);
     * [leaving]: not [from] itself.
     */
    private fun safeBeside(from: CoordGrid, gas: Set<CoordGrid>, slam: CoordGrid?, leaving: Boolean): CoordGrid? =
        (SPAWN.x until SPAWN.x + SIZE)
            .map { CoordGrid(it, BESIDE_Z) }
            .filter { it !in gas && it != slam && !(leaving && it == from) }
            .minByOrNull { maxOf(kotlin.math.abs(it.x - from.x), kotlin.math.abs(it.z - from.z)) }

    /** The 3x3s of the [nearest] vents to [at] (spec gas_flare: at_nearest, spread 1). */
    private fun gasTiles(at: CoordGrid, nearest: Int): Set<CoordGrid> =
        VENTS.sortedBy { maxOf(kotlin.math.abs(it.x - at.x), kotlin.math.abs(it.z - at.z)) }
            .take(nearest)
            .flatMap { v -> (-1..1).flatMap { dx -> (-1..1).map { dz -> v.translate(dx, dz) } } }
            .toSet()

    /** Running: two tiles a tick, at least one. */
    private fun runTicks(from: CoordGrid, to: CoordGrid): Int =
        maxOf(1, (maxOf(kotlin.math.abs(to.x - from.x), kotlin.math.abs(to.z - from.z)) + 1) / 2)

    private fun GameTestScope.setUp(): Npc {
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        val pillar = findLocTypes { it.internalName == "ghorrock_stone01_pillar06" }.first()
        for (at in PILLARS) placeMapLoc(at, pillar, LocShape.CentrepieceStraight, LocAngle.West)
        player.placeAt(WEST_BESIDE)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints)) {
            player.setBaseLevel(stat, LEVEL)
            player.setCurrentLevel(stat, LEVEL)
        }
        player.setBaseLevel(stats.prayer, PRAYER_LEVEL)
        player.setCurrentLevel(stats.prayer, PRAYER_LEVEL)
        advance(ticks = 10)
        val boss = spawnNpc(SPAWN, npcTypes.values.first { it.internalName == MAIN })
        boss.infoProtocol = ObservedNpcInfo
        BossArenas.adopt(boss)
        return boss
    }

    private fun GameTestScope.wear(pos: Wearpos, name: String) {
        player.worn[pos.slot] = InvObj(objTypes.values.first { it.internalName == name })
    }

    /** The protection prayer [varbit], with a click on its prayer tab button, as a player does. */
    private fun GameTestScope.clickProtect(deps: Deps, varbit: VarBitType) {
        if (player.vars[varbit] != 0 || player.prayerLvl == 0) return
        val button = deps.prayers.prayerComponents.entries.first { it.value.enabled.internalName == varbit.internalName }.key
        eventBus.publish(IfOverlayButton(player, button, -1, null, IfButtonOp.Op1))
    }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} prayer=${player.prayerLvl} at ${player.coords}; duke hp=${boss.hitpoints} fired=${BossSpecEngine.fired.takeLast(20)}"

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
        const val MAIN = "duke_sucellus_awake"
        const val KC = "duke sucellus"
        const val ICICLES = "duke_sucellus:icicles"
        const val GAZE = "duke_sucellus:freezing_gaze"
        const val FLARE = "duke_sucellus:gas_flare"
        /** His spawn (spec arena.spawn) and size; the row south of him, the only open side (DukeSucellusFightTest). */
        val SPAWN = CoordGrid(3036, 6452)
        const val SIZE = 7
        const val BESIDE_Z = 6451
        val WEST_BESIDE = CoordGrid(3037, BESIDE_Z)
        /**
         * The real asylum's pillars on either side of him (3033-3035 and 3043-3045, z 6452), and the tiles directly
         * behind them in his south row, diagonal to his corners: hidden from his gaze on the real map
         * (DukeSucellusFightTest), and his slam "does not reach diagonally".
         */
        val PILLARS = listOf(CoordGrid(3033, 6452), CoordGrid(3043, 6452))
        /** Each side's candidates: south of and beside the pillar, nearest his south row first. */
        val HIDE_SIDES =
            listOf(3030..3035, 3043..3048).map { xs -> (6448..BESIDE_Z).flatMap { z -> xs.map { x -> CoordGrid(x, z) } } }
        /** The spec's vents (gas_flare at_nearest). */
        val VENTS =
            listOf(6442, 6446, 6450).flatMap { z -> listOf(3036, 3039, 3042).map { x -> CoordGrid(x, z) } }
        /** Spec: the slam 2 ticks after the icicles, the gaze 5 after, the gas 2 after the flare for 10. */
        const val SLAM_LANDS = 2
        const val GAZE_LANDS = 5
        const val GAS_FORMS = 2
        const val GAS_TICKS = 10
        const val LEVEL = 90
        const val PRAYER_LEVEL = 70
        const val EAT_BELOW = 45
        const val SHARK_HEALS = 20
        const val INVENTORY = 28
        /** 15 minutes. */
        const val KILL_TICKS = 1500
        /** Wiki (Food): eating delays the next attack by 3 ticks. The abyssal whip attacks every 4. */
        const val EAT_DELAY = 3
        const val WHIP_SPEED = 4
        val GEAR =
            listOf(
                Wearpos.Hat to "rune_full_helm",
                Wearpos.Torso to "rune_platebody",
                Wearpos.Legs to "rune_platelegs",
                Wearpos.Front to "amulet_of_glory",
                Wearpos.Feet to "dragon_boots",
                Wearpos.RightHand to "abyssal_whip",
            )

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
                PrayerDrainScript::class,
                BossToolkitScript::class,
                BossSpecEngineScript::class,
                BossMovesScript::class,
                BossArenaScript::class,
                CollectionLogScript::class,
            )
    }
}
