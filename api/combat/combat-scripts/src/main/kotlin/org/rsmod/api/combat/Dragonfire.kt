package org.rsmod.api.combat

import jakarta.inject.Inject
import org.rsmod.api.combat.commons.npc.attackRate
import org.rsmod.api.combat.commons.player.combatPlayDefendAnim
import org.rsmod.api.combat.commons.player.queueCombatRetaliate
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.combat.npc.attackingPlayer
import org.rsmod.api.combat.npc.lastAttack
import org.rsmod.api.combat.player.aggressiveNpc
import org.rsmod.api.combat.player.lastCombat
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.npc.access.StandardNpcAccess
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.player.disablePrayers
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.poison.applyPoison
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.hit.HitType
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.TypeListMap
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.spot.SpotanimType

/**
 * Dragonfire (OSRS Wiki "Dragonfire"), opt-in per npc through `dragonfire.tsv` (npc -> family).
 * `NvPCombatScript` asks [shouldBreathe] before its melee attack (chance `breaths` in the family's
 * `chance`; the wiki gives 1/6 for chromatics and 2/3 for the King Black Dragon, the others are
 * estimates). A breath is a typeless
 * hit whose max depends on the target's protection:
 *
 * | family    | none | anti-dragon shield | Protect from Magic | shield + PfM |
 * |-----------|------|--------------------|--------------------|--------------|
 * | chromatic |  50  |  5                 | 10                 | 5            |
 * | metallic  |  50  |  5                 | (no effect) 50     | 5            |
 * | elvarg    |  70  | 10                 | 55                 | 7            |
 *
 * The anti-dragon shield, dragonfire shield and dragonfire ward all count as "shield". The
 * target's Magic defence vs the npc's Magic accuracy only picks the message ("You manage to
 * resist some of the dragon fire!" / "You're horribly burnt by the dragon fire!"), as on the
 * wiki. Elvarg's fire also drains 10% of the prayer the target has left.
 *
 * Antifire potions (herblore, cache varbits `antifire_potion` / `super_antifire_potion`): regular
 * caps the breath at 70% (35 for chromatics) and with a shield blocks it, but not Elvarg's, which
 * has numbers of its own ([WithAntifire]); super antifire blocks it. Elvarg herself picks her attacks
 * by the boss template and breathes through [DragonfireAttack], also from a distance; here only her
 * copies in the Nightmare Zone. Not done: metallic dragons breathe from melee distance, like chromatics.
 */
