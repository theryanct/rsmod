package org.rsmod.content.other.special.attacks.melee

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.specials.SpecialAttackManager
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.specials.SpecialAttackRepository
import org.rsmod.api.specials.combat.MeleeSpecialAttack
import org.rsmod.api.specials.events.AncientMaceSpecialEvent
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType

/**
 * The ancient mace's "Favour of the War God" (100% energy, the cache's sa_energy_requirements):
 * a normal melee hit that goes through Protect from Melee and siphons prayer: the target loses
 * Prayer points equal to the damage and you gain them (above your maximum; Wiki: Ancient mace).
 */
class AncientMaceSpecialAttack @Inject constructor(private val eventBus: EventBus) :
    SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        registerMelee(AncientMaceObjs.ancient_mace, AncientMace(manager, eventBus))
    }

    private class AncientMace(
        private val manager: SpecialAttackManager,
        private val eventBus: EventBus,
    ) : MeleeSpecialAttack {
        override suspend fun ProtectedAccess.attack(
            target: Npc,
            attack: CombatAttack.Melee,
        ): Boolean {
            val damage = swing(target, attack)
            // Before the hit, so a protection prayer the npc's content keeps can drop first.
            eventBus.publish(AncientMaceSpecialEvent(player, target, damage))
            manager.queueMeleeHit(this, target, damage)
            siphon(damage)
            manager.continueCombat(this, target)
            return true
        }

        override suspend fun ProtectedAccess.attack(
            target: Player,
            attack: CombatAttack.Melee,
        ): Boolean {
            val damage = swing(target, attack)
            // Through Protect from Melee: a typeless hit skips the protection reduction.
            target.queueHit(player, 1, HitType.Typeless, damage)
            if (damage > 0) target.statSub(stats.prayer, damage, 0)
            siphon(damage)
            manager.continueCombat(this, target)
            return true
        }

        private fun ProtectedAccess.swing(target: org.rsmod.game.entity.PathingEntity, attack: CombatAttack.Melee): Int {
            anim(AncientMaceSeqs.special)
            spotanim(AncientMaceSpots.special)
            val damage =
                manager.rollMeleeDamage(
                    source = this,
                    target = target,
                    attack = attack,
                    accuracyMultiplier = 1.0,
                    maxHitMultiplier = 1.0,
                )
            manager.giveCombatXp(this, target, attack, damage)
            return damage
        }

        private fun ProtectedAccess.siphon(damage: Int) {
            if (damage > 0) statAdd(stats.prayer, damage, 0)
        }
    }
}

internal object AncientMaceObjs : ObjReferences() {
    val ancient_mace = find("ancient_goblin_mace")
}

internal object AncientMaceSeqs : SeqReferences() {
    val special = find("slice_player_mace_special_attack")
}

internal object AncientMaceSpots : SpotanimReferences() {
    val special = find("slice_player_mace_special_attack_spotanim")
}
