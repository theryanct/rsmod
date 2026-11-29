package org.rsmod.content.other.skillcapes

import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.content.other.skillcapes.SkillcapeSale.capeOrHood
import org.rsmod.content.other.skillcapes.SkillcapeSale.hood
import org.rsmod.content.other.skillcapes.SkillcapeSale.mayBuy
import org.rsmod.content.other.skillcapes.SkillcapeSale.ownsCape
import org.rsmod.content.other.skillcapes.SkillcapeSale.payStandard
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.stat.StatType

/*
 * Public entry points for npcs whose Talk-to another script owns: the owner shows
 * [skillcapeOption] in its own menu and runs [skillcapeTalk] when the player picks it. The talk is
 * the master's OSRS Wiki transcript (Transcript:<master>) for the skillcape option: the "what is
 * that cape" lines below 99, the 99,000 coin sale (cape + hood, trimmed with a second 99, not
 * enough coins, no space) and the free replacement hood at 99.
 */

/** The Wiki menu option for [skill]'s skillcape at [player]'s level, or null if no master. */
public fun skillcapeOption(player: Player, skill: StatType): String? {
    val master = SkillcapeMasters.of(skill) ?: return null
    return if (SkillcapeSale.has99(player, skill)) master.at99 else master.under99
}

/** Runs [skill]'s master's skillcape conversation inside an open dialogue with that master. */
public suspend fun Dialogue.skillcapeTalk(skill: StatType) {
    val master = SkillcapeMasters.of(skill) ?: return
    master.talk.invoke(this)
}

/** Opens a dialogue with [npc] and runs [skill]'s master's skillcape conversation. */
public suspend fun ProtectedAccess.skillcapeTalk(npc: Npc, skill: StatType) {
    startDialogue(npc) { skillcapeTalk(skill) }
}

internal class SkillcapeMaster(
    val skill: () -> StatType,
    /** Menu option below 99 / at 99 (Wiki option text). */
    val under99: String,
    val at99: String,
    val talk: suspend Dialogue.() -> Unit,
)

/** Master -> skill table and each master's Wiki skillcape lines. */
internal object SkillcapeMasters {
    private val all: List<SkillcapeMaster> by lazy {
        listOf(
            SkillcapeMaster({ stats.attack }, ATTACK_ABOUT, "May I buy a Skillcape of Attack, please?") {
                ajjat()
            },
            SkillcapeMaster(
                { stats.strength },
                "Can you tell me a bit about skillcapes?",
                "May I buy a Skillcape of Strength, please?",
            ) {
                sloane()
            },
            SkillcapeMaster(
                { stats.defence },
                "Tell me about skillcapes.",
                ABOUT_THAT_CAPE,
            ) {
                harlan()
            },
            SkillcapeMaster(
                { stats.hitpoints },
                "Can you tell me about your cape?",
                "Can I buy a Skillcape of Hitpoints from you?",
            ) {
                tafani()
            },
            SkillcapeMaster(
                { stats.prayer },
                "What can you do to help a bold adventurer like myself?",
                "What can you do to help a bold adventurer like myself?",
            ) {
                jered()
            },
            SkillcapeMaster({ stats.cooking }, "Nice cape you're wearing!", "Yes please.") {
                headChef()
            },
            SkillcapeMaster(
                { stats.woodcutting },
                "What is that cape you're wearing?",
                ABOUT_THAT_CAPE,
            ) {
                wilfred()
            },
            SkillcapeMaster({ stats.fishing }, "Yes", "Yes") { masterFisher() },
            SkillcapeMaster(
                { stats.firemaking },
                "What is that cape you're wearing?",
                "Can I buy a Skillcape of Firemaking?",
            ) {
                ignatius()
            },
            SkillcapeMaster({ stats.crafting }, "Yes.", "Skillcape") { masterCrafter() },
            SkillcapeMaster(
                { stats.smithing },
                "What is that cape you're wearing?",
                "Can we talk about skillcapes?",
            ) {
                thurgo()
            },
            SkillcapeMaster(
                { stats.mining },
                "Can you tell me about your skillcape?",
                "Can I buy a Skillcape of Mining from you?",
            ) {
                gadrin()
            },
            SkillcapeMaster(
                { stats.herblore },
                "What must I do to wear a Herblore skillcape?",
                "May I buy a Herblore skillcape, please",
            ) {
                kaqemeex()
            },
            SkillcapeMaster(
                { stats.agility },
                "Can you tell me a bit about the Skillcape of Agility, please?",
                "Is it true you sell Skillcapes of Agility?",
            ) {
                izzy()
            },
            SkillcapeMaster(
                { stats.slayer },
                "Tell me about your skillcape, please.",
                "Can you sell me a Slayer Skillcape?",
            ) {
                duradel()
            },
            SkillcapeMaster(
                { stats.farming },
                "Ask about the Skillcape of Farming.",
                "Ask about the Skillcape of Farming.",
            ) {
                martin()
            },
            SkillcapeMaster(
                { stats.hunter },
                "What is that cool cape you're wearing?",
                "Skillcape of Hunter.",
            ) {
                huntingExpert()
            },
            SkillcapeMaster(
                { stats.construction },
                "Tell me about that skillcape you're wearing.",
                "Can you sell me a Skillcape of Construction?",
            ) {
                alwyn()
            },
            SkillcapeMaster({ stats.sailing }, "Can you tell me about your cape?", "Can you tell me about your cape?") {
                brassHandHarry()
            },
        )
    }

