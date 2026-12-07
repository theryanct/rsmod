package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import java.util.WeakHashMap
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The natural history quiz (Wiki: Natural history quiz, Transcript:Orlando Smith, Plaque (Varrock
 * Museum)), on the cache's vars: varp `vm_nat_his_displays`, `vm_nathis_agreed` (bit 1), one 2-bit
 * counter per display (`vm_nathis_*_display`, 3 = done: cs2 vm_kudos_get_status reads 3 as complete),
 * `vm_nathis_display_alldone` (bits 2-29) and `vm_nathis_got_spiel` (bit 30).
 *
 * - Orlando Smith: the transcript's states (before / agreed, nothing yet / some done / all done:
 *   1,000 Hunter + 1,000 Slayer XP, "You have gained 1000xp in Slayer and Hunter." / after).
 * - Plaques (14 locs, Study): before agreeing, the Wiki message; a finished display gives its name
 *   as a game message; otherwise the `vm_natural_history` interface opens with that creature's
 *   model, the display number, one of the display's six Wiki questions (random, never the one just
 *   asked) and its three answers in the Wiki's order. A right answer counts up the display's
 *   varbit; the third gives 2 kudos ([MuseumKudos]; Wiki: 14 x 2 = 28) and Orlando's lines.
 *
 * Simplified: an answer closes the plaque and Orlando speaks in the chatbox (Study again for the
 * next question); the `vm_nathis_wrong_*` marks are kept hidden. `vm_nathis_got_spiel` is taken as
 * "Orlando's reward given" (the only free flag in the varp; no clientscript reads it). The finished
 * plaque's game message follows the Wiki's one example ("The Giant Snail (Achatina Acidia
 * Giganteus)") with each display's Wiki name. The XP is fixed like a lamp's (rate 1). The
 * natural historians' lectures aren't built (the Wiki maps them on an instance map, so the spawn
 * import skipped them).
 */
