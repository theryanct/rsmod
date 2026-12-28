package org.rsmod.content.quests.taleoftherighteous

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onArea
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.quests.clientofkourend.ClientOfKourend.Companion.CLIENT_OF_KOUREND
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Tale of the Righteous (OSRS Wiki quest page, its Quick guide and Transcript). Cache quest
 * varbit `shayzienquest` (varp `shayzienquest_main` bits 0-5; cache db end state 17). The cache
 * multis pin three stages: the crevice shows its rope from 9, the summit's Duffy and Gnosi leave
 * for the cave from 12, and Phileas is gone (his house trashed) from 15. The rest are ours:
 * - 0 not started; 1 Phileas asked for help (Strength 16, Mining 10, Client of Kourend; not
 *   boostable); 2 Pagida let you into the Tower of Magic prison; 4 the three crystals cleansed
 *   (the cell gates open; 3 in saves from before 2026-12-20); 5 the carving read; 6 Phileas told;
 *   7 Lord Shiro approved the research; 8 Historian Duffy pointed you at the crevice;
 * - 9 rope tied to the crevice; 10 the Corrupt Lizardman killed; 11 the Unstable Altar inspected;
 *   12 Duffy told (the expedition moves into the cave); 13 Duffy in the cave; 14 Gnosi;
 * - 15 reported to Lord Shiro; 16 Phileas' trashed house seen; 17 complete: 1 QP, 8,000 coins,
 *   1,500 Mining XP and the 'History and Hearsay' page of Kharedst's memoirs (its Shayzien
 *   teleport: clientofkourend/KharedstsMemoirs).
 *
 * The archive, the prison puzzle and the portal are [TotrPrison]; the crevice, the cave and the
 * fight are [TotrCave]. Spawns the quest adds: Lord Shiro, Archeio, Pagida, Istoria and the cave
 * pair (quests npcs.toml). Not built (no system yet): the Corrupt Lizardman in the Nightmare
 * Zone. The Shayzien graceful recolour is Osten's (other/achievement-diaries osten/OstenScript).
 */
