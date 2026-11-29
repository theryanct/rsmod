package org.rsmod.content.quests.swansong

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.swansong.SwanSong.Companion.SWAN_SONG
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType

/** The quest transcript and the npc transcripts used after the quest. */
internal object SwanDialogue {
    val quest: QuestDialogue by lazy { QuestDialogue.load(SwanSong::class.java, "swan_song") }
    val herman: QuestDialogue by lazy { QuestDialogue.load(SwanSong::class.java, "herman_caranos") }
    val arnold: QuestDialogue by lazy { QuestDialogue.load(SwanSong::class.java, "arnold_lydspor") }
    val franklin: QuestDialogue by lazy { QuestDialogue.load(SwanSong::class.java, "franklin_caranos") }
    val frumscone: QuestDialogue by lazy { QuestDialogue.load(SwanSong::class.java, "wizard_frumscone") }
    val crafter: QuestDialogue by lazy { QuestDialogue.load(SwanSong::class.java, "master_crafter") }
    val kathy: QuestDialogue by lazy { QuestDialogue.load(SwanSong::class.java, "kathy_corkat") }

    /** The nodes under [section]'s condition [text] (searched depth-first). */
    fun cond(dialogue: QuestDialogue, section: String, text: String): List<Node> {
        fun find(nodes: List<Node>): List<Node>? {
            for (node in nodes) {
                if (node is Node.Cond && node.text == text) return node.children
                find(node.children)?.let { return it }
            }
            return null
        }
        return find(dialogue.section(section)) ?: error("Section \"$section\" has no condition \"$text\".")
    }

    /** [section] from its first menu title (`select`) or option on, without the opening lines. */
    fun fromMenu(dialogue: QuestDialogue, section: String): List<Node> {
        val nodes = dialogue.section(section)
        val first = nodes.indexOfFirst { it is Node.Select || it is Node.Option }
        return if (first < 0) nodes else nodes.subList(first, nodes.size)
    }
}

/** Voices in quest sections that aren't the npc being talked to. */
internal val SWAN_SPEAKERS: Map<String, NpcType> by lazy {
    mapOf(
        "Wise Old Man" to SwanNpcs.wom_colony,
        "Drunken Dwarf" to SwanNpcs.drunken_dwarf,
        "Ogre Shaman" to SwanNpcs.ogre_shaman,
    )
}

/** [SWAN_SPEAKERS] plus Herman, for conversations held with the Wise Old Man. */
internal val SWAN_SPEAKERS_HERMAN: Map<String, NpcType> by lazy {
    SWAN_SPEAKERS + ("Herman Caranos" to SwanNpcs.herman)
}

internal val Player.swanStage: Int
    get() = questState(SWAN_SONG)

internal fun Player.setSwanStage(stage: Int) {
    setQuestState(SWAN_SONG, stage)
}

internal fun Player.sub(varbit: VarBitType): Int = vars[varbit]

internal fun Player.setSub(varbit: VarBitType, value: Int) {
    VarPlayerIntMapSetter.set(this, varbit, value)
}

internal fun ProtectedAccess.owns(obj: ObjType): Boolean =
    carries(obj) || invTotal(worn, obj) > 0 || invTotal(bank, obj) > 0

internal fun ProtectedAccess.count(obj: ObjType): Int = invTotal(inv, obj)

internal fun ProtectedAccess.give(objRepo: ObjRepository, obj: ObjType, count: Int = 1) {
    invAddOrDrop(objRepo, obj, count)
}

/** Runs [nodes] (a part of a section) with [npc], as [runQuestSection] does for a whole one. */
internal suspend fun ProtectedAccess.runNodes(
    npc: Npc?,
    nodes: List<Node>,
    hooks: SimpleQuestHooks = SimpleQuestHooks(),
    speakers: Map<String, NpcType> = SWAN_SPEAKERS,
) {
    if (npc != null) {
        startDialogue(npc) { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
    } else {
        startDialogue { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
    }
}

/** Runs [section] of [dialogue] (the quest transcript by default) with the quest's speakers. */
internal suspend fun ProtectedAccess.swanSection(
    npc: Npc?,
    section: String,
    hooks: SimpleQuestHooks = SimpleQuestHooks(),
    dialogue: QuestDialogue = SwanDialogue.quest,
    speakers: Map<String, NpcType> = SWAN_SPEAKERS,
) {
    runNodes(npc, dialogue.section(section), hooks, speakers)
}
