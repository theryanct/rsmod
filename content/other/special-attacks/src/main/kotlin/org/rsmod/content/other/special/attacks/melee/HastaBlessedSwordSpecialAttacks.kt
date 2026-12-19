package org.rsmod.content.other.special.attacks.melee

import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.varps
import org.rsmod.api.player.protect.ProtectedAccess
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

/**
 * Two single-hit melee specials (OSRS Wiki item pages and "Special attacks"; energy is the cache's
 * sa_energy_requirements).
 * - Dragon hasta, Unleash (cache 5%, Wiki "5-100%"): uses the whole special bar. Per 5% of energy
 *   used the hit gets +5% accuracy and +2.5% damage (100% energy: double accuracy, +50% damage),
 *   rolled against Stab whatever the stance. All five versions (unpoisoned, p, p+, p++, kp: the
 *   cache's `brut_dragon_spear*`) share it. Unsourced: energy that is not a whole 5% step adds no
 *   boost but is drained with the rest of the bar (the Wiki: "drains the player's special attack
 *   bar"). Not modelled: Unleash ignoring Protect from Melee (Mod Ash, 17 Oct 2022) in PvP.
 * - Saradomin's blessed sword, Saradomin's Lightning (65%): one melee hit (Mod Ash, 17 Nov 2021: it
 *   counts as melee) whose accuracy rolls against the target's Magic defence, with a 25% higher max
 *   hit. The Wiki disagrees on the attack bonus: the Special attacks table says Slash, the same
 *   page's prose says Stab (marked {{fact}}); Slash is used. No spotanim for this special is
 *   identified in the cache: only the player seq plays. The degraded sword (`_degraded`) is left
 *   out (degradation is not modelled).
 */
class HastaBlessedSwordSpecialAttacks : SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        val unleash = Unleash(manager)
        registerMelee(HastaObjs.brut_dragon_spear, unleash)
        registerMelee(HastaObjs.brut_dragon_spear_p, unleash)
        registerMelee(HastaObjs.brut_dragon_spear_pp, unleash)
        registerMelee(HastaObjs.brut_dragon_spear_ppp, unleash)
        registerMelee(HastaObjs.brut_dragon_spear_kp, unleash)
        registerMelee(HastaObjs.blessed_saradomin_sword, BlessedLightning(manager))
    }

    private abstract class Base(protected val manager: SpecialAttackManager) : MeleeSpecialAttack {
        override suspend fun ProtectedAccess.attack(
            target: Npc,
            attack: CombatAttack.Melee,
        ): Boolean = run(target, attack)

        override suspend fun ProtectedAccess.attack(
            target: Player,
            attack: CombatAttack.Melee,
        ): Boolean = run(target, attack)

        private fun ProtectedAccess.run(
            target: PathingEntity,
            attack: CombatAttack.Melee,
        ): Boolean {
            strike(target, attack)
            manager.continueCombat(this, target)
            return true
        }

        abstract fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee)

        fun ProtectedAccess.land(target: PathingEntity, attack: CombatAttack.Melee, damage: Int) {
            val hit = manager.queueMeleeHit(this, target, damage)
            manager.giveCombatXp(this, target, attack, hit.damage)
        }
    }

    private class Unleash(manager: SpecialAttackManager) : Base(manager) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            // The engine takes the cache's 5% after this returns; the rest of the bar goes here.
            val energy = player.vars[varps.sa_energy]
            val steps = unleashSteps(energy)
            anim(HastaSeqs.unleash)
            spotanim(HastaSpots.unleash, height = 0, slot = constants.spotanim_slot_combat)
            val hit =
                manager.rollMeleeAccuracy(
                    this,
                    target,
                    attack.type,
                    attack.style,
                    MeleeAttackType.Stab,
                    unleashAccuracy(steps),
                )
            val damage =
                if (hit)
                    manager.rollMeleeMaxHit(
                        this,
                        target,
                        attack.type,
                        attack.style,
                        unleashDamage(steps),
                    )
                else 0
            land(target, attack, damage)
            manager.takeSpecialEnergy(this, energy - UNLEASH_COST)
        }
    }

    private class BlessedLightning(manager: SpecialAttackManager) : Base(manager) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            anim(HastaSeqs.blessed_lightning)
            val hit =
                manager.rollMagicalMeleeAccuracy(
                    this,
                    target,
                    MeleeAttackType.Slash,
                    attack.style,
                    1.0,
                )
            val damage =
                if (hit)
                    manager.rollMeleeMaxHit(
                        this,
                        target,
                        attack.type,
                        attack.style,
                        BLESSED_LIGHTNING_DAMAGE,
                    )
                else 0
            land(target, attack, damage)
        }
    }

    companion object {
        /** The cache's sa_energy_requirements for every hasta: 50 (5%), Unleash's step. */
        const val UNLEASH_COST: Int = 50
        const val UNLEASH_ACCURACY_STEP: Double = 0.05
        const val UNLEASH_DAMAGE_STEP: Double = 0.025
        const val BLESSED_LIGHTNING_DAMAGE: Double = 1.25

        /** Whole 5% steps in [energy] (sa_energy, 1000 = 100%). */
        fun unleashSteps(energy: Int): Int = energy / UNLEASH_COST

        fun unleashAccuracy(steps: Int): Double = 1.0 + UNLEASH_ACCURACY_STEP * steps

        fun unleashDamage(steps: Int): Double = 1.0 + UNLEASH_DAMAGE_STEP * steps
    }
}

internal object HastaObjs : ObjReferences() {
    val brut_dragon_spear = find("brut_dragon_spear")
    val brut_dragon_spear_p = find("brut_dragon_spear_p")
    val brut_dragon_spear_pp = find("brut_dragon_spear_p+")
    val brut_dragon_spear_ppp = find("brut_dragon_spear_p++")
    val brut_dragon_spear_kp = find("brut_dragon_spear_kp")
    val blessed_saradomin_sword = find("blessed_saradomin_sword")
}

internal object HastaSeqs : SeqReferences() {
    val unleash = find("specialattack_unleash")
    val blessed_lightning = find("blessed_saradomin_sword_special_player")
}

internal object HastaSpots : SpotanimReferences() {
    val unleash = find("dragon_hasta_spec_spotanim")
}