class NaturalHistoryQuizScript
@Inject
constructor(private val npcTypes: NpcTypeList, private val diaries: AchievementDiaries) : PluginScript() {
    /** One display: its plaque, counter, models shown, Wiki display number, name and questions. */
    private class Exhibit(
        val plaque: LocType,
        val counter: VarBitType,
        val models: List<ComponentType>,
        val number: Int,
        val title: String,
        val questions: List<Question>,
    )

    /** A Wiki question: its three answers in the Wiki's order, [right] the correct one (0-2). */
    private class Question(val text: String, val answers: List<String>, val right: Int)

    /** The question a player's open plaque shows (the interface closes on logout). */
    private class Asked(val exhibit: Exhibit, val question: Int)

    private val asked = WeakHashMap<Player, Asked>()
    private val lastQuestion = WeakHashMap<Player, Int>()

    private lateinit var exhibits: List<Exhibit>
    private lateinit var allModels: List<ComponentType>

    override fun ScriptContext.startup() {
        exhibits = buildExhibits()
        allModels = exhibits.flatMap { it.models } + QuizComponents.wrong
        with(QuestTalk) { default(npcTypes, QuizNpcs.orlando) { orlando(it) } }
        for (exhibit in exhibits) onOpLoc1(exhibit.plaque) { study(exhibit) }
        QuizComponents.answers.forEachIndexed { index, button ->
            onIfModalButton(button) { pickAnswer(index) }
        }
    }

    /* Orlando Smith */

    private suspend fun ProtectedAccess.orlando(npc: Npc) {
        // Varrock Hard: "Speak to Orlando Smith when you have achieved 153 Kudos."
        if (MuseumKudos.get(player) >= HARD_KUDOS) diaries.complete(player, DiaryTask.VarrockOrlandoKudos)
        when {
            player.vars[QuizVarBits.agreed] == 0 -> startDialogue(npc) { orlandoIntro() }
            player.vars[QuizVarBits.got_spiel] != 0 ->
                startDialogue(npc) { chatNpc(happy, "Thanks for all your help, mate. Hope you enjoy the museum!") }
            allDone() -> orlandoReward(npc)
            exhibits.any { player.vars[it.counter] > 0 } ->
                startDialogue(npc) {
                    chatNpc(happy, "G'day there, mate. How're the display cases coming along?")
                    chatPlayer(neutral, "I'm getting there. I still have a few left to do.")
                    chatNpc(happy, "Bonza, mate. You're doing a great job so far.")
                    chatPlayer(happy, "Righty ho! I'll get back and finish the rest.")
                    chatNpc(happy, "Good luck!")
                }
            else ->
                startDialogue(npc) {
                    chatNpc(happy, "G'day there, mate. How're the display cases coming along?")
                    chatPlayer(neutral, "I haven't had the chance to take a look yet.")
                    chatNpc(happy, "No worries, mate; just have a go when you can.")
                    chatPlayer(neutral, "Will do.")
                }
        }
    }

    private suspend fun Dialogue.orlandoIntro() {
        chatNpc(happy, "G'day there, mate.")
        chatPlayer(confused, "Good day. Are you alright? You look a little lost.")
        chatNpc(sad, "Well, mate, to tell you the truth, I think I've come a gutser with these displays.")
        chatPlayer(confused, "Come a what?")
        chatNpc(
            sad,
            "Gutser and no mistake. Me boss asked me to put together a quiz for the visitors.",
        )
        chatNpc(
            sad,
            "But to be deadset with you, I wasn't paying much attention to me boss over there and " +
                "I've done a bit of a rush job.",
        )
        chatPlayer(neutral, "You mean the natural historian?")
        chatNpc(neutral, "Yep, that's the bloke. Say, mate, you do me a favour?")
        chatPlayer(neutral, "Perhaps. What do you need?")
        chatNpc(
            neutral,
            "Well, you look like a pretty smart cobber. Could you take a look at the display plaques " +
                "and give 'em a runthrough?",
        )
        when (choice2("Sure thing.", true, "No thanks I'm too busy.", false)) {
            true -> {
                chatPlayer(happy, "Sure thing.")
                VarPlayerIntMapSetter.set(player, QuizVarBits.agreed, 1)
                chatNpc(happy, "Bonza, mate! I reckon three questions per case should be bang to rights.")
                chatNpc(happy, "Take a gander at each case and I'll look over your shoulder to give some advice.")
                chatPlayer(happy, "Will do.")
            }
            false -> {
                chatPlayer(neutral, "No thanks. I'm too busy.")
                chatNpc(neutral, "Fair dinkum mate. I'm sure I'll get someone else to help me.")
            }
        }
    }

    private suspend fun ProtectedAccess.orlandoReward(npc: Npc) {
        startDialogue(npc) {
            chatNpc(happy, "G'day there, mate. How're the display cases coming along?")
            chatPlayer(happy, "All done. I've corrected the mistakes.")
            chatNpc(happy, "Beaut' mate! That's the best news I've had all day.")
            chatPlayer(happy, "Glad I could help.")
            chatNpc(
                happy,
                "Right, I'll have a chat to me boss over there and let him know you've helped me out.",
            )
            chatNpc(
                happy,
                "You know, with all this new information you've absorbed, I reckon you can say you're " +
                    "more experienced in Slaying and Hunting now.",
            )
            if (player.vars[QuizVarBits.got_spiel] == 0) {
                VarPlayerIntMapSetter.set(player, QuizVarBits.got_spiel, 1)
                access.statAdvance(stats.slayer, REWARD_XP, rate = 1.0, globalRate = 1.0)
                access.statAdvance(stats.hunter, REWARD_XP, rate = 1.0, globalRate = 1.0)
                access.mes("You have gained 1000xp in Slayer and Hunter.")
            }
            chatPlayer(happy, "Oh, thank you very much.")
            chatNpc(happy, "No worries, mate. You take care now.")
            chatPlayer(happy, "Goodbye.")
        }
    }

    private fun ProtectedAccess.allDone(): Boolean = exhibits.all { player.vars[it.counter] >= DONE }

    /* Plaques */

    private fun ProtectedAccess.study(exhibit: Exhibit) {
        if (player.vars[QuizVarBits.agreed] == 0) {
            mes("This looks like some sort of quiz. I wonder if I can take part...")
            return
        }
        if (player.vars[exhibit.counter] >= DONE) {
            mes(exhibit.title)
            return
        }
        val last = lastQuestion[player]
        var pick = random.of(exhibit.questions.size)
        if (last != null && last == pick) pick = (pick + 1) % exhibit.questions.size
        lastQuestion[player] = pick
        asked[player] = Asked(exhibit, pick)
        val question = exhibit.questions[pick]
        ifOpenMainModal(QuizInterfaces.quiz)
        for (model in allModels) ifSetHide(model, hide = true)
        for (model in exhibit.models) ifSetHide(model, hide = false)
        ifSetText(QuizComponents.display_num, exhibit.number.toString())
        ifSetText(QuizComponents.question, question.text)
        QuizComponents.answers.forEachIndexed { index, answer ->
            ifSetText(answer, question.answers[index])
            ifSetEvents(answer, -1..-1, IfEvent.Op1)
        }
    }

    private suspend fun ProtectedAccess.pickAnswer(index: Int) {
        val open = asked.remove(player) ?: return
        ifClose()
        val exhibit = open.exhibit
        val question = exhibit.questions[open.question]
        if (index != question.right) {
            orlandoSays("Hmm, I don't think that's right, mate. Try again.")
            return
        }
        val count = (player.vars[exhibit.counter] + 1).coerceAtMost(DONE)
        VarPlayerIntMapSetter.set(player, exhibit.counter, count)
        if (count < DONE) {
            orlandoSays("Nice job, mate. That looks about right.")
            return
        }
        MuseumKudos.add(player, DISPLAY_KUDOS)
        mes("You have earned Kudos with the Museum!")
        val finished = allDone()
        startDialogue {
            chatNpcSpecific(ORLANDO, QuizNpcs.orlando, happy, "Nice job, mate. That looks about right.")
            chatNpcSpecific(ORLANDO, QuizNpcs.orlando, happy, "Bonza, mate! I think that's all of them.")
            if (finished) {
                chatNpcSpecific(ORLANDO, QuizNpcs.orlando, happy, "Well done, mate. You finished all of the displays.")
                chatNpcSpecific(
                    ORLANDO,
                    QuizNpcs.orlando,
                    happy,
                    "Come over and have a chat with me. I might have something for you.",
                )
            }
        }
    }

    private suspend fun ProtectedAccess.orlandoSays(text: String) {
        startDialogue { chatNpcSpecific(ORLANDO, QuizNpcs.orlando, happy, text) }
    }

    /* The Wiki's 14 displays (Natural history quiz, answers in the Wiki's order). */

    private fun q(text: String, a: String, b: String, c: String, right: Int) =
        Question(text, listOf(a, b, c), right)

    private fun buildExhibits(): List<Exhibit> =
        listOf(
            Exhibit(
                QuizLocs.plaque_lizard, QuizVarBits.lizard, listOf(QuizComponents.lizard), 4,
                "The Lizard (Lacertilia Giganteus)",
                listOf(
                    q("How does a lizard regulate body heat?", "Chilli sauce", "Fire", "Sunlight", 2),
                    q("Who discovered how to kill lizards?", "Admiral Bake", "The Slayer Masters", "The Wise Old Man", 1),
                    q("How many eyes does a lizard have?", "Two", "Three", "Six", 1),
                    q("What order do lizards belong to?", "Mammal", "Squamata", "Insecta", 1),
                    q("What happens when a lizard becomes cold?", "It becomes sleepy", "It becomes aggressive", "It explodes", 0),
                    q("Lizard skin is made of the same substance as?", "Hair", "Bone", "Wood", 0),
                ),
            ),
            Exhibit(
                QuizLocs.plaque_battle_tortoise, QuizVarBits.tortoise, listOf(QuizComponents.battle_tortoise), 3,
                "The Battle Tortoise (Testudines Giganteus)",
                listOf(
                    q("What is the name of the oldest tortoise ever recorded?", "Healthorg", "Mibbiwocket", "Snookums", 1),
                    q("What is a tortoise's favourite food?", "Sharks", "Kebabs", "Vegetables", 2),
                    q("Name the explorer who discovered the world's oldest tortoise.", "Admiral Bake", "Captain Cook", "Ensign Chef", 0),
                    q("How does the tortoise protect itself?", "Thick skin", "Magic", "Hard shell", 2),
                    q("If a tortoise had twenty rings on its shell, how old would it be?", "Ten years", "Twenty years", "Sixty years", 1),
                    q("Which race breeds tortoises for battle?", "Gnomes", "Orks", "Elves", 0),
                ),
            ),
            Exhibit(
                QuizLocs.plaque_dragon, QuizVarBits.dragon, QuizComponents.dragon, 1,
                "The Dragon (Draconis Rex)",
                listOf(
                    q("What is considered a delicacy by dragons?", "Adventurers", "Runite", "Cheese", 1),
                    q("What is the best defence against a dragon's attack?", "Anti dragon-breath shield", "Rune plate", "Cats", 0),
                    q("How long do dragons live?", "Fifty years", "Forever", "Unknown", 2),
                    q("Which of these is not a type of dragon?", "Coloured", "Elemental", "Ferrous", 1),
                    q("What is the favoured territory of a dragon?", "Swamps", "Old battle sites", "Lumbridge Castle", 1),
                    q("Approximately how many feet tall do dragons stand?", "Twelve", "Six", "Ten", 0),
                ),
            ),
            Exhibit(
                QuizLocs.plaque_wyvern, QuizVarBits.wyvern, listOf(QuizComponents.wyvern), 2,
                "The Wyvern (Draconis Ossis)",
                listOf(
                    q("How did the wyverns die out?", "Climate change", "Disease", "Marauding adventurers", 0),
                    q("How many legs does a wyvern have?", "Two", "Five", "Six", 0),
                    q("Where have wyvern bones been found?", "Ape Atoll", "Al Kharid", "Asgarnia", 2),
                    q("Which genus does the wyvern theoretically belong to?", "Invertebrates", "Reptiles", "Mammals", 1),
                    q("What are the wyverns' closest relations?", "Lizards", "Snakes", "Dragons", 2),
                    q("What is the ambient temperature of wyvern bones?", "Room temperature", "Below room temperature", "Above room temperature", 1),
                ),
            ),
            Exhibit(
                QuizLocs.plaque_snail, QuizVarBits.snail, listOf(QuizComponents.snail), 14,
                "The Giant Snail (Achatina Acidia Giganteus)",
                listOf(
                    q("What is special about the shell of the giant Morytanian snail?", "It glows in the dark", "It is very tasty", "It is resistant to acid", 2),
                    q("How do Morytanian snails capture their prey?", "Aggressive marketing", "Spitting acid", "Hex them until they glow", 1),
                    q("Which of these is a snail byproduct?", "Fireproof oil", "A musical instrument", "Snail-a-cola", 0),
                    q("What does 'Achatina Acidia' mean?", "Giant acid-spitting snail", "Acid-spitting snail", "Giant cheese-spitting snail", 1),
                    q("How do snails move?", "Flapping their wings", "Contracting and stretching", "Hopping about", 1),
                    q("What is the 'trapdoor', which snails use to cover the entrance to their shells called?", "An operculum", "A caldarium", "A tavernium", 0),
                ),
            ),
            Exhibit(
                QuizLocs.plaque_snake, QuizVarBits.snake, listOf(QuizComponents.snake), 13,
                "The Snake (Serpentes Fellis)",
                listOf(
                    q("What is snake venom adapted from?", "Ear wax", "Stomach acid", "Saliva", 1),
                    q("Aside from their noses, what do snakes use to smell?", "Tongue", "Eyes", "Ears", 0),
                    q("If a snake sticks its tongue out at you, what is it doing?", "Being rude", "Seeing how you taste", "Seeing how you smell", 2),
                    q("If some snakes use venom to kill their prey, what do other snakes use?", "Fire", "Constriction", "Magic", 1),
                    q("Lizards and snakes belong to the same order - what is it?", "Squamata", "Insecta", "Sarcopterygii", 0),
                    q("Which habitat do snakes prefer?", "The desert", "The ocean", "Anywhere", 2),
                ),
            ),
            Exhibit(
                QuizLocs.plaque_seaslug, QuizVarBits.seaslug, QuizComponents.seaslugs, 12,
                "The Sea Slug (Opisthobranchia Alucinor)",
                listOf(
                    q("We assume that sea slugs have a stinging organ on their soft skin - what is it called?", "Nematocysts", "Hematocysts", "Pematocysts", 0),
                    q("Why has the museum never examined a live sea slug?", "The sea slugs are shy", "The researchers keep vanishing", "Sea slugs are extinct", 1),
                    q("What do we think the sea slug feeds upon?", "Blood", "Seaweed", "Insects", 1),
                    q("What are the two fangs presumed to be used for?", "Defence or display", "Attacking prey", "Latching on to objects", 0),
                    q("Off of which coastline would you find sea slugs?", "Karamja", "Miscellania", "Ardougne", 2),
                    q("In what way are sea slugs similar to snails?", "They eat lettuce", "They move very slowly", "They have a hard shell", 2),
                ),
            ),
            Exhibit(
                QuizLocs.plaque_monkey, QuizVarBits.monkey, listOf(QuizComponents.monkey), 11,
                "The Monkey (Simiiformes Karamjan)",
                listOf(
                    q("Which type of primates do monkeys belong to?", "Simian", "Hominid", "Lagomorpha", 0),
                    q("Which have the lighter colour: Karamjan or Harmless monkeys?", "They are the same", "Karamjan", "Harmless", 2),
                    q("Monkeys love bananas. What else do they like to eat?", "Chilli", "Seaweed", "Bitternuts", 2),
                    q("There are two known families of monkeys. One is Karamjan, the other is...?", "Pointless", "Harmless", "Hairless", 1),
                    q("What colour mohawk do Karamjan monkeys have?", "Red", "Blue", "Green", 0),
                    q("What have Karamjan monkeys taken a deep dislike to?", "Seaweed", "Chilli", "Taxes", 0),
                ),
            ),
            Exhibit(
                QuizLocs.plaque_kalphite_queen, QuizVarBits.kalphite, listOf(QuizComponents.kalphite_queen), 10,
                "The Kalphite Queen (Kalphiscarabeinae Pasha)",
                listOf(
                    q("Kalphites are ruled by a...?", "King", "Pasha", "Caliph", 1),
                    q("What is the lowest caste in kalphite society?", "Prince", "Soldier", "Worker", 2),
                    q("What are the armoured plates on a kalphite called?", "Hauberk", "Lamellae", "Shield", 1),
                    q("Are kalphites carnivores, herbivores or omnivores?", "Omnivores", "Herbivores", "Carnivores", 2),
                    q("What are kalphites assumed to have evolved from?", "Scarab beetles", "Penguins", "Dragons", 0),
                    q("Name the prominent figure in kalphite mythology?", "Postie Pete", "Scabaras", "Jorral the Historian", 1),
                ),
            ),
            Exhibit(
                QuizLocs.plaque_terrorbird, QuizVarBits.terrorbird, listOf(QuizComponents.terrorbird), 9,
                "The Terrorbird (Aves Terror)",
                listOf(
                    q("What is a terrorbird's preferred food?", "Anything", "Pizza", "Vegetables", 0),
                    q("Who use terrorbirds as mounts?", "Dwarves", "Gnomes", "Goblins", 1),
                    q("Where do terrorbirds get most of their water?", "Streams and rivers", "Licking trees", "Eating plants", 2),
                    q("How many claws do terrorbirds have?", "Two", "Four", "Six", 1),
                    q("What do terrorbirds eat to aid digestion?", "Blurite", "Stones", "Paper", 1),
                    q("How many teeth do terrorbirds have?", "28", "14", "0", 2),
                ),
            ),
            Exhibit(
                QuizLocs.plaque_penguin, QuizVarBits.penguin, listOf(QuizComponents.penguin), 8,
                "The Penguin (Spheniscidae Callidus)",
                listOf(
                    q("Which sense do penguins rely on when hunting?", "Smell", "Taste", "Sight", 2),
                    q("Which skill seems unusual for the penguins to possess?", "Planning", "Fishing", "Sleeping", 0),
                    q("How do penguins keep warm?", "A layer of fat", "Vigorous exercise", "Magic", 0),
                    q("What is the preferred climate for penguins?", "Cold", "Hot", "Damp", 0),
                    q("Describe the behaviour of penguins?", "Social", "Asocial", "Hive", 0),
                    q("When do penguins fast?", "Just before dawn", "During breeding", "During the night", 1),
                ),
            ),
            Exhibit(
                QuizLocs.plaque_mole, QuizVarBits.mole, listOf(QuizComponents.mole), 7,
                "The Giant Mole (Talpidae Wysonian)",
                listOf(
                    q("What habitat do moles prefer?", "Subterranean", "Any", "Subaquatic", 0),
                    q("Why are moles considered to be an agricultural pest?", "They dig holes", "They eat food meant for livestock", "They attack farmers", 0),
                    q("Who discovered giant moles?", "Sir Tiffy Cashien", "Ak-Haranu", "Wyson the Gardener", 2),
                    q("What would you call a group of young moles?", "A litter", "A mess", "A labour", 2),
                    q("What is a mole's favourite food?", "Insects and other invertebrates", "Humans and gnomes", "Seeds and plant roots", 0),
                    q("Which family do moles belong to?", "The Malpidae family", "The Talpidae family", "The Falpidae family", 1),
                ),
            ),
            Exhibit(
                QuizLocs.plaque_camel, QuizVarBits.camel, listOf(QuizComponents.camel), 6,
                "The Camel (Camelus Bactrian)",
                listOf(
                    q("What is produced by feeding chilli to a camel?", "An irate camel", "Toxic dung", "An undead bactrian", 1),
                    q("If an ugthanki has one, how many does a bactrian have?", "One", "Two", "Four", 1),
                    q("Camels: herbivore, carnivore or omnivore?", "Herbivore", "Carnivore", "Omnivore", 2),
                    q("What is the usual mood for a camel?", "Annoyed", "Bemused", "Cheerful", 0),
                    q("Where would you find an ugthanki?", "Al Kharid", "Morytania", "Nowhere", 0),
                    q("Which camel byproduct is known to be very nutritious?", "Milk", "Dung", "Meat", 0),
                ),
            ),
            Exhibit(
                QuizLocs.plaque_leech, QuizVarBits.leech, listOf(QuizComponents.leech), 5,
                "The Giant Leech (Hirudinea Acidia)",
                listOf(
                    q("What is the favoured habitat of leeches?", "Water", "Desert", "Trees", 0),
                    q("What shape is the inside of a leech's mouth?", "Star-shaped", "'X'-shaped", "'Y'-shaped", 2),
                    q("Which of these is not eaten by leeches?", "Meat", "Apples", "Blood", 1),
                    q("What contributed to the giant growth of Morytanian leeches?", "Environment", "Healthy living", "Magic", 0),
                    q("What is special about Morytanian leeches?", "They sing", "They attack by jumping", "They have legs", 1),
                    q("How does a leech change when it feeds?", "It turns blue", "It starts singing", "It doubles in size", 2),
                ),
            ),
        )

    private companion object {
        const val ORLANDO = "Orlando Smith"
        /** A display's counter is done at 3 right answers (cs2 vm_kudos_get_status). */
        const val DONE = 3
        /** Wiki: 2 kudos per display. */
        const val DISPLAY_KUDOS = 2
        /** Wiki: 1,000 XP in both Hunter and Slayer. */
        const val REWARD_XP = 1_000.0
    }
}