    private val bySkill: Map<Int, SkillcapeMaster> by lazy { all.associateBy { it.skill().id } }

    fun of(skill: StatType): SkillcapeMaster? = bySkill[skill.id]

    private const val ATTACK_ABOUT = "Can you tell me about skillcapes, please?"
    const val ABOUT_THAT_CAPE = "About that cape you're wearing..."

    /* Small helpers: one Wiki line each. */

    private suspend fun Dialogue.p(text: String) = chatPlayer(neutral, text)

    private suspend fun Dialogue.n(text: String) = chatNpc(neutral, text)

    private suspend fun Dialogue.happyNpc(text: String) = chatNpc(happy, text)

    /**
     * The Wiki's two-option price menu (decline first unless [acceptFirst]); on accept the
     * player's line, then the standard coin / space checks and the master's [sold] line.
     */
    private suspend fun Dialogue.priceMenu(
        skill: StatType,
        decline: String,
        declineReply: String,
        accept: String,
        sold: String?,
        declinePlayer: String = decline,
        acceptPlayer: String? = accept,
        acceptFirst: Boolean = false,
        noMoneyPlayer: String = SkillcapeSale.NO_MONEY_PLAYER,
        noMoneyNpc: String = SkillcapeSale.NO_MONEY_NPC,
        noSpace: String = SkillcapeSale.NO_SPACE,
    ) {
        val buy =
            if (acceptFirst) {
                choice2(accept, true, decline, false)
            } else {
                choice2(decline, false, accept, true)
            }
        if (!buy) {
            p(declinePlayer)
            n(declineReply)
            return
        }
        if (acceptPlayer != null) p(acceptPlayer)
        if (payStandard(skill, noMoneyPlayer, noMoneyNpc, noSpace) && sold != null) {
            happyNpc(sold)
        }
    }

    /* Attack: Ajjat (Transcript:Ajjat). */

    private suspend fun Dialogue.ajjat() {
        val skill = stats.attack
        if (!mayBuy(skill)) {
            p("Can you tell me about skillcapes, please?")
            n(
                "Skillcapes, also known as Capes of Accomplishment, are reserved for the elite of " +
                    "the elite. Only a person who has truly mastered a skill can buy one, and even " +
                    "then a skillcape can only be bought from one who is"
            )
            n("recognised as the highest skilled in the land at any particular skill.")
            n(
                "I have the privilege of being the person that controls access to the Skillcape " +
                    "of Attack, which Kamfreena will recognize and allow you to access her " +
                    "Cyclopes without the need for guild tokens."
            )
            n("Is there anything else I can help you with?")
            return
        }
        if (!capeOrHood(skill, "Ajjat")) return
        p("May I buy a Skillcape of Attack, please?")
        n(
            "Most certainly; unfortunately being such a prestigious item, they are appropriately " +
                "expensive. I'm afraid I must ask you for the princely sum of 99000 gold!"
        )
        priceMenu(
            skill,
            decline = "99000 gold! Are you mad?",
            declinePlayer = "99000! Are you mad?",
            declineReply = NOT_AT_ALL,
            accept = "I would gladly pay such a paltry sum for a splendid cape.",
            sold = SkillcapeSale.WITH_PRIDE,
        )
    }

    /** Ajjat's 99 greeting, after his usual one (Wiki "With 99 Attack"). */
    suspend fun Dialogue.ajjat99Greeting() {
        n(
            "Ah, but I can see you are already a master in the fine art of attacking, perhaps you " +
                "have come to me to purchase a Cape of Attack, and thus join the elite few who " +
                "have mastered this exacting skill?"
        )
        n(
            "When wearing this cape, Kamfreena will recognize your ability and allow you to " +
                "access her Cyclopes without the need for guild tokens."
        )
    }

    /* Strength: Sloane (Transcript:Sloane). */

