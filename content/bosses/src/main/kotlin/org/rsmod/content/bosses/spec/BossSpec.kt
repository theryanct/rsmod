package org.rsmod.content.bosses.spec

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.toml.TomlFactory

/**
 * A boss spec (content/bosses/specs/<key>.toml, format in SCHEMA.md / schema.toml). Loaded and
 * validated at boot: an unknown section, key or enum value fails boot, so a typo fails CI.
 *
 * Only what the engine reads is typed; free-form effect `params` stay a map that each effect reads.
 */
public data class BossSpec(
    val key: String,
    val index: Int,
    val display: String,
    val kcKey: String,
    val wikiPage: String,
    val hooks: List<String>,
    val npc: SpecNpc,
    val normal: Map<String, Any>,
    val storyDamagePercent: Int,
    val hardDamagePercent: Int,
    val attacks: List<SpecAttack>,
    val phases: List<Map<String, Any?>>,
    val specials: List<SpecSpecial>,
    val arena: SpecArena,
    val dropTable: String?,
    val tips: List<String>,
    /** `[estimates]`: numbers the Wiki does not give (source = estimate), by key. */
    val estimates: Map<String, Any> = emptyMap(),
    /** `[stats.solo]`: a group boss scaled for one player; [SoloScale.NONE] (all 100) when the spec has none. */
    val solo: SoloScale = SoloScale.NONE,
    /** `quest_boss`: a quest runs it ([BossSpecFiles.quest]); it has no [index] (-1) and no [kcKey] (""). */
    val questBoss: Boolean = false,
    /** `[[forms]]`: he goes round them in this order; each is hurt by its own attacks only. Empty: one form. */
    val forms: List<SpecForm> = emptyList(),
    /** `starts_itself`: a [questBoss] that no quest's code starts ([org.rsmod.content.bosses.toolkit.SelfStartingBosses]). */
    val startsItself: Boolean = false,
    /** `[top_damage_reward]`: the players who dealt him the most damage may take a reward from his remains; null = none. */
    val topDamageReward: TopDamageReward? = null,
) {
    /** Some attack says from where it is used (`distance`). */
    val byDistance: Boolean
        get() = attacks.any { it.distance != null }

    /**
     * A quest boss's attack that is the only one possible is taken without a roll. A listed boss always rolls, with
     * `distance` too (Vardorvis): its rolls stay as they were.
     */
    val singleWithoutRoll: Boolean
        get() = questBoss && (byDistance || attacks.size == 1)
}

/**
 * `[stats.solo]` (group bosses scaled so one player can fight them): shares, in percent, of his
 * [stats.normal] hitpoints ([hpPercent]), of everything that heals him ([healPercent]: his own heals and his
 * minions' for him), and of the damage he deals ([damagePercent]). Applied on top of [stats.normal], which stays the
 * Wiki's (the importer's drift check reads it).
 */
public data class SoloScale(val hpPercent: Int, val healPercent: Int, val damagePercent: Int) {
    val scales: Boolean
        get() = this != NONE

    /** [amount] of healing, scaled; never below 1 for a heal above 0. */
    public fun heal(amount: Int): Int = if (amount <= 0 || healPercent == 100) amount else maxOf(1, amount * healPercent / 100)

    public companion object {
        public val NONE: SoloScale = SoloScale(100, 100, 100)
    }
}

/**
 * `[top_damage_reward]` (BossTopDamage): when he leaves, his [remains] npc stands where he was for [ticks]; only the
 * [count] players who dealt him the most damage (ties: who hit him first) may take its reward.
 */
public data class TopDamageReward(val count: Int, val remains: String, val ticks: Int)

/**
 * `prayer_switch`: [inARow] hits of one style in a row and he protects it, saying the next of [say] in turn, or
 * [sayByStyle]'s line for that style (`melee`, `ranged`, `magic`); neither: he says nothing.
 */
public data class SpecPrayerSwitch(val inARow: Int, val say: List<String>, val sayByStyle: Map<String, String> = emptyMap())

/**
 * [hurtBy]: the kinds of attack that hurt the boss while he shows [npc] (schema.toml has the names). [hitHealsFull]
 * (`hit_heals_full`, only with `forms_chosen_by`): in this form every hit does 0 and heals him full, and he says one of
 * [say] (none: nothing).
 */
public data class SpecForm(val npc: String, val hurtBy: List<String>, val hitHealsFull: Boolean = false, val say: List<String> = emptyList())

/**
 * One row of `[[npc.hit_by_items]]`: a player's hit on him made with one of [objs] in [slot] does [percent] of its
 * damage, rounded down. [slot]: `weapon` (in the right hand), `ammo_or_spell` (the hit's arrow, bolt or spell) or
 * `worn` (anything the player wears), each as the hit is made.
 */
public data class SpecHitByItem(val objs: List<String>, val slot: String, val percent: Int)

