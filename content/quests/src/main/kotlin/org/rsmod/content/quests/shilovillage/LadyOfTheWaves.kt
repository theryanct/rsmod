package org.rsmod.content.quests.shilovillage

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.COMPLETE
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Lady of the Waves (OSRS Wiki "Lady of the Waves", Transcript:Captain Shanks,
 * Transcript:Seravel): after Shilo Village, Seravel in Shilo sells a ship ticket for 25 coins and
 * Captain Shanks, on the ship south of Cairn Isle, sells one himself for a price randomised each
 * talk (Wiki: 20-50 coins), then takes the ticket for a one-way trip to Port Khazard or Port Sarim.
 * Sailing to Port Khazard completes the Karamja Medium task "Charter the Lady of the Waves from
 * Cairn Isle to Port Khazard." Karamja rum aboard is lost to a sailor at dice (Wiki).
 *
 * Both talks are QuestTalk defaults (One Small Favour adds a Shanks branch). The landings are the
 * charter ships' Port Khazard / Port Sarim berths (charter.tsv).
 */
class LadyOfTheWaves
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val random: GameRandom,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        with(QuestTalk) {
            default(npcTypes, LotwNpcs.shanks) { talkShanks(it) }
            default(npcTypes, LotwNpcs.seravel) { talkSeravel(it) }
        }
        // Using the ticket on Shanks opens his sailing talk (he takes it when you set sail).
        onOpNpcU(LotwNpcs.shanks, LotwObjs.ticket) { talkShanks(it.npc) }
    }

    private val ProtectedAccess.shiloDone: Boolean
        get() = player.questState(SHILO_VILLAGE) >= COMPLETE

    /* Captain Shanks */

    private suspend fun ProtectedAccess.talkShanks(npc: Npc) {
        startDialogue(npc) {
            if (!access.shiloDone) {
                chatNpc(sad, "Oh dear, this ship is in a terrible state. And I just can't get the items I need to repair it because Shilo village is overrun with zombies.")
                return@startDialogue
            }
            chatNpc(happy, "Hello there shipmate! I sail to Khazard Port and to Port Sarim. Where are you bound?")
            if (LotwObjs.ticket !in access.inv) {
                val price = random.of(MIN_PRICE, MAX_PRICE)
                chatNpc(neutral, "I see you don't have a ticket for the ship, my colleague normally only sells them in Shilo village. But I could sell you one for a small additional charge. Shall we say $price coins?")
                val buy =
                    choice2(
                        "Yes, I'll buy a ticket for the ship.", true,
                        "No thanks, not just at the moment.", false,
                        title = "Buy a ticket for $price coins?",
                    )
                if (!buy) {
                    chatPlayer(neutral, "No thanks, not just at the moment.")
                    chatNpc(neutral, "Very well, me old shipmate. Come back if you change your mind now.")
                    return@startDialogue
                }
                chatPlayer(happy, "Yes, I'll buy a ticket for the ship.")
                if (access.invTotal(player.inv, LotwObjs.coins) < price) {
                    chatNpc(neutral, "Sorry me old shipmate, but you seem to be financially challenged at the moment. Come back when your coffers are full!")
                    return@startDialogue
                }
                access.invDel(player.inv, LotwObjs.coins, price)
                access.invAdd(player.inv, LotwObjs.ticket)
                chatNpc(happy, "It's a good deal and no mistake. Here you go, me old shipmate, here's your ticket.")
                chatNpc(neutral, "Okay. Now you have your ticket, do you want to sail anywhere?")
            } else {
                chatNpc(neutral, "Where would you like to go?")
            }
            sail()
        }
    }

    private suspend fun Dialogue.sail() {
        val dest =
            choice3(
                "Khazard Port please.", Dest.Khazard,
                "Port Sarim please.", Dest.Sarim,
                "Nowhere just at the moment thanks.", null,
            )
        if (dest == null) {
            chatPlayer(neutral, "Nowhere just at the moment thanks.")
            chatNpc(neutral, "Very well then me old shipmate, Just let me know if you change your mind.")
            return
        }
        chatPlayer(neutral, dest.ask)
        chatNpc(neutral, "Very well then me old shipmate, I'll just take your ticket and then we'll set sail.")
        if (access.invDel(player.inv, LotwObjs.ticket, 1).failure) return
        access.telejump(dest.landing)
        if (dest == Dest.Khazard) diaries.complete(player, DiaryTask.KaramjaLadyOfTheWaves)
        mesbox(dest.arrival)
        val rum = access.invTotal(player.inv, LotwObjs.karamja_rum)
        if (rum > 0) {
            access.invDel(player.inv, LotwObjs.karamja_rum, rum)
            access.mes("During the trip you lose your rum to a sailor in a game of dice. Better luck next time!")
        }
    }

    /* Seravel */

    private suspend fun ProtectedAccess.talkSeravel(npc: Npc) {
        startDialogue(npc) {
            if (!access.shiloDone) {
                chatNpc(neutral, "I'm getting out of here Bwana, the place is infested with zombies.")
                return@startDialogue
            }
            chatPlayer(happy, "Hello") // sic (Transcript: missing period).
            chatNpc(happy, "Hello Bwana. Are you interested in buying a ticket for the 'Lady of the Waves'?")
            var pick =
                choice3(
                    "Yes, that sounds great!", 1,
                    "No thanks.", 2,
                    "Tell me more about the ship.", 3,
                )
            if (pick == 3) {
                chatNpc(neutral, "It's a ship that can take you to either Port Sarim or Port Khazard. The ship lies west of Shilo Village and south of Cairn Island. The tickets cost 25 coins. Would you like to purchase a ticket Bwana?")
                pick = choice2("Yes, that sounds great!", 1, "No thanks.", 2)
            }
            if (pick == 2) {
                chatPlayer(neutral, "No thanks.")
                chatNpc(neutral, "Fair enough Bwana, let me know if you change your mind.")
                return@startDialogue
            }
            chatPlayer(happy, "Yes, that sounds great!")
            if (access.invTotal(player.inv, LotwObjs.coins) < SERAVEL_PRICE) {
                chatNpc(neutral, "Sorry Bwana, you don't have enough money. Come back when you have 25 coins.")
                return@startDialogue
            }
            access.invDel(player.inv, LotwObjs.coins, SERAVEL_PRICE)
            access.invAdd(player.inv, LotwObjs.ticket)
            chatNpc(happy, "Great, nice doing business with you.")
        }
    }

    private enum class Dest(val ask: String, val landing: CoordGrid, val arrival: String) {
        Khazard("Khazard Port please.", CoordGrid(2674, 3143, 0), "You arrive safely in the quiet fishing port of Khazard."),
        Sarim("Port Sarim please.", CoordGrid(3038, 3191, 0), "The ship arrives in busy Port Sarim."),
    }

    companion object {
        /** Wiki "Lady of the Waves": Shanks's ticket price, randomised each talk. */
        const val MIN_PRICE = 20
        const val MAX_PRICE = 50
        /** Transcript:Seravel. */
        const val SERAVEL_PRICE = 25
    }
}

internal object LotwNpcs : NpcReferences() {
    val shanks = find("captain_shanks")
    val seravel = find("shiloshiptickets")
}

internal object LotwObjs : ObjReferences() {
    val ticket = find("shiloshipticket")
    val coins = find("coins")
    val karamja_rum = find("karamja_rum")
}
