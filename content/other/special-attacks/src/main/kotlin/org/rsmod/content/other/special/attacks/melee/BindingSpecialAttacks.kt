package org.rsmod.content.other.special.attacks.melee

import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.styles.MeleeAttackStyle
import org.rsmod.api.config.constants
import org.rsmod.api.npc.freeze.freeze
import org.rsmod.api.npc.freeze.freezeTicksLeft
import org.rsmod.api.npc.freeze.isStunned
import org.rsmod.api.npc.freeze.stun
import org.rsmod.api.npc.freeze.unfreeze
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.freeze.freezeTicksLeft
import org.rsmod.api.player.freeze.unfreeze
import org.rsmod.api.player.hat
import org.rsmod.api.player.legs
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.torso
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
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.ObjType

/**
 * Specials that freeze, stun or unbind (Wiki "Abyssal tentacle", "Dragon spear", "Zamorakian
 * spear", "Zamorakian hasta", "Blue Moon spear", "Special attacks"; energy from the cache's
 * sa_energy_requirements). Npc freeze and stun: api/npc freeze.
 * - Binding Tentacle (abyssal tentacle; its (or) and Pete Kayer's Challenges variants): 25% more
 *   accuracy; the target is frozen for 8 ticks whether or not the hit lands. Gap: the ~50% chance
 *   of poison starting at 4 is not done (npc poison lives in the weapon-poison content).
 * - Shove (dragon spear and its poisoned, (kp) and (cr) variants; Zamorakian spear and hasta):
 *   never deals damage; the target is stunned for 5 ticks (stalled 2, then stunned 3), and the
 *   attack takes 5 ticks. Refused, with no energy used, on a target bigger than one tile ("That
 *   creature is too large to knock back!") or one already stunned. Gaps: the Wiki's "pushes the
 *   target back" gives no distance, so there is no push; stunning players is not built, so Shove
 *   on a player is refused.
 * - Break Shackles (Blue Moon spear; needs the full Blue Moon armour set, broken pieces included:
 *   the Wiki ties the special to the same full set as Frostweaver): ends the target's binding and
 *   adds 1.5% accuracy and damage per tick of binding removed, the damage bonus capped at 112.5%.
 *   Strength xp. The Last Man Standing spear (its own page) adds 1% per tick, with no cap stated.
 *   Both spears take either set (regular or LMS pieces): the pages say only "the full Blue Moon
 *   armour set" (counting the LMS pieces is an inference). Gaps: no message is sourced for a
 *   missing set (the special does nothing); Yama's final phase counts as indefinitely bound on the
 *   Wiki (Yama is not built).
 */
class BindingSpecialAttacks : SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        val binding = BindingTentacle(manager)
        for (tentacle in BindingObjs.tentacles) registerMelee(tentacle, binding)
        val shove = Shove(manager)
        for (spear in BindingObjs.spears) registerMelee(spear, shove)
        registerMelee(BindingObjs.blue_moon_spear, BreakShackles(manager, BREAK_SHACKLES, BindingObjs.blueMoonSet))
        registerMelee(BindingObjs.lms_blue_moon_spear, BreakShackles(manager, BREAK_SHACKLES_LMS, BindingObjs.blueMoonSet))
    }

    private class BindingTentacle(private val manager: SpecialAttackManager) : MeleeSpecialAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Melee): Boolean {
            bind(target, attack)
            target.freeze(TENTACLE_FREEZE_TICKS)
            manager.continueCombat(this, target)
            return true
        }

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Melee): Boolean {
            bind(target, attack)
            target.freeze(TENTACLE_FREEZE_TICKS, source = player)
            manager.continueCombat(this, target)
            return true
        }

        private fun ProtectedAccess.bind(target: PathingEntity, attack: CombatAttack.Melee) {
            manager.playWeaponFx(this, attack)
            val damage =
                manager.rollMeleeDamage(
                    source = this,
                    target = target,
                    attack = attack,
                    accuracyMultiplier = TENTACLE_ACCURACY,
                    maxHitMultiplier = 1.0,
                )
            val hit = manager.queueMeleeHit(this, target, damage)
            manager.giveCombatXp(this, target, attack, hit.damage)
        }
    }

    private class Shove(private val manager: SpecialAttackManager) : MeleeSpecialAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Melee): Boolean {
            if (target.size > 1) {
                mes(TOO_LARGE_MESSAGE)
                return false
            }
            if (target.isStunned()) return false
            anim(BindingSeqs.shove)
            spotanim(BindingSpots.shove, height = 0, slot = constants.spotanim_slot_combat)
            target.stun(SHOVE_STUN_TICKS)
            target.spotanim(BindingSpots.stunned)
            manager.setNextAttackDelay(this, SHOVE_ATTACK_TICKS)
            manager.continueCombat(this, target)
            return true
        }

        // Stunning players is not built (see the class KDoc): no Shove on a player.
        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Melee): Boolean =
            false
    }

    private class BreakShackles(
        private val manager: SpecialAttackManager,
        private val bonus: ShacklesBonus,
        private val set: List<List<ObjType>>,
    ) : MeleeSpecialAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Melee): Boolean {
            if (!wearsSet()) return false
            val bound = target.freezeTicksLeft()
            strike(target, attack, bound)
            target.unfreeze()
            manager.continueCombat(this, target)
            return true
        }

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Melee): Boolean {
            if (!wearsSet()) return false
            val bound = target.freezeTicksLeft()
            strike(target, attack, bound)
            target.unfreeze()
            manager.continueCombat(this, target)
            return true
        }

        private fun ProtectedAccess.wearsSet(): Boolean {
            val worn = listOf(player.hat, player.torso, player.legs)
            return set.all { piece -> worn.any { it.isAny(piece) } }
        }

        private fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee, bound: Int) {
            manager.playWeaponFx(this, attack)
            val damage =
                manager.rollMeleeDamage(
                    source = this,
                    target = target,
                    attack = attack,
                    accuracyMultiplier = bonus.accuracy(bound),
                    maxHitMultiplier = bonus.damage(bound),
                )
            val hit = manager.queueMeleeHit(this, target, damage)
            // Wiki: Break Shackles gives Strength experience whatever the chosen style.
            manager.giveCombatXp(this, target, attack.copy(style = MeleeAttackStyle.Aggressive), hit.damage)
        }
    }

    /** Break Shackles: +[perTick] accuracy and damage per bound tick, damage bonus capped at [damageCap]. */
    data class ShacklesBonus(val perTick: Double, val damageCap: Double?) {
        fun accuracy(bound: Int): Double = 1.0 + perTick * bound

        fun damage(bound: Int): Double {
            val extra = perTick * bound
            return 1.0 + if (damageCap == null) extra else minOf(extra, damageCap)
        }
    }

    companion object {
        const val TENTACLE_ACCURACY = 1.25
        const val TENTACLE_FREEZE_TICKS = 8
        const val SHOVE_STUN_TICKS = 5
        const val SHOVE_ATTACK_TICKS = 5
        const val TOO_LARGE_MESSAGE = "That creature is too large to knock back!"
        val BREAK_SHACKLES = ShacklesBonus(perTick = 0.015, damageCap = 1.125)
        val BREAK_SHACKLES_LMS = ShacklesBonus(perTick = 0.01, damageCap = null)

        private fun InvObj?.isAny(types: List<ObjType>): Boolean =
            this != null && types.any { it.id == id }
    }
}

