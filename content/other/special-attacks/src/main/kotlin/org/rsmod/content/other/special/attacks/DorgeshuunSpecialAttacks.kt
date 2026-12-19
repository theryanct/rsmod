package org.rsmod.content.other.special.attacks

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.npc.lastAttackingPlayerUid
import org.rsmod.api.combat.manager.RangedAmmoManager
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.quiver
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.specials.SpecialAttackManager
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.specials.SpecialAttackRepository
import org.rsmod.api.specials.combat.MeleeSpecialAttack
import org.rsmod.api.specials.combat.RangedSpecialAttack
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjTypeList

/**
 * Death to the Dorgeshuun's reward weapons (OSRS Wiki "Bone dagger", "Dorgeshuun crossbow",
 * "Special attacks"): Backstab and Snipe, 75% energy (the cache's `sa_energy_requirements`).
 * - A guaranteed hit when the attacker wasn't the last player to attack the target ("unsuspecting";
 *   an npc no player has hit counts). Otherwise a normal accuracy roll. Normal max hit.
 * - Lowers the target's Defence by the damage dealt, only while its Defence is at or above its base
 *   level (Mod Ash, 6 June 2024), so a second spec on a drained target drains nothing.
 * - The special needs Death to the Dorgeshuun complete (QuestGates); wielding doesn't (Wiki). The
 *   refusal message is authored (none in the cache) and spends no energy.
 * - Authored: against players the "last attacker" isn't tracked, so it's a normal accuracy roll.
 */
class DorgeshuunSpecialAttacks
@Inject
constructor(private val objTypes: ObjTypeList, private val ammunition: RangedAmmoManager) :
    SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        for (dagger in DorgObjs.daggers) registerMelee(dagger, Backstab(manager))
        registerRanged(DorgObjs.crossbow, Snipe(manager, ammunition, objTypes))
    }

    private class Backstab(private val manager: SpecialAttackManager) : MeleeSpecialAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Melee): Boolean =
            backstab(target, attack)

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Melee): Boolean =
            backstab(target, attack)

        private fun ProtectedAccess.backstab(target: PathingEntity, attack: CombatAttack.Melee): Boolean {
            if (!specUnlocked()) return false
            anim(DorgSeqs.stab)
            spotanim(DorgSpots.dagger, height = 0, slot = constants.spotanim_slot_combat)
            val hit =
                unsuspecting(target) ||
                    manager.rollMeleeAccuracy(this, target, attack.type, attack.style, attack.type, multiplier = 1.0)
            val max = manager.calculateMeleeMaxHit(this, target, attack.type, attack.style, multiplier = 1.0)
            val damage = if (hit) random.of(0, max) else 0
            val queued = manager.queueMeleeHit(this, target, damage)
            manager.giveCombatXp(this, target, attack, queued.damage)
            drainDefence(target, damage)
            manager.continueCombat(this, target)
            return true
        }
    }

    private class Snipe(
        private val manager: SpecialAttackManager,
        private val ammunition: RangedAmmoManager,
        private val objTypes: ObjTypeList,
    ) : RangedSpecialAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Ranged): Boolean =
            snipe(target, attack)

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Ranged): Boolean =
            snipe(target, attack)

        private fun ProtectedAccess.snipe(target: PathingEntity, attack: CombatAttack.Ranged): Boolean {
            if (!specUnlocked()) return false
            val weaponType = objTypes[attack.weapon]
            val quiverType = objTypes.getOrNull(player.quiver)
            if (!ammunition.attemptAmmoUsage(player, weaponType, quiverType)) {
                manager.stopCombat(this)
                return false
            }
            if (quiverType?.paramOrNull(params.proj_travel) == null) {
                manager.stopCombat(this)
                mes("You are unable to fire your ammunition.")
                return false
            }
            anim(DorgSeqs.fire)
            spotanim(DorgSpots.launch, height = 96, slot = constants.spotanim_slot_combat)
            val proj = manager.spawnProjectile(this, target, DorgSpots.bolt_special, projanims.bolt)
            val hit =
                unsuspecting(target) ||
                    manager.rollRangedAccuracy(this, target, attack.type, attack.style, attack.type, multiplier = 1.0)
            val max =
                manager.calculateRangedMaxHit(this, target, attack.type, attack.style, multiplier = 1.0, boltSpecDamage = 0)
            val damage = if (hit) random.of(0, max) else 0
            ammunition.useQuiverAmmo(player = player, quiverType = quiverType, dropCoord = target.coords, dropDelay = proj.serverCycles)
            val queued = manager.queueRangedHit(this, target, quiverType, damage, proj.clientCycles, proj.serverCycles)
            manager.giveCombatXp(this, target, attack, queued.damage)
            drainDefence(target, damage)
            manager.continueCombat(this, target)
            return true
        }
    }

    companion object {
        /** dttd_main at Death to the Dorgeshuun's completion. */
        const val DTTD_COMPLETE: Int = 13

        /** Authored (no cache message): the spec refused before the quest. */
        const val LOCKED_MESSAGE: String = "You need to complete Death to the Dorgeshuun to use this special attack."

        /** Wiki: guaranteed unless this attacker was the last one to attack the target. */
        fun unsuspecting(attacker: Player, target: PathingEntity): Boolean =
            target is Npc && target.lastAttackingPlayerUid != attacker.uid

        private fun ProtectedAccess.unsuspecting(target: PathingEntity): Boolean = unsuspecting(player, target)

        fun specUnlocked(player: Player): Boolean =
            !player.isFeatureOn(Feature.QuestGates) || player.vars[DorgVarBits.dttd] >= DTTD_COMPLETE

        private fun ProtectedAccess.specUnlocked(): Boolean {
            if (specUnlocked(player)) return true
            mes(LOCKED_MESSAGE)
            return false
        }

        /** Defence down by [damage], only while it's at (or above) its base level. */
        fun drainDefence(target: PathingEntity, damage: Int) {
            if (damage <= 0) return
            when (target) {
                is Npc ->
                    if (target.defenceLvl >= target.baseDefenceLvl) {
                        target.defenceLvl = (target.defenceLvl - damage).coerceAtLeast(0)
                    }
                is Player ->
                    if (target.stat(stats.defence) >= target.statBase(stats.defence)) {
                        target.statSub(stats.defence, damage, 0)
                    }
            }
        }
    }
}

internal object DorgObjs : ObjReferences() {
    val daggers =
        listOf(
            find("dttd_bone_dagger"),
            find("dttd_bone_dagger_p"),
            find("dttd_bone_dagger_p+"),
            find("dttd_bone_dagger_p++"),
        )
    val crossbow = find("dttd_bone_crossbow")
}

internal object DorgSeqs : SeqReferences() {
    val stab = find("dttd_player_stab_bone_dagger")
    val fire = find("dttd_player_fire_bone_crossbow")
}

internal object DorgSpots : SpotanimReferences() {
    val dagger = find("dttd_dagger_sp_attack_spotanim")
    val launch = find("bone_crossbow_launch")
    val bolt_special = find("dttd_bone_crossbowbolt_travel_sp_attack")
}

internal object DorgVarBits : VarBitReferences() {
    val dttd = find("dttd_main")
}