public data class SpecNpc(
    val main: String,
    val variants: List<String>,
    val size: Int,
    val respawnTicks: Int,
    val aggressive: Boolean,
    /**
     * `death_ticks`: how long his death takes, for a death seq the cache gives no length, no frame delays and no
     * keyframe range (0 ticks: NpcDeath would refuse it and he would never die); null = the seq's own length, a
     * keyframe seq's from its keyframe range (api/death NpcDeathTicks).
     */
    val deathTicks: Int? = null,
    /** `every_attack` or `once`: he stops to attack from where he stands (BossAttackOrders); null = the npc's own way. */
    val fromAfar: String? = null,
    /** With `from_afar = every_attack`: he only walks once the player has left the tile he first saw them on. */
    val standsUntilMoved: Boolean = false,
    /** Ticks until the next of the [BossSpec.forms]; null = not by time. */
    val formTicks: Int? = null,
    /** Damage dealt in one of the [BossSpec.forms] that brings the next; null = not by damage. */
    val formDamage: Int? = null,
    /**
     * `forms_chosen_by = "quest"`: the [BossSpec.forms] don't go round; on each hit the quest says which he should have
     * (QuestBossFight `formFor`) and brings it itself (`toForm`, each form its own npc). Null = they go round.
     */
    val formsChosenBy: String? = null,
    /** Hitpoints he gets back when the wrong kind of blow would kill him (BossLastBlow); null = any blow kills. */
    val lastBlowBackTo: Int? = null,
    /** He gives up when a blow leaves him with this many hitpoints or fewer (BossGivesUp); null = he fights to the death. */
    val givesUpAt: Int? = null,
    /** The only kinds of attack that hurt him, for a boss without [BossSpec.forms] (schema.toml has the names); empty = all. */
    val hurtBy: List<String> = emptyList(),
    /** Kinds of attack that hurt him less: a hit above 0 does max(1, damage / [hurtLessDivisor]) (the Kraken: ranged). */
    val hurtLessBy: List<String> = emptyList(),
    val hurtLessDivisor: Int? = null,
    /** He attacks on sight, from this many tiles; null = the npc's own way. */
    val sight: Int? = null,
    /** `heal_percent`: he heals this share of the damage his hits deal ([org.rsmod.content.bosses.toolkit.BossHitRulesScript]). */
    val healPercent: Int? = null,
    /** `hp_scaled`: stat -> its level with no hitpoints left, in a straight line from his own. */
    val hpScaled: Map<String, Int> = emptyMap(),
    /**
     * Other base npcs the world spawns as this boss (Tormented Demon: tormented_demon_1 and _2): each gets everything
     * the engine keys by [main] (attack chooser, specials, hit hooks). Unlike [variants], they are not forms of one npc.
     */
    val spawnsAs: List<String> = emptyList(),
    /** `undying`: no blow kills him; each leaves him at full hitpoints (BossUndying). His own code says when he leaves. */
    val undying: Boolean = false,
    /**
     * `shielded_by`: npcs that keep him from harm: while one of them lives in his arena (around him without one), every
     * hit on him does 0 (Hespori's flowers; the boss's hook spawns them). Empty = none.
     */
    val shieldedBy: List<String> = emptyList(),
    /**
     * `flat_armour`: taken off each player's melee and ranged hit on him that is above 0, never below 0; a negative one
     * adds to it (Wiki "Flat armour"). Null = none ([org.rsmod.content.bosses.toolkit.BossAttackRules.armoured]).
     */
    val flatArmour: Int? = null,
    /**
     * `hit_hook`: one of his `hooks`; each player's hit on him goes to his own script first, which may lower it and
     * set the armour it meets ([org.rsmod.content.bosses.toolkit.BossHitOnHimEvent]); `flat_armour` comes after it.
     * Null = none.
     */
    val hitHook: String? = null,
    /**
     * `hit_hook_raises`: his `hit_hook` may also raise a hit above its roll (the Leviathan's wound doubles magic). Only
     * with `hit_hook`. False = the hook may only lower it.
     */
    val hitHookRaises: Boolean = false,
    /**
     * `prayer_switch`: he prays against nothing at first; once a player hits him with one style [SpecPrayerSwitch.inARow]
     * times in a row he protects that style ([org.rsmod.content.bosses.toolkit.BossStreakPrayer]). Null = none.
     */
    val prayerSwitch: SpecPrayerSwitch? = null,
    /**
     * `[[npc.hit_by_items]]`: a player's hit on him does the share of the first row it matches, else
     * [hitOtherwisePercent] ([org.rsmod.content.bosses.toolkit.BossAttackRules.itemDamage]). Empty = none.
     */
    val hitByItems: List<SpecHitByItem> = emptyList(),
    /** `hit_otherwise_percent`: the share a player's hit matching no [hitByItems] row does; required with them. */
    val hitOtherwisePercent: Int? = null,
) {
    /** [main] and [spawnsAs]: the base npcs fought as this boss. */
    val fought: List<String>
        get() = listOf(main) + spawnsAs

    /** Every npc name of this boss: [main], [variants] and [spawnsAs]. */
    val names: Set<String>
        get() = setOf(main) + variants + spawnsAs
}

