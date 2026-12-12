package org.rsmod.content.quests.arceuuslibrary

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.random.CoreRandom
import org.rsmod.api.random.GameRandom
import org.rsmod.api.random.shuffledBySeed
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.ArceuusShelves
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Arceuus Library's customers (Wiki "Arceuus Library"; Transcript:Villia, Transcript:Professor
 * Gracklebone, Transcript:Sam, Transcript:Biblia). A customer asks for one of the library's 16
 * texts; it sits on one bookcase, Biblia names its floor and section, and handing it in gives a
 * Book of Arcane Knowledge (Read: 15 x Magic or 5 x Runecraft level in xp). Handing one in is the
 * Kourend & Kebos Easy task "Hand in a book at the Arceuus Library."
 *
 * State: `zeah_library_bookhunter` (which customer, 1-3) and `zeah_library_fetchbook` (the book,
 * 1-16), the cache's own varbits. Simplified (Authored, not Wiki):
 * - each text sits on one bookcase per world period of [PERIOD_MINUTES] (Wiki: the books move
 *   every 80-100 minutes); the "shifting of books" broadcast isn't sent;
 * - texts are only found while helping a customer (any text then, as in OSRS), so quests that
 *   search the same shelves (Bear Your Soul, The Depths of Despair) keep their own finds;
 * - the find message and the arcane book's xp choice are authored.
 */
