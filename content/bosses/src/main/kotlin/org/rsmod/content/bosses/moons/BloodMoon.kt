package org.rsmod.content.bosses.moons

import java.util.IdentityHashMap
import kotlin.math.max
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.statHeal
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossHitLandsEvent
import org.rsmod.content.bosses.toolkit.BossHitOnHimEvent
import org.rsmod.content.bosses.toolkit.BossSolo
import org.rsmod.content.bosses.toolkit.contains
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.map.collision.isWalkBlocked
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Blood Moon's own parts ([MoonsOfPerilScript] runs the glyph and the curse's count). Wiki "Blood Moon", "Moons of
 * Peril/Strategies" (Blood Moon):
 * - Her three hits heal her: "1x and 2x for the first 2 taken hits respectively ... The healing on the 3rd hit is 3x the
 *   damage dealt, with a minimum of 30 and a maximum of 50 healed" ([chainHit]: each hit that got through, by the damage
 *   it was queued with).
 * - Full Moon, Blood Rain: "The Blood Moon will disappear and rain blood from above, forming temporary pools of blood
 *   throughout the room ... Getting hit by a blood pool will deal up to 9 damage, and the Blood Moon will heal for 2x
 *   the damage dealt. Standing off the pools will deal minor chip damage to her." She is gone: hits on her do nothing
 *   (her spec's `hit_hook`: [hitOnHer]). Our choice: she stays in view (the game hides her).
 * - New Moon, Blood Jaguar: "Eight blood jaguars will appear around the arena, with the Blood Moon dealing up to 15
 *   damage onto the player in order to create them. Eyatlalli will have one of the eight moon symbols glow, indicating
 *   where the player must stand to avoid being hurt from the curse" (the glyph burns through it). "The jaguars attack
 *   with a cleave-style melee attack on the two tiles in front of them, which can deal up to 9 damage, while the blood
 *   pools can deal up to 6 damage. The pools will despawn slightly before the jaguar attacks. Any damage incurred from
 *   these attacks will heal the Blood Moon for 3x and 2x the damage respectively. The Blood Moon will summon seven sets
 *   of blood pools before concluding the attack, while the jaguars will attack six times." "Players must attack the
 *   jaguar to restore their lost health and can restore up to 25 health in this manner." The jaguar's own page is kept
 *   for that: about 20% of the damage dealt, up to 20 until more damage is taken ([BloodMoon.RESTORE_MAX]).
 * Here a jaguar stands outside each sigil, facing it: its cleave is the sigil's outer two tiles; the pools ring her
 * 5x5 one tile out (each sigil's inner two tiles among them). On the glyph a player keeps to its outer tiles while
 * the pools are down and steps to its inner tiles as the jaguar attacks. A jaguar is never killed (topped up before
 * each hit: our choice). Every hit of her specials is hers (never a jaguar's or a pool's, npcs or locs that go).
 * Estimates (the spec's [estimates]: the Wiki gives no number): the rain's waves, timing, pools and chip; the
 * jaguars' and pools' timing; the pools' ring.
 */
internal class BloodMoonSpecials(
    private val moons: MoonsOfPerilScript,
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val collision: CollisionFlagMap,
    private val mapClock: MapClock,
    private val locRepo: LocRepository,
    private val players: PlayerList,
) {
    /** Her template: specs/blood_moon.toml (its [estimates] are her specials' numbers). */
    private val spec: BossSpec = BossSpecLoader.load(BloodMoon.KEY)

    /** One running special of hers: [full] = Blood Rain, else Blood Jaguar. */
    class Special(val full: Boolean, val startedAt: Int) {
        /** Blood Rain: tile -> the tick its blood lands (falling) and the tick its pool goes. */
        val falling: MutableMap<CoordGrid, Int> = HashMap()
        val pools: MutableMap<CoordGrid, Int> = HashMap()
        var endsAt: Int = 0
        /** Blood Jaguar: the jaguars, and each player's health restored by hitting one so far. */
        val jaguars = ArrayList<Jaguar>()
        val restored: MutableMap<Player, Int> = IdentityHashMap()
        /** Blood Jaguar's counts so far (tests). */
        var poolSets: Int = 0
        var cleaves: Int = 0
        /** Its age at its last tick. */
        var lastAge: Int = 0
    }

    class Jaguar(val npc: Npc, val cleave: List<CoordGrid>)

    private val specials = IdentityHashMap<MoonsOfPerilScript.Fight, Special>()

    /** Each jaguar's damage queued on it and not landed yet. */
    private val unlanded = IdentityHashMap<Npc, Int>()

    fun ScriptContext.bind() {
        onEvent<BossHitOnHimEvent> { if (name == BloodMoon.HIT_HOOK) hitOnHer(this) }
        // A jaguar never answers back (its cleave is the special's), and is never killed: as a hit is queued its health
        // is topped up above every hit still to land on it, with room (so 100 or more in one tick never kills it).
        onNpcQueue(MoonNpcs.jaguar, queues.com_retaliate_player) {}
        onModifyNpcHit(MoonNpcs.jaguar) {
            val pending = (unlanded[npc] ?: 0) + max(0, hit.damage)
            unlanded[npc] = pending
            npc.hitpoints = maxOf(npc.hitpoints, npc.baseHitpointsLvl, pending + JAGUAR_SPARE_HP)
        }
        onNpcHit(MoonNpcs.jaguar) {
            val left = (unlanded[npc] ?: 0) - max(0, hit.damage)
            if (left > 0) unlanded[npc] = left else unlanded.remove(npc)
            if (hit.damage <= 0) return@onNpcHit
            val player = hit.resolvePlayerSource(players) ?: return@onNpcHit
            restore(npc, player, hit.damage)
        }
    }

    private fun estimate(name: String): Int = (spec.estimates.getValue(name) as Number).toInt()

    fun specialOf(fight: MoonsOfPerilScript.Fight): Special? = specials[fight]

    /* Her three hits */

    /** A hit of her three that got through to [event]'s player: she heals by its damage (1x, 2x, 3x within 30-50). */
    fun chainHit(fight: MoonsOfPerilScript.Fight, event: BossHitLandsEvent) {
        val index = event.index
        event.dealt = { damage ->
            val amount =
                when (index) {
                    0 -> damage
                    1 -> damage * 2
                    else -> (damage * 3).coerceIn(BloodMoon.THIRD_HEAL_MIN, BloodMoon.THIRD_HEAL_MAX)
                }
            heal(fight, amount)
        }
    }

    /** She heals [amount] (her one health, solo-scaled as any heal of a listed boss), never above her full health. */
    private fun heal(fight: MoonsOfPerilScript.Fight, amount: Int) {
        val npc = fight.npc
        if (amount <= 0 || !npc.isSlotAssigned || npc.hitpoints <= 0) return
        npc.hitpoints = minOf(npc.baseHitpointsLvl, npc.hitpoints + BossSolo.heal(npc, amount))
    }

    /** Her hit of up to [max] on [player]; she heals [times] the damage it was queued with. */
    private fun hurt(fight: MoonsOfPerilScript.Fight, player: Player, max: Int, times: Int): Int {
        if (player.hitpoints <= 0) return 0
        val sent = player.queueHit(fight.npc, 1, HitType.Typeless, random.of(1, max))
        heal(fight, sent.damage * times)
        if (sent.damage > 0) damageTaken(fight, player)
        return sent.damage
    }

    /**
     * [player] took damage in [fight] (hers, or the glyph's burn): a jaguar's hits restore again (Wiki "Blood jaguar":
     * past 20, "unless more damage is taken").
     */
    fun damageTaken(fight: MoonsOfPerilScript.Fight, player: Player) {
        specials[fight]?.restored?.remove(player)
    }

    /** Her `hit_hook`: in Blood Rain she is gone, and nothing hurts her. */
    fun hitOnHer(event: BossHitOnHimEvent) {
        val fight = moons.fightOf(event.npc)
        if (fight != null && specials[fight]?.full == true) event.damage = 0
        event.answer()
    }

    fun start(fight: MoonsOfPerilScript.Fight, full: Boolean) {
        val special = Special(full, mapClock.cycle)
        specials[fight] = special
        if (full) rain(special) else jaguars(fight, special)
    }

    fun tick(fight: MoonsOfPerilScript.Fight, now: Int) {
        val special = specials[fight] ?: return
        val age = now - special.startedAt
        special.lastAge = age
        if (special.full) rainTick(fight, special, age) else jaguarTick(fight, special, age)
    }

    fun end(fight: MoonsOfPerilScript.Fight) {
        val special = specials.remove(fight) ?: return
        clear(special)
    }

    private fun clear(special: Special) {
        for (jaguar in special.jaguars) {
            unlanded.remove(jaguar.npc)
            if (jaguar.npc.isSlotAssigned) runCatching { npcRepo.del(jaguar.npc, Int.MAX_VALUE) }
        }
        special.jaguars.clear()
        special.falling.clear()
        special.pools.clear()
        special.restored.clear()
    }

    private fun done(fight: MoonsOfPerilScript.Fight, special: Special) {
        clear(special)
        specials.remove(fight)
        moons.specialDone(fight)
    }

    /** [player] left [fight]: what they restored goes with them. */
    fun left(fight: MoonsOfPerilScript.Fight, player: Player) {
        specials[fight]?.restored?.remove(player)
    }

    /* Blood Rain (full moon) */

    private fun rain(special: Special) {
        val every = estimate("rain_every_ticks")
        special.endsAt = estimate("rain_waves") * every + estimate("rain_fall_ticks") + estimate("rain_pool_ticks") + 1
    }

    private fun rainTick(fight: MoonsOfPerilScript.Fight, special: Special, age: Int) {
        val now = mapClock.cycle
        val every = estimate("rain_every_ticks")
        // A wave every few ticks from her start: the first a few ticks in.
        if (age > 0 && age % every == 0 && age / every <= estimate("rain_waves")) drops(fight, special, now)
        // The blood that lands now: a pool, and her chip for each player standing clear of every pool.
        val landing = special.falling.filterValues { it <= now }.keys
        if (landing.isNotEmpty()) {
            for (tile in landing) {
                special.falling.remove(tile)
                special.pools[tile] = now + estimate("rain_pool_ticks")
                show(tile, MoonLocs.blood_pool, estimate("rain_pool_ticks"))
            }
            for (player in moons.inside(fight)) if (player.coords !in special.pools) chip(fight)
        }
        special.pools.values.removeAll { it < now }
        for (player in moons.inside(fight)) if (player.coords in special.pools) hurt(fight, player, BloodMoon.RAIN_MAX, BloodMoon.RAIN_HEAL)
        if (age >= special.endsAt) done(fight, special)
    }

    /** A wave: blood falls on each player's tile and on [rain_pools] others in her chamber. */
    private fun drops(fight: MoonsOfPerilScript.Fight, special: Special, now: Int) {
        val lands = now + estimate("rain_fall_ticks")
        val tiles = LinkedHashSet<CoordGrid>()
        for (player in moons.inside(fight)) tiles += player.coords
        val min = checkNotNull(spec.arena.southWest)
        val maxTile = checkNotNull(spec.arena.northEast)
        var tries = 0
        var placed = 0
        while (placed < estimate("rain_pools") && tries++ < RAIN_TRIES) {
            val tile = CoordGrid(random.of(min.x, maxTile.x), random.of(min.z, maxTile.z), fight.npc.coords.level)
            if (!floor(fight, tile) || !tiles.add(tile)) continue
            placed++
        }
        for (tile in tiles) {
            special.falling[tile] = lands
            show(tile, MoonLocs.blood_rain, estimate("rain_fall_ticks"))
        }
    }

    /** Her minor chip off the pools (never below 1 health). */
    private fun chip(fight: MoonsOfPerilScript.Fight) {
        val npc = fight.npc
        val damage = random.of(1, estimate("rain_chip_max"))
        npc.hitpoints = max(1, minOf(npc.hitpoints, npc.hitpoints - damage))
    }

    /* Blood Jaguar (new moon) */

    private fun jaguars(fight: MoonsOfPerilScript.Fight, special: Special) {
        fight.glyphInSpecial = true
        val every = estimate("jaguar_every_ticks")
        special.endsAt = BloodMoon.POOL_SETS * every + JAGUAR_FIRST
        // Her sap: the health that makes them.
        for (player in moons.inside(fight)) hurt(fight, player, BloodMoon.SAP_MAX, 0)
        val size = npcTypes[MoonNpcs.jaguar].size
        for (focus in 0 until MoonsOfPerilScript.SIGILS) {
            val sigil = MoonsOfPerilScript.glyphTile(fight.moon, focus)
            val (at, cleave) = jaguarPlace(fight.moon, sigil, size)
            val npc = Npc(npcTypes[MoonNpcs.jaguar], at)
            npcRepo.add(npc, special.endsAt + JAGUAR_EXTRA_TICKS)
            // No hunt of its own (the world's aggressive_npcs.tsv row would hunt and bite): its cleave is the special's.
            npc.setHunt(0)
            // No regen: it would step a topped-up health back down toward full, under the hits still to land.
            npc.regenClock = Int.MAX_VALUE
            npc.noneMode()
            npc.faceSquare(cleave.first())
            special.jaguars += Jaguar(npc, cleave)
        }
    }

    private fun jaguarTick(fight: MoonsOfPerilScript.Fight, special: Special, age: Int) {
        val set = setAt(age)
        if (set != null && (age - JAGUAR_FIRST) % estimate("jaguar_every_ticks") == 0) {
            special.poolSets++
            for (tile in poolRing(fight.moon)) if (floor(fight, tile)) show(tile, MoonLocs.blood_pool, poolTicks())
        }
        if (set != null && poolsUp(age)) {
            val ring = poolRing(fight.moon).toSet()
            for (player in moons.inside(fight)) if (player.coords in ring) hurt(fight, player, BloodMoon.POOL_MAX, BloodMoon.POOL_HEAL)
        }
        if (cleavesAt(age)) {
            special.cleaves++
            for (jaguar in special.jaguars) {
                if (jaguar.npc.isSlotAssigned) jaguar.npc.anim(BloodSeqs.jaguar_attack)
                for (player in moons.inside(fight)) {
                    if (player.coords in jaguar.cleave) hurt(fight, player, BloodMoon.JAGUAR_MAX, BloodMoon.JAGUAR_HEAL)
                }
            }
        }
        if (age >= special.endsAt) done(fight, special)
    }

    /** The pool set (0-6) running at [age], or null outside them. */
    private fun setAt(age: Int): Int? {
        if (age < JAGUAR_FIRST) return null
        val set = (age - JAGUAR_FIRST) / estimate("jaguar_every_ticks")
        return set.takeIf { it < BloodMoon.POOL_SETS }
    }

    private fun poolTicks(): Int = estimate("jaguar_every_ticks") - 1

    /** The pools are down at [age] (they go a tick before the jaguars attack). */
    fun poolsUp(age: Int): Boolean {
        val set = setAt(age) ?: return false
        return (age - JAGUAR_FIRST) - set * estimate("jaguar_every_ticks") < poolTicks()
    }

    /** The jaguars attack at [age]: the last tick of each of the first six pool sets. */
    fun cleavesAt(age: Int): Boolean {
        val set = setAt(age) ?: return false
        return set < BloodMoon.CLEAVES && (age - JAGUAR_FIRST) - set * estimate("jaguar_every_ticks") == poolTicks()
    }

    /**
     * [player] hit a jaguar for [damage]: [BloodMoon.RESTORE_PERCENT] of it back as health (rounded), up to
     * [BloodMoon.RESTORE_MAX] since the last damage they took (Wiki "Blood jaguar").
     */
    private fun restore(jaguar: Npc, player: Player, damage: Int) {
        val fight = moons.fightOf(player) ?: return
        val special = specials[fight] ?: return
        if (special.full || special.jaguars.none { it.npc === jaguar } || player !in fight.fighters) return
        val had = special.restored[player] ?: 0
        val amount = minOf(BloodMoon.restoreOf(damage), BloodMoon.RESTORE_MAX - had)
        if (amount <= 0) return
        special.restored[player] = had + amount
        player.statHeal(stats.hitpoints, amount, percent = 0)
    }

    /* Tiles */

    private fun floor(fight: MoonsOfPerilScript.Fight, tile: CoordGrid): Boolean =
        spec.contains(tile) && !EclipseMoonSpecials.inBox(fight.moon.southWest, tile) && !collision.isWalkBlocked(tile)

    private fun show(tile: CoordGrid, loc: LocType, ticks: Int) {
        if (ticks > 0) locRepo.add(tile, loc, ticks, LocAngle.West, LocShape.GroundDecor)
    }

    companion object {
        /** Estimate: the ticks from her Blood Jaguar's start to its first pool set (her sap and the jaguars first). */
        const val JAGUAR_FIRST: Int = 2
        /** A jaguar's health kept above the damage still to land on it: room to spare (never 0 after it lands). */
        const val JAGUAR_SPARE_HP: Int = 10
        /** Estimates: how long a jaguar may outlive the special before it is removed; tries to place the rain's pools. */
        const val JAGUAR_EXTRA_TICKS: Int = 4
        const val RAIN_TRIES: Int = 200

        /** The pools of her Blood Jaguar: the ring one tile out from her 5x5. */
        fun poolRing(moon: Moon): List<CoordGrid> = EclipseMoonSpecials.ring(moon.southWest, 1)

        /**
         * Where [sigil]'s jaguar (of [size]) stands, just outside the sigil's outer side, and its cleave: the sigil's
         * outer two tiles.
         */
        fun jaguarPlace(moon: Moon, sigil: CoordGrid, size: Int): Pair<CoordGrid, List<CoordGrid>> {
            val sw = moon.southWest
            val last = MoonsOfPerilScript.MOON_SIZE - 1
            return when {
                sigil.z < sw.z -> sigil.translate(0, -size) to listOf(sigil, sigil.translate(1, 0))
                sigil.z > sw.z + last -> sigil.translate(0, 2) to listOf(sigil.translate(0, 1), sigil.translate(1, 1))
                sigil.x < sw.x -> sigil.translate(-size, 0) to listOf(sigil, sigil.translate(0, 1))
                else -> sigil.translate(2, 0) to listOf(sigil.translate(1, 0), sigil.translate(1, 1))
            }
        }

        /** The glyph's inner two tiles (next to her), where the jaguar's cleave doesn't reach. */
        fun innerTiles(moon: Moon, sigil: CoordGrid): List<CoordGrid> {
            val cleave = jaguarPlace(moon, sigil, 1).second
            return (0 until MoonsOfPerilScript.GLYPH_SIZE).flatMap { dx ->
                (0 until MoonsOfPerilScript.GLYPH_SIZE).map { dz -> sigil.translate(dx, dz) }
            }.filter { it !in cleave }
        }
    }
}

/** The Blood Moon's numbers ([BloodMoonSpecials]). */
public object BloodMoon {
    /** Her spec's key (specs/blood_moon.toml). */
    public const val KEY: String = "blood_moon"
    /** Her spec's `hit_hook`. */
    public const val HIT_HOOK: String = "blood_hits"
    public const val THIRD_HEAL_MIN: Int = 30
    public const val THIRD_HEAL_MAX: Int = 50
    /** Her heal for the damage of a rain's pool, a jaguar's cleave and a jaguar's pool. */
    public const val RAIN_HEAL: Int = 2
    public const val JAGUAR_HEAL: Int = 3
    public const val POOL_HEAL: Int = 2
    /** "seven sets of blood pools ... the jaguars will attack six times". */
    public const val POOL_SETS: Int = 7
    public const val CLEAVES: Int = 6
    /**
     * Hitting a jaguar: "Approximately 20% of the damage dealt to a jaguar will heal the player. Once a player has
     * regained 20 Hitpoints total, hitting the jaguar will stop restoring Hitpoints unless more damage is taken" (Wiki
     * "Blood jaguar"; its Strategies page says up to 25: the jaguar's own page is kept).
     */
    public const val RESTORE_PERCENT: Int = 20
    public const val RESTORE_MAX: Int = 20

    /** The health a hit of [damage] on a jaguar gives back, before [RESTORE_MAX]: [RESTORE_PERCENT] of it, rounded. */
    public fun restoreOf(damage: Int): Int = (max(0, damage) * RESTORE_PERCENT + 50) / 100

    /**
     * The most a rain's pool, a jaguar's cleave, a jaguar's pool and her sap hit ("up to 9", 9, 6, 15: the
     * Strategies page's; the jaguar's own page gives it a max hit of 5, its plain bite, which it never uses here).
     */
    public const val RAIN_MAX: Int = 9
    public const val JAGUAR_MAX: Int = 9
    public const val POOL_MAX: Int = 6
    public const val SAP_MAX: Int = 15

    /** A tile of [sigil]'s glyph next to her, where its jaguar's cleave doesn't reach (tests, the route). */
    public fun innerTile(moon: Moon, sigil: CoordGrid): CoordGrid = BloodMoonSpecials.innerTiles(moon, sigil).first()

    /** A tile of [sigil]'s glyph its jaguar cleaves, off the pools' ring. */
    public fun outerTile(moon: Moon, sigil: CoordGrid): CoordGrid = BloodMoonSpecials.jaguarPlace(moon, sigil, 1).second.first()
}

internal object BloodSeqs : SeqReferences() {
    val jaguar_attack = find("blood_jaguar_combat_melee")
}