public data class SpecAttack(
    val name: String,
    val style: String,
    val maxHit: Int,
    val range: Int,
    val speed: Int,
    val weight: Int,
    val anim: String?,
    val projectile: String?,
    val impactSpotanim: String?,
    val impactDelay: Int,
    /** Only while the boss shows this npc (its form, e.g. Vet'ion's `vetion_2`); null = always. */
    val whenForm: String? = null,
    /** Runs this `[[specials]]` entry as the attack (spec_attacks), instead of a plain hit. */
    val special: String? = null,
    /** After this attack, only plain (non-special) attacks for this many attacks (Wiki cooldowns). */
    val cooldownAttacks: Int = 0,
    /** `cooldown_first`: the fight starts in this attack's `cooldown_attacks` window. */
    val cooldownFirst: Boolean = false,
    /** `near` (next to the player) or `far` (not next to them): the only place it is used from; null = both. */
    val distance: String? = null,
    /** Shown on the player when the attack misses (a special's `hits`). */
    val missSpotanim: String? = null,
    /** `impact_height`: the height its impact (or miss) effect is drawn at without a projectile (a special's `hits`); null = 0. */
    val impactHeight: Int? = null,
    /** `melee`, `ranged` or `magic`: only used against a player who prays against that; null = whatever they pray. */
    val whenPrayer: String? = null,
    /** The same names: never used against a player who prays against that. */
    val unlessPrayer: String? = null,
    /** A melee attack that also hits from this many tiles away, diagonals included; null = next to the player only. */
    val meleeReach: Int? = null,
    /** `prayer_blocks` (see SCHEMA.md): the share the protection prayer takes away; null = all of it. */
    val prayerBlocks: Int? = null,
)

public data class SpecSpecial(
    val name: String,
    /** What it does, in order: its own `effect`, or every `[[specials.effects]]`. */
    val effects: List<SpecEffect>,
    val trigger: Map<String, Any?>,
    val weight: Int,
    val telegraphAnim: String?,
    val telegraphText: String?,
    val telegraphTicks: Int,
    /** Happens on the tick of the attack that names it, not a tick later. */
    val immediate: Boolean = false,
    /** Doesn't happen to a player wearing one of these. */
    val unlessWorn: List<String> = emptyList(),
) {
    /** The only effect, or [SEVERAL]. */
    val effect: String
        get() = effects.singleOrNull()?.effect ?: SEVERAL

    /** The only effect's params; empty with several effects. */
    val params: Map<String, Any?>
        get() = effects.singleOrNull()?.params.orEmpty()

    public companion object {
        public const val SEVERAL: String = "several"
    }
}

public data class SpecEffect(val effect: String, val params: Map<String, Any?>)

/** Coordinates are (x, z, level). */
public data class SpecCoord(val x: Int, val z: Int, val level: Int)

public data class SpecArena(
    val southWest: SpecCoord?,
    val northEast: SpecCoord?,
    val spawn: SpecCoord?,
    val entry: Map<String, Any?>,
    val exit: Map<String, Any?>,
    val safeLogout: SpecCoord?,
    val reset: List<String>,
    val requires: Map<String, Any?>,
    /** `heal` (see SCHEMA.md): a loc that restores all Hitpoints, once per `cooldown_ticks`. */
    val heal: Map<String, Any?>,
    val cannon: Boolean,
    /** `stand_ins`: `{ from, into, at }` loc swaps placed at startup (see SCHEMA.md). */
    val standIns: List<Map<String, Any?>> = emptyList(),
    /** `notices`: `{ loc, op, say | scoreboard }` options of locs by the arena (see SCHEMA.md). */
    val notices: List<Map<String, Any?>> = emptyList(),
    /** `world` or `on_entry` (see SCHEMA.md). */
    val spawnMode: String,
    /** `[[arena.travel]]`: the way across water, npc or loc ops (see SCHEMA.md, toolkit BossTravel). */
    val travel: List<Map<String, Any?>> = emptyList(),
    /** `refuse`: a varbit range in which the entry refuses, and its line (see SCHEMA.md, toolkit BossTravel). */
    val refuse: Map<String, Any?> = emptyMap(),
    /** `[[arena.ways]]`: more two-way loc ops in and out besides a `via_entry` entry (see SCHEMA.md). */
    val ways: List<SpecWay> = emptyList(),
    /** `realm`: the arena's twin `offset` away and the held item that crosses (see SCHEMA.md, toolkit BossRealm). */
    val realm: Map<String, Any?> = emptyMap(),
    /** `sanity`: the sanity bar inside the arena (see SCHEMA.md, toolkit BossSanity). */
    val sanity: Map<String, Any?> = emptyMap(),
)

/** One `[[arena.ways]]` row: [op] on [target] lands inside on [land], and from inside out on [out]. */
public data class SpecWay(val target: String, val op: String, val land: SpecCoord, val out: SpecCoord)

