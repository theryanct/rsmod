package org.rsmod.content.bosses.toolkit

import org.rsmod.api.combat.DragonfireRules
import org.rsmod.api.player.hit.modifier.PlayerHitModifier
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.SpecAttack
import org.rsmod.content.bosses.spec.SpecForm
import org.rsmod.content.bosses.spec.SpecHitByItem
import org.rsmod.content.bosses.spec.SpecNpc
import org.rsmod.content.bosses.spec.SpecSpecial
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

/** The elements of the standard spellbook's combat spells; [kind]: what `hurt_by` calls their spells. */
public enum class SpellElement(internal val kind: String) {
    Air("air_spell"),
    Water("water_spell"),
    Earth("earth_spell"),
    Fire("fire_spell"),
}

/**
 * The plain rules of [BossSpecAttacks], with no game world: unit tests of a boss's spec use the same ones.
 * Every `roll` gives a number from 0 until its argument.
 */
public object BossAttackRules {
    /**
     * Whether the boss can use [attack] where he is; [close] = next to the player. [tiles]: how far away the player is
     * with nothing in between, which only an attack with a `melee_reach` asks for.
     */
    public fun reaches(attack: SpecAttack, close: Boolean, tiles: Int = tilesWhen(close)): Boolean {
        if (attack.meleeReach != null) return tiles <= attack.meleeReach
        val upClose = attack.style.startsWith("melee") || attack.range <= 1 || attack.distance == "near"
        return if (close) attack.distance != "far" else !upClose
    }

    /** Nobody measured: 1 next to the player, otherwise out of any `melee_reach`. */
    internal fun tilesWhen(close: Boolean): Int = if (close) 1 else Int.MAX_VALUE

    /**
     * A boss that is no `quest_boss` with a `melee_reach` attack (Araxxor): while one of the [usable] attacks with a
     * `melee_reach` reaches the player [tiles] off, his `distance = "far"` attacks wait (Strategies: "Magic or ranged
     * attacks will be used if the player is more than two tiles away"). Any other spec: [usable] as it is.
     */
    public fun farWaits(spec: BossSpec, usable: List<SpecAttack>, tiles: Int): List<SpecAttack> {
        if (spec.questBoss || spec.attacks.none { it.meleeReach != null }) return usable
        if (usable.none { it.meleeReach != null && tiles <= it.meleeReach }) return usable
        return usable.filter { it.distance != "far" }
    }

    /** Whether the boss uses [attack] against a player who [prays] against these (`melee`, `ranged`, `magic`). */
    public fun suits(attack: SpecAttack, prays: (String) -> Boolean): Boolean =
        (attack.whenPrayer == null || prays(attack.whenPrayer)) && (attack.unlessPrayer == null || !prays(attack.unlessPrayer))

    /**
     * The boss's next attack: by weight among the [attacks] that reach, or null if none does. With
     * [singleWithoutRoll] (BossSpec.singleWithoutRoll) a single one is taken without a roll.
     */
    public fun choose(
        attacks: List<SpecAttack>,
        singleWithoutRoll: Boolean,
        close: Boolean,
        tiles: Int = tilesWhen(close),
        roll: (Int) -> Int,
    ): SpecAttack? {
        val usable = attacks.filter { reaches(it, close, tiles) }
        if (usable.isEmpty()) return null
        if (singleWithoutRoll && usable.size == 1) return usable.single()
        var left = roll(usable.sumOf { it.weight.coerceAtLeast(1) })
        return usable.first {
            left -= it.weight.coerceAtLeast(1)
            left < 0
        }
    }

    /** `lands_one_in`; null = always, without a roll. */
    public fun lands(oneIn: Int?, roll: (Int) -> Int): Boolean = oneIn == null || roll(oneIn) == 0

    /**
     * A stat's [level] after a `stat_drain` with these [params]: `amount`, or `percent` of its [base] level, less;
     * not below 0. A level of `only_above` or less stays as it is, and with `unless_lowered` any that is below [base].
     * `percent_left`: that percent of [level] less. `down_to_percent`: what that percent of [base] is, unless it is lower already.
     */
    public fun afterDrain(level: Int, base: Int, params: Map<String, Any?>): Int {
        val onlyAbove = number(params, "only_above")
        if (onlyAbove != null && level <= onlyAbove) return level
        if (params["unless_lowered"] == true && level < base) return level
        number(params, "down_to_percent")?.let { return minOf(level, base * it / 100) }
        val share = base * (number(params, "percent") ?: 0) / 100 + level * (number(params, "percent_left") ?: 0) / 100
        return maxOf(0, level - (number(params, "amount") ?: 0) - share)
    }

    /**
     * The damage of a special that lands on tiles, from and to: `damage`, or, if lower, `damage_percent` of the player's
     * [hitpoints] level (whole hitpoints, rounded down); each end by itself. Null: it does none.
     */
    public fun damage(params: Map<String, Any?>, hitpoints: Int): IntRange? {
        val most = range(params, "damage") ?: return null
        val percent = range(params, "damage_percent") ?: return most
        return minOf(most.first, hitpoints * percent.first / 100)..minOf(most.last, hitpoints * percent.last / 100)
    }

    /** `[lo, hi]`, or null if it isn't that. */
    private fun range(params: Map<*, *>, key: String): IntRange? {
        val ends = (params[key] as? List<*>)?.map { (it as? Number)?.toInt() ?: return null } ?: return null
        return if (ends.size == 2 && ends[0] in 0..ends[1]) ends[0]..ends[1] else null
    }

    private fun number(params: Map<*, *>, key: String): Int? = (params[key] as? Number)?.toInt()

    /** [key]'s [value] says something: a name for a [NAME_KEYS] key, else a number above 0 (the effects read numbers). */
    private fun given(key: String, value: Any?): Boolean =
        if (key in NAME_KEYS) value is String && value.isNotBlank() else value is Number && value.toInt() > 0

    /** [NEEDS_ONE_OF] keys that hold a name. */
    private val NAME_KEYS = setOf("npc", "interface", "loc")

    /**
     * One hit of a `hits` effect; [delay] null = it lands with the projectile; [alwaysMax] = no roll, always [maxHit];
     * [accuracy] = it can miss, by the boss's accuracy against the player's defence; [throughPrayer] = no prayer weakens it.
     */
    public data class Hit(
        val type: HitType,
        val maxHit: Int,
        val delay: Int?,
        val alwaysMax: Boolean,
        val accuracy: Boolean = false,
        /** `against_magic_defence`: a ranged hit's accuracy rolls against the player's magic defence (magical ranged). */
        val againstMagicDefence: Boolean = false,
        /** `against_ranged_defence`: a magic hit's accuracy rolls against the player's ranged defence (ranged magic). */
        val againstRangedDefence: Boolean = false,
        val throughPrayer: Boolean = false,
        /** `prayer_blocks`: the share the protection prayer takes away; null = all of it. */
        val prayerBlocks: Int? = null,
        /** `prayer_at_landing`: the protection prayer counts as the hit lands (its `delay`), not as it is thrown. */
        val prayerAtLanding: Boolean = false,
        /** `unless_hidden`: as it lands (its `delay`), nothing if the boss can't see the player (a pillar between). */
        val unlessHidden: Boolean = false,
        /** `hidden_message`: told to a player it missed that way. */
        val hiddenMessage: String? = null,
        /**
         * `against`, for a typeless hit with [accuracy]: its accuracy rolls as his melee of this kind (`stab`, `slash`,
         * `crush`) against the player's defence of it; no prayer weakens it (the Moons of Peril's three hits: slash).
         */
        val against: String? = null,
        /**
         * `lands_if`: one of a listed boss's `hooks`; as the hit lands (its `delay`) his script says whether it does
         * ([BossHitLandsEvent]): the Moons of Peril's three hits only reach a player on Eyatlalli's glyph.
         */
        val landsIf: String? = null,
        /** `prayers_off`, with [unlessHidden]: a hit that lands (the player not hidden) turns their prayers off. */
        val prayersOff: Boolean = false,
        /** `min_hit`: a hit that gets through rolls from this up to [maxHit] (Robert the Strong's Strong Arrow, 50-60); 0 = from 0. */
        val minHit: Int = 0,
        /**
         * `current_hp_percent`: the hit is this share of the player's hitpoints as it is thrown (rounded down), without a
         * roll (the adamant dragon's Blood Forfeit: 20%).
         */
        val currentHpPercent: Int? = null,
    ) {
        /** How the hit meets the player's protection prayer. */
        public val modifier: PlayerHitModifier
            get() =
                when {
                    throughPrayer -> SpecialThroughPrayerHitModifier
                    prayerBlocks != null -> PartialPrayerHitModifier(prayerBlocks)
                    else -> SpecialStandardHitModifier
                }
    }

    /** `hurt_by`: whether an attack hurts a boss in this [form]. [spell]: the element of its spell, if it is one with an element. */
    public fun hurts(form: SpecForm, attack: HitType, spell: SpellElement?): Boolean = hurts(form.hurtBy, attack, spell)

    /** The same for the names in [hurtBy]: a form's, or those of a boss with one form. */
    public fun hurts(hurtBy: List<String>, attack: HitType, spell: SpellElement?): Boolean =
        hurtBy.any { kind ->
            when (kind) {
                "melee" -> attack == HitType.Melee
                "ranged" -> attack == HitType.Ranged
                "magic" -> attack == HitType.Magic
                "typeless" -> attack == HitType.Typeless
                else -> attack == HitType.Magic && spell != null && kind == spell.kind
            }
        }

    /**
     * The damage a hit of [attack] does to a boss with one form: all of it from the kinds in `hurt_by` (or from any
     * kind, without one), max(1, damage / `hurt_less_divisor`) from those in `hurt_less_by` when it is above 0 (Wiki,
     * Kraken: ranged), else 0.
     */
    public fun damage(npc: SpecNpc, attack: HitType, spell: SpellElement?, damage: Int): Int {
        if (npc.hurtBy.isEmpty() || hurts(npc.hurtBy, attack, spell)) return damage
        val divisor = npc.hurtLessDivisor ?: return 0
        if (damage <= 0 || !hurts(npc.hurtLessBy, attack, spell)) return 0
        return maxOf(1, damage / divisor)
    }

