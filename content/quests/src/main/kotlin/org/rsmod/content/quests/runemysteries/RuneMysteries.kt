package org.rsmod.content.quests.runemysteries

import jakarta.inject.Inject
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.rewardupdates.QuestRewardUpdates
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Rune Mysteries (OSRS Wiki): Duke Horacio's air talisman -> Archmage Sedridor (Wizards' Tower
 * basement) -> research package -> Aubury (Varrock) -> research notes -> Sedridor.
 * `runemysteries` varp (cache db end state 6): 0 not started, 1 has the talisman, 3 has the
 * package, 5 has the notes, 6 complete. Lost items are handed out again by whoever gave them.
 *
 * Aubury's Talk-to belongs to the Runecraft module (essence mine teleport), so his steps run when
 * the research package or notes are used on him. The Runecraft gate on this quest is the
 * QuestGates feature toggle (default off).
 */
class RuneMysteries
@Inject
constructor(private val npcTypes: NpcTypeList, private val objRepo: ObjRepository, private val rewardUpdates: QuestRewardUpdates) :
    PluginScript() {
    private val dialogue by lazy {
        QuestDialogue.load(RuneMysteries::class.java, "rune_mysteries")
    }

    override fun ScriptContext.startup() {
        JournalStages.register(RUNE_MYSTERIES) { journalStep(it) }
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(RUNE_MYSTERIES) {
            give(RuneMysteriesObjs.air_talisman)
            with(rewardUpdates) { grantUpdate(RUNE_MYSTERIES) } // 3 Nov 2026 reward update (shared with the login catch-up)
        }
        // Quest-tagged defaults: Dragon Slayer, Ides of Milk and Lost Tribe also want the Duke, and
        // Temple of the Eye wants Sedridor; while one did, the start / hand-ins were unreachable.
        with(QuestTalk) {
            default(npcTypes, RuneMysteriesNpcs.duke, RUNE_MYSTERIES, wants = { state <= HAS_TALISMAN }) {
                talkDuke(it)
            }
        }
        for (sedridor in RuneMysteriesNpcs.sedridors) {
            with(QuestTalk) {
                default(npcTypes, sedridor, RUNE_MYSTERIES, wants = { state in HAS_TALISMAN..HAS_NOTES }) {
                    talkSedridor(it)
                }
            }
            // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
            onOpNpcU(sedridor, RuneMysteriesObjs.air_talisman) { questTalk(it.npc, sedridor) }
            onOpNpcU(sedridor, RuneMysteriesObjs.research_notes) { questTalk(it.npc, sedridor) }
        }
        // We spawn the op-less base `head_wizard`: its clicks arrive on the base id, so forward
        // them to the variants' conversations (Rune Mysteries, Temple of the Eye...).
        with(QuestTalk) { forwardBase(npcTypes, RuneMysteriesNpcs.head_wizard, RuneMysteriesNpcs.sedridors[0]) }
        val aubury = RuneMysteriesNpcs.aubury
        onOpNpcU(aubury, RuneMysteriesObjs.research_package) { auburyStep(it.npc) }
        onOpNpcU(aubury, RuneMysteriesObjs.research_notes) { auburyStep(it.npc) }
        // Aubury's Talk-to belongs to Runecraft (shop + essence-mine teleport). While the package /
        // notes step is open, his Talk-to runs the quest's conversation instead.
        OpInterceptors.register(AuburyTalkClaim())
    }

    private inner class AuburyTalkClaim : OpInterceptors.NpcOp {
        private val ids by lazy { RuneMysteriesNpcs.auburys.map { it.id }.toSet() }

        override val auditName: String = "Rune Mysteries: Aubury"

        override fun claims(player: Player, npc: Npc, op: InteractionOp): Boolean =
            op == InteractionOp.Op1 &&
                (npc.id in ids || npc.visType.id in ids) &&
                player.questState(RUNE_MYSTERIES) in HAS_PACKAGE..HAS_NOTES

        override suspend fun ProtectedAccess.run(npc: Npc, op: InteractionOp) {
            auburyStep(npc)
        }
    }

    /**
     * Journal: the talisman hand-in and the package (and the package hand-in and the notes) happen in
     * one conversation: HAS_TALISMAN shows step 1, HAS_NOTES step 5 (step 4 is passed in the same
     * chat, step 6 is the hand-in that completes the quest). `null`: the pinned stage.
     */
    private fun journalStep(player: Player): Int? =
        when (player.questState(RUNE_MYSTERIES)) {
            HAS_TALISMAN -> 1
            HAS_NOTES -> 5
            else -> null
        }

    private val ProtectedAccess.state: Int
        get() = player.questState(RUNE_MYSTERIES)

    private fun ProtectedAccess.give(obj: ObjType) {
        invAddOrDrop(objRepo, obj)
    }

    private suspend fun ProtectedAccess.talkDuke(npc: Npc) {
        val talisman = RuneMysteriesObjs.air_talisman
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player lost the talisman:" to { !carries(talisman) },
                        "If the player has the talisman:" to { carries(talisman) },
                    ),
                boxes =
                    mapOf(
                        "The Duke hands you the talisman." to {
                            give(talisman)
                            if (state == 0) player.setQuestState(RUNE_MYSTERIES, HAS_TALISMAN)
                            false
                        },
                    ),
            )
        when (state) {
            0 -> runQuestSection(npc, dialogue, "Talking to Duke Horacio", hooks)
            HAS_TALISMAN -> runQuestSection(npc, dialogue, "Talking to Duke Horacio again", hooks)
            else ->
                startDialogue(npc) { chatNpc(neutral, "Greetings. Welcome to my castle.") }
        }
    }

    private suspend fun ProtectedAccess.talkSedridor(npc: Npc) {
        val talisman = RuneMysteriesObjs.air_talisman
        val pkg = RuneMysteriesObjs.research_package
        val notes = RuneMysteriesObjs.research_notes
        val recovering = state == HAS_PACKAGE && !carries(pkg) && !carries(notes)
        var complete = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has the talisman:" to { carries(talisman) },
                        "If the player does have the talisman:" to { carries(talisman) },
                        "If the player does not have the talisman:" to { !carries(talisman) },
                        "If the player doesn't have the talisman:" to { !carries(talisman) },
                        WITHOUT_DOUBT to { true },
                        "If the player gave the talisman to while doubting his identity:" to
                            { false },
                        "If the player lost the package:" to { !carries(pkg) },
                        "If the player has the package:" to { carries(pkg) },
                        "If the player has the notes:" to { carries(notes) },
                        "If the player does not have the notes:" to { !carries(notes) },
                    ),
                boxes =
                    mapOf(
                        // The talisman goes with the package (one box), so a chat closed between the
                        // two lines doesn't lose it.
                        "You hand the talisman to Sedridor." to { false },
                        "Sedridor hands you a package." to {
                            if (carries(talisman)) invDel(inv, talisman)
                            give(pkg)
                            player.setQuestState(RUNE_MYSTERIES, HAS_PACKAGE)
                            false
                        },
                        "You hand the notes to Sedridor." to {
                            if (carries(notes)) {
                                invDel(inv, notes)
                                complete = true
                            }
                            false
                        },
                    ),
            )
        when (state) {
            0 ->
                startDialogue(npc) {
                    // authored: fallback line, the Wiki transcript has none
                    chatNpc(neutral, "Welcome, adventurer, to the Wizards' Tower.")
                }
            HAS_TALISMAN -> runQuestSection(npc, dialogue, "Talking to Archmage Sedridor", hooks)
            HAS_PACKAGE -> runQuestSection(npc, dialogue, "Talking to Sedridor again", hooks)
            // Completed with the notes (a closed chat lost the notes, not the quest).
            HAS_NOTES ->
                commitOnClose({
                    if (complete) {
                        complete = false
                        completeQuest(RUNE_MYSTERIES) // The air talisman comes from the reward hook.
                    }
                }) {
                    runQuestSection(npc, dialogue, "Talking to Sedridor", hooks)
                }
            else ->
                startDialogue(npc) {
                    // authored: fallback line, the Wiki transcript has none
                    chatNpc(happy, "Thanks to you, we have rediscovered the art of Runecrafting!")
                }
        }
        if (complete) {
            completeQuest(RUNE_MYSTERIES) // The air talisman comes from the reward hook.
        }
    }

    private suspend fun ProtectedAccess.auburyStep(npc: Npc) {
        val pkg = RuneMysteriesObjs.research_package
        val notes = RuneMysteriesObjs.research_notes
        val recovering = state == HAS_PACKAGE && !carries(pkg) && !carries(notes)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        // Recovery: a hand-in interrupted after the package went (old code deleted it
                        // first) left the quest at HAS_PACKAGE with no package: finish it.
                        "If the player has the package:" to { carries(pkg) || recovering },
                        "If the player does not have the package:" to { !carries(pkg) && !recovering },
                        "If the player lost the notes:" to { !carries(notes) },
                        "If the player has the notes:" to { carries(notes) },
                    ),
                boxes =
                    mapOf(
                        // The package is only taken together with the notes being given, so an
                        // interrupted conversation can't lose it.
                        "Aubury hands you some research notes." to {
                            if (carries(pkg)) invDel(inv, pkg)
                            give(notes)
                            player.setQuestState(RUNE_MYSTERIES, HAS_NOTES)
                            false
                        },
                    ),
            )
        when (state) {
            HAS_PACKAGE -> runQuestSection(npc, dialogue, "Talking to Aubury", hooks)
            HAS_NOTES -> runQuestSection(npc, dialogue, "Talking to Aubury again", hooks)
            // authored: fallback line, the Wiki transcript has none
            else -> startDialogue(npc) { chatNpc(neutral, "I don't need that, thank you.") }
        }
    }

    companion object {
        private const val WITHOUT_DOUBT =
            "If the player gave the talisman to him without doubting his identity:"

        const val HAS_TALISMAN = 1
        const val HAS_PACKAGE = 3
        const val HAS_NOTES = 5

        val RUNE_MYSTERIES =
            QuestDef(
                name = "Rune Mysteries",
                varp = { RuneMysteriesVarps.runemysteries },
                complete = 6,
                questPoints = 1,
                rewards = listOf("Air talisman", "Access to the Rune essence mine", "500 Runecraft XP"),
                scrollObj = { RuneMysteriesObjs.air_talisman },
            )
    }
}

// Every cache ref Rune Mysteries uses (re-check after the rev 243 cutover).

internal object RuneMysteriesNpcs : NpcReferences() {
    val duke = find("duke_of_lumbridge")
    val aubury = find("aubury_2op")
    val auburys = listOf(find("aubury"), find("aubury_2op"), find("aubury_3op"))

    /** The spawned head_wizard is a multinpc; its variants carry Talk-to. */
    val sedridors = listOf(find("head_wizard_1op"), find("head_wizard_2op"))
    val head_wizard = find("head_wizard")
}

internal object RuneMysteriesObjs : ObjReferences() {
    val air_talisman = find("air_talisman")
    val research_package = find("research_package")
    val research_notes = find("research_notes")
}

internal object RuneMysteriesVarps : VarpReferences() {
    val runemysteries = find("runemysteries")
}