/** Every boss spec file, by key. Append only ([BossSpec.index] is saved). */
public object BossSpecFiles {
    public val all: List<String> = listOf(
            "giant_mole",
            "brutus",
            "king_black_dragon",
            "barrows_ahrim",
            "barrows_dharok",
            "barrows_guthan",
            "barrows_karil",
            "barrows_torag",
            "barrows_verac",
            "obor",
            "bryophyta",
            "kalphite_queen",
            "sarachnis",
            "dagannoth_rex",
            "dagannoth_prime",
            "dagannoth_supreme",
            "callisto",
            "artio",
            "venenatis",
            "spindel",
            "chaos_elemental",
            "chaos_fanatic",
            "crazy_archaeologist",
            "scorpia",
            "vetion",
            "calvarion",
            "skotizo",
            "thermonuclear_smoke_devil",
            "scurrius",
            "cerberus",
            "tormented_demon",
            "vardorvis",
            "whisperer",
            "amoxliatl",
            "demonic_gorilla",
            "alchemical_hydra",
            "duke_sucellus",
            "kraken",
            "corporeal_beast",
            "gemstone_crab",
            "deranged_archaeologist",
            "araxxor",
            "hespori",
            "crystalline_hunllef",
            "the_mimic",
            "phantom_muspah",
            "blue_moon",
            "eclipse_moon",
            "blood_moon",
            "leviathan",
            "vorkath",
            "zulrah",
            "galvek",
        )

    /** The bosses a quest runs itself (`quest_boss = true`): never in the boss list. */
    public val quest: List<String> =
        listOf(
            "flambeed",
            // The Fight Cave's last wave: the minigame's script runs him (FightCavesScript).
            "tztok_jad",
            "karamel",
            "culinaromancer",
            "agrith_na_na",
            "dessourt",
            "gelatinnoth_mother",
            "dagannoth_mother",
            "arrg",
            "kolodion_human",
            "kolodion_ogre",
            "kolodion_spider",
            "kolodion_ghost",
            "kolodion_demon",
            "headless_beast",
            "bull",
            "khazard_warlord",
            "witchs_experiment_1",
            "witchs_experiment_2",
            "witchs_experiment_3",
            "witchs_experiment_4",
            "nazastarool_zombie",
            "nazastarool_skeleton",
            "nazastarool_ghost",
            "the_kendal",
            "sand_snake",
            "trapped_soul",
            "tanglefoot",
            "tree_spirit",
            "skeleton_hellhound_myreque",
            "black_knight_titan",
            "me",
            "me_female",
            "king_roald",
            "chronozon",
            "bouncer",
            "the_everlasting",
            "the_untouchable",
            "black_demon_grand_tree",
            "evil_chicken",
            "fareed",
            "kamil",
            "slagilith",
            "corrupt_lizardman",
            "ithoi",
            "agrith_naar",
            "nezikchened",
            "damis_first_form",
            "damis_second_form",
            "count_draynor",
            "the_inadequacy",
            "moss_guardian",
            "ice_troll_king",
            "giant_roc",
            "giant_scarab",
            "glod",
            "dessous",
            "elvarg",
            "dad",
            "jungle_demon",
            "mezan",
            "vorkath_quest",
            "robert_the_strong",
            "ds2_steel_dragon",
            "ds2_brutal_red_dragon",
            "ds2_mithril_dragon",
            "ds2_adamant_dragon",
            "ds2_rune_dragon",
            "delrith",
            "lucien",
            "slash_bash",
            "angry_unicorn",
            "angry_bear",
            "angry_giant_rat",
            "angry_goblin",
            "sigmund",
            "arzinian_avatar_strength",
            "arzinian_avatar_ranging",
            "arzinian_avatar_magic",
            "melzar_the_mad",
            "koschei_1",
            "koschei_2",
            "koschei_3",
            "koschei_4",
            "mutant_tarn",
            "tarn_ghost",
            "sea_troll_queen",
            "slug_prince",
            "treus_dayth",
        )
}

public class BossSpecException(message: String) : IllegalStateException(message)

public object BossSpecLoader {
    private const val DIR = "/org/rsmod/content/bosses/specs"
    private val mapper = ObjectMapper(TomlFactory())

    public val schema: Map<String, Map<String, Map<String, Any?>>> by lazy {
        @Suppress("UNCHECKED_CAST")
        read("schema.toml") as Map<String, Map<String, Map<String, Any?>>>
    }

    public fun loadAll(): List<BossSpec> = BossSpecFiles.all.map { load(it) }

    public fun loadQuestBosses(): List<BossSpec> = BossSpecFiles.quest.map { load(it) }

    public fun load(key: String): BossSpec = parse(key, read("$key.toml"))

    /** Parses [text] (a spec's TOML) as spec [name]: for tests of the validator. */
    public fun parseText(name: String, text: String): BossSpec {
        @Suppress("UNCHECKED_CAST")
        return parse(name, mapper.readValue(text, Map::class.java) as Map<String, Any?>)
    }

    private fun read(file: String): Map<String, Any?> {
        val stream =
            BossSpecLoader::class.java.getResourceAsStream("$DIR/$file")
                ?: throw BossSpecException("boss spec file missing from resources: $file")
        @Suppress("UNCHECKED_CAST")
        return stream.use { mapper.readValue(it, Map::class.java) as Map<String, Any?> }
    }

