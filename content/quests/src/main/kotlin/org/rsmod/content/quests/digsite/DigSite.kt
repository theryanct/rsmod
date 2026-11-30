package org.rsmod.content.quests.digsite

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.invtx.invAddOrDrop
import org.rsmod.api.player.events.interact.NpcUEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.romeojuliet.RomeoAndJuliet.Companion.ROMEO_AND_JULIET
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.SHIELD_OF_ARRAV
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Dig Site (OSRS Wiki): the people. Progress lives in the cache quest varp `itexamlevel` (131,
 * db end state 9); the stages are ours, one per Wiki journal snapshot (the journal's 8 steps spread
 * to stage = step):
 * - 1 an examiner gave the unstamped letter; 2 Curator Haig Halen stamped it;
 * - 3 the stamped letter handed in (the first exam, failed without the students' answers);
 * - 4 / 5 the first / second exam passed (level 1 / 2 certificate, a trowel with the first);
 * - 6 all three level 3 answers heard (the purple-skirt student wants an opal first);
 * - 7 the third exam passed: dig the ancient talisman (level 3 digs), Terry writes the invitation
 *   (`itexpertletter`), a workman takes it (shafts open), rope the winches, Doug gives the chest key,
 *   mix the compound ([DigSiteActivities]) and pour it on the bricks;
 * - 8 the bricks blown (the west winch now leads to the open copy of the dungeon), take the tablet;
 * - 9 the tablet handed to Terry: 2 QP, 15,300 Mining and 2,000 Herblore XP (cache db 153000 /
 *   20000 tenths; Wiki 15,300 / 2,000) and 2 gold bars.
 *
 * The cache `itdigsitemulti` bits hold the tea, the two ropes, the barrel lid, the tablet, Doug's hint,
 * the three letters and the teddy student; server varp `dig_progress` (65945) the rest ([B_GREEN_ASKED]
 * ...).
 *
 * Simplified: an exam's right answer is offered once that question's student has told you it (Wiki:
 * once you have asked the students); students give their answers from stage 0 on; the panning guide's
 * 3-nugget gold exchange is Terry's only (as the Wiki transcript has it); the curator's general menu
 * after the stamp is left to Shield of Arrav ("Something else"); the invitation works on any workman.
 */
class DigSite
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val quest: QuestDialogue
        get() = DigDialogues.quest

    override fun ScriptContext.startup() {
        for (examiner in listOf(DigNpcs.examiner, DigNpcs.examiner2, DigNpcs.examiner3)) {
            bindTalk(examiner) { talkExaminer(it) }
            bindNpcU(examiner, DigObjs.letter_unstamped) { section(it, "Using an unstamped letter on the examiner") }
            bindNpcU(examiner, DigObjs.letter_sealed) { useSealedOnExaminer(it) }
        }
        bindTalk(DigNpcs.student_skull) { talkSkullStudent(it) }
        bindTalk(DigNpcs.student_teddy) { talkTeddyStudent(it) }
        bindTalk(DigNpcs.student_cup) { talkCupStudent(it) }
        bindTalk(DigNpcs.researcher) { talkResearcher(it) }
        bindTalk(DigNpcs.panning_guide) { talkPanningGuide(it) }
        for (tea in DigObjs.teas + DigObjs.nettle_teas) {
            bindNpcU(DigNpcs.panning_guide, tea) { talkPanningGuide(it) }
        }

        bindTalk(DigNpcs.terry) { talkTerry(it) }
        bindNpcU(DigNpcs.terry, DigObjs.talisman) { useTalismanOnTerry(it) }
        bindNpcU(DigNpcs.terry, DigObjs.tablet) { useTabletOnTerry(it) }
        bindNpcU(DigNpcs.terry, DigObjs.invitation) { section(it, "Using the invitation on Terry") }
        bindNpcU(DigNpcs.terry, DigObjs.liquid) { identify(it, DigObjs.liquid, DigObjs.nitroglycerin, "Identifying the liquid") }
        bindNpcU(DigNpcs.terry, DigObjs.powder) { identify(it, DigObjs.powder, DigObjs.ammonium_nitrate, "Identifying the powder") }
        bindNpcU(DigNpcs.terry, DigObjs.nuggets) { exchangeNuggets(it) }
        for (tray in listOf(DigObjs.tray_empty, DigObjs.tray_mud, DigObjs.tray_gold)) {
            bindNpcU(DigNpcs.terry, tray) { useTrayOnTerry(it, tray) }
        }
        for ((obj, title) in terryFinds) {
            bindNpcU(DigNpcs.terry, obj) { digSection(it, DigDialogues.terry, title) }
        }

        // The curator is shared (QuestTalk): Shield of Arrav has his default talk, The Golem a turn.
        with(QuestTalk) { register(npcTypes, DigNpcs.curator, DIG_SITE, wants = { wantsCurator() }) { talkCurator(it) } }
        bindNpcU(DigNpcs.curator, DigObjs.letter_unstamped) { if (wantsCurator()) talkCurator(it) }
        bindNpcU(DigNpcs.curator, DigObjs.letter_sealed) { section(it, "Using the stamped letter on the curator") }
        bindNpcU(DigNpcs.curator, DigObjs.cert1) { showCertificate(it, DigObjs.cert1, "Level 1 certificate") }
        bindNpcU(DigNpcs.curator, DigObjs.cert2) { showCertificate(it, DigObjs.cert2, "Level 2 certificate") }
        bindNpcU(DigNpcs.curator, DigObjs.cert3) { showLevel3Certificate(it) }

        for (workman in listOf(DigNpcs.workman1, DigNpcs.workman3, DigNpcs.workman4)) {
            bindTalk(workman) { talkWorkman(it) }
            bindNpcU(workman, DigObjs.invitation) { giveInvitation(it) }
        }
        bindTalk(DigNpcs.doug) { talkDoug(it) }
        bindOp(DigNpcs.doug, "Steal-from") { digSection(it, DigDialogues.doug, "Attempting to steal from him") }
    }

    /* Binding helpers (duplicate binds crash boot: skip what another script already owns). */

    private fun ScriptContext.bindTalk(npc: NpcType, action: suspend ProtectedAccess.(Npc) -> Unit) {
        bindOp(npc, "Talk-to", action)
    }

    private fun ScriptContext.bindOp(npc: NpcType, label: String, action: suspend ProtectedAccess.(Npc) -> Unit) {
        val op = npcTypes[npc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        if (op == 0 || isNpcOpBound(npc, op)) return
        onNpcOpLabel(npcTypes, npc, label, action)
    }

    private fun ScriptContext.bindNpcU(npc: NpcType, obj: ObjType, action: suspend ProtectedAccess.(Npc) -> Unit) {
        if (eventBus.isClaimed(NpcUEvents.Op::class.java, EventBus.composeLongKey(npc.id, obj.id))) return
        onOpNpcU(npc, obj) { action(it.npc) }
    }

    private suspend fun ProtectedAccess.section(npc: Npc?, title: String, hooks: QuestDialogueHooks = DigHooks(this)) =
        digSection(npc, quest, title, hooks)

    /* The examiners */

    private suspend fun ProtectedAccess.talkExaminer(npc: Npc) {
        when (digStage) {
            0 -> startQuest(npc)
            1 -> examinerAgain(npc)
            STAMPED -> if (carries(DigObjs.letter_sealed)) firstExam(npc, handIn = true) else examinerAgain(npc)
            LETTER_GIVEN -> repeatFirstExam(npc)
            PASSED_1 -> secondExam(npc)
            PASSED_2,
            READY_3 -> thirdExam(npc)
            PASSED_3,
            BLOWN -> section(npc, "Talking to the examiner again")
            else -> examinerAfter(npc)
        }
    }

    private suspend fun ProtectedAccess.startQuest(npc: Npc) {
        var accepted = false
        val missing =
            stat(stats.thieving) < THIEVING_LEVEL || stat(stats.herblore) < HERBLORE_LEVEL ||
                stat(stats.agility) < AGILITY_LEVEL
        val hooks =
            DigHooks(
                this,
                options = mapOf("Yes." to { accepted = true }),
                // The skill warning only shows when a requirement is missing.
                boxes = mapOf(SKILL_WARNING to { !missing }),
            )
        section(npc, "Starting the quest", hooks)
        if (!accepted || digStage != 0) return
        player.invAddOrDrop(objRepo, DigObjs.letter_unstamped)
        setDigVar(DigVarBits.examiner_letter, 1)
        setDigStage(STARTED)
    }

    private suspend fun ProtectedAccess.examinerAgain(npc: Npc) {
        var lost = false
        val has = digOwns(DigObjs.letter_unstamped) || digOwns(DigObjs.letter_sealed)
        val hooks =
            DigHooks(
                this,
                conditions =
                    mapOf("If the player still has the letter:" to { has }, "If the player lost the letter:" to { !has }),
                options = mapOf("I have lost the letter you gave me." to { lost = true }),
            )
        section(npc, "Talking to an examiner again", hooks)
        if (lost && !has) player.invAddOrDrop(objRepo, DigObjs.letter_unstamped)
    }

    private suspend fun ProtectedAccess.useSealedOnExaminer(npc: Npc) {
        if (digStage == STAMPED) {
            firstExam(npc, handIn = true)
        } else if (digStage > STAMPED) {
            section(npc, "Using another stamped letter on the examiner")
        }
    }

    private suspend fun ProtectedAccess.repeatFirstExam(npc: Npc) {
        var again = false
        // "Yes" ends in "above" (the exam from the top): end this menu and run it, instead of the
        // Yes/No prompt coming back until the player says No.
        val hooks =
            DigHooks(this, options = mapOf("Yes, I certainly am." to { again = true }), actions = mapOf("above" to {}))
        section(npc, "Repeating the exam", hooks)
        if (again) firstExam(npc, handIn = false)
    }

    /** The first exam; [handIn] is the stamped letter's first time (the whole Wiki section). */
    private suspend fun ProtectedAccess.firstExam(npc: Npc, handIn: Boolean) {
        val whole = quest.section("Taking the exam")
        val nodes =
            if (handIn) {
                whole
            } else {
                // "Repeating the exam" -> Yes points back ("above"): from the first question on.
                whole.dropWhile { !(it is Node.Line && it.text.startsWith("Okay, we will start")) }
            }
        if (handIn) {
            if (!carries(DigObjs.letter_sealed)) return
            invDel(inv, DigObjs.letter_sealed)
            setDigStage(LETTER_GIVEN)
        }
        if (exam(npc, nodes, levelOne()) == QUESTIONS && digStage == LETTER_GIVEN) {
            player.invAddOrDrop(objRepo, DigObjs.cert1)
            player.invAddOrDrop(objRepo, DigObjs.trowel)
            setDigStage(PASSED_1)
        }
    }

    private suspend fun ProtectedAccess.secondExam(npc: Npc) {
        if (exam(npc, quest.section("The second exam"), levelTwo()) == QUESTIONS && digStage == PASSED_1) {
            player.invAddOrDrop(objRepo, DigObjs.cert2)
            setDigStage(PASSED_2)
        }
    }

    private suspend fun ProtectedAccess.thirdExam(npc: Npc) {
        var picked: String? = null
        val score = exam(npc, quest.section("The third exam"), levelThree()) { picked = it }
        val label = picked
        if (label != null && label in SECOND_EXAM_ASIDES) {
            // These options are "above" in the third exam: the second exam's answers.
            val hadTrowel = carries(DigObjs.trowel)
            digNodes(npc, quest.topOption("The second exam", label), trowelHooks(hadTrowel))
            if (label == LOST_TROWEL && !hadTrowel) player.invAddOrDrop(objRepo, DigObjs.trowel)
            return
        }
        if (score == QUESTIONS && digStage in PASSED_2..READY_3) {
            player.invAddOrDrop(objRepo, DigObjs.cert3)
            setDigStage(PASSED_3)
        }
    }

    private suspend fun ProtectedAccess.examinerAfter(npc: Npc) {
        var lost = false
        val hadTrowel = carries(DigObjs.trowel)
        val hooks =
            DigHooks(
                this,
                conditions =
                    mapOf(
                        "If the player does not have a trowel in their inventory:" to { !hadTrowel },
                        "If the player does have a trowel in their inventory:" to { hadTrowel },
                    ),
                options = mapOf(LOST_TROWEL to { lost = true }),
            )
        digSection(npc, DigDialogues.examiner, "After completing The Dig Site quest", hooks)
        if (lost && !hadTrowel) player.invAddOrDrop(objRepo, DigObjs.trowel)
    }

    private fun ProtectedAccess.trowelHooks(hadTrowel: Boolean): DigHooks =
        DigHooks(
            this,
            conditions =
                mapOf("The player does not have a trowel:" to { !hadTrowel }, "The player has a trowel:" to { hadTrowel }),
        )

    /**
     * Runs an exam section: a question's right answer is offered once its student has told you it
     * (the wrong "not asked" option otherwise), and the result branch follows the score. Returns
     * the number of right answers (0 when the player didn't sit it).
     */
    private suspend fun ProtectedAccess.exam(
        npc: Npc,
        nodes: List<Node>,
        questions: List<Question>,
        onPick: (String) -> Unit = {},
    ): Int {
        var score = 0
        var lostTrowel = false
        val hadTrowel = carries(DigObjs.trowel)
        val right = questions.associateBy { it.right }
        val wrong = questions.associateBy { it.notAsked }
        val shown =
            nodes.keepOptions { label ->
                when (label) {
                    in right -> right.getValue(label).known
                    in wrong -> !wrong.getValue(label).known
                    else -> true
                }
            }
        val hooks =
            DigHooks(
                this,
                conditions =
                    mapOf("The player does not have a trowel:" to { !hadTrowel }, "The player has a trowel:" to { hadTrowel }),
                fallback = { text -> resultBranch(text, score) },
                anyOption = { label ->
                    if (label in right) score++
                    if (label == LOST_TROWEL) lostTrowel = true
                    onPick(label)
                },
            )
        digNodes(npc, shown, hooks)
        if (lostTrowel && !hadTrowel && digStage < BLOWN) player.invAddOrDrop(objRepo, DigObjs.trowel)
        return score
    }

    private fun resultBranch(text: String, score: Int): Boolean =
        when {
            "didn't answer any" in text -> score == 0
            "answered one question" in text -> score == 1
            "answered two question" in text -> score == 2
            "answered three question" in text || "all the questions correct" in text -> score == QUESTIONS
            else -> false
        }

    /** One exam question: its right answer, the wrong option shown instead until you know it. */
    private class Question(val right: String, val notAsked: String, val known: Boolean)

    private fun ProtectedAccess.levelOne(): List<Question> =
        listOf(
            Question(
                "The study of the earth, its contents and history.",
                "The study of gardening, planting and fruiting vegetation.",
                digBit(B_GREEN_DONE),
            ),
            Question(
                "All that have passed the appropriate Earth Sciences exam.",
                "Magic users, miners and their escorts.",
                digBit(B_ORANGE_DONE),
            ),
            Question(
                "Gloves and boots to be worn at all times; proper tools must be used.",
                "Heat-resistant clothing to be worn at all times.",
                vars[DigVarBits.teddy] >= TEDDY_RETURNED,
            ),
        )

    private fun ProtectedAccess.levelTwo(): List<Question> =
        listOf(
            Question(
                "Samples taken in rough form; kept only in sealed containers.",
                "Samples cut and cleaned before transportation.",
                digBit(B_L2_ORANGE),
            ),
            Question(
                "Finds must be carefully handled, and gloves worn.",
                "Finds must not be handled by anyone.",
                digBit(B_L2_PURPLE),
            ),
            Question(
                "Always handle with care; strike cleanly on its cleaving point.",
                "Strike rock repeatedly until powdered.",
                digBit(B_L2_GREEN),
            ),
        )

    private fun ProtectedAccess.levelThree(): List<Question> =
        listOf(
            Question(
                "Samples cleaned, and carried only in specimen jars.",
                "Samples may be mixed together safely.",
                digBit(B_OPAL_GIVEN),
            ),
            Question(
                "Brush carefully and slowly using short strokes.",
                "Brush quickly using a wet brush.",
                digBit(B_L3_GREEN),
            ),
            Question(
                "Handle bones very carefully and keep them away from other samples.",
                "Bones must not be taken from the digsite.",
                digBit(B_L3_ORANGE),
            ),
        )

    /* The students */

    private suspend fun ProtectedAccess.talkSkullStudent(npc: Npc) {
        when {
            digStage >= COMPLETE -> digSection(npc, DigDialogues.student, "Post-quest dialogue (animal skull)")
            digStage >= PASSED_2 -> {
                section(npc, "The student in the green top (3)")
                setDigBit(B_L3_GREEN)
                checkReadyForThird()
            }
            digStage == PASSED_1 -> {
                section(npc, "The student in the green top (2)")
                setDigBit(B_L2_GREEN)
            }
            !digBit(B_GREEN_ASKED) -> {
                section(npc, "Asking the student for help")
                setDigBit(B_GREEN_ASKED)
            }
            digBit(B_GREEN_DONE) -> section(npc, "Talking to the student again")
            carries(DigObjs.skull) -> {
                invDel(inv, DigObjs.skull)
                setDigBit(B_GREEN_DONE)
                section(npc, "Returning the skull")
            }
            else -> section(npc, "Returning to the student without the skull")
        }
    }

    private suspend fun ProtectedAccess.talkTeddyStudent(npc: Npc) {
        val teddy = vars[DigVarBits.teddy]
        when {
            digStage >= COMPLETE -> digSection(npc, DigDialogues.student, "Post-quest dialogue (Teddy)")
            digStage >= PASSED_2 -> opalStudent(npc)
            digStage == PASSED_1 -> {
                section(npc, "The student in the purple skirt (2)")
                setDigBit(B_L2_PURPLE)
            }
            teddy == 0 -> {
                section(npc, "Asking the student for help (2)")
                setDigVar(DigVarBits.teddy, TEDDY_ASKED)
            }
            teddy >= TEDDY_RETURNED -> section(npc, "Talking to the student again (2)")
            carries(DigObjs.teddy) -> {
                invDel(inv, DigObjs.teddy)
                setDigVar(DigVarBits.teddy, TEDDY_RETURNED)
                section(npc, "Returning the teddy bear")
            }
            else -> section(npc, "Returning to the student without the teddy bear")
        }
    }

    private suspend fun ProtectedAccess.opalStudent(npc: Npc) {
        val opal = carriesAny(listOf(DigObjs.opal, DigObjs.uncut_opal))
        when {
            digBit(B_OPAL_GIVEN) -> section(npc, "Talking to the student again (4)")
            !digBit(B_OPAL_ASKED) -> {
                section(npc, "The student in the purple skirt (3)")
                setDigBit(B_OPAL_ASKED)
            }
            opal != null -> {
                invDel(inv, opal)
                setDigBit(B_OPAL_GIVEN)
                // Before her chat: closing it left the opal given but stage 6 unset, and her
                // re-talk ("again (4)") never checks it.
                checkReadyForThird()
                section(npc, "Giving the student the opal")
            }
            else -> section(npc, "Returning without an opal")
        }
    }

    private suspend fun ProtectedAccess.talkCupStudent(npc: Npc) {
        when {
            digStage >= COMPLETE -> digSection(npc, DigDialogues.student, "Post-quest dialogue (special cup)")
            digStage >= PASSED_2 -> {
                section(npc, "The student in the orange shirt (3)")
                setDigBit(B_L3_ORANGE)
                checkReadyForThird()
            }
            digStage == PASSED_1 -> {
                section(npc, "The student in the orange shirt (2)")
                setDigBit(B_L2_ORANGE)
            }
            !digBit(B_ORANGE_ASKED) -> {
                section(npc, "Asking the student for help (3)")
                setDigBit(B_ORANGE_ASKED)
            }
            digBit(B_ORANGE_DONE) -> section(npc, "Talking to the student again (3)")
            carries(DigObjs.special_cup) -> {
                invDel(inv, DigObjs.special_cup)
                setDigBit(B_ORANGE_DONE)
                section(npc, "Returning the cup")
            }
            else -> section(npc, "Returning to the student without the cup")
        }
    }

    /** Stage 6 (journal "The third exam") once all three level 3 answers are known. */
    private fun ProtectedAccess.checkReadyForThird() {
        if (digStage == PASSED_2 && digBit(B_L3_GREEN) && digBit(B_L3_ORANGE) && digBit(B_OPAL_GIVEN)) {
            setDigStage(READY_3)
        }
    }

    /* The researcher */

    private suspend fun ProtectedAccess.talkResearcher(npc: Npc) {
        val stage = digStage
        if (stage == 0) return digSection(npc, DigDialogues.researcher, "Standard dialogue before The Dig Site")
        if (stage >= COMPLETE) return digSection(npc, DigDialogues.researcher, "Standard dialogue after The Dig Site")
        val title =
            when {
                stage < PASSED_1 -> RESEARCHER_FIRST
                stage == PASSED_1 -> "Talking to the researcher after completing the first exam"
                stage < PASSED_3 -> "Talking to the researcher"
                vars[DigVarBits.expert_letter] == 1 -> "Talking to the researcher (3)"
                else -> "Talking to the researcher (2)"
            }
        var picked: String? = null
        section(npc, title, DigHooks(this, anyOption = { picked = it }))
        val label = picked
        // The later menus point back ("above") to the first conversation's answers.
        if (title != RESEARCHER_FIRST && label != null) digNodes(npc, quest.topOption(RESEARCHER_FIRST, label))
    }

    /* The panning guide */

    private suspend fun ProtectedAccess.talkPanningGuide(npc: Npc) {
        if (vars[DigVarBits.tea] == 1) {
            return digSection(npc, DigDialogues.panning_guide, "Standard dialogue")
        }
        val tea = carriesAny(DigObjs.teas)
        val nettle = if (tea == null) carriesAny(DigObjs.nettle_teas) else null
        val given = tea ?: nettle
        if (given != null) {
            invDel(inv, given)
            setDigVar(DigVarBits.tea, 1)
        }
        val hooks =
            DigHooks(
                this,
                conditions =
                    mapOf(
                        "If the player has a cup of tea:" to { tea != null },
                        "If the player has a cup of nettle tea:" to { nettle != null },
                        "If the player does not have a cup of tea:" to { given == null },
                    ),
            )
        section(npc, "Talking to the panning guide", hooks)
    }

    /* Terry Balando */

    private suspend fun ProtectedAccess.talkTerry(npc: Npc) {
        val letter = vars[DigVarBits.expert_letter] == 1
        when {
            digStage >= COMPLETE -> terryAfter(npc)
            digStage == BLOWN && carries(DigObjs.tablet) -> turnIn(npc)
            digStage == PASSED_3 && !letter && carries(DigObjs.talisman) -> showTalisman(npc)
            digStage >= PASSED_3 && letter -> terryAgain(npc)
            else -> terryStandard(npc)
        }
    }

    private suspend fun ProtectedAccess.terryStandard(npc: Npc) {
        var tools = false
        val hooks = DigHooks(this, actions = mapOf("below" to { tools = true }))
        digSection(npc, DigDialogues.terry, TERRY_STANDARD, hooks)
        // "Can you tell me anything about the digsite?" -> tools points "below": the top-level answer.
        if (tools) digNodes(npc, DigDialogues.terry.topOption(TERRY_STANDARD, TOOLS))
    }

    private suspend fun ProtectedAccess.terryAfter(npc: Npc) {
        // Desert Treasure I isn't built: only the Dig Site option (a lone option just runs).
        val nodes =
            DigDialogues.terry.section("After The Dig Site").keepOptions { it != "Ask about the Desert Treasure I quest." }
        digNodes(npc, nodes)
    }

    private suspend fun ProtectedAccess.showTalisman(npc: Npc) {
        if (!carries(DigObjs.talisman)) return
        invDel(inv, DigObjs.talisman)
        setDigVar(DigVarBits.expert_letter, 1)
        player.invAddOrDrop(objRepo, DigObjs.invitation)
        section(npc, "Talking to Terry Balando")
    }

    private suspend fun ProtectedAccess.terryAgain(npc: Npc) {
        val delivered = digBit(B_SHAFTS)
        val title =
            if (delivered) "Talking to Terry after giving the workman the invitation" else "Talking to Terry again"
        val inPack = carries(DigObjs.invitation)
        val inBank = !inPack && invTotal(bank, DigObjs.invitation) > 0
        val lost = !inPack && !inBank && !delivered
        var picked: String? = null
        val hooks =
            DigHooks(
                this,
                conditions =
                    mapOf(
                        "If you still have the letter:" to { inPack },
                        "If you have the letter in the bank:" to { inBank },
                        "If you lost the letter:" to { lost },
                    ),
                anyOption = { picked = it },
            )
        section(npc, title, hooks)
        val label = picked ?: return
        if (label == LOST_LETTER) {
            if (lost) player.invAddOrDrop(objRepo, DigObjs.invitation)
            return
        }
        // The other options are Terry's usual answers ({{topt|quest=no}} in the quest transcript).
        val usual = DigDialogues.terry.topOption(TERRY_STANDARD, label)
        if (usual.isNotEmpty()) digNodes(npc, usual)
    }

    private suspend fun ProtectedAccess.useTalismanOnTerry(npc: Npc) {
        val letter = vars[DigVarBits.expert_letter] == 1
        when {
            letter -> digSection(npc, DigDialogues.terry, "Using another ancient talisman on him")
            digStage == PASSED_3 -> showTalisman(npc)
        }
    }

    private suspend fun ProtectedAccess.useTabletOnTerry(npc: Npc) {
        when {
            digStage == BLOWN -> turnIn(npc)
            digStage >= COMPLETE -> digSection(npc, DigDialogues.terry, "Using Stone tablet on him post quest")
        }
    }

    private suspend fun ProtectedAccess.turnIn(npc: Npc) {
        if (digStage != BLOWN || !carries(DigObjs.tablet)) return
        invDel(inv, DigObjs.tablet)
        val hooks =
            DigHooks(
                this,
                boxes =
                    mapOf(
                        "The expert gives you 2 gold bars as payment." to {
                            player.invAddOrDrop(objRepo, DigObjs.gold_bar, GOLD_BARS)
                            false
                        }
                    ),
            )
        section(npc, "Turning in the stone table", hooks)
        finish()
    }

    private fun ProtectedAccess.finish() {
        if (digStage >= COMPLETE) return
        if (invTotal(inv, DigObjs.gold_bar) < GOLD_BARS) {
            // The dialogue was cut short before the payment box.
            player.invAddOrDrop(objRepo, DigObjs.gold_bar, GOLD_BARS)
        }
        statAdvance(stats.mining, MINING_XP * xpMods.get(player, stats.mining))
        statAdvance(stats.herblore, HERBLORE_XP * xpMods.get(player, stats.herblore))
        completeQuest(DIG_SITE)
    }

    /** Terry names a quest chemical: every one carried becomes the identified obj. */
    private suspend fun ProtectedAccess.identify(npc: Npc, unknown: ObjType, known: ObjType, title: String) {
        val count = invTotal(inv, unknown)
        if (count == 0) return
        invReplace(inv, unknown, count, known)
        section(npc, title)
    }

    private suspend fun ProtectedAccess.exchangeNuggets(npc: Npc) {
        val enough = invTotal(inv, DigObjs.nuggets) >= NUGGETS_PER_ORE
        if (enough) {
            invDel(inv, DigObjs.nuggets, NUGGETS_PER_ORE)
            player.invAddOrDrop(objRepo, DigObjs.gold_ore)
        }
        val hooks =
            DigHooks(
                this,
                conditions =
                    mapOf(
                        "If the player has less than 3 nuggets:" to { !enough },
                        "If the player has at least 3 nuggets:" to { enough },
                    ),
            )
        digSection(npc, DigDialogues.terry, "Using nuggets on him", hooks)
    }

    private suspend fun ProtectedAccess.useTrayOnTerry(npc: Npc, tray: ObjType) {
        val empty = tray.id == DigObjs.tray_empty.id
        val hooks =
            DigHooks(
                this,
                conditions =
                    mapOf(
                        "If the panning tray is empty:" to { empty },
                        "If the panning tray has something in it:" to { !empty },
                    ),
            )
        digSection(npc, DigDialogues.terry, "Using a panning tray on him", hooks)
    }

    /* Curator Haig Halen */

    private fun ProtectedAccess.wantsCurator(): Boolean =
        (digStage == STARTED && carries(DigObjs.letter_unstamped)) ||
            (digStage == STAMPED && !digOwns(DigObjs.letter_sealed))

    private suspend fun ProtectedAccess.talkCurator(npc: Npc) {
        if (digStage == STARTED && carries(DigObjs.letter_unstamped)) {
            val arrav = player.isQuestComplete(SHIELD_OF_ARRAV)
            val romeo = player.isQuestComplete(ROMEO_AND_JULIET)
            invReplace(inv, DigObjs.letter_unstamped, 1, DigObjs.letter_sealed)
            setDigVar(DigVarBits.curator_letter, 1)
            setDigStage(STAMPED)
            val hooks =
                DigHooks(
                    this,
                    conditions =
                        mapOf(
                            "If neither Shield of Arrav or Romeo & Juliet have been completed:" to { !arrav && !romeo },
                            "If Shield of Arrav hasn't been completed but Romeo & Juliet has:" to { !arrav && romeo },
                            "If Shield of Arrav has been completed:" to { arrav },
                        ),
                )
            digNodes(npc, quest.section("Getting the Curator's approval").withoutStubOptions(), hooks)
            return
        }
        if (digStage != STAMPED) return
        val unstamped = carries(DigObjs.letter_unstamped)
        val has = digOwns(DigObjs.letter_sealed)
        val lost = !has && !unstamped
        if (lost) player.invAddOrDrop(objRepo, DigObjs.letter_sealed)
        if (unstamped && !has) invReplace(inv, DigObjs.letter_unstamped, 1, DigObjs.letter_sealed)
        val hooks =
            DigHooks(
                this,
                conditions =
                    mapOf(
                        "If the player lost the letter:" to { lost },
                        "If the player still has the letter:" to { has },
                        "If the player still has another unstamped letter:" to { unstamped && !has },
                    ),
            )
        digNodes(npc, quest.section("Talking the curator again").withoutStubOptions(), hooks)
    }

    private suspend fun ProtectedAccess.showCertificate(npc: Npc, cert: ObjType, title: String) {
        if (!carries(cert)) return
        invDel(inv, cert)
        digSection(npc, DigDialogues.curator, title)
    }

    private suspend fun ProtectedAccess.showLevel3Certificate(npc: Npc) {
        var reward: ObjType? = null
        val hooks =
            DigHooks(
                this,
                options =
                    mapOf(
                        "Something to eat please." to { reward = DigObjs.chocolate_cake },
                        "Something to drink please." to { reward = DigObjs.fruit_blast },
                    ),
            )
        digSection(npc, DigDialogues.curator, "Level 3 certificate", hooks)
        val picked = reward ?: return
        // The certificate is kept only once a reward is picked (Wiki: it was lost on a closed menu).
        if (!carries(DigObjs.cert3)) return
        invDel(inv, DigObjs.cert3)
        player.invAddOrDrop(objRepo, picked)
    }

    /* The workmen and Doug Deeping */

    private suspend fun ProtectedAccess.talkWorkman(npc: Npc) {
        val title = if (digStage >= COMPLETE) "After The Dig Site" else "Standard dialogue"
        digSection(npc, DigDialogues.workman, title)
    }

    private suspend fun ProtectedAccess.giveInvitation(npc: Npc) {
        if (digBit(B_SHAFTS)) return section(npc, "Using a second invitation on a workman")
        if (!carries(DigObjs.invitation)) return
        invDel(inv, DigObjs.invitation)
        setDigBit(B_SHAFTS)
        section(npc, "Giving a workman the invitation")
    }

    private suspend fun ProtectedAccess.talkDoug(npc: Npc) {
        if (digStage >= COMPLETE) {
            return digSection(npc, DigDialogues.doug, "Standard dialogue after The Dig Site")
        }
        val hasKey = digOwns(DigObjs.chest_key)
        val hooks =
            DigHooks(
                this,
                conditions =
                    mapOf(
                        "If the player doesn't have the key:" to { !hasKey },
                        "If the player already has the key:" to { hasKey },
                    ),
                options = mapOf("How could I move a large pile of rocks?" to { setDigVar(DigVarBits.hint, 1) }),
                boxes =
                    mapOf(
                        "Doug hands you a key." to {
                            player.invAddOrDrop(objRepo, DigObjs.chest_key)
                            false
                        }
                    ),
            )
        section(npc, "Talking to Doug Deeping", hooks)
    }

    companion object {
        const val STARTED = 1
        const val STAMPED = 2
        const val LETTER_GIVEN = 3
        const val PASSED_1 = 4
        const val PASSED_2 = 5
        const val READY_3 = 6
        const val PASSED_3 = 7
        const val BLOWN = 8
        const val COMPLETE = 9

        /** Our stage -> the value stored, Quest Helper's (QH sync). */
        fun real(stage: Int): Int =
            when (stage) {
                STARTED, STAMPED -> 1
                LETTER_GIVEN -> 2
                PASSED_1 -> 3
                PASSED_2, READY_3 -> 4
                PASSED_3 -> 5
                else -> stage
            }

        /** The stored value + the sub-step varbits -> our stage. */
        fun logical(stored: Int, stamped: Boolean, readyForThird: Boolean): Int =
            when (stored) {
                1 -> if (stamped) STAMPED else STARTED
                2 -> LETTER_GIVEN
                3 -> PASSED_1
                4 -> if (readyForThird) READY_3 else PASSED_2
                5, 6, 7 -> PASSED_3
                else -> stored
            }


        /* dig_progress bits. */
        const val B_GREEN_ASKED = 0
        const val B_GREEN_DONE = 1
        const val B_ORANGE_ASKED = 2
        const val B_ORANGE_DONE = 3
        const val B_L2_GREEN = 4
        const val B_L2_PURPLE = 5
        const val B_L2_ORANGE = 6
        const val B_L3_GREEN = 7
        const val B_L3_ORANGE = 8
        const val B_OPAL_ASKED = 9
        const val B_OPAL_GIVEN = 10
        /** A workman took the invitation: the winches may be used. */
        const val B_SHAFTS = 11
        /** The compound is poured over the bricks (until lit). */
        const val B_POURED = 12

        const val TEDDY_ASKED = 1
        const val TEDDY_RETURNED = 2

        const val THIEVING_LEVEL = 25
        const val HERBLORE_LEVEL = 10
        const val AGILITY_LEVEL = 10
        /** Cache db stat_xp_awarded mining 153000, herblore 20000 (tenths); Wiki 15,300 / 2,000. */
        const val MINING_XP = 15300.0
        const val HERBLORE_XP = 2000.0

        private const val QUESTIONS = 3
        private const val GOLD_BARS = 2
        private const val NUGGETS_PER_ORE = 3
        private const val LOST_TROWEL = "I have lost my trowel."
        private const val LOST_LETTER = "I lost the letter you gave me."
        private const val TOOLS = "Can you tell me more about the tools an archaeologist uses?"
        private const val TERRY_STANDARD = "Standard dialogue before The Dig Site"
        private const val RESEARCHER_FIRST = "Talking to the researcher before completing the first exam"
        private const val SKILL_WARNING =
            "Before starting this quest, be aware that one or more of your skill levels are lower than " +
                "what is required to fully complete it."
        private val SECOND_EXAM_ASIDES =
            setOf("I am stuck on a question.", "Sorry, I didn't mean to disturb you.", LOST_TROWEL)

        /** Finds Terry comments on (Wiki "Using items" sections of his transcript). */
        private val terryFinds: List<Pair<ObjType, String>> by lazy {
            listOf(
                DigObjs.nitroglycerin to "Using nitroglycerin on him",
                DigObjs.ammonium_nitrate to "Using ammonium nitrate on him",
                DigObjs.mixed_chemicals to "Using mixed chemicals on him",
                DigObjs.mixed_charcoal to "Using mixed chemicals (with charcoal added) on him",
                DigObjs.compound to "Using the chemical compound on him",
                DigObjs.needle to "Using a needle on him",
                DigObjs.rotten_apple to "Using a rotten apple on him",
                DigObjs.broken_glass to "Using broken glass on him",
                DigObjs.broken_arrow to "Using a broken arrow on him",
                DigObjs.bones to "Using bones on him",
                DigObjs.buttons to "Using buttons on him",
                DigObjs.cracked_sample to "Using a cracked sample on him",
                DigObjs.old_tooth to "Using an old tooth on him",
                DigObjs.rusty_sword to "Using a rusty sword on him",
                DigObjs.broken_staff to "Using a broken staff on him",
                DigObjs.broken_armour to "Using broken armour on him",
                DigObjs.damaged_armour to "Using damaged armour on him",
                DigObjs.ceramic_remains to "Using ceramic remains on him",
                DigObjs.belt_buckle to "Using a belt buckle on him",
                DigObjs.skull to "Using an animal skull on him",
                DigObjs.special_cup to "Using the special cup on him",
                DigObjs.teddy to "Using Teddy on him",
                DigObjs.old_boot to "Using an old boot on him",
            )
        }

        val DIG_SITE =
            QuestDef(
                name = "The Dig Site",
                varp = { DigVarps.quest },
                complete = COMPLETE,
                questPoints = 2,
                rewards = listOf("15,300 Mining XP", "2,000 Herblore XP", "2 Gold bars"),
                scrollObj = { DigObjs.tablet },
                listRow = "quest_digsite",
            )
    }
}
