package org.rsmod.content.quests.framework.spec

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.toml.TomlFactory
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.content.quests.framework.QuestDialogue

/**
 * A quest spec (content/quests/specs/<key>.toml, format in QUEST_SCHEMA.md). The quest's own
 * script (its Kotlin anchor) declares the QuestDef from it and calls [QuestSpecRunner.bind].
 */
public data class QuestSpec(
    val key: String,
    val name: String,
    val wikiPage: String,
    val varp: String?,
    val varbit: String?,
    val complete: Int,
    val questPoints: Int,
    val scrollObj: String,
    val dialogue: String,
    val qh: String?,
    val listRow: String?,
    /** Kotlin hooks the anchor registers ([QuestSpecHooks]); every `hook:` names one. */
    val hooks: List<String>,
    val requirements: Requirements,
    val items: Map<String, List<String>>,
    val journal: List<JournalRule>,
    val talks: List<Talk>,
    val interacts: List<Interact>,
    val spawns: List<Spawn>,
    val followers: List<Follower>,
    val drops: List<Drop>,
    val rewards: Rewards,
    /** v5 extension 8: `[[kills]]`. */
    val kills: List<Kill> = emptyList(),
    /** v5: hand-in lists run by the `hand_in:<key>` action. */
    val handIns: List<HandIn> = emptyList(),
    /** v5: locs/npcs the quest's code owns outside the spec (documentation; linted, not bound). */
    val external: List<External> = emptyList(),
    /** The QuestDef's name when it differs from the Wiki page (RFD subquests: page "Recipe for
     *  Disaster/Freeing Pirate Pete", def "Freeing Pirate Pete"). Null = [name]. */
    val defName: String? = null,
    /**
     * `[quest.hook_states]`: the progress values each `hook:` action can set ("complete" allowed),
     * and `kotlin:<name>` transitions the quest's Kotlin makes with no spec action ("A->B", or "N"
     * from any state). Read by the grader's progression walk and SpecPlayer's planner.
     */
    val hookStates: Map<String, List<String>> = emptyMap(),
    /**
     * v5 (extension 12-09) `[item_sources]`: where a player gets a quest item (obj -> [ItemSource]). SpecPlayer walks
     * it for real; an item a step needs with no source (and no `[[drops]]` row) is granted and
     * reported as a gap. The game never reads it.
     */
    val itemSources: Map<String, ItemSource> = emptyMap(),
    /**
     * v5 (extension 3, 12-09) `[specplayer] pins = { <var> = { value = N, reason = ".." } }`: a var
     * SpecPlayer sets before the run that the quest's Kotlin also writes (a declared pin, not a
     * stand_in gap). Every pin is a TSV `pin` row; new pins get checker rule-9 review. The quest's
     * own state varp/varbit is never pinnable. SpecPlayer only; the game never reads it.
     */
    val pins: Map<String, Pin> = emptyMap(),
    /**
     * `[speakers]` (v5 extension, 12-22): a dialogue speaker name (as the `.dialogue` lines write it) -> the npc
     * whose chathead says that name's lines when another npc is talked to (Vale Totems: Ranulph and Isadora in
     * one conversation). Optional: without it every non-player line is the talked-to npc's, as before.
     */
    val speakers: Map<String, String> = emptyMap(),
    /**
     * `[quest.leave_hooks]` (v5 extension, 12-26): `hook name = [stage conditions]`, clean-up hooks ([QuestSpecHooks.leave])
     * run for a player in those stages as they log out, log in or die ([QuestLeaveHooks]): a place of the quest (a ship,
     * a room) freed when its player leaves it without its own way out. Optional: without it nothing runs.
     */
    val leaveHooks: Map<String, List<String>> = emptyMap(),
    /**
     * `[quest.rounds]` (v5 extension 11, 12-26): `round name = [spawn:/despawn: actions]`, a fight of personal spawns the
     * quest's Kotlin starts by name only ([QuestSpecHooks.startRound], [QuestSpecHooks.endRound]): no other action, so the
     * spawns stay the spec's. Starting one clears what the player killed of it ([killed] predicate); starting it again
     * while its npcs live spawns nothing twice. Optional: without it nothing runs.
     */
    val rounds: Map<String, List<String>> = emptyMap(),
    /**
     * `[quest.hazards]` (v5 extension 11, off by default): `name = { every, land_ticks, tile_spotanim, land_spotanim?,
     * damage = [on the tile, within one tile?], when = [...] }`, thrown at each player while `when` holds
     * (QuestHazards). Its spotanims are checked against the cache as the spec is bound.
     */
    val hazards: Map<String, Hazard> = emptyMap(),
) {
    public data class Hazard(
        val every: Int,
        val landTicks: Int,
        val tileSpotanim: String,
        val landSpotanim: String?,
        val damage: List<Int>,
        val whenAll: List<String>,
    )

    public data class Pin(val value: Int, val reason: String)

    /**
     * `shop:<npc>`, `drop:<npc>@x,z,level` (kill it there, pick the drop up),
     * `spawn:x,z,level` (a ground spawn), `locker:<loc>@x,z,level` or `locker:<loc>/<op>@x,z,level`
     * (op defaults to "Search"), `supply:` (a Wiki Quest details "items required" item the player
     * brings: granted and logged as setup; anything obtained during the quest needs a real source).
     */
    public data class ItemSource(val kind: String, val target: String?, val op: String?, val at: List<Int>?) {
        public companion object {
            private val RE = Regex("""^(shop|drop|spawn|locker|supply|make):([^@/]*)(?:/([^@]+))?(?:@(-?\d+),(-?\d+),(\d+))?$""")

            public fun parse(obj: String, text: String): ItemSource {
                val m = RE.find(text.trim()) ?: throw QuestSpecException("item_sources.$obj: bad source '$text'")
                val (kind, rawTarget, op, x, z, l) = m.destructured
                val at = if (x.isEmpty()) null else listOf(x.toInt(), z.toInt(), l.toInt())
                fun need(ok: Boolean, what: String) { if (!ok) throw QuestSpecException("item_sources.$obj: '$text' $what") }
                when (kind) {
                    "shop" -> need(rawTarget.isNotEmpty() && op.isEmpty(), "needs shop:<npc>[@x,z,level] (the shopkeeper's tile: SpecPlayer walks there and buys)")
                    "drop" -> need(rawTarget.isNotEmpty() && at != null && op.isEmpty(), "needs drop:<npc>@x,z,level")
                    "spawn" -> {
                        val c = Regex("""^(-?\d+),(-?\d+),(\d+)$""").find(rawTarget)
                        need(c != null && op.isEmpty(), "needs spawn:x,z,level")
                        return ItemSource(kind, null, null, c!!.groupValues.drop(1).map(String::toInt))
                    }
                    "locker" -> need(rawTarget.isNotEmpty() && at != null, "needs locker:<loc>[/<op>]@x,z,level")
                    // A Wiki {{Quest details}} "items required" item the player brings in (rule 2):
                    // granted when missing and logged as setup, not a gap. Never for in-quest items.
                    "supply" -> need(rawTarget.isEmpty() && at == null && op.isEmpty(), "is plain supply: (Quest details item)")
                    // v5 extension 4: made in the backpack, <used> on <target> (the spec's [[interact]]
                    // obj/use rule gives it); SpecPlayer sources both, then plays the use.
                    "make" -> need(Regex("""^\w+>\w+$""").matches(rawTarget) && at == null && op.isEmpty(), "needs make:<used>><target> (two obj names)")
                }
                return ItemSource(kind, rawTarget.ifEmpty { null }, op.ifEmpty { if (kind == "locker") "Search" else null }, at)
            }
        }
    }

    public data class Requirements(
        val quests: List<String>,
        val skills: List<Skill>,
        val qp: Int,
        val refuse: String?,
        /** v4: minimum combat level (0 = none). */
        val combat: Int = 0,
    ) {
        val isEmpty: Boolean
            get() = quests.isEmpty() && skills.isEmpty() && qp == 0 && combat == 0
    }

    public data class Skill(val stat: String, val level: Int, val boostable: Boolean)

    public data class JournalRule(val whenAll: List<String>, val step: Int)

    public data class Talk(
        val npcs: List<String>,
        /** Objs (or one `[items]` set) whose use on the npc runs the same talk. */
        val useItems: List<String>,
        val rules: List<TalkRule>,
        /** Transcript `cond` text -> predicate. */
        val conditions: Map<String, String>,
        /** Transcript option label -> actions. */
        val options: Map<String, List<String>>,
        /** Transcript option label -> predicate (hidden while false). */
        val visible: Map<String, String>,
        /** v3: this talk is also the npc's conversation when no quest wants the player. */
        val default: Boolean,
        /**
         * When the quest wants the player (its entry in a shared npc's menu): a rule applies and, as well, all of these
         * hold. Empty (absent): a rule applies. Lets a [default] talk keep its plain conversation without offering the
         * quest there.
         */
        val wants: List<String> = emptyList(),
        /**
         * Opt-in: transcript speaker -> npc for this talk's sections only, over the quest's `[speakers]` (a scene whose
         * people are other npcs of the same names: the Varrock meeting's leaders). Each npc must exist and each name
         * must say a line (the bind fails).
         */
        val speakers: Map<String, String> = emptyMap(),
    ) {
        /**
         * Whether the quest wants the player here ([holds] tests one predicate): a rule applies, and [wants] (if given)
         * holds too. [wants] only narrows: an offer with no rule to run would be a silent Talk-to.
         */
        public fun wanted(holds: (String) -> Boolean): Boolean =
            wants.all(holds) && rules.any { r -> r.whenAll.all(holds) }
    }

    /**
     * A loc or npc op (by label) or an item used on it, outside Talk-to (v2); v4: [obj], an item
     * used on a held item (both orders).
     */
    public data class Interact(
        val loc: String?,
        val npc: String?,
        val obj: String? = null,
        val op: String?,
        val use: List<String>,
        val rules: List<TalkRule>,
        val conditions: Map<String, String>,
        val options: Map<String, List<String>>,
        /** `[interact.speakers]`: as a talk's own ([Talk.speakers]). */
        val speakers: Map<String, String> = emptyMap(),
        /**
         * `ap = <tiles>` (v5 extension 10, loc ops only): the op also runs from up to that many tiles away with line of
         * sight, for a loc no tile beside it reaches (debris in water). The op's own walk-up stays bound too.
         */
        val ap: Int? = null,
    )

    public data class Spawn(
        val key: String,
        val npc: String,
        val at: List<Int>,
        val lifetime: Int,
        val attack: Boolean,
        /**
         * `aggro_range = <tiles>` (v5 extension 11, off by default): it goes for its owner, only them, once they are this
         * close (1..[QuestSpecs.MAX_AGGRO_RANGE]) on its level with line of sight, and not while they are in a chat, a jump
         * or a scene ([TempSpawns]).
         */
        val aggroRange: Int? = null,
        /**
         * `owner_only = true` (v5 extension 11, off by default): nobody but its owner fights it: anyone else's Attack or
         * spell is refused, and a hit from them that gets past that lands 0 ([TempSpawns]).
         */
        val ownerOnly: Boolean = false,
        /**
         * `keep = true` (off by default): one whose lifetime runs out unkilled comes back where it stood while its owner
         * is online, wherever it was spawned from (TempSpawns' keep); its despawn, its kill or the owner's logout ends it.
         * For a quest's companion who must stand there until a step moves on (DS2's Bob and Jardric).
         */
        val keep: Boolean = false,
    )

    public data class Follower(val key: String, val npc: String, val whenAll: List<String>)

    public data class Drop(val npc: String, val obj: String, val count: Int, val whenAll: List<String>)

    /**
     * `[[kills]]` (v5 extension 8): when the player who gets the kill (NpcKilledEvent's hero, nobody else) of [npc] (the
     * spawned type, a multinpc's base) meets [whenAll], [actions] run for them. Var actions run at once; `section` and
     * `mes` then run in a dialogue. A `set_state` here only moves the stage forward.
     *
     * [share] (v5 extension 10, off by default): every player who damaged it instead, who meets [whenAll] and is still
     * within [SHARE_RANGE] tiles of it, each once.
     *
     * [wait] (v5 extension 12, opt-in, off by default): a player too busy for the lines at the kill (a level-up's box,
     * an interface) gets them as soon as they are free, while all of its `when` still hold, for at most its `ticks`;
     * past that, or once one fails, they are dropped as without it. The var actions ran at the kill either way.
     */
    public data class Kill(
        val npc: String,
        val whenAll: List<String>,
        val actions: List<String>,
        val conditions: Map<String, String>,
        val share: Boolean = false,
        val wait: KillWait? = null,
    )

    /** `[[kills]] wait = { when = [...], ticks = N }`: see [Kill.wait]. */
    public data class KillWait(val whenAll: List<String>, val ticks: Int)

    public data class TalkRule(
        val whenAll: List<String>,
        /** The quest-start rule: [Requirements] are checked before it runs. */
        val start: Boolean,
        val section: String?,
        val then: List<String>,
        val after: List<After>,
        val authored: Authored?,
        /**
         * Resume points (opt-in): exact line of [section] -> `set_state:<n>` actions, run just
         * before that line shows; they only move the stage forward, so a replayed line never sets
         * it back. The loader refuses a line the section doesn't say.
         */
        val marks: Map<String, List<String>> = emptyMap(),
        /** Start [section] at its one line saying this (a resume point); refused on no or two matches. */
        val from: String? = null,
        /**
         * Stop [section] after its one top-level line saying this (opt-in): a scene that breaks part-way, its
         * rest picked up by a later talk's [from]. Refused on no or two matches, inside a menu or branch, or
         * with [from].
         */
        val until: String? = null,
        /**
         * Opt-in: actions run before [section] (where the chat happens: a teleport into a scene's room). Only
         * [BEFORE_ACTIONS], and only on a rule with [section]; the loader refuses anything else.
         */
        val before: List<String> = emptyList(),
    )

    public data class After(val ifAll: List<String>, val actions: List<String>)

    public data class Authored(val mood: String, val text: String)

    /**
     * [choice]: v5, documentation of an in-dialogue pick (a `hook:` grants one); never granted here. [keep]: items the
     * quest hands out mid-quest that the player keeps (QuestRewards.keepItems): the real ending doesn't grant them,
     * `::questcomplete` grants each one the player doesn't already own.
     */
    public data class Rewards(
        val lines: List<String>,
        val xp: List<Xp>,
        val items: List<Item>,
        val choice: List<Item> = emptyList(),
        val keep: List<Kept> = emptyList(),
    )

    public data class Xp(val stat: String, val amount: Double)

    public data class Item(val obj: String, val count: Int)

    /** A [Rewards.keep] item: topped up to [count], or [always] granted in full (currency). */
    public data class Kept(val obj: String, val count: Int, val always: Boolean)

    /**
     * v5: items handed in one at a time, each remembered by its [HandInItem.mark] (a varbit/varp
     * name, `<var>:<bit>` for one bit of it, or `<var>=<n>` for a value). `hand_in:<key>` takes every carried, unmarked item,
     * marks it and runs its section; then [last] (all handed: [then] runs too) or [another].
     */
    public data class HandIn(
        val key: String,
        val items: List<HandInItem>,
        val last: String?,
        val another: String?,
        val then: List<String>,
        /** Items taken per `hand_in` (0 = every carried one; 1 = Tegdak's one at a time). */
        val perTalk: Int,
    )

    public data class HandInItem(val obj: String, val mark: String, val section: String?)

    /** v5: exactly one of [loc] / [npc]; [owner] names the code (hook, script) that binds it. */
    public data class External(val loc: String?, val npc: String?, val owner: String, val op: String?)
}

