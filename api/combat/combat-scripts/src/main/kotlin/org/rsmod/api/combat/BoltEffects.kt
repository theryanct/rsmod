package org.rsmod.api.combat

import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlin.math.min
import org.rsmod.api.combat.commons.CombatAttack
import org.rsmod.api.combat.formulas.maxhit.ranged.PvNRangedMaxHit
import org.rsmod.api.combat.manager.PlayerAttackManager
import org.rsmod.api.config.npc.NpcAttributeTable
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.npc.events.NpcPoisonEvents
import org.rsmod.api.player.poison.applyPoison
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.rangedLvl
import org.rsmod.api.player.stat.statHeal
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.random.GameRandom
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.Hit
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.spot.SpotanimType

/**
 * Enchanted bolt effects on a crossbow's normal shot (rsmod-backlog#1453), against npcs and players. The Wiki pages
 * "<Gem> bolts (e)" (wiki-cache, 2026-12-28):
 * - Ruby (Blood Forfeit): rolls whether or not the shot would hit; the hit is 20% of the target's current Hitpoints,
 *   capped at 100, and costs the player 10% of their own current Hitpoints, rounded down. "The effect does not activate
 *   if the player cannot spare at least 1 hitpoint"; Wiki "Gemstone Crab/Strategies": it "can't kill the player". The
 *   Corporeal Beast's cut by weapon comes before the cap (Wiki "Corporeal Beast/Strategies").
 * - Diamond (Armour Piercing): rolls whether or not the shot would hit; a sure hit with the max hit 15% higher (Mod Ash:
 *   "between 0 and 115% of your usual max hit").
 * - Onyx (Life Leech): "can only activate on a successful hit"; 20% extra damage, and heals "25% of the total damage
 *   dealt": the hit's damage as it lands ([landed], from BoltEffectsScript), after the target's own cuts and its
 *   hitpoints left. Never on the undead.
 * - Dragonstone (Dragon's Breath): only on a successful hit; adds 20% of the visible Ranged level, rounded down. Not
 *   against a target immune to dragonfire, nor a player using Protect from Magic.
 * - Opal (Lucky Lightning): 5%, rolled whether or not the shot would hit; adds the visible Ranged level / 10 to the hit.
 *   The Opal page doesn't say whether the bonus lands on a miss; it is added as the Pearl page says for Sea Curse (even
 *   on a miss): a reading, not the Opal page.
 * - Pearl (Sea Curse): 6%, rolled whether or not the shot would hit, "bonus damage is applied regardless of whether the
 *   accuracy roll succeeds"; adds the Ranged level (boosts count) / 15 against fiery targets, / 20 against others. A
 *   player is fiery wearing a fire staff or a fire cape; one wielding a water staff is "completely unaffected".
 * - Topaz (Down to Earth): 4%, players only ("can only be triggered while fighting other players"), rolled whether or
 *   not the shot would hit: the target's Magic is lowered by 1 as the bolt lands.
 * - Sapphire (Clear Mind): only on a successful hit; npcs 25%, players 5%. Npcs: the attacker restores 1/8 of 1/10 of
 *   the npc's current Ranged level in Prayer points. Players: the target loses the attacker's current Ranged level / 20
 *   in Prayer points, at most the Hitpoints the target has left once the hit has landed; the attacker gains half.
 * - Emerald (Magical Poison): only on a successful hit that deals damage; 55% (players 54%); poisons at 5. On npcs the poison is
 *   [NpcPoisonEvents.Inflict], applied by the weapon poison script (generic-poison) through its immunity; on players
 *   [applyPoison], which an antipoison's immunity blocks.
 * - Jade (Earth's Fury) has no effect: the Wiki "Stun (status)" calls it "a passive effect in PvP combat", and the
 *   player knockdown waits for its Agility roll (backlog).
 * The Kandarin Hard diary adds 10% to each chance ([BoltEffectRules.chance]); the Emerald page's "55% to 61.5%" is
 * taken as 60.5% (10% more).
 *
 * The effects that act as the hit lands are tied to the shot's own [Hit] ([queueShot]), not to a tick: a player target
 * processed after the shooter in the same tick takes the hit a tick before the shot's delay (rsmod-backlog#1453 review).
 *
 * Unsourced: the effect's graphic plays when the bolt lands; the ruby's cost is taken as the bolt is fired; Sapphire's
 * gain is half the drain worked out, even when the target has fewer Prayer points to lose.
 */
