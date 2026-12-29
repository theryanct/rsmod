package org.rsmod.api.player.features

import kotlin.math.roundToInt
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.varp.VarpType

/**
 * Local pet-server feature toggles, saved per character in server-only varps (so they persist
 * through the normal varp save path and change live with no reboot).
 *
 * Each toggle is stored as two bits of `feature_flags`: `0` = use [Feature.defaultOn], `1` = on,
 * `2` = off. Per-skill xp multipliers live in one varp per skill, in hundredths; `0` means "not
 * set", which falls back to [skillXpDefaults] and then to [Player.xpRate]. The Slayer point
 * multiplier is a whole number in `feature_slayer_points` (`0` = not set = 1x).
 */
public enum class Feature(
    public val key: String,
    public val displayName: String,
    public val defaultOn: Boolean,
    internal val slot: Int,
    private val declaredCategory: FeatureCategory? = null,
) {
    InfiniteRun("run", "Infinite run energy", defaultOn = true, slot = 0, declaredCategory = FeatureCategory.Movement),
    InfinitePrayer("prayer", "Infinite prayer", defaultOn = false, slot = 1, declaredCategory = FeatureCategory.Combat),
    InfiniteHealth("health", "Infinite health", defaultOn = false, slot = 2, declaredCategory = FeatureCategory.Combat),
    InfiniteRunes("runes", "Infinite runes", defaultOn = true, slot = 3, declaredCategory = FeatureCategory.Combat),
    NoHomeTeleportCooldown(
        "hometele",
        "No home teleport cooldown",
        defaultOn = true,
        slot = 4,
        declaredCategory = FeatureCategory.Movement,
    ),
    AutoResumeGathering(
        "autoresume",
        "Auto-resume gathering",
        defaultOn = true,
        slot = 5,
        declaredCategory = FeatureCategory.Skilling,
    ),
    NotedGathering("notedgather", "Noted gathering", defaultOn = true, slot = 6, declaredCategory = FeatureCategory.Skilling),
    NotedDrops("noteddrops", "Noted combat drops", defaultOn = true, slot = 7, declaredCategory = FeatureCategory.Loot),
    BankAnywhere("bankanywhere", "Bank anywhere", defaultOn = true, slot = 8, declaredCategory = FeatureCategory.Movement),
    /**
     * Content locked behind quests (e.g. Runecraft behind Rune Mysteries); off = no gating. On by
     * default (Ryan 2026-12-09): new characters (stored bits 0) get gates; a stored on/off is kept.
     */
    QuestGates(
        "questgates",
        "Quest requirements gate content",
        defaultOn = true,
        slot = 9,
        declaredCategory = FeatureCategory.Quests,
    ),
    /** Pickpocket the same npc again after a success; re-steal from a restocked stall. */
    AutoRepeatThieving(
        "autothieve",
        "Auto-repeat thieving",
        defaultOn = true,
        slot = 10,
        declaredCategory = FeatureCategory.Skilling,
    ),
    /**
     * Clue scrolls stack with no limit: a clue drop while you already hold (or bank) a clue of
     * that tier gives a stackable scroll box instead; off = no drop (the old one-per-tier rule).
     */
    UnlimitedClues(
        "unlimitedclues",
        "Unlimited stacked clue scrolls",
        defaultOn = true,
        slot = 11,
        declaredCategory = FeatureCategory.Loot,
    ),

    /**
     * Gathered nodes (trees, rocks, ...) skip their deplete/stump/despawn step, so the player can
     * keep gathering the same node. XP and resource rolls are unchanged.
     */
    ResourcesNeverDeplete(
        "nodeplete",
        "Resources never deplete",
        defaultOn = true,
        slot = 12,
        declaredCategory = FeatureCategory.Skilling,
    ),
    /** OSRS aggression: monsters the Wiki marks aggressive attack players up to 2x their level. */
    MonsterAggression(
        "aggression",
        "Monster aggression",
        defaultOn = true,
        slot = 13,
        declaredCategory = FeatureCategory.Combat,
    ),
    /**
     * Ryan (QoL): every completed rooftop lap puts marks of grace straight into the inventory (else
     * the bank, else the floor), 1 x the minigame point multiplier. Off = the OSRS chance of one
     * appearing on the course.
     */
    MarksOfGracePerLap(
        "marksperlap",
        "Marks of grace per lap",
        defaultOn = true,
        slot = 14,
        declaredCategory = FeatureCategory.Skilling,
    ),
    /**
     * Ryan (QoL, 2026-11-29): High/Low Alchemy casts on the whole stack and Superheat Item smelts
     * every ore set in one go (as many as the runes allow; xp, coins and bars for every cast). Off
     * = one cast, as in OSRS.
     */
    BulkItemSpells(
        "bulkspells",
        "Bulk item spells",
        defaultOn = true,
        slot = 15,
        declaredCategory = FeatureCategory.Skilling,
    ),
    /**
     * Authored (not Wiki): a game message to every player when a shooting star lands, naming the
     * landing region only (the telescope's precision). Stands in for the out-of-game star lists
     * OSRS players use. Off = find stars the OSRS way (telescope, searching).
     */
    StarLandingAlerts(
        "staralerts",
        "Star landing alerts",
        defaultOn = true,
        slot = 16,
        declaredCategory = FeatureCategory.Skilling,
    ),
    /**
     * Authored (not Wiki; Ryan): Waterbirth Island Dungeon's door-supports fall to any ranged or
     * magic hit, from any side. Off = OSRS: your own door's support can't be hit from the front
     * (another player, or a rune thrownaxe's Chainhit from a side path, knocks it down).
     */
    WaterbirthDoorSupports(
        "waterbirthsupports",
        "Waterbirth door-supports fall to any hit",
        defaultOn = true,
        slot = 19,
        declaredCategory = FeatureCategory.Combat,
    ),
    /**
     * Authored (not Wiki; Ryan): the enchanted gem's Contact gives the full Slayer master menu from
     * anywhere (task, cancel, block, rewards, switching masters), and finishing a task assigns the
     * next one at once. Off = visit masters the OSRS way.
     */
    RemoteSlayer(
        "remoteslayer",
        "Remote Slayer",
        defaultOn = true,
        slot = 18,
        declaredCategory = FeatureCategory.Combat,
    ),
    /**
     * Barrows tunnels as in OSRS: locked doors in a random layout per run, a monster on each door
     * opened, and the chest-room puzzle. Off (default, per Ryan) = every door open, no puzzle.
     */
    BarrowsDoorsPuzzle(
        "barrowsdoors",
        "Barrows doors + puzzle",
        defaultOn = false,
        slot = 17,
        declaredCategory = FeatureCategory.Combat,
    ),
    /**
     * `::book next` / `::book prev` cycle the spellbooks without an altar (Ryan 2026-12-06: he
     * hates swapping books). Interim for Prev/Next buttons on the magic tab, which need a cache edit.
     */
    SpellbookBrowse(
        "bookbrowse",
        "Spellbook browsing (::book next/prev)",
        defaultOn = true,
        slot = 22,
        declaredCategory = FeatureCategory.Combat,
    ),
    /**
     * OSRS Settings > Chat > "Loot drop notifications": a game message for every npc drop worth at
     * least the threshold ([lootNotifyThreshold], Grand Exchange price x count). Here because the
     * All Settings toggle is client-only and never reaches the server. Off by default, as in OSRS.
     */
    LootDropNotifications(
        "lootnotify",
        "Valuable drop notifications",
        defaultOn = false,
        slot = 20,
        declaredCategory = FeatureCategory.Loot,
    ),
    /**
     * OSRS "Untradeable loot notifications": a game message for every untradeable npc drop. Wiki:
     * only with loot drop notifications enabled. Off by default.
     */
    UntradeableLootNotifications(
        "untradeablenotify",
        "Untradeable drop notifications",
        defaultOn = false,
        slot = 21,
        declaredCategory = FeatureCategory.Loot,
    ),
    /**
     * Ryan (2026-12-07): the collection log's "new item" popup, as OSRS's All Settings option
     * (varbit option_collection_new_item bit 1) does; that client toggle doesn't reach the server
     * yet, so this turns it on from here. Off by default.
     */
    CollectionLogPopup(
        "clogpopup",
        "Collection log popup",
        defaultOn = false,
        slot = 23,
        declaredCategory = FeatureCategory.Other,
    );

    /**
     * The menu category: declared on the entry, else by enum name (features added on other
     * branches before they declare one), else [FeatureCategory.Other].
     */
    public val category: FeatureCategory
        get() = declaredCategory ?: FeatureCategory.byFeatureName[name] ?: FeatureCategory.Other

    public companion object {
        public fun forKey(key: String): Feature? =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
    }
}