class ArceuusLibrary
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val locTypes: LocTypeList,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
    private val clock: MapClock,
    @CoreRandom private val coreRandom: GameRandom,
) : PluginScript() {
    private val logger = InlineLogger()

    /** The last customer each player handed a book to (their "after" line; session only). */
    private val lastServed = java.util.WeakHashMap<Player, Int>()

    override fun ScriptContext.startup() {
        ArceuusLibraryLayout.load(locTypes)
        // A boot offset so live play doesn't repeat one layout after every restart; tests bind a fixed
        // CoreRandom (0), so a test run always gets the same layout.
        ArceuusLibraryLayout.attach(periodOffset = coreRandom.of(1_000_000).toLong()) { clock.cycle }
        with(QuestTalk) {
            for (customer in Customer.entries) {
                default(npcTypes, customer.npc) { talk(it, customer) }
            }
            default(npcTypes, LibraryNpcs.biblia) { biblia(it) }
        }
        for (customer in Customer.entries) {
            onOpNpcU(customer.npc) { useOn(it.npc, customer, it.objType.id) }
        }
        ArceuusShelves.register(PRIORITY) { search(it) }
        if (!onOpHeldLabel(objTypes, LibraryObjs.arcane_book, "Read") { readArcaneBook() }) {
            logger.warn { "Arceuus Library: no Read op on the Book of Arcane Knowledge" }
        }
    }

    /* Customers */

    private suspend fun ProtectedAccess.talk(npc: Npc, customer: Customer) {
        val helping = vars[LibraryVarBits.bookhunter]
        val book = vars[LibraryVarBits.fetchbook] - 1
        when {
            helping == customer.id && book in Books.all.indices && carries(Books.all[book]) ->
                handIn(npc, customer, book)
            helping == customer.id && book in Books.all.indices ->
                startDialogue(npc) {
                    chatNpc(quiz, "${customer.askAgain} '${blue(Books.title(book))}'")
                    chatPlayer(sad, "Not yet, sorry.")
                    chatNpc(neutral, customer.notYet)
                }
            helping != 0 -> startDialogue(npc) { chatNpc(neutral, customer.busy) }
            lastServed[player] == customer.id -> {
                lastServed.remove(player)
                startDialogue(npc) { chatNpc(happy, customer.after) }
            }
            else -> offer(npc, customer)
        }
    }

    private suspend fun ProtectedAccess.offer(npc: Npc, customer: Customer) {
        startDialogue(npc) {
            chatNpc(quiz, customer.greeting)
            var pick = choice3("Sure, what book do you want?", 1, "Who are you?", 2, "No, sorry.", 0)
            if (pick == 2) {
                chatPlayer(quiz, "Who are you?")
                for (page in customer.whoAmI) chatNpc(neutral, page)
                pick = choice3("Sure, what book do you want?", 1, "Who are you?", 2, "No, sorry.", 0)
                if (pick == 2) pick = 0
            }
            if (pick != 1) {
                chatPlayer(neutral, "No, sorry.")
                return@startDialogue
            }
            chatPlayer(quiz, "Sure, what book do you want?")
            val book = access.random.of(Books.all.size)
            access.vars[LibraryVarBits.bookhunter] = customer.id
            access.vars[LibraryVarBits.fetchbook] = book + 1
            chatNpc(neutral, "${customer.request} '${blue(Books.title(book))}'")
            chatPlayer(happy, "I'll see what I can do.")
        }
    }

    private suspend fun ProtectedAccess.useOn(npc: Npc, customer: Customer, obj: Int) {
        val helping = vars[LibraryVarBits.bookhunter]
        val book = vars[LibraryVarBits.fetchbook] - 1
        if (helping == customer.id && book in Books.all.indices && Books.all[book].id == obj) {
            handIn(npc, customer, book)
            return
        }
        startDialogue(npc) { chatNpc(neutral, customer.wrongBook) }
    }

    private suspend fun ProtectedAccess.handIn(npc: Npc, customer: Customer, book: Int) {
        invDel(inv, Books.all[book], 1)
        vars[LibraryVarBits.bookhunter] = 0
        vars[LibraryVarBits.fetchbook] = 0
        lastServed[player] = customer.id
        invAdd(inv, LibraryObjs.arcane_book)
        diaries.complete(player, DiaryTask.KourendLibraryBook)
        startDialogue(npc) { chatNpc(happy, customer.thanks) }
    }

    /* Bookcases */

    /** After ArceuusLibraryShelves' search delay: the requested-period text on this shelf, if any. */
    private fun ProtectedAccess.search(shelf: BoundLocInfo): Boolean {
        if (vars[LibraryVarBits.bookhunter] == 0) return false
        val book = ArceuusLibraryLayout.bookAt(shelf.coords) ?: return false
        val obj = Books.all[book]
        if (carries(obj)) return false
        if (inv.isFull()) {
            mes("You find a book called '${Books.title(book)}', but you have no room for it.") // Authored (not Wiki).
            return true
        }
        invAdd(inv, obj)
        mes("You find a book called '${Books.title(book)}'.") // Authored (not Wiki).
        return true
    }

    private fun ProtectedAccess.carries(obj: ObjType): Boolean = invTotal(inv, obj) > 0

    /* Biblia (Transcript:Biblia) */

    private suspend fun ProtectedAccess.biblia(npc: Npc) {
        val helping = vars[LibraryVarBits.bookhunter] != 0
        val book = vars[LibraryVarBits.fetchbook] - 1
        startDialogue(npc) {
            chatNpc(neutral, "I have much tidying to do, so please be brief.")
            val pick =
                if (helping && book in Books.all.indices) {
                    choice3("I'm looking for a book...", 1, "What do you do here?", 2, "I'll be off.", 0)
                } else {
                    choice2("What do you do here?", 2, "I'll be off.", 0)
                }
            when (pick) {
                1 -> {
                    chatPlayer(quiz, "I'm looking for a book: ${blue(Books.title(book))}")
                    chatNpc(neutral, ArceuusLibraryLayout.hint(book))
                    chatPlayer(happy, "Thank you.")
                }
                2 -> {
                    chatPlayer(quiz, "What do you do here?")
                    chatNpc(
                        neutral,
                        "I assist the Chief Librarian, Logosia, in the running of the Library. There is " +
                            "always much tidying to be done.",
                    )
                    chatNpc(
                        neutral,
                        "Logosia is a truly great scholar, but her temperament may not be entirely suited " +
                            "to the duties of a librarian.",
                    )
                    chatPlayer(neutral, "Okay, thanks.")
                }
                else -> chatPlayer(neutral, "I'll be off.")
            }
        }
    }

    /* Book of Arcane Knowledge (Wiki: 15 x Magic level or 5 x Runecraft level, consumed) */

    private suspend fun ProtectedAccess.readArcaneBook() {
        startDialogue {
            val magic = choice2("Magic", true, "Runecraft", false) // Authored (not Wiki).
            val stat = if (magic) stats.magic else stats.runecrafting
            val xp = player.statBase(stat) * (if (magic) MAGIC_PER_LEVEL else RUNECRAFT_PER_LEVEL)
            if (access.invTotal(access.inv, LibraryObjs.arcane_book) == 0) return@startDialogue
            access.invDel(access.inv, LibraryObjs.arcane_book, 1)
            access.statAdvance(stat, xp.toDouble() * xpMods.get(player, stat))
            access.mes("You read the book and gain some knowledge.") // Authored (not Wiki).
        }
    }

    private fun blue(text: String): String = "<col=0000ff>$text</col>"

    /** The three customers (Horphis's dark manuscripts were removed with Kourend Favour, Wiki). */
    private enum class Customer(
        val id: Int,
        val npc: NpcType,
        val greeting: String,
        val whoAmI: List<String>,
        val request: String,
        val askAgain: String,
        val notYet: String,
        val busy: String,
        val wrongBook: String,
        val thanks: String,
        val after: String,
    ) {
        Villia(
            1,
            LibraryNpcs.villia,
            "Traveller, will you assist me? I seek a certain book, but the Librarian seems unwilling to " +
                "find it for me. The Arceuus people will be grateful for any help you provide to the " +
                "customers here.",
            listOf("Just a historian. Will you find the book that I seek?"),
            "You are very kind. Please find:",
            "Do you have the book I require, traveller?",
            "I am sure the people of Arceuus will be very grateful for any help you provide to the " +
                "customers here. They will most certainly be aware of the Librarian's deficiencies.",
            "I believe you are currently assisting another customer of this Library. I shall not trouble " +
                "you with my needs at this time.",
            "Thank you, traveller, but I did not ask for that.",
            "Thank you very much. In return, please accept a token of my thanks.",
            "Thank you for finding my book. It is most interesting.",
        ),
        Gracklebone(
            2,
            LibraryNpcs.gracklebone,
            "Hey, human, can you do me a favour? That Librarian won't help me find a book.",
            listOf(
                "I'm from the Stronghold. Mostly I teach magic, and stuff like that. Anyway, I heard " +
                    "they'd got magic here unlike anything I'd ever seen, so I came to learn what I could.",
                "It'd really help with my learning if you'd find my book for me. Will you?",
            ),
            "I'm looking for:",
            "Have you found my book, human?",
            "If you do, I bet the Arceuus citizens will be grateful for you helping their customers. " +
                "They must know their Librarian's useless.",
            "Aren't you helping someone else at the moment? Don't let me interrupt.",
            "Hey, human, I didn't ask for that.",
            "Thanks, human. You can have this other book that I don't want.",
            "Thanks for finding my book. I'm learning such a lot here.",
        ),
        Sam(
            3,
            LibraryNpcs.sam,
            "Can you help me find a book I want? That snotty Arceuus Librarian won't even say hello, " +
                "never mind actually helping me.",
            listOf(
                "I'm about to join the crew of a cargo ship, trading goods with the eastern lands. I hear " +
                    "our voyages can last for weeks, especially if the winds are slack.",
                "I don't want to run out of stuff to talk about with the other sailors, so I'm doing " +
                    "plenty of background reading before we sail. Will you find my book, please?",
            ),
            "I think I'd like to read:",
            "Have you found my book yet?",
            "It's just typical of the Arceuus snobs that their Librarian's too good to help customers " +
                "like me. They ought to be grateful to you for doing her job for her.",
            "I'll grab you later when you're not busy helping someone else.",
            "Hey, human, I didn't ask for that.",
            "Thanks, I'll get on with reading it. Meanwhile, you can have this other book of mine - I " +
                "won't be wanting to read it again.",
            "Thanks for finding the book. I'll have to think up what I need next.",
        ),
    }

    private companion object {
        /** Below the quests' own targeted shelves, above Bear Your Soul's random fallback. */
        const val PRIORITY = 5
        const val MAGIC_PER_LEVEL = 15
        const val RUNECRAFT_PER_LEVEL = 5
    }
}

