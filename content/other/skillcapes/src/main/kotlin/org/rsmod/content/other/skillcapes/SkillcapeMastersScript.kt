package org.rsmod.content.other.skillcapes

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpNpc1
import org.rsmod.content.other.skillcapes.SkillcapeMasters.ajjat99Greeting
import org.rsmod.content.other.skillcapes.SkillcapeMasters.masterCrafterHood
import org.rsmod.content.other.skillcapes.SkillcapeMasters.sloane99Greeting
import org.rsmod.content.other.skillcapes.SkillcapeSale.has99
import org.rsmod.content.other.skillcapes.SkillcapeSale.ownsCape
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Talk-to for the skill masters nothing else handles (OSRS Wiki Transcript:<master>, standard
 * dialogue): their own menu with the skillcape option from [SkillcapeMasters]. Options that need
 * systems this server doesn't have yet (Warriors' Guild token claims, Tafani's healing, house
 * relocation, hunter kits) are left out rather than faked.
 *
 * Masters whose Talk-to another script owns call [skillcapeTalk] from that script instead
 * (Captain Harlan, Thurgo, Martin, Kaqemeex: quests; Cap'n Izzy: agility; Duradel: slayer;
 * Wilfred: Lumbridge). Capes sold from Trade shops (Ranged, Magic, Runecraft, Fletching, Thieving)
 * go through the shop's own 99 check.
 */
class SkillcapeMastersScript @Inject constructor(private val npcTypes: NpcTypeList) : PluginScript() {
    override fun ScriptContext.startup() {
        talk(SkillcapeNpcs.ajjat) { ajjat() }
        talk(SkillcapeNpcs.sloane) { sloane() }
        talk(SkillcapeNpcs.tafani) { tafani() }
        talk(SkillcapeNpcs.brother_jered) { jered() }
        talk(SkillcapeNpcs.head_chef) { headChef() }
        talk(SkillcapeNpcs.master_fisher) { masterFisher() }
        talk(SkillcapeNpcs.ignatius_vulcan) { ignatius() }
        talk(SkillcapeNpcs.master_crafter) { masterCrafter() }
        talk(SkillcapeNpcs.gadrin) { gadrin() }
        talk(SkillcapeNpcs.hunting_expert) { huntingExpert() }
        talk(SkillcapeNpcs.alwyn) { alwyn() }
        talk(SkillcapeNpcs.brass_hand_harry) { harry() }
    }

    /**
     * Binds op1 (Talk-to; or, for an op-less multinpc base such as Sloane's, the op its visible
     * child shows there), unless another script already did.
     */
    private fun ScriptContext.talk(npc: NpcType, conversation: suspend Dialogue.() -> Unit) {
        val op1 = npcTypes[npc].op.getOrNull(0)
        check(op1 == null || op1.equals("Talk-to", ignoreCase = true)) {
            "Skillcape master ${npc.internalName}: op1 is '$op1', not Talk-to"
        }
        if (isNpcOpBound(npc, 1)) return
        onOpNpc1(npc) { startDialogue(it.npc) { conversation() } }
    }

    private fun Dialogue.label(skill: StatType): String =
        skillcapeOption(player, skill) ?: error("No skillcape master for ${skill.internalName}")

    private suspend fun Dialogue.p(text: String) = chatPlayer(neutral, text)

    private suspend fun Dialogue.n(text: String) = chatNpc(neutral, text)

    /* Ajjat (Transcript:Ajjat). Menus marked {{tact|initial}} return to his options. */

