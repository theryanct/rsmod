package org.rsmod.content.minigames.arceuuslibrary

import org.rsmod.api.random.GameRandom
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid

/**
 * One of the 16 Arceuus Library customer books. [number] is its `zeah_library_fetchbook` value
 * (1-16, RuneLite's Book order = cache obj id order; the cache gives the varbit no value list, so
 * the numbering is ours). [title] is the book's full name: the customers' request line and the
 * shelf box show it (Transcript:Professor Gracklebone, Transcript:The Depths of Despair), and it is
 * the text RuneLite's Kourend Library plugin reads back.
 */
public class LibraryBook internal constructor(public val number: Int, public val obj: ObjType, public val title: String)

/**
 * Where the Arceuus Library's books are (Wiki "Arceuus Library": the locations vary between worlds
 * and reset after 80-100 minutes with the shifting-books message). The real mechanism, as
 * RuneLite's Kourend Library plugin solves it (kourendlibrary/Library.java): the game picks one of
 * 5 book sequences and a start slot, then puts the sequence's books in every 22nd of the 353 slots
 * ([bookcases.tsv][SLOTS]) from there. World state, like OSRS: every player sees the same layout;
 * it is not progress and is rerolled on a server start.
 */
public object ArceuusLibraryLayout {
    public const val SLOT_COUNT: Int = 353

    /** RuneLite: `step = byIndex.size() / Book.values().length` = 353 / 16. */
    public const val STEP: Int = SLOT_COUNT / 16

    /** Wiki: the books shift every 80-100 minutes (game ticks). */
    private val SHUFFLE_TICKS = 8000..10000

    public val books: List<LibraryBook> =
        listOf(
            LibraryObjs.census to "Census of King Rada III, by Matthias Vorseth.",
            LibraryObjs.ricktor to "Diary of Steklan Ricktor, volume 7.",
            LibraryObjs.eathram to "An extract from Eathram & Rada, by Anonymous.",
            LibraryObjs.killing to "Killing of a King, by Griselle.",
            LibraryObjs.hosidius_letter to "A letter from Lord Hosidius to the Council of Elders.",
            LibraryObjs.wintertodt to "The Parable of the Wintertodt, by Anonymous.",
            LibraryObjs.twill to "The Royal Accord of Twill.",
            LibraryObjs.byrne to "Speech of King Byrne I, on the occasion of his coronation.",
            LibraryObjs.ideology to "The Ideology of Darkness, by Philophaire.",
            LibraryObjs.rada_journey to "The Journey of Rada, by Griselle.",
            LibraryObjs.transvergence to "The Theory of Transvergence, by Amon Ducot.",
            LibraryObjs.tristessa to "The Tragedy of Tristessa.",
            LibraryObjs.treachery to "The Treachery of Royalty, by Professor Answith.",
            LibraryObjs.transportation to "Transportation Incantations, by Amon Ducot.",
            LibraryObjs.soul_journey to "The Journey of Souls, by Aretha.",
            LibraryObjs.envoy to "The Envoy to Varlamore, by Deryk Paulson.",
        ).mapIndexed { i, (obj, title) -> LibraryBook(i + 1, obj, title) }

    public val ENVOY: LibraryBook = books.last()