    private suspend fun Dialogue.sloane() {
        val skill = stats.strength
        if (!mayBuy(skill)) {
            p("Can you tell me a bit about skillcapes?")
            n(
                "Sure. You can buy a skillcape when you reach level 99 in a skill. Apart from " +
                    "boosting your statistics in that skill, they can also be used to perform " +
                    "some pretty amazing emotes!"
            )
            n(
                "The Cape of Strength also provides you with unlimited teleports to our guild. Is " +
                    "there anything else you would like to know?"
            )
            return
        }
        if (!capeOrHood(skill, "Sloane")) return
        p("May I buy a Skillcape of Strength, please?")
        n("Hmm, yes, you certainly look strong enough. That'll be 99000 gold coins, please.")
        priceMenu(
            skill,
            decline = "Sorry, that's just too much to pay.",
            declineReply = NOT_AT_ALL,
            accept = "Sure.",
            sold = SkillcapeSale.WITH_PRIDE,
            noMoneyNpc = "Well, come back and see me when you do.",
        )
    }

    suspend fun Dialogue.sloane99Greeting() {
        n(
            "Ah, but I can see you are already as strong as is possible! Perhaps you have come to " +
                "me to purchase a Cape of Strength, and thus join the elite few who have mastered " +
                "this exacting skill?"
        )
        n(
            "As an additional recognition of your achievement, the Cape of Strength can teleport " +
                "you to our guild."
        )
    }

    /*
     * Defence: Captain Harlan (Transcript:Captain Harlan "About that cape you're wearing..."; the
     * Wiki has no lines for its answers yet, so those are the historical Melee combat tutor's
     * lines from the same transcript).
     */

    private suspend fun Dialogue.harlan() {
        val skill = stats.defence
        if (!mayBuy(skill)) {
            // Historical Melee combat tutor (same transcript).
            p("Tell me about skillcapes.")
            n(
                "Of course. Skillcapes are a symbol of achievement. Only people who have mastered " +
                    "a skill and reached level 99 can get their hands on them and gain the benefits " +
                    "they carry."
            )
            n(
                "The Cape of Defence will act as ring of life, saving you from combat if your " +
                    "hitpoints become low."
            )
            n("Is there anything else you would like to know?")
            return
        }
        p(ABOUT_THAT_CAPE)
        n("Ah, yes. What about it?")
        if (!buyAnotherOrHood(skill, "Captain Harlan")) return
        p("Could I buy another one?")
        n(
            "Of course! However, there is a price for a cape like this. It will cost you 99,000 " +
                "coins."
        )
        priceMenu(
            skill,
            decline = "99,000 coins? That's too much for me.",
            // Wiki {{tmissing}} for the replies: the tutor's lines from the same transcript.
            declineReply = NOT_AT_ALL,
            accept = "Sounds good to me.",
            acceptFirst = true,
            sold = SkillcapeSale.WITH_PRIDE,
        )
    }

    /**
     * Captain Harlan / Wilfred's "Could I buy another one?" / "Could I have another hood for
     * mine?" (the hood only once the player owns the cape). True = buy.
     */
    private suspend fun Dialogue.buyAnotherOrHood(skill: StatType, giver: String): Boolean {
        if (!ownsCape(skill)) return true
        val buy = choice2("Could I buy another one?", true, "Could I have another hood for mine?", false)
        if (!buy) hood(skill, giver, ask = "Could I have another hood for mine?")
        return buy
    }

    /* Hitpoints: Surgeon General Tafani (Transcript:Surgeon General Tafani). */

    private suspend fun Dialogue.tafani() {
        val skill = stats.hitpoints
        if (!mayBuy(skill)) {
            p("Can you tell me about your cape?")
            n(
                "Certainly! Skillcapes are a symbol of achievement. Only people who have mastered " +
                    "a skill and reached level 99 can get their hands on them and gain the benefits " +
                    "they carry."
            )
            n(
                "The Cape of Hitpoints doubles the speed of your hitpoints replenishing when worn. " +
                    "Is there anything else I can help you with?"
            )
            return
        }
        if (!capeOrHood(skill, "Tafani")) return
        p("Can I buy a Skillcape of Hitpoints from you?")
        n(
            "Why, certainly my friend. However, owning such an item makes you part of an elite " +
                "group and wearing it will double the speed of your hitpoints replenishing."
        )
        n("Such a privilege will cost you 99,000 coins.")
        priceMenu(
            skill,
            decline = "Sorry, that's much too pricey.",
            declineReply = "I'm sorry you feel that way. Still if you change your mind...",
            accept = "Sure, that's not too expensive for such a magnificent cape.",
            sold = "Wear this cape in good health, my friend.",
            noMoneyNpc = "Well come back and see me when you do.",
        )
    }

    /* Prayer: Brother Jered (Transcript:Brother Jered). */

