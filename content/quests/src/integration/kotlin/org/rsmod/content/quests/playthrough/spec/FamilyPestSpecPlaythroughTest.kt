package org.rsmod.content.quests.playthrough.spec

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.familycrest.FamilyCrest
import org.rsmod.content.quests.familycrest.FamilyCrest.Companion.FAMILY_CREST
import org.rsmod.content.quests.familypest.FamilyPest
import org.rsmod.content.quests.familypest.FamilyPest.Companion.FAMILY_PEST
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.playthrough.CloseAt
import org.rsmod.content.quests.playthrough.PlaythroughBuilder
import org.rsmod.map.CoordGrid

/**
 * Family Pest start to finish with Family Crest loaded (Dimintheis and his sons are shared through
 * the QuestTalk menu): Dimintheis sends the player to his sons (1), the three sons in turn (the
 * last one's branch), Dimintheis asks for 500,000 coins (2, the player has none yet), paying
 * finishes it (3), then each of them hands out his gauntlets free (Wiki "Reward").
 */
@Execution(ExecutionMode.SAME_THREAD)
class FamilyPestSpecPlaythroughTest {
    @Test
    fun GameTestState.`family pest spec playthrough`() =
        runSpecPlaythrough("family_pest", FAMILY_PEST, FamilyPest::class, FamilyCrest::class) { spec ->
            completeOtherQuest(FAMILY_CREST)
            standAt(spec.side(spec.npcAt("dimintheis"), 1, 0), teleport = true)
            // Family Crest's lost-gauntlets replacement is his "Other" now (no gauntlets owned).
            talk("dimintheis", at = spec.npcAt("dimintheis"), options = listOf("Other"))
            expectState(0)
            expectCarrying("steel_gauntlets")
            talk(
                "dimintheis",
                at = spec.npcAt("dimintheis"),
                options = listOf("Have you got any quests for me?", "Oh come on, however menial, I want to help!"),
            )
            expectState(1)

            son("avan_fitzharmon_avan_2ops", spec.npcAt("avan_fitzharmon_avan_2ops"))
            son("caleb_fitzharmon_2ops", spec.npcAt("caleb_fitzharmon_2ops"))
            expectState(1)
            son("johnathon_fitzharmon_2ops", spec.npcAt("johnathon_fitzharmon_2ops"))
            expectState(1)

            // Back without the coins: he asks for them, the player has none (state 2).
            standAt(spec.side(spec.npcAt("dimintheis"), 1, 0), teleport = true)
            talk("dimintheis", at = spec.npcAt("dimintheis"), options = listOf("Family Pest"))
            expectState(2)

            give("coins", 500_000)
            talk("dimintheis", at = spec.npcAt("dimintheis"), options = listOf("Family Pest", "Yes"))
            expectComplete()
            expectNotCarrying("coins")

            // The reward: Dimintheis' steel pair, then a son's own pair, free.
            talk(
                "dimintheis",
                at = spec.npcAt("dimintheis"),
                options = listOf("Could I get another pair of gauntlets?", "Yes please!"),
            )
            expectCarrying("steel_gauntlets", 2)
            standAt(spec.side(spec.npcAt("avan_fitzharmon_avan_2ops"), 1, 0), teleport = true)
            talk("avan_fitzharmon_avan_2ops", at = spec.npcAt("avan_fitzharmon_avan_2ops"))
            expectCarrying("gauntlets_of_goldsmithing")
        }

    /** Before Family Crest is done Dimintheis is Family Crest's alone: no Family Pest entry, no start. */
    @Test
    fun GameTestState.`family pest is not offered before family crest`() =
        runSpecPlaythrough("family_pest", FAMILY_PEST, FamilyPest::class, FamilyCrest::class) { spec ->
            standAt(spec.side(spec.npcAt("dimintheis"), 1, 0), teleport = true)
            talk("dimintheis", at = spec.npcAt("dimintheis"), closeAt = CloseAt.AfterPages(0))
            expectState(0)
            server("only Family Crest's talk ran") {
                val dispatch = QuestTalk.lastDispatch
                assertEquals(FAMILY_CREST.name, dispatch?.ran)
                assertTrue(dispatch?.offered.orEmpty().none { it == FAMILY_PEST.name })
            }
        }

    /** A son not yet visited: his first talk marks him (the last one's branch is the hook's). */
    private fun PlaythroughBuilder.son(npc: String, at: CoordGrid) {
        standAt(at.translate(1, 0), teleport = true)
        talk(npc, at = at, options = listOf("Family Pest"))
    }
}