@Singleton
public class BoltEffects
@Inject
constructor(
    private val manager: PlayerAttackManager,
    private val maxHits: PvNRangedMaxHit,
    private val diaries: AchievementDiaries,
    private val random: GameRandom,
    private val eventBus: EventBus,
) {
    /**
     * Effects that act as their hit lands (onyx, sapphire, emerald, topaz), whose hit hasn't landed yet; [Pending.hit] is
     * the shot's own hit once [queueShot] has queued it.
     */
    private val pending = ArrayList<Pending>()

    private class Pending(val effect: BoltEffect, val player: Player, val target: PathingEntity, val landsAt: Int) {
        var hit: Hit? = null
    }

    /**
     * Queues the shot's hit ([PlayerAttackManager.queueRangedHit]) and ties the effect [rollDamage] left for it to this
     * hit, so it acts when this hit lands, whatever tick that is.
     */
    public fun queueShot(
        player: Player,
        target: PathingEntity,
        ammo: ObjType?,
        damage: Int,
        clientDelay: Int,
        serverDelay: Int,
    ): Hit {
        val hit = manager.queueRangedHit(player, target, ammo, damage, clientDelay, serverDelay)
        val landsAt = player.currentMapClock + serverDelay
        pending
            .lastOrNull { it.player === player && it.target === target && it.hit == null && it.landsAt == landsAt }
            ?.hit = hit
        return hit
    }

    /**
     * The damage of [player]'s shot at [target] with [bolt] in the quiver, its bolt effect rolled in. Any other ammo
     * rolls as [PlayerAttackManager.rollRangedDamage] does. [clientDelay]: when the bolt lands, in client cycles (the
     * effect's graphic); [serverDelay]: in ticks (the effects that act as the hit lands).
     */
    public fun rollDamage(
        player: Player,
        target: PathingEntity,
        attack: CombatAttack.Ranged,
        bolt: UnpackedObjType?,
        clientDelay: Int,
        serverDelay: Int,
    ): Int {
        val effect = BoltEffectRules.effectOf(bolt?.internalName) ?: return manager.rollRangedDamage(player, target, attack)
        val chance = BoltEffectRules.chance(effect, pvp = target is Player, kandarinHard = kandarinHard(player))
        if (chance <= 0) return manager.rollRangedDamage(player, target, attack)
        fun procs(): Boolean = random.of(BoltEffectRules.PER_THOUSAND) < chance
        fun maxHit(multiplier: Double, bonus: Int): Int =
            manager.rollRangedMaxHit(player, target, attack.type, attack.style, multiplier, bonus)
        fun hits(): Boolean = manager.rollRangedAccuracy(player, target, attack.type, attack.style, attack.type, 1.0)
        fun later() {
            pending += Pending(effect, player, target, landsAt = player.currentMapClock + serverDelay)
        }
        fun spot(type: SpotanimType) = target.spotanim(type, delay = clientDelay)

        // Rolled whether or not the shot would hit.
        when (effect) {
            BoltEffect.Ruby ->
                if (procs()) {
                    val cost = BoltEffectRules.rubyCost(player.hitpoints)
                    if (cost >= 1) {
                        spot(BoltEffectSpots.ruby)
                        // Taken at once, not as a hit: never the player's last hitpoint (cost < hitpoints).
                        player.statSub(stats.hitpoints, constant = cost, percent = 0)
                        return rubyDamage(player, target, attack)
                    }
                }
            BoltEffect.Diamond ->
                if (procs()) {
                    spot(BoltEffectSpots.diamond)
                    return maxHit(BoltEffectRules.DIAMOND_MAX_HIT, 0)
                }
            BoltEffect.Opal ->
                if (procs()) {
                    spot(BoltEffectSpots.opal)
                    val bonus = cut(player, target, attack, BoltEffectRules.opalBonus(player.rangedLvl))
                    return (if (hits()) maxHit(1.0, 0) else 0) + bonus
                }
            BoltEffect.Pearl ->
                if (!waterStaff(target) && procs()) {
                    spot(BoltEffectSpots.pearl)
                    val bonus = cut(player, target, attack, BoltEffectRules.pearlBonus(player.rangedLvl, fiery(target)))
                    return (if (hits()) maxHit(1.0, 0) else 0) + bonus
                }
            BoltEffect.Topaz ->
                if (procs()) {
                    spot(BoltEffectSpots.topaz)
                    later()
                }
            else -> Unit
        }
        if (!hits()) return 0
        // Only on a successful hit.
        when (effect) {
            BoltEffect.Onyx ->
                if (!undead(target) && procs()) {
                    spot(BoltEffectSpots.onyx)
                    later()
                    return maxHit(BoltEffectRules.ONYX_MAX_HIT, 0)
                }
            BoltEffect.Dragonstone ->
                if (!dragonfireBlocked(target) && procs()) {
                    spot(BoltEffectSpots.dragonstone)
                    return maxHit(1.0, BoltEffectRules.dragonstoneBonus(player.rangedLvl))
                }
            BoltEffect.Sapphire ->
                if (procs()) {
                    spot(BoltEffectSpots.sapphire)
                    later()
                }
            BoltEffect.Emerald ->
                if (procs()) {
                    spot(BoltEffectSpots.emerald)
                    later()
                }
            else -> Unit
        }
        return maxHit(1.0, 0)
    }

    /**
     * [hit] from [source] has landed on [target], taking [dealt] hitpoints: the effect tied to this hit acts (onyx heals
     * [BoltEffectRules.onyxHeal] of it). An npc's processor copies a hit it cuts to the npc's last hitpoints (only the
     * damage changes): for an npc the oldest waiting shot whose hit is that copy is taken.
     */
    public fun landed(source: Player, target: PathingEntity, hit: Hit, dealt: Int) {
        if (pending.isEmpty()) return
        val now = source.currentMapClock
        pending.removeAll { now - it.landsAt > STALE_TICKS }
        val mine = pending.filter { it.player === source && it.target === target }
        val due =
            mine.firstOrNull { it.hit === hit }
                ?: mine.takeIf { target is Npc }?.firstOrNull { it.hit?.let { own -> cutCopy(own, hit) } == true }
                ?: return
        pending.remove(due)
        when (due.effect) {
            BoltEffect.Onyx -> {
                val heal = BoltEffectRules.onyxHeal(dealt)
                if (heal > 0) source.statHeal(stats.hitpoints, heal, 0)
            }
            BoltEffect.Sapphire -> clearMind(source, target)
            BoltEffect.Topaz -> if (target is Player) target.statSub(stats.magic, constant = BoltEffectRules.TOPAZ_DRAIN, percent = 0)
            // "Count as being poisoned": a poisoned hit poisons only when it deals damage (WeaponPoison.canPoison).
            BoltEffect.Emerald ->
                if (dealt > 0) when (target) {
                    is Npc -> eventBus.publish(NpcPoisonEvents.Inflict(target, BoltEffectRules.EMERALD_POISON, source.uid.packed))
                    is Player -> target.applyPoison(BoltEffectRules.EMERALD_POISON)
                }
            else -> Unit
        }
    }

    /** [landed] is [own] with only its damage changed (the npc processor's cut to the npc's last hitpoints). */
    private fun cutCopy(own: Hit, landed: Hit): Boolean =
        landed.damage < own.damage && landed == own.copy(hitmark = own.hitmark.copy(damage = landed.damage))

    /** Clear Mind as the hit lands: [target]'s hitpoints are what it has left. */
    private fun clearMind(source: Player, target: PathingEntity) {
        when (target) {
            is Npc -> {
                val gain = BoltEffectRules.sapphireNpcRestore(target.rangedLvl)
                if (gain > 0) source.statHeal(stats.prayer, gain, 0)
            }
            is Player -> {
                val drain = BoltEffectRules.sapphireDrain(source.rangedLvl, target.hitpoints)
                if (drain > 0) target.statSub(stats.prayer, constant = drain, percent = 0)
                val gain = BoltEffectRules.sapphireGain(drain)
                if (gain > 0) source.statHeal(stats.prayer, gain, 0)
            }
        }
    }

    /** Blood Forfeit's hit: 20% of the target's hitpoints, an npc's cut by weapon, then the cap. */
    private fun rubyDamage(player: Player, target: PathingEntity, attack: CombatAttack.Ranged): Int =
        when (target) {
            is Npc ->
                BoltEffectRules.rubyDamage(target.hitpoints) { maxHits.cutByWeapon(player, target, attack.type, attack.style, it) }
            is Player -> BoltEffectRules.rubyDamage(target.hitpoints)
        }

    /** A flat bonus through an npc's cut by weapon (the Corporeal Beast's half). */
    private fun cut(player: Player, target: PathingEntity, attack: CombatAttack.Ranged, damage: Int): Int =
        when (target) {
            is Npc -> maxHits.cutByWeapon(player, target, attack.type, attack.style, damage)
            is Player -> damage
        }

    /** The Kandarin Hard diary's +10%: its reward, claimed from the Wedge. */
    private fun kandarinHard(player: Player): Boolean = diaries.claimed(player, DiaryRegion.Kandarin, DiaryTier.Hard)

    private fun undead(target: PathingEntity): Boolean {
        if (target !is Npc) return false
        val type = target.visType
        return BoltEffectRules.undead(type.internalName, type.param(params.undead) != 0)
    }

    /** Fiery for Sea Curse: an npc of the fiery attribute, or a player wearing a fire staff or a fire cape. */
    private fun fiery(target: PathingEntity): Boolean =
        when (target) {
            is Npc -> NpcAttributeTable.has(target.visType.internalName, NpcAttributeTable.FIERY)
            is Player -> wearsAny(target, BoltEffectObjs.fiery)
        }

    private fun waterStaff(target: PathingEntity): Boolean = target is Player && wearsAny(target, BoltEffectObjs.waterStaves)

    private fun wearsAny(player: Player, objs: List<ObjType>): Boolean {
        val ids = objs.map { it.id }.toSet()
        return player.worn.objs.any { it != null && it.id in ids }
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

    private companion object {
        /** An effect whose hit never landed (the target died or left) is dropped this long after. */
        const val STALE_TICKS = 20
    }
}

/** The effects, with their chances per thousand: npcs ([pvm]) and players ([pvp]), from the Wiki pages. */
public enum class BoltEffect(public val pvm: Int, public val pvp: Int) {
    Ruby(pvm = 60, pvp = 110),
    Diamond(pvm = 100, pvp = 50),
    Onyx(pvm = 110, pvp = 100),
    Dragonstone(pvm = 60, pvp = 60),
    Opal(pvm = 50, pvp = 50),
    Pearl(pvm = 60, pvp = 60),
    /** "Can only be triggered while fighting other players". */
    Topaz(pvm = 0, pvp = 40),
    Sapphire(pvm = 250, pvp = 50),
    Emerald(pvm = 550, pvp = 540),
}

/** The effects' numbers, without the game (BoltEffectRulesTest). */
public object BoltEffectRules {
    public const val PER_THOUSAND: Int = 1000
    public const val RUBY_CAP: Int = 100
    public const val DIAMOND_MAX_HIT: Double = 1.15
    public const val ONYX_MAX_HIT: Double = 1.2

    /** Magical Poison's damage: "5 poison damage", 75 in all. */
    public const val EMERALD_POISON: Int = 5

    /** Down to Earth: "lower the target's Magic by 1 level". */
    public const val TOPAZ_DRAIN: Int = 1

    /**
     * The cache's enchanted bolts (rev243 obj symbols); 23649 is the cache's other "Diamond bolts (e)", and
     * br_dragon_bolts_enchanted_opal its other "Opal dragon bolts (e)". Jade bolts (e) have no effect (see [BoltEffects]).
     */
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
            "xbows_crossbow_bolts_bronze_tipped_opal_enchanted" to BoltEffect.Opal,
            "dragon_bolts_enchanted_opal" to BoltEffect.Opal,
            "br_dragon_bolts_enchanted_opal" to BoltEffect.Opal,
            "xbows_crossbow_bolts_iron_tipped_pearl_enchanted" to BoltEffect.Pearl,
            "dragon_bolts_enchanted_pearl" to BoltEffect.Pearl,
            "xbows_crossbow_bolts_steel_tipped_redtopaz_enchanted" to BoltEffect.Topaz,
            "dragon_bolts_enchanted_topaz" to BoltEffect.Topaz,
            "xbows_crossbow_bolts_mithril_tipped_sapphire_enchanted" to BoltEffect.Sapphire,
            "dragon_bolts_enchanted_sapphire" to BoltEffect.Sapphire,
            "xbows_crossbow_bolts_mithril_tipped_emerald_enchanted" to BoltEffect.Emerald,
            "dragon_bolts_enchanted_emerald" to BoltEffect.Emerald,
        )

    public val bolts: Set<String>
        get() = byBolt.keys

    public fun effectOf(bolt: String?): BoltEffect? = bolt?.let(byBolt::get)

    /** Per thousand; the Kandarin Hard diary's 10% more (ruby 6% -> 6.6%, 11% -> 12.1%). */
    public fun chance(effect: BoltEffect, pvp: Boolean, kandarinHard: Boolean): Int {
        val base = if (pvp) effect.pvp else effect.pvm
        return if (kandarinHard) base * 11 / 10 else base
    }

    /** 20% of the target's current Hitpoints, through the target's [cut] (Corporeal Beast), capped at [RUBY_CAP]. */
    public fun rubyDamage(targetHitpoints: Int, cut: (Int) -> Int = { it }): Int = min(RUBY_CAP, cut(targetHitpoints / 5))

    /** 10% of the player's current Hitpoints, rounded down; below 1 the effect doesn't activate. */
    public fun rubyCost(playerHitpoints: Int): Int = playerHitpoints / 10

    /** 25% of the damage dealt. */
    public fun onyxHeal(damage: Int): Int = damage / 4

    /** 20% of the visible Ranged level, rounded down. */
    public fun dragonstoneBonus(visibleRanged: Int): Int = visibleRanged / 5

    /** The visible Ranged level / 10 ("At 112 ranged level extra damage is 11"). */
    public fun opalBonus(visibleRanged: Int): Int = visibleRanged / 10

    /** The Ranged level / 15 against fiery targets, / 20 against others ("60 ... 4 ... 3"). */
    public fun pearlBonus(ranged: Int, fiery: Boolean): Int = if (fiery) ranged / 15 else ranged / 20

    /** Npcs: 1/8 of 1/10 of the npc's current Ranged level, each rounded down. */
    public fun sapphireNpcRestore(npcRanged: Int): Int = npcRanged / 10 / 8

    /** Players: the attacker's current Ranged level / 20, at most the target's [targetHitpoints] left. */
    public fun sapphireDrain(attackerRanged: Int, targetHitpoints: Int): Int =
        min(attackerRanged / 20, targetHitpoints.coerceAtLeast(0))

    /** Players: half the drain, rounded down ("99 ... loses 4 ... gains 2"). */
    public fun sapphireGain(drain: Int): Int = drain / 2

    public fun undead(npc: String?, undeadParam: Boolean): Boolean =
        undeadParam || NpcAttributeTable.has(npc, NpcAttributeTable.UNDEAD)

    /** The Wiki "Dragonfire": monsters both fiery and draconic are immune to it. */
    public fun dragonfireImmune(npc: String?, draconicParam: Boolean): Boolean =
        (draconicParam || NpcAttributeTable.has(npc, NpcAttributeTable.DRAGON)) &&
            NpcAttributeTable.has(npc, NpcAttributeTable.FIERY)
}