    private suspend fun Dialogue.jered() {
        val skill = stats.prayer
        p("What can you do to help a bold adventurer like myself?")
        if (!mayBuy(skill)) {
            n("I can tell you about holy symbols or the Skillcape of Prayer.")
            val cape = choice2("Tell me about holy symbols.", false, "Tell me about the Skillcape of Prayer.", true)
            if (!cape) {
                p("Tell me about holy symbols.")
                n(
                    "If you have a silver star, which is the holy symbol of Saradomin, then I can " +
                        "bless it. Then if you are wearing it, it will help you when you are praying."
                )
                return
            }
            p("Tell me about the Skillcape of Prayer.")
            n(
                "The Skillcape of Prayer is the hardest of all the skillcapes to get; it requires " +
                    "much devotion to acquire but also imbues the wearer with the ability to " +
                    "briefly fly!"
            )
            n(
                "The Cape of Prayer also increases the amount of Prayer points restored from " +
                    "drinking potions when it is equipped. Is there something else I can do for you?"
            )
            val again =
                choice2("Yes, what else can you do for a bold adventurer like myself?", true, "No, thank you.", false)
            if (again) jered() else p("No thank you.")
            return
        }
        n(
            "Well, seeing as you are so devout in praising the gods, I could sell you a Skillcape " +
                "of Prayer, which increases the amount of Prayer points restored when drinking " +
                "potions."
        )
        val yes =
            choice2(
                "Yes, please. So few people have Skillcapes of Prayer!",
                true,
                "No thanks, I can't afford one of those.",
                false,
            )
        if (!yes) {
            p("No thanks, I can't afford one of those.")
            n(JERED_SORRY)
            return
        }
        p("Yes, please. So few people have Skillcapes of Prayer!")
        if (ownsCape(skill) && !capeOrHood(skill, "Jered")) return
        n(
            "One as pious as you has certainly earned the right to wear one, but the monastery " +
                "requires a donation of 99000 coins for the privilege."
        )
        priceMenu(
            skill,
            decline = "I'm afraid I can't afford that.",
            declinePlayer = "No thanks, I can't afford one of those.",
            declineReply = JERED_SORRY,
            accept = "I am always happy to contribute towards the monastery's upkeep.",
            sold = SkillcapeSale.WITH_PRIDE,
        )
    }

    private const val JERED_SORRY =
        "I am sorry to hear that. If you should find yourself in wealthier times come back and see me."

    /* Cooking: Head chef (Transcript:Head chef). */

    private suspend fun Dialogue.headChef() {
        val skill = stats.cooking
        if (!mayBuy(skill)) {
            p("Nice cape, you're wearing!")
            n(
                "Thank you! It's my most prized possession, it's a Skillcape of Cooking; it shows " +
                    "that I've achieved level 99 Cooking and am one of the best chefs in the land!"
            )
            n(
                "If you ever achieve level 99 cooking you'll get to wear one too and doing so means " +
                    "you'll never burn any food!"
            )
            return
        }
        if (!capeOrHood(skill, "The head chef")) return
        p("Can I buy a Skillcape of Cooking from you?")
        n(
            "Most certainly, by wearing this cape you'll never burn any food, I will have to ask " +
                "for 99000 gold coins for such a privilege."
        )
        priceMenu(
            skill,
            decline = "That's much too expensive.",
            declineReply = "I'm sorry you feel that way.",
            accept = "Sure.",
            sold = "Now you can use the title Master Chef.",
        )
    }

    /*
     * Woodcutting: Wilfred (Transcript:Wilfred "About that cape you're wearing..."; its answers are
     * {{tmissing}}, so the sale uses the historical Woodsman tutor lines of the same transcript).
     */

    private suspend fun Dialogue.wilfred() {
        val skill = stats.woodcutting
        if (!mayBuy(skill)) {
            // Historical Woodsman tutor (same transcript).
            p("What is that cape you're wearing?")
            n(
                "This is a Skillcape of Woodcutting, wearing one increases your chance of finding " +
                    "bird's nests. Only a person who has achieved the highest possible level in a " +
                    "skill can wear one."
            )
            return
        }
        p(ABOUT_THAT_CAPE)
        n("What about it?")
        if (!buyAnotherOrHood(skill, "Wilfred")) return
        p("Could I buy another one?")
        n(
            "Anybody who has spent as much time cutting trees as you deserves the right to own " +
                "one. Wearing this cape will increase your chance of finding bird's nests. That'll " +
                "be 99000 coins, please."
        )
        priceMenu(
            skill,
            decline = "99000! That's too rich for me.",
            declineReply =
                "Well go chop down a few mahogany trees and sell the timber; then you'll be able " +
                    "to afford one.",
            accept = "No problem.",
            sold = SkillcapeSale.WITH_PRIDE,
            noMoneyNpc = "Well come back and see me when you do.",
        )
    }

