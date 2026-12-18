package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.farmingLvl
import org.rsmod.api.player.stat.thievingLvl
import org.rsmod.api.player.stat.woodcuttingLvl
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.bonevoyage.WoodcuttingGuildGate
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Kourend & Kebos Achievement Diary, Hard tier (skilling 2026-12-07): Elise's Hard claim
 * ([KOUREND_HARD_CLAIM], wired into KourendEasyScript's taskmaster; Rada's blessing 3 + the hard
 * lamp), the Woodcutting Guild's gates, the two kills and the two minigame stand-ins. The other
 * tasks are hooked where their content is: Smelting (adamantite in the Forsaken Tower),
 * SpecialRocks (lovakite) and XericsTalismanScript (Xeric's Heart).
 *
 * - "Enter the Woodcutting Guild." The guild's east gates (wcguild_gatel/_r, 1657,3504-3505; the
 *   guild is west of them) need 60 Woodcutting (Wiki "Woodcutting Guild"; boosts allowed).
 * - "Kill a Lizardman Shaman in the Lizardman Temple." (Quest Helper's lizardmanTemple zone,
 *   1289-1333 x 10067-10100)
 * - "Kill a Wyrm in the Karuulm Slayer Dungeon." (authored bounds: the dungeon's ground floor,
 *   1240-1380 x 10140-10270; Quest Helper's wyrmArea is inside)
 * - "Plant some Logavano seeds at the Tithe Farm." Stand-in (Ryan minigame rule, manager
 *   2026-12-07; BACKLOG: the Tithe Farm): searching the farm's seed table with 74 Farming (Wiki
 *   "Logavano seed").
 * - "Deliver an artefact to Captain Khaled." Stand-in (Ryan minigame rule, manager 2026-12-07;
 *   BACKLOG: Stealing artefacts): talking to Captain Khaled with 49 Thieving (Wiki "Stealing
 *   artefacts").
 *
 * Monster Examine on a troll is hooked in MonsterExamineScript (magic utility).
 *
 * "Kill a Zombie in the Shayzien Crypts": one of the crypt's zombies (Dragon Slayer II's `Ds2Crypt`;
 * spawns in the quests npcs.toml), killed on levels 1-3 inside the crypt's square.
 */
class KourendHardScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        for (gate in KourendHardLocs.guild_gates) onLocOpLabel(locTypes, gate, "Open") { guildGate() }
        onLocOpLabel(locTypes, KourendHardLocs.seed_table, "Search") { seedTable() }
        with(QuestTalk) { default(npcTypes, KourendHardNpcs.khaled) { khaled(it) } }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        logger.info { "diary perk Kourend Hard (Mount Karuulm teleports, slayer helm, herb yield, 40 dynamite, ash sanctifier) blocked: not built" }
    }

    /** The guild's east gates: step through, west (in) or east (out). */
    private suspend fun ProtectedAccess.guildGate() {
        val entering = player.coords.x >= GATE_X
        if (entering && player.woodcuttingLvl < GUILD_LEVEL) {
            // Bone Voyage: Berry comes to the gate and signs the sawmill proposal.
            if (WoodcuttingGuildGate.onRefused?.invoke(this) == true) return
            mes("You need a Woodcutting level of 60 to enter the Woodcutting Guild.") // Authored (not Wiki).
            return
        }
        val z = player.coords.z.coerceIn(GATE_Z)
        telejump(CoordGrid(if (entering) GATE_X - 1 else GATE_X + 1, z, 0))
        if (entering) diaries.complete(player, DiaryTask.KourendWoodcuttingGuild)
    }

    /** Stand-in (Ryan minigame rule): see the class KDoc. */
    private fun ProtectedAccess.seedTable() {
        if (player.farmingLvl < LOGAVANO_LEVEL) {
            mes("You need a Farming level of 74 to plant logavano seeds.") // Authored (not Wiki).
            return
        }
        diaries.complete(player, DiaryTask.KourendLogavano)
        mes("You plant some logavano seeds in the Tithe Farm.") // Authored (not Wiki): stand-in.
    }

    /** Stand-in (Ryan minigame rule): see the class KDoc. */
    private suspend fun ProtectedAccess.khaled(npc: Npc) {
        startDialogue(npc) {
            chatPlayer(neutral, "Hello.")
            if (player.thievingLvl < ARTEFACT_THIEVING) {
                // Authored (not Wiki).
                chatNpc(neutral, "Come back when you're a better thief. I need someone with at least 49 Thieving.")
                return@startDialogue
            }
            // Authored (not Wiki): stand-in.
            chatNpc(happy, "You've brought me an artefact? Excellent work. The Piscarilius thanks you.")
        }
        if (player.thievingLvl >= ARTEFACT_THIEVING) diaries.complete(player, DiaryTask.KourendArtefact)
    }

    private fun killed(npc: Npc, hero: Player) {
        val c = npc.coords
        if (c.level in 1..3 && npc.type.internalName in CRYPT_ZOMBIES && c.x in CRYPT_X && c.z in CRYPT_Z) {
            diaries.complete(hero, DiaryTask.KourendCryptZombie)
        }
        if (c.level != 0) return
        if (npc.type.name == SHAMAN && c.x in 1289..1333 && c.z in 10067..10100) {
            diaries.complete(hero, DiaryTask.KourendLizardmanShaman)
        }
        if (npc.type.name == WYRM && c.x in 1240..1380 && c.z in 10140..10270) {
            diaries.complete(hero, DiaryTask.KourendWyrm)
        }
        // Kourend & Kebos Elite: "Defeat Skotizo in the Catacombs of Kourend." (his lair, content/bosses).
        if (npc.type.internalName == SKOTIZO) diaries.complete(hero, DiaryTask.KourendSkotizo)
        // Kourend & Kebos Elite: "Kill a Hydra in the Karuulm Slayer Dungeon." (same dungeon bounds)
        if (npc.type.name == HYDRA && c.x in 1240..1380 && c.z in 10140..10270) {
            diaries.complete(hero, DiaryTask.KourendHydra)
        }
    }

    companion object {
        const val GATE_X = 1657
        val GATE_Z = 3504..3505
        /** Wiki "Woodcutting Guild": 60 Woodcutting. */
        const val GUILD_LEVEL = 60
        /** Wiki "Logavano seed": 74 Farming. */
        const val LOGAVANO_LEVEL = 74
        /** Wiki "Stealing artefacts": 49 Thieving. */
        const val ARTEFACT_THIEVING = 49
        const val SHAMAN = "Lizardman shaman"
        const val WYRM = "Wyrm"
        const val HYDRA = "Hydra"
        const val SKOTIZO = "cata_boss"
        val CRYPT_ZOMBIES = setOf("ds2_zombie_melee", "ds2_zombie_ranged", "ds2_zombie_magic")
        /** The crypt's map square (23_155), under the Graveyard of Heroes. */
        val CRYPT_X = 1472..1535
        val CRYPT_Z = 9920..9983

        /** Transcript:Elise, "Hard tasks completed". */
        internal val KOUREND_HARD_CLAIM by lazy {
            TierClaim(
                tier = DiaryTier.Hard,
                reward = KourendHardObjs.radas_blessing_3,
                lamp = KourendHardObjs.hard_lamp,
                claimAsk = "I've completed all of the hard tasks in my Kourend & Kebos Achievement Diary!",
                previousIncomplete =
                    "You need to complete all of the easy and medium tasks too before I can reward you for the more difficult sets.",
                claimed =
                    listOf(
                        "I've upgraded your Rada's blessing for you. You now have a 6% chance of catching two " +
                            "fish at once while using the blessing. It also provides unlimited teleports to the " +
                            "Kourend Woodland and 3 daily teleports to Mount",
                        "Karuulm. On top of that, Captain Cleive will show you how to use a Slayer helmet in " +
                            "place of a Shayzien helm, you'll get a 5% increase in yield from the Hosidius and " +
                            "Farming Guild Herb patches, Thirus will give you 40",
                        "free Dynamite per day, Eodan in the Forthos Dungeon will now tan hide for you at 4 times " +
                            "the normal price down from 6 times and Tyss at the Dark Altar will give you an ash " +
                            "sanctifier too.",
                    ),
            )
        }
        /** Transcript:Elise, "Elite tasks completed". */
        internal val KOUREND_ELITE_CLAIM by lazy {
            TierClaim(
                tier = DiaryTier.Elite,
                reward = KourendHardObjs.radas_blessing_4,
                lamp = KourendHardObjs.elite_lamp,
                claimAsk = "I've completed all of the elite tasks in my Kourend & Kebos Achievement Diary!",
                previousIncomplete =
                    "You need to complete all of the easy, medium and hard tasks too before I can reward you for the elite task set.",
                granted = "I can see that, well done! You've completed all of the tasks in the Kourend & Kebos area! Here's your reward!",
                claimed =
                    listOf(
                        "I've upgraded your Rada's blessing for you. You now have an 8% chance of catching two " +
                            "fish at once while using the blessing. It also provides unlimited teleports to the " +
                            "Kourend Woodland and to Mount Karuulm. On",
                        "top of that, Konar quo Maten will give you 20 Slayer Points per task rather than 18, " +
                            "you'll be 10% less likely to burn food at the Hosidius City Kitchens, you'll get 10% " +
                            "more Blood runes when Runecrafting, you'll no",
                        "longer need to wear heat protection inside the Karuulm Slayer Dungeon, Thirus will give " +
                            "you 80 free Dynamite per day, Eodan in the Forthos Dungeon will now tan hide for you at " +
                            "2 times the normal price down",
                        "from 4 times and the experience provided by the ash sanctifier is increased too, and " +
                            "finally you'll be more likely to gain higher tiered ores from Blast Mining.",
                    ),
            )
        }
    }
}

internal object KourendHardLocs : LocReferences() {
    val guild_gates = listOf(find("wcguild_gatel"), find("wcguild_gater"))
    val seed_table = find("tithe_plant_seed_table")
}

internal object KourendHardNpcs : NpcReferences() {
    val khaled = find("piscarilius_captain_khaled_default")
}

internal object KourendHardObjs : ObjReferences() {
    val radas_blessing_3 = find("zeah_blessing_hard")
    val hard_lamp = find("diary_hard_lamp")
    val radas_blessing_4 = find("zeah_blessing_elite")
    val elite_lamp = find("diary_elite_lamp")
}
