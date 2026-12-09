package org.rsmod.content.other.special.attacks.melee

import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.stat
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
 * Ancient mace, Favour of the War God (OSRS Wiki): a normal hit that drains the target's Prayer by
 * the damage dealt and restores the wielder's Prayer by the same amount (it can go above the
 * maximum). Energy cost from the cache's special energy enum. Against Sigmund in Another Slice of
 * H.A.M. the quest strips his protection prayers when this lands.
 */
class AncientMaceSpecialAttack : SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        registerMelee(MaceObjs.ancient_mace, AncientMace(manager))
    }

    private class AncientMace(private val manager: SpecialAttackManager) : MeleeSpecialAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Melee): Boolean {
            favour(target, attack)
            return true
        }

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Melee): Boolean {
            val damage = favour(target, attack)
            val drain = minOf(target.stat(stats.prayer), damage)
            if (drain > 0) target.statSub(stats.prayer, drain, 0)
            return true
        }

        private fun ProtectedAccess.favour(target: PathingEntity, attack: CombatAttack.Melee): Int {
            anim(MaceSeqs.special)
            spotanim(spot = MaceSpots.special, slot = constants.spotanim_slot_combat, height = 0)
            val damage =
                manager.rollMeleeDamage(
                    source = this,
                    target = target,
                    attack = attack,
                    accuracyMultiplier = 1.0,
                    maxHitMultiplier = 1.0,
                )
            if (damage > 0) statBoost(stats.prayer, damage, 0)
            manager.giveCombatXp(this, target, attack, damage)
            manager.queueMeleeHit(this, target, damage)
            manager.continueCombat(this, target)
            return damage
        }
    }
}

internal object MaceObjs : ObjReferences() {
    val ancient_mace = find("ancient_goblin_mace")
}

internal object MaceSeqs : SeqReferences() {
    val special = find("slice_player_mace_special_attack")
}

internal object MaceSpots : SpotanimReferences() {
    val special = find("slice_player_mace_special_attack_spotanim")
}