    private suspend fun Dialogue.ajjat() {
        val skill = stats.attack
        chatNpc(
            happy,
            "Greetings, fellow warrior. I am Ajjat, former black knight and now training officer " +
                "here in the warrior guild.",
        )
        if (has99(player, skill)) ajjat99Greeting()
        while (true) {
            val picked =
                choice4(
                    label(skill),
                    1,
                    "Black Knight? Why are you here?",
                    2,
                    "What's the Dummy Room all about?",
                    3,
                    "Bye!",
                    4,
                )
            when (picked) {
                1 -> {
                    skillcapeTalk(skill)
                    if (has99(player, skill)) return
                }
                2 -> {
                    p("Black Knight? Why are you here?")
                    n(
                        "Indeed I was, however their... methods... did not match with my ideals.. so " +
                            "I left. Harrallak, recognising my talent as a warrior, took me in and " +
                            "offered me a job here."
                    )
                    p("Hmm... well if Harrallak trusts you, I guess I can.")
                }
                3 -> {
                    p("What's the Dummy Room all about?")
                    n(
                        "Ahh yes, the dummies. Another ingenious invention of the noble Dwarf " +
                            "Gamfred. They're mechanical you see and pop up out of the floor. You have " +
                            "to hit them with the correct attack mode before they disappear again."
                    )
                    p("So how do I tell which one is which?")
                    n(
                        "There are two different ways. One indication is their colour, the other is " +
                            "the pose and weapons they are holding, for instance, the one holding " +
                            "daggers you will need to hit with a piercing attack."
                    )
                    n("In the room you will find a poster on the wall which can help you recognise each different dummy.")
                    p("That sounds ingenious!")
                    n(
                        "Indeed, you may find that you need several weapons to be successful 100% of " +
                            "the time, but keep trying. The weapons shop upstairs may help you there."
                    )
                }
                else -> {
                    p("Bye!")
                    n("Farewell warrior. Stay away from the dark side.")
                    return
                }
            }
        }
    }

    /* Sloane (Transcript:Sloane). */

    private suspend fun Dialogue.sloane() {
        val skill = stats.strength
        n("Ahhh, hello there, ${player.displayName}.")
        if (has99(player, skill)) sloane99Greeting()
        while (true) {
            val picked =
                choice4(label(skill), 1, "What can I do here?", 2, "That's a big axe!", 3, "Bye!", 4)
            when (picked) {
                1 -> {
                    skillcapeTalk(skill)
                    if (has99(player, skill)) return
                }
                2 -> {
                    p("What can I do here?")
                    n(
                        "Ahh, the shot put is a great test of strength and can be quite rewarding. " +
                            "Mind you do it properly though, you might want to dust your hands with " +
                            "some powdery substance first. It'll give better grip."
                    )
                    p("I'll remember that. What should I use?")
                    n("I personally prefer ground ashes, it makes a nice fine powder and gives some really good grip.")
                    p("Ok, what else?")
                    n(
                        "Basically you'll need to go in there, make sure you've got nothing " +
                            "cluttering up your hands, pick up a shot and throw it.... depending upon " +
                            "your technique, you can get quite long throws."
                    )
                    p("What was your best?")
                    n("Ahh that would be telling...")
                }
                3 -> {
                    p("That's a big axe!")
                    n("Yes indeed it is. Have to be mighty strong to wield it too.")
                    p("But you don't look that strong!")
                    n(
                        "Maybe, maybe not, but I still had to beat a Barbarian to get it. Mind you, " +
                            "usually they don't part with them. This was an unusual circumstance."
                    )
                    p("Oh?")
                    n(
                        "I bet him he couldn't catch a squirrel whilst still holding his axe but " +
                            "that I could... and that if I won I'd get his axe."
                    )
                    p("What happened?")
                    n(
                        "He went running after the squirrel... nearly caught it too... it shot up a " +
                            "tree and he tried to climb up it, only got a bit tangled up with his axe " +
                            "cause he couldn't hang on to it at the same time... he fell out of the " +
                            "tree and it"
                    )
                    n("was my turn....")
                    n(
                        "I simply went and chopped the tree down with this big old axe, still " +
                            "holding it. The squirrel was so petrified it simply jumped straight out of " +
                            "the tree onto me, I won the axe and let the poor creature go!"
                    )
                    p("I sense a moral in there somewhere.")
                    n("Aye indeed. Brawn isn't all you need to wield a big axe, brains are required too!")
                }
                else -> {
                    p("Bye!")
                    n("Be well, warrior ${player.displayName}.")
                    return
                }
            }
        }
    }

    /* Surgeon General Tafani (Transcript:Surgeon General Tafani). */

