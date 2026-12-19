package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.obj.plugin.ObjTakenEvent
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.smithingLvl
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.other.pets.PetInsurance
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ardougne Achievement Diary, Easy tier (Ryan 2026-11-29, P2b). The tasks whose content didn't
 * exist yet live here (each from its OSRS Wiki transcript), plus the taskmaster's claim and the
 * login recount; the other Easy tasks are hooked where their content is (EssenceMine, Thieving,
 * AltarPraying, WildernessAccess, GenericShopsScript).
 *
 * - Silk merchant (Transcript:Silk merchant): sells all carried silk at the agreed price; the
 *   120 -> 60 haggle is the task. For 10 minutes after a silk stall theft he only shouts his
 *   Wiki overheads (rsmod-backlog#886).
 * - Tindel Marchant (Transcript:Tindel Marchant): identifies a rusty sword for 100 coins (Wiki
 *   "Rusty sword" outcome table); any result but "nothing" is the task. During One Small Favour
 *   his quest conversation still wins (QuestTalk).
 * - Probita (Transcript:Probita): "Check" / "What pets have I insured?" is the task; then the Pet
 *   Insurance list opens ([PetInsurance]: every pet found is insured; lost ones are reclaimed free).
 * - Combat Training Camp gates (Wiki: needs Biohazard): passing in is the task.
 * - Fishing Trawler: Ryan's rule (team minigames aren't built): boarding is the task; the player
 *   stays on the dock.
 * - Two-pints (Transcript:Two-pints "Easy tasks completed"): Ardougne cloak 1 + antique lamp.
 */
class ArdougneEasyScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val random: GameRandom,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<ObjTakenEvent> { taken(player, obj, at) }
        with(QuestTalk) {
            default(npcTypes, ArdyNpcs.silk_merchant) { silkMerchant(it) }
            default(npcTypes, ArdyNpcs.tindel) { tindel(it) }
            default(npcTypes, ArdyNpcs.probita) { probita(it) }
            default(npcTypes, ArdyNpcs.two_pints) { twoPints(it) }
        }
        onOpNpcU(ArdyNpcs.tindel, ArdyObjs.rusty_sword) { identify(it.npc) }
        onNpcOpLabel(npcTypes, ArdyNpcs.probita, "Check") { checkInsured(it, fromMenu = false) }
        for (gate in ArdyLocs.camp_gates) onLocOpLabel(locTypes, gate, "Open") { campGate(it) }
        onLocOpLabel(locTypes, ArdyLocs.trawler_gangplank, "Cross") { boardTrawler() }
    }

    /* Silk merchant (East Ardougne market) */

    private suspend fun ProtectedAccess.silkMerchant(npc: Npc) {
        if (recentlyStoleSilk()) {
            // Transcript:Silk merchant, "Overhead dialogue when the player has recently stolen
            // silk". No conversation, so no sale. Guards aren't called (stall guard aggro isn't
            // modelled, see Thieving). The 2-tick gap between the lines is Authored (not Wiki).
            npc.say("You're the one who stole something from me!")
            delay(2)
            npc.say("Guards guards!")
            return
        }
        val silk = invTotal(inv, ArdyObjs.silk)
        val noted = invTotal(inv, ArdyObjs.silk_noted)
        if (silk == 0) {
            startDialogue(npc) {
                chatNpc(neutral, "I buy silk. If you ever want to sell any silk, bring it here.")
                if (noted > 0) notedSilk(noted)
            }
            return
        }
        var price = 0
        startDialogue(npc) {
            chatPlayer(neutral, "Hello. I have some fine silk from far away to sell to you.")
            chatNpc(neutral, "Ah I may be interested in that. What sort of price were you looking at per piece of silk?")
            price =
                when (choice4("20 coins.", 20, "80 coins.", 80, "120 coins.", 120, "200 coins.", 200)) {
                    20 -> {
                        chatPlayer(neutral, "20 coins.")
                        chatNpc(neutral, "Ok suits me.")
                        20
                    }
                    80 -> {
                        chatPlayer(neutral, "80 coins.")
                        chatNpc(neutral, "80 coins? That's a bit steep! How about 40 coins?")
                        when (choice3("Ok, 40 sounds good.", 40, "50, and that's my final price.", 50, "No, that is not enough.", 0)) {
                            40 -> {
                                chatPlayer(neutral, "Ok, 40 sounds good.")
                                40
                            }
                            50 -> {
                                chatPlayer(neutral, "50, and that's my final price.")
                                chatNpc(neutral, "Done.")
                                50
                            }
                            else -> {
                                chatPlayer(neutral, "No, that is not enough.")
                                0
                            }
                        }
                    }
                    120 -> {
                        chatPlayer(neutral, "120 coins.")
                        chatNpc(neutral, "You'll never get that much for it. I'll be generous and give you 50 for it.")
                        when (choice3("Ok, I guess 50 will do.", 50, "I'll give it to you for 60.", 60, "No, that is not enough.", 0)) {
                            50 -> {
                                chatPlayer(neutral, "Ok, I guess 50 will do.")
                                50
                            }
                            60 -> {
                                chatPlayer(neutral, "I'll give it to you for 60.")
                                chatNpc(neutral, "You drive a hard bargain, but I guess that will have to do.")
                                60
                            }
                            else -> {
                                chatPlayer(neutral, "No, that is not enough.")
                                0
                            }
                        }
                    }
                    else -> {
                        chatPlayer(neutral, "200 coins.")
                        chatNpc(neutral, "Don't be ridiculous! That is far too much. You insult me with that price.")
                        0
                    }
                }
        }
        if (price == 0) return
        val count = invTotal(inv, ArdyObjs.silk)
        if (count == 0) return
        invDel(inv, ArdyObjs.silk, count)
        invAdd(inv, ArdyObjs.coins, count * price)
        if (price == SILK_TASK_PRICE) diaries.complete(player, DiaryTask.ArdySilk)
    }

    /**
     * Wiki "Silk merchant": "Silk cannot be sold to him by players who recently stole from his
     * stall" (10 minutes of logged-in time; Thieving sets `silk_stall_thief_until` to `playtime` +
     * 1000 ticks on each silk stall theft).
     */
    private fun ProtectedAccess.recentlyStoleSilk(): Boolean =
        player.vars[ArdyVarps.playtime] < player.vars[ArdyVarps.silk_thief_until]

    private suspend fun Dialogue.notedSilk(count: Int) {
        chatPlayer(neutral, "I've got some silk here. Will you buy it?")
        chatNpc(neutral, "Silk? You're not carrying any silk.")
        chatPlayer(neutral, "Yes I am.")
        chatNpc(
            neutral,
            "No, you're carrying $count bits of paper that say they can be exchanged for silk at a " +
                "bank or general store. I'm not buying those. Fetch me some real silk, then we'll trade.",
        )
        chatPlayer(neutral, "Oh, alright.")
    }

    /* Tindel Marchant (Port Khazard) */

    private suspend fun ProtectedAccess.tindel(npc: Npc) {
        var identifyNow = false
        startDialogue(npc) {
            chatNpc(happy, "Hello there! Welcome to my special antiques boutique.")
            while (true) {
                when (
                    choice5(
                        "What do you do here?", 1,
                        "What's involved?", 2,
                        "What do I get from this?", 3,
                        "Ok, I'll give it a go!", 4,
                        "Ok, thanks.", 5,
                    )
                ) {
                    1 -> {
                        chatPlayer(neutral, "What do you do here?")
                        chatNpc(neutral, "I'm a specialist at identifying rare and antique weapons, specifically swords, but I plan to branch out. If you have any old and rusty weapons that you want me to check out, just show them to me")
                        chatNpc(neutral, "I'll see if you have an antique on your hands.")
                        chatNpc(neutral, "I can also repair some antique weapons and armours, just show me the item and I'll let you know if I can repair it and for how much.")
                    }
                    2 -> {
                        chatPlayer(neutral, "What's involved?")
                        chatNpc(neutral, "Well, pay me 100 Gold and I'll see if any rusty swords that you've found are actually worth anything. Some of them might be worth some money! If it's an antique item though, I reserve the right to purchase it")
                        chatNpc(neutral, "immediately for adding to my own personal collection. I'll give you fair price for it.")
                    }
                    3 -> {
                        chatPlayer(neutral, "What do I get from this?")
                        chatNpc(neutral, "If I can reclaim the sword with my own specialist skills, I'll return it to you in peak condition. If it's an antique, I'll just give you what I think it's worth and I generally pay quite well. However, if it's just a piece of junk, I'll")
                        chatNpc(neutral, "simply give you the bad news and get rid of the item for you.")
                    }
                    4 -> {
                        chatPlayer(neutral, "Ok, I'll give it a go!")
                        identifyNow = true
                        return@startDialogue
                    }
                    else -> {
                        chatPlayer(neutral, "Ok, thanks.")
                        return@startDialogue
                    }
                }
            }
        }
        if (identifyNow) identify(npc)
    }

    private suspend fun ProtectedAccess.identify(npc: Npc) {
        if (invTotal(inv, ArdyObjs.rusty_sword) == 0) {
            startDialogue(npc) {
                chatNpc(sad, "Sorry my friend, but you don't seem to have any swords that need to be identified.")
            }
            return
        }
        if (invTotal(inv, ArdyObjs.coins) < TINDEL_FEE) {
            startDialogue(npc) {
                chatNpc(sad, "Sorry my friend, but you don't seem to have enough money to cover my fee!")
            }
            return
        }
        invDel(inv, ArdyObjs.rusty_sword)
        invDel(inv, ArdyObjs.coins, TINDEL_FEE)
        val roll = random.of(SWORD_TABLE_TOTAL)
        var at = 0
        val outcome = SWORD_OUTCOMES.first { at += it.weight; roll < at }
        val antique = random.of(ANTIQUE_COINS)
        startDialogue(npc) {
            doubleobjbox(ArdyObjs.rusty_sword, ArdyObjs.coins, "You hand Tindel 100 coins plus the rusty sword.")
            when (outcome.result) {
                null -> chatNpc(sad, "Sorry my friend, but the item wasn't worth anything. I've disposed of it for you.")
                ArdyObjs.coins -> {
                    chatNpc(happy, "Wow! The item you gave me was a very rare antique...no real use...but hey, it's worth some money!")
                    objbox(ArdyObjs.coins, "Tindel gives you $antique coins.")
                    chatNpc(happy, "That's a fair price for the item! I'll add it to my collection!")
                }
                else -> {
                    chatNpc(happy, "There you go my friend, it turned out to be ${outcome.said}.")
                    objbox(outcome.result, "Tindel gives you ${outcome.said}.")
                }
            }
        }
        when (outcome.result) {
            null -> return
            ArdyObjs.coins -> invAdd(inv, ArdyObjs.coins, antique)
            else -> invAdd(inv, outcome.result)
        }
        diaries.complete(player, DiaryTask.ArdyTindel)
    }

    /* Probita (East Ardougne pet insurance bureau) */

    private suspend fun ProtectedAccess.probita(npc: Npc) {
        var check = false
        startDialogue(npc) {
            chatNpc(happy, "Welcome to the pet insurance bureau. How can I help you?")
            when (choice3("Can you tell me about pets and pet insurance?", 1, "What pets have I insured?", 2, "Maybe another time.", 3)) {
                1 -> {
                    chatPlayer(neutral, "Can you tell me about pets and pet insurance?")
                    chatNpc(neutral, "Certainly! You can find pets while out on your adventures. They're very rare, but you may be lucky enough to find one.")
                    chatNpc(neutral, "You have a chance to find them when defeating bosses, playing minigames, and taking part in skilling activities.")
                    chatNpc(neutral, "If you do find one, they will be automatically insured against loss, for free!")
                    chatPlayer(neutral, "I see, thank you.")
                }
                2 -> check = true
                else -> chatPlayer(neutral, "Maybe another time.")
            }
        }
        if (check) checkInsured(npc, fromMenu = true)
    }

    private suspend fun ProtectedAccess.checkInsured(npc: Npc, fromMenu: Boolean) {
        startDialogue(npc) {
            if (fromMenu) chatPlayer(neutral, "What pets have I insured?")
            chatNpc(happy, "Every pet you've ever found is automatically insured here!")
            chatNpc(happy, "Here, take a look...")
        }
        diaries.complete(player, DiaryTask.ArdyProbita)
        PetInsurance.open(this)
    }

    /* Combat Training Camp (north of West Ardougne) */

    private suspend fun ProtectedAccess.campGate(gate: BoundLocInfo) {
        if (!player.isQuestComplete(BIOHAZARD)) {
            mes("The camp is only open to those who have helped King Lathas.") // Authored (not Wiki).
            return
        }
        passThroughWall(gate)
        diaries.complete(player, DiaryTask.ArdyTrainingCamp)
    }

    /* Fishing Trawler (Port Khazard) */

    private fun ProtectedAccess.boardTrawler() {
        // Ryan 2026-11-29: the trawler minigame isn't built; boarding counts as going out.
        mes("You step aboard the trawler. It isn't heading out today, so you step back onto the dock.") // Authored (not Wiki).
        diaries.complete(player, DiaryTask.ArdyTrawler)
    }

    /* Two-pints (Flying Horse Inn, East Ardougne): the taskmaster */

    private suspend fun ProtectedAccess.twoPints(npc: Npc) {
        val easyDone = diaries.tierComplete(player, DiaryRegion.Ardougne, DiaryTier.Easy)
        val claimed = diaries.claimed(player, DiaryRegion.Ardougne, DiaryTier.Easy)
        if (easyDone && !claimed) {
            if (inv.freeSpace() < 2) {
                mes("You need two free inventory spaces to claim your reward.") // Authored (not Wiki).
                return
            }
            startDialogue(npc) {
                chatPlayer(happy, "I've completed all of the easy tasks in my Ardougne achievement diary!")
                chatNpc(happy, "I can see that, well done! You'll be wanting your reward then!")
                chatPlayer(happy, "Yes please!")
            }
            invAdd(inv, ArdyObjs.cloak_1)
            invAdd(inv, ArdyObjs.easy_lamp)
            diaries.setClaimed(player, DiaryRegion.Ardougne, DiaryTier.Easy)
            startDialogue(npc) {
                chatNpc(happy, "This cloak is a symbol of your exploration of Ardougne. The Citizen in West Ardougne will buy cats for 200 death runes each, some drops in the Tower of Life will be noted and the cape can teleport you to the")
                chatNpc(happy, "Monastery south of Ardougne too.")
                chatPlayer(happy, "Wow, thanks!")
                chatNpc(happy, "If you ever lose your cloak, come back to me to reclaim it.")
            }
            return
        }
        // Transcript:Two-pints, "Medium tasks completed" (needs Easy claimed first here).
        val mediumDone = diaries.tierComplete(player, DiaryRegion.Ardougne, DiaryTier.Medium)
        if (claimed && mediumDone && !diaries.claimed(player, DiaryRegion.Ardougne, DiaryTier.Medium)) {
            if (inv.freeSpace() < 2) {
                mes("You need two free inventory spaces to claim your reward.") // Authored (not Wiki).
                return
            }
            startDialogue(npc) {
                chatPlayer(happy, "I've completed all of the medium tasks in my Ardougne achievement diary!")
                chatNpc(happy, "I can see that, well done! You'll be wanting your reward then!")
                chatPlayer(happy, "Yes please!")
            }
            invAdd(inv, ArdyObjs.cloak_2)
            invAdd(inv, ArdyObjs.medium_lamp)
            diaries.setClaimed(player, DiaryRegion.Ardougne, DiaryTier.Medium)
            startDialogue(npc) {
                chatNpc(happy, "I've upgraded your Ardougne cloak for you. Wizard Cromperty will give you 100 noted pure essence each day, even more drops will be noted in the Tower of Life, you've got a 10% better chance at pickpocketing in")
                chatNpc(happy, "Ardougne, you can toggle the ring of life to teleport to Ardougne, you get three teleports each day to the Ardougne farming patch and you can hold up to 56 coin pouches whilst pickpocketing.")
                chatPlayer(happy, "Wow, thanks!")
            }
            return
        }
        // Transcript:Two-pints, "Hard tasks completed" and "Elite tasks completed" (each needs the
        // tier below claimed first here; the Wiki's previous-tiers line is {{tmissing}}).
        if (claimTier(npc, DiaryTier.Medium, DiaryTier.Hard)) return
        if (claimTier(npc, DiaryTier.Hard, DiaryTier.Elite)) return
        val lostCloak = claimed && invTotal(inv, ArdyObjs.cloak_1) == 0 && invTotal(bank, ArdyObjs.cloak_1) == 0 &&
            invTotal(worn, ArdyObjs.cloak_1) == 0
        startDialogue(npc) {
            chatNpc(neutral, "'elo... *hic*")
            val options =
                if (lostCloak) choice3("Can I have another cloak?", 1, "Who are you?", 2, "Bye!", 3)
                else choice2("Who are you?", 2, "Bye!", 3)
            when (options) {
                1 -> {
                    chatPlayer(neutral, "Can I have another cloak?")
                    if (inv.isFull()) return@startDialogue
                    access.invAdd(access.inv, ArdyObjs.cloak_1)
                    mesbox("Two pints gives you another cloak.")
                }
                2 -> {
                    chatPlayer(neutral, "Who are you?")
                    chatNpc(neutral, "They call me Two pints... I'm the taskmaster for the Ardougne Achievement Diary.")
                    chatNpc(neutral, "You can see the list of tasks on the side-panel.")
                }
                else -> {
                    chatPlayer(neutral, "Bye!")
                    chatNpc(neutral, "See you later!")
                }
            }
        }
    }

    private suspend fun ProtectedAccess.claimTier(npc: Npc, below: DiaryTier, tier: DiaryTier): Boolean {
        val region = DiaryRegion.Ardougne
        if (!diaries.claimed(player, region, below) || diaries.claimed(player, region, tier)) return false
        if (!diaries.tierComplete(player, region, tier)) return false
        val elite = tier == DiaryTier.Elite
        if (elite && player.smithingLvl < ELITE_SMITHING) {
            startDialogue(npc) {
                chatPlayer(happy, "I've completed all of the elite tasks in my Ardougne achievement diary!")
                chatNpc(neutral, "What, with your stats? I don't believe you. You'd need a Smithing level of 91. Ask me again when you've got your Smithing level up.")
            }
            return true
        }
        if (inv.freeSpace() < 2) {
            mes("You need two free inventory spaces to claim your reward.") // Authored (not Wiki).
            return true
        }
        startDialogue(npc) {
            if (elite) {
                chatPlayer(happy, "I've completed all of the elite tasks in my Ardougne achievement diary!")
                chatNpc(happy, "I can see that, well done! You've completed all of the tasks in Ardougne! Here's your reward!")
            } else {
                chatPlayer(happy, "I've completed all of the hard tasks in my Ardougne achievement diary!")
                chatNpc(happy, "I can see that, well done! You'll be wanting your reward then!")
                chatPlayer(happy, "Yes please!")
            }
        }
        invAdd(inv, if (elite) ArdyObjs.cloak_4 else ArdyObjs.cloak_3)
        invAdd(inv, if (elite) ArdyObjs.elite_lamp else ArdyObjs.hard_lamp)
        diaries.setClaimed(player, region, tier)
        startDialogue(npc) {
            if (elite) {
                chatNpc(happy, "I've upgraded your Ardougne cloak for you. Wizard Cromperty will give you 250 pure essence every day, you will catch 50% more fish from the Fishing Trawler and receive 25% more marks of grace on the")
                chatNpc(happy, "Ardougne agility course. Your cape will have unlimited teleports to the Ardougne farming patch, Bert will automatically deliver your daily sand and you can hold up to 140 coin pouches whilst pickpocketing.")
            } else {
                chatNpc(happy, "I've upgraded your Ardougne cloak for you. Wizard Cromperty will give you 150 pure essence each day, you can toggle the Watchtower teleport to the centre of Yanille, claim further drops as notes in the Tower of")
                chatNpc(happy, "Life, teleports to the farming patch increased to five per day, have a 10% better chance at pickpocketing everywhere and you can hold up to 84 coin pouches whilst pickpocketing.")
            }
            chatPlayer(happy, "Wow, thanks!")
        }
        return true
    }

    private class SwordOutcome(val weight: Int, val result: ObjType?, val said: String = "")

    /**
     * Ardougne Medium: "Collect some Nightshade from the Skavid Caves." (the caves' map square
     * 39_147, where the nightshade spawns).
     */
    private fun taken(player: Player, obj: Int, at: CoordGrid) {
        if (obj == ArdyMediumObjs.nightshade.id && at.x in 2496..2559 && at.z in 9408..9471) {
            diaries.complete(player, DiaryTask.ArdyCaveNightshade)
        }
    }

    private companion object {
        const val ELITE_SMITHING = 91
        const val SILK_TASK_PRICE = 60
        const val TINDEL_FEE = 100
        const val SWORD_TABLE_TOTAL = 100
        val ANTIQUE_COINS = 1_500..1_999

        /** Wiki "Rusty sword" (Tindel Marchant): /100 each; antique 1,500-1,999 coins. */
        val SWORD_OUTCOMES by lazy {
            listOf(
                SwordOutcome(20, ArdyObjs.iron_sword, "an iron shortsword"),
                SwordOutcome(37, ArdyObjs.iron_longsword, "an iron long sword"),
                SwordOutcome(17, ArdyObjs.bronze_sword, "a bronze shortsword"),
                SwordOutcome(7, ArdyObjs.bronze_longsword, "a bronze long sword"),
                SwordOutcome(6, ArdyObjs.steel_sword, "a steel shortsword"),
                SwordOutcome(4, ArdyObjs.steel_longsword, "a steel long sword"),
                SwordOutcome(1, ArdyObjs.mithril_sword, "a mithril shortsword"),
                SwordOutcome(1, ArdyObjs.mithril_longsword, "a mithril long sword"),
                SwordOutcome(3, ArdyObjs.black_sword, "a black shortsword"),
                SwordOutcome(2, ArdyObjs.black_longsword, "a black longsword"),
                SwordOutcome(1, ArdyObjs.coins),
                SwordOutcome(1, null),
            )
        }
    }
}