internal class Dragonfire
@Inject
constructor(
    private val accuracy: AccuracyFormulae,
    private val objTypes: ObjTypeList,
    private val eventBus: EventBus,
    private val npcInteractions: NpcInteractions,
    private val worldRepo: WorldRepository,
) {
    private val table: Map<Int, Family> by lazy {
        DragonfireNpcs.byName.entries.associate { (name, type) ->
            type.id to DragonfireData.families.getValue(name)
        }
    }

    /** The family of the npc [target] sees (a multinpc child), else of the spawned type. */
    private fun family(npc: Npc, target: Player): Family? {
        val seen = npcInteractions.multiNpc(npc.visType, target.vars)
        return seen?.let { table[it.id] } ?: table[npc.visType.id]
    }

    /**
     * Whether this attack (in melee range) should be a breath rather than a melee hit: a roll of
     * `of(1, chance)` at most [Family.breaths] (the King Black Dragon: 2 in 3).
     */
    fun shouldBreathe(access: StandardNpcAccess, target: Player): Boolean {
        // One that picks its own attacks breathes when it picks that, and never besides.
        if (NpcAttackChoosers.has(access.npc)) return false
        val family = family(access.npc, target) ?: return false
        if (family.vorkath) return false
        return access.random.of(1, family.chance) <= family.breaths
    }

    fun breathe(access: StandardNpcAccess, target: Player) {
        val family = family(access.npc, target) ?: return
        if (family.kbd) {
            kbdBreathe(access, target)
            return
        }
        with(access) {
            if (actionDelay > mapClock) return
            actionDelay = mapClock + npc.attackRate()

            anim(DragonfireSeqs.breath)
            spotanim(DragonfireSpots.breath, height = BREATH_HEIGHT)

            val damage = rollBreath(family, npc, target, random, accuracy)
            if (family.drainsPrayer) {
                target.statSub(stats.prayer, constant = target.stat(stats.prayer) * PRAYER_DRAIN_PERCENT / 100, percent = 0)
            }

            npc.lastAttack = mapClock
            npc.attackingPlayer = target.uid
            target.lastCombat = mapClock
            target.aggressiveNpc = npc.uid
            target.queueCombatRetaliate(npc)
            target.queueHit(npc, 1, HitType.Typeless, damage)
            target.combatPlayDefendAnim(objTypes)
            eventBus.publish(NpcAttackHitEvent(npc, target, HitType.Typeless, damage))
        }
    }

    /**
     * The King Black Dragon (OSRS Wiki "Dragonfire/King Black Dragon"): one of four breaths. Fiery
     * breath follows antifires; the toxic, icy and shocking breaths ignore them and have a side
     * effect (toxic: poison 8; shocking: -2 to the combat stats; icy: a 10-tick freeze, api/player
     * PlayerFreeze, sourced to the dragon). Max hits by protection come from the Wiki table.
     *
     * Rates (Wiki "King Black Dragon/Strategies", Mod Ash 4 Sep 2023): "a dragonfire attack is used
     * with a 50% chance of a special dragonfire attack"; the three specials are "equally common".
     * A special's effect lands "50% chance upon a successful hit", reduced "to 1 in 8" by antifire
     * shields and Protect from Magic (Mod Ash 5 Sep 2023: "Protection that reduces the damage, such
     * as shields or the prayer"). Unsourced inference: the ancient wyvern shield counts as
     * protection too (it reduces the damage; the Wiki names only antifire shields and the prayer).
     * A hit of 0 is not a successful hit. Before rsmod-backlog#17: a uniform pick of the four
     * (specials 3/4 of breaths) and the effect on every damaging special.
     */
    private fun kbdBreathe(access: StandardNpcAccess, target: Player) {
        with(access) {
            if (actionDelay > mapClock) return
            actionDelay = mapClock + npc.attackRate()
            val breath =
                if (random.of(0, 1) == 0) KbdBreath.Fire else KbdBreath.specials[random.of(0, KbdBreath.specials.size - 1)]
            anim(DragonfireSeqs.breath)
            // OSRS: the four breaths are projectiles from the King Black Dragon to the player.
            val (serverDelay, clientDelay) =
                worldRepo.projAnim(npc, target, breath.spot(), projanims.magic_spell).durations
            val wyvern = invTotalWorn(target, DragonfireObjs.wyvern_shield.id) > 0
            val shield = DragonfireObjs.shields.any { invTotalWorn(target, it.id) > 0 }
            val magicPrayer = target.vars[varbits.protect_from_magic] == 1
            val antifire = antifire(target)
            val max =
                breath.maxHit(
                    shield,
                    wyvern,
                    magicPrayer,
                    regularAntifire = antifire == Antifire.Regular,
                    superAntifire = antifire == Antifire.Super,
                )
            val damage = random.of(0..max)
            if (!shield && !wyvern && !magicPrayer && antifire == Antifire.None) {
                target.mes(breath.unprotected)
            }
            val guarded = shield || wyvern || magicPrayer
            val effectOneIn = if (guarded) KBD_EFFECT_ONE_IN_PROTECTED else KBD_EFFECT_ONE_IN
            val effect = breath != KbdBreath.Fire && damage > 0 && random.of(1, effectOneIn) == 1
            CombatHooks.notify {
                this.special(npc, "king_black_dragon:${breath.name.lowercase()}", mapOf("effect" to effect))
            }
            if (effect) {
                when (breath) {
                    KbdBreath.Toxic -> if (target.applyPoison(KBD_POISON)) target.mes("You have been poisoned!")
                    KbdBreath.Shock ->
                        for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.ranged, stats.magic)) {
                            target.statSub(stat, constant = KBD_SHOCK_DRAIN, percent = 0)
                        }
                    KbdBreath.Ice -> target.freeze(KBD_ICE_FREEZE_TICKS, source = npc)
                    KbdBreath.Fire -> Unit
                }
            }
            npc.lastAttack = mapClock
            npc.attackingPlayer = target.uid
            target.lastCombat = mapClock
            target.aggressiveNpc = npc.uid
            target.queueCombatRetaliate(npc)
            target.queueHit(npc, serverDelay, HitType.Typeless, damage)
            target.combatPlayDefendAnim(objTypes, clientDelay)
            eventBus.publish(NpcAttackHitEvent(npc, target, HitType.Typeless, damage))
        }
    }

    private fun KbdBreath.spot() =
        when (this) {
            KbdBreath.Fire -> DragonfireSpots.kbd_fire
            KbdBreath.Toxic -> DragonfireSpots.kbd_toxic
            KbdBreath.Ice -> DragonfireSpots.kbd_ice
            KbdBreath.Shock -> DragonfireSpots.kbd_shock
        }

    enum class Antifire {
        None,
        Regular,
        Super,
    }

    /** Max hits with a regular antifire, for a family where they don't follow from those without it. */
    class WithAntifire(val unprotected: Int, val shield: Int, val magicPrayer: Int, val shieldAndPrayer: Int)

    class Family(
        val unprotected: Int,
        val shield: Int,
        val magicPrayer: Int?,
        val shieldAndPrayer: Int,
        val chance: Int,
        /** Rolls of `of(1, chance)` that breathe (1 = one in [chance]). */
        val breaths: Int = 1,
        val drainsPrayer: Boolean = false,
        /** The King Black Dragon's four breaths ([kbdBreathe]) instead of these max hits. */
        val kbd: Boolean = false,
        val withAntifire: WithAntifire? = null,
        /** Vorkath's table ([VorkathFire]) instead of these max hits; he breathes only as a boss template attack. */
        val vorkath: Boolean = false,
        /** Vorkath's table no higher than this (Dragon Slayer II's Vorkath: his quest Infobox's 72). */
        val vorkathCap: Int = Int.MAX_VALUE,
        /** Galvek's table ([GalvekFire]) instead of these max hits; like Vorkath's, only as a boss template attack. */
        val galvek: Boolean = false,
    ) {
        /** A fire that always flies, next to the player too, each with its own projectile (Vorkath's, Galvek's). */
        val flies: Boolean
            get() = vorkath || galvek

        fun maxHit(shield: Boolean, prayer: Boolean, antifire: Antifire): Int {
            val usePrayer = prayer && magicPrayer != null
            val base =
                when {
                    shield && usePrayer -> shieldAndPrayer
                    shield -> this.shield
                    usePrayer -> checkNotNull(magicPrayer)
                    else -> unprotected
                }
            return when (antifire) {
                Antifire.None -> base
                Antifire.Super -> 0
                Antifire.Regular ->
                    when {
                        withAntifire == null -> if (shield) 0 else base * ANTIFIRE_PERCENT / 100
                        shield && usePrayer -> withAntifire.shieldAndPrayer
                        shield -> withAntifire.shield
                        usePrayer -> withAntifire.magicPrayer
                        else -> withAntifire.unprotected
                    }
            }
        }
    }

    private companion object {
        const val PRAYER_DRAIN_PERCENT = 10
        const val ANTIFIRE_PERCENT = 70
        const val KBD_POISON = 8
        /** Wiki: "ice dragonfire freezes the player for 10 ticks (6.0 seconds)". */
        const val KBD_ICE_FREEZE_TICKS = 10
        const val KBD_SHOCK_DRAIN = 2
        /** Wiki KBD Strategies: a special's effect "50% chance upon a successful hit". */
        const val KBD_EFFECT_ONE_IN = 2
        /** Wiki KBD Strategies: antifire shields / Protect from Magic "reduce the effect chance to 1 in 8". */
        const val KBD_EFFECT_ONE_IN_PROTECTED = 8
    }
}