    /* Fishing: Master fisher (Transcript:Master fisher), after "Yes" to his skillcape prompt. */

    private suspend fun Dialogue.masterFisher() {
        val skill = stats.fishing
        p("Can you tell me about that skillcape you're wearing?")
        if (!mayBuy(skill)) {
            n(
                "I'm happy to, my friend. This beautiful cape was presented to me in recognition " +
                    "of my skills and experience as a fisherman and I was asked to be the head of " +
                    "this guild at the same time."
            )
            n(
                "As the best fisherman in the guild it is my duty to control who has access to the " +
                    "guild and to say who can buy similar skillcapes and the cape can even teleport " +
                    "you right inside the guild."
            )
            return
        }
        n(
            "I'm happy to say that being such a fine fisher yourself, I'm happy to offer you the " +
                "opportunity to purchase a fine skillcape just like this one, it can even teleport " +
                "you right inside the guild. Are you interested? It would cost"
        )
        n("99000 coins.")
        if (!capeOrHood(skill, "The master fisher")) return
        priceMenu(
            skill,
            decline = "No.",
            declinePlayer = "No, thanks.",
            declineReply = "Okay, suit yourself.",
            accept = "Yes.",
            acceptPlayer = "Yes, please.",
            acceptFirst = true,
            sold = SkillcapeSale.WITH_PRIDE,
        )
    }

    /* Firemaking: Ignatius Vulcan (Transcript:Ignatius Vulcan). */

    private suspend fun Dialogue.ignatius() {
        val skill = stats.firemaking
        if (!mayBuy(skill)) {
            p("What is that cape you're wearing?")
            n(
                "This is a Skillcape of Firemaking, so bright that wearing it lights up caves! I " +
                    "was given it in recognition of my skill as the greatest firemaker in the lands! " +
                    "I AM the Master of Flame!"
            )
            p(
                "Hmm, I'll be going now. Keep a sharp look out for those men with their white " +
                    "jackets!"
            )
            return
        }
        if (!capeOrHood(skill, "Ignatius Vulcan")) return
        p("Can I buy a Skillcape of Firemaking?")
        n(
            "Of course you can. You are already a master of fire, you just need the cape to prove " +
                "it. The cape is so bright that wearing it will light up dark caves. That'll be " +
                "99000 coins, please."
        )
        priceMenu(
            skill,
            decline = "No thanks, that's too much.",
            declineReply = "Sorry to hear that, I'll be here if you change your mind.",
            accept = "Okay, that seems reasonable.",
            sold = "I'm sure you'll look hot in that cape.",
        )
    }

    /* Crafting: Master Crafter (Transcript:Master Crafter). */

    private suspend fun Dialogue.masterCrafter() {
        val skill = stats.crafting
        if (!mayBuy(skill)) {
            p("Hey, what is that cape you're wearing? I don't recognise it.")
            n(
                "This? This is a Skillcape of Crafting. It is a symbol of my ability as master of " +
                    "the Crafting Guild and it provides unlimited teleports here."
            )
            n(
                "If you should ever achieve level 99 Crafting come and talk to me and we'll see if " +
                    "we can sort you out with one."
            )
            return
        }
        p("Are you the person I need to talk to about buying a Skillcape of Crafting?")
        n(
            "I certainly am, and I can see that you are definitely talented enough to own one! The " +
                "cape has a built-in teleport back to us at the guild too!"
        )
        n(
            "Unfortunately, being such a prestigious item, they are appropriately expensive. I'm " +
                "afraid I must ask you for 99000 gold."
        )
        priceMenu(
            skill,
            decline = "99000 gold! Are you mad?",
            declineReply = NOT_AT_ALL,
            accept = "That's fine.",
            sold = SkillcapeSale.WITH_PRIDE,
        )
    }

    /** Master Crafter's separate Wiki "Hood" option (at 99, owning the cape). */
    suspend fun Dialogue.masterCrafterHood() = hood(stats.crafting, "The Master Crafter")

    /* Smithing: Thurgo (Transcript:Thurgo). */