class TaleOfTheRighteous
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(TaleOfTheRighteous::class.java, "tale_of_the_righteous") }
    private val phileasPage by lazy { QuestDialogue.load(TaleOfTheRighteous::class.java, "phileas") }
    private val shiroPage by lazy { QuestDialogue.load(TaleOfTheRighteous::class.java, "shiro") }
    private val duffyPage by lazy { QuestDialogue.load(TaleOfTheRighteous::class.java, "duffy") }
    private val gnosiPage by lazy { QuestDialogue.load(TaleOfTheRighteous::class.java, "gnosi") }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            forwardBase(npcTypes, TotrNpcs.phileas, TotrNpcs.phileas_vis)
            register(npcTypes, TotrNpcs.phileas_vis, TALE_OF_THE_RIGHTEOUS, wants = { true }) { talkPhileas(it) }
            forwardBase(npcTypes, TotrNpcs.shiro, TotrNpcs.shiro_vis)
            register(npcTypes, TotrNpcs.shiro_vis, TALE_OF_THE_RIGHTEOUS, wants = { true }) { talkShiro(it) }
            forwardBase(npcTypes, TotrNpcs.temple_duffy, TotrNpcs.temple_duffy_vis)
            register(npcTypes, TotrNpcs.temple_duffy_vis, TALE_OF_THE_RIGHTEOUS, wants = { true }) {
                talkSummitDuffy(it)
            }
            forwardBase(npcTypes, TotrNpcs.temple_gnosi, TotrNpcs.temple_gnosi_vis)
            register(npcTypes, TotrNpcs.temple_gnosi_vis, TALE_OF_THE_RIGHTEOUS, wants = { true }) {
                talkGnosiStandard(it)
            }
            register(npcTypes, TotrNpcs.cave_duffy, TALE_OF_THE_RIGHTEOUS, wants = { true }) { talkCaveDuffy(it) }
            register(npcTypes, TotrNpcs.cave_gnosi, TALE_OF_THE_RIGHTEOUS, wants = { true }) { talkCaveGnosi(it) }
        }
        onArea(TotrAreas.phileas_house) { enterPhileasHouse() }
        QuestRewards.register(TALE_OF_THE_RIGHTEOUS) {
            invAddOrDrop(objRepo, TotrObjs.coins, REWARD_COINS)
            statAdvance(stats.mining, REWARD_MINING_XP * xpMods.get(player, stats.mining))
            invAddOrDrop(objRepo, TotrObjs.memoir_page)
        }
    }

    /* State */

    private val ProtectedAccess.state: Int
        get() = player.totrState

    private fun ProtectedAccess.setState(value: Int) {
        player.setTotrState(value)
    }

    private fun ProtectedAccess.meetsStart(): Boolean =
        statBase(stats.strength) >= START_STRENGTH &&
            statBase(stats.mining) >= START_MINING &&
            player.isQuestComplete(CLIENT_OF_KOUREND)

    /* Dialogue */

    private suspend fun ProtectedAccess.section(
        npc: Npc?,
        source: QuestDialogue,
        title: String,
        hooks: QuestDialogueHooks = SimpleQuestHooks(),
    ) {
        val nodes = source.section(title)
        if (npc != null) {
            startDialogue(npc) { QuestDialogueRunner(hooks, TOTR_SPEAKERS).run(this, nodes) }
        } else {
            startDialogue { QuestDialogueRunner(hooks, TOTR_SPEAKERS).run(this, nodes) }
        }
    }

    /** [base] whose `tag` action runs [then] (a Wiki "continue in that branch" jump). */
    private fun jumpTo(base: QuestDialogueHooks, tag: String, then: () -> List<Node>): QuestDialogueHooks =
        object : QuestDialogueHooks by base {
            override fun takesOver(tag2: String): Boolean = tag2 == tag || base.takesOver(tag2)

            override suspend fun Dialogue.onAction(tag2: String) {
                if (tag2 == tag) {
                    QuestDialogueRunner(base, TOTR_SPEAKERS).run(this, then())
                } else {
                    with(base) { onAction(tag2) }
                }
            }
        }

    /* Phileas Rimor */

    private suspend fun ProtectedAccess.talkPhileas(npc: Npc) {
        when {
            state == 0 && !meetsStart() -> section(npc, phileasPage, "Before Tale of the Righteous")
            state == 0 -> phileasStart(npc)
            state < SKELETON -> section(npc, dialogue, "Talking to Phileas again")
            state == SKELETON -> {
                section(npc, dialogue, "Talking to Phileas (2)")
                if (state == SKELETON) setState(TOLD_PHILEAS)
            }
            else -> section(npc, dialogue, "Talking to Phileas again (2)")
        }
    }

    private suspend fun ProtectedAccess.phileasStart(npc: Npc) {
        val base =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player does not have the requirements to start the quest:" to { !meetsStart() },
                        "If the player has the requirements to start the quest:" to { meetsStart() },
                    ),
                options = mapOf("Yes." to { if (state == 0) setState(STARTED) }),
            )
        // "Who are you?" ends with the player asking for work, then `below`: the
        // "Do you need help with anything?" answer, from after its own first line.
        val hooks =
            jumpTo(base, "below") {
                dialogue.branch("Talking to Phileas", "Do you need help with anything?").drop(1)
            }
        section(npc, dialogue, "Talking to Phileas", hooks)
    }

    private suspend fun ProtectedAccess.enterPhileasHouse() {
        if (state != REPORTED) return
        setState(HOUSE_SEEN)
        section(null, dialogue, "Entering Phileas' home")
    }

    /* Lord Shiro Shayzien */

    private suspend fun ProtectedAccess.talkShiro(npc: Npc) {
        when {
            state == 0 -> section(npc, shiroPage, "Prior to starting Tale of the Righteous")
            state < TOLD_PHILEAS -> section(npc, shiroPage, "Standard dialogue")
            state == TOLD_PHILEAS -> {
                section(npc, dialogue, "Talking to Lord Shayzien")
                if (state == TOLD_PHILEAS) setState(APPROVED)
            }
            state < GNOSI -> section(npc, dialogue, "Talking to Lord Shayzien again")
            state == GNOSI -> {
                section(npc, dialogue, "Reporting to Lord Shayzien")
                if (state == GNOSI) setState(REPORTED)
            }
            state == REPORTED -> section(npc, dialogue, "Talking to Lord Shayzien again (2)")
            state == HOUSE_SEEN -> shiroFinish(npc)
            lostMemoirPage() -> {
                invAddOrDrop(objRepo, TotrObjs.memoir_page)
                section(npc, shiroPage, "If the player lost the memoir page before using it on the memoir")
            }
            else -> section(npc, shiroPage, "Standard dialogue")
        }
    }

    private suspend fun ProtectedAccess.shiroFinish(npc: Npc) {
        // The Wiki's "Quest complete!" ({{Qact}}, dropped by the converter) sits between his
        // payment line and "Need anything else citizen?": completed at the conversation's end
        // (its "(Non-quest dialogue.)" action), after the last page; a close before it leaves the
        // talk to be done again.
        val hooks =
            SimpleQuestHooks(
                actions = mapOf(COMPLETE_ACTION to { if (state == HOUSE_SEEN) completeQuest(TALE_OF_THE_RIGHTEOUS) })
            )
        section(npc, dialogue, "Returning to Lord Shayzien", hooks)
    }

    /** Shiro re-gives the page while it is in neither the memoirs nor the player's hands/bank. */
    private fun ProtectedAccess.lostMemoirPage(): Boolean =
        state >= COMPLETE &&
            player.vars[TotrVarBits.memoir_page] == 0 &&
            invTotal(inv, TotrObjs.memoir_page) == 0 &&
            invTotal(bank, TotrObjs.memoir_page) == 0

    /* Historian Duffy and Gnosi */

    private suspend fun ProtectedAccess.talkSummitDuffy(npc: Npc) {
        when {
            state < APPROVED -> section(npc, duffyPage, "Before completion of Tale of the Righteous")
            state == APPROVED -> {
                section(npc, dialogue, "Talking to Historian Duffy")
                if (state == APPROVED) setState(DUFFY)
            }
            else -> returnToDuffy(npc)
        }
    }

    private suspend fun ProtectedAccess.returnToDuffy(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        // Read as "hasn't been past the gate yet" (killed but altar not
                        // inspected: still "Not yet.").
                        "If the player did not kill the Corrupt Lizardman:" to { state < ALTAR },
                        "If the player inspected the unstable altar:" to { state >= ALTAR },
                    )
            )
        section(npc, dialogue, "Returning to Duffy", hooks)
        if (state == ALTAR) setState(TOLD_DUFFY)
    }

    private suspend fun ProtectedAccess.talkCaveDuffy(npc: Npc) {
        when {
            state < TOLD_DUFFY -> section(npc, duffyPage, "Before completion of Tale of the Righteous")
            state < COMPLETE -> {
                section(npc, dialogue, "Talking to Duffy in the cave")
                if (state == TOLD_DUFFY) setState(CAVE_DUFFY)
            }
            else -> section(npc, duffyPage, "After completion of Tale of the Righteous")
        }
    }

    private suspend fun ProtectedAccess.talkCaveGnosi(npc: Npc) {
        when {
            state == CAVE_DUFFY -> {
                section(npc, dialogue, "Talking to Gnosi")
                if (state == CAVE_DUFFY) setState(GNOSI)
            }
            state >= COMPLETE -> section(npc, gnosiPage, "After completion of Tale of the Righteous", gnosiHooks())
            else -> talkGnosiStandard(npc)
        }
    }

    private suspend fun ProtectedAccess.talkGnosiStandard(npc: Npc) {
        section(npc, gnosiPage, "Standard dialogue", gnosiHooks())
    }

    private fun ProtectedAccess.gnosiHooks(): QuestDialogueHooks =
        SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player has not completed Tale of the Righteous:" to { state < COMPLETE },
                    "If the player has completed Tale of the Righteous:" to { state >= COMPLETE },
                )
        )

    companion object {
        const val STARTED = 1
        const val PRISON = 2
        /** It saved 3 until 2026-12-20 (rsmod-backlog#1367): whatever is above [PRISON] has the puzzle solved. */
        const val CLEANSED = 4
        // Quest Helper's values (QH sync): 4 investigate the skeleton, 5 report to Phileas, 6 Shiro,
        // 7 Duffy. Ours named the step done (skeleton = 5, Phileas told = 6, Shiro approved = 7).
        const val SKELETON = 5
        const val TOLD_PHILEAS = 6
        const val APPROVED = 7
        const val DUFFY = 8
        /** Cache: `shayzienquest_cave` shows the roped crevice from 9. */
        const val ROPE = 9
        const val KILLED = 10
        const val ALTAR = 11
        /** Cache: the summit Duffy / Gnosi multis hide from 12. */
        const val TOLD_DUFFY = 12
        const val CAVE_DUFFY = 13
        const val GNOSI = 14
        /** Cache: Phileas hides and his furniture shows broken from 15. */
        const val REPORTED = 15
        const val HOUSE_SEEN = 16
        const val COMPLETE = 17


        const val START_STRENGTH = 16
        const val START_MINING = 10
        private const val REWARD_COINS = 8000
        private const val REWARD_MINING_XP = 1500.0
        private const val COMPLETE_ACTION = "(Non-quest dialogue.)"

        val TALE_OF_THE_RIGHTEOUS =
            QuestDef(
                name = "Tale of the Righteous",
                varbit = { TotrVarBits.progress },
                complete = COMPLETE,
                questPoints = 1,
                rewards = listOf("8,000 Coins", "1,500 Mining XP", "A page for Kharedst's memoirs"),
                scrollObj = { TotrObjs.memoir_page },
                listRow = "quest_taleoftherighteous",
            )
    }
}

/** The altar's "Mysterious Voice" speaks with the cache's phantom chathead. */
internal val TOTR_SPEAKERS by lazy { mapOf("Mysterious Voice" to TotrNpcs.voice) }

internal val Player.totrState: Int
    get() = questState(TaleOfTheRighteous.TALE_OF_THE_RIGHTEOUS)

internal fun Player.setTotrState(value: Int) {
    setQuestState(TaleOfTheRighteous.TALE_OF_THE_RIGHTEOUS, value)
}