/**
 * Dragonfire as one attack of a boss that picks its own (the boss template's `dragonfire` effect): the fire of the npc's
 * family in dragonfire.tsv, next to the player or from a distance. When and how often is the boss's, and so is a drain.
 */
public class DragonfireAttack
@Inject
constructor(
    private val accuracy: AccuracyFormulae,
    private val types: TypeListMap,
    private val eventBus: EventBus,
    private val worldRepo: WorldRepository,
    private val random: GameRandom,
    private val worldQueues: WorldQueueList,
) {
    /**
     * [projectile]: what flies from afar (Vorkath's venomous and prayer-disabling fires have their own), else the King
     * Black Dragon's fire. [anim]: the npc's own breath anim, else the dragon rig's. Vorkath's green and purple fires
     * ([VorkathFire.LESSER]) hit up to 5 less; his purple one ([VorkathFire.CORRUPTING]) turns the player's prayers off
     * as it lands. [family]: a family by name for an npc that isn't in dragonfire.tsv (Vorkath, whose spec names his
     * fire and his own anim: that table is for npcs that breathe with the shared dragon anim), else the npc's row.
     * [unseen]: ticks until the hit lands for a fire breathed from another level (a dragon on a deck above), where no
     * projectile can fly: the npc breathes, nothing flies and the hit comes after them. Off (null) by default: then the
     * npc must stand on the target's level, as before.
     * Returns the ticks until its hit lands.
     */
    public fun breathe(
        npc: Npc,
        target: Player,
        projectile: SpotanimType? = null,
        anim: SeqType? = null,
        family: String? = null,
        unseen: Int? = null,
    ): Int {
        require(unseen == null || unseen >= 1) { "unseen fire needs 1 or more ticks (got $unseen)" }
        val kind =
            if (family != null) {
                checkNotNull(anim) { "a named fire family needs the npc's own anim" }
                DragonfireData.byFamily.getValue(family)
            } else {
                DragonfireData.families.getValue(checkNotNull(npc.type.internalName))
            }
        npc.anim(anim ?: DragonfireSeqs.breath)
        var delay = 1
        var defendDelay = 0
        // Vorkath's and Galvek's fires always fly (each its own projectile), next to the player too.
        if (unseen != null) {
            delay = unseen
        } else if (!kind.flies && NpcAttackChoosers.meleeReach(npc, target)) {
            npc.spotanim(DragonfireSpots.breath, height = BREATH_HEIGHT)
        } else {
            val (serverDelay, clientDelay) =
                worldRepo.projAnim(npc, target, projectile ?: DragonfireSpots.kbd_fire, projanims.magic_spell).durations
            delay = maxOf(1, serverDelay)
            defendDelay = clientDelay
        }
        val fire = projectile?.internalName
        val less = if (kind.vorkath && fire != null && fire in VorkathFire.LESSER) VorkathFire.LESS else 0
        val damage =
            when {
                kind.vorkath -> rollVorkathBreath(npc, target, random, accuracy, less, kind.vorkathCap)
                kind.galvek -> rollGalvekBreath(npc, target, random, accuracy)
                else -> rollBreath(kind, npc, target, random, accuracy)
            }
        target.queueHit(npc, delay, HitType.Typeless, damage)
        if (kind.flies && fire == VorkathFire.CORRUPTING) {
            // "Deactivates all prayers upon impact" (Vorkath's purple; Galvek's pink "disables prayers on impact"): as
            // the hit lands (its delay), not as it is breathed.
            val off = {
                if (target.isSlotAssigned) {
                    target.disablePrayers()
                    target.mes(VorkathFire.PRAYERS_OFF)
                }
            }
            if (delay <= 0) off() else worldQueues.add(delay) { off() }
        }
        // An anim's delay is at most 254 client cycles: a long flight (Galvek's from 21 tiles, 46 + 10 a tile) is capped
        // there, the hit's time and damage unchanged (it threw before, and the attack ended with no target).
        target.combatPlayDefendAnim(types.objs, minOf(defendDelay, MAX_DEFEND_DELAY))
        eventBus.publish(NpcAttackHitEvent(npc, target, HitType.Typeless, damage))
        return delay
    }

    public companion object {
        /** The largest delay an anim takes (the engine refuses one above it). */
        public const val MAX_DEFEND_DELAY: Int = 254
    }
}