/** Top-level groups of the `::features` menu, in menu order. */
public enum class FeatureCategory(public val displayName: String) {
    Movement("Movement & Travel"),
    Combat("Combat"),
    Skilling("Skilling"),
    Loot("Loot"),
    Quests("Quests"),
    Other("Other");

    internal companion object {
        /** Categories for features that don't declare one yet (merged from other branches). */
        val byFeatureName: Map<String, FeatureCategory> =
            mapOf("QuestGates" to Quests, "AutoRepeatThieving" to Skilling)
    }
}

/**
 * Per-skill xp multiplier used when the player hasn't set one (replaces the old fixed
 * `SkillXpRateOverrides`). Empty: every multiplier defaults to 1x (rsmod-backlog#117; owner's
 * decision 12-28). A player who wants another rate sets it, and a rate already set is kept.
 */
private val skillXpDefaults: Map<StatType, Double> by lazy { emptyMap() } // hashed key: lazy

/** The default multiplier for [stat] when the player hasn't set one, if any. */
public fun skillXpDefault(stat: StatType): Double? =
    skillXpDefaults.entries.firstOrNull { it.key.isType(stat) }?.value

public fun Player.isFeatureOn(feature: Feature): Boolean =
    when (featureState(feature)) {
        STATE_ON -> true
        STATE_OFF -> false
        else -> feature.defaultOn
    }

