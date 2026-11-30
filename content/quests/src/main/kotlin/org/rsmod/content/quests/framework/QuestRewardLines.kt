package org.rsmod.content.quests.framework

import org.rsmod.api.config.refs.stats
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.stat.StatType

/**
 * Reads a [QuestDef.rewards] line as a grant: "N <Skill> XP", or an item line whose item text
 * ("8 Law runes" -> "Law runes") has a row in [RESOURCE] naming the explicit obj it grants
 * (internal name, e.g. `lawrune`). Item lines are never resolved by display name: the cache has
 * same-named variants (fake_lawrune, roguetrader_lawrune, boardgames_lawrune: "Law rune", not
 * stackable) and the by-name lookup gave Monk's Friend 8 single law runes (Ryan 2026-11-29).
 * Lines without a row (unlocks, kitten colours, ...) read as null. `::questcomplete` uses this
 * for quests without a [QuestRewards] grant, and QuestRewardsCompletionTest uses it as the
 * expected rewards of every quest (and checks every row's obj is the real item).
 */
public object QuestRewardLines {
    public sealed class Reward {
        public data class Xp(val stat: StatType, val amount: Int) : Reward()

        public data class Item(val obj: UnpackedObjType, val row: Row, val count: Int) : Reward()
    }

    /**
     * A [RESOURCE] row: [text] is the item text (matched ignoring case), [obj] the internal obj
     * name or null ("-": not an item), [stackable]/[tradeable]/[members] the real item's flags
     * (tradeable = Grand Exchange tradeable, the cache's stockmarket flag).
     */
    public data class Row(
        val text: String,
        val obj: String?,
        val stackable: Boolean,
        val tradeable: Boolean,
        val members: Boolean,
        val note: String,
    )

    public const val RESOURCE: String = "reward_line_objs.tsv"

    private val XP_LINE = Regex("""([\d,]+) ([A-Za-z]+) XP""")
    private val COUNT_LINE = Regex("""(?:([\d,]+) )?([A-Za-z'][A-Za-z' ()-]*)""")

    /** The [RESOURCE] rows by lowercased item text. */
    public val rows: Map<String, Row> by lazy {
        val input = QuestRewardLines::class.java.getResourceAsStream(RESOURCE)
        val lines = input?.bufferedReader()?.use { it.readLines() }.orEmpty()
        lines
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .mapNotNull { line ->
                val c = line.split('\t').map { it.trim() }
                if (c.size < 5) return@mapNotNull null
                Row(c[0], c[1].takeIf { it != "-" }, c[2] == "y", c[3] == "y", c[4] == "y", c.getOrElse(5) { "" })
            }
            .associateBy { it.text.lowercase() }
    }

    /** [line]'s count and item text ("8 Law runes" -> 8 to "Law runes"), or null (an XP line, ...). */
    public fun itemText(line: String): Pair<Int, String>? {
        if (XP_LINE.matches(line)) return null
        val m = COUNT_LINE.matchEntire(line) ?: return null
        val count = if (m.groupValues[1].isEmpty()) 1 else amount(m.groupValues[1])
        return count to m.groupValues[2]
    }

    /** The row for [line]'s item text, if any. */
    public fun row(line: String): Row? = itemText(line)?.let { rows[it.second.lowercase()] }

    /**
     * Parses [line]. An item row whose obj isn't a known internal name reads as null
     * (QuestRewardsCompletionTest fails on it).
     */
    public fun parse(line: String, objTypes: ObjTypeList): Reward? {
        XP_LINE.matchEntire(line)?.let { m ->
            val stat = STATS[m.groupValues[2].lowercase()] ?: return null
            return Reward.Xp(stat(), amount(m.groupValues[1]))
        }
        val (count, text) = itemText(line) ?: return null
        val row = rows[text.lowercase()] ?: return null
        val obj = obj(row, objTypes) ?: return null
        return Reward.Item(obj, row, count)
    }

    /** [row]'s obj, by its exact internal name (obj.sym); null for a "-" row or an unknown name. */
    public fun obj(row: Row, objTypes: ObjTypeList): UnpackedObjType? =
        row.obj?.let { byInternalName(objTypes)[it] }

    @Volatile private var index: Pair<ObjTypeList, Map<String, UnpackedObjType>>? = null

    private fun byInternalName(objTypes: ObjTypeList): Map<String, UnpackedObjType> {
        index?.let { (list, map) -> if (list === objTypes) return map }
        val map = HashMap<String, UnpackedObjType>()
        for (type in objTypes.types.values) {
            val name = type.internalName ?: continue
            map.putIfAbsent(name, type)
        }
        index = objTypes to map
        return map
    }

    private fun amount(text: String): Int = text.replace(",", "").toInt()

    private val STATS: Map<String, () -> StatType> =
        mapOf(
            "attack" to { stats.attack },
            "defence" to { stats.defence },
            "strength" to { stats.strength },
            "hitpoints" to { stats.hitpoints },
            "ranged" to { stats.ranged },
            "prayer" to { stats.prayer },
            "magic" to { stats.magic },
            "cooking" to { stats.cooking },
            "woodcutting" to { stats.woodcutting },
            "fletching" to { stats.fletching },
            "fishing" to { stats.fishing },
            "firemaking" to { stats.firemaking },
            "crafting" to { stats.crafting },
            "smithing" to { stats.smithing },
            "mining" to { stats.mining },
            "herblore" to { stats.herblore },
            "agility" to { stats.agility },
            "thieving" to { stats.thieving },
            "slayer" to { stats.slayer },
            "farming" to { stats.farming },
            "runecraft" to { stats.runecrafting },
            "runecrafting" to { stats.runecrafting },
            "hunter" to { stats.hunter },
            "construction" to { stats.construction },
        )
}
