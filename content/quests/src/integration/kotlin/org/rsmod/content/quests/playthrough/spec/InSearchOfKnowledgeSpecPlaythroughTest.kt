package org.rsmod.content.quests.playthrough.spec

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.insearchofknowledge.InSearchOfKnowledge
import org.rsmod.content.quests.insearchofknowledge.InSearchOfKnowledge.Companion.IN_SEARCH_OF_KNOWLEDGE
import org.rsmod.content.quests.playthrough.CloseAt
import org.rsmod.content.quests.playthrough.PlaythroughBuilder
import org.rsmod.content.quests.playthrough.runPlaythrough
import org.rsmod.map.CoordGrid

/**
 * In Search of Knowledge (spec in_search_of_knowledge.toml) from start to end in the Forthos Dungeon and the
 * Arceuus Library:
 * - five pieces of food heal Brother Aimeri, and "Who are you?" starts it (1);
 * - the three musty bookshelves give the tomes, and pages go on their tomes: all four at once, or one, then the
 *   final three;
 * - Logosia takes the three repaired tomes, and her reward lamp completes it.
 * Its parts: anything but food on him; a tome with missing pages isn't taken; a hand-in cut after the tomes are
 * given (and a logout) leaves 2, and the next talk gives the reward once.
 */
@Execution(ExecutionMode.SAME_THREAD)
class InSearchOfKnowledgeSpecPlaythroughTest {
    @Test
    fun GameTestState.`in search of knowledge spec playthrough`() =
        runSpecPlaythrough(SPEC, IN_SEARCH_OF_KNOWLEDGE, InSearchOfKnowledge::class) { spec ->
            healAndStart(spec.npcAt("hosdun_aimeri_healed"))
            expectState(1)
            searchBookshelves()
            expectCarrying("hosdun_sun_tome")
            expectCarrying("hosdun_moon_tome")
            expectCarrying("hosdun_temple_tome")
            // Sun: all four at once. Moon: one, then the final three. Temple: all four.
            give("hosdun_sun_page", 4)
            useOnHeld("hosdun_sun_page", "hosdun_sun_tome", expectDialogue = true)
            expectVarbit("hosdun_sun_pages", 4)
            give("hosdun_moon_page", 1)
            useOnHeld("hosdun_moon_page", "hosdun_moon_tome", expectDialogue = true)
            expectVarbit("hosdun_moon_pages", 1)
            give("hosdun_moon_page", 3)
            useOnHeld("hosdun_moon_page", "hosdun_moon_tome", expectDialogue = true)
            expectVarbit("hosdun_moon_pages", 4)
            give("hosdun_temple_page", 4)
            useOnHeld("hosdun_temple_page", "hosdun_temple_tome", expectDialogue = true)
            expectVarbit("hosdun_temple_pages", 4)
            expectNotCarrying("hosdun_sun_page")
            expectNotCarrying("hosdun_moon_page")
            expectNotCarrying("hosdun_temple_page")
            // The repaired tome to Logosia: she takes the other two as well, and rewards.
            standAt(BY_LOGOSIA, teleport = true)
            useOnNpc("hosdun_sun_tome", "arceuus_library_librarian", at = spec.npcAt("arceuus_library_librarian"))
            expectComplete()
            for (tome in TOMES) expectNotCarrying(tome)
            expectCarrying("hosdun_miniquest_reward")
        }

    @Test
    fun GameTestState.`anything but food on aimeri feeds him nothing`() =
        runSpecPlaythrough(SPEC, IN_SEARCH_OF_KNOWLEDGE, InSearchOfKnowledge::class) { spec ->
            give("bones")
            useOnNpc("bones", "hosdun_aimeri", at = spec.npcAt("hosdun_aimeri_healed"))
            expectCarrying("bones")
            expectVarbit("hosdun_aimeri_status", 0)
            expectState(0)
        }