/**
 * Which bookcase holds each text this world period (bookcases.tsv, the cache's library shelves
 * with a Search op). Public for tests: [pin] puts a text on a known shelf.
 */
public object ArceuusLibraryLayout {
    /** Wiki: the books move every 80-100 minutes. */
    public const val PERIOD_MINUTES: Long = 90
    private const val TICKS_PER_MINUTE: Long = 100

    private class Shelf(val coords: CoordGrid)

    private var shelves: List<Shelf> = emptyList()
    private var period = Long.MIN_VALUE
    private var placed: Map<CoordGrid, Int> = emptyMap()
    private var where: Array<CoordGrid?> = arrayOfNulls(Books.COUNT)
    private val pinned = HashMap<Int, CoordGrid>()

    /** The world's game tick ([attach]); 0 until the script starts. */
    @Volatile private var cycle: () -> Int = { 0 }

    /** Added to the period number ([attach]): random per live boot, fixed in tests. */
    @Volatile private var periodOffset = 0L

    /**
     * Binds the period to this world's game clock and drops the last world's layout and pins (a test
     * scope starts a new world: no layout carries over from the test before).
     */
    internal fun attach(periodOffset: Long, cycle: () -> Int) {
        this.cycle = cycle
        this.periodOffset = periodOffset
        period = Long.MIN_VALUE
        placed = emptyMap()
        where = arrayOfNulls(Books.COUNT)
        pinned.clear()
    }