public class QuestSpecException(message: String) : RuntimeException(message)

public object QuestSpecs {
    /** v2..v5 are additive over v1, so all load. */
    public const val SCHEMA_VERSION: Int = 5
    public const val MIN_SCHEMA_VERSION: Int = 1
    private const val DIR = "/org/rsmod/content/quests/specs"

    private val mapper = ObjectMapper(TomlFactory())
    private val cache = HashMap<String, QuestSpec>()

    /**
     * Predicates and actions the runner implements (QUEST_SCHEMA.md "Expressions"). Anything else
     * fails the load, so a spec never carries vocabulary that is silently ignored.
     */
    public val BUILT_PREDICATES: Set<String> =
        setOf(
            "state", "started", "complete", "not_started", "carries", "carries_all", "carries_any",
            "carries_none", "flag", "not_flag", "var", "quest", "quest_started", "skill", "base",
            "follower", "hook", "owns", "wears", "inv_space", "at", "handed", "can_hand_in", "handing", "killed",
        )
    public val BUILT_ACTIONS: Set<String> =
        setOf(
            "set_state", "take", "take_all", "give", "section", "complete", "mes", "set_flag",
            "clear_flag", "set_var", "spawn", "despawn", "follow", "unfollow", "tele", "xp", "diary",
            "hook", "add_var", "hand_in",
        )
    public val BUILT_MOODS: Set<String> = setOf("neutral", "happy", "sad", "angry", "confused", "shocked", "laugh")