    @Test
    fun GameTestState.`a tome with missing pages stays with the player`() =
        runSpecPlaythrough(SPEC, IN_SEARCH_OF_KNOWLEDGE, InSearchOfKnowledge::class) { spec ->
            forceState(1)
            give("hosdun_sun_tome")
            setVarbit("hosdun_sun_pages", 3)
            standAt(BY_LOGOSIA, teleport = true)
            npcOp("arceuus_library_librarian", "Talk-to", at = spec.npcAt("arceuus_library_librarian"), expectDialogue = false)
            expectCarrying("hosdun_sun_tome")
            expectVarbit("hosdun_sun_tome_returned", 0)
            expectState(1)
        }

    /**
     * Logosia's hand-in cut once the tomes are given (the box "You hand Logosia the tomes.", page 4), with a logout:
     * the tomes are hers and the state is 2, with no lamp yet; the next talk gives the lamp and completes, once.
     */
    @Test
    fun GameTestState.`a hand-in cut after the tomes are given rewards once on the next talk`() {
        var world: GameTestScope? = null
        fun PlaythroughBuilder.holdsExactly(obj: String, count: Int) =
            server("holds exactly $count x $obj") { p ->
                val type = world!!.objTypes.values.first { it.internalName == obj }
                val held = p.inv.count(type)
                check(held == count) { "holds $held x $obj, not $count" }
            }
        runPlaythrough(
            specPlaythrough(SPEC, IN_SEARCH_OF_KNOWLEDGE, InSearchOfKnowledge::class) { spec ->
                forceState(1)
                for (tome in TOMES) give(tome)
                for (pages in PAGE_VARBITS) setVarbit(pages, 4)
                standAt(BY_LOGOSIA, teleport = true)
                talk("arceuus_library_librarian", at = spec.npcAt("arceuus_library_librarian"), closeAt = CloseAt.AfterPages(AFTER_GIVE))
                relogHere()
                expectState(InSearchOfKnowledge.HANDED)
                for (tome in TOMES) expectNotCarrying(tome)
                expectNotCarrying("hosdun_miniquest_reward")
                talk("arceuus_library_librarian", at = spec.npcAt("arceuus_library_librarian"))
                expectComplete()
                holdsExactly("hosdun_miniquest_reward", 1)
            }
        ) {
            world = this
        }
    }

    private companion object {
        const val SPEC = "in_search_of_knowledge"
        val TOMES = listOf("hosdun_sun_tome", "hosdun_moon_tome", "hosdun_temple_tome")
        val PAGE_VARBITS = listOf("hosdun_sun_pages", "hosdun_moon_pages", "hosdun_temple_pages")
        /** Pages into Logosia's hand-in: the show box, "I have not seen this before.", "these tomes", the hand box. */
        const val AFTER_GIVE = 4
        /** Beside Logosia's desk (1633,3808). */
        val BY_LOGOSIA = CoordGrid(1633, 3806, 0)
        /** Quest Helper's bookshelf tiles. */
        val TEMPLE_SHELF = CoordGrid(1796, 9935, 0)
        val SUN_SHELF = CoordGrid(1805, 9935, 0)
        val MOON_SHELF = CoordGrid(1804, 9943, 0)

        fun PlaythroughBuilder.healAndStart(aimeri: CoordGrid) {
            give("shark", 5)
            repeat(5) { useOnNpc("shark", "hosdun_aimeri", at = aimeri, expectDialogue = false) }
            expectVarbit("hosdun_aimeri_status", 5)
            expectNotCarrying("shark")
            talk("hosdun_aimeri", options = listOf("Who are you?"), at = aimeri)
        }

        fun PlaythroughBuilder.searchBookshelves() {
            locOp("hosdun_temple_bookcase", "Search", near = TEMPLE_SHELF, radius = 1, expectDialogue = true)
            locOp("hosdun_sun_bookcase", "Search", near = SUN_SHELF, radius = 1, expectDialogue = true)
            locOp("hosdun_moon_bookcase", "Search", near = MOON_SHELF, radius = 1, expectDialogue = true)
        }
    }
}