/**
 * Vorkath's fire (Wiki "Dragonfire/Vorkath"): his table, which has a column for a player who won the accuracy roll and
 * one for the ancient wyvern shield; the messages are its legend's.
 */
private fun rollVorkathBreath(npc: Npc, target: Player, random: GameRandom, accuracy: AccuracyFormulae, less: Int, cap: Int): Int {
    val shield = DragonfireObjs.shields.any { invTotalWorn(target, it.id) > 0 }
    val wyvern = invTotalWorn(target, DragonfireObjs.wyvern_shield.id) > 0
    val magicPrayer = target.vars[varbits.protect_from_magic] == 1
    // rollMagicAccuracy is true when his roll passes: the player "failed the accuracy roll".
    val resisted = !accuracy.rollMagicAccuracy(npc, target, random)
    val max = maxOf(0, minOf(cap, VorkathFire.maxHit(shield, wyvern, magicPrayer, antifire(target), resisted)) - less)
    target.mes(if (resisted) "You manage to resist some of the dragon fire!" else "You're horribly burnt by the dragon fire!")
    return random.of(0..max)
}

/** Galvek's fire (Wiki "Dragonfire/Galvek"): his table by what the player wears and drank, the messages Vorkath's. */
private fun rollGalvekBreath(npc: Npc, target: Player, random: GameRandom, accuracy: AccuracyFormulae): Int {
    val shield = DragonfireObjs.shields.any { invTotalWorn(target, it.id) > 0 }
    val wyvern = invTotalWorn(target, DragonfireObjs.wyvern_shield.id) > 0
    val resisted = !accuracy.rollMagicAccuracy(npc, target, random)
    val max = GalvekFire.maxHit(shield, wyvern, antifire(target), resisted)
    target.mes(if (resisted) "You manage to resist some of the dragon fire!" else "You're horribly burnt by the dragon fire!")
    return random.of(0..max)
}

