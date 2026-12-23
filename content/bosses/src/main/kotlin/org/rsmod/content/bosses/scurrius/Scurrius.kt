package org.rsmod.content.bosses.scurrius

import jakarta.inject.Inject
import java.util.ArrayDeque
import java.util.IdentityHashMap
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Scurrius's hooks (specs/scurrius.toml; Wiki "Scurrius", "Scurrius/Strategies", "Giant rat (Scurrius)", "Food Pile").
 * The boss engine chooses his attacks by `[[phases]]`; it publishes his hooks as [BossHookEvent]s, answered here:
 * - `scurrius_eat` (phase two, at 80%): he goes to a Food Pile (the nearest; the Wiki: "random, though usually one close
 *   to him") and eats [BITES] times, a bite every `bite_ticks`, healing 5 or 10 on every second bite (the Wiki: ten eating
 *   animations, five heals). While he eats: no tail ([EATING]) and hits on him do `eating_damage_percent`. Then his
 *   tail again.
 * - `scurrius_centre` (phase three, below 30%): he stops eating and goes to the centre of the lair.
 * - `scurrius_rats`: six giant rats around the lair, at most [WAVES] waves a fight. Any hit of a player kills one; they
 *   hit through Protect from Melee at a quarter. They stay after he dies; his arena's reset takes them.
 */