internal object QuizNpcs : NpcReferences() {
    /** Orlando Smith (world-spawns npcs_members_infobox.toml 0_27_77_31_28 = Wiki 1759,4956). */
    val orlando = find("vm_nathis_apprentice")
}

internal object QuizInterfaces : InterfaceReferences() {
    val quiz = find("vm_natural_history")
}

internal object QuizComponents : ComponentReferences() {
    val display_num = find("vm_natural_history:vm_nathis_display_num")
    val question = find("vm_natural_history:vm_nathis_question")
    val answers =
        listOf(
            find("vm_natural_history:vm_nathis_answer_01"),
            find("vm_natural_history:vm_nathis_answer_02"),
            find("vm_natural_history:vm_nathis_answer_03"),
        )
    val wrong =
        listOf(
            find("vm_natural_history:vm_nathis_wrong_01"),
            find("vm_natural_history:vm_nathis_wrong_02"),
            find("vm_natural_history:vm_nathis_wrong_03"),
        )
    val battle_tortoise = find("vm_natural_history:vm_nathis_battle_tortoise")
    val camel = find("vm_natural_history:vm_nathis_camel")
    val dragon =
        listOf(
            find("vm_natural_history:vm_nathis_dragon_01"),
            find("vm_natural_history:vm_nathis_dragon_02"),
            find("vm_natural_history:vm_nathis_dragon_03"),
        )
    val kalphite_queen = find("vm_natural_history:vm_nathis_kalphite_queen")
    val lizard = find("vm_natural_history:vm_nathis_lizard")
    val leech = find("vm_natural_history:vm_nathis_leech")
    val penguin = find("vm_natural_history:vm_nathis_penguine")
    val mole = find("vm_natural_history:vm_nathis_mole")
    val monkey = find("vm_natural_history:vm_nathis_monkey")
    val seaslugs =
        listOf(
            find("vm_natural_history:vm_nathis_seaslugs_1"),
            find("vm_natural_history:vm_nathis_seaslugs_2"),
            find("vm_natural_history:vm_nathis_seaslugs_3"),
            find("vm_natural_history:vm_nathis_seaslugs_4"),
        )
    val snail = find("vm_natural_history:vm_nathis_snail")
    val snake = find("vm_natural_history:vm_nathis_snake")
    val terrorbird = find("vm_natural_history:vm_nathis_terrorbird")
    val wyvern = find("vm_natural_history:vm_nathis_wyvern")
}

