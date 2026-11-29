package org.rsmod.content.quests.framework

import org.rsmod.api.config.refs.stats
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.stat.StatType

/**
 * Reads a [QuestDef.rewards] line as a grant: "N <Skill> XP", "N Coins" or an item named by its
 * cache name ("2 Gold bars", "Gnome amulet"). Lines that are neither (unlocks, kitten colours,
 * ...) read as null. `::questcomplete` uses this for quests without a [QuestRewards] grant, and
 * QuestRewardsCompletionTest uses it as the expected rewards of every quest.
 */
public object QuestRewardLines {
    public sealed class Reward {
        public data class Xp(val stat: StatType, val amount: Int) : Reward()

        /** [obj] is null for coins (the caller picks its coins ref). */
        public data class Item(val obj: UnpackedObjType?, val name: String, val count: Int) :
            Reward()
    }

    private val XP_LINE = Regex("""([\d,]+) ([A-Za-z]+) XP""")
    private val COUNT_LINE = Regex("""(?:([\d,]+) )?([A-Za-z'][A-Za-z' ()-]*)""")

    public fun parse(line: String, objTypes: ObjTypeList): Reward? {
        XP_LINE.matchEntire(line)?.let { m ->
            val stat = STATS[m.groupValues[2].lowercase()] ?: return null
            return Reward.Xp(stat(), amount(m.groupValues[1]))
        }
        COUNT_LINE.matchEntire(line)?.let { m ->
            val count = if (m.groupValues[1].isEmpty()) 1 else amount(m.groupValues[1])
            val name = m.groupValues[2]
            if (name.equals("Coins", ignoreCase = true)) return Reward.Item(null, "coins", count)
            val obj = objByName(objTypes, name) ?: return null
            return Reward.Item(obj, obj.lowercaseName, count)
        }
        return null
    }

    private fun objByName(objTypes: ObjTypeList, name: String): UnpackedObjType? {
        val wanted =
            listOf(name, name.removeSuffix("s"), name.removeSuffix("es")).map { it.lowercase() }
        for (candidate in wanted) {
            // Lowest id: the cache has same-named variants (roguetrader_lawrune, fake_lawrune,
            // boardgames_lawrune: "Law rune", not stackable) and the map's order is hash order, so
            // firstOrNull gave Monk's Friend 8 single law runes (Ryan 2026-11-29).
            val match =
                objTypes.values
                    .filter { it.lowercaseName == candidate && !it.isCert && !it.isPlaceholder }
                    .minByOrNull { it.id }
            if (match != null) return match
        }
        return null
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