    private suspend fun Dialogue.thurgo() {
        val skill = stats.smithing
        if (!mayBuy(skill)) {
            p("What is that cape you're wearing?")
            n(
                "It's a Skillcape of Smithing. It shows that I'm a master blacksmith, but that's " +
                    "only to be expected - after all, my ancestors were the greatest blacksmiths in " +
                    "dwarven history."
            )
            n(
                "If you ever achieve level 99 Smithing you'll be able to wear a cape like this, and " +
                    "receive more experience when smelting gold ore."
            )
            return
        }
        p("Can we talk about skillcapes?")
        n("What do you need, human?")
        if (!capeOrHood(skill, "Thurgo")) return
        p("Now that I am so skilled at Smithing, can I buy a Skillcape of Smithing from you?")
        n("I reckon so; we master smiths must stick together! I'll give it to you for just 99000 coins.")
        priceMenu(
            skill,
            decline = "Sorry, that's too much money.",
            declineReply =
                "Too much money? A smith of your calibre should be able to make that amount in an hour!",
            accept = "Of course I'll pay you.",
            sold = SkillcapeSale.WITH_PRIDE,
            // Wiki {{tmissing}} for no coins: authored, in Thurgo's voice.
            noMoneyNpc = "Come back when you've got the coins, human.",
            noSpace =
                "All Skillcapes come with a free hood. It's part of a deal: buy one get one free, " +
                    "you know. So you'll need to free up some inventory space before I can sell you one.",
        )
    }

    /* Mining: Gadrin (Transcript:Gadrin). */

    private suspend fun Dialogue.gadrin() {
        val skill = stats.mining
        if (!mayBuy(skill)) {
            p("Can you tell me about your skillcape?")
            n(
                "Sure, this is a Skillcape of Mining. It shows my stature as a master miner! It has " +
                    "all sorts of uses including a skill boost to my Mining skill and a chance of " +
                    "mining extra ores. When you get to level 99 come and talk to"
            )
            n("me and I'll sell you one.")
            n("Is there anything else I can help you with?")
            return
        }
        if (!capeOrHood(skill, "Gadrin")) return
        p("I believe I can buy a Skillcape of Mining from you?")
        n(
            "You believe right, miner. You have earned the right to wear one and when you do " +
                "you'll have a small chance of finding an extra ore, but I'll need 99000 coins from " +
                "you first."
        )
        priceMenu(
            skill,
            decline = "Sorry, that's overpriced.",
            declineReply = "I'm sorry you feel that way; come back if you change your mind.",
            accept = "Okay then.",
            sold = "Thanks very much, master miner.",
        )
    }

    /* Herblore: Kaqemeex (Transcript:Kaqemeex). */

    private suspend fun Dialogue.kaqemeex() {
        val skill = stats.herblore
        if (!mayBuy(skill)) {
            p("What must I do to wear a Herblore skillcape?")
            n(
                "To earn the right to wear any skillcape you need to have mastered that skill to the " +
                    "highest level possible and it is no different for Herblore."
            )
            n(
                "With the cape equipped the Nardah Herbalist will create unfinished potions for you " +
                    "and you may search the cape for a pestle and mortar. When you have achieved a " +
                    "level of 99, come back and talk to me again."
            )
            return
        }
        if (ownsCape(skill)) {
            // Wiki: a separate hood option once the player has the cape.
            val hoodPick = choice2("May I buy a Herblore skillcape, please", false, KAQEMEEX_HOOD, true)
            if (hoodPick) {
                hood(skill, "Kaqemeex", ask = KAQEMEEX_HOOD)
                return
            }
        }
        p("May I buy a Herblore skillcape, please?")
        // Kaqemeex checks coins and space before his offer (Wiki).
        val coins = access.invTotal(player.inv, objs.coins)
        if (coins < SkillcapeSale.PRICE) {
            n("Most certainly, but I must ask for a donation of 99,000 coins to cover the expense of the cape.")
            return
        }
        val freed = if (coins == SkillcapeSale.PRICE) 1 else 0
        if (player.inv.freeSpace() + freed < 2) {
            n(
                "Unfortunately all Skillcapes are only available with a free hood; it's part of a " +
                    "skill promotion deal - buy one get one free, you know. So you'll need to free " +
                    "up some inventory space before I can sell you one."
            )
            return
        }
        n(
            "Most certainly; the Nardah Herbalist will recognize this cape and create unfinished " +
                "potions for you and it may be searched for a pestle and mortar."
        )
        n(
            "It has been a pleasure to watch you grow as a herbalist. I am privileged to have been " +
                "instrumental in your learning, but I must ask for a donation of 99,000 coins to " +
                "cover the expense of the cape."
        )
        priceMenu(
            skill,
            decline = "I'm afraid that's too much money for me.",
            declineReply =
                "Not at all; there are many other adventurers who would love the opportunity to " +
                    "purchase such a prestigious item. You can find me here if you change your mind.",
            accept = "Okay, here's 99,000 coins.",
            sold = "Good luck to you, ${player.displayName}.",
        )
    }

    /** Kaqemeex's Wiki hood option (99, owns the cape). */
    private const val KAQEMEEX_HOOD = "Can I get a hood for my skillcape, please?"

    /* Agility: Cap'n Izzy No-Beard (Transcript:Cap'n Izzy No-Beard). */

