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
import org.rsmod.api.config.refs.huntmodes
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.moons.BloodMoon
import org.rsmod.content.bosses.moons.LunarChestScript
import org.rsmod.content.bosses.moons.Moon
import org.rsmod.content.bosses.moons.MoonsOfPerilScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHitLandsEvent
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSolo
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.map.collision.isWalkBlocked
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Blood Moon (specs/blood_moon.toml, moons/MoonsOfPeril.kt, moons/BloodMoon.kt) in her chamber, spawned by the arena
 * (on_entry), with the real combat scripts. Wiki "Blood Moon", "Moons of Peril/Strategies" (Blood Moon):
 * - Each of her three hits that gets through heals her 1x, 2x, and 3x its damage within 30-50.
 * - Blood Rain: she is gone (nothing hurts her); blood falls on the player's tile, its pool hurts and heals her; off
 *   the pools she takes a chip (never below 1).
 * - Blood Jaguar: the glyph still burns; the pools ring her and hurt; each jaguar cleaves its sigil's outer tiles; a
 *   player who keeps to the glyph's outer tiles while the pools are up and its inner ones as the jaguars attack takes
 *   nothing; hitting a jaguar gives back about 20% of the damage, up to 20 until more damage is taken (Wiki "Blood
 *   jaguar"); a jaguar is never killed and never hunts on its own.
 * - Her seqs are the djinn_03 ones and the jaguar's its own; she stands on her spawn; her kill leads to the Earthbound
 *   Cavern, or with the Blue Moon subdued to the Ancient Prison.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BloodMoonFightTest {
    class Deps
    @Inject
    constructor(
        val npcs: NpcList,
        val npcTypes: NpcTypeList,
        val clock: MapClock,
        val varbits: VarBitTypeList,
        val ai: AiPlayerInteractions,
        val collision: CollisionFlagMap,
    )

    /** npcs.toml: her djinn_03 seqs, and the jaguar's own (not the human fallbacks). */
    @Test
    fun GameTestState.`her seqs are the djinn_03 ones and the jaguar's are its own`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            fun seqs(name: String): List<Int?> {
                val type = deps.npcTypes.values.first { it.internalName == name }
                return listOf(params.attack_anim, params.defend_anim, params.death_anim).map { type.paramOrNull(it)?.id }
            }
            check(seqs(MAIN) == HER_SEQS) { "$MAIN's attack/defend/death: ${seqs(MAIN)}, not $HER_SEQS" }
            check(seqs(JAGUAR) == JAGUAR_SEQS) { "$JAGUAR's attack/defend/death: ${seqs(JAGUAR)}, not $JAGUAR_SEQS" }
        }

    /* Her three hits */

    @Test
    fun GameTestState.`each hit of her three that gets through heals her 1x, 2x and 3x within 30-50`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            fun healed(index: Int, damage: Int, accurate: Boolean = true): Int {
                boss.hitpoints = LOW
                // Each hit counts as one of her attacks and moves the glyph every two: back on it before each.
                player.placeAt(script().glyph(fight))
                val event = BossHitLandsEvent(boss, player, MoonsOfPerilScript.GLYPH_HOOK, index, accurate)
                eventBus.publish(event)
                check(event.answered) { "nobody answered her landing" }
                event.dealt?.invoke(damage)
                return boss.hitpoints - LOW
            }
            check(healed(0, 10) == BossSolo.heal(boss, 10)) { "her first hit's heal" }
            check(healed(1, 10) == BossSolo.heal(boss, 20)) { "her second hit's heal" }
            check(healed(2, 4) == BossSolo.heal(boss, BloodMoon.THIRD_HEAL_MIN)) { "her third hit's heal of 4 damage" }
            check(healed(2, 12) == BossSolo.heal(boss, 36)) { "her third hit's heal of 12 damage" }
            check(healed(2, 30) == BossSolo.heal(boss, BloodMoon.THIRD_HEAL_MAX)) { "her third hit's heal of 30 damage" }
            check(healed(0, 10, accurate = false) == 0) { "a hit that missed healed her" }
        }

    /* Blood Rain */

    @Test
    fun GameTestState.`in Blood Rain nothing hurts her, a pool hurts the player and heals her, off them she is chipped`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            special(fight, full = true)
            check(taken(boss, HitType.Melee) == 0) { "a melee hit hurt her in her Blood Rain" }
            check(taken(boss, HitType.Magic) == 0) { "a magic hit hurt her in her Blood Rain" }
            // Standing still: blood falls on the player's tile, and its pool hurts them and heals her.
            val stand = open(deps)
            // The tile before any pool lies on it: a blocked map tile, not a pool, if this already fails.
            player.placeAt(stand)
            val before = deps.collision[stand.x, stand.z, stand.level]
            check(stand !in script().bloodPools(fight)) { "a pool already lies on $stand" }
            check(before and FLOOR_BLOCKS == 0) { "$stand is blocked before any pool: flags 0x${before.toString(16)}" }
            boss.hitpoints = LOW
            var hurt = false
            var pooled = 0
            repeat(RAIN_WATCH) {
                player.placeAt(stand)
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
                if (player.hitpoints < PLAYER_HP) hurt = true
                if (stand in script().bloodPools(fight)) {
                    pooled++
                    val flags = deps.collision[stand.x, stand.z, stand.level]
                    check(flags and FLOOR_BLOCKS == 0) {
                        "a pool's loc blocks its tile: flags 0x${flags.toString(16)}, before 0x${before.toString(16)}"
                    }
                    check(!deps.collision.isWalkBlocked(stand)) { "a pool's loc blocks its tile (isWalkBlocked)" }
                }
            }
            check(hurt) { "no pool hurt the player standing still" }
            check(boss.hitpoints > LOW) { "the pools' hits never healed her: ${boss.hitpoints}" }
            check(pooled > 0) { "no pool ever lay on the player's tile" }
            // Kept off every pool: she is chipped (never below 1).
            special(fight, full = true)
            boss.hitpoints = LOW
            repeat(RAIN_WATCH) {
                val pools = script().bloodPools(fight)
                if (player.coords in pools) player.placeAt(clear(deps, fight, pools))
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
            }
            check(boss.hitpoints in 1 until LOW) { "off the pools she wasn't chipped: ${boss.hitpoints}" }
        }

    /* Blood Jaguar */

    @Test
    fun GameTestState.`in Blood Jaguar the glyph burns, and off the glyph's outer tiles as they strike nothing hurts`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            special(fight, full = false)
            check(script().jaguarsOf(fight).size == MoonsOfPerilScript.SIGILS) { "jaguars: ${script().jaguarsOf(fight)}" }
            val sigil = script().glyph(fight)
            val inner = innerTile(sigil)
            val outer = outerTile(sigil)
            // Her sap first; from here the dance on the glyph takes nothing.
            advance(ticks = 2)
            var taken = 0
            while (script().jaguarCounts(fight, player) != null) {
                val next = (script().bloodAge(fight) ?: 0) + 1
                player.placeAt(if (script().jaguarCleaves(next)) inner else outer)
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
                taken += PLAYER_HP - player.hitpoints
                if (script().jaguarCounts(fight, player) == null) break
            }
            check(taken == 0) { "the dance on the glyph took $taken" }
            // Again, standing on the outer tiles: the jaguars' cleave hurts and heals her.
            special(fight, full = false)
            advance(ticks = 2)
            boss.hitpoints = LOW
            var cleaved = false
            repeat(JAGUAR_WATCH) {
                player.placeAt(outer)
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
                if (player.hitpoints < PLAYER_HP) cleaved = true
            }
            check(cleaved) { "a jaguar's cleave never hit the player on its outer tiles" }
            check(boss.hitpoints > LOW) { "the cleave never healed her" }
            // Off the glyph the curse burns even now.
            player.placeAt(open(deps))
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            advance(ticks = MoonsOfPerilScript.GRACE_TICKS + 2)
            check(player.hitpoints < PLAYER_HP) { "off the glyph nothing burned in her Blood Jaguar" }
        }

    /** Wiki "Blood jaguar": about 20% of the damage dealt back, stopping at 20 unless more damage is taken. */
    @Test
    fun GameTestState.`hitting a jaguar gives back 20% of the damage, up to 20 until more damage is taken`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            special(fight, full = false)
            val jaguar = script().jaguarsOf(fight).first()
            val sigil = script().glyph(fight)
            // Her sap lands first; from here the player dances on the glyph (nothing hurts them).
            advance(ticks = HIT_TICKS)
            player.setCurrentLevel(stats.hitpoints, PLAYER_LOW)
            jaguar.queueHit(player, 1, HitType.Melee, JAGUAR_HIT)
            dance(fight, sigil, HIT_TICKS)
            val back = player.hitpoints - PLAYER_LOW
            check(back == BloodMoon.restoreOf(JAGUAR_HIT)) { "a hit of $JAGUAR_HIT on a jaguar gave back $back" }
            check(back == JAGUAR_HIT * BloodMoon.RESTORE_PERCENT / 100) { "20% of $JAGUAR_HIT is not $back" }
            repeat(RESTORE_HITS) { jaguar.queueHit(player, 1, HitType.Melee, JAGUAR_HIT) }
            dance(fight, sigil, HIT_TICKS)
            check(restored(fight) == BloodMoon.RESTORE_MAX) { "restored ${restored(fight)}, not ${BloodMoon.RESTORE_MAX}" }
            // At 20 a hit gives nothing back.
            player.setCurrentLevel(stats.hitpoints, PLAYER_LOW)
            jaguar.queueHit(player, 1, HitType.Melee, JAGUAR_HIT)
            dance(fight, sigil, HIT_TICKS)
            check(player.hitpoints == PLAYER_LOW) { "past 20 a hit gave back ${player.hitpoints - PLAYER_LOW}" }
            // Damage taken from her opens it again: on the pools' ring (the glyph's inner tile) as they are up.
            val ring = innerTile(sigil)
            repeat(JAGUAR_WATCH) {
                if (player.hitpoints < PLAYER_LOW) return@repeat
                player.placeAt(if (script().jaguarPoolsUp((script().bloodAge(fight) ?: 0) + 1)) ring else outerTile(sigil))
                advance(ticks = 1)
            }
            check(player.hitpoints < PLAYER_LOW) { "the pools never hurt the player on their ring" }
            check(restored(fight) == 0) { "damage taken left restored at ${restored(fight)}" }
            val before = player.hitpoints
            jaguar.queueHit(player, 1, HitType.Melee, JAGUAR_HIT)
            dance(fight, sigil, HIT_TICKS)
            check(player.hitpoints - before == BloodMoon.restoreOf(JAGUAR_HIT)) {
                "after damage taken a hit gave back ${player.hitpoints - before}"
            }
            // To 20 again, then the glyph's burn off it (only the burn: no jaguar or pool reaches that tile) opens it too.
            repeat(RESTORE_HITS) { jaguar.queueHit(player, 1, HitType.Melee, JAGUAR_HIT) }
            dance(fight, sigil, HIT_TICKS)
            check(restored(fight) == BloodMoon.RESTORE_MAX) { "restored ${restored(fight)} before the burn" }
            val floor = open(deps)
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            var burned = false
            repeat(MoonsOfPerilScript.GRACE_TICKS + 2) {
                if (burned) return@repeat
                player.placeAt(floor)
                advance(ticks = 1)
                burned = player.hitpoints < PLAYER_HP
            }
            check(burned) { "off the glyph nothing burned" }
            val counts = checkNotNull(script().jaguarCounts(fight, player)) { "her Blood Jaguar ended before the burn's check" }
            check(counts.third == 0) { "the burn left restored at ${counts.third}" }
            check(jaguar.isSlotAssigned && jaguar.hitpoints > 0) { "the jaguar was killed" }
        }

    /** A jaguar is never killed: 100 or more damage landing in one tick (more than its health) still leaves it up. */
    @Test
    fun GameTestState.`100 or more damage on a jaguar in one tick never kills it`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            special(fight, full = false)
            val jaguar = script().jaguarsOf(fight).first()
            check(BIG_HITS * BIG_HIT >= 100 && BIG_HIT < jaguar.baseHitpointsLvl) { "pick bigger hits" }
            repeat(BIG_HITS) { jaguar.queueHit(player, 1, HitType.Melee, BIG_HIT) }
            advance(ticks = HIT_TICKS)
            check(jaguar.isSlotAssigned && jaguar.hitpoints > 0) { "${BIG_HITS}x$BIG_HIT in one tick killed it: ${jaguar.hitpoints}" }
            jaguar.queueHit(player, 1, HitType.Melee, jaguar.baseHitpointsLvl + 50)
            advance(ticks = HIT_TICKS)
            check(jaguar.isSlotAssigned && jaguar.hitpoints > 0) { "a hit over its health killed it: ${jaguar.hitpoints}" }
        }

    /**
     * The jaguar never hunts or bites on its own (its cleave is the special's): the world's aggressive_npcs.tsv gives it
     * a melee hunt (WikiAggression, not loaded here: the test sets that rule), and a player of combat level 80 or lower
     * (twice its 40) stands on the tile in front of one the whole special. Each tick no jaguar takes a mode (a hunt's
     * target is an OpPlayer mode), and none hits the player.
     */
    @Test
    fun GameTestState.`a jaguar never hunts, even with the world's melee hunt rule`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val jaguarType = deps.npcTypes.values.first { it.internalName == JAGUAR }.id
            NpcHuntRules.setHunt(jaguarType, huntmodes.constant_melee.id, JAGUAR_HUNT_RANGE)
            val hits = PlayerHitModifiers.snapshot()
            try {
                val boss = enter(deps)
                val fight = fight(boss)
                check(player.combatLevel <= HUNTED_LEVEL) { "combat level ${player.combatLevel}: the hunt rule skips it" }
                special(fight, full = false)
                val jaguars = script().jaguarsOf(fight)
                for (jaguar in jaguars) jaguar.infoProtocol = ObservedNpcInfo
                val slots = jaguars.map { it.slotId }.toSet()
                var bites = 0
                PlayerHitModifiers.register { if (isFromNpc && sourceSlot in slots) bites++ }
                // Next to the first jaguar: the tile in front of it (its cleave's first, the special's own hit, hers).
                val beside = script().jaguarCleaveOf(fight, 0).first()
                val next = jaguars.first()
                check(beside.chebyshevDistance(next.coords) <= next.type.size) { "$beside isn't next to the jaguar at ${next.coords}" }
                var ticks = 0
                while (script().jaguarCounts(fight, player) != null) {
                    player.placeAt(beside)
                    player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                    advance(ticks = 1)
                    ticks++
                    for (jaguar in jaguars) {
                        check(jaguar.mode == null || jaguar.mode == NpcMode.None) { "tick $ticks: a jaguar took mode ${jaguar.mode}" }
                    }
                }
                check(ticks > 0) { "the special ended at once" }
                check(bites == 0) { "the jaguars hit the player $bites times on their own" }
            } finally {
                PlayerHitModifiers.restore(hits)
                NpcHuntRules.clearHunt(jaguarType)
            }
        }

    /* She and her kill */

    @Test
    fun GameTestState.`she stays on her spawn with the player under her`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val spawn = boss.coords
            check(spawn == Moon.Blood.southWest) { "she spawned at $spawn, not ${Moon.Blood.southWest}" }
            boss.opPlayer2(player, deps.ai)
            player.placeAt(spawn.translate(MoonsOfPerilScript.MOON_SIZE / 2, MoonsOfPerilScript.MOON_SIZE / 2))
            repeat(UNDER_TICKS) {
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
                check(boss.coords == spawn) { "she moved to ${boss.coords} from $spawn" }
            }
        }

    @Test
    fun GameTestState.`her kill leads to the Earthbound Cavern`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            kill(deps, enter(deps))
            check(player.vars[varbit(deps, SUBDUED)] == 1) { "not subdued" }
            check(player.coords == MoonsOfPerilScript.EARTHBOUND_CAMP) { "at ${player.coords} after her kill" }
        }

    @Test
    fun GameTestState.`with the Blue Moon subdued her kill leads to the Ancient Prison`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            VarPlayerIntMapSetter.set(player, varbit(deps, BLUE_SUBDUED), 1)
            kill(deps, enter(deps))
            check(player.coords == MoonsOfPerilScript.ANCIENT_PRISON_CAMP) { "at ${player.coords} after her kill" }
        }

    /* Helpers */

    private fun GameTestScope.kill(deps: Deps, boss: Npc) {
        boss.hitpoints = 1
        boss.heroPoints(player, 1)
        boss.queueHit(player, 1, HitType.Magic, 1)
        advance(ticks = DEATH_TICKS + MoonsOfPerilScript.LEAVE_TICKS)
        check(!boss.isSlotAssigned || boss.hitpoints <= 0) { "she lived: ${boss.hitpoints}" }
    }

    private fun varbit(deps: Deps, name: String) = deps.varbits.values.first { it.internalName == name }

    /** What a [type] hit of [HIT] from the player takes off [boss]. */
    private fun GameTestScope.taken(boss: Npc, type: HitType): Int {
        boss.hitpoints = boss.baseHitpointsLvl
        boss.queueHit(player, 1, type, HIT)
        advance(ticks = HIT_TICKS)
        return boss.baseHitpointsLvl - boss.hitpoints
    }

    private fun GameTestScope.special(fight: MoonsOfPerilScript.Fight, full: Boolean) {
        fight.fullMoonNext = full
        script().special(fight)
    }

    /** A floor tile of her chamber near the player, off [pools] and her 5x5. */
    private fun GameTestScope.clear(deps: Deps, fight: MoonsOfPerilScript.Fight, pools: Set<CoordGrid>): CoordGrid {
        val spec = org.rsmod.content.bosses.spec.BossSpecLoader.load(BloodMoon.KEY)
        val sw = checkNotNull(spec.arena.southWest)
        val ne = checkNotNull(spec.arena.northEast)
        for (r in 1..CLEAR_RADIUS) {
            for (dx in -r..r) for (dz in -r..r) {
                val tile = player.coords.translate(dx, dz)
                if (tile.x !in sw.x..ne.x || tile.z !in sw.z..ne.z) continue
                if (tile in pools || deps.collision.isWalkBlocked(tile)) continue
                val box = fight.moon.southWest
                if (tile.x - box.x in 0 until MoonsOfPerilScript.MOON_SIZE && tile.z - box.z in 0 until MoonsOfPerilScript.MOON_SIZE) continue
                return tile
            }
        }
        error("no tile clear of the pools near ${player.coords}")
    }

    /**
     * [ticks] ticks on [sigil]'s glyph where nothing hurts: its inner tile as the jaguars attack, else its outer one
     * (the route's dance; the dance test proves it takes nothing).
     */
    private fun GameTestScope.dance(fight: MoonsOfPerilScript.Fight, sigil: CoordGrid, ticks: Int) {
        repeat(ticks) {
            val next = (script().bloodAge(fight) ?: 0) + 1
            player.placeAt(if (script().jaguarCleaves(next)) innerTile(sigil) else outerTile(sigil))
            advance(ticks = 1)
        }
    }

    private fun GameTestScope.restored(fight: MoonsOfPerilScript.Fight): Int = script().jaguarCounts(fight, player)?.third ?: 0

    /** One of the glyph's tiles next to her (the jaguar's cleave doesn't reach), and one of its outer ones. */
    private fun innerTile(sigil: CoordGrid): CoordGrid = BloodMoon.innerTile(Moon.Blood, sigil)

    private fun outerTile(sigil: CoordGrid): CoordGrid = BloodMoon.outerTile(Moon.Blood, sigil)

    /**
     * A floor tile east of her 5x5, off every glyph place and the pools' ring: one of the 355 her chamber's real
     * collision reaches from her landing (BloodMoonRouteTest checks it there as FIGHT_FLOOR); open on the map, checked.
     */
    private fun GameTestScope.open(deps: Deps): CoordGrid {
        allocZoneCollision(FLOOR)
        val flags = deps.collision[FLOOR.x, FLOOR.z, FLOOR.level]
        check(flags and FLOOR_BLOCKS == 0) { "$FLOOR is blocked on the map: flags 0x${flags.toString(16)}" }
        val far = MoonsOfPerilScript.GLYPH_OFFSETS.map { (dx, dz) -> Moon.Blood.southWest.translate(dx, dz) }
        check(far.all { FLOOR.chebyshevDistance(it) > MoonsOfPerilScript.GLYPH_SIZE }) { "$FLOOR is by a glyph place" }
        return FLOOR
    }

    private fun script(): MoonsOfPerilScript = checkNotNull(MoonsOfPerilScript.live) { "the Moons' script isn't running" }

    private fun fight(boss: Npc): MoonsOfPerilScript.Fight = checkNotNull(script().fightOf(boss)) { "no fight" }

    private fun GameTestScope.enter(deps: Deps): Npc {
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = CLOCK_WARMUP)
        BossArenas.enter(player, Moon.Blood.key)
        val boss =
            checkNotNull(deps.npcs.firstOrNull { it.type.internalName == MAIN && it.isSlotAssigned && it.hitpoints > 0 }) {
                "no $MAIN spawned"
            }
        boss.infoProtocol = ObservedNpcInfo
        boss.regenClock = Int.MAX_VALUE
        // The tests' own hits only: she makes none of hers. A finite hold (canRetaliate adds to her action delay).
        boss.actionDelay = deps.clock.cycle + TEST_HOLD
        checkNotNull(script().fightOf(boss)) { "her arena's spawn started no fight" }
        player.placeAt(script().glyph(fight(boss)))
        return boss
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
        const val MAIN = "pmoon_boss_blood_moon"
        const val JAGUAR = "pmoon_boss_jaguar"
        /** The flags that stop a step onto a tile's floor (the route finder's FLOOR_BLOCKED, and a loc). */
        const val FLOOR_BLOCKS = CollisionFlag.BLOCK_WALK or CollisionFlag.GROUND_DECOR or CollisionFlag.LOC
        const val SUBDUED = "pmoon_boss_blood_dead"
        const val BLUE_SUBDUED = "pmoon_boss_blue_dead"
        /** npc_djinn_03_combo, npc_djinn_03_idle (the rig has no block seq), npc_djinn_03_ending (seq.sym). */
        val HER_SEQS = listOf(11014, 11006, 11015)
        /** blood_jaguar_combat_melee, npc_lynx_combat_idle (no block seq), blood_jaguar_combat_death (seq.sym). */
        val JAGUAR_SEQS = listOf(12491, 9091, 12492)
        /** A hit on a jaguar: 20% of it is 5. */
        const val JAGUAR_HIT = 25
        /** Enough more hits to pass 20 restored. */
        const val RESTORE_HITS = 5
        /** Hits landing in one tick: 120 in all, each under its 100 health. */
        const val BIG_HITS = 2
        const val BIG_HIT = 60
        /** Twice the jaguar's combat level (40): the hunt skips a player above it. */
        const val HUNTED_LEVEL = 80
        const val JAGUAR_HUNT_RANGE = 10
        const val PLAYER_HP = 99
        const val PLAYER_LOW = 40
        const val LOW = 200
        /** Longer than any test here. */
        const val TEST_HOLD = 100_000
        const val CLOCK_WARMUP = 10
        const val HIT = 20
        const val HIT_TICKS = 2
        /** The floor tile of [open], east of her 5x5 (BloodMoonRouteTest's FIGHT_FLOOR). */
        val FLOOR = CoordGrid(1400, 9632, 0)
        /** A few of her rain's waves (specs/blood_moon.toml rain_every_ticks 3, rain_fall_ticks 2). */
        const val RAIN_WATCH = 12
        /** Two of her jaguars' attacks (jaguar_every_ticks 4). */
        const val JAGUAR_WATCH = 10
        const val CLEAR_RADIUS = 4
        const val UNDER_TICKS = 12
        /** Her death seq, the hit's tick and room. */
        const val DEATH_TICKS = 10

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
                PlayerDeathScript::class,
                PrayerTabScript::class,
                BossToolkitScript::class,
                LunarChestScript::class,
                BossSpecEngineScript::class,
                BossArenaScript::class,
                BossMovesScript::class,
                MoonsOfPerilScript::class,
            )
    }
}
