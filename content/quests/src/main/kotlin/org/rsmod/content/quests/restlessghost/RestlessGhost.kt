package org.rsmod.content.quests.restlessghost

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.front
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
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
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Restless Ghost (OSRS Wiki). `prieststart` varp (cache db end state 5): 0, 1 started (Father
 * Aereck), 2 has the Amulet of Ghostspeak (Father Urhney), 3 spoke to the ghost wearing it, 4 has
 * the skull (Wizards' Tower basement altar), 5 complete (skull put in the opened coffin).
 * The coffin opens/closes in place; the altar's skull shows through its cache multiloc varbit.
 * Taking the skull spawns the skeleton that attacks. Reward: 1125 Prayer xp, 1 QP.
 */
class RestlessGhost
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
    private val npcRepo: NpcRepository,
    private val aiInteractions: AiPlayerInteractions,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val dialogue by lazy {
        QuestDialogue.load(RestlessGhost::class.java, "restless_ghost")
    }

    override fun ScriptContext.startup() {
        JournalStages.register(RESTLESS_GHOST) { journalStep(it) }
        // ::questcomplete only: Father Urhney gives the ghostspeak amulet mid-quest.
        QuestRewards.keepItems(RESTLESS_GHOST, QuestRewards.KeptItem(RestlessGhostObjs.amulet))
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(RESTLESS_GHOST) {
            statAdvance(stats.prayer, 1125.0 * xpMods.get(player, stats.prayer))
        }
        // Tagged: the start stays offered while The Lost Tribe wants Father Aereck.
        with(QuestTalk) {
            default(npcTypes, RestlessGhostNpcs.aereck, RESTLESS_GHOST, wants = { state == 0 }) { talkAereck(it) }
        }
        onNpcOpLabel(npcTypes, RestlessGhostNpcs.urhney, "Talk-to") { talkUrhney(it) }
        onNpcOpLabel(npcTypes, RestlessGhostNpcs.ghost, "Talk-to") { talkGhost(it) }
        onLocOpLabel(locTypes, RestlessGhostLocs.coffin_shut, "Open") { openCoffin(it) }
        for (open in RestlessGhostLocs.coffins_open) {
            onLocOpLabel(locTypes, open, "Search") { searchCoffin() }
            onLocOpLabel(locTypes, open, "Close") { closeCoffin(it) }
            onOpLocU(open, RestlessGhostObjs.skull) { skullInCoffin() }
        }
        onOpLocU(RestlessGhostLocs.coffin_shut, RestlessGhostObjs.skull) {
            runQuestSection(null, dialogue, "Using the skull on the closed coffin")
        }
        for (altar in RestlessGhostLocs.altars) {
            onLocOpLabel(locTypes, altar, "Search") { searchAltar() }
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(RESTLESS_GHOST)

    private fun ProtectedAccess.wearsAmulet(): Boolean =
        player.front?.id == RestlessGhostObjs.amulet.id

    private suspend fun ProtectedAccess.talkAereck(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Yes" to {
                            if (state == 0) player.setQuestState(RESTLESS_GHOST, STARTED)
                        },
                    ),
            )
        val section =
            when (state) {
                0 -> "Starting out"
                STARTED -> "Talking to Father Aereck again"
                HAS_SKULL -> "Talking to Father Aereck with the skull"
                in HAS_AMULET..SPOKE_TO_GHOST -> "Talking to Father Aereck"
                else -> null
            }
        if (section == null) {
            // authored: fallback line, the Wiki transcript has none
            startDialogue(npc) { chatNpc(happy, "Thank you for laying that poor spirit to rest.") }
            return
        }
        runQuestSection(npc, dialogue, section, hooks)
    }

    private suspend fun ProtectedAccess.talkUrhney(npc: Npc) {
        val amulet = RestlessGhostObjs.amulet
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If they player currently has it in their inventory:" to
                            { carries(amulet) || wearsAmulet() },
                        "If the player does not have inventory space:" to { inv.isFull() },
                        "If the player has inventory space:" to { !inv.isFull() },
                    ),
                boxes =
                    mapOf(
                        "Father Urhney hands you an amulet." to {
                            if (!carries(amulet) && !wearsAmulet()) {
                                invAddOrDrop(objRepo, amulet)
                            }
                            if (state == STARTED) player.setQuestState(RESTLESS_GHOST, HAS_AMULET)
                            false
                        },
                    ),
            )
        val section =
            when {
                state == STARTED -> "Talking to Father Urhney"
                state in HAS_AMULET until COMPLETE -> "If the ghostspeak amulet is ever lost"
                else -> "Talking to Father Urhney"
            }
        runQuestSection(npc, dialogue, section, hooks)
    }

    private suspend fun ProtectedAccess.talkGhost(npc: Npc) {
        val wearing = wearsAmulet()
        val section =
            when {
                state < HAS_AMULET || !wearing -> "Without wearing the Amulet of Ghostspeak"
                state == HAS_AMULET -> AMULET_TALK
                state == SPOKE_TO_GHOST ->
                    "Talking to the Restless ghost again with the amulet of ghostspeak"
                state == HAS_SKULL -> "Talking to the Restless ghost (2)"
                else -> AMULET_TALK
            }
        // "Yes, ok. Do you know WHY you're a ghost?" goes on as "Yep, now tell me what the problem is."
        // (#1643): the task, the warlock and the skull, from "I've been told a certain task...".
        val story = {
            dialogue.branch(AMULET_TALK, "Yep, now tell me what the problem is.").dropWhile {
                !(it is Node.Line && it.text.startsWith("I've been told a certain task"))
            }
        }
        // "Wow, this amulet works!" offers "Yes, ok. Do you know why you're a ghost?" as a bare `above`
        // (the Wiki's "same as the earlier option"), but the earlier option says WHY, so the runner found no
        // match and ended the chat. Its pick now plays that WHY answer (without its `above`), then the story.
        val whyLower =
            object : QuestDialogueHooks {
                override suspend fun Dialogue.onOption(label: String) {
                    if (label != WHY_LOWER) return
                    val why = dialogue.branch(AMULET_TALK, WHY).filterNot { it is Node.Action }
                    QuestDialogueRunner(SimpleQuestHooks()).run(this, why + story())
                }
            }
        runQuestSection(npc, dialogue, section, LoopJumpHooks(whyLower, mapOf(WHY to story)))
        if (state == HAS_AMULET && wearing) {
            player.setQuestState(RESTLESS_GHOST, SPOKE_TO_GHOST)
        }
    }

    private fun ProtectedAccess.openCoffin(coffin: BoundLocInfo) {
        locRepo.change(coffin, RestlessGhostLocs.coffin_open, COFFIN_OPEN_TICKS)
        mes("You open the coffin.")
    }

    private fun ProtectedAccess.closeCoffin(coffin: BoundLocInfo) {
        locRepo.change(coffin, RestlessGhostLocs.coffin_shut, COFFIN_OPEN_TICKS)
        mes("You close the coffin.")
    }

    private suspend fun ProtectedAccess.searchCoffin() {
        if (state >= COMPLETE) {
            runQuestSection(null, dialogue, "Searching the coffin after the quest")
        } else {
            runQuestSection(null, dialogue, "Searching the coffin")
        }
    }

    private suspend fun ProtectedAccess.skullInCoffin() {
        if (state != HAS_SKULL || !carries(RestlessGhostObjs.skull)) return
        invDel(inv, RestlessGhostObjs.skull)
        // The skull is in the coffin: a closed chat still completes the quest.
        commitOnClose({
            completeQuest(RESTLESS_GHOST) // Rewards come from the reward hook.
        }) {
            runQuestSection(null, dialogue, "Putting the skull in the coffin", speakers = mapOf("Restless ghost" to RestlessGhostNpcs.ghost))
        }
    }

    private suspend fun ProtectedAccess.searchAltar() {
        when {
            state >= COMPLETE ->
                runQuestSection(null, dialogue, "Searching the altar after the quest")
            carries(RestlessGhostObjs.skull) ->
                runQuestSection(null, dialogue, "Searching the altar (2)")
            state == SPOKE_TO_GHOST || state == HAS_SKULL -> {
                invAddOrDrop(objRepo, RestlessGhostObjs.skull)
                VarPlayerIntMapSetter.set(player, RestlessGhostVarBits.altar, 1)
                player.setQuestState(RESTLESS_GHOST, HAS_SKULL)
                mes("You find a skull on the altar and take it.")
                spawnSkeleton()
            }
            else -> mes("You search the altar but find nothing of interest.")
        }
    }

    /**
     * Journal: each state covers a task plus the walk to the next one; the walk is only told apart
     * for the Wizards' Tower basement (step 7: the box around the basement spot 3104,9571 that
     * GotrScript's TOWER_BASEMENT uses). `null`: the pinned stage.
     */
    private fun journalStep(player: Player): Int? {
        val c = player.coords
        val inTowerBasement = c.level == 0 && c.x in 3085..3130 && c.z in 9545..9595
        return when (player.questState(RESTLESS_GHOST)) {
            STARTED -> 2
            HAS_AMULET -> 4
            SPOKE_TO_GHOST -> if (inTowerBasement) 7 else 6
            HAS_SKULL -> 8
            else -> null
        }
    }

    /** OSRS: a skeleton (level 13) appears and attacks when the skull is taken. */
    private fun ProtectedAccess.spawnSkeleton() {
        val skeleton = Npc(npcTypes[RestlessGhostNpcs.skeleton], player.coords)
        npcRepo.add(skeleton, SKELETON_TICKS)
        skeleton.opPlayer2(player, aiInteractions)
        mes("A skeleton appears!")
    }

    companion object {
        private const val SKELETON_TICKS = 500
        const val STARTED = 1
        const val HAS_AMULET = 2
        const val SPOKE_TO_GHOST = 3
        const val HAS_SKULL = 4
        const val COMPLETE = 5
        private const val COFFIN_OPEN_TICKS = 300
        private const val AMULET_TALK = "While wearing the Amulet of Ghostspeak"
        private const val WHY = "Yes, ok. Do you know WHY you're a ghost?"
        private const val WHY_LOWER = "Yes, ok. Do you know why you're a ghost?"

        val RESTLESS_GHOST =
            QuestDef(
                name = "The Restless Ghost",
                listRow = "quest_restlessghost",
                varp = { RestlessGhostVarps.prieststart },
                complete = COMPLETE,
                questPoints = 1,
                rewards = listOf("1,125 Prayer XP"),
                scrollObj = { RestlessGhostObjs.skull },
            )
    }
}