public fun Player.setFeature(feature: Feature, on: Boolean) {
    val varp = FeatureVarps.flagsFor(feature.slot)
    val shift = (feature.slot % SLOTS_PER_VARP) * 2
    val cleared = vars[varp] and (0b11 shl shift).inv()
    val state = if (on) STATE_ON else STATE_OFF
    VarPlayerIntMapSetter.set(this, varp, cleared or (state shl shift))
    syncFeatureClientVars()
}

/**
 * Mirrors toggles the client draws itself. Infinite runes: the spellbook's `magic_runecount` proc
 * (cs2 19) counts runes as free while `fountain_of_rune_active` is set (Jagex's Fountain of Rune
 * flag), so unlocked spells look castable; level and quest locks are separate checks and stay dim.
 * Call on login and after any toggle change.
 */
public fun Player.syncFeatureClientVars() {
    val freeRunes = if (isFeatureOn(Feature.InfiniteRunes)) 1 else 0
    if (vars[varbits.fountain_of_rune_active] != freeRunes) {
        VarPlayerIntMapSetter.set(this, varbits.fountain_of_rune_active, freeRunes)
    }
}

private fun Player.featureState(feature: Feature): Int =
    (vars[FeatureVarps.flagsFor(feature.slot)] shr ((feature.slot % SLOTS_PER_VARP) * 2)) and 0b11

/** Two bits per toggle: 16 toggles per flags varp (slots 16+ go in `feature_flags_2`). */
private const val SLOTS_PER_VARP = 16

/** The player's own multiplier for [stat], or `null` if they haven't set one. */
public fun Player.skillXpOverride(stat: StatType): Double? {
    val varp = FeatureVarps.skillXp(stat) ?: return null
    val hundredths = vars[varp]
    return if (hundredths <= 0) null else hundredths / 100.0
}

/** Sets (or with `null`, clears) the player's multiplier for [stat]. */
public fun Player.setSkillXpOverride(stat: StatType, rate: Double?) {
    val varp = FeatureVarps.skillXp(stat) ?: return
    val hundredths = if (rate == null) 0 else (rate * 100).roundToInt().coerceAtLeast(1)
    VarPlayerIntMapSetter.set(this, varp, hundredths)
}

/**
 * Effective xp multiplier for [stat]: the player's override, then the skill default, then [rate]
 * (normally [Player.xpRate]). Overrides replace the personal rate; they don't stack with it.
 */
public fun Player.skillXpRate(stat: StatType, rate: Double = xpRate): Double =
    skillXpOverride(stat) ?: skillXpDefault(stat) ?: rate

/** Whole-number multiplier on Slayer task points (incl. streak milestones); default 1. */
public val Player.slayerPointMultiplier: Int
    get() = vars[FeatureVarps.slayerPoints].takeIf { it > 0 } ?: 1

/** Sets (or with `null`, resets to 1x) the Slayer point multiplier. */
public fun Player.setSlayerPointMultiplier(multiplier: Int?) {
    val value = multiplier?.coerceIn(1, MAX_SLAYER_POINT_MULTIPLIER) ?: 0
    VarPlayerIntMapSetter.set(this, FeatureVarps.slayerPoints, value)
}

public const val MAX_SLAYER_POINT_MULTIPLIER: Int = 1000

/**
 * Whole-number multiplier on minigame reward points (one global rate: MTA pizazz, GotR, Tempoross
 * permits, Wintertodt, Tithe Farm, Motherlode Mine golden nuggets (nuggets only, not ores), ...);
 * default 1 (Ryan: every multiplier defaults to 1x).
 */
