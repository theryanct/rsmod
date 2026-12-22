package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.curseoftheemptylord.CurseOfTheEmptyLord
import org.rsmod.content.quests.curseoftheemptylord.CurseOfTheEmptyLord.Companion.CURSE_OF_THE_EMPTY_LORD
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.playthrough.spec.runSpecPlaythrough
import org.rsmod.content.quests.restlessghost.RestlessGhost.Companion.RESTLESS_GHOST
import org.rsmod.map.CoordGrid

/**
 * Curse of the Empty Lord (spec curse_of_the_empty_lord.toml) from start to end on the Wiki's sequence 1: Valdez at
 * Glarial's Tomb, Rennard at the shipwreck by the Pirates' Hideout, Kharrim at the Chaos Temple, Lennissa in the
 * Entrana church, Dhalak in the Wizards' Tower library and Viggora upstairs in the Rogues' Castle, each "Tell me
 * your story" giving a piece of the ghostly robes; Viggora's completes it. Sequence 1 needs neither Morytania
 * (Priest in Peril) nor the Monastery's Prayer 31.
 * Its parts: no ghostspeak (woo), a ghost at another sequence's place, the start requirements, Valdez's roll, a
 * story closed part-way, and the robes reclaimed from Viggora.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CurseOfTheEmptyLordPlaythroughTest {
    @Test
    fun GameTestState.`curse of the empty lord playthrough`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class) {
            ready(sequence = 1)
            story("secret_ghost1", VALDEZ, state = 1, piece = "secret_ghost_top", backstory = 1)
            story("secret_ghost2", RENNARD_1, state = 2, piece = "secret_ghost_gloves", backstory = 2)
            story("secret_ghost8", KHARRIM_1, state = 3, piece = "secret_ghost_boots", backstory = 3)
            story("secret_ghost11", LENNISSA_1, state = 4, piece = "secret_ghost_bottom", backstory = 4)
            story("secret_ghost5", DHALAK_1, state = 5, piece = "secret_ghost_hat", backstory = 5)
            talk("secret_ghost14", options = listOf(STORY), at = VIGGORA_1)
            expectComplete()
            expectCarrying("secret_ghost_cloak")
            expectVarbit("secret_ghost6_backstory", 1)
        }

    @Test
    fun GameTestState.`without ghostspeak the ghost only says woo`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class) {
            ready(sequence = 1, amulet = false)
            talk("secret_ghost1", at = VALDEZ)
            expectState(0)
            expectNotCarrying("secret_ghost_top")
        }

    @Test
    fun GameTestState.`valdez needs desert treasure and the restless ghost started`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class) {
            ready(sequence = 1, started = false)
            talk("secret_ghost1", at = VALDEZ)
            expectState(0)
            expectNotCarrying("secret_ghost_top")
        }

    /** Valdez's story rolls the sequence when there is none (1-3), before his hint about Rennard. */
    @Test
    fun GameTestState.`valdez rolls the sequence`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class) {
            ready(sequence = 0)
            pinRandom(3)
            talk("secret_ghost1", options = listOf(STORY), at = VALDEZ)
            expectState(1)
            expectVarbit("secret_ghost_randomiser", 3)
        }

    /** Rennard at his sequence-2 place (the Wilderness Bandit Camp) on sequence 1: a wrong-location line, no story. */
    @Test
    fun GameTestState.`a ghost at another sequence's place tells nothing`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class) {
            ready(sequence = 1)
            forceState(1)
            talk("secret_ghost3", at = RENNARD_2)
            expectState(1)
            expectNotCarrying("secret_ghost_gloves")
            expectVarbit("secret_ghost2_backstory", 0)
        }

    /**
     * Viggora's story closed part-way: the cloak and the backstory bit came with "Tell me your story", the
     * completion after its last line didn't; his next chat completes it, once.
     */
    @Test
    fun GameTestState.`viggora's story closed part-way completes on the next talk`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class) {
            ready(sequence = 1)
            forceState(5)
            talk("secret_ghost14", options = listOf(STORY), at = VIGGORA_1, closeAt = CloseAt.AfterPages(VIGGORA_STORY_STARTED))
            expectState(5)
            expectCarrying("secret_ghost_cloak")
            expectVarbit("secret_ghost6_backstory", 1)
            relogHere()
            talk("secret_ghost14", at = VIGGORA_1)
            expectComplete()
            expectCarrying("secret_ghost_cloak")
        }

    /** After the miniquest, Viggora gives any piece again (here the cloak, from the menu's second page). */
    @Test
    fun GameTestState.`viggora gives the robes again`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class) {
            ready(sequence = 1)
            forceState(6)
            talk("secret_ghost14", options = listOf("Ask for more ghostly robes.", "More...", "Ghostly cloak."), at = VIGGORA_1)
            expectComplete()
            expectCarrying("secret_ghost_cloak")
        }

    private companion object {
        const val SPEC = "curse_of_the_empty_lord"
        const val STORY = "Tell me your story"
        /** Viggora's intro (16 lines), the menu and two lines of his story. */
        const val VIGGORA_STORY_STARTED = 19

        // The ghosts' spawns (content/quests npcs.toml; sequence 1 unless named).
        val VALDEZ = CoordGrid(2556, 3445, 0)
        val RENNARD_1 = CoordGrid(3019, 3946, 0)
        val RENNARD_2 = CoordGrid(3031, 3703, 0)
        val KHARRIM_1 = CoordGrid(2954, 3821, 0)
        val LENNISSA_1 = CoordGrid(2846, 3349, 0)
        val DHALAK_1 = CoordGrid(3109, 3163, 0)
        val VIGGORA_1 = CoordGrid(3293, 3933, 1)

        /**
         * Desert Treasure I and The Restless Ghost started (unless not [started]), the ring of visibility worn (the
         * ghosts show) and the ghostspeak amulet (unless not [amulet]), and the sequence pinned ([sequence] 0: none).
         */
        fun PlaythroughBuilder.ready(sequence: Int, amulet: Boolean = true, started: Boolean = true) {
            if (started) {
                setOtherQuestState(DESERT_TREASURE, 1)
                setOtherQuestState(RESTLESS_GHOST, 1)
            }
            setVarbit("secret_ghost_randomiser", sequence)
            give("fd_ring_visibility")
            wear("fd_ring_visibility")
            if (amulet) {
                give("amulet_of_ghostspeak")
                wear("amulet_of_ghostspeak")
            }
        }

        fun PlaythroughBuilder.story(ghost: String, at: CoordGrid, state: Int, piece: String, backstory: Int) {
            talk(ghost, options = listOf(STORY), at = at)
            expectState(state)
            expectCarrying(piece)
            expectVarbit("secret_ghost${backstory}_backstory", 1)
        }
    }
}