    /**
     * `flat_armour` ([armour]): what a hit of [type] for [damage] does to him. Wiki "Flat armour": it "modifies the
     * damage a target receives from successful melee and ranged attacks, through subtracting the flat armour value
     * from the attack's final damage roll"; "attacks that miss will still deal 0 damage"; magic, thralls, poison,
     * venom, burns and recoil are left alone. Only a player's melee and ranged hits are changed (thralls, poison and
     * recoil hit typeless). A queued hit doesn't carry its accuracy roll, so a hit above 0 counts as successful: a
     * successful roll of 0 stays 0 even against negative armour (rsmod-backlog engine gaps).
     */
    public fun armoured(armour: Int?, type: HitType, fromPlayer: Boolean, damage: Int): Int {
        if (armour == null || !fromPlayer || damage <= 0) return damage
        if (type != HitType.Melee && type != HitType.Ranged) return damage
        return maxOf(0, damage - armour)
    }

    /**
     * `chain` ([hits]): whether a hit lands, [roll] being its own accuracy roll. With [chain], once a hit before it
     * missed ([missedBefore]) it misses too, unrolled (the Moons of Peril: "Once the boss misses one of the hits, the
     * remaining hits in the stack will automatically miss", Wiki "Eclipse Moon").
     */
    public fun chainLands(chain: Boolean, missedBefore: Boolean, roll: () -> Boolean): Boolean = if (chain && missedBefore) false else roll()

    private fun flatArmourProblems(spec: BossSpec): List<String> {
        val problems = ArrayList<String>()
        val other = spec.questBoss || spec.npc.hurtBy.isNotEmpty() || spec.forms.isNotEmpty() || spec.npc.shieldedBy.isNotEmpty()
        spec.npc.flatArmour?.let { armour ->
            if (armour == 0) problems += "flat_armour 0 changes nothing: leave it out"
            if (other) problems += "flat_armour can't go with a quest_boss, hurt_by, [[forms]] or shielded_by: one rule for hits on him"
        }
        // `hit_hook`: which of his hooks it names is checked with his hooks (BossSpecAttacks.check).
        if (spec.npc.hitHookRaises && spec.npc.hitHook == null) problems += "hit_hook_raises is for a hit_hook: name his hook"
        if (spec.npc.hitHook != null && other) {
            problems += "hit_hook can't go with a quest_boss, hurt_by, [[forms]] or shielded_by: one rule for hits on him"
        }
        return problems
    }

    /** `prayer_switch` ([BossStreakPrayer]): a quest boss's, and his npc's one rule for hits on him. */
    private fun prayerSwitchProblems(spec: BossSpec): List<String> {
        val switch = spec.npc.prayerSwitch ?: return emptyList()
        val problems = ArrayList<String>()
        if (!spec.questBoss) problems += "prayer_switch needs a quest_boss: the boss engine doesn't read it"
        if (switch.inARow < 1) problems += "prayer_switch in_a_row is a number from 1"
        if (switch.say.any { it.isBlank() }) problems += "prayer_switch say has an empty line"
        if (switch.say.isNotEmpty() && switch.sayByStyle.isNotEmpty()) problems += "prayer_switch has say or say_by_style, not both"
        for ((style, line) in switch.sayByStyle) {
            if (style !in BossStreakPrayer.STYLES) problems += "prayer_switch say_by_style.$style is not one of ${BossStreakPrayer.STYLES.keys.joinToString()}"
            if (line.isBlank()) problems += "prayer_switch say_by_style.$style is an empty line"
        }
        val npc = spec.npc
        val other =
            listOfNotNull(
                "hurt_by".takeIf { npc.hurtBy.isNotEmpty() },
                "[[forms]]".takeIf { spec.forms.isNotEmpty() },
                "last_blow_back_to".takeIf { npc.lastBlowBackTo != null },
                "gives_up_at".takeIf { npc.givesUpAt != null },
                "hit_hook".takeIf { npc.hitHook != null },
                "flat_armour".takeIf { npc.flatArmour != null },
                "shielded_by".takeIf { npc.shieldedBy.isNotEmpty() },
                BossHitSpecials.HIT_FROM_AFAR.takeIf { spec.specials.any { onHitLanded(it) } },
            )
        if (other.isNotEmpty()) problems += "prayer_switch can't go with ${other.joinToString()}: one rule for hits on him"
        return problems
    }

    /**
     * `[[npc.hit_by_items]]`: what a player's hit on him does, [row] being the first row its item matched (null: none
     * did). [damage] is the hit as the player made it, after every bonus of theirs; this share of it, rounded down, is
     * what he takes. Nothing after it caps it at a max hit; the game takes at most the hitpoints he has left.
     */
    public fun itemDamage(npc: SpecNpc, row: SpecHitByItem?, damage: Int): Int {
        val percent = row?.percent ?: npc.hitOtherwisePercent ?: return damage
        if (damage <= 0) return damage
        return damage * percent / 100
    }

    /** `[[npc.hit_by_items]]` and `hit_otherwise_percent`: a quest boss's, and his npc's one rule for hits on him. */
    private fun hitByItemsProblems(spec: BossSpec): List<String> {
        val npc = spec.npc
        val otherwise = npc.hitOtherwisePercent
        if (npc.hitByItems.isEmpty()) {
            return if (otherwise != null) listOf("hit_otherwise_percent is for [[npc.hit_by_items]]: name the items") else emptyList()
        }
        val problems = ArrayList<String>()
        if (!spec.questBoss) problems += "hit_by_items needs a quest_boss: the boss engine doesn't read it"
        if (otherwise == null) {
            problems += "hit_by_items needs hit_otherwise_percent: what any other hit does (0: nothing else hurts him), written down"
        } else if (otherwise !in 0..MAX_OTHERWISE_PERCENT) {
            problems += "hit_otherwise_percent is from 0 to $MAX_OTHERWISE_PERCENT"
        }
        for ((i, row) in npc.hitByItems.withIndex()) {
            if (row.objs.isEmpty() || row.objs.any { it.isBlank() }) problems += "hit_by_items[$i] names no obj"
            if (row.slot !in ITEM_SLOTS) problems += "hit_by_items[$i] slot is one of $ITEM_SLOTS: ${row.slot}"
            if (row.percent !in 1..MAX_ITEM_PERCENT) problems += "hit_by_items[$i] percent is from 1 to $MAX_ITEM_PERCENT"
            if (row.percent == otherwise) problems += "hit_by_items[$i] percent is hit_otherwise_percent's: the row changes nothing"
        }
        val other =
            listOfNotNull(
                "hurt_by".takeIf { npc.hurtBy.isNotEmpty() },
                "[[forms]]".takeIf { spec.forms.isNotEmpty() },
                "prayer_switch".takeIf { npc.prayerSwitch != null },
                "last_blow_back_to".takeIf { npc.lastBlowBackTo != null },
                "gives_up_at".takeIf { npc.givesUpAt != null },
                "hit_hook".takeIf { npc.hitHook != null },
                "flat_armour".takeIf { npc.flatArmour != null },
                "shielded_by".takeIf { npc.shieldedBy.isNotEmpty() },
                BossHitSpecials.HIT_FROM_AFAR.takeIf { spec.specials.any { onHitLanded(it) } },
            )
        if (other.isNotEmpty()) problems += "hit_by_items can't go with ${other.joinToString()}: one rule for hits on him"
        return problems
    }

    private fun hurtLessProblems(npc: SpecNpc): List<String> {
        val problems = ArrayList<String>()
        val divisor = npc.hurtLessDivisor
        if (npc.hurtLessBy.isEmpty() != (divisor == null)) problems += "hurt_less_by and hurt_less_divisor need each other"
        if (npc.hurtLessBy.isEmpty()) return problems
        if (npc.hurtBy.isEmpty()) problems += "hurt_less_by needs hurt_by: without it every attack hurts him fully"
        val both = npc.hurtLessBy.intersect(npc.hurtBy.toSet())
        if (both.isNotEmpty()) problems += "hurt_less_by $both are in hurt_by too"
        if (divisor != null && divisor < 2) problems += "hurt_less_divisor is a number from 2"
        return problems
    }

    /** The form after the one that shows [npc]: the next in the spec, and the first after the last. */
    public fun nextForm(spec: BossSpec, npc: String): String {
        val ring = spec.forms.map { it.npc }
        return ring[(ring.indexOf(npc) + 1) % ring.size]
    }

    /** `form_damage`: the next form comes once [damage] has been dealt in the one he has. */
    public fun changesEarly(spec: BossSpec, damage: Int): Boolean = spec.npc.formDamage?.let { damage >= it } ?: false

    /** `from_afar`: how far away he attacks from. */
    internal fun rangeFromAfar(spec: BossSpec): Int = spec.attacks.filter { reaches(it, close = false) }.maxOf { it.range }

    /** The hits of a `hits` effect with these [params]: each has its [attack]'s style and max hit, unless it says otherwise. */
    public fun hits(attack: SpecAttack, params: Map<String, Any?>): List<Hit> =
        (params["hits"] as? List<*>).orEmpty().map {
            val hit = it as Map<*, *>
            val style = hit["style"] as? String ?: attack.style
            Hit(
                type = checkNotNull(hitType(style)) { "a hit can't be $style" },
                maxHit = (hit["max_hit"] as? Number)?.toInt() ?: attack.maxHit,
                delay = (hit["delay"] as? Number)?.toInt(),
                alwaysMax = hit["always_max"] == true,
                accuracy = hit["accuracy"] == true,
                againstMagicDefence = hit["against_magic_defence"] == true,
                againstRangedDefence = hit["against_ranged_defence"] == true,
                throughPrayer = hit["through_prayer"] == true,
                prayerBlocks = (hit["prayer_blocks"] as? Number)?.toInt(),
                prayerAtLanding = hit["prayer_at_landing"] == true,
                unlessHidden = hit["unless_hidden"] == true,
                hiddenMessage = hit["hidden_message"] as? String,
                against = hit["against"] as? String,
                landsIf = hit["lands_if"] as? String,
                prayersOff = hit["prayers_off"] == true,
                minHit = (hit["min_hit"] as? Number)?.toInt() ?: 0,
                currentHpPercent = (hit["current_hp_percent"] as? Number)?.toInt(),
            )
        }