// Every cache ref The Restless Ghost uses (re-check after the rev 243 cutover).

internal object RestlessGhostNpcs : NpcReferences() {
    val aereck = find("father_aereck")
    val urhney = find("father_urhney")
    val ghost = find("ghostx")
    val skeleton = find("skull_skeleton")
}

internal object RestlessGhostLocs : LocReferences() {
    val coffin_shut = find("shutghostcoffin")
    val coffin_open = find("openghostcoffin")
    val coffins_open =
        listOf(
            find("openghostcoffin"),
            find("openghostcoffin_no_head"),
            find("openghostcoffin_with_head"),
        )
    val altars =
        listOf(
            find("restless_ghost_altar_skull"),
            find("restless_ghost_altar_no_skull"),
        )
}

internal object RestlessGhostObjs : ObjReferences() {
    val amulet = find("amulet_of_ghostspeak")
    val skull = find("ghostskull")
}

internal object RestlessGhostVarps : VarpReferences() {
    val prieststart = find("prieststart")
}

internal object RestlessGhostVarBits : VarBitReferences() {
    val altar = find("restless_ghost_altar_var")
}

/**
 * rsmod-backlog#1643: an option whose own lines end in `above`/`below` means "go on as the branch in
 * [jumps]"; the runner would only show the menu again. This runs that branch instead (on these
 * hooks), then ends the chat, so the option lands where the working path lands.
 */
private class LoopJumpHooks(
    private val base: QuestDialogueHooks,
    private val jumps: Map<String, () -> List<Node>>,
) : QuestDialogueHooks by base {
    private var picked: String? = null
    private var jumped = false

    override suspend fun Dialogue.onOption(label: String) {
        picked = label
        with(base) { onOption(label) }
    }

    override suspend fun Dialogue.onAction(tag: String) {
        val flow = tag.equals("above", ignoreCase = true) || tag.equals("below", ignoreCase = true)
        val jump = if (flow) picked?.let { jumps[it] } else null
        if (jump == null) {
            with(base) { onAction(tag) }
            return
        }
        picked = null
        QuestDialogueRunner(this@LoopJumpHooks).run(this, jump())
        jumped = true
    }

    override fun takesOver(tag: String): Boolean {
        if (jumped) {
            jumped = false
            return true
        }
        return base.takesOver(tag)
    }
}
