package org.rsmod.content.other.special.weapons

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.weapons.MagicWeapon
import org.rsmod.api.weapons.RangedWeapon
import org.rsmod.api.weapons.WeaponAttackManager
import org.rsmod.api.weapons.WeaponMap
import org.rsmod.api.weapons.WeaponRepository
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player

/**
 * The Gauntlet's crystal staves and bows (Wiki "Crystal staff (basic)", "(attuned)", "(perfected)" and "Crystal bow
 * (perfected)"; the Gauntlet gives them, HunllefGauntlet.kt).
 * - A staff casts its own spell with no runes or charges: "a max hit of 23 / 31 / 39, regardless of level", every
 *   "4 ticks", range 10 (the cache's).
 * - A bow fires with no arrows (it is made of crystal, as the crystal bow outside); its speed and range are the cache's,
 *   its damage the bow's own ranged strength.
 * Estimate (not on those pages): the staff's cast animation is the powered staves' one; the bow's arrow is the crystal
 * bow's glowing arrow.
 */
class GauntletWeapons @Inject constructor() : WeaponMap {
    override fun WeaponRepository.register(manager: WeaponAttackManager) {
        for ((staff, maxHit) in GauntletWeaponObjs.staves) register(staff, CrystalStaff(manager, maxHit))
        for (bow in GauntletWeaponObjs.bows) register(bow, CrystalBow(manager))
    }

    private class CrystalStaff(private val manager: WeaponAttackManager, private val maxHit: Int) : MagicWeapon {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Staff): Boolean {
            cast(target, attack)
            return true
        }

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Staff): Boolean {
            cast(target, attack)
            return true
        }

        private fun ProtectedAccess.cast(target: PathingEntity, attack: CombatAttack.Staff) {
            manager.setNextAttackDelay(this, STAFF_SPEED)
            anim(GauntletWeaponSeqs.cast)
            spotanim(GauntletWeaponSpots.staff_cast, height = 92)
            val proj = manager.spawnProjectile(this, target, GauntletWeaponSpots.staff_travel, projanims.magic_spell)
            val (serverDelay, clientDelay) = proj.durations
            if (manager.rollStaffSplash(this, target, attack)) {
                manager.playSplashFx(this, target, clientDelay, castSound = null, soundRadius = 10)
                manager.queueSplashHit(this, target, clientDelay, serverDelay)
            } else {
                val damage = manager.rollStaffMaxHit(this, target, maxHit)
                manager.playMagicHitFx(
                    source = this,
                    target = target,
                    clientDelay = clientDelay,
                    castSound = null,
                    soundRadius = 10,
                    hitSpot = GauntletWeaponSpots.staff_impact,
                    hitSpotHeight = 124,
                    hitSound = null,
                )
                val hit = manager.queueMagicHit(this, target, damage, clientDelay, serverDelay)
                manager.giveCombatXp(this, target, attack, hit.damage)
            }
            manager.continueCombat(this, target)
        }
    }

    private class CrystalBow(private val manager: WeaponAttackManager) : RangedWeapon {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Ranged): Boolean {
            shoot(target, attack)
            return true
        }

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Ranged): Boolean {
            shoot(target, attack)
            return true
        }

        private fun ProtectedAccess.shoot(target: PathingEntity, attack: CombatAttack.Ranged) {
            anim(GauntletWeaponSeqs.bow)
            spotanim(GauntletWeaponSpots.arrow_launch, height = 96, slot = constants.spotanim_slot_combat)
            val proj = manager.spawnProjectile(this, target, GauntletWeaponSpots.arrow_travel, projanims.arrow)
            val (serverDelay, clientDelay) = proj.durations
            val damage = manager.rollRangedDamage(this, target, attack)
            val hit = manager.queueRangedHit(this, target, null, damage, clientDelay, serverDelay)
            manager.giveCombatXp(this, target, attack, hit.damage)
            manager.continueCombat(this, target)
        }
    }

    companion object {
        /** Wiki: "4 ticks (2.4s)" for each staff. */
        const val STAFF_SPEED: Int = 4
        /** Wiki: "a max hit of 23 / 31 / 39, regardless of level" (basic, attuned, perfected). */
        val STAFF_MAX_HITS: List<Int> = listOf(23, 31, 39)
    }
}

internal object GauntletWeaponObjs : ObjReferences() {
    val staves = (1..3).map { find("gauntlet_magic_t$it") }.zip(GauntletWeapons.STAFF_MAX_HITS)
    val bows = (1..3).map { find("gauntlet_ranged_t$it") }
}

internal object GauntletWeaponSeqs : SeqReferences() {
    val cast = find("human_castwave_staff")
    val bow = find("human_bow")
}

internal object GauntletWeaponSpots : SpotanimReferences() {
    val staff_cast = find("crystal_staff_casting")
    val staff_travel = find("crystal_staff_projectile")
    val staff_impact = find("crystal_staff_impact")
    val arrow_travel = find("sp_attack_glow_arrow_travel")
    val arrow_launch = find("sp_attack_glow_arrow_launch")
}
