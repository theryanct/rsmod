package org.rsmod.content.other.special.attacks.melee

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.npc.resolveCombatXpMultiplier
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statAdd
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.stat.statSub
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
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.spot.SpotanimType

/**
 * More single-target melee specials (OSRS Wiki weapon pages and "Special attacks"; energy is the
 * cache's sa_energy_requirements).
 *
 * - Saradomin sword, Saradomin's Lightning (100%): one accuracy roll against Slash (the item page,
 *   Mod Ash 19 Apr 2020; the table's "Magic defence" disagrees). A hit deals 110% melee damage plus
 *   1-16 Magic damage (2 Magic xp per point); a miss misses both. Not modelled: the Magic part
 *   splashing on a player praying Protect from Magic.
 * - Granite hammer, Hammer Blow (60%): 150% accuracy; damage is a roll up to max hit - 5, plus 5,
 *   and the +5 lands even on a miss. No special player seq is identified: the weapon's attack anim.
 * - Arclight and Emberlight, Weaken (50%): Darklight's special. A hit against Stab lowers Attack,
 *   Strength and Defence by 5% of the base level + 1; against demons 10% + 1 (Arclight) or 15% + 1
 *   (Emberlight).
 * - Ancient goblin mace, Favour of the War God (100%): a hit against Crush drains the target's
 *   Prayer by the damage and restores the wielder's by the same, past the maximum. Not modelled:
 *   hitting through Protect from Melee.
 * - Rune claws, Impale (25%): 110% damage; the next attack comes a tick later. The tooltip's "10%
 *   increased Attack and Strength" is not followed for accuracy: the Wiki "Special attacks" table
 *   gives the attack roll modifier as None.
 * - Barrelchest anchor, Sunder (50%): 200% accuracy, 110% damage; the damage / 10 (rounded down)
 *   comes off the target's Defence, else Attack, Ranged, Magic (the first not already at 1).
 */
