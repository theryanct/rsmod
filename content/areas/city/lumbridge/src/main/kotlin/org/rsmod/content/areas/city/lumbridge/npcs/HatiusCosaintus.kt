package org.rsmod.content.areas.city.lumbridge.npcs

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.ClientScripts.toplevelSidebuttonSwitch
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.areas.city.lumbridge.configs.lumbridge_npcs
import org.rsmod.game.entity.Npc
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

class HatiusCosaintus @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpNpc1(lumbridge_npcs.mikasi) { startDialogue(it.npc) }
        onOpNpc1(lumbridge_npcs.hatius_cosaintus) { hatius(it.npc) }
    }

    /** Hatius moved to the Falador pub (3 Nov 2026); his diary role went to Mikasi. */
    private suspend fun ProtectedAccess.hatius(npc: Npc) =
        startDialogue(npc) {
            chatPlayer(neutral, "You look fancy.")
            chatNpc(
                happy,
                "Ah, what ho! I am utterly astonished that you espied me! I did think myself to " +
                    "be executing a most remarkable ruse. Alas, it seems I have faltered in my " +
                    "attempt to blend in with the plebeian populace.",
            )
            chatPlayer(confused, "Er... Yeah...")
            chatNpc(
                neutral,
                "Well, I will not allow this ignominious incident to sully this otherwise " +
                    "resplendent day. Now, I beseech thee, be gone with alacrity. I wish to " +
                    "partake in beverages without the trouble of your presence.",
            )
            chatPlayer(neutral, "Alright...")
        }

    /** Transcript:Mikasi ("Easy tasks completed", standard dialogue). */
    private suspend fun ProtectedAccess.startDialogue(npc: Npc) {
        val region = DiaryRegion.Lumbridge
        if (diaries.tierComplete(player, region, DiaryTier.Easy) &&
            !diaries.claimed(player, region, DiaryTier.Easy)) {
            if (inv.freeSpace() < 2) {
                mes("You need two free inventory spaces to claim your reward.") // Authored (not Wiki).
                return
            }
            startDialogue(npc) {
                chatPlayer(happy, "I've completed all of the easy tasks in my Lumbridge & Draynor Achievement Diary!")
                chatNpc(neutral, "Quite... You'll be wanting a reward then.")
                chatPlayer(happy, "Yes please!")
            }
            invAdd(inv, MikasiObjs.explorers_ring_1)
            invAdd(inv, MikasiObjs.easy_lamp)
            diaries.setClaimed(player, region, DiaryTier.Easy)
            startDialogue(npc) {
                chatNpc(
                    happy,
                    "This ring is a symbol of your exploration of Lumbridge and Draynor. It can " +
                        "recharge half of your run energy twice per day and cast low level alchemy " +
                        "without runes 30 times per day.",
                )
                chatPlayer(happy, "Wow, thanks!")
                chatNpc(neutral, "If you ever lose your ring, come back to me to reclaim it.")
            }
            return
        }
        // Transcript:Hatius Cosaintus, "Medium/Hard/Elite tasks completed" (each needs the tier
        // below claimed first here).
        if (claimTier(npc, DiaryTier.Easy, DiaryTier.Medium)) return
        if (claimTier(npc, DiaryTier.Medium, DiaryTier.Hard)) return
        if (claimTier(npc, DiaryTier.Hard, DiaryTier.Elite)) return
        val ring = MikasiObjs.explorers_ring_1
        val lostRing = diaries.claimed(player, region, DiaryTier.Easy) &&
            invTotal(inv, ring) == 0 && invTotal(bank, ring) == 0 && invTotal(worn, ring) == 0
        startDialogue(npc) { mainMenu(lostRing) }
    }

    private suspend fun ProtectedAccess.claimTier(npc: Npc, below: DiaryTier, tier: DiaryTier): Boolean {
        val region = DiaryRegion.Lumbridge
        if (!diaries.claimed(player, region, below) || diaries.claimed(player, region, tier)) return false
        if (!diaries.tierComplete(player, region, tier)) return false
        if (inv.freeSpace() < 2) {
            mes("You need two free inventory spaces to claim your reward.") // Authored (not Wiki).
            return true
        }
        val name = tier.name.lowercase()
        startDialogue(npc) {
            chatPlayer(happy, "I've completed all of the $name tasks in my Lumbridge & Draynor achievement diary!")
            if (tier == DiaryTier.Elite) {
                chatNpc(happy, "I can see that, well done! You've completed all of the tasks in the Lumbridge & Draynor diary! You've earned another reward.")
            } else {
                chatNpc(neutral, "Quite... You'll be wanting a reward then.")
                chatPlayer(happy, "Yes please!")
            }
        }
        val (ring, lamp) =
            when (tier) {
                DiaryTier.Medium -> MikasiObjs.explorers_ring_2 to MikasiObjs.medium_lamp
                DiaryTier.Hard -> MikasiObjs.explorers_ring_3 to MikasiObjs.hard_lamp
                else -> MikasiObjs.explorers_ring_4 to MikasiObjs.elite_lamp
            }
        invAdd(inv, ring)
        invAdd(inv, lamp)
        diaries.setClaimed(player, region, tier)
        startDialogue(npc) {
            when (tier) {
                DiaryTier.Medium ->
                    chatNpc(happy, "I've upgraded your Explorer's ring for you. It can restore half of your run energy and teleport you to the Draynor cabbage patch three times per day.")
                DiaryTier.Hard ->
                    chatNpc(happy, "I've upgraded your Explorer's ring for you. It now has unlimited cabbage teleports and four charges to restore half your run energy. Collecting Tears of Guthix will now provide increased experience.")
                else -> {
                    chatNpc(happy, "I've upgraded your Explorer's ring for you. In addition to the previous benefits you can now block an additional slayer target with slayer masters, recharge all of your run energy three times per day and cast high")
                    chatNpc(happy, "level alchemy thirty times per day. The Culinaromancer's chest is now 20% cheaper and you'll receive double wire when thieving in Dorgesh-Kaan.")
                }
            }
            chatPlayer(happy, "Wow, thanks!")
        }
        return true
    }

    private suspend fun Dialogue.mainMenu(lostRing: Boolean = false) {
        val choice =
            if (lostRing) {
                choice4(
                    "Can I have another ring?", 4,
                    "Who are you?", 1,
                    "I have a question about my Achievement Diary", 2,
                    "Bye!", 3,
                )
            } else {
                choice3("Who are you?", 1, "I have a question about my Achievement Diary", 2, "Bye!", 3)
            }
        when (choice) {
            1 -> interrogate()
            2 -> achievementDiaryQuestion()
            3 -> bye()
            4 -> anotherRing()
        }
    }

    private suspend fun Dialogue.anotherRing() {
        chatPlayer(quiz, "Can I have another ring?")
        if (access.inv.isFull()) return
        access.invAdd(access.inv, MikasiObjs.explorers_ring_1)
        objbox(MikasiObjs.explorers_ring_1, "Mikasi gives you another ring.")
        mainMenu()
    }

    private suspend fun Dialogue.interrogate() {
        chatPlayer(quiz, "Who are you?")
        chatNpc(
            neutral,
            "I'm Mikasi, the taskmaster for the Lumbridge & Draynor Achievement Diary.",
        )
        chatPlayer(quiz, "What is the Achievement Diary?")
        chatNpc(
            neutral,
            "It's a diary that helps you keep track of particular " +
                "achievements. In the Lumbridge and Draynor area it " +
                "can help you discover some quite useful things. " +
                "Eventually, with enough exploration, the inhabitants will " +
                "reward you",
        )
        // TODO(content): Open achievement diary overlay
        toplevelSidebuttonSwitch(player, constants.toplevel_details)
        chatNpc(neutral, "You can see the list of tasks on the side-panel.")
        mainMenu()
    }

    private suspend fun Dialogue.achievementDiaryQuestion() {
        chatPlayer(quiz, "I have a question about my Achievement diary.")
        val choice =
            choice4(
                "What is the Achievement Diary?",
                1,
                "What are the rewards?",
                2,
                "How do I claim the rewards?",
                3,
                "Bye!",
                4,
            )
        when (choice) {
            1 -> achievementDiaryExplanation()
            2 -> rewardExplanation()
            3 -> claimingRewards()
            4 -> bye()
        }
    }

    private suspend fun Dialogue.achievementDiaryExplanation() {
        chatPlayer(quiz, "What is the Achievement Diary?")
        chatNpc(
            neutral,
            "It's a diary that helps you keep track of particular " +
                "achievements. In the Lumbridge and Draynor area it " +
                "can help you discover some quite useful things. " +
                "Eventually, with enough exploration, the inhabitants will " +
                "reward you.",
        )
        // TODO(content): Open achievement diary overlay
        toplevelSidebuttonSwitch(player, constants.toplevel_details)
        chatNpc(neutral, "You can see the list of tasks on the side-panel.")
        mainMenu()
    }

    private suspend fun Dialogue.rewardExplanation() {
        chatNpc(
            happy,
            "Well, there are four different Explorer's rings, which " +
                "match up with the four levels of difficulty. Each has the " +
                "same rewards as the previous level and some additional " +
                "benefits too... which tier of rewards would you like to " +
                "know more about?",
        )
        val choice =
            choice4(
                "Easy Rewards.",
                1,
                "Medium Rewards.",
                2,
                "Hard Rewards.",
                3,
                "Elite Rewards.",
                4,
            )
        when (choice) {
            1 -> easyRewards()
            2 -> mediumRewards()
            3 -> hardRewards()
            4 -> eliteRewards()
        }
    }

    private suspend fun Dialogue.easyRewards() {
        chatPlayer(neutral, "Tell me more about the Easy rewards please!")
        chatNpc(
            happy,
            "If you complete all of the easy tasks in Lumbridge and " +
                "Draynor, your ring can recharge half of your run " +
                "energy twice per day and cast low level alchemy " +
                "without runes 30 times per day.",
        )
        chatPlayer(happy, "Thanks!")
    }

    private suspend fun Dialogue.mediumRewards() {
        chatPlayer(neutral, "Tell me more about the Medium rewards please!")
        chatNpc(
            happy,
            "In addition to the easy rewards, your ring can restore " +
                "half of your run energy and teleport you to the " +
                "Draynor cabbage patch three times per day.",
        )
        chatPlayer(happy, "Thanks!")
    }

    private suspend fun Dialogue.hardRewards() {
        chatPlayer(neutral, "Tell me more about the Hard rewards please!")
        chatNpc(
            happy,
            "In addition to the easy and medium benefits, the ring " +
                "will have unlimited cabbage teleports and four charges to " +
                "restore half your run energy. Collecting Tears of " +
                "Guthix will provide increased experience.",
        )
        chatPlayer(happy, "Thanks!")
    }

    private suspend fun Dialogue.eliteRewards() {
        chatPlayer(neutral, "Tell me more about the Elite rewards please!")
        chatNpc(
            happy,
            "In addition to the previous tiers of rewards, you can " +
                "block an additional slayer target with slayer masters, " +
                "recharge all of your run energy three times per day " +
                "and cast high level alchemy thirty times per day. The " +
                "Culinaromancer's chest is 20% cheaper, you can use " +
                "Fairy rings without needing a dramen or lunar staff " +
                "and you'll receive double wire when thieving in " +
                "Dorgesh-Kaan.",
        )
        chatPlayer(happy, "Thanks!")
    }

    private suspend fun Dialogue.claimingRewards() {
        chatPlayer(quiz, "How do I claim the rewards?")
        chatNpc(
            neutral,
            "One should complete the tasks in Lumbridge and " +
                "Draynor so they're ticked off, then speak to me to be " +
                "rewarded.",
        )
        mainMenu()
    }

    private suspend fun Dialogue.bye() {
        chatPlayer(happy, "Bye!")
        chatNpc(happy, "See you later.")
    }
}

internal object MikasiObjs : ObjReferences() {
    val explorers_ring_1 = find("lumbridge_ring_easy")
    val easy_lamp = find("diary_easy_lamp")
    val explorers_ring_2 = find("lumbridge_ring_medium")
    val explorers_ring_3 = find("lumbridge_ring_hard")
    val explorers_ring_4 = find("lumbridge_ring_elite")
    val medium_lamp = find("diary_med_lamp")
    val hard_lamp = find("diary_hard_lamp")
    val elite_lamp = find("diary_elite_lamp")
}
