package org.rsmod.content.minigames.arceuuslibrary

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.depthsofdespair.DepthsOfDespair.Companion.DEPTHS_OF_DESPAIR
import org.rsmod.content.quests.framework.ArceuusShelves
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.blocks.HandIns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Arceuus Library's book hunt (Wiki "Arceuus Library", "Book of Arcane Knowledge", and the
 * customers' transcripts: Professor Gracklebone, Villia, Sam). A customer asks for one of the
 * library's books; Search the bookcases ([ArceuusLibraryLayout], the real 5-sequence layout that
 * shifts every 80-100 minutes); hand it in by Talk-to or by using it on them for a Book of Arcane
 * Knowledge (Read: Magic 15x level or Runecraft 5x level xp) and the Kourend & Kebos Easy task
 * "Hand in a book at the Arceuus Library."
 *
 * State (Perm, relog-safe): the real cache varbits on varp 190 (`prayguild`, Perm by default; its
 * other bits are server-written zeah unlocks, no client-only bits). `zeah_library_fetchbook` = the
 * book asked for (1-16, [LibraryBook.number]; 0 = none), `zeah_library_bookhunter` = the customer
 * (the `arceuus_library_customer_N` suffix: Villia 2, Gracklebone 3, Sam 4), kept after a hand-in
 * so that customer gives their "after" line until you help another. The cache documents neither
 * varbit's values: the encoding is ours.
 *
 * Not built: Arceuus favour (removed from OSRS in 2024, Wiki changes), Horphis' dark manuscripts
 * (removed with favour) and Biblia's hints, the books' Read texts (except the ones quests own),
 * and the no-bank / vanish-on-drop rules. Varlamore Envoy is on the shelves and asked for only
 * after The Depths of Despair (Wiki: "then normally available within the Library").
 */
