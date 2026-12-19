package org.rsmod.content.other.special.attacks.melee

import jakarta.inject.Inject
import java.util.WeakHashMap
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.npc.hit.modifier.StandardNpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.stat.statHeal
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onPlayerSoftQueueWithArgs
import org.rsmod.api.specials.SpecialAttackManager
import org.rsmod.api.specials.SpecialAttackMap
import org.rsmod.api.specials.SpecialAttackRepository
import org.rsmod.api.specials.combat.MeleeSpecialAttack
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ancient godsword, Blood Sacrifice (50%; OSRS Wiki "Ancient godsword", Special attack): double
 * accuracy against Slash and a 10% higher max hit (the godsword 1.1x, rounded down). A successful
 * hit marks the target: it has eight ticks to move at least five tiles away from the attacker, or
 * it takes 25 typeless damage and the attacker heals 15% of the target's max Hitpoints, capped at
 * 25 against npcs and 15 against players, and never more than the sacrifice dealt. Marks stack (two
 * sacrifices on one target deal 50). The item page is used over the "Special attacks" table, whose
 * tooltip says "healed for the damage dealt".
 *
 * Unsourced: the eight ticks count from the special's tick and the distance is read then (the 25
 * lands a tick later, the heal with it); "five tiles" is the size-aware distance from the attacker
 * to the target's nearest tile, on the same level; a target that died, despawned or logged out in
 * between is spared, as is every mark of an attacker who logged out; an attacker who died gets no
 * heal; an accurate roll of 0 still marks (the item page says "successfully hit and deal damage").
 * 15% rounds down (the Wiki implies it: "up to 14" against a 99-Hitpoints player, 167+ Hitpoints
 * for the full 25). No seq or spotanim for the sacrifice itself is identified in the cache.
 */
class BloodSacrificeSpecialAttack : SpecialAttackMap {
    override fun SpecialAttackRepository.register(manager: SpecialAttackManager) {
        registerMelee(AncientGodswordObjs.ancient_godsword, BloodSacrifice(manager))
    }

    private class BloodSacrifice(private val manager: SpecialAttackManager) : MeleeSpecialAttack {
        override suspend fun ProtectedAccess.attack(
            target: Npc,
            attack: CombatAttack.Melee,
        ): Boolean {
            special(target, attack)
            return true
        }

        override suspend fun ProtectedAccess.attack(
            target: Player,
            attack: CombatAttack.Melee,
        ): Boolean {
            special(target, attack)
            return true
        }

        private fun ProtectedAccess.special(target: PathingEntity, attack: CombatAttack.Melee) {
            anim(AncientGodswordSeqs.special)
            spotanim(
                AncientGodswordSpots.special,
                height = 0,
                slot = constants.spotanim_slot_combat,
            )
            val hit =
                manager.rollMeleeAccuracy(
                    this,
                    target,
                    attack.type,
                    attack.style,
                    MeleeAttackType.Slash,
                    GodswordSpecialAttacks.ACCURACY,
                )
            val base = manager.calculateMeleeMaxHit(this, target, attack.type, attack.style, 1.0)
            val max = GodswordSpecialAttacks.godswordMaxHit(base, 1.0)
            val damage = if (hit) random.of(0, max) else 0
            val queued = manager.queueMeleeHit(this, target, damage)
            manager.giveCombatXp(this, target, attack, queued.damage)
            if (hit) mark(player, target)
            manager.continueCombat(this, target)
        }
    }

    /** The attacker's soft-queue stages: a pending mark, then (player targets) the heal. */
    sealed interface Stage

    /** A pending sacrifice on [target], resolved from the attacker's soft queue. */
    class BloodMark(val target: PathingEntity) : Stage

    /** The heal for a sacrifice on a player that can deal at most [dealt], on the tick it lands. */
    class PlayerHeal(val target: Player, val dealt: Int) : Stage

    companion object {
        /** Marks [target] for [attacker]'s sacrifice, resolving in [MARK_TICKS]. */
        fun mark(attacker: Player, target: PathingEntity) {
            attacker.softQueue(AncientGodswordQueues.blood_sacrifice, MARK_TICKS, BloodMark(target))
        }

        const val MARK_TICKS: Int = 8
        const val ESCAPE_TILES: Int = 5
        const val SACRIFICE_DAMAGE: Int = 25
        const val HEAL_PERCENT: Int = 15
        const val NPC_HEAL_CAP: Int = 25
        const val PLAYER_HEAL_CAP: Int = 15

        /** The heal for a sacrifice that dealt [dealt] to a target of [maxHitpoints]. */
        fun bloodSacrificeHeal(dealt: Int, maxHitpoints: Int, player: Boolean): Int =
            minOf(
                dealt,
                maxHitpoints * HEAL_PERCENT / 100,
                if (player) PLAYER_HEAL_CAP else NPC_HEAL_CAP,
            )
    }
}

