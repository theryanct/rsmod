package org.rsmod.content.quests.inaidofthemyreque

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogue.Node
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.AT_TEMPLE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.BOOK_FOUND
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.BOOK_READ
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.COMPLETE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.IN_AID_OF_THE_MYREQUE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.KEY_GIVEN
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.LIBRARY_OPEN
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * In Aid of the Myreque, part 7: Drezel and the temple library (QH 315-375).
 *
 * Drezel, pressed for the lives of Morytania's people, gives the temple library key (350). The
 * key in the keyhole by Drezel (`burgh_temple_trapdoor` 1) opens the library trapdoor (360); the
 * Ivandis bookcase holds The Sleeping Seven (370), which tells of Ivandis' tomb (375).
 *
 * Authored: Drezel gives the key without every other question exhausted (QH picks only the three
 * options); reading The Sleeping Seven is a message (no book interface here); the library's other
 * bookcase gives one of its two history books.
 */
class InAidOfTheMyrequeLibrary
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(InAidOfTheMyreque::class.java, "inaidofthemyreque") }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, LibNpcs.drezel, IN_AID_OF_THE_MYREQUE, wants = { state in AT_TEMPLE until COMPLETE }) { talkDrezel(it) }
        }
        onLocOpLabel(locTypes, LibLocs.keyhole, "Inspect") { inspectKeyhole() }
        onLocOpLabel(locTypes, LibLocs.trapdoor_open, "Climb-down") { telejump(LIBRARY_LANDING) }
        onLocOpLabel(locTypes, LibLocs.ladder_up, "Climb-up") { telejump(TEMPLE_LANDING) }
        onLocOpLabel(locTypes, LibLocs.bookcase_ivandis, "Search") { searchIvandis() }
        onLocOpLabel(locTypes, LibLocs.bookcase_history, "Search") { searchHistory() }
        onHeldOpLabel(objTypes, LibObjs.sleeping_seven, "Read") { readSleepingSeven() }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(IN_AID_OF_THE_MYREQUE)

    private fun ProtectedAccess.advance(to: Int) {
        if (state < to) player.setQuestState(IN_AID_OF_THE_MYREQUE, to)
    }

    private suspend fun ProtectedAccess.talkDrezel(npc: Npc) {
        val speakers = mapOf("Drezel" to npcTypes[LibNpcs.drezel])
        if (state >= KEY_GIVEN) {
            runQuestSection(npc, dialogue, "Talking to Drezel afterwards", speakers = speakers)
            if (LibObjs.key !in inv && vars[LibVarBits.trapdoor] == 0) invAddOrDrop(objRepo, LibObjs.key, 1) // Authored: a lost key.
            return
        }
        var keyed = false
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("If the player didn't exhaust other dialogue options:" to { false }),
                options = mapOf(KEY_OPTION to { keyed = true }),
            )
        runQuestSection(npc, dialogue, "Asking Drezel about Ivandis", hooks, speakers)
        if (!keyed) return
        invAddOrDrop(objRepo, LibObjs.key, 1)
        advance(KEY_GIVEN)
    }

    /** "Searching the library"'s keyhole half (its first box and the trapdoor condition). */
    private suspend fun ProtectedAccess.inspectKeyhole() {
        val open = vars[LibVarBits.trapdoor] == 1
        val nodes = dialogue.section("Searching the library").take(2)
        var yes = false
        val hooks =
            SimpleQuestHooks(
                conditions = mapOf("If the trapdoor is not open:" to { !open && LibObjs.key in inv }),
                options = mapOf("Yes." to { yes = true }),
            )
        startDialogue { QuestDialogueRunner(hooks, emptyMap()).run(this, nodes) }
        if (!yes || open) return
        vars[LibVarBits.trapdoor] = 1
        advance(LIBRARY_OPEN)
    }

    private suspend fun ProtectedAccess.searchIvandis() {
        findBook(LibObjs.sleeping_seven, "You find a book called The Sleeping Seven.")
        if (state >= LIBRARY_OPEN) advance(BOOK_FOUND)
    }

    private suspend fun ProtectedAccess.searchHistory() {
        val (book, text) =
            if (LibObjs.histories !in inv) LibObjs.histories to "You find a book called Histories of the Hallowland."
            else LibObjs.modern_day to "You find a book called Modern day Morytania."
        findBook(book, text)
    }

    private suspend fun ProtectedAccess.findBook(book: ObjType, text: String) {
        val node = dialogue.section("Searching the library").first { it is Node.Box && it.text == text }
        startDialogue { QuestDialogueRunner(SimpleQuestHooks(), emptyMap()).run(this, listOf(node)) }
        if (book !in inv) invAddOrDrop(objRepo, book, 1)
    }

    private fun ProtectedAccess.readSleepingSeven() {
        // Authored (not Wiki): the book's pages, in brief.
        mes("The Sleeping Seven tells of Ivandis Seergaze, who fell in Morytania and was laid to rest")
        mes("in a tomb beneath the land near Canifis, his followers sealing the way behind them.")
        if (state in BOOK_FOUND until BOOK_READ) advance(BOOK_READ)
    }

    companion object {
        private const val KEY_OPTION = "The lives of those pitiful few left in Morytania could rest on this!"
        /** Beside the library's ladder (3361,9904), and back up by the trapdoor (3441,9899). */
        val LIBRARY_LANDING = CoordGrid(3360, 9904, 0)
        val TEMPLE_LANDING = CoordGrid(3440, 9899, 0)
        val KEYHOLE = CoordGrid(3443, 9898, 0)
        val TRAPDOOR = CoordGrid(3441, 9899, 0)
        val BOOKCASE = CoordGrid(3354, 9902, 0)
    }
}

internal object LibNpcs : NpcReferences() {
    val drezel = find("priestperiltrappedmonk_vis")
}

internal object LibLocs : LocReferences() {
    val keyhole = find("burgh_library_keyhole")
    val trapdoor_open = find("burgh_temple_library_trapdoor_open")
    val ladder_up = find("burgh_temple_library_ladder_up")
    val bookcase_ivandis = find("burgh_library_bookcase_ivandis")
    val bookcase_history = find("burgh_library_bookcase_history")
}

internal object LibObjs : ObjReferences() {
    val key = find("burgh_key")
    val sleeping_seven = find("burgh_book_sevenwarriors")
    val histories = find("burgh_book_historiesofhallowland")
    val modern_day = find("burgh_book_moderndaymorytania")
}

internal object LibVarBits : VarBitReferences() {
    val trapdoor = find("burgh_temple_trapdoor")
}
