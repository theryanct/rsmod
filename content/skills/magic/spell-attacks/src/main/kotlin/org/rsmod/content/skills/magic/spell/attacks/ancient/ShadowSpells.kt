package org.rsmod.content.skills.magic.spell.attacks.ancient

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.combat.manager.MagicRuneManager.Companion.isFailure
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.synths
import org.rsmod.api.npc.isValidTarget
import org.rsmod.api.npc.owner.NpcOwners
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.slayerLvl
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.spells.attack.SpellAttack
import org.rsmod.api.spells.attack.SpellAttackManager
import org.rsmod.api.spells.attack.SpellAttackMap
import org.rsmod.api.spells.attack.SpellAttackRepository
import org.rsmod.api.spells.events.SpellHitEvent
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.spot.SpotanimType
import org.rsmod.game.type.synth.SynthType
import org.rsmod.map.zone.ZoneKey

/**
 * Ancient Magicks shadow spells (Wiki "Shadow Rush/Burst/Blitz/Barrage"): fixed max hits 14/18/24/28; each hit that
 * lands lowers the target's Attack by 10% (Rush, Burst) or 15% (Blitz, Barrage) of its base level, only while it is not
 * lowered already ("does not stack"). Burst and Barrage, in a multi-combat area, also hit every other attackable npc in
 * the 3x3 centred on the target's south-west tile, up to nine targets in all, each rolled on its own; they have no projectile. Runes,
 * levels and the spellbook come from the cache's spell data, as every combat spell's.
 *
 * Not built: the area hit on players (PvP); the Abyssal Sire's disorientation by Barrage.
 */
