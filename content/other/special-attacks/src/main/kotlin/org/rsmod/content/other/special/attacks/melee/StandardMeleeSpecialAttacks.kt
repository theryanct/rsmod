package org.rsmod.content.other.special.attacks.melee

import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.stat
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
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.spot.SpotanimType

/**
 * Single-target melee specials whose effect is an accuracy and damage multiplier, sometimes with
 * a second hit or a drain (OSRS Wiki weapon pages and "Special attacks"; energy is the cache's
 * sa_energy_requirements). Seqs and spotanims are the cache's own special ones.
 *
 * - Dragon dagger, Puncture (25%): two hits, each rolled on its own at 115% accuracy and damage,
 *   against Slash.
 * - Dragon mace, Shatter (25%): 125% accuracy, 150% damage, against Crush.
 * - Dragon sword, Wild Stab (40%): 125% accuracy and damage, against Stab whatever the style.
 *   (Its PvP "ignores Protect from Melee" is not modelled: hit modifiers apply after the spec.)
 * - Dragon warhammer, Smash (50%): 150% damage; a hit that deals damage lowers the target's
 *   current Defence by 30%, rounded down (75 -> 53 -> 38). Rolls against Crush.
 * - Dragon scimitar, Sever (55%): 125% accuracy against Slash. (Its PvP protection-prayer disable
 *   is not modelled.)
 * - Abyssal whip, Energy Drain (50%): 125% accuracy against Slash; in PvP the target loses 10% of
 *   its run energy to the wielder ("You feel drained!").
 * - Abyssal dagger, Abyssal Puncture (25%): one accuracy roll at 125% for two hits (both land or
 *   both miss), each at 85% damage, against Slash.
 * - Abyssal bludgeon, Penance (50%): 0.5% more damage for each Prayer point the wielder is missing.
 *
 * Poisoned (p, p+, p++), ornament and recolour variants (Abyssal whip (or) is league_3_whip) share
 * their base weapon's special.
 */
