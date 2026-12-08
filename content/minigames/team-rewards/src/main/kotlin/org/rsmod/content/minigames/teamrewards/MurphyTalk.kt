package org.rsmod.content.minigames.teamrewards

import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.obj.ObjType

/**
 * Murphy's Talk-to (OSRS Wiki, Transcript:Murphy, "Standard dialogue"). Fishing Trawler is built
 * Trawler-style (walk on, done): agreeing to go out opens his free rewards. Authored: the first
 * conversation is told apart from later ones by the sextant (the Wiki gives one on a later talk);
 * here it is handed over as the trip "ends", and the trawler is always in port. The Netmaster
 * Kellan (Sailing) option is not offered.
 */
internal suspend fun ProtectedAccess.talkMurphy(npc: Npc, openRewards: ProtectedAccess.() -> Unit) {
    val returning = owns(MurphyObjs.sextant)
    var go = false
    startDialogue(npc) {
        if (!returning) {
            chatPlayer(neutral, "Good day to you Sir.")
            chatNpc(happy, "Well hello my brave adventurer.")
            chatPlayer(neutral, "What are you up to?")
            chatNpc(neutral, "Getting ready to go fishing of course. There's no time to waste!")
            chatNpc(
                neutral,
                "I've got all the supplies I need from the shop at the end of the pier. They sell good rope, hammers and axes although their bailing buckets aren't too effective.",
            )
            while (true) {
                val pick =
                    choice3(
                        "What fish do you catch?",
                        1,
                        "Your boat doesn't look too safe.",
                        2,
                        "Could I help?",
                        3,
                        title = "Select an Option",
                    )
                when (pick) {
                    1 -> {
                        chatPlayer(neutral, "What fish do you catch?")
                        chatNpc(
                            neutral,
                            "I get all sorts, anything that lies on the sea bed, you never know what you're going to get until you pull up the net!",
                        )
                    }
                    2 -> {
                        chatPlayer(neutral, "Your boat doesn't look too safe.")
                        chatNpc(neutral, "That's because it's not, the darn thing's full of holes.")
                        chatPlayer(neutral, "Oh, so I suppose you can't go out for a while?")
                        chatNpc(
                            neutral,
                            "Oh no, I don't let a few holes stop an experienced sailor like me. I could sail these seas in a barrel, I'll be going out soon enough.",
                        )
                    }
                    else -> {
                        couldIHelp()
                        go = goOut()
                        return@startDialogue
                    }
                }
            }
        }
        chatPlayer(neutral, "Hello again Murphy.")
        chatNpc(happy, "Good day to you land lover. Fancy hitting the high seas again?")
        val pick =
            choice3(
                "No thanks, I still feel ill from last time.",
                1,
                "We keep sinking! Can you give me some advice?",
                2,
                "Yes, let's do it!",
                3,
                title = "Select an Option",
            )
        when (pick) {
            1 -> {
                chatPlayer(neutral, "No thanks, I still feel ill from last time.")
                chatNpc(laugh, "Hah! ...Softy.")
            }
            2 -> {
                chatPlayer(sad, "We keep sinking! Can you give me some advice?")
                chatNpc(happy, "Aye aye matey! We'll soon get you ship shape!")
                chatNpc(neutral, "You need a fishing level of 15 or above to catch any fish on the trawler.")
                chatNpc(neutral, "On occasions the net rips, so you'll need some rope to repair it.")
                chatNpc(
                    neutral,
                    "Repairing the net is difficult in the harsh conditions so you'll find it easier with a higher crafting level.",
                )
                chatPlayer(neutral, "Ah yes, got it.")
                chatNpc(neutral, "There's also a slight problem with leaks.")
                chatPlayer(neutral, "Don't say!")
                chatNpc(neutral, "Nothing some swamp paste won't fix...")
                chatNpc(neutral, "Also, bring a good axe and a hammer in case of Kraken attacks.")
                chatPlayer(neutral, "I thought I'd heard it all!")
                chatPlayer(neutral, "Right so I need lots of swamp paste and plenty of rope, an axe and a hammer. Thanks Murphy!")
                chatNpc(neutral, "If all else fails use a bailing bucket or three!")
            }
            else -> {
                chatPlayer(happy, "Yes, let's do it!")
                go = true
            }
        }
    }
    if (!go) return
    if (!returning && !inv.isFull()) {
        invAdd(inv, MurphyObjs.sextant, 1)
        startDialogue(npc) { objbox(MurphyObjs.sextant, "Murphy has given you a sextant.") }
    }
    openRewards()
}

/** "Could I help?": the transcript's warning about the net, leaks and the Kraken. */
private suspend fun Dialogue.couldIHelp() {
    chatPlayer(neutral, "Could I help?")
    chatNpc(
        neutral,
        "Well of course you can! I'll warn you though, the seas are merciless and without fishing experience you won't catch much.",
    )
    chatNpc(neutral, "You need a fishing level of 15 or above to catch any fish on the trawler.")
    chatNpc(neutral, "On occasions the net rips, so you'll need some rope to repair it.")
    chatNpc(neutral, "Repairing the net is difficult in the harsh conditions so you'll find it easier with a higher crafting level.")
    chatPlayer(neutral, "Right...ok.")
    chatNpc(neutral, "There's also a slight problem with leaks.")
    chatPlayer(shocked, "Leaks?!")
    chatNpc(neutral, "Nothing some swamp paste won't fix...")
    chatPlayer(confused, "Swamp paste?")
    chatNpc(neutral, "Also, there's the small matter of the Kraken.")
    chatPlayer(shocked, "You have got to be kidding me?")
    chatNpc(neutral, "Occupational hazard. I usually whack it with an axe a few time and fix the damage with hammer once it's gone.")
    chatNpc(neutral, "Oh, and one more thing... I hope you're a good swimmer?")
}

/** The "Could I help?" menu: true when the player agrees to go out. */
private suspend fun Dialogue.goOut(): Boolean {
    while (true) {
        val pick =
            choice3(
                "Actually, I think I'll leave it.",
                1,
                "I'll be fine, let's go.",
                2,
                "What's swamp paste?",
                3,
                title = "Select an Option",
            )
        when (pick) {
            1 -> {
                chatPlayer(neutral, "Actually, I think I'll leave it.")
                chatNpc(angry, "Bloomin' land lovers!!!")
                return false
            }
            2 -> {
                chatPlayer(happy, "I'll be fine, let's go.")
                chatNpc(happy, "Aye aye! Meet me on board the trawler. I just need to get a few things together.")
                return true
            }
            else -> {
                chatPlayer(neutral, "What's swamp paste?")
                chatNpc(neutral, "Swamp tar mixed with flour which is then heated over a fire.")
                chatPlayer(neutral, "Where can I find swamp tar?")
                chatNpc(neutral, "Unfortunately the only supply of swamp tar is in the swamps below Lumbridge.")
                return false
            }
        }
    }
}

private fun ProtectedAccess.owns(obj: ObjType): Boolean =
    invTotal(inv, obj) > 0 || invTotal(bank, obj) > 0 || invTotal(worn, obj) > 0

internal object MurphyObjs : ObjReferences() {
    val sextant = find("trail_sextant")
}