class ShadowSpells @Inject constructor(private val eventBus: EventBus, private val npcRepo: NpcRepository) :
    SpellAttackMap {
    override fun SpellAttackRepository.register(manager: SpellAttackManager) {
        register(
            objs.spell_shadow_rush,
            attack(manager, IceSeqs.cast_low, ShadowSpots.rush_travel, ShadowSpots.rush_impact, synths.shadow_rush_impact, maxHit = 14, drainPercent = 10, area = false),
        )
        register(
            objs.spell_shadow_burst,
            attack(manager, IceSeqs.cast_low, null, ShadowSpots.burst_impact, synths.shadow_burst_impact, maxHit = 18, drainPercent = 10, area = true),
        )
        register(
            objs.spell_shadow_blitz,
            attack(manager, IceSeqs.cast_high, ShadowSpots.blitz_travel, ShadowSpots.blitz_impact, synths.shadow_blitz_impact, maxHit = 24, drainPercent = 15, area = false),
        )
        register(
            objs.spell_shadow_barrage,
            attack(manager, IceSeqs.cast_high, null, ShadowSpots.barrage_impact, synths.shadow_barrage_impact, maxHit = 28, drainPercent = 15, area = true),
        )
    }

    private fun attack(
        manager: SpellAttackManager,
        anim: SeqType,
        travel: SpotanimType?,
        impact: SpotanimType,
        hitSound: SynthType,
        maxHit: Int,
        drainPercent: Int,
        area: Boolean,
    ): SpellAttack = ShadowSpellAttack(manager, eventBus, npcRepo, anim, travel, impact, hitSound, maxHit, drainPercent, area)

    private class ShadowSpellAttack(
        private val manager: SpellAttackManager,
        private val eventBus: EventBus,
        private val npcRepo: NpcRepository,
        private val anim: SeqType,
        private val travel: SpotanimType?,
        private val impact: SpotanimType,
        private val hitSound: SynthType,
        private val maxHit: Int,
        private val drainPercent: Int,
        private val area: Boolean,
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
            val spell: ObjType = attack.spell.obj
            // Multi-combat is read where the caster stands, as our other combat reads it. This is our choice: the
            // Wiki's trivia names the targets' zone instead.
            val targets = listOf(target) + if (area && target is Npc && mapMultiway()) others(target) else emptyList()
            for (each in targets) strike(each, attack, castResult, spell)
            manager.continueCombatIfAutocast(this, target)
        }

        private fun ProtectedAccess.strike(
            target: PathingEntity,
            attack: CombatAttack.Spell,
            castResult: MagicRuneManager.CastResult,
            spell: ObjType,
        ) {
            // Rush and Blitz fly; Burst and Barrage land on the target with no projectile, after the same delay.
            val (serverDelay, clientDelay) =
                if (travel != null) manager.spawnProjectile(this, target, travel, projanims.magic_spell).durations.let { it.serverDelay to it.clientDelay }
                else noProjectile(target)
            if (manager.rollSplash(this, target, attack, castResult)) {
                manager.playSplashFx(this, target, clientDelay, synths.shadow_cast, soundRadius = 8)
                manager.queueSplashHit(this, target, spell, clientDelay, serverDelay)
                return
            }
            val damage = manager.rollMaxHit(this, target, attack, castResult, maxHit)
            manager.playHitFx(
                source = this,
                target = target,
                clientDelay = clientDelay,
                castSound = synths.shadow_cast,
                soundRadius = 8,
                hitSpot = impact,
                hitSpotHeight = 0,
                hitSound = hitSound,
            )
            val hit = manager.queueMagicHit(this, target, spell, damage, clientDelay, serverDelay)
            manager.giveCombatXp(this, target, attack, hit.damage)
            drain(target)
            eventBus.publish(SpellHitEvent(player, target, spell))
        }

        /** Attack down by [drainPercent]% of its base, unless it is lowered already. */
        private fun drain(target: PathingEntity) {
            when (target) {
                is Npc ->
                    if (target.attackLvl >= target.baseAttackLvl) {
                        target.attackLvl = (target.attackLvl - target.baseAttackLvl * drainPercent / 100).coerceAtLeast(0)
                    }
                is Player ->
                    if (target.stat(stats.attack) >= target.statBase(stats.attack)) target.statSub(stats.attack, 0, drainPercent)
            }
        }

        /** The magic hit delay with no projectile (Wiki "Hit delay": 1 + (1 + distance) / 3 ticks). */
        private fun ProtectedAccess.noProjectile(target: PathingEntity): Pair<Int, Int> {
            val distance = player.coords.chebyshevDistance(target.coords)
            val server = 1 + (1 + distance) / 3
            return server to (server - 1) * 30
        }

        /** The other attackable npcs in the 3x3 centred on [target]'s south-west tile, up to eight. */
        private fun ProtectedAccess.others(target: Npc): List<Npc> =
            npcRepo
                .findAll(ZoneKey.from(target.coords), zoneRadius = 1)
                .filter { it !== target && it.coords.level == target.coords.level }
                .filter { touches(target, it) }
                .filter { attackable(it) }
                .take(AREA_TARGETS - 1)
                .toList()

        /**
         * [other]'s footprint overlaps the 3x3 centred on [target]'s south-west tile (Wiki Ancient Magicks and
         * "Multicombat area": the 3x3 is the target's tile and the eight round it, whatever the target's size).
         */
        private fun touches(target: Npc, other: Npc): Boolean {
            val x1 = target.coords.x - 1
            val z1 = target.coords.z - 1
            val x2 = target.coords.x + 1
            val z2 = target.coords.z + 1
            return other.coords.x <= x2 && other.coords.x + other.size - 1 >= x1 && other.coords.z <= z2 && other.coords.z + other.size - 1 >= z1
        }

        /** As a normal attack: a valid target with an Attack op that the caster's Slayer level can wound. */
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

    companion object {
        /** Wiki: "up to nine targets in a 3x3 grid". */
        const val AREA_TARGETS: Int = 9
    }
}

internal object ShadowSpots : SpotanimReferences() {
    val rush_travel = find("shadow_rush_travel")
    val rush_impact = find("shadow_rush_impact")
    val burst_impact = find("shadow_burst_impact")
    val blitz_travel = find("shadow_blitz_travel")
    val blitz_impact = find("shadow_blitz_impact")
    val barrage_impact = find("shadow_barrage_impact")
}