class StandardMeleeSpecialAttacks : SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        for (obj in StandardSpecialObjs.dragon_daggers) registerMelee(obj, Puncture(manager))
        registerMelee(StandardSpecialObjs.dragon_mace, Shatter(manager))
        registerMelee(StandardSpecialObjs.dragon_sword, WildStab(manager))
        for (obj in StandardSpecialObjs.dragon_warhammers) registerMelee(obj, Smash(manager))
        for (obj in StandardSpecialObjs.dragon_scimitars) registerMelee(obj, Sever(manager))
        for (obj in StandardSpecialObjs.abyssal_whips) registerMelee(obj, EnergyDrain(manager))
        for (obj in StandardSpecialObjs.abyssal_daggers) registerMelee(obj, AbyssalPuncture(manager))
        registerMelee(StandardSpecialObjs.abyssal_bludgeon, Penance(manager))
    }

    /** The shared shape: play the special's seq and spotanim, then [strike] the target. */
    private abstract class Standard(
        protected val manager: SpecialAttackManager,
        private val seq: SeqType,
        private val spot: SpotanimType,
        private val spotHeight: Int = 0,
    ) : MeleeSpecialAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Melee): Boolean =
            run(target, attack)

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Melee): Boolean =
            run(target, attack)

        private fun ProtectedAccess.run(target: PathingEntity, attack: CombatAttack.Melee): Boolean {
            anim(seq)
            spotanim(spot = spot, slot = constants.spotanim_slot_combat, height = spotHeight)
            strike(target, attack)
            manager.continueCombat(this, target)
            return true
        }

        abstract fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee)

        /** One accuracy roll and one damage roll; queues the hit, gives its xp, returns the damage that lands. */
        fun ProtectedAccess.single(
            target: PathingEntity,
            attack: CombatAttack.Melee,
            accuracy: Double,
            damage: Double,
            block: MeleeAttackType?,
        ): Int {
            val rolled =
                manager.rollMeleeDamage(
                    source = this,
                    target = target,
                    attack = attack,
                    accuracyMultiplier = accuracy,
                    maxHitMultiplier = damage,
                    blockType = block,
                )
            // The target's hit modifiers apply as the hit is queued (e.g. an npc immune to melee).
            val dealt = manager.queueMeleeHit(this, target, rolled).damage
            manager.giveCombatXp(this, target, attack, dealt)
            return dealt
        }
    }

    private class Puncture(manager: SpecialAttackManager) :
        Standard(manager, StandardSpecialSeqs.puncture, StandardSpecialSpots.puncture, spotHeight = 100) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            repeat(2) { single(target, attack, accuracy = 1.15, damage = 1.15, block = MeleeAttackType.Slash) }
        }
    }

    private class Shatter(manager: SpecialAttackManager) :
        Standard(manager, StandardSpecialSeqs.shatter, StandardSpecialSpots.shatter, spotHeight = 100) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            single(target, attack, accuracy = 1.25, damage = 1.5, block = MeleeAttackType.Crush)
        }
    }

    private class WildStab(manager: SpecialAttackManager) :
        Standard(manager, StandardSpecialSeqs.wild_stab, StandardSpecialSpots.wild_stab) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            single(target, attack, accuracy = 1.25, damage = 1.25, block = MeleeAttackType.Stab)
        }
    }

    private class Smash(manager: SpecialAttackManager) :
        Standard(manager, StandardSpecialSeqs.smash, StandardSpecialSpots.smash) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            val landed = single(target, attack, accuracy = 1.0, damage = 1.5, block = MeleeAttackType.Crush)
            if (landed > 0) drainDefence(target)
        }

        private fun drainDefence(target: PathingEntity) {
            when (target) {
                is Npc -> target.defenceLvl -= smashDrain(target.defenceLvl)
                is Player -> target.statSub(stats.defence, smashDrain(target.stat(stats.defence)), 0)
            }
        }
    }

    private class Sever(manager: SpecialAttackManager) :
        Standard(manager, StandardSpecialSeqs.sever, StandardSpecialSpots.sever, spotHeight = 100) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            single(target, attack, accuracy = 1.25, damage = 1.0, block = MeleeAttackType.Slash)
        }
    }

    private class EnergyDrain(manager: SpecialAttackManager) :
        Standard(manager, StandardSpecialSeqs.energy_drain, StandardSpecialSpots.energy_drain, spotHeight = 100) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            single(target, attack, accuracy = 1.25, damage = 1.0, block = MeleeAttackType.Slash)
            if (target is Player) {
                val (left, gained) = drainRunEnergy(target.runEnergy, player.runEnergy)
                target.runEnergy = left
                player.runEnergy = gained
                target.mes(DRAINED_MESSAGE)
            }
        }
    }

    private class AbyssalPuncture(manager: SpecialAttackManager) :
        Standard(manager, StandardSpecialSeqs.abyssal_puncture, StandardSpecialSpots.abyssal_puncture) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            val hit =
                manager.rollMeleeAccuracy(this, target, attack.type, attack.style, MeleeAttackType.Slash, 1.25)
            repeat(2) {
                val rolled = if (hit) manager.rollMeleeMaxHit(this, target, attack.type, attack.style, 0.85) else 0
                val queued = manager.queueMeleeHit(this, target, rolled)
                manager.giveCombatXp(this, target, attack, queued.damage)
            }
        }
    }

    private class Penance(manager: SpecialAttackManager) :
        Standard(manager, StandardSpecialSeqs.penance, StandardSpecialSpots.penance) {
        override fun ProtectedAccess.strike(target: PathingEntity, attack: CombatAttack.Melee) {
            val missing = (player.statBase(stats.prayer) - player.stat(stats.prayer)).coerceAtLeast(0)
            single(target, attack, accuracy = 1.0, damage = penanceMultiplier(missing), block = attack.type)
        }
    }

    companion object {
        const val DRAINED_MESSAGE = "You feel drained!"

        /** Smash: 30% of the current Defence, rounded down (Wiki: 75 loses 22, then 53 loses 15). */
        fun smashDrain(current: Int): Int = current * 3 / 10

        /**
         * Energy Drain (PvP): the target loses 10% of its run energy to the wielder, whose energy
         * stops at the maximum. Returns (target's energy, wielder's energy).
         */
        fun drainRunEnergy(target: Int, wielder: Int): Pair<Int, Int> {
            val taken = target / 10
            return (target - taken) to (wielder + taken).coerceAtMost(constants.run_max_energy)
        }

        /** Penance: 0.5% more damage per missing Prayer point. */
        fun penanceMultiplier(missingPrayer: Int): Double = 1.0 + missingPrayer * 0.005
    }
}