    /** The hit type of an attack `style` (null for dragonfire). */
    public fun styleType(style: String): HitType? = hitType(style)

    /**
     * A plain attack of [type], or an attack whose special's `hits` count as his attack (`as_attack`) with a hit of it
     * (Duke Sucellus's icicles: their own 11, not his strength's 56): what `after_style` follows.
     */
    private fun hasAttackOfStyle(spec: BossSpec, type: HitType?): Boolean =
        spec.attacks.any { attack ->
            if (attack.special == null) return@any hitType(attack.style) == type
            val special = spec.specials.firstOrNull { it.name == attack.special } ?: return@any false
            special.effects.any { e ->
                e.effect == "hits" && e.params["as_attack"] == true && hits(attack, e.params).any { it.type == type }
            }
        }

    private fun hitType(style: String): HitType? =
        when {
            style.startsWith("melee") -> HitType.Melee
            style == "ranged" -> HitType.Ranged
            style == "magic" -> HitType.Magic
            style == "typeless" -> HitType.Typeless
            else -> null
        }

    /** Happens after an attack of the boss, by chance (`on_attack_percent`). */
    internal fun followsAttack(special: SpecSpecial): Boolean =
        "on_attack_percent" in special.trigger && special.effect != "pierce"

    /** What [spec] asks for that would silently do nothing. */
    public fun problems(spec: BossSpec): List<String> {
        val problems = ArrayList<String>()
        problems += everyoneProblems(spec)
        problems += phaseProblems(spec)
        // prayer_blocks: a share from 0 to 99, the same for every attack of a style that gives one (BossHitRulesScript
        // keys it by style). A plain attack of that style must give it; an attack that runs a special may leave it out,
        // as its special hits by its own params (Vardorvis's darts and axes).
        val blockShares = HashMap<HitType, MutableSet<Int>>()
        for (attack in spec.attacks) {
            val share = attack.prayerBlocks ?: continue
            val type = hitType(attack.style)
            if (share !in 0..99) problems += "attack ${attack.name}: prayer_blocks is a share from 0 to 99"
            if (type == null || type == HitType.Typeless) problems += "attack ${attack.name}: prayer_blocks needs a style a prayer protects from"
            else blockShares.getOrPut(type) { HashSet() } += share
        }
        for ((type, set) in blockShares) {
            if (set.size > 1) problems += "prayer_blocks: the $type attacks give different shares $set"
            if (spec.attacks.any { it.special == null && hitType(it.style) == type && it.prayerBlocks == null }) {
                problems += "prayer_blocks: every plain $type attack gives the same share (one has none)"
            }
        }
        for (special in spec.specials) {
            for (problem in problems(spec, special)) problems += "special ${special.name}: $problem"
            // BossMovesScript runs a quest_boss's lasting_pool only: any other of its effects would never happen.
            if (spec.questBoss) {
                for (e in special.effects.filter { it.effect in BossMovesScript.EFFECTS && it.effect != QUEST_BOSS_MOVE }) {
                    problems += "special ${special.name}: effect ${e.effect} needs the boss engine, which doesn't run a quest_boss (of its moves only $QUEST_BOSS_MOVE does)"
                }
            }
        }
        for (attack in spec.attacks) {
            val special = spec.specials.firstOrNull { it.name == attack.special }
            if (spec.questBoss && special?.immediate == false) {
                problems += "attack ${attack.name}: its special ${special.name} isn't immediate, and the boss engine doesn't run a quest_boss"
            }
            if (!reaches(attack, close = true) && !reaches(attack, close = false)) {
                problems += "attack ${attack.name}: can never be used (distance far needs a range above 1 and no melee style)"
            }
            val breathes = special?.effects?.any { it.effect == "dragonfire" } == true
            if (breathes && attack.style != "dragonfire") problems += "attack ${attack.name}: the effect dragonfire needs style dragonfire"
            // A fire named by family (an npc not in dragonfire.tsv) must not fall back to the shared dragon anim.
            val family = special?.effects?.firstOrNull { it.effect == "dragonfire" }?.params?.get("family")?.toString()
            if (family != null) {
                if (!DragonfireRules.breathesFamily(family)) {
                    problems += "attack ${attack.name}: unknown dragonfire family '$family'"
                } else if (attack.anim == null) {
                    problems += "attack ${attack.name}: a dragonfire family needs the attack's own anim"
                }
            }
            if (spec.questBoss && attack.style == "dragonfire" && !breathes) {
                problems += "attack ${attack.name}: style dragonfire needs a special with the effect dragonfire"
            }
            if (attack.missSpotanim != null && special?.effects?.any { it.effect == "hits" } != true) {
                problems += "attack ${attack.name}: miss_spotanim is for a special's hits"
            }
            // `impact_height`: only a special's `hits` read it, only without a projectile (with one it is always 124).
            attack.impactHeight?.let { height ->
                if (height < 0) problems += "attack ${attack.name}: impact_height is a number from 0"
                if (attack.projectile != null) problems += "attack ${attack.name}: impact_height is for an attack without a projectile"
                if (attack.impactSpotanim == null && attack.missSpotanim == null) problems += "attack ${attack.name}: impact_height needs an impact_spotanim or miss_spotanim"
                if (special?.effects?.any { it.effect == "hits" } != true) problems += "attack ${attack.name}: impact_height is for a special's hits"
            }
            // `cooldown_first` opens the fight inside this attack's own window: without one it would do nothing.
            if (attack.cooldownFirst && (attack.cooldownAttacks <= 0 || attack.special == null)) {
                problems += "attack ${attack.name}: cooldown_first needs a special and cooldown_attacks"
            }
        }
        if (spec.byDistance && spec.attacks.none { reaches(it, close = true) }) problems += "no attack for next to the player"
        if (spec.npc.fromAfar != null) problems += fromAfarProblems(spec)
        if (spec.npc.standsUntilMoved && spec.npc.fromAfar != BossAttackOrders.EVERY_ATTACK) {
            problems += "stands_until_moved needs from_afar = every_attack: he would stand there and do nothing"
        }
        for (attack in spec.attacks.filter { it.meleeReach != null }) problems += meleeReachProblems(spec, attack)
        problems += prayerProblems(spec)
        problems += targetedProblems(spec)
        problems += formProblems(spec)
        problems += lastBlowProblems(spec)
        problems += givesUpProblems(spec)
        if (spec.npc.hurtBy.isNotEmpty()) {
            if (spec.forms.isNotEmpty()) problems += "hurt_by under [npc] can't go with [[forms]], which have their own"
        }
        problems += hurtLessProblems(spec.npc)
        problems += shieldProblems(spec)
        problems += flatArmourProblems(spec)
        problems += prayerSwitchProblems(spec)
        problems += hitByItemsProblems(spec)
        problems += BossTravel.problems(spec)
        if (spec.startsItself && !spec.questBoss) problems += "starts_itself needs a quest_boss: the boss engine starts the others"
        spec.npc.sight?.let { tiles ->
            if (!spec.questBoss) problems += "sight needs a quest_boss: the boss engine doesn't read it"
            if (!spec.npc.aggressive) problems += "sight needs aggressive = true"
            if (tiles < 1) problems += "sight is a number of tiles from 1"
        }
        return problems
    }

    /**
     * `when_targeted`: a listed boss in an arena (who targets him is read among its players), and an attack for both
     * cases: targeted, and not (else he would stand idle). Not with `when_prayer`/`unless_prayer` on the same attack.
     */
    private fun targetedProblems(spec: BossSpec): List<String> {
        val with = spec.attacks.filter { it.whenTargeted != null }
        if (with.isEmpty()) return emptyList()
        val problems = ArrayList<String>()
        if (spec.questBoss || spec.arena.southWest == null) problems += "when_targeted needs an [arena] area (not a quest_boss)"
        for (targeted in listOf(true, false)) {
            if (spec.attacks.none { it.whenTargeted == null || it.whenTargeted == targeted }) {
                problems += "no attack while he is ${if (targeted) "" else "not "}targeted"
            }
        }
        for (a in with.filter { it.whenPrayer != null || it.unlessPrayer != null }) {
            problems += "attack ${a.name}: when_targeted goes without when_prayer and unless_prayer"
        }
        return problems
    }

    /** `when_prayer` and `unless_prayer`: whatever the player prays, he has an attack from where he has one at all. */
    private fun prayerProblems(spec: BossSpec): List<String> {
        if (spec.attacks.none { it.whenPrayer != null || it.unlessPrayer != null }) return emptyList()
        val problems = ArrayList<String>()
        for (close in listOf(true, false)) {
            val possible = spec.attacks.filter { reaches(it, close) }
            if (possible.isEmpty()) continue
            for (prayer in listOf(null) + PRAYERS) {
                if (possible.any { attack -> suits(attack) { it == prayer } }) continue
                problems += "no attack ${if (close) "next to the player" else "from afar"} against ${prayer?.let { "Protect from $it" } ?: "no prayer"}"
            }
        }
        for (attack in spec.attacks.filter { it.whenPrayer != null && it.whenPrayer == it.unlessPrayer }) {
            problems += "attack ${attack.name}: when_prayer and unless_prayer rule each other out"
        }
        return problems
    }

    private fun meleeReachProblems(spec: BossSpec, attack: SpecAttack): List<String> {
        val problems = ArrayList<String>()
        val reach = checkNotNull(attack.meleeReach)
        if (!attack.style.startsWith("melee")) problems += "melee_reach is for a melee style"
        if (reach < 1) problems += "melee_reach is a number from 1"
        if (attack.distance != null) problems += "melee_reach can't go with distance"
        // A quest boss's special runs by its own order; another boss's (Araxxor's cleave) is picked as an attack.
        if (spec.questBoss && attack.special != null) problems += "melee_reach can't go with a special on a quest_boss"
        // farWaits holds back his far attacks whenever this one reaches, also while such a special isn't due: he would
        // only walk up.
        val trigger = spec.specials.firstOrNull { it.name == attack.special }?.trigger.orEmpty()
        if ("every_attacks" in trigger || "between_attacks" in trigger) {
            problems += "melee_reach can't go with an every_attacks or between_attacks special: his far attacks would wait while it isn't due"
        }
        // 1 = beside him, diagonals too: he never has to stop further off than beside the player for it.
        if (reach < 2) return problems.map { "attack ${attack.name}: $it" }
        // Another boss stops as far off as his npc's attack range, which npc_hybrid.tsv (api/combat) gives.
        if (!spec.questBoss && spec.npc.main !in hybridNpcs) {
            problems += "melee_reach from 2 needs his npc_hybrid.tsv row (api/combat): without it he never stops that far off"
        }
        // A quest boss only stops next to the player without from_afar; another boss's chooser measures each tick.
        if (spec.questBoss && spec.npc.fromAfar != BossAttackOrders.EVERY_ATTACK) {
            problems += "melee_reach needs from_afar = every_attack: otherwise he only stops next to the player"
        } else if (spec.attacks.none { reaches(it, close = false) && it.range >= reach }) {
            problems += "melee_reach is further than he attacks from afar"
        }
        return problems.map { "attack ${attack.name}: $it" }
    }