    private suspend fun Dialogue.tafani() {
        val skill = stats.hitpoints
        p("Hi!")
        n("Hi. How can I help?")
        val picked =
            choice3("Do you see a lot of injured fighters?", 1, "Do you come here often?", 2, label(skill), 3)
        when (picked) {
            1 -> {
                p("Do you see a lot of injured fighters?")
                n(
                    "Yes I do. Thankfully we can cope with almost anything. Jaraah really is a " +
                        "wonderful surgeon, his methods are a little unorthodox but he gets the job done."
                )
                n("I shouldn't tell you this but his nickname is 'The Butcher'.")
                p("That's reassuring.")
            }
            2 -> {
                p("Do you come here often?")
                n("I work here, so yes!")
                chatNpc(laugh, "You're silly!")
            }
            else -> skillcapeTalk(skill)
        }
    }

    /* Brother Jered (Transcript:Brother Jered). */

    private suspend fun Dialogue.jered() {
        val skill = stats.prayer
        val picked = choice2(label(skill), 1, "Praise be to Saradomin!", 2)
        if (picked == 1) {
            skillcapeTalk(skill)
            return
        }
        p("Praise be to Saradomin!")
        chatNpc(happy, "Yes! Praise he who brings life to this world.")
    }

    /* Head chef (Transcript:Head chef). */

    private suspend fun Dialogue.headChef() {
        val skill = stats.cooking
        if (!has99(player, skill)) {
            n(
                "Hello, welcome to the Cooking Guild. Only accomplished chefs and cooks are allowed " +
                    "in here. Feel free to use any of our facilities."
            )
            val cape = choice2(label(skill), true, "Thanks, bye.", false)
            if (cape) skillcapeTalk(skill) else p("Thanks, bye.")
            return
        }
        n(
            "Hello, welcome to the Cooking Guild. It's always great to have such an accomplished " +
                "chef visit us. Say, would you be interested in a Skillcape of Cooking? They're only " +
                "available to master chefs."
        )
        val yes = choice2("No thanks.", false, label(skill), true)
        if (yes) {
            skillcapeTalk(skill)
            return
        }
        p("No thanks.")
        n("Okay, come back to me if you change your mind.")
    }

    /* Master fisher (Transcript:Master fisher). */

    private suspend fun Dialogue.masterFisher() {
        val skill = stats.fishing
        if (player.statBase(skill) < GUILD_FISHING) {
            n("Hello, I'm afraid only the top fishers are allowed to use our premier fishing facilities.")
            return
        }
        n("Hello, welcome to the fishing guild.  Please feel free to make use of any of our facilities.")
        val yes = choice2("Yes", true, "No", false, title = "Would you like to ask about his Skillcape of Fishing?")
        if (yes) skillcapeTalk(skill)
    }

    /* Ignatius Vulcan (Transcript:Ignatius Vulcan). */

    private suspend fun Dialogue.ignatius() {
        val skill = stats.firemaking
        n("Can I help you at all?")
        when (choice3("Who are you?", 1, label(skill), 2, "No, thanks.", 3)) {
            1 -> {
                p("Who are you?")
                n(
                    "My name is Ignatius Vulcan. Once I was - like you - an adventurer, but that was " +
                        "before I realised the beauty and power of flame! Just look at this..."
                )
                // The Wiki's fire-lighting animation and the player's "Yeeouch!" overhead are not
                // reproduced.
                n(
                    "Stare into the flame and witness the purity and power of fire! As my attraction " +
                        "to flame grew, so did my skills at firelighting. I began to neglect my combat " +
                        "skills, my Mining skills and my questing. Who needs such"
                )
                n(
                    "mundane skills when one can harness the power of fire? After years of practice " +
                        "I am now the acknowledged Master of Flame! Everything must be purified by fire!"
                )
                p("Okaaaay! Err, I'll be going now. Umm, get better soon.")
            }
            2 -> skillcapeTalk(skill)
            else -> {
                p("No, thanks.")
                n("Okay, keep the fire burning.")
            }
        }
    }

    /* Master Crafter (Transcript:Master Crafter). */

