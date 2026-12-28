package org.rsmod.api.combat

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.commons.npc.attackRate
import org.rsmod.api.combat.commons.player.combatPlayDefendAnim
import org.rsmod.api.combat.commons.player.queueCombatRetaliate
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.combat.formulas.MaxHitFormulae
import org.rsmod.api.combat.npc.attackingPlayer
import org.rsmod.api.combat.npc.lastAttack
import org.rsmod.api.combat.player.aggressiveNpc
import org.rsmod.api.combat.player.lastCombat
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.seqs
import org.rsmod.api.npc.access.StandardNpcAccess
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.isInCombat
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.isValidTarget
import org.rsmod.api.player.output.soundSynth
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.hit.HitType
import org.rsmod.game.proj.ProjAnim
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.spot.SpotanimType

internal class NvPCombat
@Inject
constructor(
    private val accuracy: AccuracyFormulae,
    private val maxHits: MaxHitFormulae,
    private val objTypes: ObjTypeList,
    private val eventBus: EventBus,
    private val worldRepo: WorldRepository,
) {
    fun attack(access: StandardNpcAccess, target: Player, attack: CombatAttack.NpcMelee) {
        access.attackMelee(target, attack)
    }

    fun attack(access: StandardNpcAccess, target: Player, attack: NpcRangedMagicData.Attack) {
        access.attackRangedMagic(target, attack)
    }

    /** A chooser's scripted attack: the same gates and combat bookkeeping as a normal one. */
    fun special(access: StandardNpcAccess, target: Player, special: NpcAttackChoice.Special) {
        with(access) {
            if (!canAttack(target)) {
                resetMode()
                return
            }
            if (actionDelay > mapClock) return
            if (!npc.isInCombat()) {
                resetMode()
                return
            }
            actionDelay = mapClock + special.speed
            setAttackVars(target)
            if (special.retaliate) target.queueCombatRetaliate(npc)
            special.action(npc, target)
        }
    }

    /**
     * Ranged / magic npc attack (Wiki style, max hit and speed from [NpcRangedMagicData]): OSRS
     * npc ranged or magic accuracy roll vs the player's defence, a projectile from the npc to the
     * player (an arrow, or a strike/bolt/blast by max hit for casters), and a hit delayed by
     * distance like player ranged/magic. Npcs without a cache attack anim use the human bow/cast
     * anim.
     */
    private fun StandardNpcAccess.attackRangedMagic(
        target: Player,
        attack: NpcRangedMagicData.Attack,
    ) {
        if (!canAttack(target)) {
            resetMode()
            return
        }
        if (actionDelay > mapClock) {
            return
        }
        if (!npc.isInCombat()) {
            resetMode()
            return
        }
        actionDelay = mapClock + attack.speed

        val magic = attack.style == NpcRangedMagicData.Style.Magic
        val fallbackAnim = if (magic) seqs.human_caststrike else seqs.human_bow
        anim(attack.anim ?: npc.visType.paramOrNull(params.attack_anim) ?: fallbackAnim)
        npc.visType.paramOrNull(params.attack_sound)?.let(target::soundSynth)

        val (travel, defaultImpact) = projectileFor(attack)
        val impact = attack.impact ?: defaultImpact
        val (serverDelay, clientDelay) =
            if (attack.projectile) {
                worldRepo.projAnim(npc, target, travel, projectileType(magic)).durations
            } else {
                // No projectile (e.g. Obor's stomp: rocks fall on the player): a fixed delay.
                ProjAnim.Duration(NO_PROJECTILE_DELAY, NO_PROJECTILE_DELAY * CLIENT_CYCLES_PER_TICK)
            }

        val successfulHit =
            if (magic) {
                accuracy.rollMagicAccuracy(npc, target, random)
            } else {
                accuracy.rollRangedAccuracy(npc, target, random)
            }
        val maxHit = if (magic) attack.maxHit else TrollRocks.maxHit(attack.npc, target, attack.maxHit)
        val damage = if (successfulHit) random.of(0..maxHit) else 0
        CombatHooks.notify {
            val style = if (magic) "magic" else "ranged"
            this.accuracy(npc, target, style, successfulHit)
            this.maxHit(npc, target, style, maxHit)
        }
        // A projectile-less attack shows its impact (e.g. falling rocks) hit or miss.
        if ((successfulHit || !attack.projectile) && impact != null) {
            target.spotanim(impact, delay = clientDelay, height = 124)
        }

        setAttackVars(target)
        target.queueCombatRetaliate(npc)
        val type = if (magic) HitType.Magic else HitType.Ranged
        target.queueHit(npc, maxOf(1, serverDelay), type, damage)
        target.combatPlayDefendAnim(objTypes)
        eventBus.publish(NpcAttackHitEvent(npc, target, type, damage, successfulHit))
    }

    private companion object {
        const val NO_PROJECTILE_DELAY = 2
        const val CLIENT_CYCLES_PER_TICK = 30
    }

    private fun projectileType(magic: Boolean) =
        if (magic) projanims.magic_spell else projanims.arrow

    /** Travel / impact gfx: arrows for archers, a strike/bolt/blast by max hit for casters. */
    private fun projectileFor(
        attack: NpcRangedMagicData.Attack
    ): Pair<SpotanimType, SpotanimType?> {
        attack.travel?.let { return it to null }
        NpcProjectileSpots.byNpc[attack.npc]?.let { return it }
        if (attack.style == NpcRangedMagicData.Style.Ranged) {
            return NpcProjectileSpots.arrow to null
        }
        val spells = NpcProjectileSpots.spells
        val index = ((attack.maxHit - 1).coerceAtLeast(0) / 2).coerceAtMost(spells.size - 1)
        return spells[index]
    }

    private fun StandardNpcAccess.attackMelee(target: Player, attack: CombatAttack.NpcMelee) {
        if (!canAttack(target)) {
            resetMode()
            return
        }

        // Note: We do not need to explicitly call `opplayer2` because npcs will automatically
        // repeat their last interaction until it is canceled (e.g., by changing their `npcmode`).
        if (actionDelay > mapClock) {
            return
        }

        if (!npc.isInCombat()) {
            resetMode()
            return
        }

        val attackRate = attack.speed ?: npc.attackRate()
        actionDelay = mapClock + attackRate

        val attackAnim = npc.visType.param(params.attack_anim)
        val attackSound = npc.visType.paramOrNull(params.attack_sound)

        anim(attackAnim)
        attackSound?.let(target::soundSynth)

        val successfulHit = accuracy.rollMeleeAccuracy(npc, target, attack.type, random)
        CombatHooks.notify {
            this.accuracy(npc, target, "melee", successfulHit)
            // Pure (no rolls): safe to compute for the log even when the attack missed.
            this.maxHit(npc, target, "melee", maxHits.getMeleeMaxHit(npc, target, attack.type))
        }

        val damage =
            if (successfulHit) {
                val maxHit = maxHits.getMeleeMaxHit(npc, target, attack.type)
                random.of(0..maxHit)
            } else {
                0
            }

        setAttackVars(target)

        // Note: Retaliation must be queued _before_ the hit. If queued after, every hit would
        // trigger the "speed-up" death mechanic, since the hit queues would no longer be the
        // last entries in the queue list at the time of processing.
        target.queueCombatRetaliate(npc)

        target.queueHit(npc, 1, HitType.Melee, damage)
        target.combatPlayDefendAnim(objTypes)
        eventBus.publish(NpcAttackHitEvent(npc, target, HitType.Melee, damage, successfulHit))
    }

    private fun canAttack(target: Player): Boolean {
        return target.isValidTarget()
    }

    private fun StandardNpcAccess.setAttackVars(target: Player) {
        npc.lastAttack = mapClock
        npc.attackingPlayer = target.uid
        target.lastCombat = mapClock
        target.aggressiveNpc = npc.uid
    }
}

/** Projectile gfx for npc ranged/magic attacks. */
internal object NpcProjectileSpots : SpotanimReferences() {
    val arrow = find("bronze_arrow_travel")

    /** By caster max hit, 2 per step: strikes, then bolts, then fire blast. */
    val spells: List<Pair<SpotanimType, SpotanimType?>> =
        listOf("windstrike", "waterstrike", "earthstrike", "firestrike")
            .plus(listOf("windbolt", "waterbolt", "earthbolt", "firebolt"))
            .plus("fireblast")
            .map { find("${it}_travel") to find("${it}_impact") }

    /** npc_projectiles.tsv: per-npc travel/impact gfx (Dagannoth Prime's Water Wave, ...). */
    val byNpc: Map<String, Pair<SpotanimType, SpotanimType?>> =
        checkNotNull(NpcProjectileSpots::class.java.getResourceAsStream("npc_projectiles.tsv")) {
            "npc_projectiles.tsv not found"
        }
            .bufferedReader()
            .use { it.readLines() }
            .filter { it.startsWith("projectile\t") }
            .associate { line ->
                val p = line.split('\t')
                p[1] to (find(p[2]) to p[3].takeIf { it != "-" }?.let { find(it) })
            }
}