    /** The npcs of api/combat's npc_hybrid.tsv (`hybrid <npc> <attack range>`), read from the classpath. */
    private val hybridNpcs: Set<String> by lazy {
        val input = checkNotNull(BossAttackRules::class.java.getResourceAsStream("/org/rsmod/api/combat/npc_hybrid.tsv")) { "npc_hybrid.tsv not found" }
        input.bufferedReader().use { it.readLines() }.filter { it.startsWith("hybrid\t") }.map { it.split('\t')[1] }.toSet()
    }

    /**
     * `shielded_by`: the engine's own rule for hits on him (one per npc), so not with another (`hurt_by`, `[[forms]]`, a
     * quest's), and never his own names (he would shield himself).
     */
    internal fun shieldProblems(spec: BossSpec): List<String> {
        val shields = spec.npc.shieldedBy
        if (shields.isEmpty()) return emptyList()
        val problems = ArrayList<String>()
        if (spec.questBoss) problems += "shielded_by can't go with a quest_boss: the quest has the rule for hits on him"
        if (spec.npc.hurtBy.isNotEmpty() || spec.forms.isNotEmpty()) {
            problems += "shielded_by can't go with hurt_by or [[forms]]: one rule for hits on him"
        }
        if (shields.any { it in spec.npc.names }) problems += "shielded_by names the boss himself"
        if (shields.distinct() != shields) problems += "shielded_by names an npc twice"
        return problems
    }

    private fun lastBlowProblems(spec: BossSpec): List<String> {
        val back = spec.npc.lastBlowBackTo ?: return emptyList()
        val problems = ArrayList<String>()
        val full = (spec.normal["hitpoints"] as? Number)?.toInt()
        if (!spec.questBoss) problems += "last_blow_back_to needs a quest_boss: the boss engine doesn't read it"
        if (back < 1 || (full != null && back > full)) problems += "last_blow_back_to is a number from 1 to his hitpoints"
        if (spec.forms.isNotEmpty()) problems += "last_blow_back_to can't go with [[forms]]"
        return problems
    }

    private fun givesUpProblems(spec: BossSpec): List<String> {
        val at = spec.npc.givesUpAt ?: return emptyList()
        val problems = ArrayList<String>()
        val full = (spec.normal["hitpoints"] as? Number)?.toInt()
        if (!spec.questBoss) problems += "gives_up_at needs a quest_boss: the boss engine doesn't read it"
        if (at < 1 || (full != null && at >= full)) problems += "gives_up_at is a number from 1 to below his hitpoints"
        if (spec.forms.isNotEmpty()) problems += "gives_up_at can't go with [[forms]]"
        if (spec.npc.lastBlowBackTo != null) problems += "gives_up_at can't go with last_blow_back_to"
        return problems
    }

    private fun formProblems(spec: BossSpec): List<String> {
        val problems = ArrayList<String>()
        val ticks = spec.npc.formTicks
        val damage = spec.npc.formDamage
        val ring = spec.forms.map { it.npc }
        val chosen = spec.npc.formsChosenBy != null
        if (ring.isEmpty()) {
            if (ticks != null || damage != null) problems += "form_ticks and form_damage need [[forms]]"
            if (chosen) problems += "forms_chosen_by needs [[forms]]"
            return problems
        }
        if (!spec.questBoss) problems += "[[forms]] need a quest_boss: the boss engine doesn't read them"
        if (ring.distinct().size < 2) problems += "[[forms]] need at least two"
        if (ring.distinct() != ring) problems += "[[forms]] name an npc twice"
        if (ring.first() != spec.npc.main) problems += "the first of the [[forms]] has to be main"
        if (chosen) {
            if (ticks != null || damage != null) problems += "forms_chosen_by can't go with form_ticks or form_damage: the quest says which form"
            // Each form is its own npc, which the quest spawns: the engine's attacks and hooks need them all.
            if (spec.npc.spawnsAs.toSet() != ring.drop(1).toSet()) problems += "forms_chosen_by: spawns_as names the [[forms]] after main, and only them"
        } else if (ticks == null && damage == null) {
            problems += "[[forms]] never change without form_ticks or form_damage"
        }
        if (listOfNotNull(ticks, damage).any { it < 1 }) problems += "form_ticks and form_damage are numbers from 1"
        for (form in spec.forms) {
            if (form.hitHealsFull) {
                if (!chosen) problems += "form ${form.npc}: hit_heals_full needs forms_chosen_by"
                if (form.hurtBy.isNotEmpty()) problems += "form ${form.npc}: hit_heals_full can't go with hurt_by: nothing hurts it"
            } else if (form.hurtBy.isEmpty()) {
                problems += "form ${form.npc}: nothing hurts it (hurt_by)"
            }
            if (form.say.isNotEmpty() && !form.hitHealsFull) problems += "form ${form.npc}: say needs hit_heals_full"
            if (form.say.any { it.isBlank() }) problems += "form ${form.npc}: say has an empty line"
        }
        if (spec.npc.variants.isNotEmpty()) problems += "variants can't go with [[forms]], which name them all"
        // Its orders come with the npc's timer, under the npc he is spawned as.
        if (spec.npc.fromAfar != null) problems += "from_afar can't go with [[forms]]"
        for (attack in spec.attacks.filter { it.whenForm != null && it.whenForm !in ring }) {
            problems += "attack ${attack.name}: when names none of the [[forms]]"
        }
        return problems
    }

    private fun fromAfarProblems(spec: BossSpec): List<String> {
        val problems = ArrayList<String>()
        val far = spec.attacks.filter { reaches(it, close = false) }
        if (!spec.questBoss) problems += "from_afar needs a quest_boss: the boss engine doesn't read it"
        if (far.isEmpty()) problems += "from_afar, but no attack reaches from afar"
        if (far.map { it.range }.distinct().size > 1) problems += "from_afar needs one range for all attacks from afar"
        if (spec.npc.fromAfar == BossAttackOrders.ONCE) {
            // Only these tell when the attack is done.
            for (attack in far.filter { it.special == null }) problems += "attack ${attack.name}: from_afar once needs an immediate special"
        }
        // He would stop to attack, have nothing to attack with, and stay there.
        if (spec.attacks.any { it.cooldownAttacks > 0 }) problems += "from_afar can't go with cooldown_attacks"
        for (attack in far) {
            val skips = spec.specials.any { it.name == attack.special && it.params["skip_if_inv_full"] == true }
            if (attack.whenForm != null || skips) problems += "attack ${attack.name}: from_afar needs attacks that are always possible"
        }
        return problems
    }

    private fun problems(spec: BossSpec, special: SpecSpecial): List<String> {
        val problems = ArrayList<String>()
        val names = special.effects.map { it.effect }
        for (effect in special.effects) {
            val unknown = effect.params.keys - (PARAMS[effect.effect] ?: continue)
            if (unknown.isNotEmpty()) problems += "effect ${effect.effect} has no param $unknown"
            effect.params["unless_prayer"]?.let { prayers ->
                if (prayers !is List<*> || prayers.isEmpty() || prayers.any { it !in PROTECTION_STYLES }) {
                    problems += "effect ${effect.effect}: unless_prayer is a list of ${PROTECTION_STYLES.joinToString()}"
                }
            }
            if (effect.effect == "aoe_target") problems += AoeTarget.problems(effect.params).map { "effect aoe_target: $it" }
            val needed = NEEDS_ONE_OF[effect.effect].orEmpty()
            // A number above 0, or for a name key (sweeping_hazards' and gaze's npc, the qte's interface) a name.
            if (needed.isNotEmpty() && needed.none { given(it, effect.params[it]) }) {
                problems += "effect ${effect.effect} does nothing without ${needed.joinToString(" or ")}"
            }
        }
        val countOnly = special.trigger.keys.filter { it in EVERY_ATTACKS_ONLY }
        if (countOnly.isNotEmpty() && EVERY_ATTACKS !in special.trigger) problems += "trigger $countOnly needs every_attacks"
        if (NOT_IN in special.trigger && BETWEEN_ATTACKS !in special.trigger) problems += "trigger not_in needs between_attacks"
        // first_after is also after_attacks' and cycle's own key.
        val delayed = "after_attacks" in special.trigger || "cycle" in special.trigger
        val betweenOnly = special.trigger.keys.filter { it in BETWEEN_ONLY && !(it == FIRST_AFTER && delayed) }
        if (betweenOnly.isNotEmpty() && BETWEEN_ATTACKS !in special.trigger) problems += "trigger ${betweenOnly.sorted()} needs between_attacks"
        if (AFTER_STYLE in special.trigger) {
            val style = special.trigger[AFTER_STYLE] as? String
            if ("on_attack_percent" !in special.trigger) problems += "trigger after_style needs on_attack_percent"
            if (special.effects.any { it.effect == "pierce" }) problems += "after_style can't go with pierce: it changes the hit of every style"
            if (style !in STYLE_HITS) {
                problems += "after_style is melee, ranged or magic"
            } else if (!hasAttackOfStyle(spec, STYLE_HITS[style])) {
                problems += "after_style $style, but he has no $style attack (plain, or a special's as_attack hits)"
            }
        }
        when {
            EVERY_ATTACKS in special.trigger -> problems += everyAttacksProblems(spec, special)
            BETWEEN_ATTACKS in special.trigger -> problems += betweenProblems(spec, special)
            special.immediate -> {
                // heal_by_damage: by what the special's own hits dealt (immediateHealProblems).
                problems += names.filter { it !in IMMEDIATE_EFFECTS && it != HEAL_BY_DAMAGE }.map { "effect $it can't be immediate" }
                if (special.trigger.keys != setOf("passive")) problems += "immediate needs trigger = { passive = true }"
                if (special.telegraphTicks > 0 || special.telegraphAnim != null) problems += "immediate can't be announced (use the attack's anim)"
                if (special.unlessWorn.isNotEmpty()) problems += "unless_worn needs on_attack_percent"
                val attacks = spec.attacks.filter { it.special == special.name }
                if (attacks.isEmpty()) problems += "immediate, but no attack names it"
                for (effect in special.effects.filter { it.effect == "hits" }) {
                    for (attack in attacks) {
                        problems += hitProblems(attack, effect.params)
                    }
                }
                problems += immediateHealProblems(special)
            }
            SCENE_TICKS in special.trigger -> problems += sceneProblems(spec, special)
            spec.questBoss && EVERY_TICKS in special.trigger -> problems += besideProblems(spec, special)
            onHitLanded(special) -> problems += hitLandedProblems(spec, special)
            followsAttack(special) -> {
                problems += names.filter { it !in FOLLOWING_EFFECTS }.map { "effect $it can't follow an attack" }
                if (spec.questBoss) {
                    val engineOnly = special.trigger.keys - FOLLOWING_TRIGGERS
                    if (engineOnly.isNotEmpty()) problems += "trigger $engineOnly needs the boss engine, which doesn't run a quest_boss"
                    if (special.telegraphTicks > 0 || special.telegraphAnim != null || special.telegraphText != null) {
                        problems += "an effect that follows an attack can't be announced"
                    }
                }
            }
            else -> {
                if (spec.questBoss && "after_attacks" in special.trigger) {
                    problems += delayedProblems(spec, special)
                } else if (spec.questBoss) {
                    problems += "needs the boss engine, which doesn't run a quest_boss: use immediate, on_attack_percent or after_attacks"
                }
                if (names.size != 1) problems += "several effects need immediate or on_attack_percent"
                problems += names.filter { it in NEW_WITH_ATTACKS }.map { "effect $it needs immediate or on_attack_percent" }
                if (special.unlessWorn.isNotEmpty()) problems += "unless_worn needs on_attack_percent"
            }
        }
        return problems
    }

