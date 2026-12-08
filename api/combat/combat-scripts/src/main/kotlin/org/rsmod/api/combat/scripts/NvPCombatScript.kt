package org.rsmod.api.combat.scripts

import jakarta.inject.Inject
import org.rsmod.api.area.checker.AreaChecker
import org.rsmod.api.combat.Dragonfire
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.NpcRangedMagicData
import org.rsmod.api.combat.NvPCombat
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.combat.player.aggressiveNpc
import org.rsmod.api.config.refs.categories
import org.rsmod.api.config.refs.params
import org.rsmod.api.npc.access.StandardNpcAccess
import org.rsmod.api.player.isInPvnCombat
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.player.isInPvpCombat
import org.rsmod.api.script.advanced.onDefaultAiApPlayer2
import org.rsmod.api.script.advanced.onDefaultAiOpPlayer2
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.category.isType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

internal class NvPCombatScript
@Inject
constructor(
    private val combat: NvPCombat,
    private val dragonfire: Dragonfire,
    private val areaChecker: AreaChecker,
    private val npcInteractions: NpcInteractions,
) : PluginScript() {
    private val rangedMagic by lazy { NpcRangedMagicData.attacks.associateBy { it.npc } }

    override fun ScriptContext.startup() {
        onDefaultAiOpPlayer2 { attemptCombatOp(it.target) }
        // Ranged/magic attackers fight through ap (see AiPlayerModeProcessor).
        onDefaultAiApPlayer2 { attemptCombatOp(it.target) }
    }

    private fun StandardNpcAccess.attemptCombatOp(target: Player) {
        if (!canAttack(target)) {
            resetMode()
            return
        }
        // Opt-in dragonfire (dragonfire.tsv): some attacks are a breath instead of melee.
        if (dragonfire.shouldBreathe(this, target)) {
            dragonfire.breathe(this, target)
            return
        }
        // Hybrid attackers (melee + ranged/magic) pick their style per attack. This op runs every
        // tick: a stateful chooser (Zulrah's rotation) is asked only when the npc can swing, or it
        // would spend a step each tick of the attack delay (ZulrahFightTest, 12-08).
        if (NpcAttackChoosers.onlyWhenReady(npc) && actionDelay > mapClock) return
        when (val choice = NpcAttackChoosers.choose(npc, target)) {
            null -> Unit
            NpcAttackChoice.Melee -> {
                // Out of reach: wait (the chooser walks the npc in through its apRange).
                if (!NpcAttackChoosers.meleeReach(npc, target)) return
                combat.attack(this, target, CombatAttack.NpcMelee(npc.resolveMeleeAttackType()))
                return
            }
            is NpcAttackChoice.Ranged -> {
                val name = npc.type.internalName.orEmpty()
                combat.attack(
                    this,
                    target,
                    NpcRangedMagicData.Attack(
                        name,
                        NpcRangedMagicData.Style.Ranged,
                        choice.maxHit,
                        choice.speed,
                        anim = choice.anim,
                        impact = choice.impact,
                        projectile = choice.projectile,
                        travel = choice.travel,
                    ),
                )
                return
            }
            is NpcAttackChoice.Special -> {
                combat.special(this, target, choice)
                return
            }
            is NpcAttackChoice.Magic -> {
                val name = npc.type.internalName.orEmpty()
                combat.attack(
                    this,
                    target,
                    NpcRangedMagicData.Attack(
                        name,
                        NpcRangedMagicData.Style.Magic,
                        choice.maxHit,
                        choice.speed,
                        anim = choice.anim,
                        impact = choice.impact,
                        travel = choice.travel,
                    ),
                )
                return
            }
        }
        // The npc the target sees (multinpc child) first, then the spawned type.
        val seen = npcInteractions.multiNpc(npc.visType, target.vars)
        val rangedMagic =
            seen?.internalName?.let(rangedMagic::get)
                ?: npc.visType.internalName?.let(rangedMagic::get)
        if (rangedMagic != null) {
            combat.attack(this, target, rangedMagic)
            return
        }
        val attackType = npc.resolveMeleeAttackType()
        val attack = CombatAttack.NpcMelee(attackType)
        combat.attack(this, target, attack)
    }

    private fun StandardNpcAccess.canAttack(target: Player): Boolean {
        val singleCombat = !mapMultiway(areaChecker)
        if (singleCombat) {
            if (target.isInPvpCombat()) {
                return false
            }

            if (target.isInPvnCombat()) {
                if (target.aggressiveNpc != null && target.aggressiveNpc != npc.uid) {
                    return false
                }
            }
        }
        return true
    }

    private fun Npc.resolveMeleeAttackType(): MeleeAttackType {
        val category = visType.paramOrNull(params.npc_attack_type)
        return when {
            category.isType(categories.attacktype_stab) -> MeleeAttackType.Stab
            category.isType(categories.attacktype_slash) -> MeleeAttackType.Slash
            else -> MeleeAttackType.Crush
        }
    }
}