internal object BindingObjs : ObjReferences() {
    val abyssal_tentacle = find("abyssal_tentacle")
    val abyssal_tentacle_or = find("league_3_whip_tentacle")
    val abyssal_tentacle_pete_kayer = find("br_abyssal_tentacle")
    val tentacles = listOf(abyssal_tentacle, abyssal_tentacle_or, abyssal_tentacle_pete_kayer)

    val dragon_spear = find("dragon_spear")
    val dragon_spear_p = find("dragon_spear_p")
    val dragon_spear_p_plus = find("dragon_spear_p+")
    val dragon_spear_p_plus_plus = find("dragon_spear_p++")
    val dragon_spear_kp = find("tbwt_dragon_spear_kp")
    val dragon_spear_cr = find("bh_dragon_spear_corrupted")
    val dragon_spear_p_cr = find("bh_dragon_spear_p_corrupted")
    val dragon_spear_p_plus_cr = find("bh_dragon_spear_p+_corrupted")
    val dragon_spear_p_plus_plus_cr = find("bh_dragon_spear_p++_corrupted")
    val zamorak_spear = find("zamorak_spear")
    val zamorak_hasta = find("zamorak_hasta")
    val spears =
        listOf(
            dragon_spear,
            dragon_spear_p,
            dragon_spear_p_plus,
            dragon_spear_p_plus_plus,
            dragon_spear_kp,
            dragon_spear_cr,
            dragon_spear_p_cr,
            dragon_spear_p_plus_cr,
            dragon_spear_p_plus_plus_cr,
            zamorak_spear,
            zamorak_hasta,
        )

    val blue_moon_spear = find("frostmoon_spear")
    val lms_blue_moon_spear = find("br_frostmoon_spear")

    /** Each piece: new, used (degraded), broken, or the Last Man Standing copy. */
    val blueMoonSet =
        listOf(
            listOf(
                find("frost_moon_helm"),
                find("frost_moon_helm_degraded"),
                find("frost_moon_helm_broken"),
                find("br_frost_moon_helm"),
            ),
            listOf(
                find("frost_moon_chestplate"),
                find("frost_moon_chestplate_degraded"),
                find("frost_moon_chestplate_broken"),
                find("br_frost_moon_chestplate"),
            ),
            listOf(
                find("frost_moon_tassets"),
                find("frost_moon_tassets_degraded"),
                find("frost_moon_tassets_broken"),
                find("br_frost_moon_tassets"),
            ),
        )
}

internal object BindingSeqs : SeqReferences() {
    val shove = find("shove")
}

internal object BindingSpots : SpotanimReferences() {
    val shove = find("sp_attack_shove_spotanim")
    val stunned = find("stunned_shove")
}
