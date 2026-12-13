package org.rsmod.content.bosses.voidwaker

import org.rsmod.api.config.refs.objs
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.events.CollectionLogObtained
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.shuffledBySeed
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Voidwaker (Wiki): its blade, hilt and gem drop from Callisto/Artio, Vet'ion/Calvar'ion and
 * Venenatis/Spindel, and only Madam Sikaro (Ferox Enclave Dungeon, down the tavern stairs) puts
 * them back together, for 500,000 coins. Using one piece on another gives the Wiki's refusal.
 * Dialogue: Transcript:Madam Sikaro. Not done: her "What are you doing with the money?" option
 * (needs a has-assembled flag).
 */
class MadamSikaro : PluginScript() {
    override fun ScriptContext.startup() {
        onOpNpc1(VoidwakerNpcs.sikaro) { talk(it.npc) }
        onOpNpcU(VoidwakerNpcs.sikaro) { usedOn(it.npc, it.objType) }
        val parts = VoidwakerObjs.parts
        for (a in parts.indices) {
            // Unordered: onOpHeldU serves both orders and refuses a reversed duplicate.
            for (b in a + 1 until parts.size) onOpHeldU(parts[a], parts[b]) { mes(SELF_ASSEMBLY) }
        }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        startDialogue(npc) {
            chatNpc(neutral, "Ah, greetings. What can I do for you?")
            menu()
        }
    }

    private suspend fun Dialogue.menu() {
        val parts = VoidwakerObjs.parts.count { access.invTotal(player.inv, it) > 0 }
        if (parts == 0) {
            when (choice3("Who are you?", 1, "What are you doing here?", 2, "Goodbye.", 3)) {
                1 -> whoAreYou()
                2 -> whatDoing()
                3 -> goodbye()
            }
            return
        }
        when (
            choice4(
                "Who are you?",
                1,
                "What are you doing here?",
                2,
                "I have this part that looks like it's from a weapon...",
                3,
                "Goodbye.",
                4,
            )
        ) {
            1 -> whoAreYou()
            2 -> whatDoing()
            3 -> if (parts < 3) onePart() else assemble()
            4 -> goodbye()
        }
    }

    private suspend fun Dialogue.whoAreYou() {
        chatPlayer(quiz, "Who are you?")
        chatNpc(neutral, "I'm Madam Sikaro.")
        chatPlayer(neutral, "...")
        chatNpc(neutral, "...")
        chatPlayer(confused, "...Is that it?")
        chatNpc(neutral, "Why shouldn't it be? You asked who I was, and I answered.")
        chatPlayer(neutral, "I was hoping to learn something about you, like what you were doing here...!")
        chatNpc(neutral, "Well, perhaps next time you'll ask a more direct question.")
    }

    private suspend fun Dialogue.whatDoing() {
        chatPlayer(quiz, "What are you doing here?")
        chatNpc(neutral, "Making a wizard hideout.")
        chatPlayer(confused, "A wizard... hideout?")
        chatNpc(
            happy,
            "A wizard hideout! You know how some wizards have their own towers? Think that but " +
                "underground.",
        )
        chatPlayer(quiz, "So why not just get a tower?")
        chatNpc(
            neutral,
            "Land price. Kingdoms want you to pay an extortionate amount of money to build on " +
                "'their' land, it turns out.",
        )
        chatPlayer(neutral, "So instead you ended up in the basement of a tavern.")
        chatNpc(
            neutral,
            "Yep. Camarst said I could have it as long as I don't hurt any of his customers too badly.",
        )
        chatNpc(neutral, "Not that I actually plan to hurt any of his customers.")
    }

    private suspend fun Dialogue.goodbye() {
        chatPlayer(neutral, "Goodbye.")
        chatNpc(neutral, "You walked up to me just to say goodbye? Ok, sure, goodbye.")
    }

    private suspend fun Dialogue.onePart() {
        chatPlayer(neutral, "I have this part that looks like it's from a weapon...")
        chatNpc(neutral, "Ah yes, that does look like a part of a particularly powerful weapon.")
        chatPlayer(quiz, "Can I do anything with it?")
        chatNpc(
            neutral,
            "You? Perhaps not, though if you could bring me all three pieces, I suspect I could " +
                "put it back together for you.",
        )
        chatNpc(
            neutral,
            "There should be a hilt, a blade and a conduit gemstone. Oh, and I'll want 500,000 " +
                "coins as payment as well. Good hunting!",
        )
        chatPlayer(quiz, "Do you know where I could find the other parts?")
        chatNpc(
            neutral,
            "I suspect the Wilderness would be a good place to start. There are monsters out " +
                "there that have grown immense over time.",
        )
        chatNpc(neutral, "Seeking out the strongest of them is where I'd start, anyway.")
    }

