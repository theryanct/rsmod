package org.rsmod.content.skills.magic.spell.attacks.standard

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.manager.MagicRuneManager.Companion.isFailure
import org.rsmod.api.config.npc.NpcAttributeTable
import org.rsmod.api.config.refs.categories
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.synths
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.spells.attack.SpellAttack
import org.rsmod.api.spells.attack.SpellAttackManager
import org.rsmod.api.spells.attack.SpellAttackMap
import org.rsmod.api.spells.attack.SpellAttackRepository
import org.rsmod.api.spells.events.SpellHitEvent
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjTypeList

/**
 * Crumble Undead (standard spellbook, magic level 39, 24.5 xp): a single-target strike with a fixed
 * max hit of 15 that can only be cast on the undead (Wiki "Crumble Undead"; an npc counts as
 * undead per the cache's undead param or the Wiki attribute table, see NpcAttributeTable).
 *
 * Authored (not Wiki): the refusal text "This spell only works on the undead." is the vanilla
 * wording, not read from a Wiki page. The refusal is checked before any runes are used, like the
 * curse spells' "already weakened" check.
 *
 * Every landed hit publishes [SpellHitEvent] (Vorkath's zombified spawn dies to it).
 */
class CrumbleUndeadSpell
@Inject
constructor(private val objTypes: ObjTypeList, private val eventBus: EventBus) : SpellAttackMap {
    override fun SpellAttackRepository.register(manager: SpellAttackManager) {
        register(
            spell = objs.spell_crumble_undead,
            attack = CrumbleUndeadAttack(manager, objTypes, eventBus),
        )
    }

    private class CrumbleUndeadAttack(
        private val manager: SpellAttackManager,
        private val objTypes: ObjTypeList,
        private val eventBus: EventBus,
    ) : SpellAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Spell) {
            val type = target.visType
            val undead =
                (type.paramOrNull(params.undead) ?: 0) != 0 ||
                    NpcAttributeTable.has(type.internalName, NpcAttributeTable.UNDEAD)
            if (!undead) {
                onlyUndead()
                return
            }
            cast(target, attack)
        }

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Spell) {
            onlyUndead()
        }

        private fun ProtectedAccess.onlyUndead() {
            mes("This spell only works on the undead.")
            manager.stopCombat(this)
        }

        private fun ProtectedAccess.cast(target: Npc, attack: CombatAttack.Spell) {
            val castResult = manager.attemptCast(this, attack)
            if (castResult.isFailure()) {
                return
            }
            val weapon = objTypes.getOrNull(attack.weapon)
            val staff = weapon != null && weapon.isCategoryType(categories.staff)
            anim(if (staff) CrumbleSeqs.cast_staff else CrumbleSeqs.cast)
            spotanim(CrumbleSpots.casting, height = 92)

            val proj = manager.spawnProjectile(this, target, CrumbleSpots.travel, projanims.crumble_undead)
            val (serverDelay, clientDelay) = proj.durations
            val spell = attack.spell.obj

            if (manager.rollSplash(this, target, attack, castResult)) {
                manager.playSplashFx(
                    this,
                    target,
                    clientDelay,
                    synths.crumble_cast_and_fire,
                    soundRadius = 8,
                )
                manager.queueSplashHit(this, target, spell, clientDelay, serverDelay)
                manager.continueCombatIfAutocast(this, target)
                return
            }

            val damage = manager.rollMaxHit(this, target, attack, castResult, MAX_HIT)
            manager.playHitFx(
                source = this,
                target = target,
                clientDelay = clientDelay,
                castSound = synths.crumble_cast_and_fire,
                soundRadius = 8,
                hitSpot = CrumbleSpots.impact,
                hitSpotHeight = 124,
                hitSound = synths.crumble_hit,
            )
            // Published before the hit is queued: a target's hit modifier (Vorkath's spawn dies to the first landed
            // cast) runs as the hit is queued, so it must already know the cast landed.
            eventBus.publish(SpellHitEvent(player, target, spell))
            val hit = manager.queueMagicHit(this, target, spell, damage, clientDelay, serverDelay)
            manager.giveCombatXp(this, target, attack, hit.damage)
            manager.continueCombatIfAutocast(this, target)
        }
    }

    private companion object {
        /** Wiki Crumble Undead: max hit 15. */
        const val MAX_HIT = 15
    }
}

internal object CrumbleSeqs : SeqReferences() {
    val cast = find("human_castcrumbleundead")
    val cast_staff = find("human_castcrumbleundead_staff")
}

internal object CrumbleSpots : SpotanimReferences() {
    val casting = find("crumbleundead_casting")
    val travel = find("crumbleundead_travel")
    val impact = find("crumbleundead_impact")
}