    /**
     * A special on fixed attacks of the fight ([BossSpecAttacks]: `every_attacks = N`, due on the attack whose number
     * counted from 1 has `n % N == at`), gated by `hp_below`, one per attack by `priority`, `skip_percent` a normal
     * attack instead. It is the attack its one `[[attacks]]` entry names.
     */
    private fun everyAttacksProblems(spec: BossSpec, special: SpecSpecial): List<String> {
        val problems = ArrayList<String>()
        val trigger = special.trigger
        val every = number(trigger, EVERY_ATTACKS)
        if (every == null || every < 1) problems += "every_attacks is a number from 1"
        val at = number(trigger, AT) ?: 0
        if (at < 0 || (every != null && at >= every)) problems += "at is from 0 to every_attacks - 1"
        val other = trigger.keys - EVERY_ATTACKS_ONLY - EVERY_ATTACKS
        if (other.isNotEmpty()) problems += "trigger $other can't go with every_attacks"
        if (HP_BELOW in trigger) {
            val below = number(trigger, HP_BELOW) ?: 0
            val hp = (spec.normal["hitpoints"] as? Number)?.toInt() ?: 0
            if (below < 1 || below > hp) problems += "hp_below is from 1 to his hitpoints ($hp)"
        }
        if (SKIP_PERCENT in trigger && (number(trigger, SKIP_PERCENT) ?: -1) !in 0..100) problems += "skip_percent is from 0 to 100"
        if (PRIORITY in trigger && trigger[PRIORITY] !is Number) problems += "priority is a number"
        val counted = spec.specials.filter { EVERY_ATTACKS in it.trigger }
        if (counted.map { number(it.trigger, PRIORITY) ?: 0 }.toSet().size < counted.size) {
            problems += "every_attacks specials need different priorities: one fires when several are due"
        }
        if (spec.questBoss) problems += "every_attacks needs the boss engine, which doesn't run a quest_boss"
        if (SPEC_ATTACKS !in spec.hooks) problems += "every_attacks needs the spec_attacks hook: it is one of his attacks"
        if (spec.forms.isNotEmpty()) problems += "every_attacks can't go with [[forms]]"
        if (spec.specials.any { "after_attacks" in it.trigger }) problems += "every_attacks can't go with after_attacks: one count each"
        if (special.unlessWorn.isNotEmpty()) problems += "unless_worn needs on_attack_percent"
        val attacks = spec.attacks.filter { it.special == special.name }
        if (attacks.size != 1) problems += "every_attacks needs exactly one attack that names it (${attacks.size})"
        val names = special.effects.map { it.effect }
        if (special.immediate) {
            problems += names.filter { it !in IMMEDIATE_EFFECTS }.map { "effect $it can't be immediate" }
            if (special.telegraphTicks > 0 || special.telegraphAnim != null) problems += "immediate can't be announced (use the attack's anim)"
            for (effect in special.effects.filter { it.effect == "hits" }) {
                for (attack in attacks) problems += hitProblems(attack, effect.params)
            }
        } else {
            if (names.size != 1) problems += "several effects need immediate"
            problems += names.filter { it in NEW_WITH_ATTACKS }.map { "effect $it needs immediate" }
        }
        return problems
    }

    /**
     * A special after a count of plain attacks ([BossSpecAttacks.dueBetween]: `between_attacks = [lo, hi]`, rolled again
     * after each, the first at random, then each in turn), passed over while the target stands in its `not_in` box. It is
     * the attack its one `[[attacks]]` entry names, and all of them share one count.
     */
    private fun betweenProblems(spec: BossSpec, special: SpecSpecial): List<String> {
        val problems = ArrayList<String>()
        val trigger = special.trigger
        val range = (trigger[BETWEEN_ATTACKS] as? List<*>)?.map { (it as? Number)?.toInt() }
        if (range == null || range.size != 2 || range.any { it == null } || range[0]!! < 1 || range[1]!! < range[0]!!) {
            problems += "between_attacks is [lo, hi], from 1"
        }
        val other = trigger.keys - BETWEEN_ATTACKS - NOT_IN - BETWEEN_ONLY
        if (other.isNotEmpty()) problems += "trigger $other can't go with between_attacks"
        if (NOT_IN in trigger && box(trigger[NOT_IN]) == null) problems += "not_in is [[x1, z1], [x2, z2]], south-west first"
        // `group`: specials of one group share a count; each group counts the plain attacks on its own (Duke Sucellus:
        // his gaze and his gas flare). No group: the one shared count, as before.
        if (GROUP in trigger && (trigger[GROUP] as? String).isNullOrBlank()) problems += "group is a name"
        val shared = spec.specials.filter { BETWEEN_ATTACKS in it.trigger && it.trigger[GROUP] == trigger[GROUP] }
        val sameCount = listOf(BETWEEN_ATTACKS, FIRST_AFTER, BY_HP)
        if (shared.distinctBy { s -> sameCount.map { s.trigger[it] } }.size > 1) {
            problems += "all between_attacks specials of a group need the same count, first_after and by_hp: they share one"
        }
        if (shared.all { NOT_IN in it.trigger }) problems += "every between_attacks special of a group has a not_in: one has to be always open"
        if (FIRST_AFTER in trigger && (number(trigger, FIRST_AFTER) ?: 0) < 1) problems += "first_after is a number from 1"
        if (BY_HP in trigger && betweenByHp(trigger[BY_HP]) == null) {
            problems += "by_hp is [[percent, count], ..]: percents from 99 down to 1, each lower than the last, counts from 1"
        }
        if (NOT_AFTER in trigger) {
            val after = (trigger[NOT_AFTER] as? List<*>)?.map { it as? String }
            val known = spec.specials.filter { BETWEEN_ATTACKS in it.trigger }.map { it.name }
            if (after.isNullOrEmpty() || after.any { it == null || it !in known }) problems += "not_after names between_attacks specials of this boss"
            if (after != null && special.name in after) problems += "not_after can't name the special itself"
            if (after != null && shared.any { it.name in after }) problems += "not_after names a special of its own group, which never comes straight after anyway"
        }
        if (spec.questBoss) problems += "between_attacks needs the boss engine, which doesn't run a quest_boss"
        if (SPEC_ATTACKS !in spec.hooks) problems += "between_attacks needs the spec_attacks hook: it is one of his attacks"
        if (spec.forms.isNotEmpty()) problems += "between_attacks can't go with [[forms]]"
        if (spec.specials.any { EVERY_ATTACKS in it.trigger || "after_attacks" in it.trigger }) {
            problems += "between_attacks can't go with every_attacks or after_attacks: one count each"
        }
        if (!special.immediate) problems += "between_attacks needs immediate: the special is his attack"
        if (special.unlessWorn.isNotEmpty()) problems += "unless_worn needs on_attack_percent"
        val attacks = spec.attacks.filter { it.special == special.name }
        if (attacks.size != 1) problems += "between_attacks needs exactly one attack that names it (${attacks.size})"
        problems += special.effects.map { it.effect }.filter { it !in IMMEDIATE_EFFECTS }.map { "effect $it can't be immediate" }
        if (special.telegraphTicks > 0 || special.telegraphAnim != null) problems += "immediate can't be announced (use the attack's anim)"
        for (effect in special.effects.filter { it.effect == "hits" }) {
            for (attack in attacks) problems += hitProblems(attack, effect.params)
        }
        return problems
    }

    /**
     * between_attacks' `by_hp`: [[percent, count], ..], highest percent first: below that share of his hitpoints the
     * count is that many plain attacks. Null if it isn't one.
     */
    internal fun betweenByHp(value: Any?): List<Pair<Int, Int>>? {
        val rows = (value as? List<*>)?.map { r -> (r as? List<*>)?.map { (it as? Number)?.toInt() ?: return null } ?: return null } ?: return null
        if (rows.isEmpty() || rows.any { it.size != 2 || it[0] !in 1..99 || it[1] < 1 }) return null
        if (rows.zipWithNext().any { (a, b) -> b[0] >= a[0] }) return null
        return rows.map { it[0] to it[1] }
    }