    private suspend fun Dialogue.assemble() {
        chatPlayer(
            neutral,
            "I have these parts of a weapon, do you think you could assemble it for me?",
        )
        chatNpc(
            neutral,
            "Hmm... yes, these are the parts of a particularly powerful weapon indeed. I can " +
                "reassemble it... for a fee, of course. 500,000 coins, no less.",
        )
        if (access.invTotal(player.inv, objs.coins) < FEE) {
            chatPlayer(sad, "I don't have that much on me...")
            chatNpc(neutral, "Well, if you come across some more, come find me again.")
            return
        }
        val yes =
            choice2("Yes", true, "No", false, title = "Have Madam Sikaro assemble the Voidwaker for 500,000 coins?")
        if (!yes) {
            chatPlayer(neutral, "Actually, I've changed my mind.")
            chatNpc(
                neutral,
                "Curious, you come to me with all of the parts and the coin, yet you change your " +
                    "mind at the last second.",
            )
            chatNpc(
                neutral,
                "I do rather get the feeling you're toying with me. Very well, I shall do my part " +
                    "in playing with you.",
            )
            shuffleInv()
            mesbox("You feel the contents of your inventory shift slightly.")
            chatNpc(neutral, "Now, do talk to me again if you'd like to proceed more sensibly.")
            return
        }
        if (!access.fuse()) return
        objbox(
            VoidwakerObjs.voidwaker,
            "Madam Sikaro takes the components off you and, in a flash of white light, fuses them " +
                "together to form the Voidwaker.",
        )
    }

    /** Takes the pieces and fee, gives the Voidwaker; re-checks after the dialogue's waits. */
    private fun ProtectedAccess.fuse(): Boolean {
        if (VoidwakerObjs.parts.any { invTotal(inv, it) == 0 }) return false
        if (invTotal(inv, objs.coins) < FEE) return false
        for (part in VoidwakerObjs.parts) invDel(inv, part, 1)
        invDel(inv, objs.coins, FEE)
        invAdd(inv, VoidwakerObjs.voidwaker, 1)
        publish(CollectionLogObtained(player, VoidwakerObjs.voidwaker.id))
        return true
    }

    /** "You feel the contents of your inventory shift slightly." */
    private fun Dialogue.shuffleInv() {
        val inv = player.inv
        val slots = (0 until inv.size).toList()
        val shuffled = slots.map { inv[it] }.shuffledBySeed(access.random.of(Int.MAX_VALUE).toLong())
        for (slot in slots) inv[slot] = shuffled[slot]
    }

    private suspend fun ProtectedAccess.usedOn(npc: Npc, obj: UnpackedObjType) {
        if (obj.id == VoidwakerObjs.voidwaker.id) {
            startDialogue(npc) { swordLore() }
            return
        }
        startDialogue(npc) { chatNpc(neutral, "No thank you, I'm currently on a diet.") }
    }

    private suspend fun Dialogue.swordLore() {
        chatPlayer(quiz, "So what exactly is this sword, anyway?")
        chatNpc(
            neutral,
            "Well, that largely depends on who you ask and when you ask it. The sword is not " +
                "unique, but many like it have been referenced in folktales.",
        )
        chatNpc(
            neutral,
            "Some tell of great and prideful warriors roaming the lands, cutting down all who " +
                "oppose them in great crashes of lightning.",
        )
        chatNpc(
            neutral,
            "Others tell of lovers, one bound by oath, the other free as the wind, cruely torn " +
                "apart by fate.",
        )
        chatNpc(
            neutral,
            "Others still tell of three great beasts that alone were powerful, but combined could " +
                "destroy Gielinor.",
        )
        chatPlayer(confused, "Are we still talking about the sword?")
        chatNpc(
            neutral,
            "Amazingly, yes. In all of these tales, the sword is there, potential shining through " +
                "the metal, thunder rolling in its wake.",
        )
        chatPlayer(quiz, "Are any of these tales... true?")
        chatNpc(
            neutral,
            "Oh, I'm sure there are elements of the truth buried in there, but folklore being what " +
                "it is, I'm inclined to not believe any of it.",
        )
        chatNpc(neutral, "Aside from the bit where it can summon lightning. It can absolutely do that.")
        chatPlayer(quiz, "What about the name? You called it Voidwaker?")
        chatNpc(
            neutral,
            "Well, in a lot of these tales, it's only ever reffered to as someone's sword. Like, " +
                "${player.displayName}'s sword.",
        )
        chatNpc(neutral, "So, I chose a name for it.")
        chatPlayer(quiz, "And you chose... Voidwaker? Why?")
        chatNpc(
            neutral,
            "There are multiple reasons. I suppose you could say the sword is so powerful that it " +
                "leaves a void in its wake.",
        )
        chatPlayer(neutral, "That makes sense.")
    }

    private companion object {
        const val FEE = 500_000
        const val SELF_ASSEMBLY = "You don't think you have the skills to reassemble this weapon yourself."
    }
}

internal object VoidwakerNpcs : NpcReferences() {
    val sikaro = find("wbr_voidwakermaker")
}

internal object VoidwakerObjs : ObjReferences() {
    val hilt = find("wbr_voidwaker_hilt")
    val blade = find("wbr_voidwaker_blade")
    val gem = find("wbr_voidwaker_gem")
    val voidwaker = find("voidwaker")
    val parts = listOf(blade, hilt, gem)
}