/**
 * Wiki: his max hits. Without a shield, by the accuracy roll (failed / resisted): unprotected [UNPROTECTED] (the infobox's
 * 121, the most his fire can do) / 42,
 * an antifire 51/27, a super antifire 46/22. With a shield, whatever the roll: an ancient wyvern shield 24, with an
 * antifire 9, with a super antifire 4; an anti-dragon shield 18, 3, 0. The table has no prayer rows: Protect from Magic
 * takes nothing off.
 */
public object GalvekFire {
    /**
     * The infobox's 121: the fire of a player with no shield, no antifire and a failed roll. Only this one; every
     * protected row ("Dragonfire/Galvek") is its own number, not derived from it.
     */
    public const val UNPROTECTED: Int = 121

    internal fun maxHit(shield: Boolean, wyvern: Boolean, antifire: Dragonfire.Antifire, resisted: Boolean): Int {
        val level =
            when (antifire) {
                Dragonfire.Antifire.None -> 0
                Dragonfire.Antifire.Regular -> 1
                Dragonfire.Antifire.Super -> 2
            }
        return when {
            shield -> intArrayOf(18, 3, 0)[level]
            wyvern -> intArrayOf(24, 9, 4)[level]
            resisted -> intArrayOf(42, 27, 22)[level]
            else -> intArrayOf(UNPROTECTED, 51, 46)[level]
        }
    }

    /** [maxHit] by flags (tests and tools). */
    public fun maxHit(shield: Boolean, wyvern: Boolean, regularAntifire: Boolean, superAntifire: Boolean, resisted: Boolean): Int =
        maxHit(
            shield,
            wyvern,
            when {
                superAntifire -> Dragonfire.Antifire.Super
                regularAntifire -> Dragonfire.Antifire.Regular
                else -> Dragonfire.Antifire.None
            },
            resisted,
        )
}

/** Wiki "Dragonfire/Vorkath": his max hits by what the player wears, prays and drank. */
public object VorkathFire {
    /** Wiki "Dragonfire": "The max hit is reduced by 5 for the green and purple dragonfire attacks" (their projectiles). */
    public const val LESS: Int = 5
    public const val CORRUPTING: String = "dragon_ranged_corrupting_attack"
    public val LESSER: Set<String> = setOf("dragon_ranged_venom_attack", CORRUPTING)
    /** Authored (the Wiki quotes no message for the purple fire's prayers going off). */
    public const val PRAYERS_OFF: String = "Your prayers have been disabled!"