class MoreMeleeSpecialAttacks @Inject constructor() : SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        registerMelee(MoreMeleeObjs.saradomin_sword, SaradominsLightning(manager))
        registerMelee(MoreMeleeObjs.granite_hammer, HammerBlow(manager))
        registerMelee(MoreMeleeObjs.arclight, Weaken(manager, ARCLIGHT_DEMON, DarklightSeqs.spec, DarklightSpots.spec))
        registerMelee(
            MoreMeleeObjs.emberlight,
            Weaken(manager, EMBERLIGHT_DEMON, MoreMeleeSeqs.emberlight, MoreMeleeSpots.emberlight),
        )
        registerMelee(MoreMeleeObjs.ancient_goblin_mace, FavourOfTheWarGod(manager))
        registerMelee(MoreMeleeObjs.rune_claws, Impale(manager))
        registerMelee(MoreMeleeObjs.barrelchest_anchor, Sunder(manager))
    }

    private abstract class Base(protected val manager: SpecialAttackManager) : MeleeSpecialAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Melee): Boolean =
            run(target, attack)

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Melee): Boolean =
            run(target, attack)

        private fun ProtectedAccess.run(target: PathingEntity, attack: CombatAttack.Melee): Boolean {
            strike(target, attack)
            manager.continueCombat(this, target)
            return true
        }

        abstract fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee)

        fun ProtectedAccess.fx(seq: SeqType?, spot: SpotanimType?, height: Int = 0) {
            seq?.let(::anim)
            if (spot != null) spotanim(spot, height = height, slot = constants.spotanim_slot_combat)
        }

        fun ProtectedAccess.hits(
            target: PathingEntity,
            attack: CombatAttack.Melee,
            block: MeleeAttackType?,
            accuracy: Double,
        ): Boolean = manager.rollMeleeAccuracy(this, target, attack.type, attack.style, block, accuracy)

        /** A landed hit's damage: 1..max (the engine's roll) at [damage]x max hit. */
        fun ProtectedAccess.roll(target: PathingEntity, attack: CombatAttack.Melee, damage: Double): Int =
            manager.rollMeleeMaxHit(this, target, attack.type, attack.style, damage)

        /** Queues the hit, gives xp for and returns the damage that lands after the target's modifiers. */
        fun ProtectedAccess.land(target: PathingEntity, attack: CombatAttack.Melee, damage: Int): Int {
            val dealt = manager.queueMeleeHit(this, target, damage).damage
            manager.giveCombatXp(this, target, attack, dealt)
            return dealt
        }
    }

    private class SaradominsLightning(manager: SpecialAttackManager) : Base(manager) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            fx(MoreMeleeSeqs.saradomin_sword, null)
            val hit = hits(target, attack, MeleeAttackType.Slash, 1.0)
            land(target, attack, if (hit) roll(target, attack, 1.1) else 0)
            if (!hit) return
            target.spotanim(MoreMeleeSpots.saradomin_lightning)
            val magic = random.of(1, SARADOMIN_LIGHTNING_MAX)
            val lightning = manager.queueMagicHit(this, target, magic, clientDelay = 0, hitDelay = 1)
            // 2 Magic xp per point, capped at the target's hitpoints as they are now (before either hit lands), times the
            // npc's combat xp multiplier, as the cannon's xp (Multicannon.kt); a player target counts 1.0 (rsmod-backlog#1131).
            val hp = when (target) {
                is Npc -> target.hitpoints
                is Player -> target.stat(stats.hitpoints)
                else -> lightning.damage
            }
            val multiplier = if (target is Npc) target.resolveCombatXpMultiplier() else 1.0
            val counted = minOf(lightning.damage, hp)
            if (counted > 0) statAdvance(stats.magic, 2.0 * counted * multiplier)
        }
    }

    private class HammerBlow(manager: SpecialAttackManager) : Base(manager) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            fx(MoreMeleeSeqs.granite_hammer, MoreMeleeSpots.granite_hammer)
            val hit = hits(target, attack, attack.type, 1.5)
            val max = manager.calculateMeleeMaxHit(this, target, attack.type, attack.style, 1.0)
            land(target, attack, hammerBlow(if (hit) random.of(0, (max - 5).coerceAtLeast(0)) else null))
        }
    }

    private class Weaken(
        manager: SpecialAttackManager,
        private val demonPercent: Int,
        private val seq: SeqType,
        private val spot: SpotanimType,
    ) : Base(manager) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            fx(seq, spot)
            val hit = hits(target, attack, MeleeAttackType.Stab, 1.0)
            land(target, attack, if (hit) roll(target, attack, 1.0) else 0)
            if (hit) weaken(target, if (DarklightSpecialAttack.isDemon(target)) demonPercent else 5)
        }
    }

    private class FavourOfTheWarGod(manager: SpecialAttackManager) : Base(manager) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            fx(MoreMeleeSeqs.goblin_mace, MoreMeleeSpots.goblin_mace)
            val hit = hits(target, attack, MeleeAttackType.Crush, 1.0)
            val damage = if (hit) roll(target, attack, 1.0) else 0
            land(target, attack, damage)
            if (damage <= 0) return
            // Wiki: restores the wielder's Prayer by the damage, and can go past the maximum. Against a player the Wiki's
            // special attacks table says "by the amount drained": no more than the Prayer they had (rsmod-backlog#1132).
            val restore =
                if (target is Player) minOf(damage, target.stat(stats.prayer)).also { target.statSub(stats.prayer, it, 0) }
                else damage
            if (restore > 0) player.statAdd(stats.prayer, restore, 0)
        }
    }

    private class Impale(manager: SpecialAttackManager) : Base(manager) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            fx(MoreMeleeSeqs.impale, MoreMeleeSpots.impale, height = 100)
            val hit = hits(target, attack, attack.type, 1.0)
            land(target, attack, if (hit) roll(target, attack, 1.1) else 0)
            // Wiki: the next attack is a tick later. The combat script set this attack's delay.
            manager.setNextAttackDelay(this, player.actionDelay - player.currentMapClock + 1)
        }
    }

    private class Sunder(manager: SpecialAttackManager) : Base(manager) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            fx(MoreMeleeSeqs.sunder, MoreMeleeSpots.sunder)
            val hit = hits(target, attack, attack.type, 2.0)
            val damage = if (hit) roll(target, attack, 1.1) else 0
            land(target, attack, damage)
            sunder(target, damage)
        }
    }

    companion object {
        const val ARCLIGHT_DEMON: Int = 10
        const val EMBERLIGHT_DEMON: Int = 15
        const val SARADOMIN_LIGHTNING_MAX: Int = 16

        /** Hammer Blow: the roll (null on a miss) plus 5, which lands even on a miss. */
        fun hammerBlow(roll: Int?): Int = (roll ?: 0) + 5

        /** Weaken's drain of one stat: [percent]% of its base level (rounded down) + 1. */
        fun weakenDrain(base: Int, percent: Int): Int = base * percent / 100 + 1

        fun weaken(target: PathingEntity, percent: Int) {
            when (target) {
                is Npc -> {
                    target.attackLvl = (target.attackLvl - weakenDrain(target.baseAttackLvl, percent)).coerceAtLeast(0)
                    target.strengthLvl =
                        (target.strengthLvl - weakenDrain(target.baseStrengthLvl, percent)).coerceAtLeast(0)
                    target.defenceLvl =
                        (target.defenceLvl - weakenDrain(target.baseDefenceLvl, percent)).coerceAtLeast(0)
                }
                is Player ->
                    for (stat in listOf(stats.attack, stats.strength, stats.defence)) {
                        target.statSub(stat, weakenDrain(target.statBase(stat), percent), 0)
                    }
            }
        }

        /** Sunder: damage / 10 off the first of Defence, Attack, Ranged, Magic not already at 1. */
        fun sunder(target: PathingEntity, damage: Int) {
            val drain = damage / 10
            if (drain <= 0) return
            when (target) {
                is Npc -> {
                    when {
                        target.defenceLvl > 1 -> target.defenceLvl = (target.defenceLvl - drain).coerceAtLeast(1)
                        target.attackLvl > 1 -> target.attackLvl = (target.attackLvl - drain).coerceAtLeast(1)
                        target.rangedLvl > 1 -> target.rangedLvl = (target.rangedLvl - drain).coerceAtLeast(1)
                        target.magicLvl > 1 -> target.magicLvl = (target.magicLvl - drain).coerceAtLeast(1)
                    }
                }
                is Player -> {
                    val stat =
                        listOf(stats.defence, stats.attack, stats.ranged, stats.magic).firstOrNull {
                            target.stat(it) > 1
                        } ?: return
                    target.statSub(stat, minOf(drain, target.stat(stat) - 1), 0)
                }
            }
        }
    }
}