    private suspend fun Dialogue.izzy() {
        val skill = stats.agility
        if (!mayBuy(skill)) {
            p("Can you tell me a bit about the Skillcape of Agility, please?")
            n(
                "Aye, to be sure! The Skillcape of Agility be the symbol of the master of dexterity! " +
                    "Providing weight reduction, one who wears it can climb like a cat, run like the " +
                    "wind and jump like...err, well, jump like a jumping thing!"
            )
            n("Now, be there anything else ye'd like to know?")
            return
        }
        if (!capeOrHood(skill, "Cap'n Izzy No-Beard")) return
        p("May I buy a Skillcape of Agility, please?")
        n(
            "Most certainly, having it equipped reduces your weight and I think it will really suit " +
                "you. All that remains to be done is pay me 99000 gold!"
        )
        priceMenu(
            skill,
            decline = "I'm afraid I can't afford that.",
            declineReply =
                "So sad, too bad. Go and pickpocket some wealthy people and come back here once " +
                    "you're richer.",
            accept = "Certainly, here you go.",
            sold = "Excellent! That cape really does suit you.",
        )
    }

    /* Slayer: Duradel (Transcript:Duradel). */

    private suspend fun Dialogue.duradel() {
        val skill = stats.slayer
        if (!mayBuy(skill)) {
            p("Tell me about your skillcape, please.")
            n(
                "This is a Slayer's Skillcape. Only a true Slayer master is permitted to wear one and " +
                    "in recognition of such an achievement, Slayer masters may be persuaded to allow " +
                    "you to select the same assignment in a row."
            )
            n("You need more training before you earn that honour, though.")
            return
        }
        // Wiki: second cape / hood dialogue is missing; the shared Skillcape / Hood choice is used.
        if (!capeOrHood(skill, "Duradel")) return
        p("May I buy a Slayer's Skillcape, please?")
        n(
            "Well you have performed well as a student. I guess you have earned the right to wear " +
                "such a prestigious cape now. The Slayer masters will recognize this cape and may " +
                "offer you the same assignment twice in a row."
        )
        n("That will be 99000 coins, please.")
        priceMenu(
            skill,
            decline = "I've changed my mind, I don't want it.",
            declinePlayer = "I've changed my mind; I don't want it.",
            declineReply = "Okay. Well, if you change it back again, I will be waiting.",
            accept = "Great; I've always wanted one!",
            acceptPlayer = "Great, I've always wanted one!",
            sold = "Good hunting, ${player.displayName}.",
        )
    }

    /* Farming: Martin the Master Gardener (Transcript:Martin the Master Gardener). */

    private suspend fun Dialogue.martin() {
        val skill = stats.farming
        if (!mayBuy(skill)) {
            p("What is that cape you're wearing?")
            n(
                "This is a Skillcape of Farming, isn't it incredible? It's a symbol of my ability as " +
                    "the finest farmer in the land and wearing it increases my herb yield!"
            )
            return
        }
        val buy = !ownsCape(skill) || choice2("Skillcape", true, "Hood", false)
        if (!buy) {
            // Wiki: Martin answers the hood request with the box alone.
            val capes = SkillcapeSale.capes(skill) ?: return
            p(SkillcapeSale.HOOD_ASK)
            if (player.inv.isFull()) {
                // Authored (Wiki has no line): the standard masters' no-space reply.
                n(SkillcapeSale.HOOD_NO_SPACE)
                return
            }
            access.invAdd(player.inv, capes.hood)
            objbox(capes.hood, "Martin hands you another hood for your skillcape.")
            return
        }
        p("Can I buy a Skillcape of Farming from you?")
        n(
            "Of course, fellow farmer. If you wear this cape you'll receive increased yields from " +
                "your herbs. That'll be 99000 coins."
        )
        priceMenu(
            skill,
            decline = "I'm not paying that!",
            declinePlayer = "I'm not paying that.",
            declineReply =
                "No skin off my teeth, but if you change your mind, the price will still be the same.",
            accept = "Sure, not many people own one.",
            sold = "That's true; us Master Farmers are a unique breed.",
        )
    }

    /* Hunter: the Feldip Hills Hunting expert (Transcript:Hunting expert). */

