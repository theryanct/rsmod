package org.rsmod.content.quests.wanted

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onEvent
import org.rsmod.api.shops.Shops
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.editors.inv.InvEditor
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.inv.InvScope
import org.rsmod.game.type.inv.InvStackType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/** A White Knight rank (Wiki "White equipment", Knight rankings): the kill score that earns it. */
enum class WhiteKnightRank(val label: String, val score: Int) {
    Novice("Novice", 100),
    Peon("Peon", 200),
    Page("Page", 300),
    Noble("Noble", 500),
    Adept("Adept", 800),
    Master("Master", 1_300);

    companion object {
        fun of(score: Int): WhiteKnightRank? = entries.lastOrNull { score >= it.score }
    }
}

/**
 * The White Knight kill score and Sir Vyvin's White Knight Armoury (Wiki: "White equipment",
 * "White Knight Armoury", Transcript:Sir Vyvin).
 *
 * - The score counts once Sir Amik has deputised the player in Wanted! (Mod Ash: from "speak to
 *   Sir Tiffy for advice on finding this Solus character", state [Wanted.DEPUTISED]), and
 *   [Wanted] adds 100 on completion. Black Knight +1, Elite Dark Warrior/Ranger/Mage +6, Elite
 *   Black Knight +12, White Knight -1 (not once Master); capped at 1,300 (Master).
 * - Promotion: "Congratulations! You are now a White Knight (Rank)!", once per rank (the cache's
 *   `wanted_<rank>_spam` varbits); no message on demotion or on regaining a rank.
 * - Sir Vyvin sells only after Wanted!: one stock per rank (the Wiki's tabs, cache invs
 *   `whiteknight_armoury1-6`), sold and bought at 100% (Wiki sell/buy multiplier 1000). A Novice
 *   buys from his dialogue instead (the transcript's prices); the purchase lines are
 *   {{tmissing}} on the Wiki: authored.
 *
 * Not built: the rank line in the Wanted! journal.
 */
