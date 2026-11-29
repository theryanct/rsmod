package org.rsmod.content.quests.forsakentower

import jakarta.inject.Inject
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseFiremakingLvl
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Forsaken Tower (OSRS Wiki; requires Client of Kourend). Lady Vulcana Lovakengj and Councillor
 * Unkar (with Jorra) in the Lovakengj Assembly send the player to Undor at the Wintertodt Camp, who
 * wants Dinh's hammer from the Forsaken Tower; Ignisia must be met first ("that fiery lass"). The
 * tower's four puzzles are [ForsakenTowerPuzzles]. Undor takes the hammer (Talk-to or the hammer
 * used on him), then Vulcana or Unkar give the reward: 1 QP, 500 Mining and Smithing XP, 6,000
 * coins, the "Jewellery of Jubilation" memoir page (lost: Vulcana hands over another until it is
 * added to the memoirs) and free Lovakengj minecarts (the minecart module reads the quest varbit).
 *
 * Every npc here is spawned by this module (`npcs.toml`); the Assembly trio and Undor are multinpc
 * bases forwarded to their Talk-to children. Undor's, Ignisia's, Vulcana's, Unkar's and Jorra's
 * own Wiki transcripts are loaded for their non-quest options and after the quest.
 *
 * Not built: the graceful recolour unlock and the memoirs' teleport (Kharedst's memoirs have no ops
 * yet), and the Wintertodt minigame Ignisia's lines describe.
 */
