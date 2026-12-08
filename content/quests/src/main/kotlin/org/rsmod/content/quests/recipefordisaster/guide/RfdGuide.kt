package org.rsmod.content.quests.recipefordisaster.guide

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.bigchompy.BigChompy.Companion.BIG_CHOMPY
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.content.quests.demonslayer.DemonSlayer.Companion.DEMON_SLAYER
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.murdermystery.MurderMystery.Companion.MURDER_MYSTERY
import org.rsmod.content.quests.naturespirit.NatureSpirit.Companion.NATURE_SPIRIT
import org.rsmod.content.quests.recipefordisaster.GUIDE_FREED
import org.rsmod.content.quests.recipefordisaster.RfdLocs
import org.rsmod.content.quests.recipefordisaster.RfdNpcs
import org.rsmod.content.quests.recipefordisaster.RfdStatues
import org.rsmod.content.quests.recipefordisaster.councilLeft
import org.rsmod.content.quests.recipefordisaster.setVarbit
import org.rsmod.content.quests.recipefordisaster.varbit
import org.rsmod.content.quests.witchshouse.WitchsHouse.Companion.WITCHS_HOUSE
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Recipe for Disaster: Freeing the Lumbridge Guide (OSRS Wiki, Transcript:Recipe for
 * Disaster/Freeing the Lumbridge Guide). Cache row `subquest_rfd_lumbridgeguide`, var
 * `100guide_prog`: 1 the Guide inspected, 2 Traiborn's ingredients, 3 all three enchanted, 4 the
 * Cake of Guidance baked, 5 freed. `100guide_eggdone` / `_milkdone` / `_flourdone` mark each quiz
 * passed (Traiborn keeps the enchanted ingredient until all three are done).
 *
 * Simplified: Traiborn's three quizzes run in the chat box (the cache's quiz overlays are not
 * built): the egg quiz shows the person's chathead and three names, the milk quiz asks the Wiki's
 * questions with three answers (the wrong answers are authored), the flour memory test lists the
 * items (authored groups, from the Wiki's examples and the quiz's cache dummy items) then asks.
 * Traiborn's quiz lines are the transcript's.
 */