    /** Top-level tables the loader reads; any other (spawns, passages…) is not built yet. */
    private val BUILT_TABLES =
        setOf(
            "schema_version", "quest", "requirements", "items", "journal", "talk", "interact",
            "spawns", "followers", "drops", "rewards", "test", "hand_ins", "external", "item_sources", "specplayer",
            "speakers", "kills",
        )

    /** The actions a rule's `before` may run: where the chat happens, nothing a closed chat could lose. */
    public val BEFORE_ACTIONS: Set<String> = setOf("tele", "spawn", "despawn", "mes")

    /** The longest a kill's `wait` may hold its lines for a busy player: 5 minutes. */
    public const val MAX_KILL_WAIT_TICKS: Int = 500

    /**
     * The actions a `[[kills]]` rule may run: var writes (at once) and lines (then, in a dialogue). Opt-in `tele:x,z,level`
     * (at once, the credited player out of the kill's place: Dragon Slayer II's Galvek to Bob's grave): once a rule, and
     * not with `share` (it would move every helper too); a player dying as the kill lands is left to their respawn.
     */
    public val KILL_ACTIONS: Set<String> =
        setOf("set_state", "set_flag", "clear_flag", "set_var", "add_var", "section", "mes", "spawn", "despawn", "tele")

    /** The actions a `[quest.rounds]` list may run (v5 extension 11): the player's own spawns, nothing else. */
    public val ROUND_ACTIONS: Set<String> = setOf("spawn", "despawn")

    /** The farthest a `[[spawns]] aggro_range` reaches (v5 extension 11): a ship's deck. */
    public const val MAX_AGGRO_RANGE: Int = 10

    /** The longest `[[interact]] ap` (v5 extension 10): about a ship's width, no farther than the engine's ap range. */
    public const val MAX_AP: Int = 10

    /** How near a `[[kills]] share` player must still be to the npc when it dies (v5 extension 10). */
    public const val SHARE_RANGE: Int = 15

    /** `[[interact]] ap`: a whole number of tiles in 1..[MAX_AP], on a loc op only; anything else is refused. */
    private fun apTiles(it: Map<String, Any?>, errors: MutableList<String>): Int? {
        if ("ap" !in it) return null
        val raw = it["ap"]
        val where = "[[interact]] ${it["loc"] ?: it["npc"] ?: it["obj"]}: ap"
        val tiles = (raw as? Long)?.toInt() ?: (raw as? Int)
        when {
            tiles == null -> errors += "$where must be a whole number of tiles (got $raw)"
            tiles !in 1..MAX_AP -> errors += "$where must be 1..$MAX_AP tiles (got $tiles)"
            it["loc"] == null -> errors += "$where is for loc ops only"
            it["op"] == null -> errors += "$where needs an op (it is that op from a distance)"
        }
        return tiles
    }

    /** `[[spawns]] aggro_range` (v5 extension 11): a whole number of tiles in 1..[MAX_AGGRO_RANGE]; absent = off. */
    private fun aggroRange(it: Map<String, Any?>, errors: MutableList<String>): Int? {
        val raw = it["aggro_range"] ?: return null
        val where = "[[spawns]] ${it["key"]}: aggro_range"
        val tiles = (raw as? Number)?.toDouble()
        when {
            tiles == null || tiles != Math.floor(tiles) -> errors += "$where must be a whole number of tiles (got $raw)"
            tiles.toInt() !in 1..MAX_AGGRO_RANGE -> errors += "$where must be 1..$MAX_AGGRO_RANGE tiles (got ${tiles.toInt()})"
            else -> return tiles.toInt()
        }
        return null
    }

    /**
     * `[quest.rounds]`'s refusals (v5 extension 11): an empty table, an empty round, an action that isn't spawn:/despawn:
     * (the other checks of each action are [validateExpressions]').
     */
    private fun roundErrors(quest: Map<String, Any?>, spec: QuestSpec): List<String> {
        if ("rounds" !in quest) return emptyList()
        if (quest["rounds"] !is Map<*, *>) return listOf("[quest] rounds must be a table: round name = [spawn:/despawn: actions]")
        if (spec.rounds.isEmpty()) return listOf("[quest] rounds is empty: leave the key out")
        val errors = ArrayList<String>()
        for ((name, actions) in spec.rounds) {
            val where = "[quest] rounds.$name"
            if (actions.isEmpty()) errors += "$where: an empty round"
            for (a in actions) {
                if (a.substringBefore(':') !in ROUND_ACTIONS) errors += "$where: '$a' can't run in a round (only spawn: and despawn:)"
            }
        }
        return errors
    }

