package org.rsmod.content.quests.impcatcher

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Imp Catcher (OSRS Wiki): Wizard Mizgog wants his red, yellow, black and white beads back (imps
 * drop them). `imp` varp: 0 not started, 1 started, 2 complete. All four beads are handed in
 * together (the transcript has no partial hand-in). Reward: amulet of accuracy, 875 Magic xp, 1 QP.
 */
class ImpCatcher
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val xpMods: XpModifiers,
    private val objRepo: ObjRepository,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(ImpCatcher::class.java, "imp_catcher") }

    override fun ScriptContext.startup() {
        JournalStages.register(IMP_CATCHER) { journalStep(it) }
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(IMP_CATCHER) {
            invAddOrDrop(objRepo, ImpCatcherObjs.amulet_of_accuracy)
            statAdvance(stats.magic, 875.0 * xpMods.get(player, stats.magic))
        }
        // The spawned base type is a multinpc; its quest/post-quest variants carry Talk-to.
        for (mizgog in ImpCatcherNpcs.variants) {
            onNpcOpLabel(npcTypes, mizgog, "Talk-to") { talk(it) }
            // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
            onOpNpcU(mizgog, ImpCatcherObjs.black_bead) { talk(it.npc) }
            onOpNpcU(mizgog, ImpCatcherObjs.red_bead) { talk(it.npc) }
            onOpNpcU(mizgog, ImpCatcherObjs.white_bead) { talk(it.npc) }
            onOpNpcU(mizgog, ImpCatcherObjs.yellow_bead) { talk(it.npc) }
        }
    }

    /** Journal: step 2 once all four beads are carried (they stay at state 1 until handed in). */
    private fun journalStep(player: Player): Int? =
        when (player.questState(IMP_CATCHER)) {
            1 -> if (ImpCatcherObjs.beads.all { it in player.inv }) 2 else 1
            else -> null
        }

    private fun ProtectedAccess.hasBeads(): Boolean = ImpCatcherObjs.beads.all { carries(it) }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        var finish = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player already has all four beads in their inventory:" to
                            { hasBeads().also { finish = it } },
                        "If the player does not have all four beads in their inventory:" to
                            { !hasBeads() },
                    ),
                options =
                    mapOf(
                        "Yes." to { player.setQuestState(IMP_CATCHER, 1) },
                    ),
            )
        when (player.questState(IMP_CATCHER)) {
            0 -> runQuestSection(npc, dialogue, "Talking to Wizard Mizgog", hooks)
            1 ->
                if (hasBeads()) {
                    finish = true
                    runQuestSection(npc, dialogue, "Giving the beads to Wizard Mizgog", hooks)
                } else {
                    val section =
                        if (ImpCatcherObjs.beads.any { carries(it) }) {
                            "Speaking to Wizard Mizgog with some beads"
                        } else {
                            "Speaking to Wizard Mizgog with no beads"
                        }
                    runQuestSection(npc, dialogue, section, hooks)
                }
            else ->
                // authored: fallback line, the Wiki transcript has none
                startDialogue(npc) { chatNpc(happy, "Thank you for finding my beads, friend!") }
        }
        if (finish && hasBeads()) {
            for (bead in ImpCatcherObjs.beads) {
                invDel(inv, bead)
            }
            runQuestSection(npc, dialogue, "Quest complete")
            completeQuest(IMP_CATCHER) // Rewards come from the reward hook.
        }
    }

    companion object {
        val IMP_CATCHER =
            QuestDef(
                name = "Imp Catcher",
                varp = { ImpCatcherVarps.imp },
                complete = 2,
                questPoints = 1,
                rewards = listOf("875 Magic XP", "Amulet of accuracy"),
                scrollObj = { ImpCatcherObjs.amulet_of_accuracy },
            )
    }
}

// Every cache ref Imp Catcher uses (re-check after the rev 243 cutover).

internal object ImpCatcherNpcs : NpcReferences() {
    val variants = listOf(find("wizard_mizgog_quest"), find("wizard_mizgog_post"))
}

internal object ImpCatcherObjs : ObjReferences() {
    val red_bead = find("red_bead")
    val yellow_bead = find("yellow_bead")
    val black_bead = find("black_bead")
    val white_bead = find("white_bead")
    val amulet_of_accuracy = find("amulet_of_accuracy")

    val beads = listOf(red_bead, yellow_bead, black_bead, white_bead)
}

internal object ImpCatcherVarps : VarpReferences() {
    val imp = find("imp")
}
