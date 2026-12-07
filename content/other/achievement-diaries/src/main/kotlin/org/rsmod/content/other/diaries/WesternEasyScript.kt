package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.obj.plugin.ObjTakenEvent
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Western Provinces Achievement Diary, Easy tier (skilling 2026-12-06): the Elder Gnome child's
 * claim (Transcript:Elder Gnome child; Western banner 1 + the easy lamp), the swamp toad and
 * Terrorbird tasks, and Rantz's daily free ogre arrows (Western banner 1 perk). The other tasks are
 * hooked where their content is (Hunter, Mining, Agility, MinigameTeleportScript, EssenceMine,
 * Fletching); the double-chompy perk is in BigChompy's bait.
 *
 * - "Collect a swamp toad at the Gnome Stronghold." (Wiki: only the swamp pen north-west of the
 *   Grand Tree counts; its toad spawns are 2407-2426 x 3512-3519, the toads south of the
 *   Stronghold's swamp don't)
 * - "Kill a Terrorbird in the Terrorbird enclosure." (the enclosure south-west of the Stronghold,
 *   its terrorbirds at 2375-2382 x 3429-3440; not the one at 2436,3434)
 *
 * Perks gate on the Easy tier being complete (as Ourania's Ardougne Medium perk does), not on the
 * banner being claimed.
 *
 * BLOCKED (BACKLOG, never credited): "Complete a novice game of Pest Control." (the minigame isn't
 * built), "Score a goal in a Gnomeball match." (Gnome Ball isn't built), "Claim any Chompy bird hat
 * from Rantz." (post-quest chompy hunting has no kill count, no "Check Kills" and no Claim-hats).
 * The tier can't complete yet.
 */
class WesternEasyScript
@Inject
constructor(private val npcTypes: NpcTypeList, private val diaries: AchievementDiaries) : PluginScript() {
    private val logger = InlineLogger()
    private val elderGnomeChild by lazy {
        DiaryTaskmaster(diaries, ELDER_GNOME_CHILD, WesternObjs.western_banner_1, WesternObjs.easy_lamp)
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) { default(npcTypes, WesternNpcs.elder_gnome_child) { with(elderGnomeChild) { talk(it) } } }
        for (rantz in WesternNpcs.rantzes) onNpcOpLabel(npcTypes, rantz, "Claim-arrows") { claimArrows(it) }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        onEvent<ObjTakenEvent> { taken(player, obj, at) }
        // Blocked tasks (BACKLOG, never credited): the content they need isn't built.
        logger.info { "diary task WesternPestControl blocked: the Pest Control minigame isn't built" }
        logger.info { "diary task WesternGnomeball blocked: the Gnome Ball minigame isn't built" }
        logger.info {
            "diary task WesternChompyHat blocked: post-quest chompy bird hunting (kill count, the ogre " +
                "bow's Check Kills, Rantz's Claim-hats) isn't built"
        }
    }

    private fun killed(npc: Npc, hero: Player) {
        val c = npc.coords
        if (npc.id == WesternNpcs.terrorbird.id && c.level == 0 && c.x in 2368..2388 && c.z in 3422..3445) {
            diaries.complete(hero, DiaryTask.WesternTerrorbird)
        }
    }

    private fun taken(player: Player, obj: Int, at: CoordGrid) {
        if (obj == WesternObjs.swamp_toad.id && at.level == 0 && at.x in 2400..2430 && at.z in 3505..3525) {
            diaries.complete(player, DiaryTask.WesternSwampToad)
        }
    }

    /**
     * Rantz's "Claim-arrows" (Transcript:Rantz, "Claiming arrows after completing any tier of
     * Western Provinces Diary"; Wiki Rantz: 25 ogre arrows a day for the Easy tier). The cache's
     * `western_rantz_arrows` is the day's claim, cleared by the diary daily reset.
     */
    private suspend fun ProtectedAccess.claimArrows(npc: Npc) {
        if (!diaries.tierComplete(player, DiaryRegion.Western, DiaryTier.Easy)) {
            mes("You need to complete the easy Western Provinces Diary to claim arrows from Rantz.") // Authored (not Wiki).
            return
        }
        diaryDailyReset()
        if (vars[DailyVarBits.western_rantz_arrows] != 0) {
            startDialogue(npc) { chatNpc(neutral, "You's already claimed da stabbies today 'uman. Come toe'morrow for mor'") }
            return
        }
        if (inv.isFull() && invTotal(inv, WesternObjs.ogre_arrow) == 0) {
            startDialogue(npc) { chatNpc(neutral, "No space 'uman. Make some for da stabbies.") }
            return
        }
        invAdd(inv, WesternObjs.ogre_arrow, EASY_ARROWS)
        vars[DailyVarBits.western_rantz_arrows] = 1
        startDialogue(npc) { chatNpc(happy, "Hav' da stabbies. More toe'morrow if you come see Rantz.") }
    }

    private companion object {
        /** Wiki Rantz: the Easy tier's daily ogre arrows. */
        const val EASY_ARROWS = 25

        /** Transcript:Elder Gnome child (the Easy pages; other tiers' text for the rewards menu). */
        val ELDER_GNOME_CHILD =
            TaskmasterText(
                npcName = "Elder Gnome child",
                rewardNoun = "banner",
                region = DiaryRegion.Western,
                whoAmI =
                    "I'm the eldest of the Gnome children and master of tasks for the Western Provinces " +
                        "Achievement Diary.",
                explanation =
                    listOf(
                        "It's a diary that helps you keep track of particular achievements. In the Western " +
                            "Provinces it can help you discover some quite useful things. Eventually, with " +
                            "enough exploration, the inhabitants will reward you.",
                    ),
                rewardsIntro =
                    listOf(
                        "Well, there are four different Western banners, which match up with the four " +
                            "levels of difficulty. Each has the same rewards as the previous level and some " +
                            "additional benefits too... which tier of rewards would you like to",
                        "know more about?",
                    ),
                tierRewards =
                    listOf(
                        listOf(
                            "If you complete all of the easy tasks in the Western Diary, you have a 25% " +
                                "chance of 2 Chompy birds appearing when hunting and Rantz will provide you " +
                                "with 25 free ogre arrows every day.",
                        ),
                        listOf(
                            "In addition to the easy rewards, the Crystal saw will last for twice as long " +
                                "before reverting to seed, you have a 50% chance of 2 Chompy birds appearing " +
                                "when hunting and Rantz will provide you with 50 free ogre",
                            "arrows every day.",
                        ),
                        listOf(
                            "In addition to the easy and medium benefits, Ilfeen of the Elves can enchant " +
                                "your crystal seed into a Halberd, a locked door under Ape Atoll becomes " +
                                "unlocked, The Void Knights can upgrade your Void armour, the",
                            "Hunter master in the Feldip hills will allow you to hunt in his private hunting " +
                                "ground, teleport crystals can now hold 5 charges, Rantz will provide you with " +
                                "100 ogre arrows every day and the banner will teleport you to",
                            "Piscatoris once per day.",
                        ),
                        listOf(
                            "In addition to the previous tiers of rewards, two Chompy birds will always " +
                                "appear and they have a chance of dropping a pet, Nieve will reward your " +
                                "slayer assignments with more points and Rantz will provide",
                            "you with 150 free ogre arrows every day. The banner will teleport you to " +
                                "Piscatoris as much as you desire and you may resurrect once per day while " +
                                "battling Zulrah.",
                        ),
                    ),
                howToClaim =
                    "Just complete the tasks in the Western provinces so they're ticked off, then come and " +
                        "speak to me for your rewards.",
                claimAsk = "I've completed all of the easy tasks in my Western Achievement Diary!",
                byeReply = "Goodbye adventurer.",
                claimSpaceLine = "You need at least two inventory spaces, make some space and come back.",
                easyClaimed =
                    listOf(
                        "This banner is a symbol of your exploration of the Western Provinces. You now have " +
                            "a 25% chance of 2 Chompy birds appearing when hunting and Rantz will provide " +
                            "you with 25 free ogre arrows every day.",
                    ),
                easyClaimedAfterThanks = "If you ever lose your banner, come back to me to reclaim it.",
                anotherAsk = "Can I have another banner?",
                anotherBox = "The child-shaped entity gives you another banner.",
            )
    }
}

internal object WesternNpcs : NpcReferences() {
    val elder_gnome_child = find("western_gnome_child_diary")
    val terrorbird = find("terrorbird")
    /** Children of the `rantz` multi (pre-quest, and post-quest at exactly 65): both "Claim-arrows". */
    val rantzes = listOf(find("rantz_pre_quest"), find("rantz_post_quest"))
}

internal object WesternObjs : ObjReferences() {
    val western_banner_1 = find("western_banner_easy")
    val easy_lamp = find("diary_easy_lamp")
    val swamp_toad = find("swamp_toad")
    val ogre_arrow = find("ogre_arrow")
}
