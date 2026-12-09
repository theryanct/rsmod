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
import org.rsmod.api.player.stat.PlayerSkillXP
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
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
 * Ryan stand-in 2026-12-06 (BACKLOG: the real content later): "Complete a novice game of Pest
 * Control." = crossing the novice lander's gangplank at 40+ combat; "Score a goal in a Gnomeball
 * match." = talking to the Gnome Coach; "Claim any Chompy bird hat from Rantz." = Rantz's
 * Claim-hats (post-quest), which gives the first hat with no kill count.
 */
class WesternEasyScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val logger = InlineLogger()
    private val elderGnomeChild by lazy {
        // Western Medium's claim: WesternMediumScript.
        val medium = listOf(WesternMediumScript.WESTERN_MEDIUM_CLAIM, WesternHardScript.WESTERN_HARD_CLAIM, WesternHardScript.WESTERN_ELITE_CLAIM)
        DiaryTaskmaster(diaries, ELDER_GNOME_CHILD, WesternObjs.western_banner_1, WesternObjs.easy_lamp, medium)
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) { default(npcTypes, WesternNpcs.elder_gnome_child) { with(elderGnomeChild) { talk(it) } } }
        for (rantz in WesternNpcs.rantzes) onNpcOpLabel(npcTypes, rantz, "Claim-arrows") { claimArrows(it) }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        onEvent<ObjTakenEvent> { taken(player, obj, at) }
        // Ryan stand-in 2026-12-06 (BACKLOG: the real Pest Control, Gnome Ball and chompy kill
        // counts later): simple actions that tick the three tasks whose content isn't built.
        onNpcOpLabel(npcTypes, WesternNpcs.rantz_post_quest, "Claim-hats") { claimHat(it) }
        with(QuestTalk) { default(npcTypes, WesternNpcs.gnome_coach) { gnomeCoach(it) } }
        onLocOpLabel(locTypes, WesternLocs.novice_gangplank, "Cross") { boardNoviceLander() }
    }

    /**
     * Ryan stand-in 2026-12-06: Rantz's "Claim-hats" gives the first chompy bird hat (Wiki "Chompy
     * bird hat": the ogre bowman hat, normally 30 kills) with no kill count, and ticks "Claim any
     * Chompy bird hat from Rantz." Real chompy kill counts are BACKLOG.
     */
    private suspend fun ProtectedAccess.claimHat(npc: Npc) {
        if (inv.isFull()) {
            startDialogue(npc) { chatNpc(neutral, "No space 'uman. Make some for da hatsie.") } // Authored (not Wiki).
            return
        }
        invAdd(inv, WesternObjs.chompy_hat_1)
        // Chompy Bird Hunting page.
        publish(org.rsmod.api.player.events.CollectionLogObtained(player, WesternObjs.chompy_hat_1.id))
        diaries.complete(player, DiaryTask.WesternChompyHat)
        // Same stand-in for Western Medium (manager for Ryan 2026-12-08): "Claim a Chompy bird hat
        // from Rantz after registering at least 125 kills."
        diaries.complete(player, DiaryTask.WesternChompyHat125)
        // Same stand-in for Western Hard (manager for Ryan 2026-12-07): "Claim a Chompy bird hat from
        // Rantz after registering at least 300 kills." ticks on a claim too (no kill counts yet).
        diaries.complete(player, DiaryTask.WesternChompyHat300)
        // ... and Western Elite's "after registering at least 1,000 kills" (same stand-in).
        diaries.complete(player, DiaryTask.WesternChompyHat1000)
        startDialogue(npc) { chatNpc(happy, "Here's da hatsie for da good shooter!") } // Authored (not Wiki).
    }

    /**
     * Ryan stand-in 2026-12-06: talking to the Gnome Coach (Transcript:Gnome Coach's opening) ticks
     * "Score a goal in a Gnomeball match." The Gnome Ball minigame is BACKLOG.
     */
    private suspend fun ProtectedAccess.gnomeCoach(npc: Npc) {
        startDialogue(npc) {
            chatNpc(neutral, "Run faster! Faster!")
            chatPlayer(neutral, "Excuse me?")
            chatNpc(neutral, "Oh, sorry, I didn't notice you there.")
        }
        diaries.complete(player, DiaryTask.WesternGnomeball)
        mes("The coach lets you take a shot at the goal, and you score!") // Authored (not Wiki).
    }

    /**
     * Ryan stand-in 2026-12-06: crossing the novice lander's gangplank at the Void Knights' Outpost
     * (Wiki: the novice lander needs combat level 40) ticks "Complete a novice game of Pest
     * Control." The Pest Control minigame is BACKLOG; the player stays on the pier.
     */
    private fun ProtectedAccess.boardNoviceLander() {
        if (PlayerSkillXP.calculateCombatLevel(player) < NOVICE_COMBAT) {
            mes("You need a combat level of 40 to board this lander.") // Authored (not Wiki).
            return
        }
        diaries.complete(player, DiaryTask.WesternPestControl)
        mes("The Void Knights thank you for helping defend the outpost.") // Authored (not Wiki).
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
     * Western Provinces Diary"; Wiki Rantz: 25 ogre arrows a day for the Easy tier, 50 for the
     * Medium tier, Wiki Western Provinces Diary Medium rewards). The cache's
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
        val arrows =
            when {
                diaries.tierComplete(player, DiaryRegion.Western, DiaryTier.Hard) -> HARD_ARROWS
                diaries.tierComplete(player, DiaryRegion.Western, DiaryTier.Medium) -> MEDIUM_ARROWS
                else -> EASY_ARROWS
            }
        invAdd(inv, WesternObjs.ogre_arrow, arrows)
        vars[DailyVarBits.western_rantz_arrows] = 1
        startDialogue(npc) { chatNpc(happy, "Hav' da stabbies. More toe'morrow if you come see Rantz.") }
    }

    private companion object {
        /** Wiki "Pest Control": the novice lander's combat level. */
        const val NOVICE_COMBAT = 40
        /** Wiki Rantz: the Easy tier's daily ogre arrows. */
        const val EASY_ARROWS = 25
        /** Wiki Western Provinces Diary, Medium rewards: 50 ogre arrows a day. */
        const val MEDIUM_ARROWS = 50
        /** Wiki Western Provinces Diary, Hard rewards: 100 ogre arrows a day. */
        const val HARD_ARROWS = 100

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
    val rantz_post_quest = find("rantz_post_quest")
    val rantzes = listOf(find("rantz_pre_quest"), rantz_post_quest)
    val gnome_coach = find("gnome_ball_coach")
}

internal object WesternLocs : LocReferences() {
    /** The novice lander's gangplank (intermediate/veteran are pest_lander_gangplank_2/_3). */
    val novice_gangplank = find("pest_lander_gangplank")
}

internal object WesternObjs : ObjReferences() {
    val western_banner_1 = find("western_banner_easy")
    val easy_lamp = find("diary_easy_lamp")
    val swamp_toad = find("swamp_toad")
    val ogre_arrow = find("ogre_arrow")
    /** Wiki "Chompy bird hat": cbhat1, the ogre bowman hat. */
    val chompy_hat_1 = find("cbhat1")
}
