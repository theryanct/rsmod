package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.isType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Varrock Achievement Diary, Easy tier (Ryan 2026-11-30, P2b): the tasks whose content didn't exist
 * yet, each from its OSRS Wiki page, plus Toby's claim. The other Easy tasks are hooked where their
 * content is (GenericShopsScript, Runecraft, Mining, Sawmill, TransportFallback, Agility,
 * Woodcutting, Crafting, Fishing, Thieving); Haig Halen's Kudos (11) in VarrockMuseumScript.
 *
 * - Benny (Transcript:Benny): sells the Varrock Herald (`qip_soa_newspaper2`, Wiki id 11171) for 50
 *   coins; buying one is the task.
 * - Stray dogs (Wiki "Stray dog"): use bones, raw or cooked meat on one to feed it; a bone is the
 *   task. Pet / Shoo-away with the Wiki's overheads. Simplified: a fed or petted dog doesn't
 *   follow the player (no npc-follow-player AI for world npcs yet).
 * - Toby (Transcript:Toby): Varrock armour 1 + antique lamp, reclaim, standard menu.
 */
class VarrockEasyScript
@Inject
constructor(private val npcTypes: NpcTypeList, private val diaries: AchievementDiaries) :
    PluginScript() {
    private val toby by lazy {
        DiaryTaskmaster(
            diaries,
            TOBY,
            VarrockObjs.varrock_armour_1,
            VarrockObjs.easy_lamp,
            higherTiers = listOf(mediumClaim, hardClaim, eliteClaim),
        )
    }

    /**
     * Transcript:Toby, "Medium tasks completed". The {{tmissing}} reply follows the
     * transcript's elite-tier line ("You need to complete all of the easy ... tasks too").
     */
    private val mediumClaim by lazy {
        TierClaim(
            tier = DiaryTier.Medium,
            reward = VarrockObjs.varrock_armour_2,
            lamp = VarrockObjs.medium_lamp,
            claimAsk = "I've completed all of the medium tasks in my Varrock achievement diary!",
            previousIncomplete =
                "You need to complete all of the easy tasks too before I can reward you for the medium task set.",
            claimed =
                listOf(
                        "I've upgraded your Varrock armour for you. You now have a 10% chance of mining two ores at once up to mithril and a 10% chance of smelting 2 bars at once up to mithril, when using the Edgeville furnace. Zaff will",
                        "stock 30 Battlestaves per day.",
                ),
        )
    }

    /** Transcript:Toby, "Hard tasks completed" ({{tmissing}} as the medium claim). */
    private val hardClaim by lazy {
        TierClaim(
            tier = DiaryTier.Hard,
            reward = VarrockObjs.varrock_armour_3,
            lamp = VarrockObjs.hard_lamp,
            claimAsk = "I've completed all of the hard tasks in my Varrock achievement diary!",
            previousIncomplete =
                "You need to complete all of the easy and medium tasks too before I can reward you for the hard task set.",
            claimed =
                listOf(
                    "I've upgraded your Varrock armour for you. You now have a 10% chance of mining two ores at once up to adamant and a 10% chance of smelting 2 bars at once up to adamant, when using the Edgeville furnace. Zaff",
                    "will stock 60 Battlestaves per day and you can now access the bank at the Cooking guild.",
                ),
        )
    }

    /** Transcript:Toby, "Elite tasks completed". */
    private val eliteClaim by lazy {
        TierClaim(
            tier = DiaryTier.Elite,
            reward = VarrockObjs.varrock_armour_4,
            lamp = VarrockObjs.elite_lamp,
            claimAsk = "I've completed all of the elite tasks in my Varrock achievement diary!",
            previousIncomplete =
                "You need to complete all of the easy, medium and hard tasks too before I can reward you for the elite task set.",
            claimed =
                listOf(
                    "I've upgraded your Varrock armour for you. You now have a 10% chance of mining two ores at once up to runite and a 10% chance of smelting 2 bars at once up to runite, when using the Edgeville furnace. Zaff will",
                    "stock 120 Battlestaves per day and the plate functions as a Prospector top.",
                ),
        )
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            default(npcTypes, VarrockNpcs.benny) { benny(it) }
            default(npcTypes, VarrockNpcs.toby) { with(toby) { talk(it) } }
        }
        for (dog in VarrockNpcs.stray_dogs) {
            onOpNpcU(dog) { feedDog(it.npc, it.objType, it.invSlot) }
            onOpNpc4(dog) { shoo(it.npc) }
            onOpNpc5(dog) { pet(it.npc) }
        }
    }

    /* Benny (Varrock Square) */

    private suspend fun ProtectedAccess.benny(npc: Npc) {
        startDialogue(npc) {
            when (
                choice4(
                    "Can I have a newspaper, please?", 1,
                    "How much does a paper cost?", 2,
                    "Varrock Herald? Never heard of it.", 3,
                    "Anything interesting in there?", 4,
                )
            ) {
                1 -> {
                    chatPlayer(neutral, "Can I have a newspaper, please?")
                    chatNpc(happy, "Certainly, Guv. That'll be 50 coins, please.")
                }
                2 -> {
                    chatPlayer(neutral, "How much does a paper cost?")
                    chatNpc(happy, "Just 50 coins! An absolute bargain! Want one?")
                }
                3 -> {
                    chatPlayer(neutral, "Varrock Herald? Never heard of it.")
                    chatNpc(
                        neutral,
                        "For the illiterate amongst us, I shall elucidate. The Varrock Herald is a new " +
                            "newspaper. It is edited, printed and published by myself, Benny Gutenberg, " +
                            "and each edition promises to enthrall the reader with",
                    )
                    chatNpc(happy, "captivating material! Now, can I interest you in buying one for a mere 50 coins?")
                }
                else -> {
                    chatPlayer(neutral, "Anything interesting in there?")
                    chatNpc(
                        happy,
                        "Of course there is, mate. Packed full of thought provoking insights, contentious " +
                            "interviews and celebrity scandalmongering! An excellent read and all for just " +
                            "50 coins! Want one?",
                    )
                }
            }
            buyPaper()
        }
    }

    private suspend fun Dialogue.buyPaper() {
        if (access.invTotal(access.inv, VarrockObjs.coins) < NEWSPAPER_PRICE) {
            chatPlayer(sad, "Maybe when I've got more money on me.")
            chatNpc(neutral, "Well, no cash, no paper. Live in ignorance.")
            return
        }
        when (choice2("Sure, here you go...", true, "No, thanks.", false)) {
            true -> {
                chatPlayer(happy, "Sure, here you go...")
                val coinsLeft = access.invTotal(access.inv, VarrockObjs.coins) > NEWSPAPER_PRICE
                if (access.inv.isFull() && coinsLeft) {
                    access.mes("You don't have enough inventory space.") // Authored (not Wiki).
                    return
                }
                access.invDel(access.inv, VarrockObjs.coins, NEWSPAPER_PRICE)
                access.invAdd(access.inv, VarrockObjs.newspaper)
                diaries.complete(player, DiaryTask.VarrockNewspaper)
            }
            false -> chatNpc(neutral, "Okay, suit yourself. Plenty more fish in the sea.")
        }
    }

    /* Stray dogs (Varrock) */

    private fun ProtectedAccess.feedDog(npc: Npc, obj: UnpackedObjType, slot: Int) {
        if (VarrockObjs.disgusting.any { obj.isType(it) }) {
            mes("That's disgusting - you can't give it to the poor dog!")
            return
        }
        val bone = obj.isBones()
        val meat = VarrockObjs.meats.any { obj.isType(it) }
        if (!bone && !meat) {
            // Wiki: "If the offering is inedible, the dog will growl and not eat it."
            npc.say("Grrrr!") // Authored (not Wiki).
            return
        }
        if (inv[slot]?.id != obj.id) return
        invDel(inv, obj, 1, slot = slot)
        // Wiki: "When players feed it, it happily barks".
        npc.say("Woof!")
        if (bone) diaries.complete(player, DiaryTask.VarrockDogBone)
    }

    /** Bones: buried bones (the cache's bones category, every one has a "Bury" op). */
    private fun UnpackedObjType.isBones(): Boolean =
        iop.any { it.equals("Bury", ignoreCase = true) } && name.contains("bones", ignoreCase = true)

    private fun ProtectedAccess.shoo(npc: Npc) {
        say("Thbbbbt!")
        npc.say("Whine!")
    }

    private fun ProtectedAccess.pet(npc: Npc) {
        say("Who's a good doggie?")
        npc.say("Woof!")
    }

    private companion object {
        const val NEWSPAPER_PRICE = 50

        /** Transcript:Toby (the Easy pages; other tiers' text for the rewards menu). */
        val TOBY =
            TaskmasterText(
                npcName = "Toby",
                rewardNoun = "Varrock platebody",
                region = DiaryRegion.Varrock,
                whoAmI = "I'm Toby, the taskmaster for the Varrock Achievement Diary.",
                explanation =
                    listOf(
                        "It's a diary that helps you keep track of particular achievements. In Varrock " +
                            "and the surrounding area it can help you discover some quite useful things. " +
                            "Eventually, with enough exploration, the inhabitants will",
                        "reward you.",
                    ),
                rewardsIntro =
                    listOf(
                        "Well, there are four different Varrock armours, which match up with the four " +
                            "levels of difficulty. Each has the same rewards as the previous level and some " +
                            "additional benefits too... which tier of rewards would you like to",
                        "know more about?",
                    ),
                tierRewards =
                    listOf(
                        listOf(
                            "If you complete all of the easy tasks in Varrock, you have a 10% chance of " +
                                "mining two ores at once up to coal and a 10% chance of smelting 2 bars at " +
                                "once up to steel, when using the Edgeville furnace. Zaff will",
                            "stock 15 Battlestaves per day.",
                        ),
                        listOf(
                            "In addition to the easy rewards, you have a 10% chance of mining two ores at " +
                                "once up to mithril and a 10% chance of smelting 2 bars at once up to " +
                                "mithril, when using the Edgeville furnace. Zaff will stock 30",
                            "Battlestaves per day",
                        ),
                        listOf(
                            "In addition to the easy and medium benefits, you have a 10% chance of mining " +
                                "two ores at once up to adamant and a 10% chance of smelting 2 bars at once " +
                                "up to adamant, when using the Edgeville furnace. Zaff",
                            "will stock 60 Battlestaves per day and you can access the bank at the Cooking guild.",
                        ),
                        listOf(
                            "In addition to the previous tiers of rewards, you have a 10% chance of mining " +
                                "two ores at once up to runite and a 10% chance of smelting 2 bars at once up " +
                                "to runite, when using the Edgeville furnace. Zaff will stock",
                            "120 Battlestaves per day and the plate functions as a Prospector top.",
                        ),
                    ),
                howToClaim =
                    "Just complete the tasks in the Varrock area so they're ticked off, then come and " +
                        "speak to me for your rewards.",
                claimSpaceLine = "You need at least two inventory spaces, make some space and come back.",
                easyClaimed =
                    listOf(
                        "This armour is a symbol of your exploration of Varrock. You now have a 10% chance " +
                            "of mining two ores at once up to coal and a 10% chance of smelting 2 bars at " +
                            "once up to steel, when using the Edgeville",
                        "furnace. Zaff will stock 15 Battlestaves per day.",
                    ),
                easyClaimedAfterThanks = null,
            )
    }
}

internal object VarrockNpcs : NpcReferences() {
    val benny = find("qip_soa_newspaperseller")
    val toby = find("toby_varrock_diary")
    val stray_dogs = listOf(find("dog_stray"), find("dog_stray2"))
}

internal object VarrockObjs : ObjReferences() {
    val coins = find("coins")
    val newspaper = find("qip_soa_newspaper2")
    val varrock_armour_1 = find("varrock_armour_easy")
    val varrock_armour_2 = find("varrock_armour_medium")
    val varrock_armour_3 = find("varrock_armour_hard")
    val hard_lamp = find("diary_hard_lamp")
    val varrock_armour_4 = find("varrock_armour_elite")
    val elite_lamp = find("diary_elite_lamp")
    val medium_lamp = find("diary_med_lamp")
    val easy_lamp = find("diary_easy_lamp")
    val meats = listOf(find("raw_beef"), find("cooked_meat"))
    /** Wiki: Shaikahan bones and marinated j' bones are refused. */
    val disgusting =
        listOf(
            find("tbwt_beast_bones"),
            find("tbwt_jogre_bones_marinated_in_karambwanji"),
            find("tbwt_burnt_jogre_bones_marinated_in_karambwanji"),
        )
}