class RfdGuide
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val xpMods: XpModifiers,
    private val statues: RfdStatues,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(RfdGuide::class.java, "rfd_lumbridge_guide") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf("Aris" to RfdNpcs.aris, "Wizard Traiborn" to GuideNpcs.traiborn).mapValues { npcTypes[it.value] }
    }

    override fun ScriptContext.startup() {
        QuestRewards.register(RFD_GUIDE) {
            for (stat in listOf(stats.cooking, stats.magic)) statAdvance(stat, SKILL_XP * xpMods.get(player, stat))
        }
        statues.register(RfdLocs.statue_guide) { inspect() }
        onOpLocU(RfdLocs.statue_guide, GuideObjs.cake) { free() }
        with(QuestTalk) {
            register(npcTypes, GuideNpcs.traiborn, RFD_GUIDE, wants = { state in GUIDE_INSPECTED until GUIDE_FREED }) {
                talkTraiborn(it)
            }
        }
        for (obj in GuideObjs.enchanted) {
            onOpHeldU(obj, GuideObjs.cake_tin) { prepareCake() }
        }
        for (range in ranges()) onOpLocU(range, GuideObjs.cake_uncooked) { bakeCake() }
    }

    private fun ranges(): List<UnpackedLocType> =
        locTypes.values.filter { type ->
            val named = type.name.equals("Range", ignoreCase = true) || type.name.equals("Cooking range", ignoreCase = true)
            named && type.op.any { it?.trim().equals("Cook", ignoreCase = true) }
        }

    private val ProtectedAccess.state: Int
        get() = player.questState(RFD_GUIDE)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(RFD_GUIDE, value)

    private fun ProtectedAccess.has(obj: ObjType): Boolean = invTotal(inv, obj) > 0

    private fun ProtectedAccess.owns(obj: ObjType): Boolean = has(obj) || invTotal(bank, obj) > 0

    private suspend fun ProtectedAccess.section(
        npc: Npc?,
        title: String,
        conditions: Map<String, () -> Boolean> = emptyMap(),
        options: Map<String, suspend () -> Unit> = emptyMap(),
        rewrites: (String) -> String = { it },
    ) {
        val hooks = SimpleQuestHooks(conditions = conditions, options = options, rewrites = rewrites)
        runQuestSection(npc, dialogue, title, hooks, speakers)
    }

    /* The dining room */

    private fun ProtectedAccess.meetsRequirements(): Boolean =
        stat(stats.cooking) >= COOKING_LEVEL &&
            listOf(BIG_CHOMPY, BIOHAZARD, DEMON_SLAYER, MURDER_MYSTERY, NATURE_SPIRIT, WITCHS_HOUSE).all {
                player.isQuestComplete(it)
            }

    private suspend fun ProtectedAccess.inspect() {
        when {
            state == 0 -> {
                if (!meetsRequirements()) {
                    mes("You don't have the requirements to help the Lumbridge Guide.") // Authored (not Wiki).
                    return
                }
                section(
                    null,
                    "Inspecting the Lumbridge Guide",
                    options = mapOf("Yes, I'm sure I can make a cake." to { setState(GUIDE_INSPECTED) }),
                )
            }
            state >= BAKED ->
                // The transcript's two short exchanges (the cake held / lost) share one section.
                if (owns(GuideObjs.cake)) {
                    startDialogue {
                        chatPlayer(neutral, "I have made the cake!")
                        chatNpcSpecific("Aris", npcTypes[RfdNpcs.aris], neutral, "What do you want? A prize? Use it on the Lumbridge Guide already!")
                    }
                } else {
                    startDialogue {
                        chatPlayer(neutral, "I made the cake... but I lost it.")
                        chatNpcSpecific("Aris", npcTypes[RfdNpcs.aris], neutral, "Best you go see Traiborn again then and see if he can help you.")
                    }
                }
            else -> section(null, "Inspecting the Lumbridge Guide again")
        }
    }

    private suspend fun ProtectedAccess.free() {
        if (state < BAKED || !has(GuideObjs.cake)) return
        invDel(inv, GuideObjs.cake, 1)
        setState(GUIDE_FREED)
        section(null, "Freeing the Lumbridge Guide", rewrites = { it.replace("[number]", councilLeft(player).toString()) })
        completeQuest(RFD_GUIDE)
    }

    /* Wizard Traiborn */

    private fun ProtectedAccess.done(flag: VarBitType): Boolean = varbit(flag) == 1

    private fun ProtectedAccess.allDone(): Boolean = GuideVarBits.done.all { done(it) }

    private suspend fun ProtectedAccess.talkTraiborn(npc: Npc) {
        when {
            state == GUIDE_INSPECTED ->
                section(npc, "Talking to Wizard Traiborn", options = mapOf("Ask about helping the Lumbridge Guide." to { setState(TOLD) }))
            state == TOLD -> quizHub(npc)
            state == ENCHANTED -> replaceIngredients(npc)
            else -> afterBaking(npc)
        }
        // A lost cake after baking: back to the ingredients (Traiborn: "You'll have to make another one!").
        if (state == BAKED && !owns(GuideObjs.cake) && !owns(GuideObjs.cake_uncooked)) setState(ENCHANTED)
    }

    /** "Talking to Wizard Traiborn after baking the Cake of Guidance" (the transcript's lines). */
    private suspend fun ProtectedAccess.afterBaking(npc: Npc) {
        val kept = owns(GuideObjs.cake)
        startDialogue(npc) {
            chatNpc(neutral, "Ello young thingummywut.")
            val ask = choice2("Ask about helping the Lumbridge Guide.", true, "Talk about other issues.", false, title = "Select an option")
            if (!ask) return@startDialogue
            if (kept) {
                chatPlayer(happy, "I made the cake. Just need to go use it now! Thanks for your help!")
                chatNpc(happy, "Wah hey! Good work Bill.")
                chatPlayer(confused, "Who's Bill?")
                chatNpc(neutral, "Who knows!?")
            } else {
                chatPlayer(neutral, "I made the cake... but I lost it.")
                chatNpc(neutral, "Oopsy daisy! You'll have to make another one!")
            }
        }
    }

    /** "Finishing up": Traiborn hands over whichever enchanted ingredient the player is missing. */
    private suspend fun ProtectedAccess.replaceIngredients(npc: Npc) {
        val (egg, flour, milk) = GuideObjs.enchanted.map { !owns(it) && !owns(GuideObjs.cake_uncooked) }
        section(
            npc,
            "Talking to Wizard Traiborn again (2)",
            conditions =
                mapOf(
                    "If the player still has all the ingredients" to { !egg && !flour && !milk },
                    "If the player lost the enchanted egg" to { egg },
                    "If the player lost the enchanted flour" to { !egg && flour },
                    "If the player lost the enchanted milk" to { !egg && !flour && milk },
                ),
            options =
                mapOf(
                    "Ask about helping the Lumbridge Guide." to {
                        val lost = listOf(egg to GuideObjs.enchanted_egg, flour to GuideObjs.enchanted_flour, milk to GuideObjs.enchanted_milk)
                        for ((missing, obj) in lost) if (missing && !inv.isFull()) invAdd(inv, obj, 1)
                    }
                ),
        )
    }

    /** "Talking to Wizard Traiborn again": the ingredient quizzes (the transcript's lines). */
    private suspend fun ProtectedAccess.quizHub(npc: Npc) {
        val egg = has(GuideObjs.egg) && !done(GuideVarBits.egg_done)
        val milk = has(GuideObjs.milk) && !done(GuideVarBits.milk_done)
        val flour = has(GuideObjs.flour) && !done(GuideVarBits.flour_done)
        var quiz = 0
        startDialogue(npc) {
            chatNpc(neutral, "Ello young thingummywut.")
            val ask = choice2("Ask about helping the Lumbridge Guide.", true, "Talk about other issues.", false, title = "Select an option")
            if (!ask) return@startDialogue
            chatPlayer(neutral, "Hi!")
            chatNpc(neutral, "Brought any ingredients?")
            when {
                egg -> {
                    chatPlayer(happy, "Yes, an egg!")
                    chatNpc(neutral, "Egg-cellent...")
                    chatPlayer(neutral, "I can't believe you said that, so I will just pretend you didn't.")
                    chatNpc(
                        neutral,
                        "Boo. Hiss. You're no fun. I will need your help for the enchantment - you must imbue it with knowledge itself. You must complete a quiz to enact the enchantment.",
                    )
                    if (choice2("Okay. Let's start!", true, "Maybe later.", false, title = "Select an option")) {
                        chatPlayer(neutral, "Okay. Let's start!")
                        quiz = EGG
                    } else {
                        chatPlayer(neutral, "Maybe later.")
                        chatNpc(neutral, "Okie dokey, watch out for evil cows.")
                        chatPlayer(neutral, "Erm, okay.")
                    }
                }
                milk -> {
                    chatPlayer(happy, "I've got some milk! Can we enchant it?")
                    chatNpc(
                        neutral,
                        "Mmmm milk. By all means, you're going to have to complete a quiz first to bring forth guidance and enact the enchantment.",
                    )
                    if (choice2("Okay. I'm ready!", true, "Maybe later.", false, title = "Select an option")) {
                        chatPlayer(neutral, "Okay. I'm ready!")
                        quiz = MILK
                    }
                }
                flour -> {
                    chatPlayer(happy, "I have obtained a pot of flour!")
                    chatNpc(
                        neutral,
                        "So you want to enchant it now? You'll have to take active part by completing a little quiz to imbue the flour with knowledge and enact the enchantment.",
                    )
                    if (choice2("Quiz me!", true, "Maybe later.", false, title = "Select an option")) {
                        chatPlayer(neutral, "Quiz me!")
                        quiz = FLOUR
                    }
                }
                else -> {
                    chatPlayer(neutral, "What do I need again?")
                    chatNpc(neutral, "I need you to bring me...")
                    if (!done(GuideVarBits.egg_done)) chatNpc(neutral, "An egg.")
                    if (!done(GuideVarBits.flour_done)) chatNpc(neutral, "A pot of flour.")
                    if (!done(GuideVarBits.milk_done)) chatNpc(neutral, "A bucket of milk.")
                    chatNpc(neutral, "I will then enchant them for you so you can make your Chocolate cake!")
                    chatPlayer(neutral, "Cake of guidance.")
                    chatNpc(neutral, "That's what I said.")
                    chatPlayer(neutral, "I hope you know what you're doing.")
                    chatNpc(neutral, "Of course. Take care, and don't talk to strangers!")
                }
            }
        }
        when (quiz) {
            EGG -> eggQuiz(npc)
            MILK -> milkQuiz(npc)
            FLOUR -> flourQuiz(npc)
        }
    }

    /** Three in a row right enchants it; one wrong starts again (the transcript's "Try again?"). */
    private suspend fun ProtectedAccess.eggQuiz(npc: Npc) {
        var passed = false
        startDialogue(npc) {
            chatNpc(
                neutral,
                "Okay. You will be presented with some people that you may have come across on your travels - it's up to you to recall their names. Guess three correctly without error and you will succeed in enchanting the egg.",
            )
            while (true) {
                var right = 0
                for (round in 0 until ROUNDS) {
                    chatNpc(neutral, "Name that person!")
                    val pick = access.random.of(QUIZ_PEOPLE.size)
                    val (type, name) = QUIZ_PEOPLE[pick]
                    chatNpcSpecific("? ? ? ?", npcTypes[type], neutral, "...") // Authored: the quiz overlay shows the chathead.
                    val names = (0 until 3).map { QUIZ_PEOPLE[(pick + it * 3) % QUIZ_PEOPLE.size].second }.sorted()
                    val answer = choice3(names[0], names[0], names[1], names[1], names[2], names[2], title = "Who is this?") // Authored (not Wiki).
                    if (answer != name) break
                    right++
                    if (right == 1) chatNpc(neutral, "Correct - and now the second character:")
                    if (right == 2) chatNpc(neutral, "Correct - and now the third and final character:")
                }
                if (right == ROUNDS) {
                    chatNpc(happy, "Congratulations!")
                    chatNpc(neutral, "That's correct.")
                    chatPlayer(neutral, "That wasn't so bad. Now what?")
                    chatNpc(neutral, "Well, there is the case of the magic words of enchantment - repeat after me:")
                    chatNpc(neutral, "Dandolino Zadribrim!")
                    chatPlayer(neutral, "Dandy lino zadim!")
                    chatNpc(neutral, "Not quite, but it'll do. I will hold onto the Enchanted Egg for you until you need it.")
                    passed = true
                    break
                }
                chatNpc(neutral, "Nope, that's not right, you'll have to start again.")
                if (!choice2("Okay. Let's start!", true, "No thanks.", false, title = "Try again?")) break
            }
        }
        if (passed) enchanted(npc, GuideObjs.egg, GuideVarBits.egg_done)
    }

    private suspend fun ProtectedAccess.milkQuiz(npc: Npc) {
        var passed = false
        startDialogue(npc) {
            chatNpc(
                neutral,
                "Okay. You must answer 3 general questions about our lands correctly without getting one wrong. You have as many chances as you need.",
            )
            var right = 0
            while (right < ROUNDS) {
                mesbox("--- Question ${right + 1} ---")
                val q = MILK_QUESTIONS[access.random.of(MILK_QUESTIONS.size)]
                val options = q.options.sorted()
                val answer = choice3(options[0], options[0], options[1], options[1], options[2], options[2], title = q.question)
                if (answer != q.answer) {
                    chatNpc(neutral, "That's not right. You'll have to start again.")
                    right = 0
                    if (!choice2("Okay. I'm ready!", true, "Maybe later.", false, title = "Select an option")) return@startDialogue
                    continue
                }
                right++
                when (right) {
                    1 -> chatNpc(happy, "Correct! Good job! Two more to go.")
                    2 -> chatNpc(happy, "Correct! Well done. One more to go.")
                    else -> chatNpc(happy, "Correct! Well done. That's all three answered!")
                }
            }
            chatNpc(neutral, "That's correct.")
            chatPlayer(neutral, "Now what?")
            chatNpc(neutral, "Repeat after me... Skalindom Ralinaplo.")
            chatPlayer(neutral, "Skelly domy ralipo!")
            chatNpc(neutral, "....Close enough. The milk has now been enchanted!")
            chatPlayer(neutral, "You're making this up aren't you?")
            chatNpc(neutral, "How dare you! Now get me the next ingredient! I will hold onto the Enchanted Milk for you until you need it.")
            passed = true
        }
        if (passed) enchanted(npc, GuideObjs.milk, GuideVarBits.milk_done)
    }

    private suspend fun ProtectedAccess.flourQuiz(npc: Npc) {
        var passed = false
        startDialogue(npc) {
            chatNpc(
                neutral,
                "For enchanting this item you will be shown a selection of items, when you stop viewing this selection you'll have to answer three questions correctly in a row and then the flour will be enchanted with guidance.",
            )
            var right = 0
            while (right < ROUNDS) {
                val set = FLOUR_SETS[access.random.of(FLOUR_SETS.size)]
                mesbox(set.items.joinToString(", "))
                val options = set.options.sorted()
                val answer = choice3(options[0], options[0], options[1], options[1], options[2], options[2], title = set.question)
                if (answer != set.answer) {
                    chatNpc(neutral, "Sorry, that's not right. You'll have to start again.")
                    right = 0
                    if (!choice2("Quiz me!", true, "No thanks.", false, title = "Try again?")) return@startDialogue
                    continue
                }
                right++
                when (right) {
                    1 -> chatNpc(happy, "That's correct - onto the second set!")
                    2 -> chatNpc(happy, "Correct - and now the third and final set:")
                }
            }
            chatNpc(neutral, "That's correct.")
            chatPlayer(neutral, "And that's it?")
            chatNpc(neutral, "You have to repeat the magic words of course!")
            chatPlayer(neutral, "Oh, of course...")
            chatNpc(neutral, "Splendidium romelno!")
            chatPlayer(neutral, "Spendy dum romeo!")
            chatNpc(neutral, "We shall make a wizard of you yet. I will hold onto the enchanted flour for you until you need it.")
            passed = true
        }
        if (passed) enchanted(npc, GuideObjs.flour, GuideVarBits.flour_done)
    }

    /** Traiborn keeps the ingredient; the third one done hands all three back, enchanted. */
    private suspend fun ProtectedAccess.enchanted(npc: Npc, raw: ObjType, flag: VarBitType) {
        if (!has(raw)) return
        invDel(inv, raw, 1)
        setVarbit(flag, 1)
        if (!allDone()) return
        setState(ENCHANTED)
        for (obj in GuideObjs.enchanted) invAdd(inv, obj, 1)
        startDialogue(npc) {
            chatPlayer(neutral, "So I've enchanted all three ingredients now?")
            chatNpc(neutral, "Indeed, best you go bake the cake! You can do it the same way as making an ordinary cake.")
            chatPlayer(neutral, "Thank you.")
        }
    }

    /* The Cake of Guidance */

    private fun ProtectedAccess.prepareCake() {
        if (!GuideObjs.enchanted.all { has(it) }) {
            mes("You need the enchanted egg, milk and flour to make the Cake of Guidance.") // Authored (not Wiki).
            return
        }
        for (obj in GuideObjs.enchanted) invDel(inv, obj, 1)
        invDel(inv, GuideObjs.cake_tin, 1)
        invAdd(inv, GuideObjs.cake_uncooked, 1)
        mes("You mix the enchanted ingredients in the cake tin.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.bakeCake() {
        invDel(inv, GuideObjs.cake_uncooked, 1)
        invAdd(inv, GuideObjs.cake, 1)
        mes("You cook the Cake of Guidance.") // Authored (not Wiki).
        if (state == ENCHANTED) setState(BAKED)
    }

    private class MilkQuestion(val question: String, val answer: String, wrong: List<String>) {
        val options = listOf(answer) + wrong
    }

    private class FlourSet(val items: List<String>, val question: String, val answer: String, wrong: List<String>) {
        val options = listOf(answer) + wrong
    }

    companion object {
        const val GUIDE_INSPECTED = 1
        const val TOLD = 2
        const val ENCHANTED = 3
        const val BAKED = 4

        private const val EGG = 1
        private const val MILK = 2
        private const val FLOUR = 3
        private const val ROUNDS = 3
        private const val COOKING_LEVEL = 40
        private const val SKILL_XP = 2500.0

        /** The egg quiz's people (the cache's "? ? ? ?" chathead npcs; names per the Wiki table). */
        private val QUIZ_PEOPLE: List<Pair<NpcType, String>> by lazy {
            listOf(
                GuideNpcs.reldo to "Reldo",
                GuideNpcs.velorina to "Velorina",
                GuideNpcs.ali to "Ali Morrisane",
                GuideNpcs.unferth to "Unferth",
                GuideNpcs.gertrude to "Gertrude",
                GuideNpcs.hetty to "Hetty",
                GuideNpcs.pete to "Pirate Pete",
                GuideNpcs.lathas to "King Lathas",
            )
        }

        /** The Wiki's milk questions and answers; the two wrong answers each are authored. */
        private val MILK_QUESTIONS =
            listOf(
                MilkQuestion("Combat level of Goblins near Lumbridge?", "2", listOf("5", "13")),
                MilkQuestion("Defence level to wear a Mystic Hat?", "20", listOf("1", "40")),
                MilkQuestion("Glass vial is to 33 as a glass orb is to...", "46", listOf("40", "52")),
                MilkQuestion("A gold ring is to 5 as a holy symbol is to...", "16", listOf("8", "20")),
                MilkQuestion("GP to bribe the Al Kharid toll gate guard?", "10", listOf("5", "50")),
                MilkQuestion("Howling one way, buzzing the other: where am I?", "Catherby", listOf("Seers' Village", "Canifis")),
                MilkQuestion("I'm in a bar west of Pollnivneach. Where am I?", "Bandit Camp", listOf("Nardah", "Sophanem")),
                MilkQuestion("Fire Strike fires x Wind Strike airs + Earth Wave earths?", "10", listOf("7", "12")),
                MilkQuestion("The River Salve runs from...", "North to south", listOf("South to north", "East to west")),
                MilkQuestion("What doesn't lie between Morytania and Asgarnia?", "Keep Le Faye", listOf("Varrock", "Draynor Village")),
                MilkQuestion("What ingredients are used in a cake?", "Flour, eggs, milk", listOf("Flour, water, milk", "Eggs, milk, sugar")),
                MilkQuestion("Which tower is closest to the Crafting Guild?", "Dark Wizards' Tower", listOf("Wizards' Tower", "Tower of Life")),
                MilkQuestion("Nearest guild to the Fishing Platform?", "Legends'", listOf("Fishing", "Ranging")),
            )

        /** Memory-test groups (authored from the Wiki's example questions and the quiz's dummy items). */
        private val FLOUR_SETS =
            listOf(
                FlourSet(
                    listOf("Mind Talisman", "Pike", "Fire Rune", "Potato seed", "Lobster", "Tinderbox", "Bronze axe", "Onion seed", "Druid pouch", "Mithril arrow"),
                    "Which item began with the letter 'm'?",
                    "Mind Talisman",
                    listOf("Air Talisman", "Trout"),
                ),
                FlourSet(
                    listOf("Maple Longbow", "Magic Shortbow", "Black Longsword", "Fire Rune", "Chaos Rune", "Magic Logs", "Pike", "Tomato seed", "Druid pouch", "Tinderbox"),
                    "How many weapons were you shown?",
                    "Three",
                    listOf("Two", "Four"),
                ),
                FlourSet(
                    listOf("Fire Rune", "Chaos Rune", "Book of Balance", "Magic Logs", "Pike", "Lobster", "Onion seed", "Potato seed", "Bronze axe", "Mithril arrow"),
                    "How many types of rune were there?",
                    "Two",
                    listOf("One", "Three"),
                ),
                FlourSet(
                    listOf("Book of Balance", "Magic Logs", "Pike", "Water Rune", "Air Rune", "Tomato seed", "Lobster", "Tinderbox", "Mithril arrow", "Druid pouch"),
                    "Which of the following items were NOT shown to you?",
                    "Trout",
                    listOf("Pike", "Lobster"),
                ),
                FlourSet(
                    listOf("Book of Balance", "Magic Logs", "Pike", "Fire Rune", "Onion seed", "Bronze axe", "Lobster", "Water Rune", "Potato seed", "Tinderbox"),
                    "Which items were amongst those you were shown?",
                    "Book of Balance, Magic Logs, Pike",
                    listOf("Trout, Magic Logs, Pike", "Book of Balance, Yew Logs, Pike"),
                ),
            )

        val RFD_GUIDE =
            QuestDef(
                name = "Freeing the Lumbridge Guide",
                varbit = { GuideVarBits.quest },
                complete = GUIDE_FREED,
                questPoints = 1,
                rewards = listOf("2,500 Cooking XP", "2,500 Magic XP"),
                scrollObj = { GuideObjs.cake },
                listRow = "subquest_rfd_lumbridgeguide",
            )
    }
}

