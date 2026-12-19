package org.rsmod.content.skills.magic.spell.attacks.ancient

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.manager.MagicRuneManager.Companion.isFailure
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.synths
import org.rsmod.api.npc.freeze.freeze
import org.rsmod.api.player.freeze.freeze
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
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.spot.SpotanimType
import org.rsmod.game.type.synth.SynthType

/**
 * Ancient Magicks ice spells (Wiki "Ice Rush/Burst/Blitz/Barrage"): fixed max hits 16/22/26/30 and
 * a freeze of 8/16/24/32 ticks on the target (each spell's page and the Freeze page: "8, increasing
 * by 8 for every tier"), on players and npcs (npcs by their Wiki freeze resistance, see api/npc
 * freeze). Gaps: the Ancient sceptre's longer freezes (17/26/35 ticks); the 3x3 splash of
 * Burst/Barrage in multicombat.
 *
 * Every landed hit publishes [SpellHitEvent] (Castle Wars reads it for Ardougne Elite's barrage).
 */
class IceSpells @Inject constructor(private val eventBus: EventBus) : SpellAttackMap {
    override fun SpellAttackRepository.register(manager: SpellAttackManager) {
        register(
            objs.spell_ice_rush,
            IceSpellAttack(
                manager = manager,
                eventBus = eventBus,
                anim = IceSeqs.cast_low,
                travel = IceSpots.ice_rush_travel,
                impact = IceSpots.ice_rush_impact,
                hitSound = synths.ice_rush_impact,
                maxHit = 16,
                freezeTicks = 8,
            ),
        )
        register(
            objs.spell_ice_burst,
            IceSpellAttack(
                manager = manager,
                eventBus = eventBus,
                anim = IceSeqs.cast_low,
                travel = IceSpots.ice_burst_travel,
                impact = IceSpots.ice_burst_impact,
                hitSound = synths.ice_burst_impact,
                maxHit = 22,
                freezeTicks = 16,
            ),
        )
        register(
            objs.spell_ice_blitz,
            IceSpellAttack(
                manager = manager,
                eventBus = eventBus,
                anim = IceSeqs.cast_high,
                travel = IceSpots.ice_blitz_travel,
                impact = IceSpots.ice_blitz_impact,
                hitSound = synths.ice_blitz_impact,
                maxHit = 26,
                freezeTicks = 24,
            ),
        )
        register(
            objs.spell_ice_barrage,
            IceSpellAttack(
                manager = manager,
                eventBus = eventBus,
                anim = IceSeqs.cast_high,
                travel = IceSpots.ice_barrage_travel,
                impact = IceSpots.ice_barrage_impact,
                hitSound = synths.ice_barrage_impact,
                maxHit = 30,
                freezeTicks = 32,
            ),
        )
    }

    private class IceSpellAttack(
        private val manager: SpellAttackManager,
        private val eventBus: EventBus,
        private val anim: SeqType,
        private val travel: SpotanimType,
        private val impact: SpotanimType,
        private val hitSound: SynthType,
        private val maxHit: Int,
        private val freezeTicks: Int,
    ) : SpellAttack {
        override suspend fun ProtectedAccess.attack(target: Npc, attack: CombatAttack.Spell) {
            cast(target, attack)
        }

        override suspend fun ProtectedAccess.attack(target: Player, attack: CombatAttack.Spell) {
            cast(target, attack)
        }

        private fun ProtectedAccess.cast(target: PathingEntity, attack: CombatAttack.Spell) {
            val castResult = manager.attemptCast(this, attack)
            if (castResult.isFailure()) {
                return
            }
            anim(anim)

            val proj = manager.spawnProjectile(this, target, travel, projanims.magic_spell)
            val (serverDelay, clientDelay) = proj.durations
            val spell: ObjType = attack.spell.obj

            val splash = manager.rollSplash(this, target, attack, castResult)
            if (splash) {
                manager.playSplashFx(this, target, clientDelay, synths.ice_cast, soundRadius = 8)
                manager.queueSplashHit(this, target, spell, clientDelay, serverDelay)
                manager.continueCombatIfAutocast(this, target)
                return
            }

            val damage = manager.rollMaxHit(this, target, attack, castResult, maxHit)
            manager.playHitFx(
                source = this,
                target = target,
                clientDelay = clientDelay,
                castSound = synths.ice_cast,
                soundRadius = 8,
                hitSpot = impact,
                hitSpotHeight = 0,
                hitSound = hitSound,
            )
            val hit = manager.queueMagicHit(this, target, spell, damage, clientDelay, serverDelay)
            manager.giveCombatXp(this, target, attack, hit.damage)
            when (target) {
                is Player -> target.freeze(freezeTicks, source = player)
                is Npc -> target.freeze(freezeTicks)
            }
            eventBus.publish(SpellHitEvent(player, target, spell))
            manager.continueCombatIfAutocast(this, target)
        }
    }
}

internal object IceSeqs : SeqReferences() {
    /** Rush and Burst. */
    val cast_low = find("zaros_casting")
    /** Blitz and Barrage. */
    val cast_high = find("zaros_vertical_casting")
}

internal object IceSpots : SpotanimReferences() {
    val ice_rush_travel = find("ice_rush_travel")
    val ice_rush_impact = find("ice_rush_impact")
    val ice_burst_travel = find("ice_burst_travel")
    val ice_burst_impact = find("ice_burst_impact")
    val ice_blitz_travel = find("ice_blitz_travel")
    val ice_blitz_impact = find("ice_blitz_impact")
    val ice_barrage_travel = find("ice_barrage_travel")
    val ice_barrage_impact = find("ice_barrage_impact")
}