public val Player.minigamePointMultiplier: Int
    get() = vars[FeatureVarps.minigamePoints].takeIf { it > 0 } ?: 1

/** Sets (or with `null`, resets to 1x) the minigame point multiplier. */
public fun Player.setMinigamePointMultiplier(multiplier: Int?) {
    val value = multiplier?.coerceIn(1, MAX_MINIGAME_POINT_MULTIPLIER) ?: 0
    VarPlayerIntMapSetter.set(this, FeatureVarps.minigamePoints, value)
}

/**
 * [base] minigame reward points scaled by the player's multiplier. Every minigame that awards a
 * reward currency goes through this; a positive award stays at least 1.
 */
public fun Player.minigamePoints(base: Int): Int {
    if (base <= 0) return base
    val scaled = base.toLong() * minigamePointMultiplier
    return scaled.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
}

public const val MAX_MINIGAME_POINT_MULTIPLIER: Int = 1000

/**
 * Ryan (QoL): "Thieving success" multiplier in tenths (10 = 1x, 15 = 1.5x); default 1x (every
 * multiplier defaults to 1x). [THIEVING_NEVER_FAIL] means every thieving roll succeeds.
 */
public val Player.thievingSuccessTenths: Int
    get() = vars[FeatureVarps.thievingSuccess].takeIf { it > 0 } ?: THIEVING_SUCCESS_DEFAULT

/** Sets (or with `null`, resets to 1x) the thieving success multiplier, in tenths. */
public fun Player.setThievingSuccessTenths(tenths: Int?) {
    val value = tenths?.coerceIn(1, THIEVING_NEVER_FAIL) ?: 0
    VarPlayerIntMapSetter.set(this, FeatureVarps.thievingSuccess, value)
}

/** True when the player picked "never fail". */
public val Player.thievingNeverFails: Boolean
    get() = thievingSuccessTenths >= THIEVING_NEVER_FAIL

/**
 * A thieving success chance (0..1, already including gloves/cape/diary boosts) with the player's
 * multiplier applied, capped at 100%. Every thieving roll goes through this.
 */
public fun Player.thievingChance(chance: Double): Double =
    if (thievingNeverFails) 1.0 else (chance * thievingSuccessTenths / 10.0).coerceIn(0.0, 1.0)

/** Readable multiplier: "1x", "1.5x", "never fail". */
public val Player.thievingSuccessLabel: String
    get() =
        if (thievingNeverFails) {
            "never fail"
        } else {
            val tenths = thievingSuccessTenths
            if (tenths % 10 == 0) "${tenths / 10}x" else "${tenths / 10}.${tenths % 10}x"
        }

public const val THIEVING_SUCCESS_DEFAULT: Int = 10

/**
 * Bosses (Ryan): difficulty, auto protection prayer and the boss drop multiplier, packed in the
 * `feature_boss` varp (0 = every default): bits 0-1 difficulty, bit 2 set = auto-prayer OFF, bits
 * 8-23 the drop multiplier (0 = 1x).
 */
public enum class BossDifficulty(public val label: String, public val damagePercent: Int) {
    /** Exact OSRS Wiki stats. */
    Normal("Normal", 100),
    /** Bosses hit for half. */
    Story("Story", 50),
    /** Bosses hit a quarter harder. */
    Hard("Hard", 125),
}

public val Player.bossDifficulty: BossDifficulty
    get() = BossDifficulty.entries.getOrNull(vars[FeatureVarps.boss] and 0b11) ?: BossDifficulty.Normal

public fun Player.setBossDifficulty(difficulty: BossDifficulty) {
    val value = (vars[FeatureVarps.boss] and 0b11.inv()) or difficulty.ordinal
    VarPlayerIntMapSetter.set(this, FeatureVarps.boss, value)
}

/** Auto protection prayer against bosses (default ON); it drains prayer points normally. */
public val Player.bossAutoPrayer: Boolean
    get() = vars[FeatureVarps.boss] and BOSS_AUTO_PRAYER_OFF == 0

public fun Player.setBossAutoPrayer(on: Boolean) {
    val packed = vars[FeatureVarps.boss]
    val value = if (on) packed and BOSS_AUTO_PRAYER_OFF.inv() else packed or BOSS_AUTO_PRAYER_OFF
    VarPlayerIntMapSetter.set(this, FeatureVarps.boss, value)
}

/** Whole-number boss drop multiplier (rolls of the boss's drop table per kill); default 1. */
public val Player.bossDropMultiplier: Int
    get() = ((vars[FeatureVarps.boss] shr 8) and 0xFFFF).takeIf { it > 0 } ?: 1

