package org.rsmod.content.quests.contact

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.framework.CompletionVar
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper.Companion.ICTHLARINS_LITTLE_HELPER
import org.rsmod.content.quests.princeali.PrinceAliRescue.Companion.PRINCE_ALI_RESCUE
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.stat.StatType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Contact! (OSRS Wiki "Contact!", "Transcript:Contact!", `contact.dialogue`). Cache varbit
 * `contact` (bits 0-7 of `contact_master`), end state 130 (dbrow `quest_contact`); the stages
 * follow Quest Helper's Contact helper:
 * - 0 the High Priest of Icthlarin (Icthlarin's Little Helper and Prince Ali Rescue done) asks for
 *   help ("Yes." -> 10), cut scene 1 (Coenus on the bridge) -> 20; asking "Is there any way into
 *   Menaphos from below?" -> 30 (see Jex).
 * - 30 Jex's go-ahead -> 40 (`contact_people_vis`: the temple trapdoor opens, the cellar guards
 *   show). 40 the Sophanem Dungeon ([ContactDungeon]): the right ladder to Kaleef's chasm, his body
 *   has the parchment; reading it -> 50. 50 Maisa wants proof (Draynor Village, Leela) -> 60.
 * - 60 Osman in Al Kharid ("It could drive a wedge between the Menaphite cities." -> 70); 70 Osman
 *   outside Sophanem, cut scene 2 -> 80. 80 down the chasm ladder: cut scene 3 and the Giant Scarab
 *   (90 the fight, 100 joined by its summons); killed -> 110, the keris on the ground and Osman. 110
 *   Osman -> 120; 120 the High Priest -> 130.
 *
 * Simplified: the cut scenes are dialogue; Maisa's and Osman's menus re-ask through the first
 * conversation's options (the Wiki's "above"). Lines marked "Authored (not Wiki)" fill gaps.
 */