public class ScurriusScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val npcList: NpcList,
    private val collision: CollisionFlagMap,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    private class Eating(val pile: CoordGrid, val target: Player, var bites: Int = 0, var nextBite: Int = 0, var tick: Int = 0)

    /** Where he is going, out of his fight (a Food Pile, the centre), and whom he fights again there. */
    private class Trip(val to: CoordGrid, val target: Player, val reach: Int) {
        var last: CoordGrid? = null
        /** Ticks in a row he hasn't moved. */
        var still: Int = 0
    }

    private val eating = IdentityHashMap<Npc, Eating>()
    private val trips = IdentityHashMap<Npc, Trip>()
    private val waves = IdentityHashMap<Npc, Int>()
    private val rats = ArrayList<Npc>()

    /** Rolled melee damage per (rat, target), used by the hit modifier in queue order (as WildBears). */
    private val pendingRatHits = HashMap<Long, ArrayDeque<Int>>()

    private lateinit var spec: BossSpec

    override fun ScriptContext.startup() {
        spec = BossSpecLoader.loadAll().first { it.key == KEY }
        onEvent<BossHookEvent> { if (npc.type.internalName == MAIN) answerHook(this) }
        onAiTimer(ScurriusNpcs.boss) { tick(npc) }
        onModifyNpcHit(ScurriusNpcs.boss) { if (npc in eating) hit.damage = hit.damage * EATING_DAMAGE_PERCENT / 100 }
        // Wiki "Giant rat (Scurrius)": "They will always die in a single hit from any weapon."
        onModifyNpcHit(ScurriusNpcs.rat) { if (hit.isFromPlayer) hit.damage = maxOf(hit.damage, npc.hitpoints) }
        onEvent<NpcAttackHitEvent> {
            if (npc.type.internalName == RAT && type == HitType.Melee) {
                pendingRatHits.getOrPut(key(npc.slotId, target)) { ArrayDeque() }.addLast(damage)
            }
        }
        PlayerHitModifiers.register { target -> ratThroughPrayer(this, target) }
        BossArenas.onReset(KEY) { reset() }
        BossArenas.onSpawn(KEY) { npc ->
            eating.remove(npc)
            trips.remove(npc)
            waves.remove(npc)
        }
    }

    private fun answerHook(event: BossHookEvent) {
        when (event.name) {
            "scurrius_eat" -> startEating(event.npc, event.target)
            "scurrius_centre" -> toCentre(event.npc, event.target)
            "scurrius_rats" -> summonRats(event.npc, event.target)
            else -> return
        }
        event.answer()
    }

    /* Phase two: the Food Piles */

    private fun startEating(npc: Npc, target: Player) {
        val pile = PILES.minBy { it.chebyshev(npc.coords) }
        eating[npc] = Eating(pile, target)
        BossAttackLimits.limit(npc, EATING)
        travel(npc, Trip(pile, target, REACH))
    }

    /**
     * He leaves his fight to walk there: no mode, so his chase doesn't take the route back (set each tick: the hunt,
     * before the ai timer, engages him again), as the boss engine holds a boss in a special. There he fights again.
     */
    private fun travel(npc: Npc, trip: Trip) {
        trips[npc] = trip
        npc.noneMode()
        npc.walk(trip.to)
        npc.aiTimer(1)
    }

    private fun tick(npc: Npc) {
        if (npc.hitpoints <= 0) return
        val trip = trips[npc]
        if (trip != null) {
            if (npc.coords == trip.last) trip.still++ else trip.still = 0
            trip.last = npc.coords
            // Something stands where he'd go (his rats, a player in the way): he stops where he is and fights again.
            if (trip.to.chebyshev(npc.coords) > trip.reach && trip.still < STUCK_TICKS) {
                npc.noneMode()
                npc.walk(trip.to)
                return
            }
            trips.remove(npc)
            // A Food Pile he can't walk to: he gives up that meal (else his meal sends him walking there again, for good).
            if (trip.still >= STUCK_TICKS && eating[npc]?.pile == trip.to) stopEating(npc)
            if (trip.target.isSlotAssigned) npc.opPlayer2(trip.target, aiInteractions)
        }
        val meal = eating[npc] ?: return
        // His fight's chase took him off the pile: back to it before the next bite.
        if (meal.pile.chebyshev(npc.coords) > REACH) return travel(npc, Trip(meal.pile, meal.target, REACH))
        if (++meal.tick < meal.nextBite) return
        meal.nextBite = meal.tick + BITE_TICKS
        meal.bites++
        npc.anim(if (meal.bites % 2 == 0) ScurriusSeqs.feeding_2 else ScurriusSeqs.feeding_1)
        if (meal.bites % 2 == 0) {
            val heal = if (random.of(2) == 0) HEAL_LOW else HEAL_HIGH
            npc.hitpoints = minOf(npc.baseHitpointsLvl, npc.hitpoints + heal)
        }
        if (meal.bites >= BITES) stopEating(npc)
    }

    private fun stopEating(npc: Npc) {
        if (eating.remove(npc) != null) BossAttackLimits.limit(npc, null)
    }

    /** Whether [npc] is eating now (tests). */
    public fun isEating(npc: Npc): Boolean = npc in eating

    /* Phase three: the centre */

    private fun toCentre(npc: Npc, target: Player) {
        stopEating(npc)
        travel(npc, Trip(CENTRE, target, 0))
    }

    /* The giant rats */

    private fun summonRats(npc: Npc, target: Player) {
        val wave = (waves[npc] ?: 0) + 1
        if (wave > WAVES) return
        waves[npc] = wave
        val type = npcTypes[ScurriusNpcs.rat]
        val free = freeSpots().toMutableList()
        repeat(minOf(RATS_PER_WAVE, free.size)) {
            val rat = Npc(type, free.removeAt(random.of(free.size)))
            npcRepo.add(rat, RAT_TICKS)
            rat.opPlayer2(target, aiInteractions)
            rats += rat
        }
    }

    /** Waves summoned by [npc] this fight (tests). */
    public fun wavesOf(npc: Npc): Int = waves[npc] ?: 0

    private fun freeSpots(): List<CoordGrid> {
        val out = ArrayList<CoordGrid>()
        for (x in FLOOR_X) for (z in FLOOR_Z) {
            if (collision[x, z, 0] and BLOCKING == 0) out += CoordGrid(x, z, 0)
        }
        return out
    }

    private fun ratThroughPrayer(hit: HitBuilder, target: Player) {
        if (!hit.isFromNpc || hit.type != HitType.Melee) return
        val slot = hit.sourceSlot ?: return
        val rat = npcList[slot] ?: return
        if (rat.type.internalName != RAT) return
        val rolled = pendingRatHits[key(slot, target)]?.pollFirst() ?: return
        // Wiki "Giant rat (Scurrius)": Protect from Melee "reduces their overall damage by 75%".
        hit.damage = ratDamage(rolled, praying = target.vars[varbits.protect_from_melee] == 1)
    }

    private fun reset() {
        for (boss in eating.keys.toList()) stopEating(boss)
        eating.clear()
        trips.clear()
        waves.clear()
        for (rat in rats) if (rat.isSlotAssigned && rat.hitpoints > 0) npcRepo.del(rat, Int.MAX_VALUE)
        rats.clear()
        pendingRatHits.clear()
    }

    private fun key(npcSlot: Int, target: Player): Long = (npcSlot.toLong() shl 32) or target.slotId.toLong()

    public companion object {
        public const val KEY: String = "scurrius"
        public const val MAIN: String = "rat_boss_instance"
        public const val RAT: String = "rat_boss_giant_rat"
        private val ESTIMATES: Map<String, Any> by lazy { BossSpecLoader.loadAll().first { it.key == KEY }.estimates }
        /** The spec's [estimates] bite_ticks and eating_damage_percent. */
        public val BITE_TICKS: Int by lazy { (ESTIMATES.getValue("bite_ticks") as Number).toInt() }
        public val EATING_DAMAGE_PERCENT: Int by lazy { (ESTIMATES.getValue("eating_damage_percent") as Number).toInt() }
        /** Wiki: ten eating animations, five heals of 5 or 10. */
        public const val BITES: Int = 10
        public const val HEAL_LOW: Int = 5
        public const val HEAL_HIGH: Int = 10
        /** Strategies: while he eats, "he will only use magic and ranged attacks, along with the Falling Bricks attack". */
        public val EATING: Set<String> = setOf("bolts", "fur", "bricks", "rats")
        /** Strategies: six rats a wave, "up to 12 times". */
        public const val RATS_PER_WAVE: Int = 6
        public const val WAVES: Int = 12
        public const val RAT_PRAYER_CUT: Int = 75

        /** A rat's [rolled] hit as it lands: a quarter through Protect from Melee (rounded down). */
        public fun ratDamage(rolled: Int, praying: Boolean): Int = if (praying) rolled * (100 - RAT_PRAYER_CUT) / 100 else rolled
        /** Rats stay until killed or the lair resets (5 minutes as a cap). */
        private const val RAT_TICKS = 500
        /** Wiki "Food Pile" map: the three 2x2 piles' south-west tiles. */
        public val PILES: List<CoordGrid> = listOf(CoordGrid(3298, 9876, 0), CoordGrid(3298, 9858, 0), CoordGrid(3307, 9867, 0))
        /** His 3x3 south-west tile within this many tiles of a pile's: beside it. */
        private const val REACH = 3
        /** The centre of the lair (floor x 3289-3308, z 9858-9877) for his 3x3 south-west tile. */
        public val CENTRE: CoordGrid = CoordGrid(3297, 9866, 0)

        /** Ours (the Wiki doesn't say): a walk that hasn't moved him for this many ticks in a row ends where he is. */
        private const val STUCK_TICKS = 3
        private val FLOOR_X = 3290..3307
        private val FLOOR_Z = 9859..9876
        private val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
    }
}

private fun CoordGrid.chebyshev(other: CoordGrid): Int = maxOf(kotlin.math.abs(x - other.x), kotlin.math.abs(z - other.z))

internal object ScurriusNpcs : NpcReferences() {
    val boss = find("rat_boss_instance")
    val rat = find("rat_boss_giant_rat")
}

internal object ScurriusSeqs : SeqReferences() {
    val feeding_1 = find("npc_rat_boss_feeding_idle_01")
    val feeding_2 = find("npc_rat_boss_feeding_idle_02")
}
