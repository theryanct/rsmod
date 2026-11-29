package org.rsmod.content.quests.barbariantraining

import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.taibwowannaitrio.TaiBwoWannaiTrio.Companion.TAI_BWO_WANNAI_TRIO
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Barbarian Training (OSRS Wiki miniquest): Otto Godblessed's nine lessons in Otto's Grotto.
 * Dialogue is the Wiki transcripts ("Transcript:Barbarian Training", "Transcript:Otto Godblessed",
 * resources `*.dialogue`) except lines marked `// Authored (not Wiki)`.
 *
 * Lesson progress lives in the cache varbits of varps `brut_base_1` / `brut_base_3` (which hold
 * nothing but brut bits). Lesson states: 0 untaught, 1 taught, 2 task done (the skill script sets
 * it and says "You feel you have learned more of barbarian ways..."), 3 reported to Otto.
 * - Fishing: `brut_fishing_r` (barbarian rod from under his bed; a leaping catch, Fishing.kt) and
 *   `brut_fishing_s` (barehanded harpoon fishing).
 * - Firemaking: `brut_fire` (oak logs lit with a bow, Firemaking.kt), then `brut_craft_ship` (a
 *   pyre ship with chewed bones, [BarbarianPyres]; the whirlpool into the Ancient Cavern opens at
 *   1, [BarbarianWhirlpool]; the cavern's skeletons give mangled bones and pages, [BarbarianCavern]).
 * - Farming: `brut_farming_planting` (a seed planted without a dibber) and `brut_farming_smashing`
 *   (a sapling's pot smashed), Farming.kt; `brut_smash_pots_automatically` is the pot toggle.
 * - Smithing (after both fishing lessons, and Tai Bwo Wannai Trio): `brut_smith_spear` then
 *   `brut_smith_hasta` on the barbarian anvil (BarbarianSmithing.kt).
 * - Herblore (after the rod lesson): `brut_herb_potion` 0, 1 Otto wants an attack mix, 2 handed
 *   over (every barbarian mix unlocked, Herblore.kt).
 *
 * The miniquest var `brut_miniquest` (dbrow `miniquest_barbariantraining`, end state 10) is 1 once
 * the player agrees to train and 1 + the number of reported lessons after that (authored mapping:
 * the cache only gives the end state); the ninth report completes it via [completeQuest].
 */
class BarbarianTraining
@Inject
constructor(private val npcTypes: NpcTypeList, private val locTypes: LocTypeList) :
    PluginScript() {
    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, BarbarianNpcs.otto, BARBARIAN_TRAINING, wants = { true }) { talk(it) }
        }
        onLocOpLabel(locTypes, BarbarianLocs.bed, "Search") { searchBed() }
        // Once per JVM: the hook is static and JournalStages rejects a second one (test boots).
        if (!journalHooked) {
            JournalStages.register(BARBARIAN_TRAINING) { journalStep(it) }
            journalHooked = true
        }
    }

    private class Option(val text: String, val action: suspend Dialogue.() -> Unit)

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        startDialogue(npc) {
            if (!hasMet()) {
                if (!introduction()) return@startDialogue
                lessons()
                return@startDialogue
            }
            if (player.isQuestComplete(BARBARIAN_TRAINING)) {
                chatNpc(
                    happy,
                    "Welcome back, friend of the spirits. I am humbled in your presence. You are no " +
                        "longer the apprentice, but the master. Seek to inspire all with your " +
                        "daring deeds and legendary feats.",
                )
            } else {
                chatNpc(happy, "Good day to you, hearty warrior! May the spirits guide you.")
                // A report closed before its last page still finishes the miniquest.
                if (allReported()) {
                    finish()
                    return@startDialogue
                }
            }
            if (hasTopMenu()) topMenu() else lessons()
        }
    }

    private fun Dialogue.bit(varbit: VarBitType): Int = player.vars[varbit]

    private fun Dialogue.setBit(varbit: VarBitType, value: Int) {
        VarPlayerIntMapSetter.set(player, varbit, value)
        if (!player.isQuestComplete(BARBARIAN_TRAINING) && bit(BarbarianVarBits.miniquest) > 0) {
            val progress = 1 + reportedCount(player)
            if (progress > player.questState(BARBARIAN_TRAINING) && progress < COMPLETE) {
                player.setQuestState(BARBARIAN_TRAINING, progress)
            }
        }
    }

    private fun Dialogue.hasMet(): Boolean =
        bit(BarbarianVarBits.miniquest) > 0 || BarbarianVarBits.lessons.any { bit(it) > 0 }

    private fun Dialogue.allReported(): Boolean = reportedCount(player) == LESSONS

    /** The training is done: Otto's closing line (transcript, pyre ship / pot smashing reports). */
    private suspend fun Dialogue.finish() {
        chatNpc(
            neutral,
            "And with that, your training is done. You have gone from apprentice, to master. Seek " +
                "to inspire all with your daring deeds and legendary feats.",
        )
        with(access) { completeQuest(BARBARIAN_TRAINING) }
    }

    /** Reports the lesson and finishes the miniquest if it was the last one. */
    private suspend fun Dialogue.reported(): Boolean {
        if (player.isQuestComplete(BARBARIAN_TRAINING) || !allReported()) return false
        finish()
        return true
    }

    /* First conversation */

    /** @return `true` once the player has agreed to train. */
    private suspend fun Dialogue.introduction(): Boolean {
        chatNpc(
            happy,
            "Good day! You seem a hearty warrior. Maybe even some barbarian blood in that body " +
                "of yours?",
        )
        var choice =
            choice4(
                "You think so?",
                1,
                "Who are you and why do you live all the way out here?",
                2,
                "I really don't think I'm related to any barbarian.",
                3,
                "Sorry, I'm too busy to talk about genealogy today.",
                4,
            )
        if (choice == 2) {
            chatPlayer(quiz, "Who are you and why do you live all the way out here?")
            chatNpc(
                neutral,
                "Me? I am Otto, known as the Godblessed. I follow the ways of our barbarian " +
                    "ancestors, communing with the spirits of the dead and teaching their ways to " +
                    "worthy disciples.",
            )
            chatNpc(
                neutral,
                "Perhaps you could be one of them. You look a likely sort to learn of these ways. " +
                    "As I say, you might even have a bit of barbarian blood hidden away in you.",
            )
            choice = 1
        }
        when (choice) {
            3 -> {
                chatPlayer(neutral, "I really don't think I'm related to any barbarian.")
                chatNpc(neutral, "Your scepticism will be your loss.")
                return false
            }
            4 -> {
                chatPlayer(neutral, "Sorry, I'm too busy to talk about genealogy today.")
                chatNpc(neutral, "Well then, we will talk when you learn to be less impetuous.")
                return false
            }
        }
        chatPlayer(quiz, "You think so?")
        if (bit(BarbarianVarBits.miniquest) == 0) {
            player.setQuestState(BARBARIAN_TRAINING, 1 + reportedCount(player))
        }
        chatNpc(
            neutral,
            "Who can tell? My forefathers weren't averse to travelling, so it is possible. They " +
                "tended to cause too much trouble in your so-called civilised lands, however, so " +
                "most returned to their ancestral homes.",
        )
        chatNpc(
            neutral,
            "In any case, given you seem the type, I think you are ready to learn our more secret " +
                "tribal feats for yourself.",
        )
        chatPlayer(happy, "Oh, that sounds interesting. What sort of skills would these be?")
        chatNpc(
            neutral,
            "To begin with, I can supply knowledge in the ways of firemaking, our special rod " +
                "fishing tricks, a selection of spear skills and our agricultural techniques.",
        )
        chatPlayer(quiz, "There are more advanced stages though, going by your description?")
        chatNpc(
            neutral,
            "Your perception is creditable. I can eventually teach of more advanced firemaking " +
                "techniques, and the rod fishing skills are but a preliminary to our special " +
                "potions and brews.",
        )
        chatNpc(neutral, "These secrets must, however, wait until you have mastered the basics.")
        return true
    }

    /* The top menu ("Speaking to Otto after learning of pyre ships", Transcript:Otto Godblessed) */

    private fun Dialogue.hasTopMenu(): Boolean =
        player.isQuestComplete(BARBARIAN_TRAINING) ||
            bit(BarbarianVarBits.craft_ship) > 0 ||
            bit(BarbarianVarBits.farming_smashing) == LESSON_REPORTED

    private suspend fun Dialogue.topMenu() {
        while (true) {
            val training = "Let's talk about my training."
            val options = buildList {
                if (!player.isQuestComplete(BARBARIAN_TRAINING)) add(Option(training) {})
                if (bit(BarbarianVarBits.craft_ship) > 0 && !ownsNotes()) {
                    add(Option("Do you have anything for me?") { notes() })
                }
                if (BarbarianObjs.hastaWork.any { carries(it) }) {
                    add(Option("Can you help me with hastae?") { hastaWork() })
                }
                if (bit(BarbarianVarBits.farming_smashing) == LESSON_REPORTED) {
                    if (bit(BarbarianVarBits.smash_pots) == 1) {
                        add(Option("I'd like to be calmer and not smash my pots.") { potToggle(0) })
                    } else {
                        add(Option("I'd like to smash my pots when planting trees again.") { potToggle(1) })
                    }
                }
                add(Option("Could you tell me more of these spirits you continually refer to?") { spirits() })
            }
            val picked = menu(options.map { it.text } + GOODBYE)
            val option = options.getOrNull(picked)
            if (option == null) {
                chatPlayer(neutral, GOODBYE)
                return
            }
            if (option.text == training) {
                chatPlayer(neutral, training)
                if (!lessons()) return
                continue
            }
            option.action(this)
        }
    }

    private fun Dialogue.carries(obj: ObjType): Boolean = access.invTotal(access.inv, obj) > 0

    private fun Dialogue.ownsNotes(): Boolean =
        carries(BarbarianObjs.my_notes) ||
            access.invTotal(access.bank, BarbarianObjs.my_notes) > 0

    private suspend fun Dialogue.notes() {
        chatPlayer(quiz, "Do you have anything for me?")
        if (access.inv.freeSpace() == 0) {
            chatNpc(neutral, "Come back when you have room in your pack.") // Authored (not Wiki)
            return
        }
        chatNpc(
            neutral,
            "I see you have free space and no way to record any information you may recover from " +
                "the caverns. Please take this book as a record of your researches.",
        )
        access.invAdd(access.inv, BarbarianObjs.my_notes)
        chatPlayer(quiz, "What kind of information are you thinking of?")
        chatNpc(
            neutral,
            "Those who have previously entered the cavern have not all returned. Some of them " +
                "seemed intent upon research and discovery as much as loot and daring deeds.",
        )
        chatNpc(
            neutral,
            "It would be a shame if you were to recover any of their notes and be unable to " +
                "record them handily. I hope the new book will give you space for such discoveries.",
        )
    }

    private suspend fun Dialogue.potToggle(value: Int) {
        val text =
            if (value == 0) "I'd like to be calmer and not smash my pots."
            else "I'd like to smash my pots when planting trees again."
        chatPlayer(neutral, text)
        VarPlayerIntMapSetter.set(player, BarbarianVarBits.smash_pots, value)
        chatNpc(neutral, "Consider it done.")
    }

    private suspend fun Dialogue.spirits() {
        chatPlayer(quiz, "Could you tell me more of these spirits you continually refer to?")
        chatNpc(
            neutral,
            "Certainly, though it is quite simple - they are the barbarians of the past who have " +
                "died in the passing of the years. There are three categories which learned sages " +
                "claim may describe all spirits encountered.",
        )
        chatNpc(
            neutral,
            "The majority are at peace, having died with their ambitions sated, even if this " +
                "ambition was as simple as a glorious death. They can contact those in our world " +
                "in order to spur us on to glory.",
        )
        chatNpc(
            neutral,
            "Of course, they cannot or will not contact all inhabitants of these lands, for not " +
                "all are worthy.",
        )
        chatPlayer(quiz, "So those are the spirits who give us guidance. What of the other sorts?")
        chatNpc(
            neutral,
            "A second category of spirit is made up of those who are not yet at peace. However, " +
                "all that is needed is for their mortal remains to be laid to rest and they will " +
                "join the peaceful majority.",
        )
        chatPlayer(quiz, "I can see the pyres serve this purpose. The final category is also restless?")
        chatNpc(
            neutral,
            "Alas, there is a small minority who will never be at rest. These have been slain in " +
                "moments of insanity by their brothers or by adventurers.",
        )
        chatNpc(
            neutral,
            "They are not at rest and will attack those they blame for their tortured state. They " +
                "are not known, however, for being able to determine this blame with any great " +
                "accuracy, so should be considered dangerous to all.",
        )
        chatPlayer(happy, "Thank you Otto. It makes a bit more sense now.")
    }

    /* Hastae (Transcript:Otto Godblessed, "Can you help me with hastae?") */

    private suspend fun Dialogue.hastaWork() {
        chatPlayer(quiz, "Can you help me with hastae?")
        chatNpc(neutral, "Perhaps. What do you need?")
        val broken = "Can you forge anything from this broken-looking hasta?"
        val toHasta = "Can you convert Zamorakian spears into hastae?"
        val toSpear = "Can you convert Zamorakian hastae into spears?"
        val forget = "Actually, forget it."
        // Authored (not Wiki): only the options for the weapons carried are listed.
        val labels = buildList {
            if (carries(BarbarianObjs.broken_dragon_hasta)) add(broken)
            if (carries(BarbarianObjs.zamorak_spear)) add(toHasta)
            if (carries(BarbarianObjs.zamorak_hasta)) add(toSpear)
            add(forget)
        }
        when (labels[menu(labels)]) {
            broken -> forgeDragonHasta()
            toHasta -> zamorakToHasta()
            toSpear -> zamorakToSpear()
            else -> {
                chatPlayer(neutral, forget)
                chatNpc(neutral, "As you wish.")
            }
        }
    }

    private suspend fun Dialogue.forgeDragonHasta() {
        chatPlayer(quiz, "Can you forge anything from this broken-looking hasta?")
        if (bit(BarbarianVarBits.smith_hasta) < LESSON_REPORTED) {
            chatNpc(
                neutral,
                "Yes, I can work with this, but remember, you cannot comprehend how to wield a " +
                    "hasta until you have learned to create one by following my teachings.",
            )
            mesbox("<col=7f0000>~ WARNING ~ You do not have the requirements to wield a hasta!</col>")
            if (!choice2("Yes", true, "No", false, title = "Do you wish to make a dragon hasta?")) {
                chatPlayer(neutral, "Actually, forget it.")
                chatNpc(neutral, "As you wish.")
                return
            }
        } else {
            chatNpc(neutral, "Yes, I can work with this.")
            if (!choice2("Yes.", true, "No.", false, title = "Do you wish to make a dragon hasta?")) {
                chatPlayer(neutral, "Actually, forget I asked.")
                chatNpc(neutral, "As you wish.")
                return
            }
        }
        if (access.invDel(access.inv, BarbarianObjs.broken_dragon_hasta).failure) return
        access.invAdd(access.inv, BarbarianObjs.dragon_hasta)
        objbox(BarbarianObjs.dragon_hasta, "Otto has created a dragon hasta.")
    }

    private suspend fun Dialogue.zamorakToHasta() {
        chatPlayer(quiz, "Can you convert Zamorakian spears into hastae?")
        chatNpc(
            neutral,
            "Yes, I can convert a Zamorakian spear into a hasta. The spirits require me to request " +
                "300,000 coins from you for this service.",
        )
        if (access.invTotal(access.inv, objs.coins) < ZAMORAK_FEE) {
            chatPlayer(sad, "I can't afford that. Maybe another time.")
            return
        }
        if (!choice2("Yes", true, "No", false, title = "Do you wish to convert your spear?")) {
            chatPlayer(neutral, "Actually, forget it.")
            chatNpc(neutral, "As you wish.")
            return
        }
        if (access.invTotal(access.inv, objs.coins) < ZAMORAK_FEE) return
        if (access.invDel(access.inv, BarbarianObjs.zamorak_spear).failure) return
        access.invDel(access.inv, objs.coins, ZAMORAK_FEE)
        access.invAdd(access.inv, BarbarianObjs.zamorak_hasta)
        objbox(BarbarianObjs.zamorak_hasta, "Otto has converted your spear into a hasta.")
    }

    private suspend fun Dialogue.zamorakToSpear() {
        chatPlayer(quiz, "Can you convert Zamorakian hastae into spears?")
        chatNpc(
            neutral,
            "Yes, I can convert a Zamorakian hasta into a spear. I do not charge for this service.",
        )
        if (!choice2("Yes.", true, "No.", false, title = "Do you wish to convert your hasta?")) {
            chatPlayer(neutral, "Actually, forget I asked.")
            chatNpc(neutral, "As you wish.")
            return
        }
        if (access.invDel(access.inv, BarbarianObjs.zamorak_hasta).failure) return
        access.invAdd(access.inv, BarbarianObjs.zamorak_spear)
        objbox(BarbarianObjs.zamorak_spear, "Otto has converted your hasta into a spear.")
    }

    /* The lesson menu */

    /** @return `false` when the player is done talking (or the miniquest just completed). */
    private suspend fun Dialogue.lessons(): Boolean {
        while (true) {
            val options = lessonOptions()
            if (options.isEmpty()) return true
            val picked = menu(options.map { it.text } + GOODBYE)
            val option = options.getOrNull(picked)
            if (option == null) {
                chatPlayer(neutral, GOODBYE)
                return false
            }
            option.action(this)
            if (reported()) return false
            val more =
                choice2("I seek more knowledge.", true, "I have no more questions at this time.", false)
            if (!more) {
                chatPlayer(neutral, "I have no more questions at this time.")
                chatNpc(neutral, "In that case, farewell.")
                return false
            }
            chatPlayer(quiz, "I seek more knowledge.")
        }
    }

    /** The training options open to the player now, in the transcript's menu order. */
    private fun Dialogue.lessonOptions(): List<Option> {
        val barehanded = bit(BarbarianVarBits.fishing_s)
        val rod = bit(BarbarianVarBits.fishing_r)
        val spear = bit(BarbarianVarBits.smith_spear)
        val hasta = bit(BarbarianVarBits.smith_hasta)
        val herb = bit(BarbarianVarBits.herb_potion)
        val fire = bit(BarbarianVarBits.fire)
        val ship = bit(BarbarianVarBits.craft_ship)
        val planting = bit(BarbarianVarBits.farming_planting)
        val smashing = bit(BarbarianVarBits.farming_smashing)
        return buildList {
            when (barehanded) {
                0,
                1 -> add(Option("Please teach me of your cunning with harpoons.") { harpoons(barehanded) })
                LESSON_DONE -> add(Option("I've fished with my hands!") { fishedWithHands() })
            }
            when (rod) {
                0,
                1 -> add(Option("What can I learn about the use of a fishing rod?") { fishingRod(rod) })
                LESSON_DONE -> add(Option("I've fished with a barbarian rod!") { fishedWithRod() })
            }
            if (barehanded == LESSON_REPORTED && rod == LESSON_REPORTED) {
                if (spear < LESSON_REPORTED) {
                    add(Option("Tell me more about the use of spears.") { spears(spear) })
                } else if (hasta < LESSON_REPORTED) {
                    add(Option("What of the one-handed spears of which you spoke?") { hastae(hasta) })
                }
            }
            if (rod == LESSON_REPORTED && herb < HERB_DONE) {
                if (herb == 1 && hasAttackMix()) {
                    add(Option("I've made a barbarian potion!") { handInMix() })
                } else {
                    add(Option("What was that secret knowledge of herblore we talked of?") { herblore(herb) })
                }
            }
            when {
                fire < LESSON_DONE ->
                    add(Option("I'm ready for your firemaking wisdom. Please instruct me.") { firemaking(fire) })
                fire == LESSON_DONE -> add(Option("I've set fire to logs with a bow!") { litWithBow() })
                ship < LESSON_DONE ->
                    add(Option("I have completed firemaking with a bow. What follows this?") { pyreShips() })
                ship == LESSON_DONE -> add(Option("I've created a pyre ship!") { createdPyreShip() })
            }
            when {
                planting < LESSON_DONE ->
                    add(Option("How can I use my strength in the ways of agriculture?") { agriculture(planting) })
                planting == LESSON_DONE -> add(Option("I've planted seeds with my fists!") { plantedWithFists() })
                smashing < LESSON_DONE ->
                    add(Option("Are there any other fist related farming activities I can learn?") { potSmashing(smashing) })
                smashing == LESSON_DONE -> add(Option("I've smashed a pot whilst farming!") { smashedPot() })
            }
        }
    }

    /** A choice of up to 5 options; longer lists page with "More...". Returns the index picked. */
    private suspend fun Dialogue.menu(labels: List<String>): Int {
        var start = 0
        while (true) {
            val rest = labels.size - start
            val page = if (rest <= MAX_CHOICES) labels.drop(start) else labels.subList(start, start + MAX_CHOICES - 1) + MORE
            val picked =
                when (page.size) {
                    1 -> 0
                    2 -> choice2(page[0], 0, page[1], 1)
                    3 -> choice3(page[0], 0, page[1], 1, page[2], 2)
                    4 -> choice4(page[0], 0, page[1], 1, page[2], 2, page[3], 3)
                    else -> choice5(page[0], 0, page[1], 1, page[2], 2, page[3], 3, page[4], 4)
                }
            if (page[picked] == MORE && rest > MAX_CHOICES) {
                start += MAX_CHOICES - 1
                continue
            }
            return start + picked
        }
    }

    /* Fishing */

    private suspend fun Dialogue.harpoons(state: Int) {
        if (state == 0) setBit(BarbarianVarBits.fishing_s, LESSON_TAUGHT)
        chatPlayer(quiz, "Please teach me of your cunning with harpoons.")
        if (state == 0) {
            chatNpc(
                neutral,
                "To learn more of such as tool, you must first focus your studies on those fish " +
                    "that the tool is used to catch.",
            )
            chatPlayer(confused, "What do you mean?")
            chatNpc(
                neutral,
                "You must catch fish which are usually harpooned, without a harpoon. You will be " +
                    "using your skill and strength.",
            )
            chatPlayer(quiz, "How do you expect me to do that?")
            chatNpc(
                neutral,
                "Use your arm as bait. Wriggle your fingers as if they are a tasty snack and " +
                    "hungry tuna and swordfish will throng to be caught by you.",
            )
            chatPlayer(
                worried,
                "That sounds rather insanely dangerous. I'm glad you didn't mention shark too.",
            )
            chatNpc(
                neutral,
                "Oh, my mind slipped for a moment, this method does indeed work with shark - " +
                    "though in this case the action must be more of a frenzied thrashing of the " +
                    "arm than a wriggle.",
            )
            chatPlayer(sad, "... and I thought fishing was a safe way to pass the time.")
            return
        }
        chatNpc(neutral, "I see you need encouragement in learning the ways of fishing without a harpoon.")
        chatPlayer(worried, "It's not the most safe-sounding task I have ever been given.")
        chatNpc(
            neutral,
            "Neither is it the most deadly. Go now and return when you have drawn a fish from the " +
                "sea, with sheer strength and knowledge of our scaled prey.",
        )
    }

    private suspend fun Dialogue.fishedWithHands() {
        setBit(BarbarianVarBits.fishing_s, LESSON_REPORTED)
        chatPlayer(happy, "I've fished with my hands!")
        chatNpc(neutral, "I sense you have more understanding of harpoons through your studies.")
        chatPlayer(quiz, "Well it was interesting, can I move on to more sane hobbies now?")
        chatNpc(
            neutral,
            "Nothing is sane when one is born knowing only certain death. The spirits approve of " +
                "you however, so death is on your side.",
        )
        chatPlayer(confused, "What is that supposed to mean?")
        chatNpc(
            neutral,
            "I mean that when you eventually die and find peace, at least the spirits you " +
                "encounter will be your friends. Alas for you adventurous sort, the natural ways " +
                "of passing are close to impossible.",
        )
    }

    private suspend fun Dialogue.fishingRod(state: Int) {
        if (state == 0) setBit(BarbarianVarBits.fishing_r, LESSON_TAUGHT)
        chatPlayer(quiz, "What can I learn about the use of a fishing rod?")
        if (state == 0) {
            chatNpc(
                neutral,
                "While you civilised folk use small, weak fishing rods, we barbarians are skilled " +
                    "with heavier tackle. We fish in the lake nearby.",
            )
            chatPlayer(quiz, "So can you teach me of your methods?")
            chatNpc(
                neutral,
                "Certainly. Take the rod from under my bed and fish in the lake. When you have " +
                    "caught a few fish, I am sure you will be ready to talk more with me.",
            )
            chatNpc(neutral, "You will know when you are ready, since inspiration will fill your mind.")
            chatPlayer(quiz, "So I can obtain new foods from these fishing spots?")
            chatNpc(
                neutral,
                "We do not use these fish quite as you might expect. When you return we can speak " +
                    "more of this matter.",
            )
            return
        }
        chatNpc(
            neutral,
            "Alas, I do not sense that you have been successful in your fishing yet. The look in " +
                "your eyes is not that of the osprey.",
        )
        chatPlayer(confused, "Osprey?")
        chatNpc(
            neutral,
            "Legendary birds, which the ignorant call eagles. They prey upon fish. Do as they do " +
                "to gain inspiration.",
        )
    }

    private suspend fun Dialogue.fishedWithRod() {
        setBit(BarbarianVarBits.fishing_r, LESSON_REPORTED)
        chatPlayer(happy, "I've fished with a barbarian rod!")
        chatNpc(neutral, "Your mind is as clear as the waters you have fished. This is good.")
        chatPlayer(
            confused,
            "So what do I do with these fish? They are all bloated and so nasty looking that even " +
                "a starving vulture wouldn't eat one.",
        )
        chatNpc(
            neutral,
            "Patience young one. These are fish which are fat with eggs rather than fat of flesh. " +
                "It is these eggs that are the thing to make use of.",
        )
    }

    /* Firemaking */

    private suspend fun Dialogue.firemaking(state: Int) {
        if (state == 0) setBit(BarbarianVarBits.fire, LESSON_TAUGHT)
        chatPlayer(quiz, "I'm ready for your firemaking wisdom. Please instruct me.")
        if (state == 0) {
            chatNpc(
                neutral,
                "The first point in your progression is that of lighting fires without a tinderbox.",
            )
            chatPlayer(happy, "That sounds pretty useful. Tell me more.")
            chatNpc(
                neutral,
                "For this process you will require a strung bow. You use the bow to quickly rotate " +
                    "pieces of wood against one another. As you rub the wood, it becomes hot, " +
                    "eventually springing into flame.",
            )
            chatPlayer(quiz, "No more secret details?")
            chatNpc(
                neutral,
                "The spirits will aid you. The power they supply will guide your hands. Go and " +
                    "benefit from their guidance upon oak logs.",
            )
            return
        }
        chatNpc(neutral, "By now you know my response.")
        chatPlayer(quiz, "Go and light some oak logs using a strung bow?")
        chatNpc(neutral, "Exactly.")
    }

    private suspend fun Dialogue.litWithBow() {
        setBit(BarbarianVarBits.fire, LESSON_REPORTED)
        chatPlayer(happy, "I've set fire to logs with a bow!")
        chatNpc(happy, "Fine news indeed!")
    }

    private suspend fun Dialogue.pyreShips() {
        if (bit(BarbarianVarBits.craft_ship) == 0) setBit(BarbarianVarBits.craft_ship, LESSON_TAUGHT)
        chatPlayer(quiz, "I have completed firemaking with a bow. What follows this?")
        chatNpc(
            neutral,
            "The next stage is quite complex, so listen well. In order to send our ancestors into " +
                "the spirit world, their mortal remains must be burned with due ceremony.",
        )
        chatNpc(
            neutral,
            "This can only be done close to the water on the shore of the lake, just to our " +
                "north-east. You will recognise the correct places by the ashes to be seen there.",
        )
        chatNpc(
            neutral,
            "You will need to construct a small ship by using an axe upon logs in this area, then " +
                "add the bones of a long dead barbarian hero.",
        )
        chatPlayer(quiz, "Where do I obtain these bones?")
        chatNpc(
            neutral,
            "From the caverns beneath this lake. Many of our ancestors travelled to these caverns " +
                "in order to hunt for glory, but found only death. Their bones must still lie " +
                "inside, their spirits trapped in torment.",
        )
        chatPlayer(
            quiz,
            "So I make sure I am in the right place, then throw these bones on a ceremonial ship " +
                "before I set light to it?",
        )
        chatNpc(
            neutral,
            "Correct. The spirit will ascend to glory while the pyre will send the earthly remains " +
                "to the depths. You will also obtain a closer link to the spirit world.",
        )
        chatNpc(
            neutral,
            "During this heightened contact, any bones you bury will have increased importance to " +
                "the gods. The number of bones that may be buried before the link fades will " +
                "depend on the wood used.",
        )
        chatPlayer(quiz, "Is there anything else I should know?")
        chatNpc(
            neutral,
            "I have little knowledge of the caverns - they are blocked from the sight of the " +
                "spirits with whom I commune. I can only suspect that whatever slew the barbarian " +
                "heroes is indeed mighty.",
        )
        chatNpc(
            neutral,
            "I also suspect that the bones you seek might well be very uncommon, since heroes are " +
                "not found in vast numbers.",
        )
        chatPlayer(quiz, "How do I enter the caverns?")
        chatNpc(
            neutral,
            "Dive into the whirlpool in the lake to the east. The spirits will use their abilities " +
                "to ensure you arrive in the correct location. Be warned, their influence fades, " +
                "so you must find your own way out.",
        )
    }

    private suspend fun Dialogue.createdPyreShip() {
        setBit(BarbarianVarBits.craft_ship, LESSON_REPORTED)
        chatPlayer(happy, "I've created a pyre ship!")
        chatNpc(
            happy,
            "Hail to you, saviour of my ancestors. The spirits herald your presence with a " +
                "spectral fanfare.",
        )
        chatPlayer(happy, "It's good to be appreciated.")
        chatNpc(
            neutral,
            "On this great day you have my eternal thanks. May you find riches while rescuing my " +
                "spiritual ancestors in the caverns for many moons to come.",
        )
    }

    /* Farming */

    private suspend fun Dialogue.agriculture(state: Int) {
        if (state == 0) setBit(BarbarianVarBits.farming_planting, LESSON_TAUGHT)
        chatPlayer(quiz, "How can I use my strength in the ways of agriculture?")
        if (state == 0) {
            chatNpc(
                neutral,
                "Ah, so you wish to get your hands dirty? I can teach you how to plant seeds " +
                    "without the use of a seed dibber.",
            )
            chatPlayer(neutral, "I can handle a little bit of muck. How does this work?")
            chatNpc(
                neutral,
                "The difficulty in this method is providing enough force to deeply root the seed " +
                    "in the ground, yet with enough care so that the the seed itself is not damaged.",
            )
            chatNpc(
                neutral,
                "Practice this. You might fail at first, especially if like many a barbarian, you " +
                    "are not used to holding back. Indeed, it may be wise to avoid using seeds you " +
                    "are not willing to lose.",
            )
            chatPlayer(neutral, "I'll do my best.")
            chatNpc(neutral, "Remember to be calm, and good luck.")
            return
        }
        chatNpc(neutral, "I see you have yet to be successful in planting a seed with your fists.")
        chatPlayer(neutral, "It's definitely one of the more delicate tasks you have provided me.")
        chatNpc(neutral, "Remember to be calm, and good luck.")
    }

    private suspend fun Dialogue.plantedWithFists() {
        setBit(BarbarianVarBits.farming_planting, LESSON_REPORTED)
        chatPlayer(happy, "I've planted seeds with my fists!")
        chatNpc(neutral, "Yes, I sensed you had found success. Well done.")
        chatPlayer(neutral, "It definitely tested my patience.")
        chatNpc(neutral, "Patience comes alongside a strong spirit.")
        chatPlayer(quiz, "I hope you're not saying I'm weak?")
        chatNpc(neutral, "No child, but we all have potential to improve our strength.")
    }

    private suspend fun Dialogue.potSmashing(state: Int) {
        if (state == 0) setBit(BarbarianVarBits.farming_smashing, LESSON_TAUGHT)
        chatPlayer(quiz, "Are there any other fist related farming activities I can learn?")
        if (state == 0) {
            chatNpc(
                neutral,
                "This technique fully embraces your strength as a barbarian. Nuance is not " +
                    "required here. It's about the fine art of smashing pots.",
            )
            chatPlayer(quiz, "Smashing pots? That doesn't sound overly difficult.")
            chatNpc(
                neutral,
                "The secret is how to smash them in a way that doesn't leave debris on the ground, " +
                    "for that would not be of benefit to the environment.",
            )
            chatPlayer(
                quiz,
                "That makes sense. I wouldn't want to be littering shards of pot everywhere. " +
                    "What's the trick?",
            )
            chatNpc(
                neutral,
                "Planting a tree is strenuous work. You need to channel this energy into pure " +
                    "anger. Release all that anger on the pot that contained it, shattering it into " +
                    "dust!",
            )
            chatPlayer(happy, "I'm good at getting angry. I'll give it a try.")
            return
        }
        chatNpc(neutral, "You have not yet attempted to plant a tree. Why not?")
        chatPlayer(neutral, "I've been busy doing other stuff.")
        chatNpc(neutral, "You know your task. Come back when you have completed it.")
    }

    private suspend fun Dialogue.smashedPot() {
        setBit(BarbarianVarBits.farming_smashing, LESSON_REPORTED)
        chatPlayer(happy, "I've smashed a pot whilst farming!")
        // The toggle starts on (Wiki: "can be toggled in the settings menu").
        VarPlayerIntMapSetter.set(player, BarbarianVarBits.smash_pots, 1)
        chatNpc(
            neutral,
            "I can see in your spirit that you have been successful in your latest endeavour.",
        )
        chatPlayer(
            happy,
            "I planted a tree and got really angry. The pot was gone before I even realised.",
        )
        chatNpc(neutral, "It will become more natural with practice.")
    }

    /* Smithing */

    private suspend fun Dialogue.spears(state: Int) {
        val trio = player.isQuestComplete(TAI_BWO_WANNAI_TRIO)
        if (state == 0 && trio) setBit(BarbarianVarBits.smith_spear, LESSON_TAUGHT)
        if (state == LESSON_DONE) setBit(BarbarianVarBits.smith_spear, LESSON_REPORTED)
        chatPlayer(quiz, "Tell me more about the use of spears.")
        when (state) {
            0 -> {
                if (!trio) {
                    chatNpc(
                        neutral,
                        "The next step is to manufacture a spear, suitable for combat. To do so, " +
                            "you must speak with our distant cousins on Karamja, in the village " +
                            "of Tai Bwo Wannai.",
                    )
                    chatPlayer(
                        quiz,
                        "Couldn't you just take a bribe or something? I am sure you could do " +
                            "with some cash.",
                    )
                    chatNpc(
                        neutral,
                        "I am afraid this is a vital step. The spirits foresee that your " +
                            "understanding of spears will increase through your journey there. " +
                            "You may not progress in the use of spears until you have completed " +
                            "this mission.",
                    )
                    return
                }
                chatNpc(
                    neutral,
                    "Many warriors complain that spears are difficult to find, we barbarians thus " +
                        "forge our own.",
                )
                chatPlayer(
                    quiz,
                    "Can I just use some metal on an anvil, or is there something else involved?",
                )
                chatNpc(
                    neutral,
                    "If you use our special barbarian anvil here, you will find it ideal. Other " +
                        "anvils are not sturdy enough or shaped appropriately for the forging " +
                        "work involved. Make any of our spears and return.",
                )
                chatNpc(
                    neutral,
                    "Note well that you will require wood for the spear shafts; the quality of " +
                        "wood must be similar to that of the metal involved.",
                )
            }
            LESSON_TAUGHT -> {
                chatNpc(
                    neutral,
                    "You do not exude the presence of one who has poured his soul into " +
                        "manufacturing spears.",
                )
                chatPlayer(quiz, "The spirits told you?")
                chatNpc(neutral, "Indeed they did. There are no secrets from those who live eternally.")
            }
            else -> {
                chatNpc(
                    neutral,
                    "The manufacture of spears is now yours as a speciality. Use your skill well. " +
                        "In addition I am ready to reveal one-handed spear crafts.",
                )
                chatPlayer(happy, "This sounds interesting indeed.")
            }
        }
    }

    private suspend fun Dialogue.hastae(state: Int) {
        if (state == 0) setBit(BarbarianVarBits.smith_hasta, LESSON_TAUGHT)
        if (state == LESSON_DONE) setBit(BarbarianVarBits.smith_hasta, LESSON_REPORTED)
        chatPlayer(quiz, "What of the one handed spears of which you spoke?")
        when (state) {
            0 -> {
                chatNpc(
                    neutral,
                    "The next step is to manufacture a one-handed version of a spear, suitable " +
                        "for combat. Such a spear is known to us as a hasta.",
                )
                chatPlayer(quiz, "Can't I just pick one up and use it in one hand?")
                chatNpc(
                    neutral,
                    "As you might suspect, our ways require greater understanding than is gained " +
                        "by simply looking at a weapon. It is also the case that the process " +
                        "involves a differently",
                )
                chatNpc(
                    neutral,
                    "balanced spear. Before you may use such a weapon in anger, you must make an " +
                        "example. Only then will you fully understand the poise and techniques " +
                        "involved.",
                )
                chatPlayer(neutral, "So I must manufacture one? I see. This makes sense.")
                chatNpc(
                    neutral,
                    "Indeed. You may use our special anvil for this spear type too. The ways of " +
                        "black and dragon spears are beyond our knowledge, however; these spears " +
                        "may not be created.",
                )
            }
            LESSON_TAUGHT -> {
                chatNpc(
                    neutral,
                    "Take some wood and metal and make a spear upon the nearby anvil, then you " +
                        "may return to me. As an example, you may use bronze bars with normal logs " +
                        "or iron bars with oak logs. If you perform this task I will",
                )
                chatNpc(neutral, "be freed from the spirits complaining of your lack of dedication.")
                chatPlayer(neutral, "I'll be back.")
            }
            else -> {
                chatNpc(
                    neutral,
                    "I see you have constructed your hasta, and are approaching readiness.",
                )
                chatPlayer(quiz, "If I may ask, readiness for what?")
                chatNpc(
                    neutral,
                    "To live life to it's fullest of course - that you may be a peaceful spirit " +
                        "when your time ends.",
                )
            }
        }
    }

    /* Herblore */

    private fun Dialogue.hasAttackMix(): Boolean = BarbarianObjs.attack_mixes.any { carries(it) }

    private suspend fun Dialogue.herblore(state: Int) {
        if (state == 0) setBit(BarbarianVarBits.herb_potion, 1)
        chatPlayer(quiz, "What was that secret knowledge of herblore we talked of?")
        if (state == 0) {
            chatNpc(
                neutral,
                "The secret is linked to the fish in the lake nearby. If you use your knife upon " +
                    "them, several new fishy items will be produced. Fish parts can be used as " +
                    "bait, but the roe and caviar is more useful for us.",
            )
            chatPlayer(quiz, "Do I cook them?")
            chatNpc(
                neutral,
                "Certainly not. Mixing these items with two dose potions is what should be done. " +
                    "This results in a nutritious slop, perfect for healing as well as imparting " +
                    "the effect of the potion.",
            )
            chatNpc(
                neutral,
                "Roe can only be used for some of the more easily combined mixes, while caviar may " +
                    "be used for any of the mixes of which I am aware.",
            )
            chatPlayer(quiz, "What if I only have four dose potions?")
            chatNpc(
                neutral,
                "You are able to decant a four dose potion into an empty vial, thus giving two " +
                    "potions of two doses. This will aid you in the process.",
            )
            chatPlayer(quiz, "I guess you just want me to go away and make one of these potions?")
            chatNpc(
                neutral,
                "Have I become so predictable? But yes, I do indeed require a potion. It is of the " +
                    "highest importance that you bring me a lesser attack potion combined with " +
                    "fish roe.",
            )
            return
        }
        chatNpc(neutral, "Do you have my potion?")
        chatPlayer(quiz, "What was it you needed again?")
        chatNpc(
            neutral,
            "Bring me a lesser attack potion combined with fish roe. There is more importance in " +
                "this than you will ever know.",
        )
    }

    private suspend fun Dialogue.handInMix() {
        val mix = BarbarianObjs.attack_mixes.firstOrNull { carries(it) } ?: return
        // The mix and the lesson change hands together (a close on any page loses nothing).
        if (access.invDel(access.inv, mix).failure) return
        setBit(BarbarianVarBits.herb_potion, HERB_DONE)
        chatPlayer(happy, "I've made a barbarian potion!")
        chatNpc(
            neutral,
            "I will take that off your hands now. I will say no more than that I am eternally " +
                "grateful.",
        )
        chatPlayer(
            confused,
            "I feel I am missing some vital information about your need for this potion, though " +
                "I often have this suspicion.",
        )
        chatNpc(
            neutral,
            "I will not reveal all of my private matters to you. Some secrets are best kept " +
                "rather than revealed.",
        )
    }

    /* Otto's bed */

    private fun ProtectedAccess.searchBed() {
        if (player.vars[BarbarianVarBits.fishing_r] < LESSON_TAUGHT) {
            mes("You search the bed but find nothing of interest.") // Authored (not Wiki)
            return
        }
        if (invTotal(inv, BarbarianObjs.barbarian_rod) > 0) {
            mes("You already have a barbarian rod.") // Authored (not Wiki)
            return
        }
        if (inv.freeSpace() == 0) {
            mes("You don't have enough inventory space to take the rod.") // Authored (not Wiki)
            return
        }
        invAdd(inv, BarbarianObjs.barbarian_rod)
        mes("You find a heavy fishing rod under the bed.") // Authored (not Wiki)
    }

    companion object {
        const val LESSON_TAUGHT = 1
        const val LESSON_DONE = 2
        const val LESSON_REPORTED = 3
        const val HERB_DONE = 2
        /** The dbrow end state (`miniquest_barbariantraining`). */
        const val COMPLETE = 10
        private const val LESSONS = 9
        private const val MAX_CHOICES = 5
        private const val ZAMORAK_FEE = 300_000
        private const val GOODBYE = "I'd better get going."
        private const val MORE = "More..." // Authored (not Wiki)
        private var journalHooked = false

        val BARBARIAN_TRAINING =
            QuestDef(
                name = "Barbarian Training",
                varbit = { BarbarianVarBits.miniquest },
                complete = COMPLETE,
                questPoints = 0,
                // Authored (not Wiki): the miniquest's unlocks, as scroll lines.
                rewards =
                    listOf(
                        "Barbarian Fishing, Herblore,",
                        "Smithing, Firemaking and",
                        "Farming techniques",
                        "Access to the Ancient Cavern",
                    ),
                scrollObj = { BarbarianObjs.barbarian_rod },
                listRow = "miniquest_barbariantraining",
            )

        /** Lessons reported to Otto (0..9). */
        fun reportedCount(player: Player): Int =
            BarbarianVarBits.reported.count { (varbit, done) -> player.vars[varbit] >= done }

        /**
         * The journal snapshot (Quick guide step, 1-based): the first step not yet done, in the
         * Quick guide's order.
         */
        private fun journalStep(player: Player): Int? {
            val v = BarbarianVarBits
            fun at(varbit: VarBitType, value: Int) = player.vars[varbit] >= value
            val done =
                listOf(
                    at(v.fishing_r, 1), at(v.fishing_r, 2), at(v.fishing_r, 2), at(v.fishing_r, 3),
                    at(v.fishing_r, 3), at(v.fishing_s, 1), at(v.fishing_s, 2), at(v.fishing_s, 3),
                    at(v.fire, 1), at(v.fire, 2), at(v.fire, 3), at(v.craft_ship, 1),
                    at(v.craft_ship, 2), at(v.craft_ship, 2), at(v.farming_planting, 1),
                    at(v.farming_planting, 2), at(v.farming_planting, 3), at(v.farming_smashing, 1),
                    at(v.farming_smashing, 2), at(v.farming_smashing, 3), at(v.smith_spear, 1),
                    at(v.smith_spear, 2), at(v.smith_spear, 3), at(v.smith_hasta, 1),
                    at(v.smith_hasta, 2), at(v.smith_hasta, 3), at(v.herb_potion, 1),
                    at(v.herb_potion, 2), at(v.herb_potion, 2),
                )
            val first = done.indexOfFirst { !it }
            return if (first < 0) done.size else first + 1
        }
    }
}