    /** RuneLite Library.populateSequences(), by book number. */
    private val SEQUENCES: List<List<Int>> =
        listOf(
            listOf(4, 9, 10, 11, 12, 1, 13, 5, 2, 3, 16, 6, 7, 8, 15, 14),
            listOf(4, 9, 10, 11, 12, 1, 13, 5, 16, 2, 3, 15, 6, 7, 8, 14),
            listOf(2, 16, 3, 9, 1, 4, 13, 5, 8, 15, 6, 7, 10, 11, 12, 14),
            listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16),
            listOf(1, 11, 13, 10, 4, 16, 8, 5, 12, 2, 9, 6, 7, 15, 3, 14),
        )

    /** Slot -> its bookcase tile, and tile -> its slots (5 tiles hold two). */
    public val SLOTS: List<CoordGrid> = loadSlots()
    private val slotsAt: Map<CoordGrid, List<Int>> =
        SLOTS.withIndex().groupBy({ it.value }, { it.index })

    @Volatile private var sequence = -1
    @Volatile private var start = 0
    @Volatile private var ticksLeft = 0
    @Volatile private var forced = false

    /** The book a customer asks for next (test-only, like QuestTalk.forced); used once. */
    @Volatile public var forcedRequest: LibraryBook? = null

    /** Test-only: a fixed layout that never shifts (until the JVM exits). */
    public fun force(sequence: Int, start: Int) {
        require(sequence in SEQUENCES.indices && start in 0 until SLOT_COUNT)
        this.sequence = sequence
        this.start = start
        forced = true
    }

    /** Test-only: back to an unrolled, shifting layout and no forced request. */
    @Synchronized
    public fun reset() {
        forced = false
        sequence = -1
        forcedRequest = null
    }

    /** Counts down one game tick; `true` when the books just shifted (not on the first layout). */
    @Synchronized
    internal fun tick(random: GameRandom): Boolean {
        if (forced) return false
        if (sequence >= 0 && --ticksLeft > 0) return false
        val first = sequence < 0
        sequence = random.of(SEQUENCES.size)
        start = random.of(SLOT_COUNT)
        ticksLeft = random.of(SHUFFLE_TICKS)
        return !first
    }

    @Synchronized
    internal fun ensure(random: GameRandom) {
        if (sequence < 0) tick(random)
    }

    /** The book in [slot] now, or null (most slots are empty). */
    public fun bookIn(slot: Int): LibraryBook? {
        val seq = sequence
        if (seq < 0) return null
        val i = Math.floorMod(slot - start, SLOT_COUNT)
        if (i % STEP != 0) return null
        val number = SEQUENCES[seq].getOrNull(i / STEP) ?: return null
        return books[number - 1]
    }

    /** The book on the bookcase at [coords] now, or null. */
    public fun bookAt(coords: CoordGrid): LibraryBook? =
        slotsAt[coords].orEmpty().firstNotNullOfOrNull { bookIn(it) }

    /** Where [book] is now (null before the first layout). */
    public fun whereIs(book: LibraryBook): CoordGrid? {
        val seq = sequence
        if (seq < 0) return null
        val i = SEQUENCES[seq].indexOf(book.number)
        return SLOTS[Math.floorMod(start + i * STEP, SLOT_COUNT)]
    }

    public fun book(number: Int): LibraryBook? = books.getOrNull(number - 1)

    public fun book(obj: ObjType): LibraryBook? = books.firstOrNull { it.obj.id == obj.id }

    private fun loadSlots(): List<CoordGrid> {
        val stream =
            checkNotNull(ArceuusLibraryLayout::class.java.getResourceAsStream("bookcases.tsv")) {
                "arceuus-library: bookcases.tsv missing"
            }
        val rows =
            stream.bufferedReader().useLines { lines ->
                lines
                    .filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("slot") }
                    .map { it.split('\t').map(String::trim) }
                    .toList()
            }
        val out = rows.map { CoordGrid(it[1].toInt(), it[2].toInt(), it[3].toInt()) }
        check(rows.withIndex().all { (i, r) -> r[0].toInt() == i }) { "bookcases.tsv: slots out of order" }
        check(out.size == SLOT_COUNT) { "bookcases.tsv: ${out.size} slots, expected $SLOT_COUNT" }
        return out
    }
}

internal object LibraryObjs : ObjReferences() {
    val census = find("arceuus_library_censusrada")
    val ricktor = find("arceuus_library_diaryricktor7")
    val eathram = find("arceuus_library_eathramrada")
    val killing = find("arceuus_library_killingking")
    val hosidius_letter = find("arceuus_library_hosidiusletter")
    val wintertodt = find("arceuus_library_wintertodtparable")
    val twill = find("arceuus_library_twillaccord")
    val byrne = find("arceuus_library_byrnespeech")
    val ideology = find("arceuus_library_ideologydarkness")
    val rada_journey = find("arceuus_library_radajourney")
    val transvergence = find("arceuus_library_transvergencetheory")
    val tristessa = find("arceuus_library_tristessatragedy")
    val treachery = find("arceuus_library_treacheryroyalty")
    val transportation = find("arceuus_library_teleportunlock")
    val soul_journey = find("arceuus_library_soulbearerbook")
    val envoy = find("hosidiusquest_book")
    /** Wiki "Book of Arcane Knowledge" (13513). */
    val arcane_knowledge = find("arceuus_library_reward")
}
