package org.rsmod.content.skills.herblore

import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Zahur, the Nardah herbalist (Wiki "Zahur", Transcript:Zahur): cleans grimy herbs for 200 coins
 * each, all at once ("Clean", or the Talk-to option) or one herb shown to her (a grimy herb used on
 * her). She won't clean jungle herbs. Cleaning gives no xp and needs no Herblore level (Wiki: a
 * service for herbs players can't clean). Decanting is [Decanting]'s.
 *
 * Desert Easy: "Have the Nardah Herbalist clean a herb for you."
 *
 * Not built: noted herbs (Desert Hard), unfinished potions (Desert Hard / Herblore cape).
 */
class Zahur @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        if (!isNpcOpBound(ZahurNpcs.zahur, 1)) onOpNpc1(ZahurNpcs.zahur) { talk(it.npc) }
        if (!isNpcOpBound(ZahurNpcs.zahur, 4)) onOpNpc4(ZahurNpcs.zahur) { cleanAll(it.npc) }
        for ((grimy, clean) in ZahurObjs.herbs) onOpNpcU(ZahurNpcs.zahur, grimy) { cleanOne(it.npc, grimy, clean) }
        for (jungle in ZahurObjs.jungle) onOpNpcU(ZahurNpcs.zahur, jungle) { refuseJungle(it.npc) }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        var pick = 0
        startDialogue(npc) {
            // Transcript:Zahur, first-time dialogue (we keep no "met her" state).
            chatNpc(
                neutral,
                "Hi there. Do you need anything? I can clean herbs for a fee of 200 coins per herb. I can " +
                    "clean all of your herbs at once, or I can do individual herbs if you show them to me.",
            )
            chatNpc(
                neutral,
                "I can also decant your potion vials to into different doses. That service is free so long " +
                    "as you have the empty vials needed. If not, it's just a few coins.",
            )
            pick = menu()
        }
        if (pick == CLEAN) cleanAll(npc)
    }

    /** Transcript:Zahur's options; "Please decant my potions." points at her Decant option. */
    private suspend fun Dialogue.menu(): Int {
        while (true) {
            val pick =
                choice5(
                    "Please clean all my herbs.", CLEAN,
                    "Please decant my potions.", DECANT,
                    "Why would I pay for you to clean herbs?", WHY,
                    "Who's that kid outside your shop?", KID,
                    "Maybe another time.", BYE,
                )
            when (pick) {
                CLEAN -> return CLEAN
                DECANT -> {
                    // Authored (not Wiki): our decanting runs from her Decant option.
                    chatNpc(neutral, "Use the Decant option on me and tell me which doses you'd like.")
                    return DECANT
                }
                WHY -> {
                    chatPlayer(quiz, "Why would I pay for you to clean herbs?")
                    chatNpc(
                        neutral,
                        "Many of my customers wish to sell the herbs which they can't clean to other " +
                            "adventurers. They might hope for a better price by doing this.",
                    )
                }
                KID -> {
                    chatPlayer(quiz, "Who's that kid outside your shop?")
                    chatNpc(
                        neutral,
                        "I do not know where he came from. He came to Nardah recently, and said his business " +
                            "might help my customers, so I let him have some space out there.",
                    )
                    chatNpc(neutral, "He seems very lost in the world, but I hope his work will be a success for him.")
                    chatNpc(neutral, "Now, would you like me to clean your herbs or combine your potions?")
                }
                else -> {
                    chatPlayer(neutral, "Maybe another time.")
                    return BYE
                }
            }
        }
    }

    private suspend fun ProtectedAccess.cleanAll(npc: Npc) {
        val held = ZahurObjs.herbs.filter { (grimy, _) -> invTotal(inv, grimy) > 0 }
        if (held.isEmpty()) {
            val jungleOnly = ZahurObjs.jungle.any { invTotal(inv, it) > 0 }
            startDialogue(npc) {
                if (jungleOnly) {
                    chatNpc(
                        neutral,
                        "I didn't find anything that I could clean. Unfortunately I'm not very good at " +
                            "cleaning jungle herbs.",
                    )
                } else {
                    chatNpc(neutral, "I didn't find anything that I could clean.")
                }
            }
            return
        }
        var affordable = invTotal(inv, objs.coins) / FEE
        if (affordable == 0) {
            startDialogue(npc) { chatNpc(neutral, NO_COINS) }
            return
        }
        var cleaned = 0
        for ((grimy, clean) in held) {
            val count = minOf(invTotal(inv, grimy), affordable)
            if (count == 0 || invDel(inv, grimy, count).failure) continue
            invAdd(inv, clean, count)
            affordable -= count
            cleaned += count
        }
        finish(npc, cleaned)
    }

    private suspend fun ProtectedAccess.cleanOne(npc: Npc, grimy: ObjType, clean: ObjType) {
        if (invTotal(inv, objs.coins) < FEE) {
            startDialogue(npc) { chatNpc(neutral, NO_COINS) }
            return
        }
        if (invDel(inv, grimy, 1).failure) return
        invAdd(inv, clean, 1)
        finish(npc, 1)
    }

    private suspend fun ProtectedAccess.finish(npc: Npc, cleaned: Int) {
        if (cleaned == 0) return
        invDel(inv, objs.coins, cleaned * FEE)
        diaries.complete(player, DiaryTask.DesertNardahHerb)
        val herbs = if (cleaned == 1) "herb" else "$cleaned herbs"
        // Authored (not Wiki): the Wiki gives no cleaning lines.
        startDialogue(npc) { chatNpc(happy, "There you go, I've cleaned your $herbs for ${cleaned * FEE} coins.") }
    }

    private suspend fun ProtectedAccess.refuseJungle(npc: Npc) {
        startDialogue(npc) {
            chatNpc(
                neutral,
                "I didn't find anything that I could clean. Unfortunately I'm not very good at cleaning jungle herbs.",
            )
        }
    }

    private companion object {
        /** Wiki "Zahur": 200 coins per herb. */
        const val FEE = 200
        const val CLEAN = 1
        const val DECANT = 2
        const val WHY = 3
        const val KID = 4
        const val BYE = 5
        // Authored (not Wiki).
        const val NO_COINS = "I charge 200 coins for each herb, and you don't have enough."
    }
}

internal object ZahurNpcs : org.rsmod.api.type.refs.npc.NpcReferences() {
    val zahur = find("elid_herbalist")
}

internal object ZahurObjs : ObjReferences() {
    /** Grimy -> clean for the herbs she'll clean (Herblore's herb list). */
    val herbs: List<Pair<ObjType, ObjType>> = HerbloreData.herbs.map { find(it.grimy) to find(it.clean) }
    /** Wiki: she won't clean these. */
    val jungle =
        listOf(
            find("unidentified_ardrigal"),
            find("unidentified_rogues_purse"),
            find("unidentified_sito_foil"),
            find("unidentified_snake_weed"),
            find("unidentified_volencia_moss"),
        )
}
