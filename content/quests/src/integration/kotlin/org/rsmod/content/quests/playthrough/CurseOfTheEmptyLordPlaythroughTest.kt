package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.KandarinHardScript
import org.rsmod.content.quests.curseoftheemptylord.CurseOfTheEmptyLord
import org.rsmod.content.quests.curseoftheemptylord.CurseOfTheEmptyLord.Companion.CURSE_OF_THE_EMPTY_LORD
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.playthrough.spec.runSpecPlaythrough
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.restlessghost.RestlessGhost.Companion.RESTLESS_GHOST
import org.rsmod.content.quests.scorpioncatcher.ScorpionCatcher
import org.rsmod.map.CoordGrid

/**
 * Curse of the Empty Lord (spec curse_of_the_empty_lord.toml): sequence 2 from start to end (strict's walk), and its
 * parts: no ghostspeak (woo), a ghost at another sequence's place, the start requirements (each one missing alone),
 * Valdez's roll, a story closed part-way, and the robes reclaimed. Sequences 1 and 3 have their own classes
 * ([CurseOfTheEmptyLordSequence1PlaythroughTest], [CurseOfTheEmptyLordSequence3PlaythroughTest]).
 */
@Execution(ExecutionMode.SAME_THREAD)
class CurseOfTheEmptyLordPlaythroughTest : CotelRoute() {
    /**
     * Sequence 2: Rennard in the Wilderness Bandit Camp, Kharrim in the Graveyard of Shadows, Lennissa on the Port
     * Sarim docks, Dhalak upstairs in the Edgeville Monastery (Prayer 31 for its ladder), Viggora upstairs in the
     * Slayer Tower (Morytania: Priest in Peril).
     */
    @Test
    fun GameTestState.`sequence 2 playthrough`() =
        // ScorpionCatcher binds the monastery ladder's Climb-up (Abbot Langley's join dialogue).
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class, ScorpionCatcher::class) {
            ready(sequence = 2)
            completeOtherQuest(PRIEST_IN_PERIL)
            setLevel("prayer", 31)
            story("secret_ghost1", VALDEZ, state = 1, piece = "secret_ghost_top", backstory = 1)
            story("secret_ghost3", RENNARD_2, state = 2, piece = "secret_ghost_gloves", backstory = 2)
            // The Bandit Camp is Wilderness level 23: a real player walks south to level 20 or below before any
            // teleport out (Ring of dueling and the standard spells stop at 20).
            standAt(WILDERNESS_19)
            story("secret_ghost9", KHARRIM_2, state = 3, piece = "secret_ghost_boots", backstory = 3)
            story("secret_ghost12", LENNISSA_2, state = 4, piece = "secret_ghost_bottom", backstory = 4)
            // Dhalak is up the Edgeville Monastery's ladder: a non-member's first climb only lets them join the order
            // (Abbot Langley, Prayer 31); the climb itself is the next one, as for a real player.
            locOp("monasteryladder", "Climb-up", near = MONASTERY_LADDER, radius = 2, options = listOf("Well can I join your order?"), expectDialogue = true)
            story("secret_ghost6", DHALAK_2, state = 5, piece = "secret_ghost_hat", backstory = 5)
            talk("secret_ghost15", options = listOf(STORY), at = VIGGORA_2)
            expectComplete()
            expectCarrying("secret_ghost_cloak")
        }

    /** After the miniquest, Valdez and another ghost (Kharrim, in his place) give a lost piece again. */
    @Test
    fun GameTestState.`valdez and the others give the robes again`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class) {
            ready(sequence = 1)
            forceState(6)
            talk("secret_ghost1", options = listOf(RECLAIM, "Ghostly robe top."), at = VALDEZ)
            expectCarrying("secret_ghost_top")
            talk("secret_ghost8", options = listOf(RECLAIM, "More...", "Ghostly boots."), at = KHARRIM_1)
            expectCarrying("secret_ghost_boots")
            expectComplete()
        }

    /** A piece asked for with a full inventory lands at the player's feet: nothing is lost. */
    @Test
    fun GameTestState.`a piece asked for with a full inventory is not lost`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class) {
            ready(sequence = 1)
            forceState(6)
            give("bronze_dagger", 28)
            talk("secret_ghost1", options = listOf(RECLAIM, "More...", "Ghostly cloak."), at = VALDEZ)
            expectNotCarrying("secret_ghost_cloak")
            heldOp("bronze_dagger", "Drop")
            pickUp("secret_ghost_cloak", near = VALDEZ, placeIfMissing = false)
            expectCarrying("secret_ghost_cloak")
        }

    @Test
    fun GameTestState.`without ghostspeak the ghost only says woo`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class) {
            ready(sequence = 1, amulet = false)
            talk("secret_ghost1", at = VALDEZ)
            expectState(0)
            expectNotCarrying("secret_ghost_top")
        }

    @Test
    fun GameTestState.`valdez needs desert treasure and the restless ghost started`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class) {
            ready(sequence = 1, started = false)
            talk("secret_ghost1", at = VALDEZ)
            // He is seen and talks (every wrong-location variant opens with the player's "Hello there."), but not
            // his story: Valdez's own opening is "Hello." / "H-hello!".
            expectHeard("Hello there.")
            expectNotHeard("H-hello!")
            expectState(0)
            expectNotCarrying("secret_ghost_top")
        }

    /** Each start requirement alone: Desert Treasure I started, The Restless Ghost not. */
    @Test
    fun GameTestState.`valdez needs the restless ghost started`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class) {
            ready(sequence = 1, started = false)
            setOtherQuestState(DESERT_TREASURE, 1)
            talk("secret_ghost1", at = VALDEZ)
            expectHeard("Hello there.")
            expectNotHeard("H-hello!")
            expectState(0)
        }

    /** The Restless Ghost started, Desert Treasure I not. */
    @Test
    fun GameTestState.`valdez needs desert treasure started`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class) {
            ready(sequence = 1, started = false)
            setOtherQuestState(RESTLESS_GHOST, 1)
            talk("secret_ghost1", at = VALDEZ)
            expectHeard("Hello there.")
            expectNotHeard("H-hello!")
            expectState(0)
        }

    /** Valdez's story rolls the sequence when there is none (1-3), before his hint about Rennard. */
    @Test
    fun GameTestState.`valdez rolls the sequence`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class) {
            ready(sequence = 0)
            pinRandom(3)
            talk("secret_ghost1", options = listOf(STORY), at = VALDEZ)
            expectState(1)
            expectVarbit("secret_ghost_randomiser", 3)
        }

    /** Rennard at his sequence-2 place (the Wilderness Bandit Camp) on sequence 1: a wrong-location line, no story. */
    @Test
    fun GameTestState.`a ghost at another sequence's place tells nothing`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class) {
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
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class) {
            ready(sequence = 1)
            forceState(5)
            talk("secret_ghost14", options = listOf(STORY), at = VIGGORA_1, closeAt = CloseAt.AfterPages(VIGGORA_STORY_STARTED))
            expectState(5)
            expectCarrying("secret_ghost_cloak")
            expectVarbit("secret_ghost6_backstory", 1)
            relogHere()
            // His "again" chat (the Wiki's menu: his story or more robes); the miniquest completes after either.
            talk("secret_ghost14", at = VIGGORA_1, options = listOf("Talk about Viggora's story."))
            expectComplete()
            expectCarrying("secret_ghost_cloak")
        }

    /** After the miniquest, Viggora gives any piece again (here the cloak, from the menu's second page). */
    @Test
    fun GameTestState.`viggora gives the robes again`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class) {
            ready(sequence = 1)
            forceState(6)
            talk("secret_ghost14", options = listOf("Ask for more ghostly robes.", "More...", "Ghostly cloak."), at = VIGGORA_1)
            expectComplete()
            expectCarrying("secret_ghost_cloak")
        }
}

