package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.minigames.arceuuslibrary.ArceuusLibraryLayout
import org.rsmod.content.minigames.arceuuslibrary.ArceuusLibraryScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.framework.ArceuusLibraryShelves
import org.rsmod.map.CoordGrid

/**
 * The Arceuus Library book hunt (ArceuusLibraryScript): Professor Gracklebone asks for a book
 * (Transcript:Professor Gracklebone), the book is searched from its bookcase in the real layout
 * (RuneLite's sequence 0 from slot 0, forced so the shelf is known: Killing of a King in slot 0 at
 * 1626,3795), and handed in by Talk-to or Use-on for a Book of Arcane Knowledge and the Kourend &
 * Kebos Easy task "Hand in a book at the Arceuus Library." (Quest Helper KourendEasy bit 3 only).
 * The request lives in the real cache varbits (Perm varp 190), so it survives a relog.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ArceuusLibraryTest {
    /** The layout is world state in an object: don't leave this test's fixed one to the next. */
    @AfterEach
    fun resetLayout() {
        ArceuusLibraryLayout.reset()
    }

    private fun GameTestState.library(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, ArceuusLibraryScript::class,
                ArceuusLibraryShelves::class, DiaryTabScript::class, block = block,
            )
        )

    /** A fixed layout and Gracklebone's next request: Killing of a King (book 4). */
    private fun PlaythroughBuilder.askGracklebone() {
        server("fixed layout, next request Killing of a King") {
            ArceuusLibraryLayout.force(sequence = 0, start = 0)
            ArceuusLibraryLayout.forcedRequest = ArceuusLibraryLayout.book(KILLING_NUMBER)
            assertEquals(KILLING_SHELF, ArceuusLibraryLayout.whereIs(ArceuusLibraryLayout.book(KILLING_NUMBER)!!))
        }
        standAt(LIBRARY, teleport = true)
        talk(GRACKLEBONE, options = listOf("Sure, what book do you want?"))
        expectHeard("I'm looking for: ")
        expectHeard("Killing of a King, by Griselle.")
        expectVarbit("zeah_library_fetchbook", KILLING_NUMBER)
        expectVarbit("zeah_library_bookhunter", GRACKLEBONE_ID)
    }

    private fun PlaythroughBuilder.searchKillingShelf() {
        locOp(KILLING_CASE, "Search", near = KILLING_SHELF, radius = 1)
        expectCarrying(KILLING)
    }

    private fun PlaythroughBuilder.expectRewarded() {
        expectNotCarrying(KILLING)
        expectCarrying(ARCANE_BOOK)
        expectVarbit("zeah_library_fetchbook", 0)
        expectVarbit("zeah_library_bookhunter", GRACKLEBONE_ID)
        server("Kourend task varps == QH bit 3 only") { p ->
            assertEquals(1L shl 3, AchievementDiaries().taskBits(p, DiaryRegion.Kourend), "bits")
        }
    }

    @Test
    fun GameTestState.`ask, search the shelf, relog, hand in by talk-to, read the reward`() = library {
        askGracklebone()
        relog()
        expectVarbit("zeah_library_fetchbook", KILLING_NUMBER)
        expectVarbit("zeah_library_bookhunter", GRACKLEBONE_ID)
        searchKillingShelf()
        talk(GRACKLEBONE)
        expectHeard("Thanks, human. You can have this other book that I don't want.")
        expectRewarded()
        // Talking again (Transcript: "Talking to them after giving them the book").
        talk(GRACKLEBONE)
        expectHeard("Thanks for finding my book. I'm learning such a lot here.")
        setLevel("magic", 10)
        heldOp(ARCANE_BOOK, "Read", options = listOf("Magic: 150 XP"), expectDialogue = true)
        expectHeard("You learn some secrets of Magic.")
        expectNotCarrying(ARCANE_BOOK)
    }

    @Test
    fun GameTestState.`hand in by using the book on the customer`() = library {
        askGracklebone()
        searchKillingShelf()
        useOnNpc(KILLING, GRACKLEBONE)
        expectHeard("Thanks, human. You can have this other book that I don't want.")
        expectRewarded()
    }

    @Test
    fun GameTestState.`a wrong book is refused and the request kept`() = library {
        askGracklebone()
        give(CENSUS)
        useOnNpc(CENSUS, GRACKLEBONE)
        expectHeard("Hey, human, I didn't ask for that.")
        expectCarrying(CENSUS)
        expectNotCarrying(ARCANE_BOOK)
        expectVarbit("zeah_library_fetchbook", KILLING_NUMBER)
        // Talk-to without the book: the reminder, no hand-in.
        talk(GRACKLEBONE)
        expectHeard("Have you found my book, human?")
        expectNotCarrying(ARCANE_BOOK)
        // Another customer while helping Gracklebone.
        talk(VILLIA)
        expectHeard("I believe you are currently assisting another customer of this Library.")
        server("no Kourend bit") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Kourend), "bits")
        }
    }

    @Test
    fun GameTestState.`an empty bookcase has nothing`() = library {
        server("fixed layout") { ArceuusLibraryLayout.force(sequence = 0, start = 0) }
        standAt(LIBRARY, teleport = true)
        // Slot 1 (1625,3793) is empty in every layout from start 0.
        locOp(EMPTY_CASE, "Search", near = EMPTY_SHELF, radius = 0)
        idle(4)
        for (book in BOOKS) expectNotCarrying(book)
    }

    private companion object {
        const val GRACKLEBONE = "arceuus_library_customer_3"
        const val VILLIA = "arceuus_library_customer_2"
        const val GRACKLEBONE_ID = 3
        const val KILLING = "arceuus_library_killingking"
        const val KILLING_NUMBER = 4
        const val CENSUS = "arceuus_library_censusrada"
        const val ARCANE_BOOK = "arceuus_library_reward"
        /** Slot 0 (RuneLite Library.java; the cache loc at that tile). */
        const val KILLING_CASE = "archeuus_library_bookcase_g2_end_right_door_07_turquoise"
        val KILLING_SHELF = CoordGrid(1626, 3795, 0)
        const val EMPTY_CASE = "archeuus_library_bookcase_g1_end_right_01"
        val EMPTY_SHELF = CoordGrid(1625, 3793, 0)
        /** The customer books but Soul Journey (Bear Your Soul's own random shelf find may hand it out). */
        val BOOKS =
            listOf(
                "censusrada", "diaryricktor7", "eathramrada", "killingking", "hosidiusletter",
                "wintertodtparable", "twillaccord", "byrnespeech", "ideologydarkness", "radajourney",
                "transvergencetheory", "tristessatragedy", "treacheryroyalty", "teleportunlock",
            ).map { "arceuus_library_$it" } + "hosidiusquest_book"
        /** The ground floor's centre (Bear Your Soul's library tile). */
        val LIBRARY = coords("0_25_59_32_31")
    }
}
