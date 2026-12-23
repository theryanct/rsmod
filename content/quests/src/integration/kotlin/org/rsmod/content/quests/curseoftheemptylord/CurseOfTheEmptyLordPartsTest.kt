package org.rsmod.content.quests.curseoftheemptylord

import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.KandarinHardScript
import org.rsmod.content.quests.curseoftheemptylord.CurseOfTheEmptyLord.Companion.CURSE_OF_THE_EMPTY_LORD
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.playthrough.PlaythroughBuilder
import org.rsmod.content.quests.playthrough.spec.runSpecPlaythrough
import org.rsmod.content.quests.restlessghost.RestlessGhost.Companion.RESTLESS_GHOST
import org.rsmod.map.CoordGrid

/**
 * Curse of the Empty Lord's parts (spec curse_of_the_empty_lord.toml, CurseOfTheEmptyLord's hooks), each on its own:
 * the ghosts are seen only through a worn ring of visibility; each ghost tells his story only in his turn (Valdez,
 * Rennard, Kharrim, Lennissa, Dhalak, Viggora) and only at his place for the player's sequence; the miniquest's
 * completion and Viggora's cloak come once. The whole runs are CurseOfTheEmptyLordPlaythroughTest.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CurseOfTheEmptyLordPartsTest {
    class Deps @Inject constructor(val npcInteractions: NpcInteractions)

    /** Without the ring (shadow_realm_visibility 0) Valdez's multinpc resolves to no form a player can click. */
    @Test
    fun GameTestState.`without the ring of visibility a ghost can't be talked to`() =
        runInjectedGameTest(Deps::class, null) { deps ->
            val valdez = npcTypes.values.first { it.internalName == VALDEZ_NPC }
            val shown = deps.npcInteractions.multiNpc(valdez, player.vars)
            check(shown == null || shown.op.none { it != null }) { "Valdez shows ${shown?.internalName} with ${shown?.op?.toList()} without the ring" }
        }

    /** The worn ring sets the visibility the ghosts' multinpcs read; taken off, it is gone again. */
    @Test
    fun GameTestState.`the ring of visibility shows the ghosts only while worn`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class) {
            ready(sequence = 1, ring = false)
            give(RING)
            expectVarbit(VISIBILITY, 0)
            wear(RING)
            expectVarbit(VISIBILITY, 1)
            story(VALDEZ_NPC, VALDEZ, state = 1, piece = "secret_ghost_top", backstory = 1)
            unequip(RING)
            expectVarbit(VISIBILITY, 0)
        }

    /**
     * Out of turn a ghost at his own place says only the wrong-location lines: Kharrim (third) after Valdez alone
     * gives nothing and moves nothing on; after Rennard's story he tells his.
     */
    @Test
    fun GameTestState.`a ghost out of turn tells nothing until the one before him has`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class) {
            ready(sequence = 1)
            forceState(1)
            talk(KHARRIM_NPC_1, at = KHARRIM_1)
            expectState(1)
            expectNotCarrying("secret_ghost_boots")
            expectVarbit("secret_ghost3_backstory", 0)
            story(RENNARD_NPC_1, RENNARD_1, state = 2, piece = "secret_ghost_gloves", backstory = 2)
            story(KHARRIM_NPC_1, KHARRIM_1, state = 3, piece = "secret_ghost_boots", backstory = 3)
        }

    /** On sequence 2 Rennard tells nothing at his sequence-1 place (the Pirates' Hideout shipwreck), his story at 2's. */
    @Test
    fun GameTestState.`each sequence has its own places`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class) {
            ready(sequence = 2)
            forceState(1)
            talk(RENNARD_NPC_1, at = RENNARD_1)
            expectState(1)
            expectNotCarrying("secret_ghost_gloves")
            expectVarbit("secret_ghost2_backstory", 0)
            story(RENNARD_NPC_2, RENNARD_2, state = 2, piece = "secret_ghost_gloves", backstory = 2)
        }

    /** Viggora's story completes the miniquest with one cloak; talking about it again gives no second one. */
    @Test
    fun GameTestState.`the miniquest completes once, with one cloak`() =
        runSpecPlaythrough(SPEC, CURSE_OF_THE_EMPTY_LORD, CurseOfTheEmptyLord::class, KandarinHardScript::class) {
            ready(sequence = 1)
            forceState(5)
            talk(VIGGORA_NPC_1, options = listOf(STORY), at = VIGGORA_1)
            expectComplete()
            expectCarrying(CLOAK)
            talk(VIGGORA_NPC_1, options = listOf("Talk about Viggora's story."), at = VIGGORA_1)
            expectComplete()
            // One cloak dropped leaves none: the second talk gave no other.
            heldOp(CLOAK, "Drop")
            expectNotCarrying(CLOAK)
        }

    private companion object {
        /** The spec this tests (content/quests/specs/curse_of_the_empty_lord.toml). */
        const val SPEC = "curse_of_the_empty_lord"
        const val STORY = "Tell me your story"
        const val RING = "fd_ring_visibility"
        const val VISIBILITY = "shadow_realm_visibility"
        const val CLOAK = "secret_ghost_cloak"
        const val VALDEZ_NPC = "secret_ghost1"
        const val RENNARD_NPC_1 = "secret_ghost2"
        const val RENNARD_NPC_2 = "secret_ghost3"
        const val KHARRIM_NPC_1 = "secret_ghost8"
        const val VIGGORA_NPC_1 = "secret_ghost14"

        // The ghosts' spawns (content/quests npcs.toml), as CurseOfTheEmptyLord.Ghost.places.
        val VALDEZ = CoordGrid(2556, 3445, 0)
        val RENNARD_1 = CoordGrid(3019, 3946, 0)
        val RENNARD_2 = CoordGrid(3031, 3703, 0)
        val KHARRIM_1 = CoordGrid(2954, 3821, 0)
        val VIGGORA_1 = CoordGrid(3293, 3933, 1)

        /** Desert Treasure I and The Restless Ghost started, the ghostspeak amulet and (unless not [ring]) the ring worn. */
        fun PlaythroughBuilder.ready(sequence: Int, ring: Boolean = true) {
            setOtherQuestState(DESERT_TREASURE, 1)
            setOtherQuestState(RESTLESS_GHOST, 1)
            setVarbit("secret_ghost_randomiser", sequence)
            if (ring) {
                give(RING)
                wear(RING)
            }
            give("amulet_of_ghostspeak")
            wear("amulet_of_ghostspeak")
        }

        fun PlaythroughBuilder.story(ghost: String, at: CoordGrid, state: Int, piece: String, backstory: Int) {
            talk(ghost, options = listOf(STORY), at = at)
            expectState(state)
            expectCarrying(piece)
            expectVarbit("secret_ghost${backstory}_backstory", 1)
        }
    }
}
