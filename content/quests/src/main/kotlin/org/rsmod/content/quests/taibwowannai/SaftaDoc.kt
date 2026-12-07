package org.rsmod.content.quests.taibwowannai

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Safta Doc, Tai Bwo Wannai (Transcript:Safta Doc; OSRS Wiki "Safta Doc", "Jade machete"): he makes
 * gem-bladed machetes for 3 gems of the kind (cut or uncut), a gout tuber and trading sticks
 * (opal 300, jade 600, red topaz 1,200). Buying one completes the Karamja Medium task "Exchange gems
 * for a machete." Trading sticks come from Gabooty's Cooperative (gems sold for sticks; currency
 * shop data) and the gout tuber from the Cleanup stand-in (MyArmsBigAdventure's Murcaily).
 *
 * The Wiki marks his "materials handed over" lines missing: the red topaz one ("There you go Bwana,
 * a nice new Red Topaz machete for you.") is used for every machete. Not built: his Cleanup trading
 * stick payout (the minigame isn't built: his "already given" reply) and the tribal mask scare.
 */
class SaftaDoc
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val random: GameRandom,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        with(QuestTalk) {
            for (safta in SaftaNpcs.safta) default(npcTypes, safta) { talk(it) }
        }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        startDialogue(npc) {
            while (true) {
                val pick =
                    choice4(
                        "What do you do here?", 1,
                        "Is there anything interesting to do here?", 2,
                        "I've been doing some work around the village.", 3,
                        "Ok, thanks.", 4,
                    )
                when (pick) {
                    1 -> if (!whatDoYouDo()) return@startDialogue
                    2 -> {
                        chatPlayer(quiz, "Is there anything interesting to do around here?")
                        chatNpc(neutral, INTERESTING[random.of(INTERESTING.size)])
                        return@startDialogue
                    }
                    3 -> {
                        chatPlayer(neutral, "I've been doing some work around the village.")
                        chatNpc(neutral, "I've already given you some trading sticks and I don't have any more on me at the moment. Why not go and talk to some of the other villagers and get some contributions?")
                        return@startDialogue
                    }
                    else -> {
                        chatPlayer(neutral, "Ok, thanks.")
                        return@startDialogue
                    }
                }
            }
        }
    }

    /** "What do you do here?": false when the conversation ends. */
    private suspend fun Dialogue.whatDoYouDo(): Boolean {
        chatPlayer(quiz, "What do you do here?")
        chatNpc(happy, "I's been making da machetes for Gabooty's shop Bwana!")
        chatNpc(neutral, "If you want me to make you a machete we can do a deal if you like.")
        val pick =
            choice3(
                "Yes, I'd like to get a machete.", 1,
                "No thanks, but I'd like to ask another question.", 2,
                "No thanks, I have to go.", 3,
            )
        when (pick) {
            1 -> {
                chatPlayer(happy, "Yes, I'd like to get a machete.")
                chatNpc(neutral, "Ok Bwana, here's the deal. There are three gem bladed machete types, in order of quality and hacking proficiency, they're ordered from low to high as follows.")
                machetes()
                return false
            }
            2 -> return true
            else -> {
                chatPlayer(neutral, "No thanks, I have to go.")
                return false
            }
        }
    }

    private suspend fun Dialogue.machetes() {
        while (true) {
            val pick =
                choice4(
                    "Opal machete.", Machete.Opal,
                    "Jade machete.", Machete.Jade,
                    "Red Topaz machete.", Machete.RedTopaz,
                    "Talk to Safta-doc", null,
                )
            if (pick == null) {
                if (!talkMachetes()) return
                continue
            }
            mesbox(pick.description)
            val order = choice2("Order the ${pick.label} machete.", true, "Go back to machete descriptions", false)
            if (!order) continue
            order(pick)
            return
        }
    }

    private suspend fun Dialogue.order(machete: Machete) {
        chatNpc(neutral, "Ok Bwana, if you want to order the ${machete.label} machete, I need 3 ${machete.plural}, either cut or uncut, 1 gout plant tuber and ${machete.sticks} trading sticks please.")
        val cut = machete.cut()
        val uncut = machete.uncut()
        val gems = access.invTotal(player.inv, cut) + access.invTotal(player.inv, uncut)
        val ready =
            gems >= GEMS &&
                access.invTotal(player.inv, SaftaObjs.gout_tuber) >= 1 &&
                access.invTotal(player.inv, SaftaObjs.trading_sticks) >= machete.sticks
        if (!ready) {
            chatPlayer(sad, "I don't have enough trading sticks, sorry.")
            chatNpc(neutral, "Ok Bwana, come back when you have them.")
            return
        }
        val fromUncut = minOf(GEMS, access.invTotal(player.inv, uncut))
        if (fromUncut > 0) access.invDel(player.inv, uncut, fromUncut)
        if (GEMS - fromUncut > 0) access.invDel(player.inv, cut, GEMS - fromUncut)
        access.invDel(player.inv, SaftaObjs.gout_tuber, 1)
        access.invDel(player.inv, SaftaObjs.trading_sticks, machete.sticks)
        access.invAdd(player.inv, machete.obj())
        chatNpc(happy, "There you go Bwana, a nice new ${machete.label} machete for you.")
        diaries.complete(player, DiaryTask.KaramjaMachete)
    }

    /** "Talk to Safta-doc": false when the conversation ends. */
    private suspend fun Dialogue.talkMachetes(): Boolean {
        chatNpc(neutral, "So Bwana, do you like the look of the machetes?")
        while (true) {
            val pick =
                choice5(
                    "Why do you need gems?", 1,
                    "Why do you need a gout plant tuber?", 2,
                    "Why is it so expensive?", 3,
                    "Let me see the machetes again.", 4,
                    "Ok, thanks.", 5,
                )
            when (pick) {
                1 -> {
                    chatPlayer(quiz, "Why do you need gems?")
                    chatNpc(neutral, "They're tougher than just metal on its own, plus it's the only such resource naturally available in this region.")
                }
                2 -> {
                    chatPlayer(quiz, "Why do you need a gout plant tuber?")
                    chatNpc(neutral, "It's one of the harder to find resources which I mix with other ingredients in order to bind the ground down gem dust to the surface of the metal bladed machete.")
                    chatNpc(neutral, "You can sometimes, if you're lucky, find the plant if you hack away at the jungle around here. You'll need to find a way to dig up the tubers though, they're the important part of the plant.")
                }
                3 -> {
                    chatPlayer(quiz, "Why is it so expensive?")
                    chatNpc(neutral, EXPENSIVE)
                }
                4 -> return true
                else -> {
                    chatPlayer(neutral, "Ok, thanks.")
                    return false
                }
            }
        }
    }

    private enum class Machete(
        val label: String,
        val plural: String,
        val sticks: Int,
        val description: String,
        val cut: () -> ObjType,
        val uncut: () -> ObjType,
        val obj: () -> ObjType,
    ) {
        Opal(
            "Opal", "opals", 300,
            "Opal bladed machete - Safta doc needs the following to make this machete : 3 opals - cut or uncut, 1 gout tuber plant and 300 trading sticks.",
            { SaftaObjs.opal }, { SaftaObjs.uncut_opal }, { SaftaObjs.machete_opal },
        ),
        Jade(
            "Jade", "jades", 600,
            "Jade bladed machete - Safta doc needs the following to make this machete : 3 Jades - cut or uncut, 1 gout tuber plant and 600 trading sticks.",
            { SaftaObjs.jade }, { SaftaObjs.uncut_jade }, { SaftaObjs.machete_jade },
        ),
        RedTopaz(
            "Red Topaz", "Red Topaz", 1200,
            "Red Topaz bladed machete - Safta doc needs the following to make this machete : 3 Red Topaz - cut or uncut, 1 gout tuber plant and 1200 trading sticks.",
            { SaftaObjs.red_topaz }, { SaftaObjs.uncut_red_topaz }, { SaftaObjs.machete_red_topaz },
        ),
    }

    private companion object {
        const val GEMS = 3

        /** Transcript:Safta Doc, "Is there anything interesting to do here?" (random). */
        val INTERESTING =
            listOf(
                "Not that I'm aware of, just sit back and enjoy the sunshine bwana!",
                "Bwana, if anyone else asks me that question today, I'll explode! Go and ask someone else!",
                "It's just village life as normal around here Bwana, always something interesting to find to occupy your time if you look hard enough.",
                "Sorry Bwana, I'm already busy, why not go and talk to Murcaily! He's around the village somewhere.",
                "Well, I think that there's some work to be done...perhaps Murcaily can help you. He usually tends to the hardwood grove to the east of Trufitus's hut.",
            )

        const val EXPENSIVE =
            "Expensive bwana, it's quite reasonably priced if you ask me. I can make it cheaper than Gabooty charges for it, that's for sure. And after all, I have to earn a living around here as well you know, I have children to feed!"
    }
}

internal object SaftaNpcs : NpcReferences() {
    val safta = listOf(find("tbwcu_safta_doc"), find("tbwcu_safta_doc_nosticks"))
}

internal object SaftaObjs : ObjReferences() {
    val trading_sticks = find("village_trade_sticks")
    val gout_tuber = find("village_rare_tuber")
    val opal = find("opal")
    val jade = find("jade")
    val red_topaz = find("red_topaz")
    val uncut_opal = find("uncut_opal")
    val uncut_jade = find("uncut_jade")
    val uncut_red_topaz = find("uncut_red_topaz")
    val machete_opal = find("machette_opal")
    val machete_jade = find("machette_jade")
    val machete_red_topaz = find("machette_redtopaz")
}
