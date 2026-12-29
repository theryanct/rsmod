package org.rsmod.api.combat.manager

import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.queues
import org.rsmod.api.config.refs.varns
import org.rsmod.api.config.refs.varps
import org.rsmod.api.npc.isValidTarget
import org.rsmod.api.npc.owner.NpcOwners
import org.rsmod.api.npc.vars.intVarn
import org.rsmod.api.npc.vars.typePlayerUidVarn
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.slayerLvl
import org.rsmod.api.player.vars.typeNpcUidVarp
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NpcUid
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.interact.InteractionOp

private var ProtectedAccess.aggressiveNpc: NpcUid? by typeNpcUidVarp(varps.aggressive_npc)
private var Npc.lastCombat: Int by intVarn(varns.lastcombat)
private var Npc.aggressivePlayer: PlayerUid? by typePlayerUidVarn(varns.aggressive_player)

/**
 * The checks a player's attack on an npc must pass, in one place (rsmod-backlog#1139): PvNCombatScript and
 * PvNCombat run them for every normal attack, and an instant special that hits outside that path (the granite
 * maul's Quick Smash) runs the same ones through SpecialAttackManager.canAttackNpc, so they can't drift apart.
 */
public object PvNAttackRules {
    /**
     * Wiki "Dinh's bulwark": "Changing attack style from 'Block' attack style to the 'Pummel' attack style, will cause
     * a 8-tick (4.8 seconds) delay when trying to attack. This delay persists even when switching to another weapon."
     * The combat tab queues it (dinhs_combat_delay); no attack is made while it is queued. No message.
     */
    public fun ProtectedAccess.bulwarkDelayAllows(): Boolean = queues.dinhs_combat_delay !in player.queueList

    /**
     * Single-way combat: the player or [npc] already fighting someone else. Messages as the game gives them.
     * True in a multiway area.
     */
    public fun ProtectedAccess.singleCombatAllows(npc: Npc): Boolean {
        // TODO(combat): Add singles plus support.
        if (mapMultiway()) {
            return true
        }
        if (isInPvpCombat()) {
            spam("I'm already under attack.")
            return false
        }
        if (isInPvnCombat()) {
            val fighting = aggressiveNpc
            if (fighting != null && fighting != npc.uid) {
                spam("I'm already under attack.")
                return false
            }
        }
        // TODO(combat): Support for npcs that only target a single player, such as barrows.
        if (npc.lastCombat + constants.combat_activecombat_delay > mapClock) {
            val other = npc.aggressivePlayer
            if (other != null && other != player.uid) {
                mes("Someone else is fighting that.")
                return false
            }
        }
        return true
    }

    /**
     * [npc] can be attacked at all by this player: a valid target, not another player's (NpcOwners), an Attack op,
     * and its Slayer level.
     */
    public fun ProtectedAccess.npcAllows(npc: Npc): Boolean {
        if (!npc.isValidTarget()) {
            return false
        }

        // A player-made foe only its maker may fight (opt-in: NpcOwners, e.g. the Warriors' Guild armour).
        val refusal = NpcOwners.refusalFor(npc, player)
        if (refusal != null) {
            mes(refusal)
            return false
        }

        // The type THIS player sees: a multinpc base (Elvarg on varp dragonquest) has no ops of its
        // own; its child does (Ryan: "You can't attack this npc." at Elvarg).
        val seen = npcVisType(npc)
        // A few npcs have their Attack on another op (the chompy and Jubbly birds: op 5).
        val hasAttackOp =
            seen.hasOp(InteractionOp.Op2) || seen.op.any { it.equals("Attack", ignoreCase = true) }
        if (!hasAttackOp) {
            mes("You can't attack this npc.")
            return false
        }

        // Slayer monsters can't be wounded below their Slayer level (OSRS Wiki slayer_level); the
        // child this player sees may carry it where the multinpc base doesn't (or vice versa).
        val slayerReq =
            maxOf(
                npc.visType.param(params.slayer_levelrequire),
                seen.param(params.slayer_levelrequire),
            )
        if (slayerReq > 1 && player.slayerLvl < slayerReq) {
            mes("You need a higher Slayer level to know how to wound this monster.")
            return false
        }

        return true
    }
}