class WhiteKnightArmoury
@Inject
constructor(private val npcTypes: NpcTypeList, private val shops: Shops) : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<NpcKilledEvent> { killed(hero, npc) }
        with(QuestTalk) { default(npcTypes, WkNpcs.sir_vyvin) { vyvin(it) } }
    }

    private fun killed(player: Player, npc: Npc) {
        val delta = KILL_SCORES[npc.type.name.lowercase()] ?: return
        if (player.questState(Wanted.WANTED) < Wanted.DEPUTISED) return
        add(player, delta)
    }

    private suspend fun ProtectedAccess.vyvin(npc: Npc) {
        val wanted = player.isQuestComplete(Wanted.WANTED)
        val rank = if (wanted) WhiteKnightRank.of(score(player)) else null
        val everRanked = wanted && player.vars[WkVarbits.announced[0]] != 0
        var openShop: WhiteKnightRank? = null
        startDialogue(npc) {
            chatPlayer(neutral, "Hello.")
            chatNpc(neutral, "Greetings traveller.")
            val pick =
                choice3(
                    "Do you have anything to trade?", 1,
                    "Why are there so many knights in this city?", 2,
                    "Can I just distract you for a minute?", 3,
                )
            when (pick) {
                1 -> {
                    chatPlayer(quiz, "Do you have anything to trade?")
                    when (rank) {
                        null ->
                            if (!everRanked) {
                                chatNpc(neutral, "No, I'm sorry.")
                            } else {
                                chatNpc(
                                    neutral,
                                    "Well, maybe I do, but you need to prove yourself worthy as a White Knight before I will sell you anything.",
                                )
                                chatPlayer(quiz, "And how can I do that?")
                                chatNpc(neutral, "Kill Black Knights and make sure you don't kill any White Knights!")
                                chatPlayer(neutral, "Well, okay then.")
                            }
                        WhiteKnightRank.Novice -> {
                            chatNpc(neutral, "You are currently at Novice level within the White Knights, so your access to equipment is limited.")
                            chatNpc(neutral, "I can sell you a White Knight Chainmail body for 1440 coins, and White Platemail legs for 1920 coins.")
                            val buy =
                                choice3(
                                    "White Chainmail Body", WkObjs.white_chainbody,
                                    "White Chainmail Legs", WkObjs.white_platelegs,
                                    "Nothing", null,
                                    title = "What would you like to buy?",
                                )
                            if (buy == null) {
                                chatPlayer(neutral, "No thanks.")
                            } else {
                                val price = if (buy == WkObjs.white_chainbody) NOVICE_CHAINBODY else NOVICE_PLATELEGS
                                when {
                                    invTotal(inv, WkObjs.coins) < price ->
                                        // Authored (not Wiki): {{tmissing}}.
                                        chatNpc(neutral, "Come back when you have $price coins.")
                                    inv.freeSpace() == 0 && invTotal(inv, WkObjs.coins) != price ->
                                        // Authored (not Wiki): {{tmissing}}.
                                        chatNpc(neutral, "You'll need a free space in your pack to carry it.")
                                    else -> {
                                        invDel(inv, WkObjs.coins, price)
                                        invAdd(inv, buy)
                                        val item = if (buy == WkObjs.white_chainbody) "white chainbody" else "white platelegs"
                                        // Authored (not Wiki): {{tmissing}}.
                                        mesbox("Sir Vyvin sells you the $item for $price coins.")
                                    }
                                }
                            }
                        }
                        WhiteKnightRank.Peon -> {
                            chatNpc(neutral, "You are at Peon level within the White Knights, not much to choose from I'm afraid.")
                            openShop = rank
                        }
                        WhiteKnightRank.Page -> {
                            chatNpc(
                                happy,
                                "You've reached Page level, that shows a bit of dedication you know! Your available equipment will reflect that!",
                            )
                            openShop = rank
                        }
                        WhiteKnightRank.Noble -> {
                            chatNpc(happy, "And may I say what a pleasure it is to serve any Knight who has achieved Noble level!")
                            openShop = rank
                        }
                        WhiteKnightRank.Adept -> {
                            chatNpc(happy, "And it is so very rare that I see any White Knight who has reached Adept level!")
                            openShop = rank
                        }
                        WhiteKnightRank.Master -> {
                            chatNpc(happy, "Well of course! I AM the White Knights armourer after all!")
                            chatNpc(
                                happy,
                                "And for a dedicated White Knight to have reached Master level like yourself, you get only the very best of all equipment available!",
                            )
                            openShop = rank
                        }
                    }
                }
                2 -> {
                    chatPlayer(quiz, "Why are there so many knights in this city?")
                    chatNpc(
                        neutral,
                        "We are the White Knights of Falador. We are the most powerful order of knights in the land. We are helping the king Vallance rule the kingdom as he is getting old and tired.",
                    )
                }
                else -> {
                    chatPlayer(
                        quiz,
                        "Can I just talk to you very slowly for a few minutes, while I distract you, so that my friend over there can do something while you're busy being distracted by me?",
                    )
                    chatNpc(confused, "... ...what?")
                    chatNpc(confused, "I'm... not sure what you're asking me... you want to join the White Knights?")
                    chatPlayer(neutral, "Nope. I'm just trying to distract you.")
                    chatNpc(confused, "... ...you are very odd.")
                    chatPlayer(quiz, "So can I distract you some more?")
                    chatNpc(neutral, "... ...I don't think I want to talk to you anymore.")
                    chatPlayer(happy, "Ok. My work here is done. 'Bye!")
                }
            }
        }
        val shop = openShop ?: return
        shops.open(
            player = player,
            title = "White Knight ${shop.label} Armoury",
            shopInv = WkInvs.armoury.getValue(shop),
            buyPercentage = 100.0,
            sellPercentage = 100.0,
            changePercentage = 0.0,
        )
    }

    companion object {
        /** Wiki: the score stops at Master's 1,300. */
        const val MAX_SCORE = 1_300
        /** Wanted!'s completion bonus (Mod Ash). */
        const val QUEST_BONUS = 100
        private const val NOVICE_CHAINBODY = 1_440
        private const val NOVICE_PLATELEGS = 1_920

        private val KILL_SCORES =
            mapOf(
                "black knight" to 1,
                "elite dark warrior" to 6,
                "elite dark ranger" to 6,
                "elite dark mage" to 6,
                "elite black knight" to 12,
                "white knight" to -1,
            )

        fun score(player: Player): Int = player.vars[WkVarps.kill_score]

        /** Changes the score by [delta] (a White Knight kill can't lower a Master's). */
        fun add(player: Player, delta: Int) {
            val before = score(player)
            if (delta < 0 && before >= MAX_SCORE) return
            val after = (before + delta).coerceIn(0, MAX_SCORE)
            if (after == before) return
            VarPlayerIntMapSetter.set(player, WkVarps.kill_score, after)
            for (rank in WhiteKnightRank.entries) {
                if (after < rank.score) break
                val announced = WkVarbits.announced[rank.ordinal]
                if (player.vars[announced] != 0) continue
                VarPlayerIntMapSetter.set(player, announced, 1)
                player.mes("Congratulations! You are now a White Knight ${rank.label}!")
            }
        }
    }
}

