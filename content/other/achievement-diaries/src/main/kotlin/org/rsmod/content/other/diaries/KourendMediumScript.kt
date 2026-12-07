package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.farmingLvl
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Kourend & Kebos Achievement Diary, Medium tier (skilling 2026-12-07): Elise's Medium claim
 * ([KOUREND_MEDIUM_CLAIM], wired into KourendEasyScript's taskmaster; Rada's blessing 2 + the
 * medium lamp), and the tasks whose hook lives here:
 *
 * - "Kill a Lizardman." (any npc named Lizardman; brutes and shamans are other npcs)
 * - "Enter the Farming Guild." (Wiki: "You have to walk through the guild's main entrance"; the
 *   cache's double door at 1248-1249,3723, 45 Farming; the guild lies north of it)
 *
 * Hooked elsewhere: FairyRingScript (CIR), KharedstsMemoirs (the five cities' varbits), Hunter
 * (Kourend Woodland chinchompas), Woodcutting (the mahoganies north of the Farming Guild).
 * KourendEasyScript binds Rada's blessing 2's 5 daily Woodland teleports; Fishing rolls its 4%
 * extra fish; Tanning reads the medium reward varbit for Eodan's price.
 */
class KourendMediumScript
@Inject
constructor(private val locTypes: LocTypeList, private val diaries: AchievementDiaries) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        for (door in KourendMediumLocs.guild_doors) onLocOpLabel(locTypes, door, "Open") { guildDoor() }
        logger.info { "diary task KourendSulphur blocked: Lovakengj's volcanic sulphur rocks (and the face-mask fumes) aren't built" }
        logger.info { "diary task KourendSpellbook blocked: Tyss's Dark Altar spellbook swap isn't built" }
        logger.info { "diary task KourendCrane blocked: Piscarilius crane repair isn't built" }
        logger.info { "diary task KourendIntelligence blocked: Shayzien intelligence and Captain Ginea aren't built" }
        logger.info { "diary task KourendBluegill blocked: Molch Island aerial fishing isn't built" }
        logger.info { "diary task KourendBoulderLeap blocked: the dense essence mine boulder shortcut isn't built" }
        logger.info { "diary task KourendWintertodt blocked: the Wintertodt minigame isn't built" }
        logger.info { "diary perk Kourend Medium dense essence 5% double, Thirus's 20 dynamite, Crabclaw Isle blocked: not built" }
    }

    private fun killed(npc: Npc, hero: Player) {
        if (npc.type.name == LIZARDMAN) diaries.complete(hero, DiaryTask.KourendLizardman)
    }

    /** The main entrance's double door: the tile north of it is inside, south outside. */
    private suspend fun ProtectedAccess.guildDoor() {
        val entering = player.coords.z < DOOR_Z
        if (entering && player.farmingLvl < FARMING_GUILD_LEVEL) {
            mes("You need a Farming level of $FARMING_GUILD_LEVEL to enter the Farming Guild.") // Authored (not Wiki).
            return
        }
        val x = player.coords.x.coerceIn(DOOR_X)
        telejump(CoordGrid(x, if (entering) DOOR_Z + 1 else DOOR_Z - 1, 0))
        delay(1)
        if (entering) diaries.complete(player, DiaryTask.KourendFarmingGuild)
    }

    companion object {
        const val LIZARDMAN = "Lizardman"
        /** Wiki "Farming Guild": 45 Farming to enter. */
        const val FARMING_GUILD_LEVEL = 45
        /** Cache: kebos_farming_guild_door_left/right_closed at 1248,3723 and 1249,3723. */
        const val DOOR_Z = 3723
        val DOOR_X = 1248..1249

        /** Transcript:Elise, "Medium tasks completed". */
        internal val KOUREND_MEDIUM_CLAIM by lazy {
            TierClaim(
                tier = DiaryTier.Medium,
                reward = KourendMediumObjs.radas_blessing_2,
                lamp = KourendMediumObjs.medium_lamp,
                claimAsk = "I've completed all of the medium tasks in my Kourend & Kebos Achievement Diary!",
                previousIncomplete = "You need to complete all of the easy tasks too before I can reward you for the more difficult sets.",
                claimed =
                    listOf(
                        "I've upgraded your Rada's blessing for you. You now have a 4% chance of catching two " +
                            "fish at once while using the blessing. It also provides 5 daily teleports to the " +
                            "Kourend Woodland. On top of that, you'll have a",
                        "5% chance to mine two dense essence blocks at once, Thirus will give you 20 free " +
                            "Dynamite per day and Eodan in the Forthos Dungeon will now tan hide for you at 6 " +
                            "times the normal price down from 8 times.",
                    ),
            )
        }
    }
}

internal object KourendMediumLocs : LocReferences() {
    val guild_doors = listOf(find("kebos_farming_guild_door_left_closed"), find("kebos_farming_guild_door_right_closed"))
}

internal object KourendMediumObjs : ObjReferences() {
    val radas_blessing_2 = find("zeah_blessing_medium")
    val medium_lamp = find("diary_med_lamp")
}
