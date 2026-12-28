package org.rsmod.api.combat

import jakarta.inject.Inject
import kotlin.math.min
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.manager.PlayerAttackManager
import org.rsmod.api.config.npc.NpcAttributeTable
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.rangedLvl
import org.rsmod.api.player.stat.statHeal
import org.rsmod.api.random.GameRandom
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.spot.SpotanimType

/**
 * Enchanted bolt effects on a crossbow's normal shot (rsmod-backlog#1453, part 1: ruby, diamond, onyx and dragonstone),
 * against npcs and players. The Wiki pages "Ruby bolts (e)", "Diamond bolts (e)", "Onyx bolts (e)" and "Dragonstone
 * bolts (e)" (wiki-cache, 2026-12-28):
 * - Ruby (Blood Forfeit): rolls whether or not the shot would hit; the hit is 20% of the target's current Hitpoints,
 *   capped at 100, and costs the player 10% of their own current Hitpoints, rounded down. "The effect does not activate
 *   if the player cannot spare at least 1 hitpoint."
 * - Diamond (Armour Piercing): rolls whether or not the shot would hit; a sure hit with the max hit 15% higher (Mod Ash:
 *   "between 0 and 115% of your usual max hit").
 * - Onyx (Life Leech): "can only activate on a successful hit"; 20% extra damage, and heals 25% of the damage; never on
 *   the undead.
 * - Dragonstone (Dragon's Breath): only on a successful hit; adds 20% of the visible Ranged level, rounded down. Not
 *   against a target immune to dragonfire, nor a player using Protect from Magic.
 * The Kandarin Hard diary adds 10% to each chance ([BoltEffectRules.chance]).
 *
 * Unsourced: the effect's graphic plays when the bolt lands, and the ruby's cost is taken a tick after the shot; the
 * onyx's heal comes as the shot is rolled.
 */
internal class BoltEffects
@Inject
constructor(
    private val manager: PlayerAttackManager,
    private val diaries: AchievementDiaries,
    private val random: GameRandom,
) {
    /**
     * The damage of [player]'s shot at [target] with [bolt] in the quiver, its bolt effect rolled in. Any other ammo
     * rolls as [PlayerAttackManager.rollRangedDamage] does. [clientDelay]: when the bolt lands (the effect's graphic).
     */
    fun rollDamage(
        player: Player,
        target: PathingEntity,
        attack: CombatAttack.Ranged,
        bolt: UnpackedObjType?,
        clientDelay: Int,
    ): Int {
        val effect = BoltEffectRules.effectOf(bolt?.internalName) ?: return manager.rollRangedDamage(player, target, attack)
        val chance = BoltEffectRules.chance(effect, pvp = target is Player, kandarinHard = kandarinHard(player))
        fun procs(): Boolean = random.of(BoltEffectRules.PER_THOUSAND) < chance
        fun maxHit(multiplier: Double, bonus: Int): Int =
            manager.rollRangedMaxHit(player, target, attack.type, attack.style, multiplier, bonus)

        if (effect == BoltEffect.Ruby && procs()) {
            val cost = BoltEffectRules.rubyCost(player.hitpoints)
            if (cost >= 1) {
                target.spotanim(BoltEffectSpots.ruby, delay = clientDelay)
                player.queueHit(delay = 1, type = HitType.Typeless, damage = cost)
                return BoltEffectRules.rubyDamage(targetHitpoints(target))
            }
        }
        if (effect == BoltEffect.Diamond && procs()) {
            target.spotanim(BoltEffectSpots.diamond, delay = clientDelay)
            return maxHit(BoltEffectRules.DIAMOND_MAX_HIT, 0)
        }
        if (!manager.rollRangedAccuracy(player, target, attack.type, attack.style, attack.type, 1.0)) {
            return 0
        }
        if (effect == BoltEffect.Onyx && !undead(target) && procs()) {
            target.spotanim(BoltEffectSpots.onyx, delay = clientDelay)
            val damage = maxHit(BoltEffectRules.ONYX_MAX_HIT, 0)
            player.statHeal(stats.hitpoints, BoltEffectRules.onyxHeal(damage), 0)
            return damage
        }
        if (effect == BoltEffect.Dragonstone && !dragonfireBlocked(target) && procs()) {
            target.spotanim(BoltEffectSpots.dragonstone, delay = clientDelay)
            return maxHit(1.0, BoltEffectRules.dragonstoneBonus(player.rangedLvl))
        }
        return maxHit(1.0, 0)
    }

    /** The Kandarin Hard diary's +10%: its reward, claimed from the Wedge. */
    private fun kandarinHard(player: Player): Boolean = diaries.claimed(player, DiaryRegion.Kandarin, DiaryTier.Hard)

    private fun targetHitpoints(target: PathingEntity): Int =
        when (target) {
            is Npc -> target.hitpoints
            is Player -> target.hitpoints
        }

    private fun undead(target: PathingEntity): Boolean {
        if (target !is Npc) return false
        val type = target.visType
        return BoltEffectRules.undead(type.internalName, type.param(params.undead) != 0)
    }

    /** Dragonfire immunity (npcs), or a player's protection from it: what blocks Dragon's Breath. */
    private fun dragonfireBlocked(target: PathingEntity): Boolean =
        when (target) {
            is Npc -> BoltEffectRules.dragonfireImmune(target.visType.internalName, target.visType.param(params.draconic) != 0)
            is Player -> dragonfireProtected(target)
        }

    /**
     * A player is protected from Dragon's Breath by an anti-dragon or dragonfire shield worn, an active antifire, or
     * Protect from Magic (the Wiki pages "Dragonfire" and "Dragonstone bolts (e)").
     */
    private fun dragonfireProtected(target: Player): Boolean {
        val shields = DragonfireObjs.shields.map { it.id }.toSet()
        val shield = target.worn.objs.any { it != null && it.id in shields }
        val prayer = target.vars[varbits.protect_from_magic] == 1
        return shield || prayer || antifire(target) != Dragonfire.Antifire.None
    }
}

