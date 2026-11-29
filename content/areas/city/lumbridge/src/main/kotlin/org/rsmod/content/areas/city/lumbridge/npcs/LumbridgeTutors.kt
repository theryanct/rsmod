package org.rsmod.content.areas.city.lumbridge.npcs

import jakarta.inject.Inject
import org.rsmod.api.config.refs.content
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.invtx.invAdd
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.shops.Shops
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.other.skillcapes.skillcapeOption
import org.rsmod.content.other.skillcapes.skillcapeTalk
import org.rsmod.content.areas.city.lumbridge.configs.lumbridge_invs
import org.rsmod.content.areas.city.lumbridge.configs.lumbridge_npcs
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Lumbridge skill tutors as renamed by the 3 Nov 2026 "Lumbridge Tidy-Up": Finlay (was the
 * Fishing tutor), Monlum (Mining tutor), Wilfred (Woodsman tutor), Feoras (Smithing apprentice)
 * and Cadmus (Crafting tutor). Dialogue follows the OSRS Wiki transcripts' standard dialogue.
 * Feoras's Trade op is the generic shops' (shops.tsv "Lumbridge Blacksmith").
 */
class LumbridgeTutors
@Inject
constructor(private val shops: Shops, private val objTypes: ObjTypeList) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpNpc1(lumbridge_npcs.finlay) { startDialogue(it.npc) { finlay() } }
        onOpNpc1(lumbridge_npcs.monlum) { startDialogue(it.npc) { monlum() } }
        onOpNpc1(lumbridge_npcs.wilfred) { startDialogue(it.npc) { wilfred() } }
        onOpNpc1(lumbridge_npcs.feoras) { startDialogue(it.npc) { feoras(it.npc) } }
        onOpNpc1(lumbridge_npcs.cadmus) { startDialogue(it.npc) { cadmus() } }
    }

    private fun Dialogue.carries(obj: ObjType): Boolean =
        obj in player.inv || obj in player.worn

    /* Finlay */

    private suspend fun Dialogue.finlay() {
        chatNpc(happy, "Ahoy there. It be a nice day for fishing.")
        finlayMenu()
    }

    private suspend fun Dialogue.finlayMenu() {
        val choice =
            choice3(
                "Could you give me some advice on catching fish?",
                1,
                "Do you have any fishing tools I could have?",
                2,
                "I'd better get going.",
                3,
            )
        when (choice) {
            1 -> {
                chatPlayer(quiz, "Could you give me some advice on catching fish?")
                chatNpc(happy, "Arrr! It be a fine hobby, and a useful craft to boot. Aye, me parrot concurs.")
                chatPlayer(confused, "What parrot?")
                chatNpc(happy, "Me parrot Percy on me shoulder!")
                chatPlayer(confused, "Okay... sure... A parrot, on your shoulder.")
                chatNpc(
                    neutral,
                    "Arrr! Anyway, if ye' be wantin' to fish, just grab some suitable gear and " +
                        "head to the water. You'll be findin' fishing spots in seas and rivers alike.",
                )
                chatNpc(
                    neutral,
                    "Take these spots here. Ye' can be usin' a small net to catch shrimps, or " +
                        "sometimes anchovies. Other spots though might be havin' different fish, " +
                        "and needin' different tools to catch 'em.",
                )
                mesbox(
                    "Fish can be caught at various fishing spots, provided you have the suitable " +
                        "equipment. To find a fishing spot, just look for the relevant icon on your map."
                )
                chatNpc(
                    neutral,
                    "Now, a little warning for ye' to consider: some fish be a bit tricker to " +
                        "catch than others. If ye' ain't skilled enough, then ye' won't be havin' " +
                        "any luck.",
                )
                chatNpc(
                    happy,
                    "Anyway, I could be goin' on, but I'd just end up borin' ye'. Best thing to " +
                        "do is get out there and start fishin'. You'll quickly start learnin' more.",
                )
                mesbox("To learn more about Fishing, see the guide for it in the Skills panel.")
                chatPlayer(happy, "Thanks!")
                chatNpc(happy, "Arrr! Don't mention it.")
                finlayMenu()
            }
            2 -> {
                chatPlayer(quiz, "Do you have any fishing tools I could have?")
                if (carries(tutor_objs.small_fishing_net)) {
                    chatNpc(
                        neutral,
                        "Arrr! The only thing I be havin' is a small net, but it looks like you " +
                            "already have one.",
                    )
                    chatPlayer(neutral, "Ah, I do indeed.")
                } else {
                    chatNpc(happy, "Arrr! The only thing I be havin' is a small net, but you're welcome to it.")
                    if (!give(tutor_objs.small_fishing_net)) return
                    objbox(tutor_objs.small_fishing_net, "Finlay gives you a small net.")
                    chatPlayer(happy, "Thanks!")
                    chatNpc(happy, "Arrr! Happy to have been of help.")
                }
                finlayMenu()
            }
            3 -> chatPlayer(neutral, "I'd better get going.")
        }
    }

    /* Monlum */

    private suspend fun Dialogue.monlum() {
        chatNpc(happy, "Alright there. Here for some mining?")
        monlumMenu()
    }

    private suspend fun Dialogue.monlumMenu() {
        val choice =
            choice3(
                "Could you give me some mining advice?",
                1,
                "Do you have a pickaxe I could have?",
                2,
                "I'd better be off.",
                3,
            )
        when (choice) {
            1 -> {
                chatPlayer(quiz, "Could you give me some mining advice?")
                chatNpc(
                    happy,
                    "Aye! To get mining, just grab yourself a pickaxe and find some suitable " +
                        "rocks. There are lots of different types. Here for example we've got tin " +
                        "and copper rocks.",
                )
                mesbox(
                    "Rocks can be mined at mining sites, provided you have a pickaxe. To find a " +
                        "mining site, just look for the relevant icon on your map."
                )
                chatNpc(
                    neutral,
                    "Both tin and copper are pretty common, but there are plenty of rarer rocks " +
                        "out there as well. In most cases, the rarer ones will take a bit more " +
                        "skill to mine.",
                )
                chatNpc(
                    neutral,
                    "Not really much else to it, to be honest. Get some practice in though, and " +
                        "I'm sure you'll pick up and extra thing or two.",
                )
                mesbox("To learn more about Mining, see the guide for it in the Skills panel.")
                chatPlayer(happy, "Thanks!")
                monlumMenu()
            }
            2 -> {
                chatPlayer(quiz, "Do you have a pickaxe I could have?")
                if (hasPickaxe()) {
                    chatNpc(
                        neutral,
                        "Aye, I do have one spare, but it doesn't look like you need it, given " +
                            "you already have one on you.",
                    )
                    chatPlayer(neutral, "Oh, so I do.")
                } else {
                    chatNpc(happy, "Aye, I do have one spare.")
                    if (!give(objs.bronze_pickaxe)) return
                    objbox(objs.bronze_pickaxe, "Monlum gives you a bronze pickaxe.")
                    chatPlayer(happy, "Thanks!")
                    chatNpc(happy, "No problem.")
                }
                monlumMenu()
            }
            3 -> chatPlayer(neutral, "I'd better be off.")
        }
    }

    private fun Dialogue.hasPickaxe(): Boolean =
        player.inv.any { it != null && isPickaxe(it) } || player.worn.any { it != null && isPickaxe(it) }

    private fun isPickaxe(obj: InvObj): Boolean =
        objTypes[obj].internalName?.contains(PICKAXE) == true

    /* Wilfred */

    private suspend fun Dialogue.wilfred() {
        chatNpc(happy, "Hello there. Here to chop some trees? The wood is great for making fires.")
        wilfredMenu()
    }

    private suspend fun Dialogue.wilfredMenu() {
        // Wiki: "What is that cape you're wearing?" below 99 Woodcutting, "About that cape you're
        // wearing..." at 99 (skillcapes module: the transcript talk and the 99,000 coin sale).
        val cape = skillcapeOption(player, stats.woodcutting)
        val choice =
            if (cape == null) {
                choice4(
                    "Could you give me some advice on chopping trees?",
                    1,
                    "Could you give me some advice on lighting fires?",
                    2,
                    "Do you have any tools I could have?",
                    3,
                    "I'd better be off.",
                    4,
                )
            } else {
                choice5(
                    "Could you give me some advice on chopping trees?",
                    1,
                    "Could you give me some advice on lighting fires?",
                    2,
                    "Do you have any tools I could have?",
                    3,
                    cape,
                    5,
                    "I'd better be off.",
                    4,
                )
            }
        when (choice) {
            5 -> {
                // The master's talk says the player's line itself.
                skillcapeTalk(stats.woodcutting)
                wilfredMenu()
            }
            1 -> {
                chatPlayer(quiz, "Could you give me some advice on chopping trees?")
                chatNpc(
                    happy,
                    "Of course! It's nice and simple. All you need is an axe. Once you have one, " +
                        "just begin chopping a tree of your choice, and enjoy a plentiful supply " +
                        "of logs.",
                )
                chatNpc(
                    neutral,
                    "On the topic of those logs, the kind you'll get will unsurprisingly depend on " +
                        "the tree you chop. Alongside the common tree, there are oak trees, willow " +
                        "trees and yew trees, just to name a few.",
                )
                chatNpc(
                    neutral,
                    "Some are much rarer than others, and what you'll typically find is that the " +
                        "rarer the tree, the more expertise you need to chop it.",
                )
                mesbox(
                    "You can chop trees all over the world, provided you have an axe. You'll " +
                        "rarely have trouble finding a common tree, but to find rarer trees, look " +
                        "for the relevant icon on your map."
                )
                chatPlayer(quiz, "And that's it?")
                chatNpc(
                    happy,
                    "Pretty much! You'll definitely pick up a few extra bits as you become more " +
                        "experienced, but on the whole, it really is nice and simple.",
                )
                mesbox("To learn more about Woodcutting, see the guide for it in the Skills panel.")
                wilfredMenu()
            }
            2 -> {
                chatPlayer(quiz, "Could you give me some advice on lighting fires?")
                chatNpc(
                    happy,
                    "Absolutely! All you need is a tinderbox and some logs. You can get the logs " +
                        "by buying them or by chopping them yourself. Most logs can be burned, but " +
                        "rarer logs do require a bit more skill to light.",
                )
                chatNpc(
                    neutral,
                    "Other than that, there isn't much advice to give! No doubt you'll end up " +
                        "learning a few extra useful bits over time, but the art of firemaking is " +
                        "very much a nice and straightforward one.",
                )
                mesbox("To learn more about Firemaking, see the guide for it in the Skills panel.")
                wilfredMenu()
            }
            3 -> {
                chatPlayer(quiz, "Do you have any tools I could have?")
                wilfredTools()
                wilfredMenu()
            }
            4 -> {
                chatPlayer(neutral, "I'd better be off.")
                chatNpc(happy, "Until next time.")
            }
        }
    }

    private suspend fun Dialogue.wilfredTools() {
        val hasAxe = content.woodcutting_axe in player.inv || content.woodcutting_axe in player.worn
        val hasTinderbox = objs.tinderbox in player.inv
        when {
            hasAxe && hasTinderbox ->
                chatNpc(
                    neutral,
                    "I do, but it looks like you already have both an axe and a tinderbox. " +
                        "They're the only tools I have on me.",
                )
            hasAxe -> {
                chatNpc(
                    neutral,
                    "Well, I can see you have an axe already, but I can give you a tinderbox to " +
                        "go with it.",
                )
                if (offerOne()) giveTool(objs.tinderbox, "Wilfred gives you a tinderbox.")
            }
            hasTinderbox -> {
                chatNpc(
                    neutral,
                    "Well, I can see you have a tinderbox already, but I can give you an axe to " +
                        "go with it.",
                )
                if (offerOne()) giveTool(objs.bronze_axe, "Wilfred gives you a bronze axe.")
            }
            else -> {
                chatNpc(happy, "I do indeed. Would you like an axe, a tinderbox, or both?")
                val choice =
                    choice4(
                        "An axe please.",
                        1,
                        "A tinderbox please.",
                        2,
                        "Both please.",
                        3,
                        "Actually, I don't want either.",
                        4,
                    )
                when (choice) {
                    1 -> {
                        chatPlayer(happy, "An axe please.")
                        giveTool(objs.bronze_axe, "Wilfred gives you a bronze axe.")
                    }
                    2 -> {
                        chatPlayer(happy, "A tinderbox please.")
                        giveTool(objs.tinderbox, "Wilfred gives you a tinderbox.")
                    }
                    3 -> {
                        chatPlayer(happy, "Both please.")
                        if (player.inv.freeSpace() < 2) {
                            mesbox("You don't have enough inventory space.")
                            return
                        }
                        player.invAdd(player.inv, objs.bronze_axe)
                        player.invAdd(player.inv, objs.tinderbox)
                        objbox(objs.bronze_axe, "Wilfred gives you a bronze axe and a tinderbox.")
                        chatPlayer(happy, "Thanks!")
                        chatNpc(happy, "Don't mention it.")
                    }
                    4 -> {
                        chatPlayer(neutral, "Actually, I don't want either.")
                        chatNpc(neutral, "Fair enough.")
                    }
                }
            }
        }
    }

    private suspend fun Dialogue.offerOne(): Boolean {
        val yes = choice2("Yes please.", true, "No thanks.", false)
        if (yes) {
            chatPlayer(happy, "Yes please.")
        } else {
            chatPlayer(neutral, "No thanks.")
            chatNpc(neutral, "Fair enough.")
        }
        return yes
    }

    private suspend fun Dialogue.giveTool(obj: ObjType, text: String) {
        if (!give(obj)) return
        objbox(obj, text)
        chatPlayer(happy, "Thanks!")
        chatNpc(happy, "Don't mention it.")
    }

    /* Feoras */

    private suspend fun Dialogue.feoras(npc: Npc) {
        chatNpc(happy, "Hello there. What can I do for you?")
        feorasMenu(npc)
    }

    private suspend fun Dialogue.feorasMenu(npc: Npc) {
        val choice =
            choice4(
                "What do you have for sale?",
                1,
                "Could you give me some smithing advice?",
                2,
                "Could I have a hammer?",
                3,
                "Nothing, thanks.",
                4,
            )
        when (choice) {
            1 -> {
                chatPlayer(quiz, "What do you have for sale?")
                chatNpc(
                    happy,
                    "Not much compared to the bigger shops up in Varrock, but maybe something will " +
                        "still take your fancy. Why don't you take a look?",
                )
                shops.open(player, npc, "Lumbridge Blacksmith", lumbridge_invs.lumbridge_blacksmith)
            }
            2 -> {
                feorasAdvice()
                feorasMenu(npc)
            }
            3 -> {
                chatPlayer(quiz, "Could I have a hammer?")
                if (player.inv.isFull()) {
                    chatNpc(
                        neutral,
                        "Well, I do have one spare, but it doesn't look like you have room to carry it.",
                    )
                    return
                }
                chatNpc(happy, "Yes, I have a spare one here.")
                give(objs.hammer)
            }
            4 -> {
                chatPlayer(neutral, "Nothing, thanks.")
                chatNpc(neutral, "Fair enough.")
            }
        }
    }

    private suspend fun Dialogue.feorasAdvice() {
        chatPlayer(quiz, "Could you give me some smithing advice?")
        chatNpc(
            happy,
            "Absolutely! Smithing is the art of making weapons and armour from metal. While you " +
                "can always buy the equipment you need from shops like mine, it's often " +
                "beneficial to know how to make your own.",
        )
        chatNpc(
            neutral,
            "Now, to get started, you're going to want to get yourself some ore. You can either " +
                "buy it or mine it yourself. If you do decide to mine it, the mine south of " +
                "Lumbridge is a good place to start.",
        )
        mesbox(
            "Ores can be mined at mining sites, provided you have a pickaxe. To find a mining " +
                "site, just look for the relevant icon on your map."
        )
        chatNpc(neutral, "Once you have some ore, you'll want to use a furnace, like this one here, to smelt it into bars.")
        mesbox(
            "Ores can be smelted into bars at a furnace. To find a furnace, just look for the " +
                "relevant icon on your map."
        )
        chatNpc(
            neutral,
            "Once you've got your bars, you can then smith them into weapons and armour. To do so, " +
                "just take a hammer and the bars to an anvil.",
        )
        mesbox(
            "Metal bars can be smithed into weapons and armour at an anvil, provided you have a " +
                "hammer. To find an anvil, just look for the relevant icon on your map."
        )
        chatNpc(
            neutral,
            "Feel free to use my furnace or anvil any time you like. I should warn you though, my " +
                "anvil is getting a bit old. I've found it's only good enough for smithing with " +
                "bronze these days.",
        )
        chatNpc(
            neutral,
            "If you want to work with any other kind of metal, you'll need to find a better " +
                "anvil. That shouldn't be too hard. For example, I know Varrock has plenty.",
        )
        chatNpc(
            happy,
            "Anyway, I think that covers everything you need to get started, though I'm sure " +
                "you'll end up learning plenty more as you progress.",
        )
        mesbox("To learn more about Smithing, see the guide for it in the Skills panel.")
        chatPlayer(happy, "Great! Thanks for the help.")
        chatNpc(happy, "Don't mention it. Now, is there anything else I can do for you?")
    }

    /* Cadmus */

    private suspend fun Dialogue.cadmus() {
        chatPlayer(neutral, "Hello.")
        chatNpc(happy, "Hello there! Anything I can do for you?")
        val choice =
            choice3(
                "What do you do here?",
                1,
                "Is there any advice you could give me?",
                2,
                "I'm good, thanks.",
                3,
            )
        when (choice) {
            1 -> {
                chatPlayer(quiz, "What do you do here?")
                chatNpc(
                    neutral,
                    "Well, I'm the steward here at Lumbridge Castle. It's my job to make sure the " +
                        "Duke has everything he needs to keep things running smoothly.",
                )
                chatPlayer(quiz, "What does that entail?")
                chatNpc(
                    neutral,
                    "It can be anything really. Common examples including sorting out any repair " +
                        "work that needs doing on the castle itself, or indeed to any of the " +
                        "Duke's belongings.",
                )
                chatPlayer(happy, "You must be quite the handyman then?")
                chatNpc(happy, "Well, I suppose I have ended up learning a bit about crafting as part of this job.")
                val tips =
                    choice2(
                        "In that case, could you give me some crafting tips?",
                        true,
                        "I'd best be off.",
                        false,
                    )
                if (tips) {
                    chatPlayer(quiz, "In that case, could you give me some crafting tips?")
                    chatNpc(happy, "Of course!")
                    cadmusAdvice()
                } else {
                    chatPlayer(neutral, "I'd best be off.")
                    chatNpc(neutral, "Very well.")
                }
            }
            2 -> {
                chatPlayer(quiz, "Is there any advice you could give me?")
                chatNpc(happy, "Well, I do know a bit about crafting. I'm sure I can teach you a thing or two...")
                cadmusAdvice()
            }
            3 -> {
                chatPlayer(neutral, "I'm good, thanks.")
                chatNpc(neutral, "Very well.")
            }
        }
    }

    private suspend fun Dialogue.cadmusAdvice() {
        chatNpc(
            neutral,
            "Now, the first thing to know is that crafting is a bit of a catch-all term. When it " +
                "comes to making things, you often have dedicated professions like smithing.",
        )
        chatNpc(
            neutral,
            "Spinning yarn is normally the best place to get started. It's nice and simple. Simply " +
                "bring the relevant material to a spinning wheel like the one I have here, and " +
                "away you go.",
        )
        chatPlayer(quiz, "What sort of materials should I use?")
        chatNpc(neutral, "There are quite a few, but the main thing I use my spinning wheel for is to make balls of wool.")
        mesbox(
            "Various materials can be spun into yarn or string using a spinning wheel. To find a " +
                "spinning wheel, just look for the relevant icon on your map."
        )
        chatNpc(
            happy,
            "As I say, spinning yarn is just one of the many things you can do when it comes to " +
                "crafting. I can't help too much with the others, but in time, I'm sure you'll " +
                "end up learning more yourself.",
        )
        mesbox("To learn more about Crafting, see the guide for it in the Skills panel.")
    }

    /* Shared */

    private suspend fun Dialogue.give(obj: ObjType): Boolean {
        val add = player.invAdd(player.inv, obj)
        if (!add.success) mesbox("You don't have enough inventory space.")
        return add.success
    }

    private suspend fun ProtectedAccess.startDialogue(npc: Npc, block: suspend Dialogue.() -> Unit) {
        startDialogue(npc) { block() }
    }

    private companion object {
        const val PICKAXE = "pickaxe"
    }
}

internal typealias tutor_objs = LumbridgeTutorObjs

internal object LumbridgeTutorObjs : ObjReferences() {
    val small_fishing_net = find("net")
}