    private fun parse(name: String, data: Map<String, Any?>): BossSpec {
        val errors = validate(data)
        if (errors.isNotEmpty()) {
            throw BossSpecException("boss spec $name:\n  " + errors.joinToString("\n  "))
        }
        val quest = data["quest_boss"] == true
        val npc = data.table("npc")
        val stats = data.table("stats")
        val arena = data.table("arena")
        val area = arena["area"] as? List<*>
        return BossSpec(
            key = data.str("key"),
            index = data.int("index", if (quest) -1 else null),
            display = data.str("display"),
            kcKey = if (quest) "" else data.str("kc_key"),
            wikiPage = data.str("wiki_page"),
            hooks = data.strList("hooks"),
            npc =
                SpecNpc(
                    main = npc.str("main"),
                    variants = npc.strList("variants"),
                    size = npc.int("size", 1),
                    respawnTicks = npc.int("respawn_ticks", 0),
                    aggressive = npc["aggressive"] as? Boolean ?: false,
                    deathTicks =
                        (npc["death_ticks"] as? Number)?.toInt()?.also {
                            if (it !in 1..MAX_DEATH_TICKS) throw BossSpecException("[npc] death_ticks is from 1 to $MAX_DEATH_TICKS: $it")
                        },
                    fromAfar = npc["from_afar"] as? String,
                    standsUntilMoved = npc["stands_until_moved"] == true,
                    formTicks = (npc["form_ticks"] as? Number)?.toInt(),
                    formDamage = (npc["form_damage"] as? Number)?.toInt(),
                    formsChosenBy = npc["forms_chosen_by"] as? String,
                    lastBlowBackTo = (npc["last_blow_back_to"] as? Number)?.toInt(),
                    givesUpAt = (npc["gives_up_at"] as? Number)?.toInt(),
                    hurtBy = npc.strList("hurt_by"),
                    hurtLessBy = npc.strList("hurt_less_by"),
                    hurtLessDivisor = (npc["hurt_less_divisor"] as? Number)?.toInt(),
                    sight = (npc["sight"] as? Number)?.toInt(),
                    healPercent = (npc["heal_percent"] as? Number)?.toInt(),
                    hpScaled = npc.table("hp_scaled").mapValues { (k, v) -> (v as? Number)?.toInt() ?: throw BossSpecException("[npc] hp_scaled.$k is a level") },
                    spawnsAs = npc.strList("spawns_as"),
                    undying = npc["undying"] == true,
                    shieldedBy = npc.strList("shielded_by"),
                    flatArmour = (npc["flat_armour"] as? Number)?.toInt(),
                    hitHook =
                        npc["hit_hook"]?.let { it as? String ?: throw BossSpecException("[npc] hit_hook names one of his hooks: $it") },
                    hitHookRaises =
                        npc["hit_hook_raises"]?.let { it as? Boolean ?: throw BossSpecException("[npc] hit_hook_raises is true or false: $it") }
                            ?: false,
                    prayerSwitch =
                        npc["prayer_switch"]?.let { raw ->
                            val t = raw as? Map<*, *> ?: throw BossSpecException("[npc] prayer_switch is a table: $raw")
                            SpecPrayerSwitch(
                                inARow = (t["in_a_row"] as? Number)?.toInt() ?: throw BossSpecException("[npc] prayer_switch needs in_a_row, a number"),
                                say = (t["say"] as? List<*>).orEmpty().map { it as? String ?: throw BossSpecException("[npc] prayer_switch.say is text: $it") },
                                sayByStyle =
                                    t["say_by_style"]?.let { by ->
                                        val m = by as? Map<*, *> ?: throw BossSpecException("[npc] prayer_switch.say_by_style is a table: $by")
                                        m.entries.associate { (style, line) ->
                                            style.toString() to (line as? String ?: throw BossSpecException("[npc] prayer_switch.say_by_style.$style is text: $line"))
                                        }
                                    }.orEmpty(),
                            )
                        },
                    hitByItems =
                        npc.tables("hit_by_items").map {
                            SpecHitByItem(
                                objs = it.strList("objs"),
                                slot = it["slot"] as? String ?: throw BossSpecException("[[npc.hit_by_items]] needs a slot"),
                                percent = (it["percent"] as? Number)?.toInt() ?: throw BossSpecException("[[npc.hit_by_items]] needs a percent"),
                            )
                        },
                    hitOtherwisePercent = (npc["hit_otherwise_percent"] as? Number)?.toInt(),
                ),
            normal = stats.table("normal").filterValues { it != null }.mapValues { it.value!! },
            storyDamagePercent = stats.table("story").int("damage_percent", 50),
            hardDamagePercent = stats.table("hard").int("damage_percent", 125),
            solo =
                stats.table("solo").let { s ->
                    SoloScale(s.int("hp_percent", 100), s.int("heal_percent", 100), s.int("damage_percent", 100)).also {
                        for ((k, v) in listOf("hp_percent" to it.hpPercent, "heal_percent" to it.healPercent, "damage_percent" to it.damagePercent)) {
                            if (v !in 1..100) throw BossSpecException("[stats.solo] $k is from 1 to 100 (a share of the Wiki's)")
                        }
                    }
                },
            attacks =
                data.tables("attacks").map {
                    SpecAttack(
                        name = it.str("name"),
                        style = it.str("style"),
                        maxHit = it.int("max_hit"),
                        range = it.int("range", 1),
                        speed = it.int("speed"),
                        weight = it.int("weight", 1),
                        anim = it["anim"] as? String,
                        projectile = it["projectile"] as? String,
                        impactSpotanim = it["impact_spotanim"] as? String,
                        impactDelay = it.int("impact_delay", 0),
                        whenForm = it["when"] as? String,
                        special = it["special"] as? String,
                        cooldownAttacks = it.int("cooldown_attacks", 0),
                        cooldownFirst =
                            it["cooldown_first"]?.let { v -> v as? Boolean ?: throw BossSpecException("attack ${it["name"]}: cooldown_first is true or false: $v") }
                                ?: false,
                        distance = it["distance"] as? String,
                        missSpotanim = it["miss_spotanim"] as? String,
                        impactHeight =
                            it["impact_height"]?.let { v -> (v as? Number)?.toInt() ?: throw BossSpecException("attack ${it["name"]}: impact_height is a number: $v") },
                        whenPrayer = it["when_prayer"] as? String,
                        unlessPrayer = it["unless_prayer"] as? String,
                        meleeReach = (it["melee_reach"] as? Number)?.toInt(),
                        prayerBlocks = (it["prayer_blocks"] as? Number)?.toInt(),
                    )
                },
            phases = data.tables("phases"),
            specials =
                data.tables("specials").map {
                    SpecSpecial(
                        name = it.str("name"),
                        effects =
                            it.tables("effects").ifEmpty { listOf(it) }
                                .map { e -> SpecEffect(e.str("effect"), e.table("params")) },
                        trigger = it.table("trigger"),
                        weight = it.int("weight", 1),
                        telegraphAnim = it["telegraph_anim"] as? String,
                        telegraphText = it["telegraph_text"] as? String,
                        telegraphTicks = it.int("telegraph_ticks", 0),
                        immediate = it["immediate"] == true,
                        unlessWorn = it.strList("unless_worn"),
                    )
                },
            arena =
                SpecArena(
                    southWest = area?.let { coord(it[0], it[2]) },
                    northEast = area?.let { coord(it[1], it[2]) },
                    spawn = arena["spawn"]?.let { coord(it) },
                    entry = arena.table("entry"),
                    exit = arena.table("exit"),
                    safeLogout = arena["safe_logout"]?.let { coord(it) },
                    reset = arena.strList("reset"),
                    requires = arena.table("requires"),
                    heal = arena.table("heal"),
                    cannon = arena["cannon"] as? Boolean ?: true,
                    spawnMode = arena["spawn_mode"] as? String ?: "world",
                    standIns = (arena["stand_ins"] as? List<*>).orEmpty().map { t ->
                        @Suppress("UNCHECKED_CAST")
                        (t as? Map<String, Any?>) ?: throw BossSpecException("boss spec: arena.stand_ins holds tables")
                    },
                    notices = (arena["notices"] as? List<*>).orEmpty().map { t ->
                        @Suppress("UNCHECKED_CAST")
                        (t as? Map<String, Any?>) ?: throw BossSpecException("boss spec: arena.notices holds tables")
                    },
                    travel = arena.tables("travel"),
                    refuse = arena.table("refuse"),
                    ways = ways(arena),
                    realm = arena.table("realm"),
                    sanity = arena.table("sanity"),
                ),
            dropTable = data.table("drops")["table"] as? String,
            tips = data.table("tips").strList("lines"),
            estimates = data.table("estimates").filterValues { it != null }.mapValues { it.value!! },
            questBoss = quest,
            startsItself = data["starts_itself"] == true,
            forms =
                data.tables("forms").map {
                    SpecForm(
                        npc = it.str("npc"),
                        hurtBy = it.strList("hurt_by"),
                        hitHealsFull = it["hit_heals_full"] as? Boolean ?: false,
                        say = it.strList("say"),
                    )
                },
            topDamageReward =
                data.table("top_damage_reward").takeIf { it.isNotEmpty() }?.let {
                    TopDamageReward(count = it.int("count"), remains = it.str("remains"), ticks = it.int("ticks"))
                },
        )
    }