    /** `not_in`'s box: [[x1, z1], [x2, z2]], south-west corner first; null if it isn't one. */
    private fun box(value: Any?): Pair<Pair<Int, Int>, Pair<Int, Int>>? {
        val corners = (value as? List<*>)?.map { c -> (c as? List<*>)?.map { (it as? Number)?.toInt() ?: return null } ?: return null } ?: return null
        if (corners.size != 2 || corners.any { it.size != 2 }) return null
        val (sw, ne) = corners
        if (sw[0] > ne[0] || sw[1] > ne[1]) return null
        return (sw[0] to sw[1]) to (ne[0] to ne[1])
    }

    /** Whether [coords] is in `not_in`'s box ([value]; null: no box, never). Any level. */
    public fun inBox(value: Any?, coords: CoordGrid): Boolean {
        val (sw, ne) = box(value) ?: return false
        return coords.x in sw.first..ne.first && coords.z in sw.second..ne.second
    }

    /**
     * `[[phases]]` ([BossSpecAttacks.allowedAttacks]): each below a share of his hitpoints, from 1 to 99, highest first,
     * none twice; `attacks` names his own attacks; `on_enter` a hook (its owner registers it, [BossSpecAttacks.check]).
     * `transform` isn't built: no boss needs it yet.
     */
    internal fun phaseProblems(spec: BossSpec): List<String> {
        if (spec.phases.isEmpty()) return emptyList()
        val problems = ArrayList<String>()
        if (SPEC_ATTACKS !in spec.hooks) problems += "[[phases]] need the spec_attacks hook: they choose his attacks"
        if (spec.forms.isNotEmpty()) problems += "[[phases]] can't go with [[forms]]"
        val names = spec.attacks.map { it.name }.toSet()
        var last = 100
        for ((i, phase) in spec.phases.withIndex()) {
            val below = (phase["below_hp_percent"] as? Number)?.toInt()
            // Only the first may leave it out: his first phase, above every threshold.
            if (below == null && i == 0 && "below_hp_percent" !in phase) {
                if (spec.phases.size == 1) problems += "phase 1: a first phase without below_hp_percent needs a phase after it"
            } else if (below == null || below !in 1..99) problems += "phase ${i + 1}: below_hp_percent is from 1 to 99"
            else if (below >= last) problems += "phase ${i + 1}: below_hp_percent goes down from phase to phase"
            if (below != null) last = below
            if ("transform" in phase) problems += "phase ${i + 1}: transform is not built yet"
            val attacks = phase["attacks"]
            if (attacks != null) {
                val list = (attacks as? List<*>)?.map { it as? String }
                if (list == null || list.any { it == null }) problems += "phase ${i + 1}: attacks is a list of attack names"
                else {
                    list.filter { it !in names }.mapTo(problems) { "phase ${i + 1}: no attack '$it'" }
                    if (list.isEmpty()) problems += "phase ${i + 1}: attacks is empty (leave it out for all of them)"
                }
            }
            if ("on_enter" in phase && phase["on_enter"] !is String) problems += "phase ${i + 1}: on_enter is a hook's name"
            problems += phaseAtProblems(spec, i, phase)
            // `reset_defence`: his Defence back to its base as he enters the phase. A first phase without a threshold starts the fight, at his own Defence.
            if ("reset_defence" in phase) {
                when {
                    phase["reset_defence"] != true -> problems += "phase ${i + 1}: reset_defence is true or left out"
                    i == 0 && "below_hp_percent" !in phase -> problems += "phase 1: reset_defence on his first phase changes nothing (a fight starts at his own Defence)"
                }
            }
            // `speed`: his plain attacks in the phase take it instead of their own (faster or slower); specials keep theirs.
            if ("speed" in phase) {
                val speed = (phase["speed"] as? Number)?.toInt()
                val inPhase = (attacks as? List<*>)?.toSet()
                val plain = spec.attacks.filter { it.special == null && (inPhase == null || it.name in inPhase) }
                when {
                    speed == null || speed < 1 -> problems += "phase ${i + 1}: speed is a number of ticks from 1"
                    plain.isEmpty() -> problems += "phase ${i + 1}: speed, but no plain attack in the phase (a special keeps its own)"
                    plain.all { it.speed == speed } -> problems += "phase ${i + 1}: speed $speed is his attacks' own: it changes nothing"
                }
            }
        }
        return problems
    }

    /**
     * `at` of phase [i]: `[x, z, level]`, his south-west tile as he enters it. It needs an arena, and his footprint
     * ([SpecNpc.size]) must touch the arena's box: he fights the players in it.
     */
    private fun phaseAtProblems(spec: BossSpec, i: Int, phase: Map<String, Any?>): List<String> {
        if ("at" !in phase) return emptyList()
        val at = (phase["at"] as? List<*>)?.map { it as? Number }
        if (at == null || at.size != 3 || at.any { it == null }) return listOf("phase ${i + 1}: at is [x, z, level]")
        val (x, z, level) = at.map { checkNotNull(it).toInt() }
        val sw = spec.arena.southWest
        val ne = spec.arena.northEast
        if (sw == null || ne == null) return listOf("phase ${i + 1}: at needs an [arena] area")
        val size = spec.npc.size.coerceAtLeast(1)
        val touches = level == sw.level && x <= ne.x && x + size - 1 >= sw.x && z <= ne.z && z + size - 1 >= sw.z
        return if (touches) emptyList() else listOf("phase ${i + 1}: at puts none of his tiles in the arena")
    }

    /** A special that the quest starts itself (`QuestBossFight.scene`). */
    private fun sceneProblems(spec: BossSpec, special: SpecSpecial): List<String> {
        val problems = ArrayList<String>()
        val ticks = number(special.trigger, SCENE_TICKS) ?: -1
        if (!spec.questBoss) problems += "scene_ticks needs a quest_boss: the boss engine has no scenes"
        if (ticks < 0) problems += "scene_ticks is a number from 0"
        if (special.trigger.size > 1) problems += "scene_ticks can't go with another trigger"
        if (special.telegraphTicks > 0 || special.telegraphText != null) problems += "a scene can't be announced (the quest can)"
        if (special.unlessWorn.isNotEmpty()) problems += "unless_worn needs on_attack_percent"
        if (spec.attacks.any { it.special == special.name }) problems += "a scene can't be an attack too"
        for (effect in special.effects) {
            if (effect.effect !in IMMEDIATE_EFFECTS || effect.effect == "dragonfire") problems += "effect ${effect.effect} can't be in a scene"
            if (effect.effect != "hits") continue
            problems += hitProblems(sceneAttack(special), effect.params)
            val hits = hits(sceneAttack(special), effect.params)
            if (hits.any { (it.delay ?: 0) > ticks }) problems += "a hit lands after the scene"
            if (hits.any { (it.delay ?: 0) < 1 }) problems += "a scene's hit needs a delay from 1"
            if ("lands_one_in" in effect.params || "as_attack" in effect.params || hits.any { it.accuracy }) problems += "a scene's hits just land"
            if (EVERYONE_IN_ARENA in effect.params) problems += "a scene's hits are the player's own: no $EVERYONE_IN_ARENA"
        }
        return problems
    }

    /** A special for as long as he fights next to the player ([BossSpecAttacks.beside]). */
    private fun besideProblems(spec: BossSpec, special: SpecSpecial): List<String> {
        val problems = ArrayList<String>()
        if ((number(special.trigger, EVERY_TICKS) ?: 0) < 1) problems += "every_ticks is a number from 1"
        if (special.trigger.size > 1) problems += "every_ticks can't go with another trigger"
        if (special.telegraphTicks > 0 || special.telegraphAnim != null || special.telegraphText != null) problems += "every_ticks can't be announced"
        if (special.unlessWorn.isNotEmpty()) problems += "unless_worn needs on_attack_percent"
        if (spec.attacks.any { it.special == special.name }) problems += "every_ticks can't be an attack too"
        // His timer comes under the npc he is spawned as.
        if (spec.forms.isNotEmpty()) problems += "every_ticks can't go with [[forms]]"
        special.effects.filter { it.effect !in BESIDE_EFFECTS }.mapTo(problems) { "effect ${it.effect} can't come every_ticks" }
        return problems
    }

    /** A special that comes as a player's hit lands on him ([BossHitSpecials]). */
    internal fun onHitLanded(special: SpecSpecial): Boolean = BossHitSpecials.HIT_FROM_AFAR in special.trigger

    private fun hitLandedProblems(spec: BossSpec, special: SpecSpecial): List<String> {
        val problems = ArrayList<String>()
        val key = BossHitSpecials.HIT_FROM_AFAR
        if (!spec.questBoss) problems += "$key needs a quest_boss: the boss engine doesn't read it"
        if (special.trigger.size > 1) problems += "$key can't go with another trigger"
        if ((number(special.trigger, key) ?: 0) < 1) problems += "$key is a number from 1"
        if (special.effects.map { it.effect } != listOf("appear_beside")) problems += "$key needs the one effect appear_beside"
        if (special.telegraphTicks > 0 || special.telegraphAnim != null || special.telegraphText != null) problems += "$key can't be announced"
        if (special.unlessWorn.isNotEmpty()) problems += "unless_worn needs on_attack_percent"
        if (spec.attacks.any { it.special == special.name }) problems += "$key can't be an attack too"
        // Each holds his npc's one onNpcHit.
        if (spec.forms.isNotEmpty()) problems += "$key can't go with [[forms]]"
        if (spec.npc.lastBlowBackTo != null) problems += "$key can't go with last_blow_back_to"
        if (spec.npc.givesUpAt != null) problems += "$key can't go with gives_up_at"
        if (spec.specials.count { key in it.trigger } > 1) problems += "one $key special at most"
        if ("goes_after" in special.params && (number(special.params, "goes_after") ?: 0) < 1) problems += "goes_after is a number from 1"
        return problems
    }

    /** A scene's hits belong to no attack: each names its own style and max hit. */
    internal fun sceneAttack(special: SpecSpecial): SpecAttack =
        SpecAttack(
            special.name, style = "typeless", maxHit = 0, range = 1, speed = 1, weight = 0, anim = null, projectile = null,
            impactSpotanim = null, impactDelay = 0,
        )

