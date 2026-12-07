package org.rsmod.content.other.diaries

import org.rsmod.api.config.constants
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.ClientScripts.toplevelSidebuttonSwitch
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.obj.ObjType

/**
 * The text of one region's taskmaster (Transcript:Toby / Transcript:Sir Rebral): every page is a
 * transcript page, in order. [claimSpaceLine] is the transcript's "not 2 inventory spaces" line
 * (Toby's; null when the transcript has none, then an authored message).
 */
internal class TaskmasterText(
    val npcName: String,
    /** "Varrock platebody" / "shield": "Can I have another X?" and "<npc> gives you another X." */
    val rewardNoun: String,
    val region: DiaryRegion,
    val whoAmI: String,
    val explanation: List<String>,
    val rewardsIntro: List<String>,
    /** Easy, Medium, Hard, Elite: each tier's "Tell me more" pages. */
    val tierRewards: List<List<String>>,
    val howToClaim: String,
    /** The player's Easy claim line, when the transcript doesn't say "my <area> Achievement Diary!" (Elder Gnome child). */
    val claimAsk: String? = null,
    /** The npc's reply to "Bye!" ("See you later." unless the transcript differs). */
    val byeReply: String = "See you later.",
    val claimSpaceLine: String?,
    val easyClaimed: List<String>,
    val easyClaimedAfterThanks: String?,
    /** The transcript's reclaim option and box when they aren't "another X" (Wedge, Thorodin). */
    val anotherAsk: String = "Can I have another $rewardNoun?",
    val anotherBox: String = "$npcName gives you another $rewardNoun.",
    /** The transcript's full-inventory reclaim line (Elise's); null: an authored mesbox. */
    val anotherFull: String? = null,
    /** The player's "I have a question" line (Elise capitalises "Diary."). */
    val questionAsk: String = "I have a question about my Achievement diary.",
    /** The rewards menu's four tier options (Elise: "Tell me more about the easy rewards please."). */
    val tierOptions: List<String> = listOf("Easy Rewards.", "Medium Rewards.", "Hard Rewards.", "Elite Rewards."),
    /** The player's tier ask, from the tier label ("Easy"). */
    val tierAsk: (String) -> String = { "Tell me more about the $it rewards please!" },
)

/**
 * A diary taskmaster's Talk-to: the Easy claim when the tier is complete and unclaimed (reward
 * item + [easyLamp]), the reclaim of a lost reward item, and the standard menu. Only the Easy tier
 * is built (P2b), so only it is claimed here.
 */
internal class DiaryTaskmaster(
    private val diaries: AchievementDiaries,
    private val text: TaskmasterText,
    private val easyReward: ObjType,
    private val easyLamp: ObjType,
) {
    suspend fun ProtectedAccess.talk(npc: Npc) {
        val region = text.region
        if (diaries.tierComplete(player, region, DiaryTier.Easy) && !diaries.claimed(player, region, DiaryTier.Easy)) {
            claimEasy(npc)
            return
        }
        startDialogue(npc) {
            chatNpc(happy, "Hello!")
            mainMenu()
        }
    }

    private fun ProtectedAccess.lostReward(): Boolean =
        diaries.claimed(player, text.region, DiaryTier.Easy) &&
            invTotal(inv, easyReward) == 0 && invTotal(bank, easyReward) == 0 && invTotal(worn, easyReward) == 0

    private suspend fun ProtectedAccess.claimEasy(npc: Npc) {
        if (text.claimSpaceLine == null && inv.freeSpace() < 2) {
            mes("You need two free inventory spaces to claim your reward.") // Authored (not Wiki).
            return
        }
        startDialogue(npc) {
            chatPlayer(
                happy,
                text.claimAsk ?: "I've completed all of the easy tasks in my ${text.region.areaName} Achievement Diary!",
            )
            chatNpc(happy, "I can see that, well done! You'll be wanting your reward then!")
            chatPlayer(happy, "Yes please!")
            if (access.inv.freeSpace() < 2) {
                text.claimSpaceLine?.let { chatNpc(neutral, it) }
                return@startDialogue
            }
            access.invAdd(access.inv, easyReward)
            access.invAdd(access.inv, easyLamp)
            diaries.setClaimed(player, text.region, DiaryTier.Easy)
            for (page in text.easyClaimed) chatNpc(happy, page)
            chatPlayer(happy, "Wow, thanks!")
            text.easyClaimedAfterThanks?.let { chatNpc(neutral, it) }
            mainMenu()
        }
    }

    private suspend fun Dialogue.mainMenu() {
        val another = text.anotherAsk
        val question = "I have a question about my Achievement Diary"
        val choice =
            if (access.lostReward()) {
                choice4(another, ANOTHER, "Who are you?", WHO, question, QUESTION, "Bye!", BYE)
            } else {
                choice3("Who are you?", WHO, question, QUESTION, "Bye!", BYE)
            }
        when (choice) {
            ANOTHER -> another()
            WHO -> whoAreYou()
            QUESTION -> question()
            else -> bye()
        }
    }

    private suspend fun Dialogue.another() {
        chatPlayer(quiz, text.anotherAsk)
        if (access.inv.isFull()) {
            val full = text.anotherFull
            if (full != null) chatNpc(neutral, full) else mesbox("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        access.invAdd(access.inv, easyReward)
        objbox(easyReward, text.anotherBox)
        mainMenu()
    }

    private suspend fun Dialogue.whoAreYou() {
        chatPlayer(quiz, "Who are you?")
        chatNpc(neutral, text.whoAmI)
        chatPlayer(quiz, "What is the Achievement Diary?")
        explanation()
        mainMenu()
    }

    private suspend fun Dialogue.explanation() {
        for (page in text.explanation) chatNpc(neutral, page)
        // Transcript: "The player's Achievement Diaries tab is opened" (as Mikasi).
        toplevelSidebuttonSwitch(player, constants.toplevel_details)
        chatNpc(neutral, "You can see the list of tasks on the side-panel.")
    }

    private suspend fun Dialogue.question() {
        chatPlayer(quiz, text.questionAsk)
        when (
            choice4(
                "What is the Achievement Diary?", 1,
                "What are the rewards?", 2,
                "How do I claim the rewards?", 3,
                "Bye!", 4,
            )
        ) {
            1 -> {
                chatPlayer(quiz, "What is the Achievement Diary?")
                explanation()
                mainMenu()
            }
            2 -> rewards()
            3 -> {
                chatPlayer(quiz, "How do I claim the rewards?")
                chatNpc(neutral, text.howToClaim)
                mainMenu()
            }
            else -> bye()
        }
    }

    private suspend fun Dialogue.rewards() {
        for (page in text.rewardsIntro) chatNpc(neutral, page)
        val options = text.tierOptions
        val tier = choice4(options[0], 0, options[1], 1, options[2], 2, options[3], 3)
        val label = listOf("Easy", "Medium", "Hard", "Elite")[tier]
        chatPlayer(happy, text.tierAsk(label))
        for (page in text.tierRewards[tier]) chatNpc(neutral, page)
        chatPlayer(happy, "Thanks!")
    }

    private suspend fun Dialogue.bye() {
        chatPlayer(happy, "Bye!")
        chatNpc(happy, text.byeReply)
    }

    private companion object {
        const val ANOTHER = 0
        const val WHO = 1
        const val QUESTION = 2
        const val BYE = 3
    }
}