    /**
     * Unprotected 80 (the player failed the accuracy roll) or 50 (won it); an antifire makes that 70/40, a super
     * antifire 60/30. Then whatever the roll: Protect from Magic 30, an ancient wyvern shield 25, an anti-dragon shield
     * 20; with an antifire 20/15/10, with a super antifire 10/5/0. A shield beats the prayer (shield + prayer = shield).
     */
    internal fun maxHit(shield: Boolean, wyvern: Boolean, prayer: Boolean, antifire: Dragonfire.Antifire, resisted: Boolean): Int {
        val level =
            when (antifire) {
                Dragonfire.Antifire.None -> 0
                Dragonfire.Antifire.Regular -> 1
                Dragonfire.Antifire.Super -> 2
            }
        return when {
            shield -> intArrayOf(20, 10, 0)[level]
            wyvern -> intArrayOf(25, 15, 5)[level]
            prayer -> intArrayOf(30, 20, 10)[level]
            resisted -> intArrayOf(50, 40, 30)[level]
            else -> intArrayOf(80, 70, 60)[level]
        }
    }

    /** [maxHit] by flags (tests and tools). */
    public fun maxHit(shield: Boolean, wyvern: Boolean, prayer: Boolean, regularAntifire: Boolean, superAntifire: Boolean, resisted: Boolean): Int =
        maxHit(
            shield,
            wyvern,
            prayer,
            when {
                superAntifire -> Dragonfire.Antifire.Super
                regularAntifire -> Dragonfire.Antifire.Regular
                else -> Dragonfire.Antifire.None
            },
            resisted,
        )
}

/** What a breath of [family] does to [target], by what they wear, pray and drank, and the message they get. */
private fun rollBreath(family: Dragonfire.Family, npc: Npc, target: Player, random: GameRandom, accuracy: AccuracyFormulae): Int {
    val shield = DragonfireObjs.shields.any { invTotalWorn(target, it.id) > 0 }
    val magicPrayer = target.vars[varbits.protect_from_magic] == 1
    val max = family.maxHit(shield, magicPrayer, antifire(target))
    val damage = random.of(0..max)
    // The roll is the breath's own accuracy: true when it lands, so the player resisted when it missed (as Vorkath's
    // and Galvek's above, rsmod-backlog#1213).
    val resisted = !accuracy.rollMagicAccuracy(npc, target, random)
    target.mes(
        if (resisted) {
            "You manage to resist some of the dragon fire!"
        } else {
            "You're horribly burnt by the dragon fire!"
        }
    )
    return damage
}

/** Antifire potion protection: the cache varbits herblore's antifires count down (also [BoltEffects]). */
internal fun antifire(target: Player): Dragonfire.Antifire =
    when {
        target.vars[DragonfireVarBits.super_antifire] > 0 -> Dragonfire.Antifire.Super
        target.vars[DragonfireVarBits.antifire] > 0 -> Dragonfire.Antifire.Regular
        else -> Dragonfire.Antifire.None
    }

private fun invTotalWorn(player: Player, obj: Int): Int =
    player.worn.objs.sumOf { if (it?.id == obj) it.count else 0 }

private const val BREATH_HEIGHT = 92

/** The King Black Dragon's four breaths (OSRS Wiki "Dragonfire/King Black Dragon"). */
public enum class KbdBreath(public val unprotected: String) {
    Fire("You're horribly burnt by the dragon's fiery breath!"),
    Toxic("You're badly scalded by the dragon's toxic breath!"),
    Ice("You're chilled to the bone by the dragon's icy breath!"),
    Shock("You're zapped by the dragon's shocking breath!");

    public companion object {
        /** The three special breaths (Wiki: "equally common"). */
        public val specials: List<KbdBreath> = listOf(Toxic, Ice, Shock)
    }

    /**
     * Max damage by protection, from the Wiki table. [shield] = anti-dragon shield / dragonfire
     * shield / ward; [wyvern] = ancient wyvern shield. Antifires do nothing against the special
     * (toxic, icy, shocking) breaths.
     */
    public fun maxHit(
        shield: Boolean,
        wyvern: Boolean,
        prayer: Boolean,
        regularAntifire: Boolean,
        superAntifire: Boolean,
    ): Int {
        if (this != Fire) {
            return when {
                shield -> 10
                wyvern -> 12
                prayer -> 15
                else -> 50
            }
        }
        return when {
            superAntifire -> 0
            shield && regularAntifire -> 0
            wyvern && regularAntifire -> 3
            shield -> 15
            wyvern -> 18
            prayer && regularAntifire -> 5
            prayer -> 20
            regularAntifire -> 50
            else -> 65
        }
    }
}

