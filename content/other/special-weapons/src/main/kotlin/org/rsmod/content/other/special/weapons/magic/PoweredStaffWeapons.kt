package org.rsmod.content.other.special.weapons.magic

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.manager.CombatChargeManager
import org.rsmod.api.combat.manager.PlayerAttackManager
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varobjs
import org.rsmod.api.obj.charges.ObjChargeManager.Companion.isFailure
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.righthand
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.player.wilderness.Wilderness
import org.rsmod.api.weapons.MagicWeapon
import org.rsmod.api.weapons.WeaponAttackManager
import org.rsmod.api.weapons.WeaponMap
import org.rsmod.api.weapons.WeaponRepository
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.utils.bits.withBits

/**
 * The powered staves' built-in spells ([PoweredStaffSpecs]): tridents, sanguinesti staves,
 * Thammaron's and accursed sceptres, warped sceptre. One charge per cast, attack rate 4 (Wiki).
 * Not built: swamp venom (no npc venom yet), the accursed sceptre's Condemn special, ether
 * dropped on a Wilderness death.
 */
class PoweredStaffWeapons
@Inject
constructor(private val charges: CombatChargeManager, private val attacks: PlayerAttackManager) : WeaponMap {
    override fun WeaponRepository.register(manager: WeaponAttackManager) {
        for (spec in PoweredStaffSpecs.all) {
            val staff = PoweredStaff(spec, manager, charges, attacks)
            for (obj in spec.charged + spec.full) register(obj, staff)
            val empty = UnchargedStaff(spec, manager)
            for (obj in spec.uncharged) register(obj, empty)
        }
    }

    private class PoweredStaff(
        private val spec: PoweredStaffSpec,
        private val manager: WeaponAttackManager,
        private val charges: CombatChargeManager,
        private val attacks: PlayerAttackManager,
    ) : MagicWeapon {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Staff): Boolean {
            cast(target, attack)
            return true
        }

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Staff): Boolean {
            cast(target, attack)
            return true
        }

        private fun ProtectedAccess.cast(target: PathingEntity, attack: CombatAttack.Staff) {
            fillFullForm()
            val varobj = varobjs.charges_32767
            if (spec.deposit > 0 && charges.getWeaponCharges(player, varobj) <= spec.deposit) {
                // Authored (not Wiki): the deposit is there but nothing beyond it.
                mes("Your ${spec.name} needs more than ${spec.deposit} revenant ether to power its spell.")
                manager.stopCombat(this)
                return
            }
            val chargeResult = charges.attemptDetractWeapon(player, varobj)
            if (chargeResult.isFailure()) {
                manager.stopCombat(this)
                return
            }
            manager.setNextAttackDelay(this, ATTACK_RATE)
            anim(spec.castSeq)
            spec.castSpot?.let { spotanim(it, height = 92) }

            val proj = manager.spawnProjectile(this, target, spec.travelSpot, projanims.magic_spell)
            val (serverDelay, clientDelay) = proj.durations
            val boost =
                if (spec.effect == StaffEffect.Wilderness && target is Npc && Wilderness.inside(player.coords)) {
                    WILDERNESS_BOOST
                } else {
                    1.0
                }
            val lands = attacks.rollStaffAccuracy(player, target, attack.style, boost)
            if (!lands) {
                manager.playSplashFx(this, target, clientDelay, castSound = null, soundRadius = 10)
                manager.queueSplashHit(this, target, clientDelay, serverDelay)
            } else {
                var damage = attacks.rollStaffMaxHit(player, target, spec.maxHit(player.magicLvl), boost)
                var hitSpot = spec.impactSpot
                if (spec.effect == StaffEffect.LifeLeech && random.randomBoolean(LEECH_CHANCE)) {
                    damage += LEECH_EXTRA
                    statHeal(stats.hitpoints, constant = damage / 2, percent = 0)
                    hitSpot = spec.healSpot ?: hitSpot
                }
                manager.playMagicHitFx(
                    source = this,
                    target = target,
                    clientDelay = clientDelay,
                    castSound = null,
                    soundRadius = 10,
                    hitSpot = hitSpot,
                    hitSpotHeight = 124,
                    hitSound = null,
                )
                val hit = manager.queueMagicHit(this, target, damage, clientDelay, serverDelay)
                manager.giveCombatXp(this, target, attack, hit.damage)
            }

            if (chargeResult.fullyUncharged) {
                manager.stopCombat(this)
                mes("Your ${spec.name} has run out of charges.") // Authored (not Wiki).
                return
            }
            manager.continueCombat(this, target)
        }

        /** A "(full)" trident becomes its charged form holding [PoweredStaffSpec.fullCharges]. */
        private fun ProtectedAccess.fillFullForm() {
            val held = player.righthand ?: return
            if (spec.full.none { it.id == held.id }) return
            val vars = 0.withBits(varobjs.charges_32767.bits, spec.fullCharges)
            player.worn[Wearpos.RightHand.slot] = InvObj(spec.charged.first(), vars = vars)
        }
    }

    private class UnchargedStaff(private val spec: PoweredStaffSpec, private val manager: WeaponAttackManager) :
        MagicWeapon {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Staff): Boolean {
            empty()
            return true
        }

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Staff): Boolean {
            empty()
            return true
        }

        private fun ProtectedAccess.empty() {
            mes("Your ${spec.name} has no charges.") // Authored (not Wiki).
            manager.stopCombat(this)
        }
    }

    private companion object {
        const val ATTACK_RATE = 4
        /** Wiki (sanguinesti staff): a 1/5 chance, 8 more damage, half the damage healed. */
        const val LEECH_CHANCE = 5
        const val LEECH_EXTRA = 8
        /** Wiki (Thammaron's/accursed sceptre): +50% accuracy and damage vs npcs in the Wilderness. */
        const val WILDERNESS_BOOST = 1.5
    }
}