    private suspend fun Dialogue.huntingExpert() {
        val skill = stats.hunter
        if (!mayBuy(skill)) {
            p("What is that cool cape you're wearing?")
            n(
                "This? It's a Hunter's Skillcape. It shows that I am a true master of the art of " +
                    "Hunting and provides five daily teleports to either the Feldip Hills or " +
                    "Wilderness Hunter areas. If you ever manage to train your"
            )
            n("Hunter skill to its maximum level then I could sell you one.")
            return
        }
        if (!capeOrHood(skill, "The hunting expert")) return
        p("Can I buy a Hunter's Skillcape from you?")
        n(
            "I would be delighted to recognise you as a master hunter, the cape provides five " +
                "daily teleports to either the Feldip Hills or Wilderness Hunter areas. I will need " +
                "99000 coins to cover the expense of making such a"
        )
        n("costly item!")
        priceMenu(
            skill,
            decline = "99000! That seems a bit expensive.",
            declineReply =
                "Actually it's quite reasonable; it's made from the fur of the nearly extinct " +
                    "Raharni wildcat. Well, if you change your mind you know where to find me.",
            accept = "Certainly, I'm happy to pay that.",
            sold = "Now you look like a true hunter!",
            noMoneyPlayer = "But it seems that I don't have enough money with me.",
        )
    }

    /* Construction: Alwyn, Prifddinas' estate agent (Transcript:Alwyn). */

    private suspend fun Dialogue.alwyn() {
        val skill = stats.construction
        if (!mayBuy(skill)) {
            p("Tell me about that skillcape you're wearing.")
            n(
                "As you may know, skillcapes are only available to masters in a skill. I have spent " +
                    "my entire life building houses and now I spend my time selling them! As a sign " +
                    "of my abilities I wear this Skillcape of Construction."
            )
            n(
                "If you ever have enough skill to build a demonic throne, come and talk to me and " +
                    "I'll sell you a skillcape like mine."
            )
            n(
                "The Cape of Construction also provides you with as many teleports as you like to " +
                    "any of the house portals or even directly inside!"
            )
            return
        }
        if (!capeOrHood(skill, "Alwyn")) return
        p("Can you sell me a Skillcape of Construction?")
        n(
            "Alright, that'll be 99000 coins, please. A small price to pay for such an illustrious " +
                "cape that can teleport you to any of the house portals or even directly inside " +
                "your house!"
        )
        priceMenu(
            skill,
            decline = "I'm not paying that!",
            declineReply =
                "Suit yourself. There are many other heroes who would love the opportunity to " +
                    "purchase one. You can find me here if you change your mind.",
            accept = "Certainly, that sounds fair.",
            sold = SkillcapeSale.WITH_PRIDE,
        )
    }

    /* Sailing: Brass Hand Harry (Transcript:Brass Hand Harry). */

    private suspend fun Dialogue.brassHandHarry() {
        val skill = stats.sailing
        p("Can you tell me about your cape?")
        if (!mayBuy(skill)) {
            n(
                "Fine. This cape marks me as someone who has mastered the art of sailing. Only those " +
                    "who are skilled enough and brave enough to face anything the seas throw at them " +
                    "are allowed to wear one."
            )
            p("So could I have one?")
            n("No. Now, if you'll excuse me...")
            val capes = SkillcapeSale.capes(skill) ?: return
            objbox(
                capes.cape,
                "You need to have fully mastered the Sailing skill by reaching level 99 to be able " +
                    "to buy and wear the Sailing Skillcape.",
            )
            return
        }
        n(
            "This cape marks me as someone who has mastered the art of sailing. Only those who are " +
                "skilled enough and brave enough to face anything the seas throw at them are allowed " +
                "to wear one."
        )
        p("So could I have one?")
        n(
            "Aye, you've earned that right. Unlike most of the rabble around here, you've actually " +
                "put in the work to master the seas. However, a cape like this doesn't come for " +
                "free. It will cost you 99,000 coins."
        )
        val buy =
            choice2(
                "A small price to pay for such a fantastic cape.",
                true,
                "On second thoughts, I've changed my mind.",
                false,
            )
        if (!buy) {
            p("On second thoughts, I've changed my mind.")
            n("Suit yourself. The offer still stands.")
            return
        }
        p("A small price to pay for such a fantastic cape.")
        // The Wiki transcript has no coin / space lines for Harry: authored, in his voice.
        when (with(SkillcapeSale) { pay(skill) }) {
            SkillcapeSale.Paid.Sold -> {
                val capes = SkillcapeSale.capes(skill) ?: return
                objbox(capes.cape, "You buy a Sailing Skillcape from Brass Hand Harry.")
                n("Treat it well.")
            }
            SkillcapeSale.Paid.NoMoney -> n("No coin, no cape. Come back when you've got it.")
            SkillcapeSale.Paid.NoSpace -> n("You'll need room for the cape and its hood first.")
            SkillcapeSale.Paid.Refused -> Unit
        }
    }

    /** "Not at all; there are many other adventurers..." (Ajjat, Sloane, Master Crafter, tutor). */
    private const val NOT_AT_ALL =
        "Not at all; there are many other adventurers who would love the opportunity to purchase " +
            "such a prestigious item! You can find me here if you change your mind."
}
