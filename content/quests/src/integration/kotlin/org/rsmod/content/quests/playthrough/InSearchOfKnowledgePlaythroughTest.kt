package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.insearchofknowledge.InSearchOfKnowledge
import org.rsmod.content.quests.insearchofknowledge.InSearchOfKnowledge.Companion.IN_SEARCH_OF_KNOWLEDGE
import org.rsmod.content.quests.playthrough.spec.runSpecPlaythrough
import org.rsmod.content.quests.playthrough.spec.specPlaythrough
import org.rsmod.map.CoordGrid

/**
 * In Search of Knowledge (spec in_search_of_knowledge.toml) from start to end in the Forthos Dungeon and the
 * Arceuus Library:
 * - five pieces of food heal Brother Aimeri, and "Who are you?" starts it (1);
 * - the three musty bookshelves give the tomes, and pages go on their tomes: all four at once, or one, then the
 *   final three;
 * - Logosia takes the three repaired tomes, and her reward lamp completes it.
 * Its parts: his talk and anything but food on him; a tome with missing pages isn't taken; a hand-in closed
 * part-way (and a logout) takes nothing; all three handed with no reward yet (2) pays on the next talk, once.
 */
@Execution(ExecutionMode.SAME_THREAD)
class InSearchOfKnowledgePlaythroughTest {
    @Test
    fun GameTestState.`in search of knowledge playthrough`() =
        runSpecPlaythrough(SPEC, IN_SEARCH_OF_KNOWLEDGE, InSearchOfKnowledge::class) { spec ->
            healAndStart(spec.npcAt("hosdun_aimeri"))
            expectState(1)
            searchBookshelves()
            expectCarrying("hosdun_sun_tome")
            expectCarrying("hosdun_moon_tome")
            expectCarrying("hosdun_temple_tome")
            // Pages from real Undead Druid kills (their drop table, no give). Sun: all four at once. Moon: one, then
            // the final three. Temple: all four.
            repeat(4) { killForDrop("hosdun_druid", "hosdun_sun_page", at = DRUIDS) }
            useOnHeld("hosdun_sun_page", "hosdun_sun_tome", expectDialogue = true)
            expectVarbit("hosdun_sun_pages", 4)
            killForDrop("hosdun_druid", "hosdun_moon_page", at = DRUIDS)
            useOnHeld("hosdun_moon_page", "hosdun_moon_tome", expectDialogue = true)
            expectVarbit("hosdun_moon_pages", 1)
            repeat(3) { killForDrop("hosdun_druid", "hosdun_moon_page", at = DRUIDS) }
            useOnHeld("hosdun_moon_page", "hosdun_moon_tome", expectDialogue = true)
            expectVarbit("hosdun_moon_pages", 4)
            repeat(4) { killForDrop("hosdun_druid", "hosdun_temple_page", at = DRUIDS) }
            useOnHeld("hosdun_temple_page", "hosdun_temple_tome", expectDialogue = true)
            expectVarbit("hosdun_temple_pages", 4)
            // No not-carrying checks on the pages: the druids drop all three kinds (1/20 each), so a real-drop run can
            // pick up a spare one while farming another, and a full tome takes no more (rsmod-backlog#1693). The varbit
            // counts above are the proof.
            // The repaired tome to Logosia: walked (strict plans the real route out of the dungeon to the
            // Arceuus Library); she takes the other two as well, and rewards.
            standAt(BY_LOGOSIA)
            useOnNpc("hosdun_sun_tome", "arceuus_library_librarian", at = spec.npcAt("arceuus_library_librarian"))
            expectComplete()
            for (tome in TOMES) expectNotCarrying(tome)
            expectCarrying("hosdun_miniquest_reward")
        }

    @Test
    fun GameTestState.`anything but food on aimeri feeds him nothing`() =
        runSpecPlaythrough(SPEC, IN_SEARCH_OF_KNOWLEDGE, InSearchOfKnowledge::class) { spec ->
            // The injured Aimeri's talk (Kotlin): he asks for food and nothing changes.
            talk("hosdun_aimeri", at = spec.npcAt("hosdun_aimeri"))
            expectVarbit("hosdun_aimeri_status", 0)
            give("bones")
            useOnNpc("bones", "hosdun_aimeri", at = spec.npcAt("hosdun_aimeri"))
            expectCarrying("bones")
            expectVarbit("hosdun_aimeri_status", 0)
            expectState(0)
        }

    @Test
    fun GameTestState.`a tome with missing pages stays with the player`() =
        runSpecPlaythrough(SPEC, IN_SEARCH_OF_KNOWLEDGE, InSearchOfKnowledge::class) { spec ->
            // To Logosia first, where these parts play: before it the runner's start tile is by Aimeri, still injured (unfed) at value 0.
            standAt(BY_LOGOSIA, teleport = true)
            // Started means healed: a real player at 1+ has Aimeri at status 5 (the healed form Quest Helper names).
            setVarbit("hosdun_aimeri_status", 5)
            forceState(1)
            give("hosdun_sun_tome")
            setVarbit("hosdun_sun_pages", 3)
            npcOp("arceuus_library_librarian", "Talk-to", at = spec.npcAt("arceuus_library_librarian"), expectDialogue = false)
            expectCarrying("hosdun_sun_tome")
            expectVarbit("hosdun_sun_tome_returned", 0)
            expectState(1)
        }