class ArceuusLibraryScript
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val playerList: PlayerList,
    private val random: GameRandom,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val customers =
        listOf(
            Customer(LibraryNpcs.villia, VILLIA, VILLIA_TEXT),
            Customer(LibraryNpcs.gracklebone, GRACKLEBONE, GRACKLEBONE_TEXT),
            Customer(LibraryNpcs.sam, SAM, SAM_TEXT),
        )

    override fun ScriptContext.startup() {
        onEvent<GameLifecycle.LateCycle> { tick() }
        with(ArceuusShelves) { register(SHELF_PRIORITY) { searchShelf(it) } }
        for (customer in customers) {
            with(QuestTalk) { default(npcTypes, customer.npc) { talk(it, customer, help = false) } }
            onOpNpc3(customer.npc) { talk(it.npc, customer, help = true) }
        }
        onHeldOpLabel(objTypes, LibraryObjs.arcane_knowledge, "Read") { readArcaneKnowledge() }
        // BLOCK 4 HandIns, bound last: each book used on a customer runs that customer's hand-in.
        with(HandIns) {
            for (customer in customers) {
                for (book in ArceuusLibraryLayout.books) {
                    useOnTalk(customer.npc, listOf(book.obj)) { useBook(it, customer, book.obj) }
                }
            }
        }
    }

    /* The shifting books */

    private fun tick() {
        if (!ArceuusLibraryLayout.tick(random)) return
        for (player in playerList) {
            val c = player.coords
            if (c.x in LIBRARY_X && c.z in LIBRARY_Z) player.mes(SHIFT_MESSAGE)
        }
    }

    /* The bookcases (ArceuusLibraryShelves owns Search; this runs after its search delay) */

    /**
     * The book this bookcase holds now, as The Depths of Despair's Envoy shelf words it
     * (Transcript:The Depths of Despair, "Searching the appropriate bookshelf"). `false` (an empty
     * slot) lets the other handlers or "You don't find anything useful here." run.
     */
    private suspend fun ProtectedAccess.searchShelf(shelf: BoundLocInfo): Boolean {
        ArceuusLibraryLayout.ensure(random)
        val book = ArceuusLibraryLayout.bookAt(shelf.coords) ?: return false
        if (book === ArceuusLibraryLayout.ENVOY && !player.isQuestComplete(DEPTHS_OF_DESPAIR)) return false
        val found = "You find: <col=00007f>${book.title}</col>"
        when {
            carries(book.obj) -> startDialogue { objbox(book.obj, "$found You already have a copy.") }
            inv.isFull() -> startDialogue { objbox(book.obj, "$found You don't have room to take a copy.") }
            else -> {
                invAdd(inv, book.obj)
                startDialogue { objbox(book.obj, "$found You take a copy.") }
            }
        }
        return true
    }

    /* The customers */

    private fun ProtectedAccess.requested(): LibraryBook? =
        ArceuusLibraryLayout.book(vars[LibraryVarBits.fetchbook])

    private suspend fun ProtectedAccess.talk(npc: Npc, customer: Customer, help: Boolean) {
        val hunter = vars[LibraryVarBits.bookhunter]
        val wanted = requested()
        val text = customer.text
        when {
            wanted != null && hunter == customer.id ->
                if (carries(wanted.obj)) handIn(npc, customer, wanted) else remind(npc, text, wanted)
            wanted != null -> startDialogue(npc) { chatNpc(neutral, text.busy) }
            hunter == customer.id -> startDialogue(npc) { chatNpc(happy, text.after) }
            // Authored behaviour (not Wiki): "Help" skips the opening menu straight to the request.
            help -> startDialogue(npc) { ask(customer) }
            else ->
                startDialogue(npc) {
                    chatNpc(quiz, text.opening)
                    menu(customer)
                }
        }
    }

    private suspend fun Dialogue.menu(customer: Customer) {
        when (choice3(SURE, SURE, WHO, WHO, NO, NO)) {
            SURE -> {
                chatPlayer(quiz, SURE)
                ask(customer)
            }
            WHO -> {
                chatPlayer(quiz, WHO)
                for (line in customer.text.who) chatNpc(neutral, line)
                menu(customer)
            }
            else -> chatPlayer(neutral, NO)
        }
    }

    /** A new request: stored before it is spoken, so closing the box keeps it (relog-safe). */
    private suspend fun Dialogue.ask(customer: Customer) {
        val book = access.pickRequest()
        vars[LibraryVarBits.fetchbook] = book.number
        vars[LibraryVarBits.bookhunter] = customer.id
        chatNpc(happy, customer.text.ask(quoted(book)))
        chatPlayer(neutral, "I'll see what I can do.")
    }

    private fun ProtectedAccess.pickRequest(): LibraryBook {
        ArceuusLibraryLayout.forcedRequest?.let {
            ArceuusLibraryLayout.forcedRequest = null
            return it
        }
        val envoy = player.isQuestComplete(DEPTHS_OF_DESPAIR)
        val pool = ArceuusLibraryLayout.books.filter { envoy || it !== ArceuusLibraryLayout.ENVOY }
        return pool[random.of(pool.size)]
    }

    private suspend fun ProtectedAccess.remind(npc: Npc, text: CustomerText, wanted: LibraryBook) {
        startDialogue(npc) {
            chatNpc(quiz, text.remind(quoted(wanted)))
            chatPlayer(sad, "Not yet, sorry.")
            chatNpc(neutral, text.remindAfter)
        }
    }

    /** Book for the reward in one transaction, then the thanks (Transcript "Turning in the book"). */
    private suspend fun ProtectedAccess.handIn(npc: Npc, customer: Customer, book: LibraryBook) {
        if (!invReplace(inv, book.obj, 1, LibraryObjs.arcane_knowledge).success) return
        vars[LibraryVarBits.fetchbook] = 0
        diaries.complete(player, DiaryTask.KourendLibraryBook)
        startDialogue(npc) { chatNpc(happy, customer.text.thanks) }
    }

    /** A library book used on a customer: theirs is handed in, any other gets "I didn't ask for that". */
    private suspend fun ProtectedAccess.useBook(npc: Npc, customer: Customer, obj: ObjType) {
        val wanted = requested()
        if (wanted != null && vars[LibraryVarBits.bookhunter] == customer.id && wanted.obj.id == obj.id) {
            handIn(npc, customer, wanted)
            return
        }
        startDialogue(npc) { chatNpc(neutral, customer.text.wrong) }
    }

    /* Book of Arcane Knowledge (Transcript:Book of Arcane Knowledge) */

    private suspend fun ProtectedAccess.readArcaneKnowledge() {
        val magic = MAGIC_PER_LEVEL * statBase(stats.magic)
        val runecraft = RUNECRAFT_PER_LEVEL * statBase(stats.runecrafting)
        val pick =
            startDialogueChoice(
                "Magic: ${"%,d".format(magic)} XP",
                "Runecrafting: ${"%,d".format(runecraft)} XP",
            )
        val (stat, xp, skill) =
            when (pick) {
                1 -> Triple(stats.magic, magic, "Magic")
                2 -> Triple(stats.runecrafting, runecraft, "Runecrafting")
                else -> return
            }
        if (!invDel(inv, LibraryObjs.arcane_knowledge).success) return
        // A fixed reward like an xp lamp (XpLampScript): no xp-rate multipliers.
        statAdvance(stat, xp.toDouble(), rate = 1.0, globalRate = 1.0)
        startDialogue { objbox(LibraryObjs.arcane_knowledge, "You learn some secrets of $skill.") }
    }

    /** 1 = Magic, 2 = Runecrafting, 0 = Cancel or closed. */
    private suspend fun ProtectedAccess.startDialogueChoice(magic: String, runecraft: String): Int {
        var pick = 0
        startDialogue { pick = choice3(magic, 1, runecraft, 2, "Cancel.", 0, title = KNOWLEDGE_TITLE) }
        return pick
    }

    private fun quoted(book: LibraryBook): String = "'<col=0000ff>${book.title}</col>'"

    private class Customer(val npc: NpcType, val id: Int, val text: CustomerText)

    /** One customer's transcript lines ("Standard dialogue" and the sections after it). */
    private class CustomerText(
        val opening: String,
        val ask: (String) -> String,
        val who: List<String>,
        val remind: (String) -> String,
        val remindAfter: String,
        val busy: String,
        val wrong: String,
        val thanks: String,
        val after: String,
    )

    private companion object {
        /** Above Bear Your Soul's random find (FALLBACK), below The Depths of Despair's bay shelf. */
        const val SHELF_PRIORITY = 5
        const val VILLIA = 2
        const val GRACKLEBONE = 3
        const val SAM = 4
        const val MAGIC_PER_LEVEL = 15
        const val RUNECRAFT_PER_LEVEL = 5
        const val SURE = "Sure, what book do you want?"
        const val WHO = "Who are you?"
        const val NO = "No, sorry."
        const val KNOWLEDGE_TITLE = "What kind of knowledge will you learn?"
        const val SHIFT_MESSAGE =
            "<col=800000>You hear the shifting of books due to a mysterious force...or are you just hearing things?</col>"
        /** The Wiki's Arceuus Library map polygon bounds (all three floors). */
        val LIBRARY_X = 1606..1660
        val LIBRARY_Z = 3783..3833

        val GRACKLEBONE_TEXT =
            CustomerText(
                opening = "Hey, human, can you do me a favour? That Librarian won't help me find a book.",
                ask = { "I'm looking for: $it" },
                who =
                    listOf(
                        "I'm from the Stronghold. Mostly I teach magic, and stuff like that. Anyway, I heard " +
                            "they'd got magic here unlike anything I'd ever seen, so I came to learn what I could.",
                        "It'd really help with my learning if you'd find my book for me. Will you?",
                    ),
                remind = { "Have you found my book, human? $it" },
                remindAfter =
                    "If you do, I bet the Arceuus citizens will be grateful for you helping their customers. " +
                        "They must know their Librarian's useless.",
                busy = "Aren't you helping someone else at the moment? Don't let me interrupt.",
                wrong = "Hey, human, I didn't ask for that.",
                thanks = "Thanks, human. You can have this other book that I don't want.",
                after = "Thanks for finding my book. I'm learning such a lot here.",
            )

        val VILLIA_TEXT =
            CustomerText(
                opening =
                    "Traveller, will you assist me? I seek a certain book, but the Librarian seems unwilling " +
                        "to find it for me. The Arceuus people will be grateful for any help you provide to the " +
                        "customers here.",
                ask = { "You are very kind. Please find: $it" },
                who = listOf("Just a historian. Will you find the book that I seek?"),
                remind = { "Do you have the book I require, traveller? $it" },
                remindAfter =
                    "I am sure the people of Arceuus will be very grateful for any help you provide to the " +
                        "customers here. They will most certainly be aware of the Librarian's deficiencies.",
                busy =
                    "I believe you are currently assisting another customer of this Library. I shall not " +
                        "trouble you with my needs at this time.",
                wrong = "Thank you, traveller, but I did not ask for that.",
                thanks = "Thank you very much. In return, please accept a token of my thanks.",
                after = "Thank you for finding my book. It is most interesting.",
            )

        val SAM_TEXT =
            CustomerText(
                opening =
                    "Can you help me find a book I want? That snotty Arceuus Librarian won't even say hello, " +
                        "never mind actually helping me.",
                ask = { "I think I'd like to read: $it" },
                who =
                    listOf(
                        "I'm about to join the crew of a cargo ship, trading goods with the eastern lands. I " +
                            "hear our voyages can last for weeks, especially if the winds are slack.",
                        "I don't want to run out of stuff to talk about with the other sailors, so I'm doing " +
                            "plenty of background reading before we sail. Will you find my book, please?",
                    ),
                remind = { "Have you found my book yet? $it" },
                remindAfter =
                    "It's just typical of the Arceuus snobs that their Librarian's too good to help customers " +
                        "like me. They ought to be grateful to you for doing her job for her.",
                busy = "I'll grab you later when you're not busy helping someone else.",
                // The transcript's own line (Wiki: copied from Gracklebone's in the game).
                wrong = "Hey, human, I didn't ask for that.",
                thanks =
                    "Thanks, I'll get on with reading it. Meanwhile, you can have this other book of mine - I " +
                        "won't be wanting to read it again.",
                after = "Thanks for finding the book. I'll have to think up what I need next.",
            )
    }
}

internal object LibraryNpcs : NpcReferences() {
    val villia = find("arceuus_library_customer_2")
    val gracklebone = find("arceuus_library_customer_3")
    val sam = find("arceuus_library_customer_4")
}

internal object LibraryVarBits : VarBitReferences() {
    val fetchbook = find("zeah_library_fetchbook")
    val bookhunter = find("zeah_library_bookhunter")
}