    /** The same rules as tools/bosses/wiki_boss_spec.py's validate(). */
    public fun validate(data: Map<String, Any?>): List<String> {
        val errors = ArrayList<String>()
        fun check(section: String, table: Map<String, Any?>, where: String) {
            val defs = schema[section] ?: return run { errors += "unknown section [$where]" }
            for ((k, v) in table) {
                val def = defs[k]
                if (def == null) {
                    errors += "unknown key $where.$k"
                    continue
                }
                val values = def["values"] as? List<*>
                when (def["type"]) {
                    "enum" -> if (v !in values.orEmpty()) errors += "$where.$k: '$v' not in $values"
                    "enum_list" ->
                        for (x in v as? List<*> ?: emptyList<Any>()) {
                            if (x !in values.orEmpty()) errors += "$where.$k: '$x' not in $values"
                        }
                    "table" -> {
                        val keys = def["keys"] as? List<*> ?: continue
                        for (x in (v as? Map<*, *>)?.keys.orEmpty()) {
                            if (x !in keys) errors += "$where.$k: unknown key '$x'"
                        }
                    }
                    "tables" ->
                        (v as? List<*>).orEmpty().forEachIndexed { i, t ->
                            @Suppress("UNCHECKED_CAST")
                            check(def["section"] as String, t as Map<String, Any?>, "$where.$k[$i]")
                        }
                }
            }
        }
        val top = data.filter { (k, v) -> (v !is Map<*, *> && v !is List<*>) || k == "hooks" }
        check("top", top, "top")
        for ((k, v) in data) {
            if (k in top) continue
            when {
                k == "stats" ->
                    for ((sub, t) in v as Map<*, *>) {
                        @Suppress("UNCHECKED_CAST")
                        check("stats.$sub", t as Map<String, Any?>, "stats.$sub")
                    }
                v is List<*> ->
                    v.forEachIndexed { i, t ->
                        @Suppress("UNCHECKED_CAST")
                        check("$k[]", t as Map<String, Any?>, "$k[$i]")
                    }
                else -> {
                    @Suppress("UNCHECKED_CAST")
                    check(k, v as Map<String, Any?>, k)
                }
            }
        }
        // `heal` needs its loc, option, cooldown and all three lines.
        // (Named apart from npc.heal_percent's `heal` below: the c7 merge brought both into this function.)
        val arenaHeal = data.table("arena").table("heal")
        if (arenaHeal.isNotEmpty()) {
            for (k in listOf("target", "op", "message", "too_soon", "in_combat")) if (k !in arenaHeal) errors += "arena.heal needs $k"
            if (((arenaHeal["cooldown_ticks"] as? Number)?.toInt() ?: 0) <= 0) errors += "arena.heal needs cooldown_ticks above 0"
        }
        errors += realmErrors(data.table("arena"))
        // `entry.peek` looks in through the entry's own locs; its npc form needs both keys.
        val entry = data.table("arena").table("entry")
        if ("peek" in entry && entry["kind"] != "loc_op") errors += "arena.entry.peek needs kind = \"loc_op\""
        if (("peek_npc" in entry) != ("peek_npc_op" in entry)) errors += "arena.entry: peek_npc and peek_npc_op go together"
        // heal_percent and hp_scaled (BossHitRulesScript): a share, and levels the npc can have.
        val npcTable = data.table("npc")
        val heal = npcTable["heal_percent"]
        if (heal != null && (heal !is Number || heal.toInt() !in 1..100)) errors += "npc.heal_percent is a share from 1 to 100"
        for ((stat, level) in npcTable.table("hp_scaled")) {
            if (level !is Number || level.toInt() !in 1..5000) errors += "npc.hp_scaled.$stat is a level from 1"
        }
        // undying (BossUndying): no blow kills him, so a key that acts on his last blow or his death can never happen.
        if (npcTable["undying"] == true) {
            for (k in listOf("last_blow_back_to", "gives_up_at", "respawn_ticks", "death_ticks")) {
                if (k in npcTable) errors += "npc.undying: $k never happens, no blow kills him"
            }
            if ("drops" in data) errors += "npc.undying: [drops] never drop, he never dies (top_damage_reward rewards his players)"
        }
        // top_damage_reward (BossTopDamage): all three keys; a count up to MAX_REWARDED (BossTopDamage keeps its own
        // count of every damager, not the npc's hero list of 16).
        val reward = data.table("top_damage_reward")
        if (reward.isNotEmpty()) {
            for (k in listOf("count", "remains", "ticks")) if (k !in reward) errors += "top_damage_reward needs $k"
            val count = reward["count"]
            if (count != null && (count !is Number || count.toInt() !in 1..MAX_REWARDED)) errors += "top_damage_reward.count is from 1 to $MAX_REWARDED"
            val ticks = reward["ticks"]
            if (ticks != null && (ticks !is Number || ticks.toInt() <= 0)) errors += "top_damage_reward.ticks is above 0"
        }
        if (data["quest_boss"] == true) {
            val stats = data.table("stats").keys.map { "stats.$it" }
            for (k in LISTED_BOSS_ONLY) if (k in data || k in stats) errors += "$k does nothing for a quest_boss"
        }
        for (special in data.tables("specials")) {
            val own = "effect" in special || "params" in special
            if (own == "effects" in special) errors += "special '${special["name"]}': either effect (with params) or effects"
        }
        return errors
    }