internal object BarbarianNpcs : NpcReferences() {
    val otto = find("brut_otto")
}

internal object BarbarianLocs : LocReferences() {
    val bed = find("brut_barbarian_bed")
}

internal object BarbarianObjs : ObjReferences() {
    val barbarian_rod = find("brut_fishing_rod")
    val attack_mixes = listOf(find("brutal_2dose1attack"), find("brutal_1dose1attack"))
    val my_notes = find("brut_logbook")
    val zamorak_spear = find("zamorak_spear")
    val zamorak_hasta = find("zamorak_hasta")
    val broken_dragon_hasta = find("broken_dragon_hasta")
    val dragon_hasta = find("brut_dragon_spear")
    val hastaWork = listOf(zamorak_spear, zamorak_hasta, broken_dragon_hasta)
}

internal object BarbarianVarBits : VarBitReferences() {
    val fishing_s = find("brut_fishing_s")
    val fishing_r = find("brut_fishing_r")
    val fire = find("brut_fire")
    val herb_potion = find("brut_herb_potion")
    val smith_spear = find("brut_smith_spear")
    val smith_hasta = find("brut_smith_hasta")
    val craft_ship = find("brut_craft_ship")
    val tried_pool = find("brut_tried_pool")
    val prayer_total = find("brut_prayer_total")
    val farming_planting = find("brut_farming_planting")
    val farming_smashing = find("brut_farming_smashing")
    val miniquest = find("brut_miniquest")
    val smash_pots = find("brut_smash_pots_automatically")

    /** Every lesson varbit (any progress means Otto has met the player). */
    val lessons =
        listOf(
            fishing_s,
            fishing_r,
            fire,
            herb_potion,
            smith_spear,
            smith_hasta,
            craft_ship,
            farming_planting,
            farming_smashing,
        )

    /** Each lesson's varbit and its reported value. */
    val reported: List<Pair<VarBitType, Int>> =
        listOf(
            fishing_s to 3,
            fishing_r to 3,
            fire to 3,
            craft_ship to 3,
            herb_potion to 2,
            smith_spear to 3,
            smith_hasta to 3,
            farming_planting to 3,
            farming_smashing to 3,
        )
}