/** What dragonfire.tsv comes to, per npc. */
public object DragonfireRules {
    /** Whether [npc] has a fire that [DragonfireAttack] can use. */
    public fun breathes(npc: String): Boolean = rows[npc].let { it != null && it != "kbd" }

    /** The families named by a boss spec only, never by a row (Vorkath's, Galvek's). */
    private val VORKATH_FAMILIES = setOf("vorkath", "vorkath_quest", "galvek")

    /** npc to family name, in file order. */
    public val rows: Map<String, String>
        get() = DragonfireData.names

    /**
     * The highest hit of [npc]'s breath; the King Black Dragon's are in [KbdBreath]. Vorkath's: [VorkathFire] for a
     * player who failed the accuracy roll, without an ancient wyvern shield.
     */
    public fun maxHit(npc: String, shield: Boolean, prayer: Boolean, regularAntifire: Boolean, superAntifire: Boolean): Int =
        maxHitOf(DragonfireData.families.getValue(npc), shield, prayer, regularAntifire, superAntifire)

    /** The fire families by name (dragonfire.tsv's second column), also those no row names (Vorkath's). */
    public val familyNames: Set<String>
        get() = DragonfireData.byFamily.keys

    /** Whether the family [family] can be [DragonfireAttack]'s (the King Black Dragon's breaths can't). */
    public fun breathesFamily(family: String): Boolean = family in DragonfireData.byFamily && family != "kbd"

    /** [maxHit] for the family [family] by name: an npc whose spec names its fire (Vorkath, not in the table). */
    public fun familyMaxHit(family: String, shield: Boolean, prayer: Boolean, regularAntifire: Boolean, superAntifire: Boolean): Int =
        maxHitOf(DragonfireData.byFamily.getValue(family), shield, prayer, regularAntifire, superAntifire)

    /** Why a dragonfire.tsv row of [npc] naming [family] is refused at load; null: it is fine. */
    public fun rowProblem(npc: String, family: String): String? =
        when {
            family in VORKATH_FAMILIES -> "dragonfire.tsv: $npc: the $family family is named by a boss spec with its own anim, not by a row"
            family !in DragonfireData.byFamily -> "dragonfire.tsv: unknown family '$family' for $npc"
            else -> null
        }

    private fun maxHitOf(family: Dragonfire.Family, shield: Boolean, prayer: Boolean, regularAntifire: Boolean, superAntifire: Boolean): Int {
        val antifire =
            when {
                superAntifire -> Dragonfire.Antifire.Super
                regularAntifire -> Dragonfire.Antifire.Regular
                else -> Dragonfire.Antifire.None
            }
        if (family.vorkath) return minOf(family.vorkathCap, VorkathFire.maxHit(shield, wyvern = false, prayer, antifire, resisted = false))
        if (family.galvek) return GalvekFire.maxHit(shield, wyvern = false, antifire, resisted = false)
        return family.maxHit(shield, prayer, antifire)
    }
}

/** dragonfire.tsv, loaded once. */
internal object DragonfireData {
    private val CHROMATIC =
        Dragonfire.Family(
            unprotected = 50,
            shield = 5,
            magicPrayer = 10,
            shieldAndPrayer = 5,
            chance = 6,
        )
    private val METALLIC =
        Dragonfire.Family(
            unprotected = 50,
            shield = 5,
            magicPrayer = null,
            shieldAndPrayer = 5,
            chance = 4,
        )
    /**
     * Max hits live in [KbdBreath]. In melee range a breath 2 in 3 (Wiki "King Black Dragon/
     * Strategies", Mod Ash 4 Sep 2023: "if it's in melee range, it's got a 1/3 chance of doing
     * melee, 1/3 chance of doing fire and 1/3 of doing one of the ice/toxic/shocking attacks").
     * Before rsmod-backlog#17: 1 in 3 (an estimate), so melee 2/3. Breathing from range is not
     * built (he fights from melee range here).
     */
    private val KBD =
        Dragonfire.Family(
            unprotected = 65,
            shield = 15,
            magicPrayer = 20,
            shieldAndPrayer = 15,
            chance = 3,
            breaths = 2,
            kbd = true,
        )
    private val ELVARG =
        Dragonfire.Family(
            unprotected = 70,
            shield = 10,
            magicPrayer = 55,
            shieldAndPrayer = 7,
            chance = 3,
            drainsPrayer = true,
            withAntifire =
                Dragonfire.WithAntifire(unprotected = 55, shield = 7, magicPrayer = 40, shieldAndPrayer = 4),
        )

