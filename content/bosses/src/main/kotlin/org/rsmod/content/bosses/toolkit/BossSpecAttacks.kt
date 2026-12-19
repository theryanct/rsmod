package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.player.freeze.FREEZE_IMMUNITY_TICKS
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.player.worn.WornUnequipOp
import org.rsmod.api.player.worn.WornUnequipResult
import org.rsmod.api.random.GameRandom
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.SpecSpecial
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.map.collision.isZoneValid
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.seq.SeqTypeList
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * A boss spec's `[[attacks]]` and what its attacks do to the player (`on_attack_percent`).
 *
 * Everyone who runs bosses has an own instance, which knows only the bosses registered with it: the engine
 * script has one for the bosses in [org.rsmod.content.bosses.spec.BossSpecFiles.all]. It listens to nothing
 * itself: its owner passes each attack on once.
 */
public class BossSpecAttacks
@Inject
constructor(
    private val random: GameRandom,
    private val collision: CollisionFlagMap,
    private val seqTypes: SeqTypeList,
    private val statTypes: StatTypeList,
    private val unequipOp: WornUnequipOp,
) {
    internal val seqsByName by lazy { seqTypes.values.associateBy { it.internalName } }
    private val statsByName by lazy { statTypes.values.associateBy { it.internalName } }

    /* on_attack_percent: effects on the player each boss attack may apply (Barrows set effects). */

    private val attackEffects = HashMap<String, Pair<BossSpec, List<SpecSpecial>>>()

    /** Plain attacks left before a spec_attacks special may be picked again (`cooldown_attacks`). */
    private val specialCooldown = java.util.IdentityHashMap<Npc, Int>()

    public fun registerEffects(spec: BossSpec) {
        val onAttack = spec.specials.filter { "on_attack_percent" in it.trigger && it.effect != "pierce" }
        if (onAttack.isNotEmpty()) attackEffects[spec.npc.main] = spec to onAttack
    }

    /** A plain attack counts down a `cooldown_attacks` window (Chaos Fanatic: 12 reds). */
    public fun countCooldown(npc: Npc) {
        specialCooldown.computeIfPresent(npc) { _, left -> if (left > 1) left - 1 else null }
    }

    public fun attackEffect(npc: Npc, target: Player, damage: Int, accurate: Boolean) {
        val (spec, specials) = attackEffects[npc.type.internalName ?: return] ?: return
        if (!BossArenas.isBoss(npc) || npc.hitpoints <= 0) return
        for (special in specials) {
            if (special.trigger["needs_damage"] == true && damage <= 0) continue
            // Wiki "per successful hit": the accuracy roll passed (prayer-blocked and 0 rolls count).
            if (special.trigger["needs_hit"] == true && !accurate) continue
            val percent = (special.trigger["on_attack_percent"] as Number).toInt()
            if (!BossSpecEngine.alwaysTrigger && random.of(1, 100) > percent) continue
            BossSpecEngine.fired += "${spec.key}:${special.name}"
            CombatHooks.notify { this.special(npc, "${spec.key}:${special.name}", special.trigger) }
            val p = special.params
            when (special.effect) {
                "stat_drain" -> {
                    val stat = statsByName[p["stat"]] ?: continue
                    val amount = (p["amount"] as? Number)?.toInt() ?: 0
                    val percentOf = (p["percent"] as? Number)?.toInt() ?: 0
                    target.statSub(stat, constant = amount, percent = percentOf)
                    (p["message"] as? String)?.let { target.mes(it) }
                }
                "energy_drain" -> {
                    val pct = (p["percent"] as? Number)?.toInt() ?: 0
                    target.runEnergy = (target.runEnergy - target.runEnergy * pct / 100).coerceAtLeast(0)
                    (p["message"] as? String)?.let { target.mes(it) }
                }
                "heal_by_damage" -> {
                    if (damage > 0) npc.hitpoints = minOf(npc.baseHitpointsLvl, npc.hitpoints + damage)
                }
                // Freeze/bind (api/player PlayerFreeze): params ticks, optional immunity_ticks,
                // message (sent only when the freeze lands, not during immunity).
                "freeze" -> {
                    val ticks = (p["ticks"] as? Number)?.toInt() ?: continue
                    val immunity = (p["immunity_ticks"] as? Number)?.toInt() ?: FREEZE_IMMUNITY_TICKS
                    if (target.freeze(ticks, source = npc, immunityTicks = immunity)) {
                        (p["message"] as? String)?.let { target.mes(it) }
                    }
                }
                "player_teleport" -> playerTeleport(npc, target, special)
                "unequip" -> unequip(target, special)
            }
        }
    }

    /**
     * Chaos Elemental's Confusion: the player lands on a free tile `min`-`max` tiles away, farther
     * from the boss than before (Wiki: "somewhere nearby, away from it").
     */
    internal fun playerTeleport(npc: Npc, target: Player, special: SpecSpecial) {
        val p = special.params
        val min = (p["min"] as? Number)?.toInt() ?: 2
        val max = (p["max"] as? Number)?.toInt() ?: 5
        val dest = awayTile(npc, target.coords, min, max) ?: return
        PathingEntityCommon.telejump(target, collision, dest)
        (p["message"] as? String)?.let { target.mes(it) }
    }

    /**
     * Chaos Elemental's Madness / Chaos Fanatic's disarm: up to `max` worn items go to free inventory
     * slots; a full inventory blocks it (Wiki strategies: inventory-blocking food).
     */
    internal fun unequip(target: Player, special: SpecSpecial) {
        val p = special.params
        val max = (p["max"] as? Number)?.toInt() ?: 4
        // Optional `slots`: Wearpos names (e.g. ["RightHand"]) the effect may take from.
        val only = (p["slots"] as? List<*>)?.mapNotNull { n -> Wearpos.entries.firstOrNull { it.name.equals(n as? String, ignoreCase = true) }?.slot }
        val slots = (0 until target.worn.size).filter { target.worn[it] != null && (only == null || it in only) }.toMutableList()
        // Fisher-Yates on the game random (tests can pin it).
        for (i in slots.size - 1 downTo 1) {
            val j = random.of(0, i)
            slots[i] = slots[j].also { slots[j] = slots[i] }
        }
        var moved = 0
        for (slot in slots) {
            if (moved >= max || target.inv.freeSpace() == 0) break
            if (unequipOp.unequip(target, slot, target.worn, target.inv) is WornUnequipResult.Success) moved++
        }
        if (moved > 0) (p["message"] as? String)?.let { target.mes(it) }
    }

    /** A free tile [min]-[max] tiles from [from] that is farther from [npc] than [from] (20 tries). */
    private fun awayTile(npc: Npc, from: CoordGrid, min: Int, max: Int): CoordGrid? {
        val centre = npc.coords.translate(npc.type.size / 2, npc.type.size / 2)
        val now = from.chebyshevDistance(centre)
        repeat(AWAY_TRIES) {
            val dx = random.of(-max, max)
            val dz = random.of(-max, max)
            if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) < min) return@repeat
            val c = from.translate(dx, dz)
            if (c.chebyshevDistance(centre) <= now) return@repeat
            if (!collision.isZoneValid(c) || collision[c.x, c.z, c.level] and BLOCKING != 0) return@repeat
            return c
        }
        return null
    }

    /**
     * `hooks = ["spec_attacks"]`: the boss fights with its spec `[[attacks]]` (weighted pick per
     * attack; a melee style, or any range-1 attack, only when the player stands in melee reach,
     * which uses the npc's own melee). `when` limits an attack to one form (the shown npc);
     * `special` runs that `[[specials]]` entry as the attack (Vet'ion's lightning). The npc also
     * needs its ranged reach in api/combat npc_hybrid.tsv.
     */
    public fun registerAttacks(spec: BossSpec, start: (npc: Npc, target: Player, special: SpecSpecial) -> Unit) {
        val choices =
            spec.attacks.map { a ->
                val seq = a.anim?.let { seqsByName[it] }
                val special =
                    a.special?.let { name ->
                        spec.specials.firstOrNull { it.name == name }
                            ?: throw BossSpecException("boss spec ${spec.key}: attack ${a.name} names unknown special '$name'")
                    }
                val choice: NpcAttackChoice =
                    when {
                        special != null ->
                            NpcAttackChoice.Special(a.speed) { npc, target ->
                                if (a.cooldownAttacks > 0) specialCooldown[npc] = a.cooldownAttacks
                                start(npc, target, special)
                            }
                        a.style == "ranged" -> NpcAttackChoice.Ranged(a.maxHit, a.speed, anim = seq)
                        a.style == "magic" -> NpcAttackChoice.Magic(a.maxHit, a.speed, anim = seq)
                        a.style.startsWith("melee") -> NpcAttackChoice.Melee
                        else -> throw BossSpecException("boss spec ${spec.key}: attack style '${a.style}' has no spec_attacks mapping")
                    }
                Triple(a, choice, a.style.startsWith("melee") || a.range <= 1)
            }
        // `skip_if_inv_full` specials are never chosen into a full pack (Wiki Chaos Elemental
        // strategies: inventory-blocking food makes it "never use its Madness attack").
        val skipWhenFull =
            spec.attacks.filter { a -> spec.specials.firstOrNull { it.name == a.special }?.params?.get("skip_if_inv_full") == true }
                .map { it.name }.toSet()
        NpcAttackChoosers.register(spec.npc.main) { npc, target ->
            if (!BossArenas.isBoss(npc)) return@register null
            val reach = NpcAttackChoosers.meleeReach(npc, target)
            val form = npc.visType.internalName
            // While a `cooldown_attacks` window runs only plain attacks are picked (the chooser runs
            // every tick; the window counts real attacks, see NpcAttackHitEvent).
            val cooling = (specialCooldown[npc] ?: 0) > 0
            val usable =
                choices.filter {
                    (!it.third || reach) &&
                        (it.first.whenForm == null || it.first.whenForm == form) &&
                        !(cooling && it.first.special != null) &&
                        !(it.first.name in skipWhenFull && target.inv.freeSpace() == 0)
                }
            if (usable.isEmpty()) return@register null
            BossSpecEngine.forceSpecial?.let { forced -> usable.firstOrNull { it.first.special == forced }?.let { return@register it.second } }
            var roll = random.of(usable.sumOf { it.first.weight.coerceAtLeast(1) })
            usable.first { roll -= it.first.weight.coerceAtLeast(1); roll < 0 }.second
        }
    }

    internal fun animNamed(npc: Npc, name: Any?) {
        val seq = (name as? String)?.let { seqsByName[it] } ?: return
        npc.anim(seq)
    }

    internal companion object {
        private const val AWAY_TRIES = 20
        val BLOCKING =
            CollisionFlag.LOC or CollisionFlag.BLOCK_WALK or CollisionFlag.WALL_NORTH or
                CollisionFlag.WALL_EAST or CollisionFlag.WALL_SOUTH or CollisionFlag.WALL_WEST
    }
}