internal object StandardSpecialObjs : ObjReferences() {
    val dragon_dagger = find("dragon_dagger")
    val dragon_dagger_p = find("dragon_dagger_p")
    val dragon_dagger_p1 = find("dragon_dagger_p+")
    val dragon_dagger_p2 = find("dragon_dagger_p++")
    val dragon_mace = find("dragon_mace")
    val dragon_sword = find("dragon_shortsword")
    val dragon_warhammer = find("dragon_warhammer")
    val dragon_warhammer_or = find("dragon_warhammer_ornament")
    val dragon_scimitar = find("dragon_scimitar")
    val dragon_scimitar_or = find("dragon_scimitar_ornament")
    val abyssal_whip = find("abyssal_whip")
    val abyssal_whip_ice = find("abyssal_whip_ice")
    val abyssal_whip_lava = find("abyssal_whip_lava")
    val abyssal_whip_or = find("league_3_whip")
    val abyssal_dagger = find("abyssal_dagger")
    val abyssal_dagger_p = find("abyssal_dagger_p")
    val abyssal_dagger_p1 = find("abyssal_dagger_p+")
    val abyssal_dagger_p2 = find("abyssal_dagger_p++")
    val abyssal_bludgeon = find("abyssal_bludgeon")

    val dragon_daggers: List<ObjType> = listOf(dragon_dagger, dragon_dagger_p, dragon_dagger_p1, dragon_dagger_p2)
    val dragon_warhammers: List<ObjType> = listOf(dragon_warhammer, dragon_warhammer_or)
    val dragon_scimitars: List<ObjType> = listOf(dragon_scimitar, dragon_scimitar_or)
    val abyssal_whips: List<ObjType> = listOf(abyssal_whip, abyssal_whip_ice, abyssal_whip_lava, abyssal_whip_or)
    val abyssal_daggers: List<ObjType> = listOf(abyssal_dagger, abyssal_dagger_p, abyssal_dagger_p1, abyssal_dagger_p2)
}

internal object StandardSpecialSeqs : SeqReferences() {
    val puncture = find("puncture")
    val shatter = find("shatter")
    val wild_stab = find("human_dragon_sword_spec")
    val smash = find("dragon_warhammer_sa_player")
    val sever = find("sp_attack_dragon_scimitar")
    // The whip attack: slayer_whip_sp_attack (1669) is spotanim 341's own seq, not a player one.
    val energy_drain = find("slayer_abyssal_whip_attack")
    val abyssal_puncture = find("abyssal_dagger_special")
    val penance = find("abyssal_bludgeon_special_attack")
}

internal object StandardSpecialSpots : SpotanimReferences() {
    val puncture = find("sp_attack_puncture_spotanim")
    val shatter = find("sp_attack_shatter_spotanim")
    val wild_stab = find("dragon_sword_spec_spotanim")
    val smash = find("dragon_warhammer_sa_spotanim")
    val sever = find("sp_attack_dragon_scimitar_trail_spotanim")
    val energy_drain = find("sp_attack_abyssal_whip")
    val abyssal_puncture = find("abyssal_dagger_special_spotanim")
    val penance = find("abyssal_miasma_spotanim_bludgeon")
}