    /** `[npc] death_ticks` at most (npc_anim_skeletons' longest death, ~10 s). */
    private const val MAX_DEATH_TICKS = 17

    /** Keys and sections the toolkit and the arenas read, which know only the bosses of [BossSpecFiles.all]. */
    private val LISTED_BOSS_ONLY =
        listOf("index", "kc_key", "hooks", "phases", "arena", "drops", "tips", "stats.story", "stats.hard", "stats.solo", "top_damage_reward")

    /** `[top_damage_reward] count` at most: players ranked by damage, a few world-boss crowds' worth. */
    private const val MAX_REWARDED = 64

    /**
     * `realm` and `sanity` (SCHEMA.md): both opt-in, never half. A realm needs its `offset` ([dx, dz], not both 0), `item`
     * and `op`; sanity needs a realm, its `varbit`, and `every_ticks` and `insane_ticks` above 0, `restore` and `drain`
     * at 0 or above.
     */
    internal fun realmErrors(arena: Map<String, Any?>): List<String> {
        val errors = ArrayList<String>()
        val realm = arena.table("realm")
        if (realm.isNotEmpty()) {
            for (k in listOf("offset", "item", "op")) if (k !in realm) errors += "arena.realm needs $k"
            if ("area" !in arena) errors += "arena.realm needs arena.area (its twin is that area moved)"
            val offset = (realm["offset"] as? List<*>)?.map { (it as? Number)?.toInt() }
            if ("offset" in realm && (offset == null || offset.size != 2 || null in offset || offset.all { it == 0 })) {
                errors += "arena.realm.offset is [dx, dz], not both 0"
            }
            for (k in listOf("item", "op", "allowed_varbit", "visited_varbit")) {
                if (k in realm && (realm[k] as? String).isNullOrBlank()) errors += "arena.realm.$k is a name"
            }
        }
        val sanity = arena.table("sanity")
        if (sanity.isNotEmpty()) {
            if (realm.isEmpty()) errors += "arena.sanity needs arena.realm"
            if ((sanity["varbit"] as? String).isNullOrBlank()) errors += "arena.sanity needs varbit"
            for (k in listOf("every_ticks", "insane_ticks")) {
                if (((sanity[k] as? Number)?.toInt() ?: 0) <= 0) errors += "arena.sanity needs $k above 0"
            }
            for (k in listOf("restore", "drain")) {
                val n = (sanity[k] as? Number)?.toInt()
                if (n == null || n < 0) errors += "arena.sanity needs $k at 0 or above"
            }
            if ("prayer_drain" in sanity && ((sanity["prayer_drain"] as? Number)?.toInt() ?: -1) < 0) {
                errors += "arena.sanity.prayer_drain is 0 or above"
            }
        }
        return errors
    }