    internal fun load(locTypes: LocTypeList) {
        if (shelves.isNotEmpty()) return
        val searchable =
            locTypes.values
                .filter { type -> type.op.any { it.equals("Search", ignoreCase = true) } }
                .mapNotNull { it.internalName }
                .toSet()
        val stream = ArceuusLibraryLayout::class.java.getResourceAsStream("bookcases.tsv") ?: return
        shelves =
            stream.bufferedReader().readLines()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { it.split('\t') }
                .filter { it[0] in searchable }
                .map { Shelf(CoordGrid(it[1].toInt(), it[2].toInt(), it[3].toInt())) }
    }

    /** The customer [player] is helping (1 Villia, 2 Gracklebone, 3 Sam; 0 none). */
    public fun customerOf(player: Player): Int = player.vars[LibraryVarBits.bookhunter]

    /** The text [player] was asked for (0-15), or -1. */
    public fun requestedBook(player: Player): Int = player.vars[LibraryVarBits.fetchbook] - 1

    /** [book]'s obj id. */
    public fun bookObjId(book: Int): Int = Books.all[book].id

    /** Puts [book] on the shelf at [coords] until the next period (tests). */
    public fun pin(book: Int, coords: CoordGrid) {
        pinned[book] = coords
        period = Long.MIN_VALUE
    }

    internal fun bookAt(coords: CoordGrid): Int? {
        refresh()
        return placed[coords]
    }

    /** Biblia's "Try the [floor] floor, [section]." */
    internal fun hint(book: Int): String {
        refresh()
        val at = where[book] ?: return "Try the bottom floor, central area." // Authored (not Wiki).
        val floor = when (at.level) { 0 -> "bottom"; 1 -> "middle"; else -> "top" }
        return "Try the $floor floor, ${section(at)}."
    }

