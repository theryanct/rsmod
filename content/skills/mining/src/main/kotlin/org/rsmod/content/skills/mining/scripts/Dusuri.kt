package org.rsmod.content.skills.mining.scripts

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.shops.ShopDirectory
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.game.entity.Npc
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dusuri (OSRS Wiki "Dusuri", "Transcript:Dusuri"), by the Mining Guild entrance: Talk-to runs the
 * transcript (the introduction until he has offered to trade, then the standard dialogue). His
 * shop is the generated Dusuri's Star Shop (generic-shops currency_shops.tsv, paid in stardust;
 * his Trade op), opened from "Of course." through [ShopDirectory]. This is a members server: the
 * free-to-play refusals are not used.
 *
 * Varbits (cache): star_trader_met (set when he offers to trade; the star_trader multinpc then
 * shows star_trader_2op with Trade), star_mined (set by [ShootingStars] on the first Mine of a
 * crashed star: "has interacted with a shooting star").
 *
 * Authored (not Wiki): the chathead expressions (the transcript gives none).
 */
class Dusuri : PluginScript() {
    override fun ScriptContext.startup() {
        for (npc in listOf(DusuriNpcs.star_trader_1op, DusuriNpcs.star_trader_2op)) {
            if (!isNpcOpBound(npc, 1)) onOpNpc1(npc) { talk(it.npc) }
        }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        val trade = if (vars[StarVarBits.star_trader_met] == 0) introduction(npc) else standard(npc)
        if (trade) ShopDirectory.open(this, SHOP)
    }

    /** The introduction dialogue; true when it ends by opening the shop. */
    private suspend fun ProtectedAccess.introduction(npc: Npc): Boolean {
        val access = this
        val seenStar = vars[StarVarBits.star_mined] != 0
        val hasDust = invTotal(inv, StarObjs.stardust) > 0
        var trade = false
        startDialogue(npc) {
            chatNpc(neutral, "Hello human.")
            chatPlayer(quiz, "Hello. What do you do here?")
            chatNpc(neutral, "I'm Dusuri. I specialise in unique minerals that can't be found on Gielinor.")
            chatPlayer(confused, "Can't be found on Gielinor? Where do they come from then?")
            chatNpc(
                neutral,
                "To be honest, we don't fully know. All we know is that they can be found within shooting stars.",
            )
            if (!seenStar) {
                chatPlayer(quiz, "Shooting stars?")
                chatNpc(
                    neutral,
                    "That's right. They fall from the sky from time to time. They can be mined for the unique " +
                        "minerals that I specialise in.",
                )
                chatNpc(happy, "If you ever come across one, I'd be happy to trade you for any stardust you find.")
                access.vars[StarVarBits.star_trader_met] = 1
                chatPlayer(neutral, "I'll bear that in mind.")
                chatNpc(happy, "Good luck out there.")
                return@startDialogue
            }
            chatPlayer(happy, "Oh yes. I've seen those before.")
            chatNpc(happy, "Wonderful. If you ever get any stardust from them, I'd be happy to trade you for it.")
            access.vars[StarVarBits.star_trader_met] = 1
            trade = hasDust && choice2("I have some here. Can we trade?", true, "I'll bear that in mind.", false)
            if (trade) {
                chatPlayer(quiz, "I have some here. Can we trade?")
                chatNpc(happy, "Of course.")
            } else {
                chatPlayer(neutral, "I'll bear that in mind.")
                chatNpc(happy, "Good luck out there.")
            }
        }
        return trade
    }

    /** The standard dialogue; true when it ends by opening the shop. */
    private suspend fun ProtectedAccess.standard(npc: Npc): Boolean {
        var trade = false
        startDialogue(npc) {
            chatNpc(neutral, "Hello human.")
            while (true) {
                val pick =
                    choice4(
                        "Can we trade?", 1,
                        "What do you sell?", 2,
                        "What can you tell me about shooting stars?", 3,
                        "I'm off.", 4,
                    )
                when (pick) {
                    1 -> {
                        chatPlayer(quiz, "Can we trade?")
                        chatNpc(happy, "Of course.")
                        trade = true
                        return@startDialogue
                    }
                    2 -> {
                        chatPlayer(quiz, "What do you sell?")
                        chatNpc(
                            neutral,
                            "I have packs of gems and soft clay if they take your fancy. I also have some " +
                                "interesting star fragments that seem to be able to recolour certain metals.",
                        )
                        chatNpc(
                            neutral,
                            "Most notably, I have a unique ring that we found embedded within a star once. It " +
                                "seems to have magical properties that we don't fully understand. What we do know " +
                                "is that it can improve your skill while mining.",
                        )
                    }
                    3 -> {
                        chatPlayer(quiz, "What can you tell me about shooting stars?")
                        chatNpc(
                            neutral,
                            "Not a lot really. All I know is that they fall from the sky from time to time and " +
                                "that you can mine them.",
                        )
                        chatNpc(
                            neutral,
                            "If you want to know more, there's an observatory near Ardougne that you might want " +
                                "to visit. They've done some research into them.",
                        )
                    }
                    else -> {
                        chatPlayer(neutral, "I'm off.")
                        return@startDialogue
                    }
                }
            }
        }
        return trade
    }

    private companion object {
        /** The Wiki store title (generic-shops currency_shops.tsv). */
        const val SHOP = "Dusuri's Star Shop"
    }
}

internal object DusuriNpcs : NpcReferences() {
    val star_trader_1op = find("star_trader_1op")
    val star_trader_2op = find("star_trader_2op")
}
