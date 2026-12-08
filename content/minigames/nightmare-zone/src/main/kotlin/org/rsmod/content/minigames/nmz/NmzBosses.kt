package org.rsmod.content.minigames.nmz

import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.game.entity.Player

/**
 * A Nightmare Zone boss (OSRS Wiki: Nightmare Zone, Bosses table; points are "Points gained"
 * normal / hard, the same in Endurance and Rumble). [phases] are the quest npc names the
 * `nzone_<phase>_normal` / `_hard` cache npcs are built on: a boss with several phases (the
 * witch's experiment, Nazastarool, Damis) raises the next one where the last died and only the
 * final phase scores. [quest] is the Wiki quest name; a boss is unlocked once that quest is
 * complete (quests not built here never unlock theirs).
 */
internal class NmzBoss(
    val name: String,
    val quest: String,
    val normalPoints: Int,
    val hardPoints: Int,
    val phases: List<String>,
) {
    fun npcName(phase: Int, hard: Boolean): String =
        "nzone_${phases[phase]}_" + if (hard) "hard" else "normal"

    fun points(hard: Boolean): Int = if (hard) hardPoints else normalPoints

    fun unlocked(player: Player): Boolean = NmzBosses.quest(quest)?.let { player.isQuestComplete(it) } == true
}

internal object NmzBosses {
    private fun boss(name: String, quest: String, normal: Int, hard: Int, vararg phases: String) =
        NmzBoss(name, quest, normal, hard, phases.toList())

    /** Wiki table order (by combat level): Endurance fights them in this order. */
    val all: List<NmzBoss> =
        listOf(
            boss("Trapped Soul", "The Ascent of Arceuus", 183, 2301, "arceuusquest_soul"),
            boss("Count Draynor", "Vampyre Slayer", 224, 7135, "count_draynor"),
            boss("Corsair Traitor", "The Corsair Curse", 244, 2301, "corsaircurse_navigator"),
            boss("Sand Snake", "The Depths of Despair", 244, 5294, "hosidiusquest_snake"),
            boss("Corrupt Lizardman", "Tale of the Righteous", 427, 5294, "shayzienquest_lizardman"),
            boss("King Roald", "What Lies Below", 448, 8056, "surok_king"),
            boss(
                "Witch's experiment",
                "Witch's House",
                570,
                2301,
                "shapeshifterglob",
                "shapeshifterspider",
                "shapeshifterbear",
                "shapeshifterwolf",
            ),
            boss("The Kendal", "Mountain Daughter", 998, 10127, "mdaughter_bearman_fighter"),
            boss("Me", "Lunar Diplomacy", 1263, 9207, "quest_lunar_mirror_of_player"),
            boss("Headless Beast", "Getting Ahead", 1365, 12429, "ga_beast"),
            boss("Elvarg", "Dragon Slayer I", 1385, 10357, "elvarg"),
            boss("Moss Guardian", "Roving Elves", 1426, 7595, "roving_mossgiant"),
            boss("Slagilith", "One Small Favour", 1711, 9207, "slagilith"),
            boss("Nazastarool", "Shilo Village", 1752, 7365, "zq_mainzombie1", "zq_mainzombie2", "zq_mainzombie3"),
            boss("Treus Dayth", "Haunted Mine", 1834, 8516, "hauntedmine_boss_ghost"),
            boss("Skeleton Hellhound", "In Search of the Myreque", 1915, 8976, "skeleton_hellhound"),
            boss("Dagannoth mother", "Horror from the Deep", 2038, 9207, "horror_dagganoth_air"),
            boss("Agrith-Naar", "Shadow of the Storm", 2038, 8746, "agrith_naar"),
            boss("Tree spirit", "Lost City", 2078, 8976, "tree_spirit"),
            boss("Dad", "Troll Stronghold", 2078, 9207, "troll_champion"),
            boss("Tanglefoot", "Fairytale I - Growing Pains", 2506, 8976, "fairy_tanglefoot"),
            boss("Khazard warlord", "Tree Gnome Village", 2547, 8286, "khazard_warlord"),
            boss("Arrg", "Troll Romance", 2588, 10127, "trollromance_arrg"),
            boss("Black Knight Titan", "Holy Grail", 2934, 10127, "black_knight_titan"),
            boss("Ice Troll King", "The Fremennik Isles", 3016, 10357, "fris_troll_king_true"),
            boss("Bouncer", "Fight Arena", 3811, 13580, "arena_bouncer"),
            boss("Glod", "Grim Tales", 3872, 17493, "grim_glod"),
            boss("Evil Chicken", "Recipe for Disaster - Sir Amik Varze", 5135, 18644, "chickenquest_evil_chicken"),
            boss("Agrith-Na-Na", "Recipe for Disaster - Final battle", 4341, 12659, "hundred_minion1"),
            boss("Flambeed", "Recipe for Disaster - Final battle", 4524, 12889, "hundred_minion2"),
            boss("Karamel", "Recipe for Disaster - Final battle", 3750, 7825, "hundred_minion3"),
            boss("Dessourt", "Recipe for Disaster - Final battle", 2975, 10818, "hundred_minion4"),
            boss("Gelatinnoth Mother", "Recipe for Disaster - Final battle", 3444, 9207, "hundred_minion5_air"),
            boss("Culinaromancer", "Recipe for Disaster - Final battle", 1141, 9897, "hundred_culinaromancer_final"),
            boss("Chronozon", "Family Crest", 5890, 20255, "chronozon"),
            boss("Black demon", "The Grand Tree", 6012, 19564, "grandtree_blackdemon"),
            boss("Giant Roc", "My Arm's Big Adventure", 6012, 15191, "myarm_giant_roc"),
            boss("Dessous", "Desert Treasure I", 3933, 10818, "blooddiamond_vampirewarrior"),
            boss("Damis", "Desert Treasure I", 6155, 16802, "fd_damis_normal", "fd_damis_tougher"),
            boss("Fareed", "Desert Treasure I", 5665, 20485, "firediamond_firewarrior"),
            boss("Kamil", "Desert Treasure I", 4830, 17032, "icediamond_icewarrior"),
            boss("Nezikchened", "Legends' Quest", 7112, 20025, "nezikchened"),
            boss("Barrelchest", "The Great Brain Robbery", 7357, 33145, "brain_barrel_chest"),
            boss("Giant Scarab", "Contact!", 7418, 22787, "contact_scarab_boss"),
            boss("Jungle Demon", "Monkey Madness I", 7744, 24398, "mm_demon"),
            boss("Elven traitor", "Song of the Elves", 6746, 31073, "sote_arianwyn"),
            boss("Essyllt", "Song of the Elves", 22662, 71814, "sote_essyllt"),
            boss("The Untouchable", "Dream Mentor", 15285, 44423, "dream_untouchable"),
            boss("The Everlasting", "Dream Mentor", 10129, 30613, "dream_everlasting"),
            boss("The Inadequacy", "Dream Mentor", 23967, 82863, "dream_inadequacy"),
        )

    /** Wiki: at least five of the listed quests must be complete to use the Nightmare Zone. */
    const val QUESTS_REQUIRED = 5

    private val questsByName: Map<String, QuestDef> by lazy { BuiltQuests.all.associateBy { it.name } }

    fun quest(name: String): QuestDef? = questsByName[name]

    fun unlocked(player: Player): List<NmzBoss> = all.filter { it.unlocked(player) }

    fun questsDone(player: Player): Int =
        all.map { it.quest }.distinct().count { name -> quest(name)?.let { player.isQuestComplete(it) } == true }
}
