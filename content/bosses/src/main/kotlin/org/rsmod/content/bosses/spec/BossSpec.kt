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
)

public data class SpecNpc(
    val main: String,
    val variants: List<String>,
    val size: Int,
    val respawnTicks: Int,
    val aggressive: Boolean,
)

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
)

public data class SpecSpecial(
    val name: String,
    val effect: String,
    val trigger: Map<String, Any?>,
    val weight: Int,
    val telegraphAnim: String?,
    val telegraphText: String?,
    val telegraphTicks: Int,
    val params: Map<String, Any?>,
)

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
    val cannon: Boolean,
    /** `world` or `on_entry` (see SCHEMA.md). */
    val spawnMode: String,
)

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
            "general_graardor",
            "commander_zilyana",
            "kreearra",
            "kril_tsutsaroth",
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
        val npc = data.table("npc")
        val stats = data.table("stats")
        val arena = data.table("arena")
        val area = arena["area"] as? List<*>
        return BossSpec(
            key = data.str("key"),
            index = data.int("index"),
            display = data.str("display"),
            kcKey = data.str("kc_key"),
            wikiPage = data.str("wiki_page"),
            hooks = data.strList("hooks"),
            npc =
                SpecNpc(
                    main = npc.str("main"),
                    variants = npc.strList("variants"),
                    size = npc.int("size", 1),
                    respawnTicks = npc.int("respawn_ticks", 0),
                    aggressive = npc["aggressive"] as? Boolean ?: false,
                ),
            normal = stats.table("normal").filterValues { it != null }.mapValues { it.value!! },
            storyDamagePercent = stats.table("story").int("damage_percent", 50),
            hardDamagePercent = stats.table("hard").int("damage_percent", 125),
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
                    )
                },
            phases = data.tables("phases"),
            specials =
                data.tables("specials").map {
                    SpecSpecial(
                        name = it.str("name"),
                        effect = it.str("effect"),
                        trigger = it.table("trigger"),
                        weight = it.int("weight", 1),
                        telegraphAnim = it["telegraph_anim"] as? String,
                        telegraphText = it["telegraph_text"] as? String,
                        telegraphTicks = it.int("telegraph_ticks", 0),
                        params = it.table("params"),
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
                    cannon = arena["cannon"] as? Boolean ?: true,
                    spawnMode = arena["spawn_mode"] as? String ?: "world",
                ),
            dropTable = data.table("drops")["table"] as? String,
            tips = data.table("tips").strList("lines"),
            estimates = data.table("estimates").filterValues { it != null }.mapValues { it.value!! },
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
        return errors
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
