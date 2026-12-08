package org.rsmod.content.minigames.gnomerestaurant

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.cookingLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.isHeldOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Gnome Restaurant ("Aluft Aloft", OSRS Wiki "Gnome Restaurant"; Transcript:Gianne jnr.), kept
 * simple (Ryan: deliveries done with real gnome food, no elaborate timers):
 * - Gianne jnr. (Grand Tree, first floor) gives an easy or a hard order: a customer from his
 *   transcript and a piece of gnome cuisine, plus the Aluft Aloft box ("Check" repeats it).
 * - The order is delivered by using the hand-made food on the customer (their Wiki hand-over line
 *   and thanks). Premade dishes are refused, as on the Wiki.
 * - Tips: coins 2-500 for an easy delivery (Wiki), a Wiki hard-tip item for a hard one.
 * - Not built: the time limit, the cooking/cocktail training (only its 29 Cooking gate is kept),
 *   cocktail orders (gnome cocktails aren't built), refusal cooldowns and the reward tokens.
 * State: the cache's aluft varbits (started, current customer, current order, delivery counts).
 */
class GnomeRestaurant
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val random: GameRandom,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        // Wiki "Gianne jnr." ops: Talk-to, Get job (easy), Get job (hard); bound by their cache labels.
        bindGianne("Talk-to") { talkGianne(it, job = null) }
        bindGianne("Get job (easy)") { talkGianne(it, job = false) }
        bindGianne("Get job (hard)") { talkGianne(it, job = true) }
        if (!isHeldOpBound(AluftObjs.delivery_box, 1)) onOpHeld1(AluftObjs.delivery_box) { checkBox() }
        for ((index, customer) in CUSTOMERS.withIndex()) {
            for (name in customer.npcs) {
                val type = npcTypes.values.firstOrNull { it.internalName == name } ?: continue
                for (food in FOODS) {
                    onOpNpcU(type, obj(food.name)) { deliver(it.npc, index + 1, food) }
                }
                for (food in FOODS) {
                    onOpNpcU(type, obj(food.premade)) { mesbox(PREMADE) }
                }
            }
        }
    }

    private fun ScriptContext.bindGianne(label: String, action: suspend ProtectedAccess.(Npc) -> Unit) {
        val gianne = AluftNpcs.gianne_jnr
        when (npcTypes[gianne].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1) {
            1 -> if (!isNpcOpBound(gianne, 1)) onOpNpc1(gianne) { action(it.npc) }
            2 -> if (!isNpcOpBound(gianne, 2)) onOpNpc2(gianne) { action(it.npc) }
            3 -> if (!isNpcOpBound(gianne, 3)) onOpNpc3(gianne) { action(it.npc) }
            4 -> if (!isNpcOpBound(gianne, 4)) onOpNpc4(gianne) { action(it.npc) }
            5 -> if (!isNpcOpBound(gianne, 5)) onOpNpc5(gianne) { action(it.npc) }
        }
    }

    private fun obj(name: String): ObjType = AluftObjs.byName.getValue(name)

    private val ProtectedAccess.customer: Customer?
        get() = if (vars[AluftVarbits.started] == 0) null else CUSTOMERS.getOrNull(vars[AluftVarbits.customer] - 1)

    private val ProtectedAccess.order: Food?
        get() = FOODS.getOrNull(vars[AluftVarbits.order] - 1)

    /** Gianne jnr.: Talk-to, or straight to a job from his Get job (easy/hard) ops. */
    private suspend fun ProtectedAccess.talkGianne(npc: Npc, job: Boolean?) {
        startDialogue(npc) {
            if (job == null) {
                chatNpc(
                    happy,
                    "Hello, welcome to Aluft Aloft, the gnome food delivery service. We deliver gnome foods " +
                        "to customers all over Gielinor. Do you want a job? We are always looking for new staff.",
                )
                val more = choice2("Yes, tell me more.", true, "Not right now, thanks.", false)
                if (!more) return@startDialogue
                chatPlayer(happy, "Yes, tell me more.")
                explain()
                menu()
            } else {
                chatPlayer(happy, "I'm ready to take an order now...")
                takeJob(hard = job)
            }
        }
    }

    private suspend fun Dialogue.explain() {
        chatNpc(
            neutral,
            "Once you are working for us, I will give you a choice of either an easy or hard job. I will " +
                "then ask you to make a piece of Gnome Cuisine, and tell you who ordered it, with some " +
                "information about how to find him or her. Don't take too long, the order is only valid " +
                "for a short period of time.",
        )
        chatNpc(
            neutral,
            "If you complete the delivery successfully, you will be given a tip by the customer and credit " +
                "towards your own 'free delivery token'.",
        )
    }

    private suspend fun Dialogue.menu() {
        while (true) {
            when (
                choice4(
                    "What's the difference between an easy and a hard job?", 1,
                    "Will this help me with my cooking?", 2,
                    "I'm ready to take a job on now.", 3,
                    "I've changed my mind, there's something else I need to do now.", 4,
                )
            ) {
                1 -> {
                    chatPlayer(quiz, "What's the difference between an easy and a hard job?")
                    chatNpc(
                        neutral,
                        "The foods that you need to cook for the easy jobs are more straight forward than the " +
                            "hard ones, and the customers will be within the Gnome Stronghold, or one of the " +
                            "Gnome Glider Pilots on duty. You will get one credit for completing a delivery, " +
                            "and the tips you get will be a small amount of cash.",
                    )
                    chatNpc(
                        neutral,
                        "The hard jobs could require you to cook any piece of gnome cuisine or cocktail. The " +
                            "customers could be anywhere in Gielinor, If you are going to complete the delivery " +
                            "in time, you'll probably have to use some form of transport. Gnome gliders are " +
                            "especially useful here.",
                    )
                    chatNpc(
                        neutral,
                        "For the hard jobs you will be given more time to complete the delivery though. You get " +
                            "three credits for completing it, and the tips you get tend to be useful objects, and " +
                            "even a few unusual items, that you won't be able to get hold of anywhere else!",
                    )
                }
                2 -> {
                    chatPlayer(quiz, "Will this help me with my cooking?")
                    chatNpc(
                        neutral,
                        "You will be able to develop your cooking skills during deliveries - you'll get the " +
                            "normal training for making the items, but also a bonus for successfully delivering " +
                            "the goods.",
                    )
                }
                3 -> {
                    chatPlayer(happy, "I'm ready to take an order now...")
                    val hard =
                        choice2(
                            "I think I'll warm up with an easy one.", false,
                            "The edge of the world is no limit for Aluft Aloft Food Deliveries!", true,
                        )
                    access.takeJobIn(this, hard)
                    return
                }
                else -> return
            }
        }
    }

    private suspend fun Dialogue.takeJob(hard: Boolean?) {
        val pick =
            hard
                ?: choice2(
                    "I think I'll warm up with an easy one.", false,
                    "The edge of the world is no limit for Aluft Aloft Food Deliveries!", true,
                )
        access.takeJobIn(this, pick)
    }

    private suspend fun ProtectedAccess.takeJobIn(d: Dialogue, hard: Boolean) {
        if (player.cookingLvl < MIN_COOKING) {
            d.chatNpc(
                d.neutral,
                "I'm afraid you don't have the required cooking experience for this job. If you want to work " +
                    "for me you'll have to train up to level 29 cooking, talk to my father Aluft Gianne snr. for " +
                    "cooking training and Blurberry the barman for cocktail making training. Once I get " +
                    "recommendations from both of them, you'll be able to start work for me.",
            )
            return
        }
        val pool = CUSTOMERS.withIndex().filter { it.value.hard == hard }
        val (index, customer) = pool[random.of(pool.size)]
        val foods = if (hard) FOODS else FOODS.filter { !it.hard }
        val food = foods[random.of(foods.size)]
        if (hard) {
            d.chatPlayer(d.happy, "The edge of the world is no limit for Aluft Aloft Food Deliveries!")
            d.chatNpc(d.happy, "That's the spirit!")
            d.chatNpc(d.neutral, "${customer.name} wants ${food.article} ${food.display}.")
        } else {
            d.chatPlayer(d.happy, "I think I'll warm up with an easy one.")
            d.chatNpc(d.neutral, "${customer.name} wants ${food.article} ${food.display}")
        }
        d.chatNpc(d.neutral, customer.hint)
        val take =
            if (hard) {
                d.chatNpc(
                    d.neutral,
                    "Are you willing to take this order on? If you turn it down you'll have to wait five " +
                        "minutes for another hard delivery.",
                )
                d.choice2("Easy-peasy! I'm on the job.", true, "I won't be able to do this order.", false)
            } else {
                d.choice2("Easy-peasy! I'll get started.", true, "I don't think I can complete this one.", false)
            }
        if (!take) {
            if (hard) d.chatPlayer(d.sad, "I won't be able to do this order.") else d.chatPlayer(d.sad, "I don't think I can complete this one.")
            d.chatNpc(
                d.neutral,
                if (hard) {
                    "Fine, your loss. I may have an easier job for you, since you chickened out of that one, If " +
                        "you want another hard one come back in five minutes and maybe I'll be able to find you a something."
                } else {
                    "Fine, your loss. If you want another easy job one come back in five minutes and maybe I'll be able to find you one."
                },
            )
            return
        }
        if (hard) {
            d.chatPlayer(d.happy, "Easy-peasy! I'm on the job.")
            d.chatNpc(d.neutral, "You'd better get started, you have a long way to go...")
        } else {
            d.chatPlayer(d.happy, "Easy-peasy! I'll get started.")
            d.chatNpc(d.neutral, "You'd better get a move on then. The clock is already running!")
        }
        VarPlayerIntMapSetter.set(player, AluftVarbits.started, 1)
        VarPlayerIntMapSetter.set(player, AluftVarbits.customer, index + 1)
        VarPlayerIntMapSetter.set(player, AluftVarbits.order, FOODS.indexOf(food) + 1)
        if (AluftObjs.delivery_box !in inv) invAdd(inv, AluftObjs.delivery_box)
    }

    /** The Aluft Aloft box's Check (authored wording; the Wiki gives none). */
    private fun ProtectedAccess.checkBox() {
        val customer = customer
        val food = order
        if (customer == null || food == null) {
            mes("You don't have a delivery to make.") // Authored (not Wiki).
            return
        }
        // Authored (not Wiki).
        mes("${customer.name} wants ${food.article} ${food.display}. ${customer.hint}")
        mes("Use the food on ${customer.name} to hand it over.") // Authored (not Wiki).
    }

    private suspend fun ProtectedAccess.deliver(npc: Npc, index: Int, food: Food) {
        val customer = customer
        val order = order
        if (customer == null || order == null || vars[AluftVarbits.customer] != index) {
            mes("Nothing interesting happens.")
            return
        }
        if (food != order) {
            mesbox(
                "Although you have found your customer you don't appear to have brought the correct food with " +
                    "you! You need ${order.article} ${order.display}!",
            )
            return
        }
        if (invDel(inv, obj(food.name), count = 1).failure) return
        val hard = customer.hard
        VarPlayerIntMapSetter.set(player, AluftVarbits.started, 0)
        VarPlayerIntMapSetter.set(player, AluftVarbits.customer, 0)
        VarPlayerIntMapSetter.set(player, AluftVarbits.order, 0)
        val count = if (hard) AluftVarbits.hard_deliveries else AluftVarbits.easy_deliveries
        VarPlayerIntMapSetter.set(player, count, (vars[count] + 1).coerceAtMost(MAX_COUNT))
        invDel(inv, AluftObjs.delivery_box, count = 1)
        // Western Medium: "Complete a delivery for the Gnome Restaurant."
        diaries.complete(player, DiaryTask.WesternGnomeDelivery)
        // The tip lands with the hand-over, not after the chat is clicked through.
        tip(hard)
        startDialogue(npc) {
            mesbox("You hand over your delivery of ${food.article} ${food.display} to ${customer.name}")
            chatNpc(happy, customer.thanks)
        }
    }

    private fun ProtectedAccess.tip(hard: Boolean) {
        if (!hard) {
            invAdd(inv, AluftObjs.coins, random.of(EASY_TIP))
            return
        }
        val roll = random.of(HARD_TIPS.sumOf { it.weight })
        var at = 0
        val tip = HARD_TIPS.first { at += it.weight; roll < at }
        val type = obj(tip.obj)
        val count = random.of(tip.count)
        // The Wiki's "(noted)" gems: noted when the cache has a note for them.
        val noted = if (tip.noted) objTypes[type].let { t -> t.certlink.takeIf { it > 0 }?.let { objTypes[it] } } else null
        invAdd(inv, noted ?: type, count)
    }

    data class Customer(
        val hard: Boolean,
        val name: String,
        val npcNames: String,
        val hint: String,
        val thanks: String,
    ) {
        val npcs: List<String> = npcNames.split(',')
    }

    /** [premade] is the Gianne's Restaurant version: never accepted. [hard] foods are hard orders only. */
    data class Food(val name: String, val premade: String, val display: String, val hard: Boolean) {
        val article: String = if (display.endsWith("s")) "some" else "a"
    }

    data class Tip(val obj: String, val count: IntRange, val weight: Int, val noted: Boolean = false)

    companion object {
        /** Transcript:Gianne jnr.: "train up to level 29 cooking". */
        const val MIN_COOKING = 29
        const val MAX_COUNT = 65535
        /** Wiki "Easy delivery tips": coins 2-500. */
        val EASY_TIP = 2..500
        const val PREMADE =
            "Premade dishes will not do I'm afraid. Only hand made Gnome Cuisine is good enough for customers of Aluft Aloft."

        /**
         * Gnome cuisine (Wiki "Gnome cooking"). Easy orders: the crunchies and battas (Gianne: "more
         * straight forward"; authored split). Hard: anything.
         */
        val FOODS =
            listOf(
                Food("toad_crunchies", "premade_toad_crunchies", "toad crunchies", false),
                Food("spicy_crunchies", "premade_spicy_crunchies", "spicy crunchies", false),
                Food("worm_crunchies", "premade_worm_crunchies", "worm crunchies", false),
                Food("chocchip_crunchies", "premade_chocchip_crunchies", "chocchip crunchies", false),
                Food("fruit_batta", "premade_fruit_batta", "fruit batta", false),
                Food("toad_batta", "premade_toad_batta", "toad batta", false),
                Food("worm_batta", "premade_worm_batta", "worm batta", false),
                Food("vegetable_batta", "premade_vegetable_batta", "vegetable batta", false),
                Food("cheese+tom_batta", "premade_cheese+tom_batta", "cheese and tomato batta", false),
                Food("worm_hole", "premade_worm_hole", "worm hole", true),
                Food("veg_ball", "premade_veg_ball", "veg ball", true),
                Food("tangled_toads_legs", "premade_tangled_toads_legs", "tangled toads' legs", true),
                Food("chocolate_bomb", "premade_chocolate_bomb", "chocolate bomb", true),
            )

        /**
         * Wiki "Hard delivery item tips", the rows open to every customer (customer-only uniques left
         * out). Weights out of 128: the Wiki's x/128 rows as given; Common/Uncommon/Rare bolts 20/10/3
         * (authored).
         */
        val HARD_TIPS =
            listOf(
                Tip("ball_gnomeball_game", 1..1, 10),
                Tip("unidentified_toadflax", 3..3, 10),
                Tip("unidentified_snapdragon", 1..1, 10),
                Tip("uncut_sapphire", 6..16, 10, noted = true),
                Tip("uncut_emerald", 3..5, 10, noted = true),
                Tip("uncut_ruby", 2..4, 10, noted = true),
                Tip("uncut_diamond", 1..1, 10),
                Tip("uncut_jade", 2..3, 10, noted = true),
                Tip("uncut_opal", 3..3, 10, noted = true),
                Tip("uncut_red_topaz", 1..1, 10),
                Tip("bird_nest_seeds", 1..1, 5),
                Tip("xbows_crossbow_bolts_mithril", 16..35, 20),
                Tip("xbows_crossbow_bolts_adamantite", 12..26, 10),
                Tip("xbows_crossbow_bolts_runite", 7..15, 3),
            )

        /** Transcript:Gianne jnr. (customer, where to find them) and each customer's hand-over thanks. */
        val CUSTOMERS =
            listOf(
            Customer(false, "Eebel", "aluft_customer_male", "Eebel lives in a hut in the southern end of the stronghold, near to Brimstail's cave.", "I didn't expect a human to deliver my order! Thank you very much."),
            Customer(false, "Femi", "grandtree_femi", "Femi delivers goods to the Stronghold, she can usually be found just outside the Stronghold gates.", "Thanks. Yummy."),
            Customer(false, "His Royal Highness King Narnode", "grandtree_narnode,grandtree_narnode_1op,grandtree_narnode_2ops", "The King has a throne in the base of the Grand tree.", "Thank you my son."),
            Customer(false, "Coach", "gnome_ball_coach", "You'll find Coach by the Gnomeball pitch, unsurprisingly.", "Ah, sustenance! Thanks."),
            Customer(false, "Sarble", "aluft_toad_handler", "Sarble keeps an eye on the toads and the worms near the pond.", "Thank you kindly, you might want to grab some toads and worms while you are here."),
            Customer(false, "Heckel Funch", "gnome_heckelfunch", "Heckel Funch runs the cocktail ingredient shop on the other side of the Grand Tree,", "Hey! Thanks a lot mate. You're a diamond."),
            Customer(false, "Ermin", "aluft_customer_spinner", "Ermin is one of the flax spinners in the South East of the Stronghold.", "Ahhh. Thank you, I'll take few minutes from spinning to enjoy this."),
            Customer(false, "Perrdur", "aluft_gnome_customer_one", "Perrdur is sitting in the gnome restaurant with his domineering wife Dalila.", "Thank you dear, This looks as if it might be edible for a change!"),
            Customer(false, "Dalila", "aluft_gnome_customer_two", "Dalila is sitting in the gnome restaurant with her long- suffering husband.", "Ah my order. At last...."),
            Customer(false, "Froono", "aluft_gnome_child", "Froono likes to look down on the Magic trees in the South of the Stronghold.", "Hee Hee Hee. It worked! Thanks mister."),
            Customer(false, "Captain Errdo", "pilot_grand_tree", "Captain Errdo is the gnome pilot stationed upstairs.", "An excellent delivery. Thank you."),
            Customer(false, "Gulluck", "gnome_gulluck", "Gulluck is the local armourer, he's upstairs in the Grand Tree.", "Thanks. Hmph."),
            Customer(false, "Rometti", "gnome_rometti", "Rometti is the gnome Master Tailor. His shop of beautiful pastel robes can be found in the North East Corner of the Grand Tree.", "Ooh, Thank you darling."),
            Customer(false, "Guard Vemmeldo", "gnome_bank_guard", "Guard Vemmeldo is in charge of bank security at the bank in the main part of the Stronghold.", "Thank you. Be vigilant."),
            Customer(false, "Meegle", "aluft_gnome_terrorbird_trainer", "Meegle breeds Terrorbirds, in the big Terrorbird pen to the West of the Village.", "Ah, just in time for a break. Thank you."),
            Customer(false, "Wurbel", "aluft_gnomeball_fan", "Wurbel likes to watch the Gnomeball. He always tries to get a good view.", "Come on guys, I've got a blurberry special riding on this one. Oh my order? Thanks."),
            Customer(false, "Trainer Nacklepen", "gnome_tortoise_trainer", "Nacklepen is the giant tortoise trainer, he hangs around the tortoise training pen north west of the Grand Tree.", "Huzzah!"),
            Customer(false, "Damwin", "aluft_gnome_cheerleader", "Damwin likes to have a drink with the Gnomeball fans after the match.", "Ooh, thanks a lot dearie."),
            Customer(false, "Burkor", "aluft_gnomeknight", "Burkor keeps guard in the tower just south east of the Gnomeball field.", "Thank you. Can't talk now I'm on duty."),
            Customer(false, "Brimstail", "gnome_brimstail,gnome_brimstail_1op,gnome_brimstail_2op", "Brimstail has a cave in the Western side of the Stronghold.", "You have my gratitude, young delivery person!"),
            Customer(true, "Captain Daerkin", "aluft_pilot_daerkin", "Captain Daerkin is a gnome pilot, though currently off duty. You should find him somewhere in Al Kharid, he likes to watch a good fight.", "Excellent. Just what I need whilst watching the duels."),
            Customer(true, "Captain Ninto", "aluft_pilot_ninto", "Captain Ninto is an off duty gnome pilot usually stationed on White Wolf Mountain, he should be found somewhere nearby - probably the closest place that sells beer.", "Aaa shomefing ter go wiv my beer. Thish dwarf beerz quite shtrong you know..."),
            Customer(true, "Ambassador Spanfipple", "aluft_gnome_diplomat_falador", "Ambassador Spanfipple is conducting negotiations in the White Knight Castle in Falador.", "Thank you kindly. I haven't got used to this human food and drink yet."),
            Customer(true, "Ambassador Ferrnook", "aluft_gnome_diplomat_varrock", "Ambassador Ferrnook is attempting to get an audience with the King in Varrock.", "Excellent. A taste of home."),
            Customer(true, "King Bolren", "king_bolren", "King Bolren rules the Gnome Tree Village, inside the maze.", "Thank you. I don't have any gnome cooks here. I should really do something about that."),
            Customer(true, "Professor Manglethorp", "aluft_gnome_inventor", "Professor Manglethorp is visiting some engineers in Keldagrim.", "Just what I need. Dwarven cuisine is a bit ... solid for my tastes."),
            Customer(true, "Captain Klemfoodle", "pilot_karamja", "Captain Klemfoodle is stationed on the eastern coast of Karamja.", "Very good, very good. Its good to taste real gnomish flavours."),
            Customer(true, "Penwie", "aluft_gnome_explorer_jungle", "Penwie the explorer is investigating the Island of Karamja.", "At last a taste of home!"),
            Customer(true, "Captain Bleemadge", "pilot_white_wolf", "Captain Bleemadge has the misfortune to be stationed on the top of White Wolf Mountain.", "Aahh, the smell of home, there's nothing like it. Thanks."),
            Customer(true, "Professor Onglewip", "aluft_gnome_mage", "Professor Onglewip is visiting the Wizards in the Wizards Tower.", "Ah, now that's a familiar smell. Thank you."),
            Customer(true, "G.L.O Caranock", "mm_caranock", "G.L.O Caranock? I'm not sure where he is I'm afraid.", "Just hand over the order human."),
            Customer(true, "Captain Dalbur", "pilot_al_kharid", "Captain Dalbur is stationed in Al Kharid.", "Good show old chap, nothing like a reminder of home."),
            Customer(true, "Professor Imblewyn", "aluft_gnome_mage_2", "Professor Imblewyn is studying human magic in the Mages Guild in Yanille.", "Hmmm, I wonder... Oh. My order. Thank you - mind you don't get any food or drink on the books."),
            Customer(true, "Brambickle", "aluft_gnome_explorer_mountain", "Brave Brambickle is off exploring the Northern peaks of Trollweiss Mountain.", "Brrrr. This will warm me up, I'm bored of snow and Troll food."),
            Customer(true, "Garkor", "mm_garkor", "Garkor. How interesting. I thought he was missing after a gnome glider incident. I'm sure I heard some monkeys in the background when he called.", "You found me. Excellent. I wasn't sure the order would get here."),
            Customer(true, "Ambassador Gimblewap", "aluft_gnome_diplomat_ardougne", "Ambassador Gimblewap is conducting negotiations in Ardougne Castle.", "Many thanks. This will help wile away the time whilst I'm waiting for an audience."),
            Customer(true, "Wingstone", "aluft_gnome_explorer_safari", "Wingstone the explorer is surveying the Southern half of the Kharidian Desert.", "This will hit the spot. Oh yes. Thanks."),
            Customer(true, "Lieutenant Schepbur", "gnome_tortoise_commander", "Lieutenant Schepbur commands the Battle Tortoises on the Khazard Battlefield.", "Soon Gnome Cuisine will take over the world! Thanks."),
            Customer(true, "Hazelmere", "grandtree_hazelmere_multi", "I believe Hazelmere has a hut on an Island East of Yanille.", "*Hazelmere nods his thanks*"),
            Customer(true, "Gnormadium Avlafrim", "gnormadium_avlafrim", "Gnormadium is all the way south in the Feldips.", "Oh my! I've had nothing to eat or drink but chompy birds and smelly water for days. Thank you."),
            )
    }
}

object AluftNpcs : NpcReferences() {
    val gianne_jnr = find("aluft_gnome_delivery_controller")
}

object AluftObjs : ObjReferences() {
    val delivery_box = find("aluft_delivery_box")
    val coins = find("coins")

    val byName: Map<String, ObjType> =
        (GnomeRestaurant.FOODS.flatMap { listOf(it.name, it.premade) } + GnomeRestaurant.HARD_TIPS.map { it.obj })
            .associateWith { find(it) }
}

object AluftVarbits : VarBitReferences() {
    val started = find("aluft_minigame_started")
    val customer = find("aluft_current_customer")
    val order = find("aluft_current_order")
    val easy_deliveries = find("collection_aluft_easy_deliveries")
    val hard_deliveries = find("collection_aluft_hard_deliveries")
}
