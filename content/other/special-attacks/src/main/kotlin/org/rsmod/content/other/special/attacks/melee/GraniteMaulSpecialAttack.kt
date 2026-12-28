package org.rsmod.content.other.special.attacks.melee

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.CombatStance
import org.rsmod.api.combat.commons.styles.MeleeAttackStyle
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.varps
import org.rsmod.api.npc.isValidTarget
import org.rsmod.api.npc.owner.NpcOwners
import org.rsmod.api.player.events.interact.NpcDefaultEvents
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.isValidTarget
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.righthand
import org.rsmod.api.route.BoundValidator
import org.rsmod.api.specials.SpecialAttackManager
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.specials.SpecialAttackRepository
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionNpcOp
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.interact.InteractionPlayerOp

/**
 * Granite maul, Quick Smash (OSRS Wiki "Granite maul"; energy from the cache: 60%, 50% with the
 * ornate handle). An instant special: pressing the special bar attacks the target straight away
 * with a normal accuracy and damage roll, even while the attack delay is still running, and leaves
 * the delay as it was ("does not give the player any attack cooldown").
 *
 * The target is the npc or player the wielder is attacking (the attack op interaction), and it must
 * be within melee reach. With no such target the button does nothing and spends no energy.
 *
 * On an npc it passes a normal attack's checks first (the bulwark's 8-tick delay, single-way combat, Slayer level;
 * SpecialAttackManager.canAttackNpc). Its op 2 must be an Attack that goes to normal combat: not an npc whose op 2 is
 * something else (a banker's, Kendal's, the Watchtower shamans'), nor one whose Attack a script of its own handles.
 * Not here: the PvP side (rsmod-backlog#1139).
 *
 * Not modelled (Wiki): the 5-tick homing after attacking with any weapon, preparing two specials by
 * selecting and deselecting the bar, and arming the bar before combat (the "wasteful" warning).
 *
 * Seqs: the player plays slayer_granite_maul_special_attack and the spotanim sp_attack_maul_spotanim;
 * slayer_maul_sp_attack is that spotanim's own seq (the same naming as the abyssal whip's pair).
 */
class GraniteMaulSpecialAttack
@Inject
constructor(
    private val types: AttackTypes,
    private val styles: AttackStyles,
    private val bounds: BoundValidator,
    private val interactions: NpcInteractions,
) : SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        for (obj in GraniteMaulObjs.mauls) registerInstant(obj) { quickSmash(manager) }
    }

    private fun ProtectedAccess.quickSmash(manager: SpecialAttackManager): Boolean {
        val target = attackTarget(player) ?: return false
        if (!bounds.touches(player.avatar, target.avatar)) return false
        // A normal attack's checks first (rsmod-backlog#1139): single-way combat, Slayer level. No energy spent.
        if (target is Npc && !attacksByDefault(target)) return false
        if (target is Npc && !manager.canAttackNpc(this, target)) return false
        val attack =
            CombatAttack.Melee(
                weapon = player.righthand,
                type = MeleeAttackType.from(types.get(player)),
                style = MeleeAttackStyle.from(styles.get(player)),
                stance = CombatStance[player.vars[varps.com_mode]] ?: CombatStance.Stance1,
            )
        anim(GraniteMaulSeqs.quick_smash)
        spotanim(GraniteMaulSpots.quick_smash, height = 100, slot = constants.spotanim_slot_combat)
        val damage = manager.rollMeleeDamage(this, target, attack, accuracyMultiplier = 1.0, maxHitMultiplier = 1.0)
        val hit = manager.queueMeleeHit(this, target, damage)
        manager.giveCombatXp(this, target, attack, hit.damage)
        return true
    }

    /**
     * [npc]'s op 2, as this player sees it (multinpc child included), reads Attack and goes to the normal combat
     * handler: no handler or interceptor of its own takes it.
     */
    private fun ProtectedAccess.attacksByDefault(npc: Npc): Boolean {
        val seen = npcVisType(npc)
        if (!seen.op.getOrNull(InteractionOp.Op2.slot - 1).equals("Attack", ignoreCase = true)) return false
        if (OpInterceptors.npc(player, npc, InteractionOp.Op2) != null) return false
        return interactions.opTrigger(player, npc, InteractionOp.Op2) is NpcDefaultEvents.Op2
    }

    companion object {
        /** The valid npc or player the wielder's attack op interaction targets, if any. */
        fun attackTarget(player: Player): PathingEntity? =
            when (val interaction = player.interaction) {
                is InteractionNpcOp ->
                    interaction.target.takeIf {
                        // The op is set before the attack's canAttack: someone else's claimed npc
                        // (NpcOwners) is not a target for the instant spec.
                        interaction.op == InteractionOp.Op2 &&
                            it.isValidTarget() &&
                            NpcOwners.mayAttack(it, player)
                    }
                is InteractionPlayerOp ->
                    interaction.target.takeIf { interaction.op == InteractionOp.Op2 && it.isValidTarget() }
                else -> null
            }
    }
}

internal object GraniteMaulObjs : ObjReferences() {
    val granite_maul = find("granite_maul")
    val granite_maul_ornate = find("granite_maul_plus")
    val granite_maul_or = find("granite_maul_pretty")
    val granite_maul_or_ornate = find("granite_maul_pretty_plus")

    val mauls = listOf(granite_maul, granite_maul_ornate, granite_maul_or, granite_maul_or_ornate)
}

internal object GraniteMaulSeqs : SeqReferences() {
    val quick_smash = find("slayer_granite_maul_special_attack")
}

internal object GraniteMaulSpots : SpotanimReferences() {
    val quick_smash = find("sp_attack_maul_spotanim")
}