internal object ArdyNpcs : NpcReferences() {
    val silk_merchant = find("silk_merchant")
    val tindel = find("tindel_marchant")
    val probita = find("pet_insurance_broker")
    val two_pints = find("ardy_twopints_diary")
}

internal object ArdyObjs : ObjReferences() {
    val silk = find("silk")
    val silk_noted = find("cert_silk")
    val coins = find("coins")
    val rusty_sword = find("digsitesword")
    val bronze_sword = find("bronze_sword")
    val bronze_longsword = find("bronze_longsword")
    val iron_sword = find("iron_sword")
    val iron_longsword = find("iron_longsword")
    val steel_sword = find("steel_sword")
    val steel_longsword = find("steel_longsword")
    val mithril_sword = find("mithril_sword")
    val mithril_longsword = find("mithril_longsword")
    val black_sword = find("black_sword")
    val black_longsword = find("black_longsword")
    val cloak_1 = find("ardy_cape_easy")
    val cloak_2 = find("ardy_cape_medium")
    val medium_lamp = find("diary_med_lamp")
    val cloak_3 = find("ardy_cape_hard")
    val cloak_4 = find("ardy_cape_elite")
    val hard_lamp = find("diary_hard_lamp")
    val elite_lamp = find("diary_elite_lamp")
    val easy_lamp = find("diary_easy_lamp")
}

internal object ArdyVarps : VarpReferences() {
    val playtime = find("playtime")

    /** Server varp (65842, built in Thieving): `playtime` until which the silk merchant refuses. */
    val silk_thief_until = find("silk_stall_thief_until")
}

internal object ArdyLocs : LocReferences() {
    val camp_gates = listOf(find("lathastraining_gatel"), find("lathastraining_gater"))
    val trawler_gangplank = find("trawler_gangplank")
}

internal object ArdyMediumObjs : ObjReferences() {
    val nightshade = find("nightshade")
}