/** Sets (or with `null`, resets to 1x) the boss drop multiplier. */
public fun Player.setBossDropMultiplier(multiplier: Int?) {
    val mult = multiplier?.coerceIn(1, MAX_BOSS_DROP_MULTIPLIER) ?: 0
    val value = (vars[FeatureVarps.boss] and (0xFFFF shl 8).inv()) or (mult shl 8)
    VarPlayerIntMapSetter.set(this, FeatureVarps.boss, value)
}

public const val MAX_BOSS_DROP_MULTIPLIER: Int = 100
private const val BOSS_AUTO_PRAYER_OFF = 0b100
public const val THIEVING_NEVER_FAIL: Int = 9999

/** Every toggle back to its default, every skill xp rate cleared, Slayer points back to 1x. */
/** The valuable drop notification threshold in coins ([LOOT_NOTIFY_DEFAULT] until the player sets one). */
public val Player.lootNotifyThreshold: Int
    get() = vars[FeatureVarps.lootNotifyValue].takeIf { it > 0 } ?: LOOT_NOTIFY_DEFAULT

/** Sets (or with `null`, resets to the default) the valuable drop notification threshold. */
public fun Player.setLootNotifyThreshold(coins: Int?) {
    VarPlayerIntMapSetter.set(this, FeatureVarps.lootNotifyValue, coins?.coerceIn(1, LOOT_NOTIFY_MAX) ?: 0)
}

/**
 * Wiki (Settings, 'Minimum item value needed for loot notification') gives no default, only the
 * 500,000,000 cap; 1 coin (every tradeable drop) stands in until a source says otherwise.
 */
public const val LOOT_NOTIFY_DEFAULT: Int = 1

/** Wiki (Settings): "The maximum value is 500,000,000 coins." */
public const val LOOT_NOTIFY_MAX: Int = 500_000_000

public fun Player.resetAllFeatures() {
    VarPlayerIntMapSetter.set(this, FeatureVarps.flags, 0)
    VarPlayerIntMapSetter.set(this, FeatureVarps.flags2, 0)
    for (index in featureSkillNames.indices) {
        FeatureVarps.skillXpAt(index)?.let { VarPlayerIntMapSetter.set(this, it, 0) }
    }
    VarPlayerIntMapSetter.set(this, FeatureVarps.slayerPoints, 0)
    VarPlayerIntMapSetter.set(this, FeatureVarps.minigamePoints, 0)
    VarPlayerIntMapSetter.set(this, FeatureVarps.thievingSuccess, 0)
    VarPlayerIntMapSetter.set(this, FeatureVarps.boss, 0)
    VarPlayerIntMapSetter.set(this, FeatureVarps.lootNotifyValue, 0)
    syncFeatureClientVars()
}

private const val STATE_ON = 1
private const val STATE_OFF = 2

/** Stat internal names that have a per-skill xp varp, in stat id order. */
public val featureSkillNames: List<String> =
    listOf(
        "attack",
        "defence",
        "strength",
        "hitpoints",
        "ranged",
        "prayer",
        "magic",
        "cooking",
        "woodcutting",
        "fletching",
        "fishing",
        "firemaking",
        "crafting",
        "smithing",
        "mining",
        "herblore",
        "agility",
        "thieving",
        "slayer",
        "farming",
        "runecrafting",
        "hunter",
        "construction",
        "sailing",
    )

internal object FeatureVarps : VarpReferences() {
    val flags = find("feature_flags")
    /** Custom varp (65426, ui range): toggle slots 16-31. */
    val flags2 = find("feature_flags_2")

    fun flagsFor(slot: Int): VarpType = if (slot < 16) flags else flags2
    val slayerPoints = find("feature_slayer_points")
    val minigamePoints = find("feature_minigame_points")
    /** Custom varp (65001, skilling range): the thieving success multiplier in tenths. */
    val thievingSuccess = find("feature_thieving_success")
    /** Custom varp (65813, world range): boss settings, see [BossDifficulty]. */
    val boss = find("feature_boss")
    /** Custom varp (65832, world range): the valuable drop threshold in coins (0 = default). */
    val lootNotifyValue = find("loot_notify_value")

    private val skillXp: List<VarpType> = featureSkillNames.map { find("feature_skillxp_$it") }

    // featureSkillNames is in stat id order.
    fun skillXp(stat: StatType): VarpType? = skillXp.getOrNull(stat.id)

    fun skillXpAt(index: Int): VarpType? = skillXp.getOrNull(index)
}