/** The four effects, with their chances per thousand: npcs ([pvm]) and players ([pvp]), from the Wiki pages. */
internal enum class BoltEffect(val pvm: Int, val pvp: Int) {
    Ruby(pvm = 60, pvp = 110),
    Diamond(pvm = 100, pvp = 50),
    Onyx(pvm = 110, pvp = 100),
    Dragonstone(pvm = 60, pvp = 60),
}

/** The effects' numbers, without the game (BoltEffectRulesTest). */
internal object BoltEffectRules {
    const val PER_THOUSAND: Int = 1000
    const val RUBY_CAP: Int = 100
    const val DIAMOND_MAX_HIT: Double = 1.15
    const val ONYX_MAX_HIT: Double = 1.2

    /** The cache's enchanted bolts (rev243 obj symbols); 23649 is the cache's other "Diamond bolts (e)". */
    private val byBolt: Map<String, BoltEffect> =
        mapOf(
            "xbows_crossbow_bolts_adamantite_tipped_ruby_enchanted" to BoltEffect.Ruby,
            "dragon_bolts_enchanted_ruby" to BoltEffect.Ruby,
            "xbows_crossbow_bolts_adamantite_tipped_diamond_enchanted" to BoltEffect.Diamond,
            "dragon_bolts_enchanted_diamond" to BoltEffect.Diamond,
            "br_dstone_bolts_e" to BoltEffect.Diamond,
            "xbows_crossbow_bolts_runite_tipped_onyx_enchanted" to BoltEffect.Onyx,
            "dragon_bolts_enchanted_onyx" to BoltEffect.Onyx,
            "xbows_crossbow_bolts_runite_tipped_dragonstone_enchanted" to BoltEffect.Dragonstone,
            "dragon_bolts_enchanted_dragonstone" to BoltEffect.Dragonstone,
        )

    val bolts: Set<String>
        get() = byBolt.keys

    fun effectOf(bolt: String?): BoltEffect? = bolt?.let(byBolt::get)

    /** Per thousand; the Kandarin Hard diary's 10% more (ruby 6% -> 6.6%, 11% -> 12.1%). */
    fun chance(effect: BoltEffect, pvp: Boolean, kandarinHard: Boolean): Int {
        val base = if (pvp) effect.pvp else effect.pvm
        return if (kandarinHard) base * 11 / 10 else base
    }

    /** 20% of the target's current Hitpoints, capped at [RUBY_CAP]. */
    fun rubyDamage(targetHitpoints: Int): Int = min(RUBY_CAP, targetHitpoints / 5)

    /** 10% of the player's current Hitpoints, rounded down; below 1 the effect doesn't activate. */
    fun rubyCost(playerHitpoints: Int): Int = playerHitpoints / 10

    /** 25% of the damage dealt. */
    fun onyxHeal(damage: Int): Int = damage / 4

    /** 20% of the visible Ranged level, rounded down. */
    fun dragonstoneBonus(visibleRanged: Int): Int = visibleRanged / 5

    fun undead(npc: String?, undeadParam: Boolean): Boolean =
        undeadParam || NpcAttributeTable.has(npc, NpcAttributeTable.UNDEAD)

    /** The Wiki "Dragonfire": monsters both fiery and draconic are immune to it. */
    fun dragonfireImmune(npc: String?, draconicParam: Boolean): Boolean =
        (draconicParam || NpcAttributeTable.has(npc, NpcAttributeTable.DRAGON)) &&
            NpcAttributeTable.has(npc, NpcAttributeTable.FIERY)
}

/** The effects' graphics (cache spotanims, rev243). */
internal object BoltEffectSpots : SpotanimReferences() {
    val ruby: SpotanimType = find("xbows_blood_sacrifice_spot_anim")
    val diamond: SpotanimType = find("xbows_diamond_tips_spotanim")
    val onyx: SpotanimType = find("xbows_life_leach_spot_anim")
    val dragonstone: SpotanimType = find("xbows_dragons_breath_spot_anim")
}