    /** `[[spawns]] owner_only` (v5 extension 11): true or false only; absent = off. */
    private fun ownerOnly(it: Map<String, Any?>, errors: MutableList<String>): Boolean {
        val raw = it["owner_only"] ?: return false
        if (raw !is Boolean) errors += "[[spawns]] ${it["key"]}: owner_only must be true or false (got $raw)"
        return raw == true
    }

    /** `[[spawns]] keep`: true or false only; absent = off. */
    private fun keep(it: Map<String, Any?>, errors: MutableList<String>): Boolean {
        val raw = it["keep"] ?: return false
        if (raw !is Boolean) errors += "[[spawns]] ${it["key"]}: keep must be true or false (got $raw)"
        return raw == true
    }

    /** `[[kills]] wait`: a table of `when` (a list) and `ticks` (an int) only; absent = off. */
    private fun killWait(it: Map<String, Any?>, errors: MutableList<String>): QuestSpec.KillWait? {
        val raw = it["wait"] ?: return null
        val where = "[[kills]] ${it["npc"]}: wait"
        if (raw !is Map<*, *>) {
            errors += "$where must be a table { when = [...], ticks = N } (got $raw)"
            return null
        }
        val extra = raw.keys.map { k -> k.toString() } - setOf("when", "ticks")
        if (extra.isNotEmpty()) errors += "$where: unknown keys $extra (only when, ticks)"
        val whenAll = (raw["when"] as? List<*>)?.map { w -> w.toString() } ?: emptyList()
        val ticks = (raw["ticks"] as? Number)?.toInt() ?: 0
        return QuestSpec.KillWait(whenAll, ticks)
    }

    /** `[[kills]] share`: true or false only. */
    private fun shareFlag(it: Map<String, Any?>, errors: MutableList<String>): Boolean {
        val raw = it["share"] ?: return false
        if (raw !is Boolean) errors += "[[kills]] ${it["npc"]}: share must be true or false (got $raw)"
        return raw == true
    }

    /** Keys per table the loader reads; any other key there is not built yet. */
    private val BUILT_KEYS =
        mapOf(
            "quest" to setOf("key", "name", "wiki_page", "varp", "varbit", "complete", "quest_points", "scroll_obj", "dialogue", "qh", "list_row", "hooks", "hook_states", "def_name", "leave_hooks", "rounds", "hazards"),
            "requirements" to setOf("quests", "skills", "qp", "refuse", "combat"),
            "spawns" to setOf("key", "npc", "at", "lifetime", "attack", "aggro_range", "owner_only", "keep"),
            "followers" to setOf("key", "npc", "when"),
            "drops" to setOf("npc", "obj", "count", "when"),
            "kills" to setOf("npc", "when", "do", "conditions", "share", "wait"),
            "rewards" to setOf("lines", "xp", "items", "choice", "keep"),
            "hand_ins" to setOf("key", "items", "last", "another", "then", "per_talk"),
            "external" to setOf("loc", "npc", "owner", "op"),
            "specplayer" to setOf("pins"),
        )

    @Synchronized
    public fun load(key: String): QuestSpec = cache.getOrPut(key) { parse(key, read("$key.toml")) }

    /** Parses [text] as spec [key] (tests). */
    public fun parseText(key: String, text: String): QuestSpec {
        @Suppress("UNCHECKED_CAST")
        return parse(key, mapper.readValue(text, Map::class.java) as Map<String, Any?>)
    }

    private fun read(file: String): Map<String, Any?> {
        val stream =
            QuestSpecs::class.java.getResourceAsStream("$DIR/$file")
                ?: throw QuestSpecException("quest spec file missing from resources: $file")
        @Suppress("UNCHECKED_CAST")
        return stream.use { mapper.readValue(it, Map::class.java) as Map<String, Any?> }
    }