/**
 * Resolves Blood Sacrifice marks eight ticks after the special, and heals the attacker for what the
 * sacrifice really dealt on the tick it lands: an npc's from its impact (after flat armour,
 * NpcHitEvents.Modify and its remaining Hitpoints), a player's from the queued hit (after its
 * modifiers) capped by the target's Hitpoints when it was queued: a player hit queues uncapped and
 * only meets the Hitpoints cap when it lands, and player hits publish no impact event.
 */
class BloodSacrificeScript @Inject constructor(private val npcHitModifier: StandardNpcHitModifier) :
    PluginScript() {
    /** Npc sacrifices queued and not yet landed: the attacker to heal and the hit as queued. */
    private val pending = WeakHashMap<Npc, MutableList<Pair<Player, Hit>>>()

    override fun ScriptContext.startup() {
        onPlayerSoftQueueWithArgs<BloodSacrificeSpecialAttack.Stage>(
            AncientGodswordQueues.blood_sacrifice
        ) {
            when (val stage = args) {
                is BloodSacrificeSpecialAttack.BloodMark -> resolve(player, stage.target)
                is BloodSacrificeSpecialAttack.PlayerHeal -> {
                    val max = stage.target.statBase(stats.hitpoints)
                    heal(
                        player,
                        BloodSacrificeSpecialAttack.bloodSacrificeHeal(stage.dealt, max, true),
                    )
                }
            }
        }
        onEvent<NpcHitEvents.AnyImpact> { landed(npc, hit) }
    }

    private fun resolve(attacker: Player, target: PathingEntity) {
        if (!target.isSlotAssigned) return
        if (target.coords.level != attacker.coords.level) return
        // Size-aware: tiles between the attacker and the nearest edge of the target.
        if (attacker.distanceTo(target) >= BloodSacrificeSpecialAttack.ESCAPE_TILES) return
        val damage = BloodSacrificeSpecialAttack.SACRIFICE_DAMAGE
        when (target) {
            is Npc -> {
                if (target.hitpoints <= 0) return
                val hit = target.queueHit(attacker, 1, HitType.Typeless, damage, npcHitModifier)
                pending.getOrPut(target) { mutableListOf() } += attacker to hit
            }
            is Player -> {
                if (target.hitpoints <= 0) return
                val before = target.hitpoints
                val hit = target.queueHit(attacker, 1, HitType.Typeless, damage)
                val dealt = minOf(hit.damage, before)
                attacker.softQueue(
                    AncientGodswordQueues.blood_sacrifice,
                    1,
                    BloodSacrificeSpecialAttack.PlayerHeal(target, dealt),
                )
            }
        }
    }

    private fun landed(npc: Npc, impact: Hit) {
        val list = pending[npc] ?: return
        // The processor may copy the hit with a lower damage (the npc's remaining Hitpoints).
        val index =
            list.indexOfFirst { (_, queued) -> impact.copy(hitmark = queued.hitmark) == queued }
        if (index < 0) return
        val (attacker, _) = list.removeAt(index)
        if (list.isEmpty()) pending.remove(npc)
        val heal =
            BloodSacrificeSpecialAttack.bloodSacrificeHeal(
                impact.damage,
                npc.baseHitpointsLvl,
                false,
            )
        heal(attacker, heal)
    }

    /** No heal for an attacker who logged out or died in between. */
    private fun heal(attacker: Player, amount: Int) {
        if (amount <= 0 || !attacker.isSlotAssigned || attacker.hitpoints <= 0) return
        attacker.statHeal(stats.hitpoints, amount, 0)
    }
}

internal object AncientGodswordObjs : ObjReferences() {
    val ancient_godsword = find("ancient_godsword")
}

internal object AncientGodswordSeqs : SeqReferences() {
    val special = find("ngs_special_player")
}

internal object AncientGodswordSpots : SpotanimReferences() {
    val special = find("ngs_special_spotanim")
}

internal object AncientGodswordQueues : QueueReferences() {
    /** Custom queue (65800, world range): a Blood Sacrifice mark resolving on the attacker. */
    val blood_sacrifice = find("ags_blood_sacrifice")
}