    /** A quest boss's special that comes after attacks and takes more than a tick ([BossDelayedSpecials]). */
    private fun delayedProblems(spec: BossSpec, special: SpecSpecial): List<String> {
        val problems = ArrayList<String>()
        val trigger = special.trigger
        val params = special.params
        special.effects.filter { it.effect !in DELAYED_EFFECTS }.mapTo(problems) { "effect ${it.effect} can't come after_attacks" }
        val engineOnly = trigger.keys - DELAYED_TRIGGERS
        if (engineOnly.isNotEmpty()) problems += "trigger $engineOnly needs the boss engine, which doesn't run a quest_boss"
        if ((range(trigger, "after_attacks")?.first ?: 0) < 1) problems += "after_attacks is [lo, hi], from 1"
        if ("first_after" in trigger && (number(trigger, "first_after") ?: 0) < 1) problems += "first_after is a number from 1"
        if (spec.specials.filter { "after_attacks" in it.trigger }.distinctBy { it.trigger }.size > 1) {
            problems += "all after_attacks specials need the same trigger: they share one count"
        }
        if (spec.forms.isNotEmpty()) problems += "after_attacks can't go with [[forms]]"
        if (spec.npc.fromAfar != null) problems += "after_attacks can't go with from_afar"
        val counted =
            spec.attacks.any { attack ->
                val run = spec.specials.firstOrNull { it.name == attack.special }
                run == null || run.effects.any { it.effect == "hits" && it.params["as_attack"] == true }
            }
        if (!counted) problems += "after_attacks, but no attack counts (a special's hits need as_attack)"
        if (range(params, "damage") == null) problems += "damage is [lo, hi]"
        if ("damage_percent" in params && range(params, "damage_percent") == null) problems += "damage_percent is [lo, hi]"
        if ("repeats" in params && (range(params, "repeats")?.first ?: 0) < 1) problems += "repeats is [lo, hi], from 1"
        val warned = if (special.effect == "aoe_target") number(params, "land_ticks") else special.telegraphTicks
        if ((warned ?: 0) < 1) problems += "nobody could step away: it needs ${if (special.effect == "aoe_target") "land_ticks" else "telegraph_ticks"}"
        return problems
    }

    /**
     * `heal_by_damage` in an `immediate` special: he heals by the damage its `hits` dealt as each lands (after the
     * protection prayer and the player's hitpoints), so it needs them, and hits that are judged as they land (by
     * `unless_hidden`, `lands_if` or `prayer_at_landing`) aren't counted: refused.
     */
    private fun immediateHealProblems(special: SpecSpecial): List<String> {
        if (special.effects.none { it.effect == HEAL_BY_DAMAGE }) return emptyList()
        val hits = special.effects.filter { it.effect == "hits" }
        if (hits.isEmpty()) return listOf("an immediate heal_by_damage needs a hits effect in the same special: it heals by what they dealt")
        val judged = hits.flatMap { (it.params["hits"] as? List<*>).orEmpty() }.any { h ->
            val hit = h as? Map<*, *> ?: return@any false
            hit["unless_hidden"] == true || "lands_if" in hit || hit["prayer_at_landing"] == true
        }
        return if (judged) listOf("an immediate heal_by_damage can't go with a hit judged as it lands (unless_hidden, lands_if, prayer_at_landing)") else emptyList()
    }

    /**
     * `everyone_in_arena` on a special's `hits`: only an arena boss (a box to hold the players: not a quest's boss, whose
     * fight is the quest's), and not with `heal_by_damage` (he would heal by every player's hit).
     */
    private fun everyoneProblems(spec: BossSpec): List<String> {
        val with = spec.specials.filter { s -> s.effects.any { it.effect in EVERYONE_EFFECTS && EVERYONE_IN_ARENA in it.params } }
        if (with.isEmpty()) return emptyList()
        val problems = ArrayList<String>()
        // A room-wide knockback runs where the room-wide hits do: an `immediate` special's, on the attack's tick.
        for (s in with) {
            val kb = s.effects.filter { it.effect == "knockback" && EVERYONE_IN_ARENA in it.params }
            if (kb.any { it.params[EVERYONE_IN_ARENA] != true }) problems += "special ${s.name}: $EVERYONE_IN_ARENA is true, or left out"
            if (kb.isNotEmpty() && !s.immediate) problems += "special ${s.name}: a knockback with $EVERYONE_IN_ARENA needs immediate = true"
        }
        if (spec.questBoss || spec.arena.southWest == null) problems += "$EVERYONE_IN_ARENA needs an [arena] area (not a quest_boss)"
        for (s in with) if (s.effects.any { it.effect == HEAL_BY_DAMAGE }) problems += "special ${s.name}: $EVERYONE_IN_ARENA can't go with heal_by_damage"
        return problems
    }

    private fun hitProblems(attack: SpecAttack, params: Map<String, Any?>): List<String> {
        val hits = (params["hits"] as? List<*>).orEmpty().map { it as? Map<*, *> ?: return listOf("hits needs a list of { .. }") }
        val problems = ArrayList<String>()
        if (hits.isEmpty()) problems += "no hits"
        if ("lands_one_in" in params && (number(params, "lands_one_in") ?: 0) < 1) problems += "lands_one_in is a number from 1"
        if ("as_attack" in params && params["as_attack"] !is Boolean) problems += "as_attack is true or false"
        if (EVERYONE_IN_ARENA in params && params[EVERYONE_IN_ARENA] != true) problems += "$EVERYONE_IN_ARENA is true, or left out"
        // `self_cost_percent`: as he throws them he gives up this share of his own hitpoints, never his last one
        // (the adamant dragon's Blood Forfeit: 10%).
        if ("self_cost_percent" in params && ((params["self_cost_percent"] as? Number)?.toInt() ?: 0) !in 1..99) {
            problems += "self_cost_percent is a share from 1 to 99"
        }
        // `chain`: a hit that misses makes every hit after it miss too (the Moons of Peril). Only hits that can miss.
        if ("chain" in params) {
            if (params["chain"] != true) problems += "chain is true, or left out"
            if (hits.size < 2) problems += "chain needs two hits or more"
            if (hits.any { it["accuracy"] != true }) problems += "chain needs accuracy on every hit: one that can't miss never ends it"
        }
        for (hit in hits) {
            val unknown = hit.keys - HIT_KEYS
            if (unknown.isNotEmpty()) problems += "a hit has no key $unknown"
            val style = hit["style"] as? String ?: attack.style
            if (hitType(style) == null) problems += "a hit can't be $style"
            if ("max_hit" in hit && hit["max_hit"] !is Number) problems += "a hit's max_hit is a number"
            if ("delay" in hit && hit["delay"] !is Number) problems += "a hit's delay is in ticks"
            if ("always_max" in hit && hit["always_max"] !is Boolean) problems += "a hit's always_max is true or false"
            if ("accuracy" in hit && hit["accuracy"] !is Boolean) problems += "a hit's accuracy is true or false"
            if ("against_magic_defence" in hit && hit["against_magic_defence"] !is Boolean) {
                problems += "a hit's against_magic_defence is true or false"
            }
            if (hit["against_magic_defence"] == true && (hit["accuracy"] != true || hitType(style) != HitType.Ranged)) {
                problems += "against_magic_defence is for a ranged hit with accuracy"
            }
            // The Wiki's "Ranged magic" (Kree'arra; Mod Ash: "Kree's magic attack rolls its MAGIC accuracy against your
            // RANGED defence").
            if ("against_ranged_defence" in hit && hit["against_ranged_defence"] !is Boolean) {
                problems += "a hit's against_ranged_defence is true or false"
            }
            if (hit["against_ranged_defence"] == true && (hit["accuracy"] != true || hitType(style) != HitType.Magic)) {
                problems += "against_ranged_defence is for a magic hit with accuracy"
            }
            if ("through_prayer" in hit && hit["through_prayer"] !is Boolean) problems += "a hit's through_prayer is true or false"
            val blocks = hit["prayer_blocks"]
            if (blocks != null && (blocks !is Number || blocks.toInt() !in 0..99)) problems += "a hit's prayer_blocks is a share from 0 to 99"
            if (blocks != null && hit["through_prayer"] == true) problems += "a hit is through_prayer or prayer_blocks, not both"
            if (hit["prayer_at_landing"] == true && ((hit["delay"] as? Number)?.toInt() ?: if (attack.projectile != null) 2 else 0) < 2) {
                problems += "a prayer_at_landing hit needs a delay from 2, or none and the attack's projectile"
            }
            if (hit["prayer_at_landing"] == true && hit["through_prayer"] == true) problems += "a hit is through_prayer or prayer_at_landing, not both"
            if ("unless_hidden" in hit && hit["unless_hidden"] !is Boolean) problems += "a hit's unless_hidden is true or false"
            if (hit["unless_hidden"] == true && ((hit["delay"] as? Number)?.toInt() ?: 0) < 2) {
                problems += "an unless_hidden hit needs a delay from 2: time to get behind something"
            }
            if (hit["unless_hidden"] == true && hit["prayer_at_landing"] == true) problems += "a hit is unless_hidden or prayer_at_landing, not both: one landing rule"
            // Such a hit never publishes his attack: an after_style or every_attacks count would miss it.
            if (hit["unless_hidden"] == true && params["as_attack"] == true) problems += "an unless_hidden hit can't be as_attack: it doesn't count as his attack"
            if ("hidden_message" in hit && hit["unless_hidden"] != true) problems += "hidden_message needs unless_hidden"
            if ("prayers_off" in hit && hit["prayers_off"] !is Boolean) problems += "a hit's prayers_off is true or false"
            // As it lands, only on a player it reaches: the landing rule that says so is unless_hidden.
            if (hit["prayers_off"] == true && hit["unless_hidden"] != true) problems += "prayers_off needs unless_hidden: it goes off as the hit lands"
            if ("min_hit" in hit) {
                val min = (hit["min_hit"] as? Number)?.toInt()
                val max = (hit["max_hit"] as? Number)?.toInt() ?: attack.maxHit
                if (hit["min_hit"] !is Number || min == null || min !in 1..max) problems += "a hit's min_hit is a number from 1 up to its max_hit"
                if (hit["always_max"] == true) problems += "min_hit can't go with always_max: that one has no roll"
            }
            if ("hidden_message" in hit && hit["hidden_message"] !is String) problems += "a hit's hidden_message is a line"
            if ("lands_if" in hit) {
                if (hit["lands_if"] !is String) problems += "a hit's lands_if names one of his hooks"
                if (((hit["delay"] as? Number)?.toInt() ?: 0) < 1) problems += "a lands_if hit needs a delay from 1"
                if (hit["unless_hidden"] == true || hit["prayer_at_landing"] == true) {
                    problems += "a hit is lands_if, unless_hidden or prayer_at_landing: one landing rule"
                }
                // Such a hit is told as it lands, not as his attack: an after_style or every_attacks count would miss it.
                if (params["as_attack"] == true) problems += "a lands_if hit can't be as_attack: it doesn't count as his attack"
            }
            if ("against" in hit) {
                if (hit["against"] !in MELEE_KINDS) problems += "a hit's against is one of $MELEE_KINDS"
                if (hitType(style) != HitType.Typeless || hit["accuracy"] != true) problems += "against is for a typeless hit with accuracy"
            }
            if (hit["accuracy"] == true) {
                val type = hitType(style)
                if (type == HitType.Typeless && "against" !in hit) problems += "a typeless hit with accuracy needs against: the defence it rolls on"
                if (type != HitType.Ranged && type != HitType.Magic && type != HitType.Typeless) problems += "accuracy is for a ranged, a magic or a typeless hit"
                if (hit["always_max"] == true) problems += "accuracy can't go with always_max"
                if ("lands_one_in" in params) problems += "accuracy can't go with lands_one_in"
            }
            if ("current_hp_percent" in hit) {
                if (((hit["current_hp_percent"] as? Number)?.toInt() ?: 0) !in 1..100) problems += "a hit's current_hp_percent is a share from 1 to 100"
                val rolled = listOf("max_hit", "min_hit", "always_max", "accuracy").filter { it in hit }
                if (rolled.isNotEmpty()) problems += "current_hp_percent can't go with $rolled: it has no roll"
            }
            if ("delay" !in hit && attack.projectile == null) problems += "a hit without a delay needs the attack's projectile"
        }
        return problems
    }