    private fun parse(key: String, data: Map<String, Any?>): QuestSpec {
        val errors = ArrayList<String>()
        val version = (data["schema_version"] as? Number)?.toInt()
        if (version == null || version !in MIN_SCHEMA_VERSION..SCHEMA_VERSION) {
            errors += "schema_version is $version, this loader reads $MIN_SCHEMA_VERSION..$SCHEMA_VERSION"
        }
        for (table in data.keys) if (table !in BUILT_TABLES) errors += "[$table] is not built yet"
        for ((table, keys) in BUILT_KEYS) {
            val rows = (data[table] as? List<*>) ?: listOfNotNull(data[table])
            for (row in rows) {
                (row as? Map<*, *>)?.keys?.forEach { if (it !in keys) errors += "[$table] key '$it' is not built yet" }
            }
        }
        val quest = data.table("quest")
        val req = data.table("requirements")
        val requirements =
            QuestSpec.Requirements(
                quests = req.strings("quests"),
                skills = req.tables("skills").map { QuestSpec.Skill(it.str("stat"), it.int("level"), it["boostable"] as? Boolean ?: false) },
                qp = (req["qp"] as? Number)?.toInt() ?: 0,
                refuse = req["refuse"] as? String,
                combat = (req["combat"] as? Number)?.toInt() ?: 0,
            )
        @Suppress("UNCHECKED_CAST")
        val items = data.table("items").mapValues { (_, v) -> (v as? List<Any?>).orEmpty().map { it.toString() } }
        val journal = data.tables("journal").map { QuestSpec.JournalRule(it.strings("when"), it.int("step")) }
        val talks = data.tables("talk").map { talk(it) }
        val interacts =
            data.tables("interact").map {
                val t = talk(it + ("npcs" to emptyList<String>()))
                QuestSpec.Interact(
                    loc = it["loc"] as? String,
                    npc = it["npc"] as? String,
                    obj = it["obj"] as? String,
                    op = it["op"] as? String,
                    use = it.strings("use"),
                    rules = t.rules,
                    conditions = t.conditions,
                    options = t.options,
                    speakers = t.speakers,
                    ap = apTiles(it, errors),
                )
            }
        val spawns =
            data.tables("spawns").map {
                QuestSpec.Spawn(
                    key = it.str("key"),
                    npc = it.str("npc"),
                    at = it.list("at").map { n -> (n as Number).toInt() },
                    lifetime = (it["lifetime"] as? Number)?.toInt() ?: DEFAULT_SPAWN_LIFETIME,
                    attack = it["attack"] as? Boolean ?: false,
                    aggroRange = aggroRange(it, errors),
                    ownerOnly = ownerOnly(it, errors),
                    keep = keep(it, errors),
                )
            }
        val followers = data.tables("followers").map { QuestSpec.Follower(it.str("key"), it.str("npc"), it.strings("when")) }
        val drops =
            data.tables("drops").map {
                QuestSpec.Drop(it.str("npc"), it.str("obj"), (it["count"] as? Number)?.toInt() ?: 1, it.strings("when"))
            }
        val kills =
            data.tables("kills").map {
                QuestSpec.Kill(
                    npc = it["npc"] as? String ?: "",
                    whenAll = it.strings("when"),
                    actions = it.strings("do"),
                    conditions = it.table("conditions").mapValues { (_, v) -> v.toString() },
                    share = shareFlag(it, errors),
                    wait = killWait(it, errors),
                )
            }
        val rewards = data.table("rewards")
        val handIns =
            data.tables("hand_ins").map { h ->
                QuestSpec.HandIn(
                    key = h.str("key"),
                    items = h.tables("items").map { QuestSpec.HandInItem(it.str("obj"), it.str("mark"), it["section"] as? String) },
                    last = h["last"] as? String,
                    another = h["another"] as? String,
                    then = h.strings("then"),
                    perTalk = (h["per_talk"] as? Number)?.toInt() ?: 0,
                )
            }
        val external =
            data.tables("external").map {
                QuestSpec.External(it["loc"] as? String, it["npc"] as? String, it.str("owner"), it["op"] as? String)
            }
        val spec =
            QuestSpec(
                key = quest.str("key"),
                name = quest.str("name"),
                wikiPage = quest.str("wiki_page"),
                varp = quest["varp"] as? String,
                varbit = quest["varbit"] as? String,
                complete = quest.int("complete"),
                questPoints = quest.int("quest_points"),
                scrollObj = quest.str("scroll_obj"),
                dialogue = quest.str("dialogue"),
                qh = quest["qh"] as? String,
                listRow = quest["list_row"] as? String,
                hooks = quest.strings("hooks"),
                requirements = requirements,
                items = items,
                journal = journal,
                talks = talks,
                interacts = interacts,
                spawns = spawns,
                followers = followers,
                drops = drops,
                kills = kills,
                rewards =
                    QuestSpec.Rewards(
                        lines = rewards.strings("lines"),
                        xp = rewards.tables("xp").map { QuestSpec.Xp(it.str("stat"), it.num("amount")) },
                        items = rewards.tables("items").map { QuestSpec.Item(it.str("obj"), (it["count"] as? Number)?.toInt() ?: 1) },
                        choice = rewards.tables("choice").map { QuestSpec.Item(it.str("obj"), (it["count"] as? Number)?.toInt() ?: 1) },
                        keep =
                            rewards.tables("keep").map {
                                QuestSpec.Kept(it.str("obj"), (it["count"] as? Number)?.toInt() ?: 1, it["always"] == true)
                            },
                    ),
                handIns = handIns,
                external = external,
                defName = quest["def_name"] as? String,
                hookStates = quest.table("hook_states").mapValues { (_, v) -> v.asStrings() },
                itemSources = data.table("item_sources").mapValues { (obj, v) -> QuestSpec.ItemSource.parse(obj, v.toString()) },
                pins =
                    data.table("specplayer").table("pins").mapValues { (v, p) ->
                        @Suppress("UNCHECKED_CAST")
                        val m = p as? Map<String, Any?> ?: emptyMap()
                        QuestSpec.Pin((m["value"] as? Number)?.toInt() ?: -1, (m["reason"] as? String).orEmpty())
                    },
                speakers = data.table("speakers").mapValues { (_, v) -> v.toString() },
                leaveHooks = quest.table("leave_hooks").mapValues { (_, v) -> v.asStrings() },
                rounds = quest.table("rounds").mapValues { (_, v) -> v.asStrings() },
                hazards = hazards(quest, errors),
            )
        errors += leaveHookErrors(quest, spec)
        errors += roundErrors(quest, spec)
        for ((v, pin) in spec.pins) {
            if (pin.reason.isBlank()) errors += "[specplayer] pin '$v' needs a reason"
            if (pin.value < 0) errors += "[specplayer] pin '$v' needs value = <n>"
            if (v == spec.varp || v == spec.varbit) errors += "[specplayer] pin '$v' is the quest's own state: never pinnable"
        }
        if (spec.key != key) errors += "[quest] key '${spec.key}' does not match the file name"
        if ((spec.varp == null) == (spec.varbit == null)) errors += "[quest] needs exactly one of varp / varbit"
        errors += validateExpressions(spec)
        if (errors.isNotEmpty()) throw QuestSpecException("quest spec $key:\n  " + errors.joinToString("\n  "))
        return spec
    }

    /** A hazard's most damage: one hitsplat. */
    private const val MAX_HAZARD_DAMAGE = 255.0

    /** The keys a `[quest.hazards]` entry may have (v5 extension 11). */
    public val HAZARD_KEYS: Set<String> = setOf("every", "land_ticks", "tile_spotanim", "land_spotanim", "damage", "when")

    /**
     * `[quest.hazards]` (v5 extension 11), with its refusals: not a table, an empty one, an entry with an unknown key,
     * `land_ticks` below 1, `every` below `land_ticks + 1` (one falls at a time), a damage list that is empty, longer than
     * two or not whole numbers from 1 to 255 (a hitsplat), no `tile_spotanim`, a missing or empty `when` (its predicates
     * are checked with every other's).
     */
    private fun hazards(quest: Map<String, Any?>, errors: MutableList<String>): Map<String, QuestSpec.Hazard> {
        if ("hazards" !in quest) return emptyMap()
        val table = quest["hazards"] as? Map<*, *>
        if (table == null) {
            errors += "[quest] hazards must be a table: name = { every, land_ticks, tile_spotanim, damage, when }"
            return emptyMap()
        }
        if (table.isEmpty()) errors += "[quest] hazards is empty: leave the key out"
        val out = LinkedHashMap<String, QuestSpec.Hazard>()
        for ((name, raw) in table) {
            val where = "[quest] hazards.$name"
            val h = raw as? Map<*, *>
            if (h == null) {
                errors += "$where must be a table"
                continue
            }
            h.keys.filter { it !in HAZARD_KEYS }.forEach { errors += "$where: unknown key '$it'" }
            fun whole(k: String): Int? = (h[k] as? Number)?.toDouble()?.takeIf { it == Math.floor(it) }?.toInt()
            val every = whole("every")
            val land = whole("land_ticks")
            if (land == null || land < 1) errors += "$where: land_ticks must be a whole number of ticks from 1 (got ${h["land_ticks"]})"
            val least = (land ?: 0).coerceAtLeast(1) + 1
            if (every == null || every < least) {
                errors += "$where: every must be a whole number of ticks from land_ticks + 1 ($least): one falls at a time (got ${h["every"]})"
            }
            val tile = h["tile_spotanim"] as? String
            if (tile.isNullOrBlank()) errors += "$where: tile_spotanim is needed: the warning on the tile it falls on"
            val landSpot = h["land_spotanim"]
            if (landSpot != null && landSpot !is String) errors += "$where: land_spotanim must be a spotanim name"
            val damage =
                (h["damage"] as? List<*>)?.map { (it as? Number)?.toDouble()?.takeIf { d -> d in 1.0..MAX_HAZARD_DAMAGE && d == Math.floor(d) }?.toInt() }
            if (damage == null || damage.isEmpty() || damage.size > 2 || damage.any { it == null }) {
                errors += "$where: damage must be [on the tile] or [on the tile, within one tile], whole numbers from 1 to 255 (got ${h["damage"]})"
            }
            val whenAll = (h["when"] as? List<*>)?.map { it.toString() }
            if (whenAll.isNullOrEmpty()) errors += "$where: when is needed: the stages and the place it falls in"
            if (every == null || land == null || tile == null || damage == null || damage.any { it == null } || whenAll == null) continue
            out[name.toString()] = QuestSpec.Hazard(every, land, tile, landSpot as? String, damage.map { it!! }, whenAll)
        }
        return out
    }