class ForsakenTower
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
) : PluginScript() {
    override fun ScriptContext.startup() {
        with(QuestTalk) {
            forwardBase(npcTypes, TftNpcs.vulcana, TftNpcs.vulcana_vis)
            forwardBase(npcTypes, TftNpcs.unkar, TftNpcs.unkar_vis)
            forwardBase(npcTypes, TftNpcs.jorra, TftNpcs.jorra_vis)
            forwardBase(npcTypes, TftNpcs.undor, TftNpcs.undor_normal)
            for (npc in listOf(TftNpcs.vulcana_vis, TftNpcs.unkar_vis)) {
                register(npcTypes, npc, THE_FORSAKEN_TOWER, wants = { stage < TftStage.COMPLETE }) {
                    talkAssembly(it)
                }
            }
            default(npcTypes, TftNpcs.vulcana_vis) { talkVulcanaAfter(it) }
            default(npcTypes, TftNpcs.unkar_vis) { talkUnkarAfter(it) }
            default(npcTypes, TftNpcs.jorra_vis) { runNpc(it, TftDialogue.jorra, "Standard dialogue") }
            register(
                npcTypes,
                TftNpcs.undor_normal,
                THE_FORSAKEN_TOWER,
                wants = { stage in TftStage.STARTED until TftStage.COMPLETE },
            ) {
                talkUndor(it)
            }
            default(npcTypes, TftNpcs.undor_normal) { runNpc(it, TftDialogue.undor, "Standard dialogue") }
            default(npcTypes, TftNpcs.ignisia) { talkIgnisia(it) }
        }
        // Use-on events may key on the spawned base or the shown variant: bind both.
        for (undor in listOf(TftNpcs.undor, TftNpcs.undor_normal)) {
            onOpNpcU(undor, TftObjs.hammer) { hammerOnUndor(it.npc) }
        }
        onOpHeldU(TftObjs.memoir_page, TftObjs.memoirs) { addPage() }
        onHeldOpLabel(objTypes, TftObjs.hammer, "Inspect") {
            mes("An old ornate hammer made of some strange metal. Dinh's own.") // Authored (not Wiki).
        }
        QuestRewards.register(THE_FORSAKEN_TOWER) { grantRewards() }
        JournalStages.register(THE_FORSAKEN_TOWER) { journalStep(it) }
    }

    private val ProtectedAccess.stage: Int
        get() = player.tftStage

    /* The Lovakengj Assembly */

    private fun ProtectedAccess.hasRequirements(): Boolean = player.isQuestComplete(CLIENT_OF_KOUREND)

    private suspend fun ProtectedAccess.talkAssembly(npc: Npc) {
        when {
            stage == 0 -> startQuest(npc)
            stage < TftStage.HAMMER_GIVEN -> runQuest(npc, "Talking to Councillor Unkar again")
            else -> finish(npc)
        }
    }

    private suspend fun ProtectedAccess.startQuest(npc: Npc) {
        val reqs = hasRequirements()
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player doees not have the requirements to start the quest:" to { !reqs },
                        "If the player has the requirements to start the quest:" to { reqs },
                    ),
                options =
                    mapOf(
                        "I'm looking for a quest." to {
                            if (reqs && stage == 0) player.setTftStage(TftStage.STARTED)
                        }
                    ),
            )
        runQuest(npc, "Talking to Lady Lovakengj", hooks)
    }

    private suspend fun ProtectedAccess.finish(npc: Npc) {
        val nodes = TftDialogue.quest.section("Returning to Lady Lovakengj")
        val last = nodes.indexOfFirst { it is Node.Line && it.text == REWARD_LINE }
        check(last >= 0) { "The Forsaken Tower: no reward line in the finale" }
        var heard = false
        startDialogue(npc) {
            play(SimpleQuestHooks(), nodes.subList(0, last + 1))
            heard = true
        }
        if (heard && stage == TftStage.HAMMER_GIVEN) completeQuest(THE_FORSAKEN_TOWER)
    }

    private suspend fun ProtectedAccess.talkVulcanaAfter(npc: Npc) {
        if (stage < TftStage.COMPLETE) {
            runNpc(npc, TftDialogue.vulcana, "If the player does not have the requirements to start The Forsaken Tower")
            return
        }
        if (player.vars[TftVarBits.reward] == 0 && !owns(TftObjs.memoir_page)) {
            // The page is handed over with her line ("Here you go."), before the menu.
            invAddOrDrop(objRepo, TftObjs.memoir_page)
            runNpc(npc, TftDialogue.vulcana, "If the player lost the memoir page before using it on the memoir")
            return
        }
        runNpc(npc, TftDialogue.vulcana, "After The Forsaken Tower")
    }

    private suspend fun ProtectedAccess.talkUnkarAfter(npc: Npc) {
        if (stage < TftStage.COMPLETE) {
            runNpc(npc, TftDialogue.vulcana, "If the player does not have the requirements to start The Forsaken Tower")
            return
        }
        runNpc(npc, TftDialogue.unkar, "After completing The Forsaken Tower quest")
    }

    /* Undor and Ignisia */

    private suspend fun ProtectedAccess.talkUndor(npc: Npc) {
        val met = TftProgress.metIgnisia(player)
        when {
            stage == TftStage.STARTED && !met -> runQuest(npc, "Talking to Undor before talking to Ignisia")
            stage == TftStage.STARTED -> {
                val hooks =
                    SimpleQuestHooks(
                        options =
                            mapOf(
                                SENT_TO_HELP to {
                                    if (stage == TftStage.STARTED) {
                                        player.setTftStage(TftStage.HAMMER_HUNT)
                                        TftPuzzleState.setupPylons(player)
                                    }
                                }
                            )
                    )
                undorMenu(npc, "Talking to Undor after talking to Ignisia", SENT_TO_HELP, hooks)
            }
            stage == TftStage.HAMMER_TAKEN && carries(TftObjs.hammer) ->
                undorMenu(npc, "Returning to Undor", QUEST_TALK, handInHooks())
            stage < TftStage.HAMMER_GIVEN -> undorMenu(npc, "Talking to Undor again", QUEST_TALK)
            else -> undorMenu(npc, "Talking to Undor again (1)", QUEST_TALK)
        }
    }

    private fun ProtectedAccess.handInHooks(): SimpleQuestHooks =
        SimpleQuestHooks(
            boxes =
                mapOf(
                    "You give Dinh's Hammer to Undor." to {
                        if (stage == TftStage.HAMMER_TAKEN && carries(TftObjs.hammer)) {
                            invDel(inv, TftObjs.hammer)
                            player.setTftStage(TftStage.HAMMER_GIVEN)
                        }
                        false
                    }
                )
        )

    private suspend fun ProtectedAccess.hammerOnUndor(npc: Npc) {
        if (stage != TftStage.HAMMER_TAKEN) {
            mes("Undor has no use for that right now.") // Authored (not Wiki).
            return
        }
        val hooks = handInHooks()
        startDialogue(npc) { play(hooks, TftDialogue.quest.branch("Returning to Undor", QUEST_TALK)) }
    }

    /**
     * Undor's menu: the greeting of [section], then his own options (Wintertodt, Doors, himself:
     * his Wiki transcript, which loops back to the menu) and [questLabel] (the quest's branch).
     */
    private suspend fun ProtectedAccess.undorMenu(
        npc: Npc,
        section: String,
        questLabel: String,
        hooks: QuestDialogueHooks = SimpleQuestHooks(),
    ) {
        val greeting = TftDialogue.quest.section(section).filterIsInstance<Node.Line>().first()
        val questNodes = TftDialogue.quest.branch(section, questLabel)
        val standard = standardHooks()
        startDialogue(npc) {
            play(hooks, listOf(greeting))
            while (true) {
                when (val label = pick(listOf(WINTERTODT, DOORS, YOURSELF, questLabel, GOODBYE))) {
                    questLabel -> {
                        // The picked option's own hook (its branch runs without the menu node).
                        with(hooks) { onOption(questLabel) }
                        play(hooks, questNodes)
                        return@startDialogue
                    }
                    GOODBYE -> {
                        play(standard, TftDialogue.undor.branch("Standard dialogue", GOODBYE))
                        return@startDialogue
                    }
                    else -> play(standard, TftDialogue.undor.branch("Standard dialogue", label))
                }
            }
        }
    }

    private suspend fun ProtectedAccess.talkIgnisia(npc: Npc) {
        val first = TftDialogue.ignisia.section("First time talking to her")
        val hooks = standardHooks()
        if (!TftProgress.metIgnisia(player)) {
            TftProgress.setMetIgnisia(player)
            startDialogue(npc) { play(hooks, first) }
            return
        }
        // "Welcome back...", then the first talk's menu ({{tact|above}}).
        val welcome = TftDialogue.ignisia.section("Standard dialogue").filterIsInstance<Node.Line>()
        val menu = first.subList(first.indexOfFirst { it is Node.Option }, first.size)
        startDialogue(npc) { play(hooks, welcome + menu) }
    }

    /** The Wiki conditions shared by the npcs' own transcripts. */
    private fun ProtectedAccess.standardHooks(): SimpleQuestHooks {
        val done = player.isQuestComplete(THE_FORSAKEN_TOWER)
        val fm = player.baseFiremakingLvl >= WINTERTODT_FIREMAKING
        return SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player has not completed The Forsaken Tower:" to { !done },
                    "If the player completed The Forsaken Tower:" to { done },
                    "If the player has completed The Forsaken Tower:" to { done },
                    "If the player does not have at least 50 Firemaking:" to { !fm },
                    "If the player has at least 50 Firemaking:" to { fm },
                )
        )
    }

    /* Rewards */

    private fun ProtectedAccess.grantRewards() {
        statAdvance(stats.mining, REWARD_XP * xpMods.get(player, stats.mining))
        statAdvance(stats.smithing, REWARD_XP * xpMods.get(player, stats.smithing))
        invAddOrDrop(objRepo, TftObjs.coins, REWARD_COINS)
        invAddOrDrop(objRepo, TftObjs.memoir_page)
    }

    private fun ProtectedAccess.addPage() {
        if (player.vars[TftVarBits.reward] != 0) return
        invDel(inv, TftObjs.memoir_page)
        player.setSub(TftVarBits.reward, 1)
        mes("You add the page to Kharedst's memoirs.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.owns(obj: ObjType): Boolean =
        invTotal(inv, obj) > 0 || player.invMap[invs.bank]?.let { obj in it } == true

    /* Dialogue plumbing */

    private suspend fun ProtectedAccess.runQuest(
        npc: Npc,
        section: String,
        hooks: QuestDialogueHooks = SimpleQuestHooks(),
    ) {
        startDialogue(npc) { play(hooks, TftDialogue.quest.section(section)) }
    }

    private suspend fun ProtectedAccess.runNpc(npc: Npc, dialogue: QuestDialogue, section: String) {
        val hooks = standardHooks()
        startDialogue(npc) { play(hooks, dialogue.section(section)) }
    }

    /* Journal */

    /** The first unfinished Quick guide step (the journal file's step numbers). */
    private fun journalStep(player: Player): Int? {
        val stage = player.tftStage
        if (stage <= 0 || stage >= TftStage.COMPLETE) return null
        val v = { varbit: org.rsmod.game.type.varbit.VarBitType -> player.vars[varbit] }
        return when {
            stage == TftStage.STARTED -> if (TftProgress.metIgnisia(player)) 3 else 2
            stage == TftStage.HAMMER_HUNT ->
                when {
                    v(TftVarBits.electricity) < TftSub.GEN_INSPECTED && v(TftVarBits.found_crank) == 0 -> 7
                    v(TftVarBits.electricity) < TftSub.GEN_STARTED -> 8
                    v(TftVarBits.electricity) < TftSub.GRID_ALIGNED -> 9
                    v(TftVarBits.furnace) < TftSub.FURNACE_LIT -> 10
                    v(TftVarBits.refinery) < TftSub.REFINERY_INSPECTED && v(TftVarBits.found_notes) == 0 -> 13
                    v(TftVarBits.refinery) < TftSub.REFINERY_CLEANSED -> 14
                    v(TftVarBits.refinery) < TftSub.REFINERY_ACTIVE -> 15
                    else -> 17
                }
            stage == TftStage.CASE_OPEN -> 18
            stage == TftStage.HAMMER_TAKEN -> 20
            else -> 21
        }
    }

    public companion object {
        public val THE_FORSAKEN_TOWER: QuestDef =
            QuestDef(
                name = "The Forsaken Tower",
                varbit = { TftVarBits.quest },
                complete = TftStage.COMPLETE,
                questPoints = 1,
                rewards =
                    listOf(
                        "500 Mining XP",
                        "500 Smithing XP",
                        "6,000 Coins",
                        "Free use of the Lovakengj Minecart Network",
                        "A page for Kharedst's memoirs",
                    ),
                scrollObj = { TftObjs.hammer },
                listRow = "quest_forsakentower",
            )

        private const val REWARD_XP = 500.0
        private const val REWARD_COINS = 6_000
        private const val WINTERTODT_FIREMAKING = 50
        private const val REWARD_LINE = "Well here you go, have this then."
        private const val SENT_TO_HELP = "I've been sent to help you."
        private const val QUEST_TALK = "Let's talk about my quest."
        private const val WINTERTODT = "Tell me about the Wintertodt."
        private const val DOORS = "Tell me about the Doors of Dinh."
        private const val YOURSELF = "Tell me about yourself."
        private const val GOODBYE = "Goodbye."
    }
}

/** The quest's and its npcs' Wiki transcripts, loaded once. */
internal object TftDialogue {
    val quest: QuestDialogue by lazy { QuestDialogue.load(ForsakenTower::class.java, "the_forsaken_tower") }
    val undor: QuestDialogue by lazy { QuestDialogue.load(ForsakenTower::class.java, "undor") }
    val ignisia: QuestDialogue by lazy { QuestDialogue.load(ForsakenTower::class.java, "ignisia") }
    val vulcana: QuestDialogue by lazy { QuestDialogue.load(ForsakenTower::class.java, "lady_vulcana_lovakengj") }
    val unkar: QuestDialogue by lazy { QuestDialogue.load(ForsakenTower::class.java, "councillor_unkar") }
    val jorra: QuestDialogue by lazy { QuestDialogue.load(ForsakenTower::class.java, "jorra") }

    /** Assembly lines spoken by the npcs around the one talked to. */
    val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Lady Vulcana Lovakengj" to TftNpcs.vulcana_vis,
            "Councillor Unkar" to TftNpcs.unkar_vis,
            "Jorra" to TftNpcs.jorra_vis,
            "Undor" to TftNpcs.undor_normal,
            "Ignisia" to TftNpcs.ignisia,
        )
    }
}