internal object WkNpcs : NpcReferences() {
    val sir_vyvin = find("sir_vyvin")
}

internal object WkObjs : ObjReferences() {
    val coins = find("coins")
    val white_chainbody = find("white_chainbody")
    val white_platelegs = find("white_platelegs")
    val white_plateskirt = find("white_plateskirt")
    val white_med_helm = find("white_med_helm")
    val white_sq_shield = find("white_sq_shield")
    val white_full_helm = find("white_full_helm")
    val white_kiteshield = find("white_kiteshield")
    val white_platebody = find("white_platebody")
    val white_boots = find("white_armoured_boots")
    val white_gloves = find("white_gloves")
    val white_dagger = find("white_dagger")
    val white_shortsword = find("white_sword")
    val white_mace = find("white_mace")
    val white_magic_staff = find("white_magic_staff")
    val white_longsword = find("white_longsword")
    val white_warhammer = find("white_warhammer")
    val white_battleaxe = find("white_battleaxe")
    val white_scimitar = find("white_scimitar")
    val white_claws = find("white_claws")
    val white_2h_sword = find("white_2h_sword")
    val white_halberd = find("white_halberd")
}

internal object WkInvs : InvReferences() {
    val armoury: Map<WhiteKnightRank, org.rsmod.game.type.inv.InvType> =
        WhiteKnightRank.entries.associateWith { find("whiteknight_armoury${it.ordinal + 1}") }
}

internal object WkVarps : VarpReferences() {
    /** Server varp (65833): the White Knight kill score, 0-1,300. */
    val kill_score = find("wk_kill_score")
}

internal object WkVarpBuilds : VarpBuilder() {
    init {
        build("wk_kill_score")
    }
}

internal object WkVarbits : VarBitReferences() {
    /** Cache varbits (quest_wanted2 bits 26-31): each rank's promotion message shown. */
    val announced =
        listOf("novice", "peon", "page", "noble", "adept", "master").map { find("wanted_${it}_spam") }
}

/**
 * The Wiki's stock per rank (White Knight Armoury tabs): every rank lists all 21 items, those
 * above the rank at 0 (restock 100 for all).
 */
internal object WkInvEditor : InvEditor() {
    private val order: List<ObjType> =
        with(WkObjs) {
            listOf(
                white_chainbody, white_platelegs, white_plateskirt, white_med_helm, white_sq_shield,
                white_full_helm, white_kiteshield, white_platebody, white_boots, white_gloves,
                white_dagger, white_shortsword, white_mace, white_magic_staff, white_longsword,
                white_warhammer, white_battleaxe, white_scimitar, white_claws, white_2h_sword, white_halberd,
            )
        }

    /** Wiki stock counts, in [order], per rank. */
    private val counts: Map<WhiteKnightRank, List<Int>> =
        mapOf(
            WhiteKnightRank.Novice to listOf(10, 10) + List(19) { 0 },
            WhiteKnightRank.Peon to listOf(10, 10, 0, 0, 0, 0, 0, 0, 0, 0, 10, 10) + List(9) { 0 },
            WhiteKnightRank.Page to listOf(10, 10, 10, 10, 10, 0, 0, 0, 0, 0, 10, 10) + List(9) { 0 },
            WhiteKnightRank.Noble to listOf(10, 10, 10, 10, 10, 0, 0, 0, 0, 0, 10, 10, 10, 10, 10) + List(6) { 0 },
            WhiteKnightRank.Adept to List(15) { 20 } + List(6) { 0 },
            WhiteKnightRank.Master to List(21) { 20 },
        )

    init {
        for ((rank, inv) in WkInvs.armoury) {
            edit(inv) {
                scope = InvScope.Shared
                stack = InvStackType.Always
                size = order.size
                restock = true
                for ((obj, count) in order.zip(counts.getValue(rank))) {
                    stock.add(stock(obj, count = count, restockCycles = RESTOCK))
                }
            }
        }
    }

    private const val RESTOCK = 100
}