    /**
     * Logosia's hand-in closed part-way (after the box "You hand Logosia the tomes.", page 4), with a logout: the
     * hand-over runs after her chat, so nothing is taken and the state stays 1; handing a tome again completes it
     * with one lamp.
     */
    @Test
    fun GameTestState.`a hand-in closed part-way takes nothing and the next one rewards once`() {
        var world: GameTestScope? = null
        runPlaythrough(
            specPlaythrough(SPEC, IN_SEARCH_OF_KNOWLEDGE, InSearchOfKnowledge::class) { spec ->
                // To Logosia first, where these parts play: before it the runner's start tile is by Aimeri, still injured (unfed) at value 0.
                standAt(BY_LOGOSIA, teleport = true)
                // Started means healed: a real player at 1+ has Aimeri at status 5 (the healed form Quest Helper names).
                setVarbit("hosdun_aimeri_status", 5)
                forceState(InSearchOfKnowledge.STARTED)
                for (tome in TOMES) give(tome)
                for (pages in PAGE_VARBITS) setVarbit(pages, 4)
                talk("arceuus_library_librarian", at = spec.npcAt("arceuus_library_librarian"), closeAt = CloseAt.AfterPages(AFTER_GIVE))
                relogHere()
                expectState(InSearchOfKnowledge.STARTED)
                for (tome in TOMES) expectCarrying(tome)
                for (returned in RETURNED_VARBITS) expectVarbit(returned, 0)
                expectNotCarrying("hosdun_miniquest_reward")
                useOnNpc("hosdun_moon_tome", "arceuus_library_librarian", at = spec.npcAt("arceuus_library_librarian"))
                expectComplete()
                for (tome in TOMES) expectNotCarrying(tome)
                holdsExactly({ world!! }, "hosdun_miniquest_reward", 1)
            }
        ) {
            world = this
        }
    }

    /** Every tome with Logosia but no reward yet (2, as after a hand-over the reward never followed): one talk pays, once. */
    @Test
    fun GameTestState.`all tomes handed and no reward yet pays on the next talk`() {
        var world: GameTestScope? = null
        runPlaythrough(
            specPlaythrough(SPEC, IN_SEARCH_OF_KNOWLEDGE, InSearchOfKnowledge::class) { spec ->
                // To Logosia first, where these parts play: before it the runner's start tile is by Aimeri, still injured (unfed) at value 0.
                standAt(BY_LOGOSIA, teleport = true)
                // Started means healed: a real player at 1+ has Aimeri at status 5 (the healed form Quest Helper names).
                setVarbit("hosdun_aimeri_status", 5)
                forceState(InSearchOfKnowledge.HANDED)
                for (pages in PAGE_VARBITS) setVarbit(pages, 4)
                for (returned in RETURNED_VARBITS) setVarbit(returned, 1)
                talk("arceuus_library_librarian", at = spec.npcAt("arceuus_library_librarian"))
                expectComplete()
                holdsExactly({ world!! }, "hosdun_miniquest_reward", 1)
            }
        ) {
            world = this
        }
    }

    private companion object {
        const val SPEC = "in_search_of_knowledge"
        val TOMES = listOf("hosdun_sun_tome", "hosdun_moon_tome", "hosdun_temple_tome")
        val PAGE_VARBITS = listOf("hosdun_sun_pages", "hosdun_moon_pages", "hosdun_temple_pages")
        val RETURNED_VARBITS = listOf("hosdun_sun_tome_returned", "hosdun_moon_tome_returned", "hosdun_temple_tome_returned")

        fun PlaythroughBuilder.holdsExactly(world: () -> GameTestScope, obj: String, count: Int) =
            server("holds exactly $count x $obj") { p ->
                val id = world().objTypes.values.first { it.internalName == obj }.id
                val held = p.inv.objs.sumOf { if (it != null && it.id == id) it.count else 0 }
                check(held == count) { "holds $held x $obj, not $count" }
            }
        /** Pages into Logosia's hand-in: the show box, "I have not seen this before.", "these tomes", the hand box. */
        const val AFTER_GIVE = 4
        /**
         * Beside Logosia's desk (1633,3808): the tile strict's walk from the Forthos Dungeon reaches (strict
         * 51144194438; 1633,3806 is not reachable on foot).
         */
        val BY_LOGOSIA = CoordGrid(1634, 3807, 0)
        /** The Undead Druids' spawn beside the bookshelves (npcs_members.toml 0_28_155_10_17). */
        val DRUIDS = CoordGrid(1802, 9937, 0)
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