    private suspend fun Dialogue.masterCrafter() {
        val skill = stats.crafting
        n(
            "Hello, and welcome to the Crafting Guild. Accomplished crafters from all over the land " +
                "come here to use our top notch workshops."
        )
        if (!has99(player, skill)) {
            val yes = choice2("Yes.", true, "No.", false, title = "Would you like to ask about a Skillcape of Crafting?")
            if (yes) skillcapeTalk(skill)
            return
        }
        if (ownsCape(skill) && !choice2("Skillcape", true, "Hood", false)) {
            masterCrafterHood()
            return
        }
        skillcapeTalk(skill)
    }

    /* Gadrin (Transcript:Gadrin). */

    private suspend fun Dialogue.gadrin() {
        val skill = stats.mining
        n(
            "Welcome to the Mining Guild. My name's Gadrin and I'm the Guildmaster. Can I help you " +
                "with anything?"
        )
        var picked =
            choice4(
                "What have you got in the guild?",
                1,
                "What do you dwarves do with the ore you mine?",
                2,
                label(skill),
                3,
                "No thanks, I'm fine.",
                4,
            )
        while (true) {
            when (picked) {
                1 -> {
                    n(
                        "All sorts of things! There's plenty of coal rocks along with some iron, " +
                            "mithril and adamantite as well."
                    )
                    n(
                        "Deeper in the guild you'll find even more rocks including some runite! The " +
                            "best bit though is our amethyst mine, the only one in the land!"
                    )
                    n("There's no better mining site anywhere!")
                    picked = choice2("What do you dwarves do with the ore you mine?", 2, "No thanks, I'm fine.", 4)
                }
                2 -> {
                    p("What do you dwarves do with the ore you mine?")
                    n(
                        "What do you think? We smelt it into bars, smith the metal to make armour and " +
                            "weapons, then we exchange them for goods and services."
                    )
                    p("I don't see many dwarves selling armour or weapons here.")
                    n(
                        "No, this is only a mining outpost. We dwarves don't much like to settle in " +
                            "human cities. Most of the ore is carted off to Keldagrim, the great dwarven " +
                            "city. They've got a special blast furnace up there - it makes"
                    )
                    n(
                        "smelting the ore so much easier. There are plenty of dwarven traders working " +
                            "in Keldagrim. Anyway, can I help you with anything else?"
                    )
                    picked = choice2("What have you got in the guild?", 1, "No thanks, I'm fine.", 4)
                }
                3 -> {
                    skillcapeTalk(skill)
                    return
                }
                else -> {
                    p("No thanks, I'm fine.")
                    return
                }
            }
        }
    }

    /* Hunting expert, Feldip Hills (Transcript:Hunting expert). */

    private suspend fun Dialogue.huntingExpert() {
        val skill = stats.hunter
        if (has99(player, skill)) {
            val cape =
                choice2("Skillcape of Hunter.", true, "Hunting.", false, title = "What would you like to talk about?")
            if (cape) {
                skillcapeTalk(skill)
                return
            }
        }
        n(
            "Whoah there, stranger, careful where you're walking. I almost clobbered you there; " +
                "thought you were a larupia or something."
        )
        val picked =
            if (has99(player, skill)) {
                choice3(
                    "What are you doing here?",
                    1,
                    "What's a larupia?",
                    2,
                    "Ahh, leave me alone you crazy killing person.",
                    4,
                )
            } else {
                choice4(
                    "What are you doing here?",
                    1,
                    "What's a larupia?",
                    2,
                    label(skill),
                    3,
                    "Ahh, leave me alone you crazy killing person.",
                    4,
                )
            }
        when (picked) {
            1 -> {
                p("What are you doing here?")
                n("Me? Oh, I'm just having some fun, capturing wild animals, living on the edge, stuff like that.")
                n(
                    "Hey, want me to teach you how to catch the critters around here? Ain't come " +
                        "across anything yet that I couldn't capture."
                )
                // Only the Wiki's first teaching branch (birds) is ported; the per-creature
                // tutorials are not.
                p("Ok, where's a good place to start?")
                n(
                    "Your easiest bet around here is probably to go for some of the birds. Go for the " +
                        "crimson swifts; they're the bright red ones that hang around near the coast. " +
                        "They're as obliging as can be, or maybe they're just"
                )
                n("plain dumb, but either way they just seem to throw themselves into traps half the time.")
                p("What sort of traps should I use?")
                n(
                    "Just use a standard bird snare and you'll be fine. You can get them in any " +
                        "decent shop that sells Hunter gear."
                )
                p("How do they work, then?")
                n(
                    "Well, they're kind of sneaky, really. You've got a tall post with what appears " +
                        "to be a little perch sticking out the side. Now, the bird will see this as " +
                        "somewhere to sit, but the perch is actually rigged such that when the bird"
                )
                n("lands on it, it'll drop away.")
                n(
                    "Further, as the perch drops, it releases a noose that tightens around the " +
                        "bird's feet and captures it. Neat huh?"
                )
                n("So, was there anything else you wanted to ask about?")
                p("Thanks for your help.")
                n("Not a problem, any time.")
            }
            2 -> {
                p("What's a larupia?")
                n(
                    "What's a larupia? You don't know? You mean you really don't recognise the " +
                        "significance of these clothes I'm wearing?"
                )
                p("Well, they're certainly decorative...what about them?")
                n(
                    "Well, these are the furs from a larupia. Caught the creature myself I did, and " +
                        "these make me blend in better, see?"
                )
                n(
                    "If you want to be successful as a hunter you've got to be as stealthy as a " +
                        "kyatt, as quiet as a mouse and blend in like a, well, like a larupia, I guess!"
                )
            }
            3 -> skillcapeTalk(skill)
            else -> {
                p("Ahh, leave me alone you crazy killing person.")
                n("Heh, well I guess it's not everyone's thing.")
            }
        }
    }