/**
 * The three CotEL playthrough classes' shared route: places, setup and the story step. One class per sequence, as
 * strict plays one test per class (the one with the most steps): each sequence is walked for real.
 */
abstract class CotelRoute {
    val SPEC = "curse_of_the_empty_lord"
    val STORY = "Tell me your story"
    val RECLAIM = "Ask for more ghostly robes."
    /** Viggora's intro (16 lines), the menu and two lines of his story. */
    val VIGGORA_STORY_STARTED = 19

    // The ghosts' spawns (content/quests npcs.toml; sequence 1 unless named).
    val VALDEZ = CoordGrid(2556, 3445, 0)
    val RENNARD_1 = CoordGrid(3019, 3946, 0)
    val RENNARD_2 = CoordGrid(3031, 3703, 0)
    val RENNARD_3 = CoordGrid(3163, 2981, 0)
    val KHARRIM_1 = CoordGrid(2954, 3821, 0)
    val KHARRIM_2 = CoordGrid(3160, 3670, 0)
    /**
     * South of the Bandit Camp, Wilderness level 19 ((3671 - 3520) / 8 + 1): the tile strict's walker reached
     * when sent to 3040,3672, which can't be stood on (strict 51153968528).
     */
    val WILDERNESS_19 = CoordGrid(3039, 3671, 0)
    /** The Edgeville Monastery's south-east ladder (BrotherJeredCapeTest.EAST_LADDER). */
    val MONASTERY_LADDER = CoordGrid(3057, 3483, 0)
    val KHARRIM_3 = CoordGrid(3076, 3861, 0)
    val LENNISSA_1 = CoordGrid(2846, 3349, 0)
    val LENNISSA_2 = CoordGrid(3041, 3203, 0)
    val LENNISSA_3 = CoordGrid(2396, 3476, 0)
    val DHALAK_1 = CoordGrid(3109, 3163, 0)
    val DHALAK_2 = CoordGrid(3052, 3497, 1)
    val DHALAK_3 = CoordGrid(3052, 3378, 1)
    val VIGGORA_1 = CoordGrid(3293, 3933, 1)
    val VIGGORA_2 = CoordGrid(3447, 3547, 1)
    val VIGGORA_3 = CoordGrid(3121, 9995, 0)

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