class Contact
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
    private val npcRepo: NpcRepository,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val dialogue by lazy {
        QuestDialogue.load(Contact::class.java, "contact").also { loaded ->
            // The re-ask menus' "above" options run the first conversation's branch of that label.
            splice(loaded, IDEAS_AGAIN, AFTER_CUT_SCENE)
            splice(loaded, OSMAN_AGAIN, OSMAN_FIRST)
        }
    }

    private fun splice(loaded: QuestDialogue, section: String, source: String) {
        fun walk(nodes: List<Node>) {
            for (node in nodes) {
                val only = node.children.singleOrNull()
                if (node is Node.Option && only is Node.Action && only.tag == "above") {
                    node.children.clear()
                    node.children += loaded.branch(source, node.label)
                } else {
                    walk(node.children)
                }
            }
        }
        walk(loaded.section(section))
    }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "High Priest" to ContactNpcs.high_priest_vis,
            "Coenus" to ContactNpcs.coenus,
            "Jex" to ContactNpcs.jex,
            "Maisa" to ContactNpcs.maisa,
            "Osman" to ContactNpcs.osman,
            "Sophanem Guard" to ContactNpcs.guard_male_vis,
            "Bank Guard" to ContactNpcs.guard_male_vis,
        )
    }

    override fun ScriptContext.startup() {
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(CONTACT) {
            statAdvance(stats.thieving, REWARD_THIEVING_XP * xpMods.get(player, stats.thieving))
            invAddOrDrop(objRepo, ContactObjs.lamp)
        }
        with(QuestTalk) {
            register(
                npcTypes,
                ContactNpcs.high_priest_vis,
                CONTACT,
                wants = { player.isQuestComplete(ICTHLARINS_LITTLE_HELPER) && state < COMPLETE },
            ) {
                talkHighPriest(it)
            }
            forwardBase(npcTypes, ContactNpcs.high_priest_town, ContactNpcs.high_priest_vis)
            default(npcTypes, ContactNpcs.jex, CONTACT, wants = { state in TO_JEX until COMPLETE }) {
                talkJex(it)
            }
            default(npcTypes, ContactNpcs.maisa, CONTACT, wants = { state in INVESTIGATE until COMPLETE }) {
                talkMaisa(it)
            }
            forwardBase(npcTypes, ContactNpcs.maisa_base, ContactNpcs.maisa)
            // Al Kharid's Osman, and the multinpcs showing him outside Sophanem (70/80) and in the
            // chasm (110): all run osman's conversations, told apart by the spawned base.
            register(npcTypes, ContactNpcs.osman, CONTACT, wants = { wantsOsman() }) { talkOsman(it) }
            forwardBase(npcTypes, ContactNpcs.osman_desert, ContactNpcs.osman)
            forwardBase(npcTypes, ContactNpcs.osman_cave, ContactNpcs.osman)
            for (guard in listOf(ContactNpcs.guard_male_vis, ContactNpcs.guard_female_vis)) {
                default(npcTypes, guard) { talkGuard(it) }
            }
            forwardBase(npcTypes, ContactNpcs.guard_male, ContactNpcs.guard_male_vis)
            forwardBase(npcTypes, ContactNpcs.guard_female, ContactNpcs.guard_female_vis)
        }
        onOpHeld1(ContactObjs.parchment) { readParchment() }
        onOpHeld1(ContactObjs.lamp) { rubLamp() }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(CONTACT)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(CONTACT, value)
    }

    private fun ProtectedAccess.setVarbit(type: org.rsmod.game.type.varbit.VarBitType, value: Int) {
        VarPlayerIntMapSetter.set(player, type, value)
    }

    private fun ProtectedAccess.ownsKeris(): Boolean =
        ContactObjs.kerises.any { invTotal(inv, it) + invTotal(worn, it) + invTotal(bank, it) > 0 }

    /* Dialogue plumbing */

    /**
     * Hooks for one conversation: [conditions] by Wiki text, [options] by label, [boxes] by text;
     * the transcript's quest=no options ([HIDDEN], other conversations) stay out of the menus.
     */
    private class Hooks(
        private val conditions: Map<String, () -> Boolean> = emptyMap(),
        private val options: Map<String, suspend () -> Unit> = emptyMap(),
        private val boxes: Map<String, suspend Dialogue.() -> Boolean> = emptyMap(),
    ) : QuestDialogueHooks {
        override fun visible(label: String): Boolean = label !in HIDDEN

        override fun condition(text: String): Boolean = conditions[text]?.invoke() ?: false

        override suspend fun Dialogue.onOption(label: String) {
            options[label]?.invoke()
        }

        override suspend fun Dialogue.onBox(text: String): Boolean = boxes[text]?.invoke(this) ?: false
    }

    private suspend fun ProtectedAccess.play(npc: Npc?, nodes: List<Node>, hooks: QuestDialogueHooks) {
        val run: suspend Dialogue.() -> Unit = { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
        if (npc != null) startDialogue(npc, conversation = run) else startDialogue(run)
    }

    private suspend fun ProtectedAccess.play(npc: Npc?, section: String, hooks: QuestDialogueHooks = Hooks()) {
        play(npc, dialogue.section(section), hooks)
    }


    /* The High Priest */

    private suspend fun ProtectedAccess.talkHighPriest(npc: Npc) {
        when (state) {
            NOT_STARTED -> startQuest(npc)
            STARTED -> {
                play(null, CUT_SCENE_1)
                setState(CUT_SCENE_SEEN)
                askIdeas(npc, AFTER_CUT_SCENE)
            }
            CUT_SCENE_SEEN -> askIdeas(npc, IDEAS_AGAIN)
            TO_JEX -> play(npc, "Talking to High Priest again, before visiting Jex")
            in INVESTIGATE until REPORT -> play(npc, "Talking to High Priest, before entering the cellar")
            REPORT -> {
                play(npc, "Contact established")
                completeQuest(CONTACT) // Rewards come from the reward hook.
            }
        }
    }

    private suspend fun ProtectedAccess.startQuest(npc: Npc) {
        val ready = player.isQuestComplete(PRINCE_ALI_RESCUE)
        val hooks =
            Hooks(
                conditions =
                    mapOf(
                        "If continuing from Icthlarin's Little Helper:" to { false },
                        "If coming back to the High Priest:" to { true },
                        "If the player lacks the requirements for Contact!" to { !ready },
                    ),
                options = mapOf("Yes." to { setState(STARTED) }),
            )
        play(npc, "Talking to the High Priest", hooks)
        if (state != STARTED) return
        play(null, CUT_SCENE_1)
        setState(CUT_SCENE_SEEN)
        askIdeas(npc, AFTER_CUT_SCENE)
    }

    /** The ideas menu; "from below" points the player at Jex (-> 30). */
    private suspend fun ProtectedAccess.askIdeas(npc: Npc, section: String) {
        val hooks = Hooks(options = mapOf(FROM_BELOW to { if (state == CUT_SCENE_SEEN) setState(TO_JEX) }))
        play(npc, section, hooks)
    }

    /* Jex */

    private suspend fun ProtectedAccess.talkJex(npc: Npc) {
        val now = state
        when {
            now == TO_JEX -> {
                play(npc, "Talking to Jex")
                setState(INVESTIGATE)
                setVarbit(ContactVarBits.people_vis, 1)
            }
            now in INVESTIGATE until OSMAN_INSIDE && player.vars[ContactVarBits.been_downstairs] == 0 ->
                play(npc, "Talking to Jex again, before entering the cellar")
            now in INVESTIGATE until OSMAN_INSIDE -> play(npc, "Talking to Jex, after entering the tunnels")
            now in OSMAN_INSIDE until COMPLETE -> play(npc, dialogue.section(JEX_CLUBBED), Hooks())
            else ->
                startDialogue(npc) {
                    chatNpc(neutral, "Welcome to the Temple of the Lesser Gods.") // Authored (not Wiki).
                }
        }
    }

    /* The cellar guards */

    private suspend fun ProtectedAccess.talkGuard(npc: Npc) {
        val hooks =
            Hooks(
                conditions =
                    mapOf(
                        "If the player has a tinderbox:" to { carries(ContactObjs.tinderbox) },
                        "If the player doesn't have a tinderbox:" to { !carries(ContactObjs.tinderbox) },
                        "If the player has a lit or unlit torch:" to { hasTorch() },
                        "If the player doesn't have a lit or unlit torch:" to { !hasTorch() },
                    ),
                boxes =
                    mapOf(
                        "The guard hands you a tinderbox in exchange for 50 coins." to
                            { buy(ContactObjs.tinderbox, TINDERBOX_PRICE) },
                        "The guard hands you an unlit torch in exchange for 200 coins." to
                            { buy(ContactObjs.torch_unlit, TORCH_PRICE) },
                    ),
            )
        play(npc, "Talking to Sophanem Guard, before entering the tunnels", hooks)
    }

    private fun ProtectedAccess.hasTorch(): Boolean =
        carries(ContactObjs.torch_unlit) || carries(ContactObjs.torch_lit)

    /** A guard's sale: false shows the Wiki box (paid), true skips it (short of coins). */
    private suspend fun Dialogue.buy(obj: org.rsmod.game.type.obj.ObjType, price: Int): Boolean {
        val access = access
        if (access.invTotal(access.inv, ContactObjs.coins) < price) {
            mesbox("You don't have enough coins.") // Authored (not Wiki).
            return true
        }
        access.invDel(access.inv, ContactObjs.coins, price)
        access.invAddOrDrop(objRepo, obj)
        return false
    }

    /* Kaleef's parchment */

    private suspend fun ProtectedAccess.readParchment() {
        startDialogue {
            // Transcript:Parchment (Contact!).
            mesbox(
                "Kaleef<br><br>Your mission is to relieve our agent inside Menaphos. We know of a tunnel " +
                    "beneath the Temple of the Lesser Gods you can use to bypass the lockdown."
            )
            mesbox(
                "Be vigilant of traps and the hostile natives. They're about as welcoming as the " +
                    "Menaphites, only slightly better looking.<br><br>Os"
            )
        }
        if (state == INVESTIGATE) setState(PARCHMENT_READ)
    }

    /* Maisa */

    private suspend fun ProtectedAccess.talkMaisa(npc: Npc) {
        val now = state
        when {
            now == INVESTIGATE && player.vars[ContactVarBits.found_kaleef] == 0 ->
                startDialogue(npc) {
                    chatNpc(neutral, "Who goes there? Stay back!") // Authored (not Wiki).
                }
            now in INVESTIGATE..PARCHMENT_READ -> askMaisa(npc)
            now in MAISA_AGREED until OSMAN_INSIDE ->
                play(npc, "Talking to Maisa again, after correctly answering but before speaking to Osman")
            else -> startDialogue(npc) { chatNpc(neutral, "I can't talk now.") } // Authored (not Wiki).
        }
    }

    /** Maisa's two questions: Draynor Village and Leela (both right -> 60). */
    private suspend fun ProtectedAccess.askMaisa(npc: Npc) {
        var prison = false
        var helper = false
        val hooks =
            Hooks(
                conditions =
                    mapOf(
                        "If zero answers are right:" to { !prison && !helper },
                        "If one answer is right:" to { prison != helper },
                        "If both answers are right:" to { prison && helper },
                    ),
                options = mapOf("Draynor Village." to { prison = true }, "Leela." to { helper = true }),
            )
        val first = player.vars[ContactVarBits.met_maisa] == 0
        val nodes =
            if (first) {
                dialogue.section(MAISA_FIRST)
            } else {
                // "above": the re-ask line, then the first conversation from its first question.
                val intro = dialogue.section(MAISA_AGAIN).takeWhile { it !is Node.Select && it !is Node.Option }
                intro + dialogue.section(MAISA_FIRST).dropWhile { it !is Node.Select }
            }
        setVarbit(ContactVarBits.met_maisa, 1)
        if (state == INVESTIGATE) setState(PARCHMENT_READ)
        play(npc, nodes, hooks)
        if (prison && helper && state == PARCHMENT_READ) setState(MAISA_AGREED)
    }

    /* Osman */

    private fun ProtectedAccess.wantsOsman(): Boolean {
        val now = state
        return now in MAISA_AGREED until REPORT || (now >= REPORT && !ownsKeris())
    }

    private suspend fun ProtectedAccess.talkOsman(npc: Npc) {
        if (npc.id == ContactNpcs.osman_desert.id) {
            talkOsmanDesert(npc)
        } else if (npc.id == ContactNpcs.osman_cave.id && state == SCARAB_DEAD) {
            talkOsmanCave(npc)
        } else {
            talkOsmanAlKharid(npc)
        }
    }

    private suspend fun ProtectedAccess.talkOsmanAlKharid(npc: Npc) {
        val now = state
        when {
            now == MAISA_AGREED -> {
                val hooks = Hooks(options = mapOf(WEDGE to { setState(OSMAN_PERSUADED) }))
                if (player.vars[ContactVarBits.osman_told] == 0) {
                    setVarbit(ContactVarBits.osman_told, 1)
                    play(npc, OSMAN_FIRST, hooks)
                } else {
                    play(npc, OSMAN_AGAIN, hooks)
                }
            }
            now == OSMAN_PERSUADED -> play(npc, "Talking to Osman at Al Kharid again, after succeeding to persuade him")
            now < REPORT -> play(npc, "Speaking to (not) Osman in Al Kharid")
            else -> {
                // Wiki "Contact!": a keris left in the cavern can be reclaimed from Osman.
                startDialogue(npc) {
                    chatNpc(neutral, "You left this behind in the cavern beneath Sophanem.") // Authored (not Wiki).
                    access.invAddOrDrop(objRepo, ContactObjs.keris)
                    objbox(ContactObjs.keris, "Osman hands you Kaleef's keris.") // Authored (not Wiki).
                }
            }
        }
    }

    private suspend fun ProtectedAccess.talkOsmanDesert(npc: Npc) {
        when (state) {
            OSMAN_PERSUADED -> {
                play(npc, "Talking to Osman outside Sophanem")
                play(null, "Cut scene 2 - Osman sneaks into Sophanem")
                setState(OSMAN_INSIDE)
            }
            else ->
                startDialogue(npc) {
                    chatPlayer(neutral, "Osman's been gone for hours. I think I should have a look for him.")
                }
        }
    }

    private suspend fun ProtectedAccess.talkOsmanCave(npc: Npc) {
        val hooks =
            Hooks(
                conditions = mapOf("If the Keris dagger hasn't been picked up yet:" to { !ownsKeris() }),
                boxes = mapOf("Osman leaves the cavern." to { false }),
            )
        play(npc, "Talking to Osman, after the battle", hooks)
        setState(REPORT)
        ContactBattles.osmans.remove(player.uid.packed)?.let { if (it.isSlotAssigned) npcRepo.del(it, Int.MAX_VALUE) }
    }

    /* The combat lamp (Transcript:Combat lamp): 7,000 xp in a combat skill, twice. */

    private suspend fun ProtectedAccess.rubLamp() {
        startDialogue {
            val chosen = pickLampStat() ?: return@startDialogue
            val access = access
            access.statAdvance(chosen, LAMP_XP) // rated like any xp (Ryan 12-09)
            mesbox(lampLine(chosen))
            if (access.player.vars[ContactVarBits.used_reward_lamp] == 0) {
                VarPlayerIntMapSetter.set(access.player, ContactVarBits.used_reward_lamp, 1)
            } else {
                access.invDel(access.inv, ContactObjs.lamp, 1)
                mesbox("The lamp dissipates into smoke that drifts away.")
            }
        }
    }

    private suspend fun Dialogue.pickLampStat(): StatType? {
        while (true) {
            val first =
                choice5(
                    "Attack.", stats.attack,
                    "Strength.", stats.strength,
                    "Defence.", stats.defence,
                    "Hitpoints.", stats.hitpoints,
                    "Another wish", null,
                    title = LAMP_TITLE,
                )
            if (first != null) return first
            val second =
                choice4(
                    "Ranged.", LampPick.Ranged,
                    "Magic.", LampPick.Magic,
                    "Nothing at the moment.", LampPick.Nothing,
                    "Previous wishes.", LampPick.Back,
                    title = LAMP_TITLE,
                )
            when (second) {
                LampPick.Ranged -> return stats.ranged
                LampPick.Magic -> return stats.magic
                LampPick.Nothing -> {
                    mesbox("You pack the lamp away to use later.")
                    return null
                }
                LampPick.Back -> continue
            }
        }
    }

    private enum class LampPick { Ranged, Magic, Nothing, Back }

    private fun lampLine(stat: StatType): String =
        when (stat) {
            stats.attack -> "You wish for strengthened Attack - your wish comes true as you gain 7000 XP."
            stats.strength -> "You wish for strengthened Strength - your muscles bulge as you gain 7000 XP."
            stats.defence -> "You wish for strengthened Defence - your wish comes true as you gain 7000 XP."
            stats.hitpoints -> "You wish for strengthened Hitpoints - you feel tougher as you gain 7000 XP."
            stats.ranged -> "You wish for strengthened Ranged skill - your eye becomes keener as you gain 7000 XP."
            else -> "You wish for strengthened Magic skill - your mind feels expansive as you gain 7000 XP."
        }

    companion object {
        const val NOT_STARTED = 0
        const val STARTED = 10
        const val CUT_SCENE_SEEN = 20
        const val TO_JEX = 30
        const val INVESTIGATE = 40
        const val PARCHMENT_READ = 50
        const val MAISA_AGREED = 60
        const val OSMAN_PERSUADED = 70
        const val OSMAN_INSIDE = 80
        /** Down the chasm ladder: cut scene 3 played, the Giant Scarab up. */
        const val FIGHT = 90
        const val SCARAB_DEAD = 110
        const val REPORT = 120
        const val COMPLETE = 130

        private const val REWARD_THIEVING_XP = 7_000.0
        private const val LAMP_XP = 7_000.0
        private const val TINDERBOX_PRICE = 50
        private const val TORCH_PRICE = 200
        private const val LAMP_TITLE = "Which stat do you wish for?"

        private const val CUT_SCENE_1 = "Cut scene 1 - Sophanem and Menaphos meet"
        private const val AFTER_CUT_SCENE = "Talking to High Priest after the cutscene"
        private const val IDEAS_AGAIN = "Talking to the High Priest again before asking if there is a way in from below"
        private const val FROM_BELOW = "Is there any way into Menaphos from below?"
        private const val MAISA_FIRST = "Talking to Maisa"
        private const val MAISA_AGAIN = "Talking to Maisa again, after incorrectly guessing Prince Ali's prison location"
        private const val OSMAN_FIRST = "Talking to Osman at Al Kharid"
        private const val OSMAN_AGAIN = "Talking to Osman at Al Kharid again, after failing to persuade him"
        private const val WEDGE = "It could drive a wedge between the Menaphite cities."
        internal const val JEX_CLUBBED = "Talking to Jex (2)"

        /** The transcript's quest=no options: other conversations, not part of this quest. */
        private val HIDDEN =
            setOf(
                "Could you tell me more about the lesser gods?",
                "Is there anything I can help you with?",
                "I'd like to talk about sq'irks.",
                "I'd like to talk about sq'irks",
            )

        val CONTACT =
            QuestDef(
                name = "Contact!",
                varbit = { ContactVarBits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards = listOf("7,000 Thieving XP", "A combat lamp (2 x 7,000 combat XP)", "The Keris dagger"),
                scrollObj = { ContactObjs.keris },
                listRow = "quest_contact",
                completionVars =
                    listOf(
                        // Jex's go-ahead: the temple trapdoor stays open (Desert Hard's locust riders).
                        CompletionVar({ ContactVarBits.people_vis }, 1),
                    ),
            )
    }
}