    /**
     * `[quest.leave_hooks]`'s refusals: an empty table, a hook not in `[quest] hooks`, and a hook whose list is empty or
     * holds anything but stage conditions (`state=..`, `state in a..b`, `state>=..`): it runs only for the stages it states.
     */
    private fun leaveHookErrors(quest: Map<String, Any?>, spec: QuestSpec): List<String> {
        if ("leave_hooks" !in quest) return emptyList()
        if (quest["leave_hooks"] !is Map<*, *>) return listOf("[quest] leave_hooks must be a table: hook name = [stage conditions]")
        if (spec.leaveHooks.isEmpty()) return listOf("[quest] leave_hooks is empty: leave the key out")
        val errors = ArrayList<String>()
        for ((name, conditions) in spec.leaveHooks) {
            val where = "[quest] leave_hooks.$name"
            if (name !in spec.hooks) errors += "$where: no such hook in [quest] hooks"
            if (conditions.isEmpty()) errors += "$where: an empty list (it needs the stages it runs in)"
            for (c in conditions) {
                val stage = c.substringBefore('=').substringBefore('<').substringBefore('>').substringBefore(' ').trim()
                if (stage != "state") errors += "$where: '$c' is not a stage condition (state=.., state in a..b)"
            }
        }
        return errors
    }

    /** `x1,z1,x2,z2[,level]` (corners inclusive, either order); null when malformed. */
    public fun parseArea(arg: String): IntArray? {
        val n = arg.split(',').map { it.trim().toIntOrNull() ?: return null }
        if (n.size !in 4..5) return null
        return intArrayOf(minOf(n[0], n[2]), minOf(n[1], n[3]), maxOf(n[0], n[2]), maxOf(n[1], n[3]), n.getOrElse(4) { -1 })
    }

    private fun talk(t: Map<String, Any?>): QuestSpec.Talk {
        val use = t["use_items"]
        val useItems =
            when (use) {
                null -> emptyList()
                is String -> listOf(use)
                is List<*> -> use.map { it.toString() }
                else -> throw QuestSpecException("[[talk]] use_items must be a string or a list")
            }
        @Suppress("UNCHECKED_CAST")
        val options =
            (t["options"] as? Map<String, Any?>).orEmpty().mapValues { (_, v) -> v.asStrings() }
        @Suppress("UNCHECKED_CAST")
        val conditions = (t["conditions"] as? Map<String, Any?>).orEmpty().mapValues { (_, v) -> v.toString() }
        @Suppress("UNCHECKED_CAST")
        val visible = (t["visible"] as? Map<String, Any?>).orEmpty().mapValues { (_, v) -> v.toString() }
        val rules =
            t.tables("rules").map { r ->
                @Suppress("UNCHECKED_CAST")
                val authored = (r["authored"] as? Map<String, Any?>)?.let { QuestSpec.Authored(it.str("mood"), it.str("text")) }
                @Suppress("UNCHECKED_CAST")
                val marks = (r["marks"] as? Map<String, Any?>).orEmpty().mapValues { (_, v) -> v.asStrings() }
                if ("marks" in r && r["marks"] !is Map<*, *>) throw QuestSpecException("[[talk.rules]] marks must be a table")
                if ("from" in r && r["from"] !is String) throw QuestSpecException("[[talk.rules]] from must be a string")
                if ("until" in r && r["until"] !is String) throw QuestSpecException("[[talk.rules]] until must be a string")
                QuestSpec.TalkRule(
                    whenAll = r.strings("when"),
                    start = r["start"] as? Boolean ?: false,
                    section = r["section"] as? String,
                    then = r.strings("then"),
                    after = r.tables("after").map { QuestSpec.After(it["if"].asStrings(), it["do"].asStrings()) },
                    authored = authored,
                    marks = marks,
                    from = r["from"] as? String,
                    until = r["until"] as? String,
                    before = r.strings("before"),
                )
            }
        if ("wants" in t && (t["wants"] !is List<*> || t.strings("wants").isEmpty())) {
            throw QuestSpecException("[[talk]] wants must be a list of at least one predicate")
        }
        if ("speakers" in t && t["speakers"] !is Map<*, *>) throw QuestSpecException("[talk.speakers] must be a table")
        val speakers =
            (t["speakers"] as? Map<*, *>).orEmpty().entries.associate { (name, npc) ->
                (name as String) to (npc as? String ?: throw QuestSpecException("[talk.speakers] '$name' must name an npc"))
            }
        return QuestSpec.Talk(
            t.strings("npcs"), useItems, rules, conditions, options, visible, t["default"] as? Boolean ?: false, t.strings("wants"),
            speakers,
        )
    }

    /**
     * Resume points against the quest's dialogue: each `marks` line is said by the rule's section,
     * each `from` line exactly once (no match would start nowhere, two would start at a guess), each `until` line
     * exactly once and among the section's own (top-level) lines.
     */
    public fun resumeErrors(spec: QuestSpec, dialogue: QuestDialogue): List<String> {
        val errors = ArrayList<String>()
        val all =
            spec.talks.flatMapIndexed { t, talk -> talk.rules.mapIndexed { r, rule -> "talk[$t].rules[$r]" to rule } } +
                spec.interacts.flatMapIndexed { t, it -> it.rules.mapIndexed { r, rule -> "interact[$t].rules[$r]" to rule } }
        for ((where, rule) in all) {
            val section = rule.section ?: continue
            for (line in rule.marks.keys) {
                if (dialogue.lineCount(section, line) == 0) errors += "$where marks '$line': section \"$section\" has no such line"
            }
            rule.until?.let { until ->
                val n = dialogue.lineCount(section, until)
                if (n != 1) {
                    errors += "$where until '$until': section \"$section\" says it $n times (needs exactly 1)"
                } else if (dialogue.topLevelCount(section, until) != 1) {
                    errors += "$where until '$until': the line is inside a menu or branch of \"$section\" (needs a top-level line)"
                }
            }
            val from = rule.from ?: continue
            val n = dialogue.lineCount(section, from)
            if (n != 1) errors += "$where from '$from': section \"$section\" says it $n times (needs exactly 1)"
        }
        return errors
    }

