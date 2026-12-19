package org.rsmod.content.other.special.attacks.melee

import java.util.WeakHashMap
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.config.constants
import org.rsmod.api.player.events.interact.HeldEquipEvents
import org.rsmod.api.player.poison.isVenomed
import org.rsmod.api.player.poison.poisonDamage
import org.rsmod.api.player.poison.setPoisonValue
import org.rsmod.api.player.poison.venomDamage
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onEvent
import org.rsmod.api.specials.SpecialAttackManager
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.specials.SpecialAttackRepository
import org.rsmod.api.specials.instant.InstantSpecialAttack
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.weapons.MeleeWeapon
import org.rsmod.api.weapons.WeaponAttackManager
import org.rsmod.api.weapons.WeaponMap
import org.rsmod.api.weapons.WeaponRepository
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Noxious halberd, Virulence (50%; OSRS Wiki "Noxious halberd" and "Special attacks"): an instant
 * special usable only while poisoned or envenomed ("You can only use this special attack whilst you
 * are poisoned." otherwise, no energy spent). It cures the poison or venom with no immunity, and
 * the wielder's next accurate halberd attack deals at least the damage the cured affliction's next
 * hitsplat would have (the Wiki "Venom" page: "a minimum based on the venom hitsplat"): a roll
 * between that and the max hit. The buff is lost on logout (it is not saved) and when the weapon
 * slot changes ([VirulenceScript]).
 *
 * Hook: the buff rides on a [WeaponRepository] override of the halberd's normal attack
 * ([VirulenceWeapon]); without a buff it hands the attack back to the default melee flow.
 *
 * Unsourced: the activation plays `human_halberd_virulence_01` and `vfx_noxious_halberd_spec` (the
 * cache has four `human_halberd_virulence_*` seqs and no record of which plays when); the buffed
 * attack plays the halberd's normal attack anim; a second Virulence replaces an unused buff rather
 * than adding to it; a buff above the max hit deals the buff.
 */
class VirulenceSpecialAttack : SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        registerInstant(NoxiousObjs.noxious_halberd, Virulence)
    }

    private object Virulence : InstantSpecialAttack {
        override suspend fun ProtectedAccess.activate(): Boolean {
            val pending = if (player.isVenomed) player.venomDamage else player.poisonDamage
            if (pending <= 0) {
                mes(NOT_POISONED)
                return false
            }
            anim(NoxiousSeqs.virulence)
            spotanim(NoxiousSpots.virulence, height = 0, slot = constants.spotanim_slot_combat)
            player.setPoisonValue(0)
            buffs[player] = pending
            return true
        }
    }

    companion object {
        const val NOT_POISONED: String =
            "You can only use this special attack whilst you are poisoned."

        /** Each player's unused Virulence: the minimum of their next accurate halberd hit. */
        internal val buffs = WeakHashMap<Player, Int>()

        fun buffOf(player: Player): Int? = buffs[player]

        /**
         * A buffed accurate hit: [buff] plus [roll] (0..max - buff); [buff] alone above the max
         * hit.
         */
        fun virulenceDamage(buff: Int, max: Int, roll: Int): Int =
            buff + roll.coerceIn(0, maxOf(0, max - buff))
    }
}

/**
 * The noxious halberd's normal attack, carrying an unused Virulence buff into its next accurate
 * hit.
 */
class VirulenceWeapon : WeaponMap {
    override fun WeaponRepository.register(manager: WeaponAttackManager) {
        register(NoxiousObjs.noxious_halberd, Halberd(manager))
    }

    private class Halberd(private val manager: WeaponAttackManager) : MeleeWeapon {
        override suspend fun ProtectedAccess.attack(
            target: Npc,
            attack: CombatAttack.Melee,
        ): Boolean = strike(target, attack)

        override suspend fun ProtectedAccess.attack(
            target: Player,
            attack: CombatAttack.Melee,
        ): Boolean = strike(target, attack)

        private fun ProtectedAccess.strike(
            target: PathingEntity,
            attack: CombatAttack.Melee,
        ): Boolean {
            val buff = VirulenceSpecialAttack.buffs[player] ?: return false
            val hit =
                manager.rollMeleeAccuracy(this, target, attack.type, attack.style, attack.type, 1.0)
            val damage =
                if (hit) {
                    VirulenceSpecialAttack.buffs.remove(player)
                    val max =
                        manager.calculateMeleeMaxHit(this, target, attack.type, attack.style, 1.0)
                    VirulenceSpecialAttack.virulenceDamage(
                        buff,
                        max,
                        random.of(0, maxOf(0, max - buff)),
                    )
                } else {
                    0
                }
            manager.playWeaponFx(this, attack)
            val queued = manager.queueMeleeHit(this, target, damage)
            manager.giveCombatXp(this, target, attack, queued.damage)
            manager.continueCombat(this, target)
            return true
        }
    }
}

/** Virulence is lost when the weapon slot changes (OSRS Wiki "Noxious halberd"). */
class VirulenceScript : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<HeldEquipEvents.WearposChange> {
            if (wearpos == Wearpos.RightHand) VirulenceSpecialAttack.buffs.remove(player)
        }
    }
}

internal object NoxiousObjs : ObjReferences() {
    val noxious_halberd = find("noxious_halberd")
}

internal object NoxiousSeqs : SeqReferences() {
    val virulence = find("human_halberd_virulence_01")
}

internal object NoxiousSpots : SpotanimReferences() {
    val virulence = find("vfx_noxious_halberd_spec")
}
