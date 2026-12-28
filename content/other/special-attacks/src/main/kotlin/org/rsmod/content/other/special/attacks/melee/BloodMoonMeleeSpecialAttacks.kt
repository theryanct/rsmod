package org.rsmod.content.other.special.attacks.melee

import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.stat
import org.rsmod.api.specials.SpecialAttackManager
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.specials.SpecialAttackRepository
import org.rsmod.api.specials.combat.MeleeSpecialAttack
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.obj.Wearpos

/**
 * Two melee specials from The Blood Moon Rises (OSRS Wiki item pages; energy from the cache).
 *
 * - Crimson kisten, Brutal Swing (50%): four accuracy rolls against Crush in one hit. With n of them
 *   landing (n >= 1), the hit deals (50 + 20n)% to (90 + 20n)% of the max hit: 70-110% for one up to
 *   130-170% for four. All four missing is a miss. The Wiki treats an always-hit target as four;
 *   the engine has no always-hit flag, so all four land only when the hit chance rounds to certain.
 *   Unsourced: percent of the max hit rounds down; the attack roll uses the selected stance's type
 *   (the Wiki fixes only the Crush defence side).
 * - Dual macuahuitl, Blood Infusion (25%): needs the blood moon helm, chestplate and tassets worn.
 *   The wielder loses 25% of their current Hitpoints (rounded down), hit or miss. The max hit is
 *   raised 25% and then split: the first hitsplat takes half (rounded down), the second the rest,
 *   one tick later (the Wiki gives that spacing against monsters; used against players too,
 *   unsourced). Each rolls accuracy at 125% on its own (the item page; the SA table says none).
 *   Unsourced: the Hitpoints cost lands as a Typeless hit one tick later; only the three undegraded
 *   pieces count as the set (the Wiki says broken pieces keep the Bloodrager effect and says nothing
 *   either way about the special; requiring undegraded pieces is our choice).
 *
 * Not modelled: the dual macuahuitl's normal two-hit attack and the blood moon set's Bloodrager
 * effect (neither exists here), so "Bloodrager is guaranteed if either hitsplat hits" isn't either.
 * The macuahuitl's special has no player seq identified in the cache: only its spotanim plays. No
 * message for a missing armour set is sourced: without it the special spends no energy, costs no
 * Hitpoints, shows no message and stops combat, and the special bar switches back off.
 */
class BloodMoonMeleeSpecialAttacks : SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        registerMelee(BloodMoonObjs.crimson_kisten, BrutalSwing(manager))
        registerMelee(BloodMoonObjs.dual_macuahuitl, BloodInfusion(manager))
    }

    private abstract class Base(protected val manager: SpecialAttackManager) : MeleeSpecialAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Melee): Boolean =
            run(target, attack)

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Melee): Boolean =
            run(target, attack)

        private fun ProtectedAccess.run(target: PathingEntity, attack: CombatAttack.Melee): Boolean {
            if (!strike(target, attack)) return false
            manager.continueCombat(this, target)
            return true
        }

        /** Performs the special; false when it can't be used (combat stops, no energy spent). */
        abstract fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee): Boolean

        fun ProtectedAccess.land(target: PathingEntity, attack: CombatAttack.Melee, damage: Int, delay: Int) {
            val hit = manager.queueMeleeHit(this, target, damage, delay)
            manager.giveCombatXp(this, target, attack, hit.damage)
        }
    }

    private class BrutalSwing(manager: SpecialAttackManager) : Base(manager) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee): Boolean {
            anim(BloodMoonSeqs.brutal_swing)
            spotanim(BloodMoonSpots.brutal_swing, height = 0, slot = constants.spotanim_slot_combat)
            val landed =
                (1..BRUTAL_SWING_ROLLS).count {
                    manager.rollMeleeAccuracy(this, target, attack.type, attack.style, MeleeAttackType.Crush, 1.0)
                }
            val max = manager.calculateMeleeMaxHit(this, target, attack.type, attack.style, 1.0)
            val range = brutalSwingRange(max, landed)
            val damage = if (range == null) 0 else random.of(range.first, range.last)
            land(target, attack, damage, delay = 1)
            return true
        }
    }

    private class BloodInfusion(manager: SpecialAttackManager) : Base(manager) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee): Boolean {
            if (BloodMoonObjs.set.any { (slot, obj) -> player.worn[slot.slot]?.id != obj.id }) {
                manager.stopCombat(this)
                return false
            }
            spotanim(BloodMoonSpots.blood_infusion, height = 0, slot = constants.spotanim_slot_combat)
            val cost = bloodInfusionCost(player.stat(stats.hitpoints))
            if (cost > 0) player.queueHit(delay = 1, type = HitType.Typeless, damage = cost)
            val max = manager.calculateMeleeMaxHit(this, target, attack.type, attack.style, BLOOD_INFUSION_BOOST)
            val (first, second) = macuahuitlSplit(max)
            for ((part, delay) in listOf(first to 1, second to 2)) {
                val hit =
                    manager.rollMeleeAccuracy(
                        this,
                        target,
                        attack.type,
                        attack.style,
                        attack.type,
                        BLOOD_INFUSION_BOOST,
                    )
                land(target, attack, if (hit) random.of(0, part) else 0, delay)
            }
            return true
        }
    }

    companion object {
        const val BRUTAL_SWING_ROLLS: Int = 4
        const val BLOOD_INFUSION_BOOST: Double = 1.25

        /** Brutal Swing's damage range for [landed] successful rolls of 4, or null for a miss. */
        fun brutalSwingRange(max: Int, landed: Int): IntRange? {
            if (landed <= 0) return null
            val low = 50 + 20 * landed
            val high = 90 + 20 * landed
            return (max * low / 100)..(max * high / 100)
        }

        /** The dual macuahuitl's split: the first hitsplat takes half (rounded down), the second the rest. */
        fun macuahuitlSplit(max: Int): Pair<Int, Int> = (max / 2) to (max - max / 2)

        /** Blood Infusion's Hitpoints cost: 25% of current, rounded down. */
        fun bloodInfusionCost(hitpoints: Int): Int = hitpoints / 4
    }
}

internal object BloodMoonObjs : ObjReferences() {
    val crimson_kisten = find("crimson_kisten")
    val dual_macuahuitl = find("dual_macuahuitl")
    val blood_moon_helm = find("blood_moon_helm")
    val blood_moon_chestplate = find("blood_moon_chestplate")
    val blood_moon_tassets = find("blood_moon_tassets")

    val set =
        listOf(
            Wearpos.Hat to blood_moon_helm,
            Wearpos.Torso to blood_moon_chestplate,
            Wearpos.Legs to blood_moon_tassets,
        )
}

internal object BloodMoonSeqs : SeqReferences() {
    val brutal_swing = find("human_weapons_crimson_kisten_special")
}

internal object BloodMoonSpots : SpotanimReferences() {
    val brutal_swing = find("vfx_crimson_kisten_special")
    val blood_infusion = find("special_dual_macuahuitl_spotanim")
}
