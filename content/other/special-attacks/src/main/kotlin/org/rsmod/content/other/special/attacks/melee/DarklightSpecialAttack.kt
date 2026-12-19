package org.rsmod.content.other.special.attacks.melee

import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.config.constants
import org.rsmod.api.config.npc.NpcAttributeTable
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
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

/**
 * Darklight's special attack, Weaken (OSRS Wiki "Darklight"; the cache's `sa_energy_requirements`
 * holds its 50% energy).
 * - The accuracy roll is against the target's stab defence (Mod Ash, 31 October 2016).
 * - A successful hit lowers the target's Attack, Strength and Defence by 5% of their base level + 1,
 *   or 10% + 1 against demons (Mod Ash, 3 January 2018: "It's got a +1 in there").
 * - The drain stacks additively: each successful spec takes the same amount from the current level
 *   (Wiki: two specs = 10% + 2, unlike the dragon warhammer's multiplicative drain).
 * - Normal max hit; Darklight's demonbane bonus comes from the combat formulas (MeleeAttr.Darklight).
 */
class DarklightSpecialAttack : SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        registerMelee(DarklightObjs.darklight, Weaken(manager))
    }

    private class Weaken(private val manager: SpecialAttackManager) : MeleeSpecialAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Melee): Boolean =
            weaken(target, attack)

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Melee): Boolean =
            weaken(target, attack)

        private fun ProtectedAccess.weaken(target: PathingEntity, attack: CombatAttack.Melee): Boolean {
            anim(DarklightSeqs.spec)
            spotanim(DarklightSpots.spec, height = 0, slot = constants.spotanim_slot_combat)
            val hit =
                manager.rollMeleeAccuracy(
                    this,
                    target,
                    attack.type,
                    attack.style,
                    blockType = MeleeAttackType.Stab,
                    multiplier = 1.0,
                )
            val max = manager.calculateMeleeMaxHit(this, target, attack.type, attack.style, multiplier = 1.0)
            val damage = if (hit) random.of(0, max) else 0
            val queued = manager.queueMeleeHit(this, target, damage)
            manager.giveCombatXp(this, target, attack, queued.damage)
            if (hit) drain(target)
            manager.continueCombat(this, target)
            return true
        }
    }

    companion object {
        /** 5% of [base] + 1, or 10% + 1 against a demon (rounded down before the +1). */
        fun drainAmount(base: Int, demon: Boolean): Int = base * (if (demon) 10 else 5) / 100 + 1

        /** Demonic per the npc's `demon` param or the Wiki attribute table (NpcAttributeTable). */
        fun isDemon(target: PathingEntity): Boolean =
            target is Npc &&
                (target.visType.param(params.demon) != 0 ||
                    NpcAttributeTable.has(target.visType.internalName, NpcAttributeTable.DEMON))

        /** One successful Weaken: Attack, Strength and Defence down by [drainAmount] of each base. */
        fun drain(target: PathingEntity, demon: Boolean = isDemon(target)) {
            when (target) {
                is Npc -> {
                    target.attackLvl = (target.attackLvl - drainAmount(target.baseAttackLvl, demon)).coerceAtLeast(0)
                    target.strengthLvl =
                        (target.strengthLvl - drainAmount(target.baseStrengthLvl, demon)).coerceAtLeast(0)
                    target.defenceLvl = (target.defenceLvl - drainAmount(target.baseDefenceLvl, demon)).coerceAtLeast(0)
                }
                is Player ->
                    for (stat in listOf(stats.attack, stats.strength, stats.defence)) {
                        target.statSub(stat, drainAmount(target.statBase(stat), demon), 0)
                    }
            }
        }
    }
}

internal object DarklightObjs : ObjReferences() {
    val darklight = find("darklight")
}

internal object DarklightSeqs : SeqReferences() {
    val spec = find("dark_spec_player")
}

internal object DarklightSpots : SpotanimReferences() {
    val spec = find("dark_spec_spot")
}
