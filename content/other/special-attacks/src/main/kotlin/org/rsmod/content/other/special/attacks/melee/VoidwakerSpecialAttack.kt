package org.rsmod.content.other.special.attacks.melee

import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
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
 * Voidwaker, Disrupt (Wiki): a guaranteed Magic hit of 50-150% of the wielder's melee max hit
 * (before target damage reductions), 2 Magic xp per damage. Energy (50%) comes from the weapon's
 * cache param, as for every special.
 */
class VoidwakerSpecialAttack : SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        registerMelee(VoidwakerSpecialObjs.voidwaker, Disrupt(manager))
    }

    private class Disrupt(private val manager: SpecialAttackManager) : MeleeSpecialAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Melee): Boolean {
            disrupt(target, attack)
            return true
        }

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Melee): Boolean {
            disrupt(target, attack)
            return true
        }

        private fun ProtectedAccess.disrupt(target: PathingEntity, attack: CombatAttack.Melee) {
            anim(VoidwakerSpecialSeqs.special)
            target.spotanim(VoidwakerSpecialSpots.impact, height = 0, slot = constants.spotanim_slot_combat)
            val maxHit =
                manager.calculateMeleeMaxHit(this, target, attack.type, attack.style, multiplier = 1.0)
            val damage = rollDisrupt(maxHit, random.of(0, maxHit))
            manager.queueMagicHit(this, target, damage, clientDelay = 0, hitDelay = 1)
            if (damage > 0) statAdvance(stats.magic, damage * XP_PER_DAMAGE)
            manager.continueCombat(this, target)
        }
    }

    internal companion object {
        const val XP_PER_DAMAGE = 2.0

        /** [roll] in 0..maxHit maps onto maxHit/2 .. maxHit*3/2 (Wiki: 50-150% of the max hit). */
        fun rollDisrupt(maxHit: Int, roll: Int): Int = maxHit / 2 + roll
    }
}

internal object VoidwakerSpecialObjs : ObjReferences() {
    val voidwaker = find("voidwaker")
}

internal object VoidwakerSpecialSeqs : SeqReferences() {
    val special = find("human_special02_voidwaker")
}

internal object VoidwakerSpecialSpots : SpotanimReferences() {
    val impact = find("fx_voidwaker02_special")
}