internal object GuideNpcs : NpcReferences() {
    val traiborn = find("traiborn")
    val reldo = find("100guide_reldo_normal")
    val velorina = find("100guide_ahoy_velorina")
    val ali = find("100guide_feud_ali_m")
    val unferth = find("100guide_twocats_unferth_bald")
    val gertrude = find("100guide_gertrude")
    val hetty = find("100guide_hetty")
    val pete = find("100guide_deal_pete")
    val lathas = find("100guide_kinglathas")
}

internal object GuideObjs : ObjReferences() {
    val egg = find("egg")
    val milk = find("bucket_milk")
    val flour = find("pot_flour")
    val enchanted_egg = find("100guide_egg")
    val enchanted_milk = find("100guide_bucket_milk")
    val enchanted_flour = find("100guide_pot_flour")
    /** Egg, flour, milk: the order of Traiborn's "lost" lines. */
    val enchanted = listOf(enchanted_egg, enchanted_flour, enchanted_milk)
    val cake_tin = find("cake_tin")
    val cake_uncooked = find("100guide_guidecake_uncooked")
    val cake = find("100guide_guidecake")
}

internal object GuideVarBits : VarBitReferences() {
    val quest = find("100guide_prog")
    val egg_done = find("100guide_eggdone")
    val milk_done = find("100guide_milkdone")
    val flour_done = find("100guide_flourdone")
    val done = listOf(egg_done, milk_done, flour_done)
}