    internal const val SCENE_TICKS: String = "scene_ticks"
    internal const val EVERY_TICKS: String = "every_ticks"
    internal const val EVERY_ATTACKS: String = "every_attacks"
    internal const val BETWEEN_ATTACKS: String = "between_attacks"
    internal const val NOT_IN: String = "not_in"
    internal const val AFTER_STYLE: String = "after_style"
    /** `after_style`'s names: the hit type of his attacks of that style. */
    internal val STYLE_HITS: Map<String, HitType> = mapOf("melee" to HitType.Melee, "ranged" to HitType.Ranged, "magic" to HitType.Magic)
    internal const val GROUP: String = "group"
    internal const val FIRST_AFTER: String = "first_after"
    internal const val BY_HP: String = "by_hp"
    internal const val NOT_AFTER: String = "not_after"
    /** Keys that, beside [NOT_IN], only go with [BETWEEN_ATTACKS]. */
    internal val BETWEEN_ONLY: Set<String> = setOf(GROUP, FIRST_AFTER, BY_HP, NOT_AFTER)
    internal const val AT: String = "at"
    internal const val HP_BELOW: String = "hp_below"
    internal const val PRIORITY: String = "priority"
    internal const val SKIP_PERCENT: String = "skip_percent"
    private const val SPEC_ATTACKS: String = "spec_attacks"
    /** A special's `hits` param: the same hits for each player in his arena. */
    internal const val EVERYONE_IN_ARENA: String = "everyone_in_arena"
    private val EVERYONE_EFFECTS = setOf("hits", "knockback")

    /** Keys that only go with [EVERY_ATTACKS]. */
    internal val EVERY_ATTACKS_ONLY: Set<String> = setOf(AT, HP_BELOW, PRIORITY, SKIP_PERCENT)
    private val BESIDE_EFFECTS = setOf("stat_drain", "energy_drain", "special_energy_drain")

    private val PRAYERS = listOf("melee", "ranged", "magic")
    private val HIT_KEYS = setOf("style", "max_hit", "delay", "always_max", "accuracy", "against_magic_defence", "against_ranged_defence", "through_prayer", "prayer_blocks", "prayer_at_landing", "unless_hidden", "hidden_message", "against", "lands_if", "prayers_off", "min_hit", "current_hp_percent")
    /** `against`'s names: the player's melee defences. */
    internal val MELEE_KINDS: List<String> = listOf("stab", "slash", "crush")

    /** A typo in one of these would silently do something else. */
    private val PARAMS =
        mapOf(
            "hits" to setOf("hits", "lands_one_in", "as_attack", "chain", "self_cost_percent", EVERYONE_IN_ARENA),
            "hook" to setOf("name"),
            "dragonfire" to setOf("family"),
            "charge" to setOf("anim", "tiles", "damage", "damage_percent", "repeats"),
            "aoe_tiles" to setOf("anim", "damage", "damage_percent", "repeats"),
            "aoe_target" to
                setOf("anim", "count", "spread", "radius", "land_ticks", "tile_spotanim", "damage", "damage_percent", "repeats") + AoeTarget.KEYS,
            "stat_drain" to setOf("stat", "stats", "amount", "percent", "percent_left", "down_to_percent", "only_above", "unless_lowered", "message"),
            "energy_drain" to setOf("percent", "message"),
            "special_energy_drain" to setOf("percent", "message"),
            "appear_beside" to setOf("goes_after", "goes_say"),
            "freeze" to setOf("ticks", "immunity_ticks", "stop_player", "stun", "message"),
            "knockback" to setOf("tiles", "stun_ticks", "anim", "message", "unless_prayer", EVERYONE_IN_ARENA),
            "dash_strikes" to setOf("count_by_hp", "first_ticks", "land_ticks", "max_hit", "anim", "warn_spotanim", "strike_spotanim"),
            "sweeping_hazards" to
                setOf("npc", "size", "paths", "steps", "windup_ticks", "windup_anim", "anim", "count_by_hp", "extra_percent", "extra_above", "extra_below", "max_hit", "prayer_blocks", "bleed", "min_hit", "style", "hit_once"),
            "gaze" to setOf("npc", "spread", "flight_ticks", "projectile", "style", "prayer_drain", "lock_ticks", "message", "locked_message"),
            "qte" to
                setOf("interface", "model", "varbit", "fewest", "most", "window_ticks", "damage", "setup_script", "fade_script", "message", "escape_message", "fail_message"),
            "prayers_off" to setOf("message"),
            "scatter_strikes" to setOf("count", "radius", "land_ticks", "damage", "spotanim", "style", "prayer_blocks", "stun_ticks", AoeTarget.LANDS_AFTER_DEATH),
            "lasting_pool" to
                setOf(
                    "loc", "delay_ticks", "ticks", "damage", "at_nearest", "nearest", "spread", "spotanim", "end_spotanim", "prayer_drain", "below_hp_percent",
                    "loc_footprint", "around_player", "worn_damage",
                ),
            "breakable_blocks" to setOf("npc", "count", "radius", "ticks", "heal", "message", "pool"),
            "entangle" to setOf("ticks", "damage", "loosen", "projectile", "spotanim", "message", "loosen_message", "free_message"),
        )

    /** Without one of these the effect would do nothing, and nobody would see why. */
    private val NEEDS_ONE_OF =
        mapOf(
            "stat_drain" to listOf("amount", "percent", "percent_left", "down_to_percent"),
            "energy_drain" to listOf("percent"),
            "special_energy_drain" to listOf("percent"),
            "freeze" to listOf("ticks"),
            "knockback" to listOf("tiles", "stun_ticks"),
            "dash_strikes" to listOf("max_hit"),
            "sweeping_hazards" to listOf("npc"),
            "gaze" to listOf("npc"),
            "qte" to listOf("interface"),
            "scatter_strikes" to listOf("land_ticks"),
            "lasting_pool" to listOf("ticks"),
            "breakable_blocks" to listOf("npc"),
            "entangle" to listOf("ticks"),
        )

    private val PROTECTION_STYLES = setOf("melee", "ranged", "magic")
    /** `[[npc.hit_by_items]]` slots (schema.toml has the same). */
    internal const val SLOT_WEAPON: String = "weapon"
    internal const val SLOT_AMMO_OR_SPELL: String = "ammo_or_spell"
    internal const val SLOT_WORN: String = "worn"
    private val ITEM_SLOTS = listOf(SLOT_WEAPON, SLOT_AMMO_OR_SPELL, SLOT_WORN)
    /** A Soul's Bane's rage creatures take ten times a hit from their weapon (Wiki): room up to that. */
    private const val MAX_ITEM_PERCENT = 1000
    private const val MAX_OTHERWISE_PERCENT = 100
    private val DELAYED_EFFECTS = setOf("charge", "aoe_tiles", "aoe_target")
    private val DELAYED_TRIGGERS = setOf("after_attacks", "first_after", "cycle")
    // after_style isn't here: a quest_boss's plain attacks reach the effects without their style (QuestBossFight), so it
    // is refused there ("needs the boss engine") rather than never firing.
    private val FOLLOWING_TRIGGERS = setOf("on_attack_percent", "needs_damage", "needs_hit")
    private val NEW_WITH_ATTACKS = setOf("hits", "special_energy_drain", "hook", "dragonfire", "knockback")
    private val FOLLOWING_EFFECTS =
        setOf(
            "stat_drain", "energy_drain", "special_energy_drain", "heal_by_damage", "freeze", "player_teleport", "unequip", "hook", "knockback",
            "prayers_off", "scatter_strikes", "lasting_pool",
        )
    private val IMMEDIATE_EFFECTS = FOLLOWING_EFFECTS - "heal_by_damage" + "hits" + "dragonfire" + BossMovesScript.EFFECTS
    private const val HEAL_BY_DAMAGE: String = "heal_by_damage"
    /** Of BossMovesScript's effects, the one that runs for a quest_boss (BossMovesScript loads only those specs). */
    internal const val QUEST_BOSS_MOVE: String = "lasting_pool"
}