    /* Alwyn, Prifddinas estate agent (Transcript:Alwyn). */

    private suspend fun Dialogue.alwyn() {
        val skill = stats.construction
        n("Hello. Welcome to the Gielinor Housing Agency! What can I do for you?")
        // House moving, redecorating and guide books need the POH systems: not offered yet.
        val houses = choice2("Tell me about houses!", true, label(skill), false)
        if (!houses) {
            skillcapeTalk(skill)
            return
        }
        p("Tell me about houses!")
        n(
            "It all came out of the wizards' experiments. They found a way to fold space, so that " +
                "they could pack many acres of land into an area only a foot across."
        )
        n(
            "They created several folded-space regions across Gielinor. Each one contains hundreds " +
                "of small plots where people can build houses."
        )
        p("Ah, so that's how everyone can have a house without them cluttering up the world!")
        n(
            "Quite. The wizards didn't want to get bogged down in the business side of things so " +
                "they hired me to sell the houses."
        )
        n("There are various other people across Gielinor who can help you furnish your house.")
        n(
            "You should start by buying planks from a sawmill operator. Sawmills are located in " +
                "north-east Varrock, the Woodcutting Guild located in south-west Hosidius and " +
                "north-east Prifddinas."
        )
    }

    /* Brass Hand Harry, the Pandemonium (Transcript:Brass Hand Harry). */

    private suspend fun Dialogue.harry() {
        val skill = stats.sailing
        p("Hello there!")
        if (has99(player, skill)) {
            n("Hmm... I've heard about you.")
            p("You have?")
            n(
                "Aye. Apparently you're someone who mostly knows what they're doing when it comes to " +
                    "sailing. I find it's a rarity these days."
            )
            p("Thank you!")
            val cape = choice2(label(skill), true, "I'd best be off.", false)
            if (cape) skillcapeTalk(skill) else p("I'd best be off.")
            return
        }
        n("Do I know you?")
        p("I don't think so.")
        n("Then I will have to ask you to move on.")
        p("But...")
        n(
            "Here's a word of advice: Don't take things personally. I get a lot of wannabes " +
                "bothering me and wanting to join my crew, but I'm not here to offer out cheap thrills."
        )
        when (choice3("So what are you here for?", 1, label(skill), 2, "Fair enough.", 3)) {
            1 -> {
                p("So what are you here for?")
                n("To enjoy a drink and not be bothered. Now, if you'll excuse me...")
            }
            2 -> skillcapeTalk(skill)
            else -> p("Fair enough.")
        }
    }

    private companion object {
        /** The Fishing Guild's entry level (Wiki). */
        const val GUILD_FISHING = 68
    }
}