/** Runs [nodes] in this dialogue with [hooks] (other speakers' chatheads from [TftDialogue.speakers]). */
internal suspend fun Dialogue.play(hooks: QuestDialogueHooks, nodes: List<Node>) {
    QuestDialogueRunner(hooks, TftDialogue.speakers).run(this, nodes)
}

/** A menu of [labels] (1-5); a single label is picked without a menu. */
internal suspend fun Dialogue.pick(labels: List<String>): String {
    val index =
        when (labels.size) {
            1 -> 0
            2 -> choice2(labels[0], 0, labels[1], 1)
            3 -> choice3(labels[0], 0, labels[1], 1, labels[2], 2)
            4 -> choice4(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3)
            else -> choice5(labels[0], 0, labels[1], 1, labels[2], 2, labels[3], 3, labels[4], 4)
        }
    return labels[index]
}

/** Transcript hooks whose option and box side effects can page in the running dialogue. */
internal class TftHooks(
    private val conditions: Map<String, () -> Boolean> = emptyMap(),
    private val options: Map<String, suspend Dialogue.() -> Unit> = emptyMap(),
    private val boxes: Map<String, suspend Dialogue.() -> Boolean> = emptyMap(),
) : QuestDialogueHooks {
    override fun condition(text: String): Boolean = conditions[text]?.invoke() ?: false

    override suspend fun Dialogue.onOption(label: String) {
        options[label]?.invoke(this)
    }

    override suspend fun Dialogue.onBox(text: String): Boolean = boxes[text]?.invoke(this) ?: false
}