internal object MoreMeleeObjs : ObjReferences() {
    val saradomin_sword = find("saradomin_sword")
    val granite_hammer = find("granite_hammer")
    val arclight = find("arclight")
    val emberlight = find("emberlight")
    val ancient_goblin_mace = find("ancient_goblin_mace")
    val rune_claws = find("rune_claws")
    val barrelchest_anchor = find("brain_anchor")
}

internal object MoreMeleeSeqs : SeqReferences() {
    val saradomin_sword = find("saradomin_sword_special_player")
    /**
     * Wiki: the special's animation changed on 1 November 2017, but the seq isn't named. Cache: its spotanim
     * (granite_hammer_sa_spotanim, 1450) plays seq 2261 dragon_warhammer_sa_spotanim, so the player half is the
     * dragon warhammer's special seq.
     */
    val granite_hammer = find("dragon_warhammer_sa_player")
    val emberlight = find("human_weapon_emberlight_01_spec")
    val goblin_mace = find("slice_player_mace_special_attack")
    val impale = find("impale")
    val sunder = find("brain_player_anchor_special_attack")
}

internal object MoreMeleeSpots : SpotanimReferences() {
    val saradomin_lightning = find("saradomin_lightning")
    val granite_hammer = find("granite_hammer_sa_spotanim")
    val emberlight = find("vfx_emberlight_spec_02")
    val goblin_mace = find("slice_player_mace_special_attack_spotanim")
    val impale = find("sp_attack_impale_spotanim")
    val sunder = find("brain_anchor_special_attack_spot")
}
