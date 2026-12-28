package org.rsmod.content.bosses.toolkit

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.toml.TomlFactory
import org.rsmod.api.config.refs.categories
import org.rsmod.api.config.refs.params
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.game.type.npc.NpcType

/**
 * A boss's plain melee hits with the type its spec gives (`style = "melee_stab"`): NvPCombatScript reads that type from
 * the npc it shows (`npc_attack_type`, crush without one), and so does Monster Examine, so the spec's style is written
 * into each npc the spec fights ([BossMeleeTypeEditor]). One rule for the editor and its checks:
 * - a plain melee attack is a `melee_*` attack without `special` (a special picks its own type);
 * - it is for every npc of the spec (`main`, `variants`, `spawns_as`, the `[[forms]]`), or with `when` for that form only;
 * - one npc gets one type: two plain melee types for one npc, in one spec or two, are refused;
 * - npcs.toml's own `attack_type` for such an npc is refused unless it is the same (one place holds it).
 * Crush is written too: it is the default, and a crush spec on an npc npcs.toml gave another type is refused the same way.
 * The editor sets only `npc_attack_type`, over the enriched cache (npcs.toml's rows are applied first, then editors; an
 * edit wins per key, the npc's other params stay). It reads the specs alone: npcs.toml is api/cache-enricher's resource,
 * on the packer's classpath only. Its agreement with the specs is BossSpecLoadTest's check, on the repo file.
 */
public object BossMeleeTypes {
    /**
     * Specs whose melee type no Wiki source names: their infobox gives "Melee" (Sarachnis) and "All" (Tormented Demon),
     * and neither the monster's page nor its Strategies page names stab, slash or crush (read 12-28). Their npcs keep the
     * game's crush until a source is found; their specs' styles are not taken.
     */
    public val UNSOURCED: Set<String> = setOf("sarachnis", "tormented_demon")

    /** Bosses whose own Kotlin rolls a melee type (not npc_attack_type): their spec's plain melee style must be it. */
    public val HARD_CODED: Map<String, String> = mapOf("gemstone_crab" to "crush", "leviathan" to "crush")

    /** Every npc [spec]'s plain melee attacks are for, each with the styles they give it. */
    public fun styles(spec: BossSpec): Map<String, Set<String>> {
        val plain = spec.attacks.filter { it.style.startsWith("melee_") && it.special == null }
        if (plain.isEmpty()) return emptyMap()
        val npcs = (spec.npc.names + spec.forms.map { it.npc }).toSet()
        val out = LinkedHashMap<String, Set<String>>()
        for (npc in npcs) {
            val mine = plain.filter { it.whenForm == null || it.whenForm == npc }.map { it.style.removePrefix("melee_") }.toSet()
            if (mine.isNotEmpty()) out[npc] = mine
        }
        return out
    }

    /**
     * npc -> type for every spec in [specs] but [UNSOURCED]; [explicit] is npcs.toml's `attack_type` by npc (lower case).
     * Throws [BossSpecException] on any refusal above. Without npcs.toml ([explicit] empty, as at boot) three still
     * hold: two types for one npc, two specs disagreeing, and a [HARD_CODED] boss's spec giving another type.
     */
    public fun byNpc(specs: List<BossSpec>, explicit: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val from = HashMap<String, String>()
        for (spec in specs) {
            if (spec.key in UNSOURCED) continue
            for ((npc, styles) in styles(spec)) {
                if (styles.size > 1) {
                    throw BossSpecException("spec ${spec.key}: $npc has two plain melee types (${styles.sorted().joinToString()})")
                }
                val type = styles.single()
                val rolled = HARD_CODED[spec.key]
                if (rolled != null && rolled != type) {
                    throw BossSpecException("spec ${spec.key}: $npc melee $type, but its Kotlin rolls $rolled")
                }
                val before = out[npc]
                if (before != null && before != type) {
                    throw BossSpecException("spec ${spec.key}: $npc melee $type, but spec ${from[npc]} gives it $before")
                }
                val own = explicit[npc]
                if (own != null && own != type) {
                    throw BossSpecException("spec ${spec.key}: $npc melee $type, but npcs.toml gives it attack_type $own")
                }
                out[npc] = type
                from[npc] = spec.key
            }
        }
        return out
    }

    /** The `attack_type` of each `[[config]]` row of [toml] (npcs.toml's format), by npc, lower case. */
    public fun attackTypes(toml: String): Map<String, String> {
        val tree = ObjectMapper(TomlFactory()).readTree(toml)
        val out = HashMap<String, String>()
        for (row in tree.path("config")) {
            val npc = row.path("npc").asText(null) ?: continue
            val type = row.path("attack_type").asText(null) ?: continue
            out[npc] = type.lowercase()
        }
        return out
    }

    /** Every spec the toolkit loads: listed bosses and quest bosses. */
    public fun specs(): List<BossSpec> = BossSpecLoader.loadAll() + BossSpecLoader.loadQuestBosses()

    /** npcs.toml in the repo (api/cache-enricher's resource). */
    public const val NPCS_TOML_FILE: String = "api/cache-enricher/src/main/resources/org/rsmod/api/cache/enricher/npc/npcs.toml"
}

internal object BossMeleeTypeNpcs : NpcReferences() {
    val byName: Map<String, Pair<NpcType, String>> =
        BossMeleeTypes.byNpc(BossMeleeTypes.specs(), explicit = emptyMap()).mapValues { (npc, type) -> find(npc) to type }
}

/** Writes [BossMeleeTypes.byNpc] into each npc's `npc_attack_type`; nothing else of the npc. */
internal object BossMeleeTypeEditor : NpcEditor() {
    init {
        for ((npc, type) in BossMeleeTypeNpcs.byName.values) {
            edit(npc) {
                param[params.npc_attack_type] =
                    when (type) {
                        "stab" -> categories.attacktype_stab
                        "slash" -> categories.attacktype_slash
                        else -> categories.attacktype_crush
                    }
            }
        }
    }
}