    /**
     * Dragon Slayer II's Vorkath (Wiki "Vorkath", its quest Infobox: dragonfire up to 72): the same table, no higher than
     * 72 (the quest's page gives the table's protected numbers, 20, 10, 10 and 0).
     */
    private val VORKATH_QUEST =
        Dragonfire.Family(
            unprotected = 72,
            shield = 20,
            magicPrayer = 30,
            shieldAndPrayer = 20,
            chance = 1,
            vorkath = true,
            vorkathCap = 72,
        )

    /** Galvek: his numbers are [GalvekFire]'s; these fields aren't read for him. */
    private val GALVEK =
        Dragonfire.Family(
            unprotected = GalvekFire.UNPROTECTED,
            shield = 18,
            magicPrayer = null,
            shieldAndPrayer = 18,
            chance = 1,
            galvek = true,
        )

    /** Vorkath: his numbers are [VorkathFire]'s; these fields aren't read for him. */
    private val VORKATH =
        Dragonfire.Family(
            unprotected = 80,
            shield = 20,
            magicPrayer = 30,
            shieldAndPrayer = 20,
            chance = 1,
            vorkath = true,
        )

    val names: Map<String, String> by lazy {
        val stream =
            checkNotNull(Dragonfire::class.java.getResourceAsStream("scripts/dragonfire.tsv")) {
                "dragonfire.tsv missing"
            }
        stream.bufferedReader().useLines { lines ->
            lines
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { it.split('\t') }
                .associate { (npc, family) -> npc to family }
        }
    }

    /** Every family by name; "vorkath" is named by his spec only (no row: he never breathes with the shared anim). */
    val byFamily: Map<String, Dragonfire.Family> by lazy {
        mapOf("chromatic" to CHROMATIC, "metallic" to METALLIC, "elvarg" to ELVARG, "kbd" to KBD, "vorkath" to VORKATH, "vorkath_quest" to VORKATH_QUEST, "galvek" to GALVEK)
    }

    val families: Map<String, Dragonfire.Family> by lazy {
        names.mapValues { (npc, family) ->
            DragonfireRules.rowProblem(npc, family)?.let(::error)
            byFamily.getValue(family)
        }
    }
}

internal object DragonfireNpcs : NpcReferences() {
    val byName: Map<String, NpcType> = DragonfireData.families.keys.associateWith { find(it) }
}

internal object DragonfireObjs : ObjReferences() {
    val shields =
        listOf(
            find("antidragonbreathshield"),
            find("dragonfire_shield"),
            find("dragonfire_shield_uncharged"),
            find("dragonfire_ward"),
            find("dragonfire_ward_uncharged"),
        )
    val wyvern_shield = find("wyvern_shield")
}

internal object DragonfireVarBits : VarBitReferences() {
    val antifire = find("antifire_potion")
    val super_antifire = find("super_antifire_potion")
}

internal object DragonfireSeqs : SeqReferences() {
    // dragon_firebreath_attack (86) is on skeleton 1090; every dragonfire npc (KBD, chromatic,
    // metallic, Elvarg) is the 1080 dragon rig, so it tore the model (Ryan, KBD breaths 2026-12-06).
    val breath = find("dragon_firebreath_all_attack")
}

internal object DragonfireSpots : SpotanimReferences() {
    val breath = find("firebreath_attack")
    val kbd_fire = find("dragon_ranged_fire_attack")
    val kbd_toxic = find("dragon_ranged_toxic_attack")
    val kbd_ice = find("dragon_ranged_ice_attack")
    val kbd_shock = find("dragon_ranged_lightning_attack")
}
