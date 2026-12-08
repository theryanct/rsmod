package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.basePrayerLvl
import org.rsmod.api.player.stat.constructionLvl
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onEvent
import org.rsmod.api.shops.ShopBoughtEvent
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.script.onOpWorn2
import org.rsmod.api.script.onOpWorn3
import org.rsmod.api.script.onOpWorn4
import org.rsmod.api.script.onOpWorn5
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.dragonslayer.DragonSlayer
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.lostcity.LostCity
import org.rsmod.content.quests.losttribe.LostTribe
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Falador Achievement Diary, Easy tier (Ryan 2026-11-30, P2b): the tasks whose content didn't exist
 * yet, each from its OSRS Wiki transcript, plus Sir Rebral's claim and Falador shield 1. The other
 * hooked tasks are where their content is (Agility's crumbling wall, the Sarah's shop open,
 * WaterSources' pump, Runecraft's mind tiara, Lost City's Entrana boat, Motherlode's strut,
 * Smithing's blurite limbs on Doric's anvil only (Wiki; Thurgo's anvil doesn't count).
 *
 * - Duck kill: NpcKilledEvent (the hero of a drop-rolling death) in Falador Park.
 * - Sir Renitee (Transcript:Sir Renitee): the family crest needs Construction 16 (boostable); the
 *   task is finishing the crest conversation (Wiki: "You must finish the dialogue"). Simplified:
 *   no crest varp in the cache dumps, so the crest is one of the Wiki's 16, fixed per player name,
 *   and can't be changed yet; paintings aren't sold yet.
 * - Security Guard (Transcript:Security Guard, Port Sarim jail): the security book is the task.
 * - Hairdresser (Transcript:Hairdresser): "I'd like a haircut/shave please." or the Haircut /
 *   Shave ops, bare-headed, is the task. Simplified: the hairstyle brochure (the cache's
 *   `makeover` interface) needs its cs2 / style data and saved appearance, which we don't have,
 *   so the look doesn't change.
 * - Sir Rebral (Transcript:Sir Rebral): Falador shield 1 + antique lamp, reclaim, standard menu.
 * - Falador shield 1 (Wiki): "Recharge-prayer" restores 25% of prayer once a day (the cache's
 *   `falador_shield_recharge`, reset with the other diary dailies, [diaryDailyReset]); "Check".
 */
class FaladorEasyScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val logger = InlineLogger()
    private val rebral by lazy {
        DiaryTaskmaster(
            diaries,
            SIR_REBRAL,
            FaladorObjs.falador_shield_1,
            FaladorObjs.easy_lamp,
            higherTiers = listOf(mediumClaim, hardClaim, eliteClaim),
        )
    }

    /**
     * Transcript:Sir Rebral, "Medium tasks completed". The {{tmissing}} reply follows the
     * transcript's elite-tier line ("You need to complete all of the easy ... tasks too").
     */
    private val mediumClaim by lazy {
        TierClaim(
            tier = DiaryTier.Medium,
            reward = FaladorObjs.falador_shield_2,
            lamp = FaladorObjs.medium_lamp,
            claimAsk = "I've completed all of the medium tasks in my Falador achievement diary!",
            previousIncomplete =
                "You need to complete all of the easy tasks too before I can reward you for the medium task set.",
            claimed =
                listOf(
                        "I've upgraded your Falador shield for you. It can restore half of your prayer points once per day and provides a 10% experience boost at Falador farm. You've got an increased chance of finding a clue scroll",
                        "from a Guard and can access a shortcut within the Motherlode Mine.",
                ),
        )
    }

    /** Transcript:Sir Rebral, "Hard tasks completed" ({{tmissing}} as the medium claim). */
    private val hardClaim by lazy {
        TierClaim(
            tier = DiaryTier.Hard,
            reward = FaladorObjs.falador_shield_3,
            lamp = FaladorObjs.hard_lamp,
            claimAsk = "I've completed all of the hard tasks in my Falador achievement diary!",
            previousIncomplete =
                "You need to complete all of the easy and medium tasks too before I can reward you for the hard task set.",
            claimed =
                listOf(
                    "I've upgraded your Falador shield for you. It will restore all of your prayer points once per day, you can now access a bank deposit box at the crafting guild and a shortcut to the Heroes' Guild fountain. The Giant",
                    "mole should now be easier to locate and it will drop noted skins and claws.",
                ),
        )
    }

    /** Transcript:Sir Rebral, "Elite tasks completed" ({{tmissing}} as the medium claim). */
    private val eliteClaim by lazy {
        TierClaim(
            tier = DiaryTier.Elite,
            reward = FaladorObjs.falador_shield_4,
            lamp = FaladorObjs.elite_lamp,
            claimAsk = "I've completed all of the elite tasks in my Falador achievement diary!",
            previousIncomplete =
                "You need to complete all of the easy, medium and hard tasks too before I can reward you for the elite task set.",
            claimed =
                listOf(
                    "I've upgraded your Falador shield for you. The tree patch in Falador park will now never become diseased and the shield will restore all of your prayer points twice per day in addition to an increased chance at",
                    "higher level ores from cleaning Pay-dirt.",
                ),
        )
    }

    override fun ScriptContext.startup() {
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        // Elite: a White 2h sword from Sir Vyvin (his White Knight Armoury is its only shop).
        onEvent<ShopBoughtEvent> { if (obj.id == FaladorObjs.white_2h_sword.id) diaries.complete(player, DiaryTask.FaladorWhite2h) }
        with(QuestTalk) {
            default(npcTypes, FaladorNpcs.sir_renitee) { sirRenitee(it) }
            default(npcTypes, FaladorNpcs.security_guard) { securityGuard(it) }
            default(npcTypes, FaladorNpcs.hairdresser) { hairdresser(it) }
            default(npcTypes, FaladorNpcs.sir_rebral) { with(rebral) { talk(it) } }
        }
        onOpNpc4(FaladorNpcs.hairdresser) { makeover(it.npc, haircut = true, fromMenu = false) }
        onOpNpc5(FaladorNpcs.hairdresser) { makeover(it.npc, haircut = false, fromMenu = false) }
        bindShield("Recharge-prayer", worn = "Recharge Prayer") { rechargePrayer() }
        bindShield("Check", worn = "Check") { checkShield() }
    }

    private fun killed(npc: Npc, hero: Player) {
        val c = npc.coords
        // Falador Easy: "Kill a duck in Falador Park." (authored bounds: the park and its ponds,
        // ducks spawn 2977-2992 x 3356-3384).
        if (FaladorNpcs.ducks.any { it.id == npc.id } && c.level == 0 && c.x in 2975..3026 && c.z in 3353..3393) {
            diaries.complete(hero, DiaryTask.FaladorDuck)
        }
        // Falador Medium: "Kill a Mogre at Mudskipper Point." (authored bounds: the point,
        // 2975-3015 x 3095-3135).
        if (npc.id == FaladorNpcs.mogre.id && c.x in 2975..3015 && c.z in 3095..3135) {
            diaries.complete(hero, DiaryTask.FaladorMogre)
        }
        // Falador Hard: "Kill the Giant Mole beneath Falador Park."
        if (npc.id == FaladorNpcs.giant_mole.id) diaries.complete(hero, DiaryTask.FaladorGiantMole)
        // Falador Hard: "Kill a Skeletal Wyvern in the Asgarnia Ice Dungeon." (authored bounds:
        // the wyvern cave, spawns 3025-3078 x 9539-9586).
        if (FaladorNpcs.wyverns.any { it.id == npc.id } && c.level == 0 && c.x in 3010..3090 && c.z in 9525..9600) {
            diaries.complete(hero, DiaryTask.FaladorSkeletalWyvern)
        }
        // Falador Hard: "Kill the Blue Dragon under the Heroes' Guild." (authored bounds: the guild
        // basement, its dragon spawns at 2908,9905; Taverley Dungeon's are south of 9830).
        if (npc.id == FaladorNpcs.blue_dragon.id && c.level == 0 && c.x in 2880..2945 && c.z in 9870..9925) {
            diaries.complete(hero, DiaryTask.FaladorBlueDragon)
        }
    }

    /* Sir Renitee (White Knights' Castle, 1st floor) */

    private suspend fun ProtectedAccess.sirRenitee(npc: Npc) {
        var crestHeard = false
        startDialogue(npc) {
            val one = if (player.appearance.bodyType == constants.bodytype_a) "man" else "woman"
            chatNpc(quiz, "Hmm? What's that, young $one? What can I do for you?")
            val help =
                choice2(
                    "I don't know, what can you do for me?", true,
                    "Nothing, thanks", false,
                    title = "Select an Option",
                )
            if (!help) {
                chatPlayer(neutral, "Nothing thanks.")
                chatNpc(neutral, "Mmm, well, see you some other time maybe.")
                return@startDialogue
            }
            chatPlayer(quiz, "I don't know, what can you do for me?")
            chatNpc(
                neutral,
                "Hmm, well, mmm, do you have a family crest? I keep track of every Gielinor family, " +
                    "you know, so I might be able to find yours.",
            )
            chatNpc(
                neutral,
                "I'm also something of an, mmm, a painter. If you've met any important persons or " +
                    "visited any nice places I could paint them for you.",
            )
            val crest = choice2("Can you see if I have a family crest?", true, "Can I buy a painting?", false)
            if (crest) {
                crestHeard = familyCrest()
            } else {
                painting()
            }
        }
        // Wiki: "You must finish the dialogue": a conversation closed early never gets here.
        if (crestHeard) diaries.complete(player, DiaryTask.FaladorCrest)
    }

    /** True once Sir Renitee has said the player's crest. */
    private suspend fun Dialogue.familyCrest(): Boolean {
        val name = player.displayName
        chatPlayer(quiz, "Can you see if I have a family crest?")
        chatNpc(neutral, "What is your name?")
        chatPlayer(neutral, "$name.")
        chatNpc(neutral, "Mmm, $name, let me see...")
        if (player.constructionLvl < CREST_CONSTRUCTION) {
            val one = if (player.appearance.bodyType == constants.bodytype_a) "man" else "woman"
            chatNpc(
                neutral,
                "First things first, young $one! There is not much point in having a family crest if " +
                    "you cannot display it. You should train construction until you can build a wall " +
                    "decoration in your dining room.",
            )
            return false
        }
        chatNpc(neutral, "According to my records, your crest is ${crestOf(player)}.")
        val change =
            choice2(
                "I don't like that crest. Can I have a different one?", true,
                "Thanks!", false,
                title = "Select an Option",
            )
        if (change) {
            chatNpc(neutral, "Mmm, very well. Changing your crest will cost 5,000 coins.")
            if (access.invTotal(access.inv, FaladorObjs.coins) < CREST_CHANGE_COINS) {
                chatPlayer(neutral, "I'll have to go get some.")
            } else {
                chatNpc(neutral, "There are sixteen different symbols; which one would you like?")
                val picked = access.menu("Select an Option", hotkeys = false, choices = CREST_OPTIONS)
                changeCrest(picked)
            }
            return true
        }
        chatPlayer(happy, "Thanks!")
        val boy = if (player.appearance.bodyType == constants.bodytype_a) "boy" else "girl"
        chatNpc(happy, "You're welcome, my $boy.")
        return true
    }

    /**
     * Transcript:Sir Renitee, the sixteen symbols: their gates (quests, 70 Prayer, a toy horsey, a
     * skull) and the 5,000 coins (500,000 for the money-bag). Falador Hard: "Change your family
     * crest to the Saradomin symbol."
     */
    private suspend fun Dialogue.changeCrest(index: Int) {
        val crest = CRESTS.getOrNull(index) ?: return
        val divine = "You do not seem to be very devoted to any god. I will not let you have a divine symbol unless you have level 70 prayer."
        val (allowed, line) =
            when (crest) {
                "Arrav" ->
                    if (player.isQuestComplete(ShieldOfArrav.SHIELD_OF_ARRAV)) {
                        true to "Ah yes, the shield that you helped to retrieve. You have certainly earned the right to wear its symbol."
                    } else {
                        false to "But that legendary shield is still lost! I don't think it would be proper for you to wear its symbol."
                    }
                "Asgarnia" -> true to "Ah, splendid, splendid. There is no better symbol than that of our fair land!"
                "Dorgeshuun" ->
                    if (player.isQuestComplete(LostTribe.LOST_TRIBE)) {
                        true to "Ah yes, our new neighbours under Lumbridge. I hear you were the one who made contact with them, jolly good."
                    } else {
                        false to "Hmm, have you ever even met the Dorgeshuun? I don't think you should wear their symbol until you have made contact with that lost tribe."
                    }
                "Dragon" ->
                    if (player.isQuestComplete(DragonSlayer.DRAGON_SLAYER)) {
                        true to "I see you are a mighty dragon-slayer! You have certainly earned the right to wear a dragon symbol."
                    } else {
                        false to "When the dragon on Crandor Isle remains undefeated? I think you should prove yourself a dragon-slayer before you can wear a dragon symbol!"
                    }
                "Fairy" ->
                    if (player.isQuestComplete(LostCity.LOST_CITY)) {
                        true to "Hmm, mmm, yes, everyone likes pretty fairies."
                    } else {
                        false to "A fairy? Fairies are rumoured to exist in a lost city somewhere. I don't think I should let you use them as a symbol until you have met them in person."
                    }
                "Guthix" -> if (player.basePrayerLvl >= CREST_PRAYER) true to "Guthix, god of balance! I'm a Saradominist myself, you know, but we all find meaning in our way, what?" else false to divine
                "HAM" -> true to "Hmm, I'm not sure I like that HAM group, their beliefs are a little extreme for me. But if that's what you want."
                "Horse" ->
                    if (FaladorObjs.horseys.any { access.invTotal(access.inv, it) > 0 }) {
                        true to "Ah, I see you've brought a toy horse for me to see. An interesting beast. Certainly you can use that as your crest if you like, although it seems a bit strange to me."
                    } else {
                        false to "A horse? I know people talk about them, but I'm not at all sure they ever existed. I don't think I could let you use one as your symbol unless you can fetch me some kind of model of one."
                    }
                "Jogre" -> true to "A Jungle Ogre, eh? Odd beast, very odd."
                "Kandarin" -> true to "Our neighbours in the west? Very good, very good."
                "Misthalin" -> true to "Ah, the fair land of Lumbridge and Varrock."
                "Money" -> return moneyCrest()
                "Saradomin" -> if (player.basePrayerLvl >= CREST_PRAYER) true to "Ah, the great god Saradomin! May he smile on your house as you adorn it with his symbol!" else false to divine
                "Skull" ->
                    if (player.skullIcon != null) {
                        true to "Of... of course you can have a skull symbol, ${if (player.appearance.bodyType == constants.bodytype_a) "sir" else "madam"}!"
                    } else {
                        false to "A symbol of death? You do not seem like a killer to me; perhaps some other symbol would suit you better."
                    }
                "Varrock" -> true to "Ah, Varrock, a fine city!"
                else -> if (player.basePrayerLvl >= CREST_PRAYER) true to "The god of Chaos? It is a terrible thing to worship that evil being. But if that is what you wish..." else false to divine
            }
        chatNpc(neutral, line)
        if (allowed) setCrest(crest, CREST_CHANGE_COINS)
    }

    private suspend fun Dialogue.moneyCrest() {
        val ask = "You wish to represent yourself by a moneybag? I think to make that meaningful I should increase the price to 500,000 coins. Do you agree?"
        chatNpc(neutral, ask)
        if (!choice2("All right", true, "No way", false, title = "Select an Option")) {
            chatPlayer(angry, "No way!")
            chatNpc(neutral, "Well we can't have just any pauper using a money-bag as a symbol, can we? You'll have to choose a different symbol.")
            return
        }
        chatPlayer(neutral, "All right.")
        if (access.invTotal(access.inv, FaladorObjs.coins) < MONEY_CREST_COINS) {
            chatPlayer(neutral, "But I'll have to go and fetch the money.")
            return
        }
        chatNpc(happy, "Thank you very much! You may now use a money-bag as your symbol.")
        setCrest("Money", MONEY_CREST_COINS)
    }

    private fun Dialogue.setCrest(crest: String, coins: Int) {
        access.invDel(access.inv, FaladorObjs.coins, coins)
        VarPlayerIntMapSetter.set(player, FaladorVarps.family_crest, CRESTS.indexOf(crest) + 1)
        if (crest == "Saradomin") diaries.complete(player, DiaryTask.FaladorSaradominCrest)
    }

    private suspend fun Dialogue.painting() {
        chatPlayer(quiz, "Can I buy a painting?")
        chatNpc(neutral, "Would you like a portrait or an, mmm, a landscape? Or a map, maybe?")
        when (choice3("A portrait", 1, "A landscape", 2, "A map", 3, title = "Select an Option")) {
            1 -> {
                chatPlayer(neutral, "A portrait please.")
                chatNpc(
                    neutral,
                    "Mmm, well, there are a few portraits I can paint. I can only let you have one if " +
                        "you've got some connection with that person though. Who would you like?",
                )
            }
            2 -> {
                chatPlayer(neutral, "A landscape please.")
                chatNpc(neutral, "Mmm, well, I can paint a few places. Where have you had your adventures?")
            }
            else -> {
                chatPlayer(neutral, "A map please.")
                chatNpc(
                    neutral,
                    "Mmm, yes, ah, I have painted maps of the known world on several different sizes of " +
                        "parchment.  Which size would you like?",
                )
            }
        }
        // Simplified: the Quest Hall paintings (poh_portrait_*, poh_landscape_*, poh_map_*) aren't sold yet.
        mesbox("Sir Renitee has no paintings for sale yet.") // Authored (not Wiki).
    }

    /** Authored: the Wiki's crest is random on the first ask; with no crest varp, a stable pick. */
    private fun crestOf(player: Player): String =
        CRESTS.getOrNull(player.vars[FaladorVarps.family_crest] - 1)
            ?: CRESTS[Math.floorMod(player.username.lowercase().hashCode(), CRESTS.size)]

    /* Security Guard (Port Sarim jail, upstairs) */

    private suspend fun ProtectedAccess.securityGuard(npc: Npc) {
        startDialogue(npc) {
            chatNpc(neutral, "What brings you here?")
            while (true) {
                val hasBook = access.invTotal(access.inv, FaladorObjs.security_book) > 0
                val pick =
                    if (hasBook) {
                        choice2("Who are you?", 1, "I'll be off now.", 3, title = "Select an Option")
                    } else {
                        choice3(
                            "Who are you?", 1,
                            "If you're a security guard, let's talk about security.", 2,
                            "I'll be off now.", 3,
                            title = "Select an Option",
                        )
                    }
                when (pick) {
                    1 -> guardWho()
                    2 -> if (!securityBook()) return@startDialogue
                    else -> {
                        chatPlayer(neutral, "I'll be off now.")
                        chatNpc(happy, "Stay safe!")
                        return@startDialogue
                    }
                }
            }
        }
    }

    private suspend fun Dialogue.guardWho() {
        chatPlayer(quiz, "Who are you?")
        chatNpc(
            neutral,
            "I'm a security guard. Long ago I used to wander the world, teaching people how to protect " +
                "themselves from security threats, and giving out books of advice.",
        )
        chatNpc(
            neutral,
            "I've retired now. They tell me there's some flashy poser in a vampyre outfit doing my old " +
                "job now, and even giving out prizes to people he thinks are worthy!",
        )
        chatNpc(
            neutral,
            "In my day, people didn't need prizes for taking security seriously! Honestly, I don't know " +
                "what's the matter with young people these days...",
        )
        chatNpc(
            neutral,
            "... but if fear of XP waste is what people need to make them protect themselves properly, I " +
                "suppose that's how it'll have to be.",
        )
    }

    /** The account check and the book; false when the book didn't fit (the chat ends). */
    private suspend fun Dialogue.securityBook(): Boolean {
        chatNpc(happy, "It's nice to meet someone who takes this stuff seriously! Alright, I'll have a look over your account...")
        // This server has no Jagex Accounts and no Bank PINs: the transcript's "not" branches.
        chatNpc(
            neutral,
            "Firstly, make sure you've upgraded to a Jagex Account to get the latest protection. Visit " +
                "the RuneScape website and log in to update your Account settings.",
        )
        chatNpc(
            neutral,
            "Jagex Accounts protect you via two-factor authentication - anyone trying to steal your " +
                "Jagex Account would need get past that second check too, rather than just learning " +
                "your password.",
        )
        chatNpc(neutral, "For additional protection, you can use a mobile authenticator and backup codes too.")
        chatNpc(
            neutral,
            "Make sure you keep your email account properly secure too, though - good email providers " +
                "will offer two- factor authentication options.",
        )
        chatNpc(
            neutral,
            "Aside from that, I see you don't have a Bank PIN. Next time you visit a bank, talk to a " +
                "banker and ask to check your PIN settings.",
        )
        if (access.inv.isFull()) {
            mesbox("You don't have enough inventory space.") // Authored (not Wiki).
            return false
        }
        access.invAdd(access.inv, FaladorObjs.security_book)
        diaries.complete(player, DiaryTask.FaladorSecurityBook)
        chatNpc(happy, "Here's a security book for you.")
        return true
    }

    /* Hairdresser (Falador) */

    private suspend fun ProtectedAccess.hairdresser(npc: Npc) {
        var pick = 0
        startDialogue(npc) {
            chatNpc(
                happy,
                "Good afternoon. In need of a haircut are we? Currently we're offering this service for free!",
            )
            pick =
                choice3(
                    "I'd like a haircut please.", 1,
                    "I'd like a shave please.", 2,
                    "No thank you.", 3,
                    title = "Select an Option",
                )
            if (pick == 3) {
                chatPlayer(neutral, "No thank you.")
                chatNpc(neutral, "Very well. Come back if you change your mind.")
            }
        }
        if (pick == 1 || pick == 2) makeover(npc, haircut = pick == 1, fromMenu = true)
    }

    private suspend fun ProtectedAccess.makeover(npc: Npc, haircut: Boolean, fromMenu: Boolean) {
        val hat = player.worn[Wearpos.Hat.slot] != null
        if (fromMenu || hat) {
            startDialogue(npc) {
                if (fromMenu) {
                    if (haircut) {
                        chatPlayer(happy, "I'd like a haircut please.")
                        chatNpc(
                            happy,
                            "Please select the hairstyle you would like from this brochure. I'll even throw " +
                                "in a free recolour.",
                        )
                    } else {
                        chatPlayer(happy, "I'd like a shave please.")
                        chatNpc(
                            happy,
                            "Please select the facial hair you would like from this brochure. I'll even " +
                                "throw in a free recolour.",
                        )
                    }
                }
                if (hat) objbox(FaladorObjs.bronze_med_helm, "You should take off your hat if you want to get a haircut!")
            }
        }
        if (hat) return
        // Simplified: the brochure (`makeover` interface) isn't built; the cut counts as made.
        mes("The hairdresser's brochure isn't available yet, but the hairdresser tidies you up anyway.") // Authored (not Wiki).
        diaries.complete(player, DiaryTask.FaladorHaircut)
    }

    /* Falador shield 1 */

    private fun ScriptContext.bindShield(label: String, worn: String, action: suspend ProtectedAccess.() -> Unit) {
        val shield = FaladorObjs.falador_shield_1
        if (!onOpHeldLabel(objTypes, shield, label, action)) {
            logger.warn { "Falador shield 1: no free \"$label\" op." }
        }
        val unpacked = objTypes[shield]
        val slot = WEAR_OPS.indexOfFirst { unpacked.paramOrNull(it).equals(worn, ignoreCase = true) }
        when (slot + 2) {
            2 -> onOpWorn2(shield) { action() }
            3 -> onOpWorn3(shield) { action() }
            4 -> onOpWorn4(shield) { action() }
            5 -> onOpWorn5(shield) { action() }
            else -> logger.warn { "Falador shield 1: no worn \"$worn\" op." }
        }
    }

    // Authored message texts (the Wiki gives the effect, not the wording).
    private fun ProtectedAccess.rechargePrayer() {
        diaryDailyReset()
        if (vars[DailyVarBits.falador_shield_used] >= SHIELD_USES_PER_DAY) {
            mes("You have already recharged your prayer with your shield today.") // Authored (not Wiki).
            return
        }
        if (player.prayerLvl >= player.basePrayerLvl) {
            mes("Your prayer is already full.") // Authored (not Wiki).
            return
        }
        vars[DailyVarBits.falador_shield_used] = vars[DailyVarBits.falador_shield_used] + 1
        statHeal(stats.prayer, constant = 0, percent = SHIELD_RESTORE_PERCENT)
        mes("Your shield recharges some of your prayer points.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.checkShield() {
        diaryDailyReset()
        val left = SHIELD_USES_PER_DAY - vars[DailyVarBits.falador_shield_used]
        val noun = if (left == 1) "recharge" else "recharges"
        mes("Your shield has $left prayer $noun left today.") // Authored (not Wiki).
    }

    private companion object {
        const val CREST_CONSTRUCTION = 16
        const val CREST_CHANGE_COINS = 5_000
        /** Wiki "Falador shield 1": 25% prayer restore once daily. */
        const val SHIELD_USES_PER_DAY = 1
        const val SHIELD_RESTORE_PERCENT = 25
        val WEAR_OPS = listOf(params.wear_op1, params.wear_op2, params.wear_op3, params.wear_op4)

        /** Wiki "Heraldic crest": the sixteen crest names. */
        /** Sir Renitee's options, in [CRESTS] order (Transcript:Sir Renitee). */
        val CREST_OPTIONS =
            listOf(
                "Shield of Arrav", "Asgarnia", "Dorgeshuun symbol", "Dragon", "Fairy", "Guthix", "HAM", "Horse",
                "Jogre", "Kandarin", "Misthalin", "Money", "Saradomin", "Skull", "Varrock", "Zamorak",
            )
        const val CREST_PRAYER = 70
        const val MONEY_CREST_COINS = 500_000

        val CRESTS =
            listOf(
                "Arrav", "Asgarnia", "Dorgeshuun", "Dragon", "Fairy", "Guthix", "HAM", "Horse",
                "Jogre", "Kandarin", "Misthalin", "Money", "Saradomin", "Skull", "Varrock", "Zamorak",
            )

        /** Transcript:Sir Rebral (the Easy pages; other tiers' text for the rewards menu). */
        val SIR_REBRAL =
            TaskmasterText(
                npcName = "Sir Rebral",
                rewardNoun = "shield",
                region = DiaryRegion.Falador,
                whoAmI = "I'm Sir Rebral of the White Knights and taskmaster for the Falador Achievement Diary.",
                explanation =
                    listOf(
                        "It's a diary that helps you keep track of particular achievements. In Falador " +
                            "and the surrounding area it can help you discover some quite useful things. " +
                            "Eventually, with enough exploration, the inhabitants will",
                        "reward you.",
                    ),
                rewardsIntro =
                    listOf(
                        "Well, there are four different shields of Falador, which match up with the four " +
                            "levels of difficulty. Each has the same rewards as the previous level and some " +
                            "additional benefits too... which tier of rewards would you like to",
                        "know more about?",
                    ),
                tierRewards =
                    listOf(
                        listOf(
                            "If you complete all of the easy tasks in Falador, the shield can restore one " +
                                "quarter of your prayer points once per day and you can access a shortcut to " +
                                "the Chaos temple from Burthorpe.",
                        ),
                        listOf(
                            "In addition to the easy rewards, the shield can restore half of your prayer " +
                                "points once per day and provides a 10% experience boost at Falador farm. " +
                                "You'll get an increased chance of finding a clue scroll from a Guard",
                            "and can access a shortcut within the Motherlode Mine",
                        ),
                        listOf(
                            "In addition to the easy and medium benefits, the shield will restore all of " +
                                "your prayer points once per day, you can access a bank deposit box at the " +
                                "crafting guild and a shortcut to the Heroes' Guild fountain. The Giant",
                            "mole becomes much easier to locate and it will drop noted skins and claws.",
                        ),
                        listOf(
                            "In addition to the previous tiers of rewards, the tree patch in Falador park " +
                                "will never become diseased and the shield will restore all of your prayer " +
                                "points twice per day in addition to an increased chance at higher level",
                            "ores from cleaning Pay-dirt.",
                        ),
                    ),
                howToClaim =
                    "Just complete the tasks in the Falador area so they're ticked off, then come and " +
                        "speak to me for your rewards.",
                claimSpaceLine = null,
                easyClaimed =
                    listOf(
                        "This shield is a symbol of your exploration of Falador. It can restore one quarter " +
                            "of your prayer points once per day and you can now access a shortcut to the " +
                            "Chaos temple from Burthorpe.",
                    ),
                easyClaimedAfterThanks = "If you ever lose your shield, come back to me to reclaim it.",
            )
    }
}

internal object FaladorNpcs : NpcReferences() {
    val giant_mole = find("mole_giant")
    val blue_dragon = find("blue_dragon")
    val wyverns = listOf(find("skeletal_wyvern1"), find("skeletal_wyvern2"), find("skeletal_wyvern3"), find("skeletal_wyvern4"))
    // Ryan (b142): the park also spawns the on-land duck/drake types (2990,3379 / 2993,3386).
    val mogre = find("mudskipper_ogre")
    val ducks =
        listOf(
            find("duck"),
            find("duck_female"),
            find("duck_update_on_land_duck"),
            find("duck_update_on_land_drake"),
        )
    val sir_renitee = find("poh_herald_of_falador")
    val security_guard = find("sos_guard")
    val hairdresser = find("hairdresser")
    val sir_rebral = find("white_knight_diary")
}

internal object FaladorVarps : VarpReferences() {
    val family_crest = find("family_crest")
}

internal object FaladorObjs : ObjReferences() {
    val white_2h_sword = find("white_2h_sword")
    val coins = find("coins")
    val horseys = listOf(find("horsey_brown"), find("horsey_white"), find("horsey_black"), find("horsey_grey"))
    val security_book = find("sos_security_book")
    val bronze_med_helm = find("bronze_med_helm")
    val falador_shield_1 = find("falador_shield_easy")
    val falador_shield_2 = find("falador_shield_medium")
    val medium_lamp = find("diary_med_lamp")
    val falador_shield_3 = find("falador_shield_hard")
    val hard_lamp = find("diary_hard_lamp")
    val falador_shield_4 = find("falador_shield_elite")
    val elite_lamp = find("diary_elite_lamp")
    val easy_lamp = find("diary_easy_lamp")
}