    /** Every predicate/action in [spec] is one the runner builds, with its set or section named. */
    public fun validateExpressions(spec: QuestSpec): List<String> {
        val errors = ArrayList<String>()
        fun predicate(p: String, where: String) {
            val bare = p.removePrefix("!")
            val name = bare.substringBefore(':').substringBefore('=').substringBefore('<').substringBefore('>').substringBefore(' ').trim()
            if (name !in BUILT_PREDICATES) errors += "$where: predicate '$p' is not built yet"
            val arg = bare.substringAfter(':', "")
            if (name in setOf("carries_all", "carries_any", "carries_none") && arg !in spec.items) {
                errors += "$where: '$p' names no [items] set"
            }
            if (name == "follower" && spec.followers.none { it.key == arg }) errors += "$where: '$p' names no [[followers]] key"
            if (name == "killed" && spec.spawns.none { it.key == arg }) errors += "$where: '$p' names no [[spawns]] key"
            if (name == "hook" && arg !in spec.hooks) errors += "$where: '$p' is not in [quest] hooks"
            if (name in setOf("skill", "base", "var") && !Regex("[a-z0-9_]+(>=|<=|=|<|>)-?\\d+").matches(arg)) {
                errors += "$where: '$p' needs <name><op><n>"
            }
            if (name == "handing" && spec.handIns.none { h -> h.items.any { it.obj == arg } }) errors += "$where: '$p' names no [[hand_ins]] item"
            if (name in setOf("owns", "wears") && !Regex("[a-z0-9_]+").matches(arg)) errors += "$where: '$p' needs $name:<obj>"
            if (name == "inv_space" && arg.isNotEmpty() && arg.toIntOrNull()?.takeIf { it in 1..28 } == null) {
                errors += "$where: '$p' needs inv_space or inv_space:<1..28>"
            }
            if (name == "at" && parseArea(arg) == null) errors += "$where: '$p' needs at:x1,z1,x2,z2[,level]"
            if (name in setOf("handed", "can_hand_in")) {
                val hand = spec.handIns.firstOrNull { it.key == arg.substringBefore(':') }
                if (hand == null) {
                    errors += "$where: '$p' names no [[hand_ins]] key"
                } else if (name == "handed" && ':' in arg && hand.items.none { it.obj == arg.substringAfter(':') }) {
                    errors += "$where: '$p' names no item of [[hand_ins]] '${hand.key}'"
                }
            }
        }
        fun action(a: String, where: String) {
            val name = a.substringBefore(':')
            val arg = a.substringAfter(':', "")
            if (name !in BUILT_ACTIONS) errors += "$where: action '$a' is not built yet"
            if (name == "take_all" && arg !in spec.items) errors += "$where: '$a' names no [items] set"
            if (name in setOf("spawn", "despawn") && spec.spawns.none { it.key == arg }) errors += "$where: '$a' names no [[spawns]] key"
            if (name in setOf("follow", "unfollow") && spec.followers.none { it.key == arg }) errors += "$where: '$a' names no [[followers]] key"
            if (name == "hook" && arg !in spec.hooks) errors += "$where: '$a' is not in [quest] hooks"
            if (name == "tele" && arg.split(',').let { it.size != 3 || it.any { n -> n.trim().toIntOrNull() == null } }) {
                errors += "$where: '$a' needs tele:x,z,level"
            }
            if (name == "set_var" && !Regex("[a-z0-9_]+=-?\\d+").matches(arg)) errors += "$where: '$a' needs set_var:<var>=<n>"
            if (name == "add_var" && !Regex("[a-z0-9_]+[+-]\\d+").matches(arg)) errors += "$where: '$a' needs add_var:<var>+<n> or -<n>"
            if (name == "hand_in" && spec.handIns.none { it.key == arg }) errors += "$where: '$a' names no [[hand_ins]] key"
            if (name == "xp" && arg.split(':').let { it.size != 2 || it[1].toDoubleOrNull() == null }) errors += "$where: '$a' needs xp:<stat>:<amount>"
            if (name == "diary" && DiaryTask.entries.none { it.name == arg }) errors += "$where: '$a' names no DiaryTask"
        }
        fun rules(rules: List<QuestSpec.TalkRule>, where0: String, sectionOptional: Boolean) {
            for ((r, rule) in rules.withIndex()) {
                val where = "$where0.rules[$r]"
                rule.whenAll.forEach { predicate(it, where) }
                rule.then.forEach { action(it, where) }
                for (after in rule.after) {
                    after.ifAll.forEach { predicate(it, "$where.after") }
                    after.actions.forEach { action(it, "$where.after") }
                }
                if (rule.section != null && rule.authored != null) errors += "$where: section and authored both set"
                if ((rule.marks.isNotEmpty() || rule.from != null || rule.until != null) && rule.section == null) {
                    errors += "$where: marks, from and until need a section"
                }
                if (rule.from != null && rule.until != null) errors += "$where: from and until both set (not built)"
                if (rule.before.isNotEmpty() && rule.section == null) errors += "$where: before needs a section"
                for (a in rule.before) {
                    if (a.substringBefore(':') !in BEFORE_ACTIONS) {
                        errors += "$where: before '$a': only ${BEFORE_ACTIONS.sorted()} (where the chat happens, nothing it could lose)"
                    } else {
                        action(a, "$where.before")
                    }
                }
                for ((line, actions) in rule.marks) {
                    if (actions.isEmpty() || actions.any { !Regex("set_state:\\d+").matches(it) }) {
                        errors += "$where: marks '$line' may only set_state:<n> (a resume point moves the stage, nothing else)"
                    }
                }
                val handsIn = rule.then.any { it.startsWith("hand_in:") }
                // Only hook: actions: the Kotlin hook owns the conversation (speclint wants a kotlin_talk_allow.tsv row).
                val hookOnly = rule.then.isNotEmpty() && rule.then.all { it.startsWith("hook:") }
                if (!sectionOptional && rule.section == null && rule.authored == null && !handsIn && !hookOnly) {
                    errors += "$where: needs section, authored or a hand_in action"
                }
                rule.authored?.let { if (it.mood !in BUILT_MOODS) errors += "$where: mood '${it.mood}' is not built yet" }
                if (rule.start && spec.requirements.isEmpty) errors += "$where: start = true but [requirements] is empty"
            }
        }
        for ((i, rule) in spec.journal.withIndex()) rule.whenAll.forEach { predicate(it, "journal[$i]") }
        for ((t, talk) in spec.talks.withIndex()) {
            if (talk.npcs.isEmpty()) errors += "talk[$t]: no npcs"
            rules(talk.rules, "talk[$t]", sectionOptional = false)
            talk.conditions.forEach { (text, p) -> predicate(p, "talk[$t].conditions '$text'") }
            talk.options.forEach { (label, actions) -> actions.forEach { action(it, "talk[$t].options '$label'") } }
            talk.visible.forEach { (label, p) -> predicate(p, "talk[$t].visible '$label'") }
            talk.wants.forEach { predicate(it, "talk[$t].wants") }
        }
        for ((i, it) in spec.interacts.withIndex()) {
            val where = "interact[$i]"
            if (listOfNotNull(it.loc, it.npc, it.obj).size != 1) errors += "$where: needs exactly one of loc / npc / obj"
            if (it.obj != null && it.op != null) errors += "$where: obj takes use, not op (held-item ops are not built yet)"
            if ((it.op == null) == it.use.isEmpty()) errors += "$where: needs exactly one of op / use"
            if (it.npc != null && it.op.equals("Talk-to", ignoreCase = true)) errors += "$where: Talk-to belongs in [[talk]]"
            rules(it.rules, where, sectionOptional = true)
            it.rules.forEach { r -> if (r.authored != null && it.npc == null) errors += "$where: authored lines need an npc" }
            it.conditions.forEach { (text, p) -> predicate(p, "$where.conditions '$text'") }
            it.options.forEach { (label, actions) -> actions.forEach { a -> action(a, "$where.options '$label'") } }
        }
        for ((i, h) in spec.handIns.withIndex()) {
            val where = "hand_ins[$i] '${h.key}'"
            if (h.items.isEmpty()) errors += "$where: no items"
            if (h.perTalk < 0) errors += "$where: per_talk must be >= 0"
            h.then.forEach { action(it, where) }
            if (h.then.any { it == "hand_in:${h.key}" }) errors += "$where: then runs its own hand_in"
            for (item in h.items) {
                if (!Regex("[a-z0-9_]+(:\\d{1,2}|=\\d+)?").matches(item.mark)) errors += "$where: mark '${item.mark}' needs <var>, <var>:<bit> or <var>=<n>"
            }
            val dupObjs = h.items.groupBy { it.obj }.filter { it.value.size > 1 }.keys
            if (dupObjs.isNotEmpty()) errors += "$where: duplicate items $dupObjs"
        }
        // A kept item is got mid-quest, so the ending must not grant it as well (a second one); each once, from 1.
        val kept = spec.rewards.keep.map { it.obj }
        val keptAndGiven = kept.toSet() intersect spec.rewards.items.map { it.obj }.toSet()
        if (keptAndGiven.isNotEmpty()) errors += "rewards: $keptAndGiven in both items and keep (kept items are got mid-quest)"
        val dupKept = kept.groupBy { it }.filter { it.value.size > 1 }.keys
        if (dupKept.isNotEmpty()) errors += "rewards: duplicate keep items $dupKept"
        spec.rewards.keep.filter { it.count < 1 }.forEach { errors += "rewards: keep '${it.obj}' count must be >= 1 (got ${it.count})" }
        val dupHandIns = spec.handIns.groupBy { it.key }.filter { it.value.size > 1 }.keys
        if (dupHandIns.isNotEmpty()) errors += "duplicate [[hand_ins]] keys $dupHandIns"
        for ((i, e) in spec.external.withIndex()) {
            if ((e.loc == null) == (e.npc == null)) errors += "external[$i]: needs exactly one of loc / npc"
        }
        for ((name, conditions) in spec.leaveHooks) conditions.forEach { predicate(it, "quest.leave_hooks.$name") }
        for ((name, actions) in spec.rounds) actions.filter { it.substringBefore(':') in ROUND_ACTIONS }.forEach { action(it, "quest.rounds.$name") }
        for ((name, h) in spec.hazards) h.whenAll.forEach { predicate(it, "quest.hazards.$name") }
        for ((i, f) in spec.followers.withIndex()) f.whenAll.forEach { predicate(it, "followers[$i]") }
        for ((i, d) in spec.drops.withIndex()) d.whenAll.forEach { predicate(it, "drops[$i]") }
        for ((i, k) in spec.kills.withIndex()) {
            val where = "kills[$i]"
            if (k.npc.isEmpty()) errors += "$where: needs npc"
            if (k.actions.isEmpty()) errors += "$where: needs do"
            k.whenAll.forEach { predicate(it, where) }
            k.conditions.forEach { (text, p) -> predicate(p, "$where.conditions '$text'") }
            for (a in k.actions) {
                if (a.substringBefore(':') !in KILL_ACTIONS) {
                    errors += "$where: '$a' can't run on a kill (only ${KILL_ACTIONS.sorted().joinToString()})"
                } else {
                    action(a, where)
                }
            }
            val teles = k.actions.count { it.startsWith("tele:") }
            if (teles > 1) errors += "$where: one tele a kill"
            if (teles > 0 && k.share) errors += "$where: tele can't go with share (it would move every helper)"
            // The lines come after the vars: a dialogue the player is too busy for is lost, the stage is not.
            val firstLine = k.actions.indexOfFirst { it.startsWith("section:") || it.startsWith("mes:") }
            if (firstLine >= 0 && k.actions.drop(firstLine).any { !it.startsWith("section:") && !it.startsWith("mes:") }) {
                errors += "$where: section and mes go after the var actions"
            }
            val wait = k.wait
            if (wait != null) {
                if (firstLine < 0) errors += "$where: wait needs a section or mes to wait with"
                if (wait.whenAll.isEmpty()) errors += "$where: wait needs a when (where and while the lines still fit)"
                if (wait.ticks !in 1..MAX_KILL_WAIT_TICKS) errors += "$where: wait ticks must be 1..$MAX_KILL_WAIT_TICKS (got ${wait.ticks})"
                if (k.share) errors += "$where: wait can't go with share (one player's lines)"
                wait.whenAll.forEach { predicate(it, "$where.wait") }
            }
        }
        for ((i, sp) in spec.spawns.withIndex()) if (sp.at.size != 3) errors += "spawns[$i]: at needs [x, z, level]"
        val dupSpawns = spec.spawns.groupBy { it.key }.filter { it.value.size > 1 }.keys
        val dupFollowers = spec.followers.groupBy { it.key }.filter { it.value.size > 1 }.keys
        if (dupSpawns.isNotEmpty()) errors += "duplicate [[spawns]] keys $dupSpawns"
        if (dupFollowers.isNotEmpty()) errors += "duplicate [[followers]] keys $dupFollowers"
        if (spec.requirements.refuse != null && spec.talks.none { t -> t.rules.any { it.start } }) {
            errors += "[requirements] refuse is set but no rule has start = true"
        }
        if (!spec.requirements.isEmpty && (spec.talks.flatMap { it.rules } + spec.interacts.flatMap { it.rules }).none { it.start }) {
            errors += "[requirements] is set but no rule has start = true (they would never be checked)"
        }
        return errors
    }

    private const val DEFAULT_SPAWN_LIFETIME = 500

    private fun Map<String, Any?>.str(k: String): String =
        this[k] as? String ?: throw QuestSpecException("missing string '$k'")

    private fun Map<String, Any?>.int(k: String): Int =
        (this[k] as? Number)?.toInt() ?: throw QuestSpecException("missing int '$k'")

    private fun Map<String, Any?>.num(k: String): Double =
        (this[k] as? Number)?.toDouble() ?: throw QuestSpecException("missing number '$k'")

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.list(k: String): List<Any?> = this[k] as? List<Any?> ?: emptyList()

    private fun Map<String, Any?>.strings(k: String): List<String> = this[k].asStrings()

    private fun Any?.asStrings(): List<String> =
        when (this) {
            null -> emptyList()
            is String -> listOf(this)
            is List<*> -> map { it.toString() }
            else -> throw QuestSpecException("expected a string or a list, got $this")
        }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.table(k: String): Map<String, Any?> = this[k] as? Map<String, Any?> ?: emptyMap()

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.tables(k: String): List<Map<String, Any?>> =
        (this[k] as? List<Any?>).orEmpty().map { it as Map<String, Any?> }
}
