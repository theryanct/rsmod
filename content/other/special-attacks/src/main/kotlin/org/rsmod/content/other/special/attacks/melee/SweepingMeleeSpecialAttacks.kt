package org.rsmod.content.other.special.attacks.melee

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.params
import org.rsmod.api.npc.isValidTarget
import org.rsmod.api.npc.owner.NpcOwners
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.slayerLvl
import org.rsmod.api.repo.npc.NpcRepository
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
import org.rsmod.game.interact.InteractionOp
import org.rsmod.map.zone.ZoneKey

/**
 * Melee specials that can hit more than the target (OSRS Wiki weapon pages; energy from the cache).
 *
 * - Dragon 2h sword, Powerstab (60%): in a multi-combat area, also hits every other attackable npc
 *   within 1 square of the wielder (own tile included), at most 14 npcs in all; in single combat it
 *   hits only the target. Each hit is rolled on its own, against Slash, with no multiplier.
 * - Dragon and crystal halberd, Sweep (30%): 110% damage against Slash; a target larger than 1x1
 *   takes a second hit at 75% accuracy.
 *
 * Not modelled: Sweep's "up to 10 NPCs in a 3x1 area centred on the main target" in multi-combat
 * (the Wiki doesn't say which way the 3x1 runs), and both specials' extra players in PvP (at most 3).
 * The halberd's spotanims come in four colours and the Wiki doesn't say which is whose: none played.
 */
class SweepingMeleeSpecialAttacks @Inject constructor(private val npcRepo: NpcRepository) : SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        registerMelee(SweepingObjs.dragon_2h_sword, Powerstab(manager, npcRepo))
        for (obj in SweepingObjs.halberds) registerMelee(obj, Sweep(manager))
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

        fun ProtectedAccess.hit(
            target: PathingEntity,
            attack: CombatAttack.Melee,
            accuracy: Double,
            damage: Double,
        ) {
            val rolled =
                manager.rollMeleeDamage(
                    this,
                    target,
                    attack,
                    accuracyMultiplier = accuracy,
                    maxHitMultiplier = damage,
                    blockType = MeleeAttackType.Slash,
                )
            val queued = manager.queueMeleeHit(this, target, rolled)
            manager.giveCombatXp(this, target, attack, queued.damage)
        }
    }

    private class Powerstab(manager: SpecialAttackManager, private val npcRepo: NpcRepository) : Base(manager) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            anim(SweepingSeqs.powerstab)
            spotanim(SweepingSpots.powerstab, height = 0, slot = constants.spotanim_slot_combat)
            hit(target, attack, accuracy = 1.0, damage = 1.0)
            if (target !is Npc || !mapMultiway()) return
            val others =
                npcRepo
                    .findAll(ZoneKey.from(player.coords), zoneRadius = 1)
                    .filter { it !== target && it.coords.level == player.coords.level }
                    .filter { player.isWithinDistance(it, 1) }
                    .filter { attackable(it) }
                    .take(POWERSTAB_MAX_NPCS - 1)
                    .toList()
            for (npc in others) hit(npc, attack, accuracy = 1.0, damage = 1.0)
        }

        /** As a normal attack: a valid target with an Attack op that the wielder's Slayer level can wound. */
        private fun ProtectedAccess.attackable(npc: Npc): Boolean {
            if (!npc.isValidTarget()) return false
            // Someone else's player-made foe (NpcOwners): not hit as an extra target either.
            if (!NpcOwners.mayAttack(npc, player)) return false
            val seen = npcVisType(npc)
            if (!seen.hasOp(InteractionOp.Op2)) return false
            val slayer = maxOf(npc.visType.param(params.slayer_levelrequire), seen.param(params.slayer_levelrequire))
            return slayer <= 1 || player.slayerLvl >= slayer
        }
    }

    private class Sweep(manager: SpecialAttackManager) : Base(manager) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            anim(SweepingSeqs.sweep)
            hit(target, attack, accuracy = 1.0, damage = SWEEP_DAMAGE)
            if (target.size > 1) hit(target, attack, accuracy = SWEEP_SECOND_ACCURACY, damage = SWEEP_DAMAGE)
        }
    }

    companion object {
        const val POWERSTAB_MAX_NPCS: Int = 14
        const val SWEEP_DAMAGE: Double = 1.1
        const val SWEEP_SECOND_ACCURACY: Double = 0.75
    }
}

internal object SweepingObjs : ObjReferences() {
    val dragon_2h_sword = find("dragon_2h_sword")
    val dragon_halberd = find("dragon_halberd")
    val crystal_halberd = find("crystal_halberd")
    val crystal_halberd_new = find("crystal_halberd_2500")

    val halberds = listOf(dragon_halberd, crystal_halberd, crystal_halberd_new)
}

internal object SweepingSeqs : SeqReferences() {
    val powerstab = find("dh_sword_update_dragon_special_player")
    val sweep = find("dragon_halberd_special_attack")
}

internal object SweepingSpots : SpotanimReferences() {
    val powerstab = find("dh_sword_update_dragon_2h_sword_special_spotanim")
}