/** The effects' graphics (cache spotanims, rev243). */
internal object BoltEffectSpots : SpotanimReferences() {
    val ruby: SpotanimType = find("xbows_blood_sacrifice_spot_anim")
    val diamond: SpotanimType = find("xbows_diamond_tips_spotanim")
    val onyx: SpotanimType = find("xbows_life_leach_spot_anim")
    val dragonstone: SpotanimType = find("xbows_dragons_breath_spot_anim")
    val opal: SpotanimType = find("xbows_lucky_lightening_strike_spot_anim")
    val pearl: SpotanimType = find("xbows_sea_curse_waterfall_spot_anim")
    val topaz: SpotanimType = find("xbows_down_to_earth_spot_anim")
    val sapphire: SpotanimType = find("xbows_clear_mind_glowing_spot_anim")
    val emerald: SpotanimType = find("xbows_magical_poison_spot_anim")
}

/**
 * Sea Curse's wear checks (Wiki "Pearl bolts (e)": "a fire staff or fire cape", "a water staff"): the staves of fire
 * and water in their plain, battlestaff and mystic forms (a reading of "fire staff" / "water staff"), and the fire cape.
 */
internal object BoltEffectObjs : ObjReferences() {
    val fiery: List<ObjType> =
        listOf(find("staff_of_fire"), find("fire_battlestaff"), find("mystic_fire_staff"), find("tzhaar_cape_fire"))
    val waterStaves: List<ObjType> = listOf(find("staff_of_water"), find("water_battlestaff"), find("mystic_water_staff"))
}