    /**
     * `[[arena.ways]]`: each needs `target`, `op`, `land` and `out` (`[x,z,l]` both); the arena's entry a `loc_op` one that
     * works both ways (`exit.kind = "via_entry"`); no loc twice, the entry's included. Nothing else is read.
     */
    private fun ways(arena: Map<String, Any?>): List<SpecWay> {
        val rows = arena.tables("ways")
        if (rows.isEmpty()) return emptyList()
        val entry = arena.table("entry")
        if (entry["kind"] != "loc_op" || arena.table("exit")["kind"] != "via_entry") {
            throw BossSpecException("boss spec: arena.ways needs a loc_op entry with exit.kind = \"via_entry\"")
        }
        val seen = (entry["target"] as? List<*>)?.map { it.toString() }?.toMutableSet() ?: mutableSetOf(entry["target"].toString())
        return rows.map { row ->
            val target = row["target"] as? String ?: throw BossSpecException("boss spec: an arena.ways row needs a loc 'target'")
            val op = row["op"] as? String ?: throw BossSpecException("boss spec: arena.ways '$target' needs an 'op' label")
            fun side(k: String): SpecCoord {
                val c = row[k] as? List<*>
                if (c == null || c.size != 3 || c.any { it !is Number }) throw BossSpecException("boss spec: arena.ways '$target' needs '$k' = [x, z, level]")
                return coord(c)
            }
            val way = SpecWay(target, op, side("land"), side("out"))
            if (way.land == way.out) throw BossSpecException("boss spec: arena.ways '$target': 'land' and 'out' are one tile")
            if (!seen.add(target)) throw BossSpecException("boss spec: arena.ways '$target' is the entry's loc or listed twice")
            way
        }
    }

    private fun coord(xz: Any?, level: Any? = null): SpecCoord {
        val l = xz as List<*>
        val lvl = (level as? Number)?.toInt() ?: (l.getOrNull(2) as? Number)?.toInt() ?: 0
        return SpecCoord((l[0] as Number).toInt(), (l[1] as Number).toInt(), lvl)
    }

    private fun Map<String, Any?>.str(k: String): String =
        this[k] as? String ?: throw BossSpecException("missing string '$k'")

    private fun Map<String, Any?>.int(k: String, default: Int? = null): Int =
        (this[k] as? Number)?.toInt() ?: default ?: throw BossSpecException("missing int '$k'")

    private fun Map<String, Any?>.strList(k: String): List<String> =
        (this[k] as? List<*>).orEmpty().map { it.toString() }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.table(k: String): Map<String, Any?> =
        this[k] as? Map<String, Any?> ?: emptyMap()

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.tables(k: String): List<Map<String, Any?>> =
        (this[k] as? List<Map<String, Any?>>).orEmpty()
}
