package org.rsmod.content.bosses.moons

import java.util.IdentityHashMap
import kotlin.math.max
import kotlin.math.sign
import org.rsmod.api.combat.manager.PlayerAccuracyOverrides
import org.rsmod.api.player.freeze.FrozenClicks
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.freeze.unfreeze
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossHitOnHimEvent
import org.rsmod.content.bosses.toolkit.contains
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.map.collision.isWalkBlocked
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Eclipse Moon's own parts ([MoonsOfPerilScript] runs the glyph and the curse's count). Wiki "Eclipse Moon",
 * "Moons of Peril/Strategies" (Eclipse Moon):
 * - Her curse: "Glancing attacks reduce your max hit by 12 (8 during the Clone phase) ... This occurs at a random chance
 *   scaling up to 100% at 100 stacks of the curse", with "Blinded by the Eclipse Moon's light, your attack glances off
 *   its shield!". Here a cut of the max hit of the player's attack on her ([PlayerAccuracyOverrides.registerMaxHitCut]),
 *   rolled once a max is worked out: each hit of a many-hit special by itself where it works out its own max. Hits that
 *   roll no player max (thralls, a cannon, recoil, Vengeance, poison) never glance. Our choice, not sourced: the
 *   Saradomin sword's extra 1-16 Magic hit (no max) is never cut, and the granite hammer's flat +5 stays whole (its roll
 *   up to the cut max - 5, then + 5).
 * - Flat armour 6, "reduced to 4 during her Clone special attack", where "Only melee weapons will damage the boss during
 *   this phase" (her spec's `flat_armour`, and its `hit_hook` here: [hitOnHer]).
 * - New Moon, Searing Rays: "A moon shield will appear, and the Eclipse Moon will forcefully shove you behind it ... rays
 *   of light, which can be avoided by moving alongside the moon shield. The shield will make one full rotation"; "Getting
 *   hit deals minor damage, but results in a large increase to the boss's blinding effect. When successfully avoiding a
 *   projectile, the boss will instead take a varying amount of damage. This damage cannot drop its health below 1."
 * - Full Moon, Clones: "You are shoved to the centre of the room and are bound in place. Clones ... attacking you in five
 *   cycles of three ... You must face your character toward each clone as it spawns ... Doing so will parry the incoming
 *   attack, sending an undelayed attack back at the boss"; "Accuracy is increased to 100% for each parry"; "only the last
 *   click matters". A bound player's click is kept as the way they face ([FrozenClicks]).
 * Estimates (the spec's [estimates]: the Wiki gives no number): the shield's path and pauses, the rays' timing and
 * damage, the curse a ray adds, the clones' timing, distance and damage; the player's tile in the Clones (beside her
 * south side, so a parry's melee reaches her).
 */
internal class EclipseMoonSpecials(
    private val moons: MoonsOfPerilScript,
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val collision: CollisionFlagMap,
    private val mapClock: MapClock,
    private val npcInteractions: NpcInteractions,
) {
    /** Her template: specs/eclipse_moon.toml (its [estimates] are her specials' numbers). */
    private val spec: BossSpec = BossSpecLoader.load(EclipseMoon.KEY)

    /** One running special of hers: [full] = the Clones, else Searing Rays. */
    class Special(val full: Boolean, val startedAt: Int) {
        var shield: Npc? = null
        /** The shield's tile on its ring ([ring]) and the ticks it still pauses on a corner. */
        var step: Int = 0
        var pause: Int = 0
        var ring: List<CoordGrid> = emptyList()
        val clones = ArrayList<Clone>()
        /** The clones still to come: their spawn tick (from the special's start). */
        val due = ArrayList<Int>()
        var endsAt: Int = 0
        /** The players bound in the Clones. */
        val bound: MutableSet<Player> = mutableSetOf()
    }

    class Clone(val npc: Npc, val player: Player, val dx: Int, val dz: Int, val attackAt: Int)

    private val specials = IdentityHashMap<MoonsOfPerilScript.Fight, Special>()
    /** A parry's attack: the player and the last tick its sure hit holds. */
    private val parries = IdentityHashMap<Player, Int>()

    fun ScriptContext.bind() {
        onEvent<BossHitOnHimEvent> { if (name == EclipseMoon.HIT_HOOK) hitOnHer(this) }
        PlayerAccuracyOverrides.registerMaxHitCut(EclipseMoon.KEY) { player, npc, _ -> glance(player, npc) }
        PlayerAccuracyOverrides.registerSureHit(EclipseMoon.KEY) { player, npc ->
            val until = parries[player]
            until != null && mapClock.cycle <= until && isHers(player, npc)
        }
    }

    private fun estimate(name: String): Int = (spec.estimates.getValue(name) as Number).toInt()

    fun specialOf(fight: MoonsOfPerilScript.Fight): Special? = specials[fight]

    /** [player] is in [npc]'s own Eclipse fight (the only one her rules answer for). */
    private fun isHers(player: Player, npc: Npc): Boolean {
        val fight = moons.fightOf(npc) ?: return false
        return fight.moon == Moon.Eclipse && player in fight.fighters
    }

    /* The curse */

    /** The cut of [player]'s max hit on [npc] for this one roll: her glance, by the curse's chance (0: none). */
    fun glance(player: Player, npc: Npc): Int {
        val fight = moons.fightOf(npc) ?: return 0
        if (fight.moon != Moon.Eclipse) return 0
        val fighter = fight.fighters[player] ?: return 0
        if (random.of(0, EclipseMoon.GLANCE_ALWAYS - 1) >= fighter.curse) return 0
        player.mes(EclipseMoon.GLANCE_MESSAGE)
        return if (specials[fight]?.full == true) EclipseMoon.GLANCE_CLONES else EclipseMoon.GLANCE
    }

    /** Her `hit_hook`: in her Clones only melee hurts her, and her armour is 4. */
    fun hitOnHer(event: BossHitOnHimEvent) {
        val fight = moons.fightOf(event.npc)
        if (fight != null && specials[fight]?.full == true) {
            event.armour = EclipseMoon.CLONES_ARMOUR
            if (event.type != HitType.Melee) event.damage = 0
        }
        event.answer()
    }

    fun start(fight: MoonsOfPerilScript.Fight, full: Boolean) {
        val special = Special(full, mapClock.cycle)
        specials[fight] = special
        if (full) clones(fight, special) else rays(fight, special)
    }

    fun tick(fight: MoonsOfPerilScript.Fight, now: Int) {
        val special = specials[fight] ?: return
        val age = now - special.startedAt
        if (special.full) clonesTick(fight, special, age, now) else raysTick(fight, special, age)
    }

    fun end(fight: MoonsOfPerilScript.Fight) {
        val special = specials.remove(fight) ?: return
        clear(special)
    }

    private fun clear(special: Special) {
        val npcs = special.clones.map { it.npc } + listOfNotNull(special.shield)
        for (npc in npcs) if (npc.isSlotAssigned) runCatching { npcRepo.del(npc, Int.MAX_VALUE) }
        special.clones.clear()
        special.shield = null
        for (player in special.bound) free(player)
        special.bound.clear()
    }

    private fun done(fight: MoonsOfPerilScript.Fight, special: Special) {
        clear(special)
        specials.remove(fight)
        moons.specialDone(fight)
    }

    /** [player] left [fight]: nothing of her specials holds them. */
    fun left(fight: MoonsOfPerilScript.Fight, player: Player) {
        if (specials[fight]?.bound?.remove(player) == true) free(player)
        parries.remove(player)
    }

    private fun free(player: Player) {
        FrozenClicks.clear(player)
        if (player.isSlotAssigned) player.unfreeze(clearImmunity = true)
    }

    /* Searing Rays (new moon) */

    private fun rays(fight: MoonsOfPerilScript.Fight, special: Special) {
        special.ring = ring(fight.moon.southWest, estimate("shield_ring"))
        val start = special.ring.first()
        val shield = Npc(npcTypes[MoonNpcs.eclipse_shield], start)
        npcRepo.add(shield, special.ring.size * (1 + estimate("shield_corner_ticks")) + RAY_EXTRA_TICKS)
        shield.noneMode()
        special.shield = shield
        // Shoved behind it.
        val behind = outward(fight.moon.southWest, start)
        for (player in moons.inside(fight)) {
            player.clearInteraction()
            PathingEntityCommon.telejump(player, collision, behind)
        }
    }

    private fun raysTick(fight: MoonsOfPerilScript.Fight, special: Special, age: Int) {
        val shield = special.shield ?: return done(fight, special)
        if (age > 0 && age % estimate("ray_every_ticks") == 0) {
            for (player in moons.inside(fight)) ray(fight, player, shield.coords)
        }
        if (special.pause > 0) {
            special.pause--
            return
        }
        special.step++
        if (special.step >= special.ring.size) return done(fight, special)
        val next = special.ring[special.step]
        PathingEntityCommon.telejump(shield, collision, next)
        if (isCorner(fight.moon.southWest, estimate("shield_ring"), next)) special.pause = estimate("shield_corner_ticks")
    }

    /** A ray at [player]: behind the shield it hits her instead (never below 1 health). */
    private fun ray(fight: MoonsOfPerilScript.Fight, player: Player, shield: CoordGrid) {
        if (player.hitpoints <= 0) return
        if (covered(fight.moon.southWest, estimate("shield_ring"), shield, player.coords)) {
            val npc = fight.npc
            val damage = random.of(1, estimate("ray_boss_max"))
            npc.hitpoints = max(1, minOf(npc.hitpoints, npc.hitpoints - damage))
            return
        }
        player.queueHit(fight.npc, 1, HitType.Typeless, random.of(1, estimate("ray_max")))
        moons.curse(fight, player, estimate("ray_curse"))
    }

    /* Clones (full moon) */

    private fun clones(fight: MoonsOfPerilScript.Fight, special: Special) {
        val every = estimate("clone_every_ticks")
        val cycle = CLONES_PER_CYCLE * every + estimate("clone_cycle_ticks")
        for (c in 0 until CLONE_CYCLES) for (k in 0 until CLONES_PER_CYCLE) special.due += 1 + c * cycle + k * every
        special.endsAt = special.due.last() + estimate("clone_attack_ticks") + 1
        val centre = centre(fight.moon)
        for (player in moons.inside(fight)) {
            player.clearInteraction()
            PathingEntityCommon.telejump(player, collision, centre)
            FrozenClicks.clear(player)
            player.unfreeze(clearImmunity = true)
            player.freeze(special.endsAt + 1, immunityTicks = 0)
            special.bound += player
        }
    }

    private fun clonesTick(fight: MoonsOfPerilScript.Fight, special: Special, age: Int, now: Int) {
        for (clone in special.clones.filter { it.attackAt <= now }) {
            special.clones -= clone
            if (clone.npc.isSlotAssigned) runCatching { npcRepo.del(clone.npc, Int.MAX_VALUE) }
            attack(fight, clone, now)
        }
        while (special.due.isNotEmpty() && special.due.first() <= age) {
            special.due.removeAt(0)
            for (player in special.bound.toList()) spawnClone(fight, special, player, now)
        }
        if (age >= special.endsAt) done(fight, special)
    }

    private fun spawnClone(fight: MoonsOfPerilScript.Fight, special: Special, player: Player, now: Int) {
        if (!player.isSlotAssigned || player.hitpoints <= 0) return
        val distance = estimate("clone_distance")
        val sides =
            DIRECTIONS.filter { (dx, dz) ->
                val tile = player.coords.translate(dx * distance, dz * distance)
                spec.contains(tile) && !inBox(fight.moon.southWest, tile) && !collision.isWalkBlocked(tile)
            }
        if (sides.isEmpty()) return
        val (dx, dz) = sides[random.of(0, sides.size - 1)]
        val npc = Npc(npcTypes[MoonNpcs.eclipse_clone], player.coords.translate(dx * distance, dz * distance))
        npcRepo.add(npc, estimate("clone_attack_ticks") + CLONE_EXTRA_TICKS)
        npc.noneMode()
        special.clones += Clone(npc, player, dx, dz, now + estimate("clone_attack_ticks"))
    }

    /** A clone's attack: parried if [Clone.player] faces it (their last click), else it hits them. */
    private fun attack(fight: MoonsOfPerilScript.Fight, clone: Clone, now: Int) {
        val player = clone.player
        if (!player.isSlotAssigned || player.hitpoints <= 0 || player !in fight.fighters) return
        if (faces(player, clone.dx, clone.dz)) {
            // The parry: an attack back at her now (no wait for the weapon), sure to land.
            parries[player] = now + PARRY_TICKS
            player.actionDelay = now
            npcInteractions.interact(player, fight.npc, InteractionOp.Op2)
            return
        }
        // Hers (the clone is gone by now, and a hit from a removed npc never lands).
        player.queueHit(fight.npc, 1, HitType.Typeless, random.of(1, estimate("clone_max")))
    }

    /** [player]'s last click while bound points the way of ([dx], [dz]). */
    fun faces(player: Player, dx: Int, dz: Int): Boolean {
        val (at, _) = FrozenClicks.last(player) ?: return false
        return (at.x - player.coords.x).sign == dx && (at.z - player.coords.z).sign == dz
    }

    companion object {
        const val CLONE_CYCLES: Int = 5
        const val CLONES_PER_CYCLE: Int = 3
        /** Estimates: how long a clone or the shield may outlive its part before it is removed. */
        const val CLONE_EXTRA_TICKS: Int = 4
        const val RAY_EXTRA_TICKS: Int = 8
        /** A parry's sure hit holds for its tick and the next (the attack may land a tick on). */
        const val PARRY_TICKS: Int = 1
        val DIRECTIONS: List<Pair<Int, Int>> = listOf(-1 to -1, 0 to -1, 1 to -1, -1 to 0, 1 to 0, -1 to 1, 0 to 1, 1 to 1)

        /** The player's tile in her Clones: beside the middle of her south side (an estimate). */
        fun centre(moon: Moon): CoordGrid = moon.southWest.translate(MoonsOfPerilScript.MOON_SIZE / 2, -1)

        fun inBox(sw: CoordGrid, tile: CoordGrid): Boolean =
            tile.x - sw.x in 0 until MoonsOfPerilScript.MOON_SIZE && tile.z - sw.z in 0 until MoonsOfPerilScript.MOON_SIZE

        /** How far [tile] is from her 5x5 (0 inside it). */
        fun distance(sw: CoordGrid, tile: CoordGrid): Int {
            val last = MoonsOfPerilScript.MOON_SIZE - 1
            val dx = max(0, max(sw.x - tile.x, tile.x - (sw.x + last)))
            val dz = max(0, max(sw.z - tile.z, tile.z - (sw.z + last)))
            return max(dx, dz)
        }

        /** The shield's square ring [d] tiles out from her 5x5, clockwise from its south-west corner. */
        fun ring(sw: CoordGrid, d: Int): List<CoordGrid> {
            val minX = sw.x - d
            val minZ = sw.z - d
            val maxX = sw.x + MoonsOfPerilScript.MOON_SIZE - 1 + d
            val maxZ = sw.z + MoonsOfPerilScript.MOON_SIZE - 1 + d
            val tiles = ArrayList<CoordGrid>()
            for (z in minZ until maxZ) tiles += CoordGrid(minX, z, sw.level)
            for (x in minX until maxX) tiles += CoordGrid(x, maxZ, sw.level)
            for (z in maxZ downTo minZ + 1) tiles += CoordGrid(maxX, z, sw.level)
            for (x in maxX downTo minX + 1) tiles += CoordGrid(x, minZ, sw.level)
            return tiles
        }

        fun isCorner(sw: CoordGrid, d: Int, tile: CoordGrid): Boolean {
            val last = MoonsOfPerilScript.MOON_SIZE - 1
            val xEdge = tile.x == sw.x - d || tile.x == sw.x + last + d
            val zEdge = tile.z == sw.z - d || tile.z == sw.z + last + d
            return xEdge && zEdge
        }

        /** The tile a step further from her than [tile] (diagonal at a corner). */
        fun outward(sw: CoordGrid, tile: CoordGrid): CoordGrid {
            val last = MoonsOfPerilScript.MOON_SIZE - 1
            val dx = if (tile.x < sw.x) -1 else if (tile.x > sw.x + last) 1 else 0
            val dz = if (tile.z < sw.z) -1 else if (tile.z > sw.z + last) 1 else 0
            return tile.translate(dx, dz)
        }

        /** Behind the shield: one tile further out than its ring, and beside it. */
        fun covered(sw: CoordGrid, d: Int, shield: CoordGrid, tile: CoordGrid): Boolean =
            tile.level == shield.level &&
                distance(sw, tile) == d + 1 &&
                max(kotlin.math.abs(tile.x - shield.x), kotlin.math.abs(tile.z - shield.z)) <= 1
    }
}

/** The Eclipse Moon's numbers and lines ([EclipseMoonSpecials]). */
public object EclipseMoon {
    /** Her spec's key (specs/eclipse_moon.toml). */
    public const val KEY: String = "eclipse_moon"
    /** Her spec's `hit_hook`. */
    public const val HIT_HOOK: String = "eclipse_hits"
    /** Her curse's stacks at which every attack glances. */
    public const val GLANCE_ALWAYS: Int = 100
    public const val GLANCE: Int = 12
    public const val GLANCE_CLONES: Int = 8
    public const val CLONES_ARMOUR: Int = 4
    public const val GLANCE_MESSAGE: String = "<col=ff8e32>Blinded by the Eclipse Moon's light, your attack glances off its shield!</col>"
}