internal object QuizLocs : LocReferences() {
    /** Plaque (Varrock Museum), Wiki ids 24605-24618. */
    val plaque_lizard = find("vm_plaque_lizard")
    val plaque_battle_tortoise = find("vm_plaque_battle_tortoise")
    val plaque_dragon = find("vm_plaque_dragon")
    val plaque_wyvern = find("vm_plaque_wyvern")
    val plaque_camel = find("vm_plaque_camel")
    val plaque_leech = find("vm_plaque_leech")
    val plaque_mole = find("vm_plaque_mole")
    val plaque_penguin = find("vm_plaque_penguine")
    val plaque_snail = find("vm_plaque_snail")
    val plaque_snake = find("vm_plaque_snake")
    val plaque_monkey = find("vm_plaque_monkey")
    val plaque_seaslug = find("vm_plaque_seaslug")
    val plaque_terrorbird = find("vm_plaque_terrorbird")
    val plaque_kalphite_queen = find("vm_plaque_kalphite_queen")
}

internal object QuizVarBits : VarBitReferences() {
    val agreed = find("vm_nathis_agreed")
    val got_spiel = find("vm_nathis_got_spiel")
    val dragon = find("vm_nathis_dragon_display")
    val penguin = find("vm_nathis_penguin_display")
    val snail = find("vm_nathis_snail_display")
    val lizard = find("vm_nathis_lizard_display")
    val monkey = find("vm_nathis_monkey_display")
    val snake = find("vm_nathis_snake_display")
    val mole = find("vm_nathis_mole_display")
    val camel = find("vm_nathis_camel_display")
    val tortoise = find("vm_nathis_tortoise_display")
    val wyvern = find("vm_nathis_wyvern_display")
    val seaslug = find("vm_nathis_seaslug_display")
    val terrorbird = find("vm_nathis_terrorbird_display")
    val kalphite = find("vm_nathis_kalphite_display")
    val leech = find("vm_nathis_leech_display")
}

/** Varrock Hard's kudos threshold (Wiki). */
private const val HARD_KUDOS = 153
