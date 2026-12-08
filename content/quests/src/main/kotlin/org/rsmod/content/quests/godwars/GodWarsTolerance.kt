package org.rsmod.content.quests.godwars

import com.github.michaelbull.logging.InlineLogger
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList

/**
 * God Wars Dungeon god protection (OSRS Wiki "God Wars Dungeon", God-related protection): a god's
 * followers don't hunt a player wearing at least one item of that god (god_items.tsv, from the
 * Wiki's God equipment table). Only the hunt is vetoed: a follower already fighting the player keeps
 * fighting, and attacking one still makes it fight back. The generals and their bodyguards stay
 * aggressive (they are not in [FOLLOWERS]).
 *
 * Followers: the dungeon's combatants by god (Wiki "Combatants" galleries), matched by npc name.
 */
public object GodWarsTolerance {
    private val logger = InlineLogger()

    /** God -> worn obj ids that protect. */
    @Volatile private var items: Map<String, Set<Int>> = emptyMap()
    /** Npc type id -> god. */
    @Volatile private var followers: Map<Int, String> = emptyMap()

    private val veto = NpcHuntRules.HuntVeto { typeId, player ->
        val god = followers[typeId]
        god != null && wornCount(player, god) > 0
    }

    /** The god whose followers include npc type [typeId], or null (tests). */
    public fun godOf(typeId: Int): String? = followers[typeId]

    /** How many of [player]'s worn items belong to [god] (the altars' prayer bonus). */
    public fun wornCount(player: Player, god: String): Int {
        val ids = items[god] ?: return 0
        var count = 0
        for (obj in player.worn) if (obj != null && obj.id in ids) count++
        return count
    }

    /** Loads the tables and (re)registers the hunt veto: every boot (tests boot many times). */
    public fun register(npcTypes: NpcTypeList, objTypes: ObjTypeList) {
        val objByName = objTypes.values.associateBy { it.internalName }
        val itemMap = HashMap<String, MutableSet<Int>>()
        val input = GodWarsTolerance::class.java.getResourceAsStream("god_items.tsv")
        input?.bufferedReader()?.useLines { lines ->
            for (line in lines) {
                if (line.isBlank() || line.startsWith("#")) continue
                val (god, obj) = line.trim().split('\t')
                val type = objByName[obj] ?: continue
                itemMap.getOrPut(god) { HashSet() } += type.id
            }
        }
        val npcByName = npcTypes.values.associateBy { it.internalName }
        val followerMap = HashMap<Int, String>()
        for ((god, names) in FOLLOWERS) {
            for (name in names) {
                val type = npcByName[name] ?: continue
                followerMap[type.id] = god
            }
        }
        items = itemMap
        followers = followerMap
        NpcHuntRules.removeVeto(veto)
        NpcHuntRules.addVeto(veto)
        logger.info { "GodWarsTolerance: ${followerMap.size} followers, ${itemMap.values.sumOf { it.size }} god items." }
    }

    /** The followers by god (npc internal names); generals and bodyguards are left out. */
    public val FOLLOWERS: Map<String, List<String>> =
        mapOf(
            "armadyl" to
                listOf(
                    "godwars_spiritual_armadyl_warrior",
                    "godwars_spiritual_armadyl_ranger",
                    "godwars_spiritual_armadyl_mage",
                    "godwars_armadyl_male_armor01_blue",
                    "godwars_armadyl_male_armor01_green",
                    "godwars_armadyl_male_armor01_red",
                    "godwars_armadyl_male_armor02_blue",
                    "godwars_armadyl_male_armor02_green",
                    "godwars_armadyl_male_armor02_red",
                    "godwars_armadyl_male_armor03_green",
                    "godwars_armadyl_male_armor03_red",
                    "godwars_armadyl_female_armor01_blue",
                    "godwars_armadyl_female_armor01_green",
                    "godwars_armadyl_female_armor01_red",
                    "godwars_armadyl_female_armor02_blue",
                    "godwars_armadyl_female_armor02_green",
                    "godwars_armadyl_female_armor02_red",
                    "godwars_armadyl_female_armor03_blue",
                ),
            "bandos" to
                listOf(
                    "godwars_spiritual_bandos_warrior",
                    "godwars_spiritual_bandos_ranger",
                    "godwars_spiritual_bandos_mage",
                    "godwars_goblin1",
                    "godwars_goblin2",
                    "godwars_goblin3",
                    "godwars_goblin4",
                    "godwars_goblin5",
                    "godwars_ancient_hobgoblin",
                    "godwars_ancient_ogre",
                    "godwars_ancient_jogre",
                    "godwars_ancient_cyclops",
                    "godwars_ancient_cyclops2",
                    "godwars_ancient_ork1",
                    "godwars_ancient_ork2",
                    "godwars_ancient_ork3",
                    "godwars_ancient_ork4",
                ),
            "saradomin" to
                listOf(
                    "godwars_spiritual_saradomin_warrior",
                    "godwars_spiritual_saradomin_ranger",
                    "godwars_spiritual_saradomin_mage",
                    "godwars_saradomin_knight_1",
                    "godwars_saradomin_knight_2",
                    "godwars_ancient_saradomin_wizard",
                ),
            "zamorak" to
                listOf(
                    "godwars_spiritual_zamorak_warrior",
                    "godwars_spiritual_zamorak_ranger",
                    "godwars_spiritual_zamorak_mage",
                    "godwars_ancient_imp",
                    "godwars_icefiend_1",
                    "godwars_pyrefiend_1",
                    "godwars_ancient_vampire",
                    "godwars_bloodveld",
                    "godwars_ancient_werewolf1",
                    "godwars_ancient_werewolf2",
                    "godwars_ancient_hellhound",
                    "godwars_gorak",
                ),
        )
}