    /** Authored bounds: the central hall, and the four corner bays around it. */
    private fun section(at: CoordGrid): String {
        val west = at.x < CENTRAL_X.first
        val east = at.x > CENTRAL_X.last
        val north = at.z > CENTRAL_Z.last
        val south = at.z < CENTRAL_Z.first
        return when {
            north && west -> "north-western bay"
            north && east -> "north-eastern bay"
            south && west -> "south-western bay"
            south && east -> "south-eastern bay"
            else -> "central area"
        }
    }

    private fun refresh() {
        // Game ticks, not the wall clock: one period is PERIOD_MINUTES of world time (100 ticks a
        // minute), so a test run always starts in period 0 and places the books the same way.
        val now = periodOffset + cycle().toLong() / (PERIOD_MINUTES * TICKS_PER_MINUTE)
        if (now == period && placed.isNotEmpty()) return
        if (period != Long.MIN_VALUE && now != period) pinned.clear()
        period = now
        val taken = pinned.values.toSet()
        val shuffled = shelves.map { it.coords }.filter { it !in taken }.shuffledBySeed(now)
        val map = HashMap<CoordGrid, Int>()
        val at = arrayOfNulls<CoordGrid>(Books.COUNT)
        var next = 0
        for (book in 0 until Books.COUNT) {
            val coords = pinned[book] ?: shuffled.getOrNull(next++) ?: continue
            map[coords] = book
            at[book] = coords
        }
        placed = map
        where = at
    }

    private val CENTRAL_X = 1622..1644
    private val CENTRAL_Z = 3797..3819
}

/** The library's 16 texts (Wiki "Arceuus Library" list; the item names). */
internal object Books : ObjReferences() {
    val all: List<ObjType> =
        listOf(
            find("arceuus_library_byrnespeech"),
            find("arceuus_library_eathramrada"),
            find("arceuus_library_hosidiusletter"),
            find("arceuus_library_ideologydarkness"),
            find("arceuus_library_killingking"),
            find("arceuus_library_censusrada"),
            find("arceuus_library_radajourney"),
            find("arceuus_library_diaryricktor7"),
            find("arceuus_library_soulbearerbook"),
            find("arceuus_library_teleportunlock"),
            find("arceuus_library_transvergencetheory"),
            find("arceuus_library_treacheryroyalty"),
            find("arceuus_library_tristessatragedy"),
            find("arceuus_library_twillaccord"),
            find("hosidiusquest_book"),
            find("arceuus_library_wintertodtparable"),
        )

    const val COUNT = 16

    private val TITLES =
        listOf(
            "Byrne's Coronation Speech", "Eathram & Rada extract", "Hosidius letter", "Ideology of Darkness",
            "Killing of a King", "Rada's Census", "Rada's Journey", "Ricktor's diary (7)", "Soul Journey",
            "Transportation Incantations", "Transvergence Theory", "Treachery of Royalty",
            "Tristessa's Tragedy", "Twill Accord", "Varlamore Envoy", "Wintertodt Parable",
        )

    fun title(book: Int): String = TITLES[book]
}

internal object LibraryObjs : ObjReferences() {
    val arcane_book = find("arceuus_library_reward")
}

internal object LibraryNpcs : NpcReferences() {
    val villia = find("arceuus_library_customer_2")
    val gracklebone = find("arceuus_library_customer_3")
    val sam = find("arceuus_library_customer_4")
    val biblia = find("arceuus_library_assistant")
}

internal object LibraryVarBits : VarBitReferences() {
    /** The book asked for, 1-16 (6 bits on varp prayguild). */
    val fetchbook = find("zeah_library_fetchbook")
    /** The customer being helped, 1-3. */
    val bookhunter = find("zeah_library_bookhunter")
}
