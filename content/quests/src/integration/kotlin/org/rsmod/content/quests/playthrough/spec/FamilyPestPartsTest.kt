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
 * Family Pest's parts ("family_pest" spec), each on its own: who may start it, Dimintheis' "Other"
 * (Family Crest's lost-gauntlets replacement), and the coins asked for only once all three sons are
 * visited. The whole quest is [FamilyPestSpecPlaythroughTest].
 */
@Execution(ExecutionMode.SAME_THREAD)
class FamilyPestPartsTest {
    /** Before Family Crest is done Dimintheis is Family Crest's alone: no Family Pest entry, no start. */
    @Test
    fun GameTestState.`family pest is not offered before family crest`() =
        runSpecPlaythrough(KEY, FAMILY_PEST, FamilyPest::class, FamilyCrest::class) { spec ->
            standAt(spec.side(spec.npcAt("dimintheis"), 1, 0), teleport = true)
            talk("dimintheis", at = spec.npcAt("dimintheis"), closeAt = CloseAt.AfterPages(0))
            expectState(0)
            server("only Family Crest's talk ran") {
                val dispatch = QuestTalk.lastDispatch
                assertEquals(FAMILY_CREST.name, dispatch?.ran)
                assertTrue(dispatch?.offered.orEmpty().none { it == FAMILY_PEST.name })
            }
        }

    /** "Other" hands back lost gauntlets once, and not while a pair is owned. */
    @Test
    fun GameTestState.`dimintheis other replaces lost gauntlets`() =
        runSpecPlaythrough(KEY, FAMILY_PEST, FamilyPest::class, FamilyCrest::class) { spec ->
            completeOtherQuest(FAMILY_CREST)
            standAt(spec.side(spec.npcAt("dimintheis"), 1, 0), teleport = true)
            talk("dimintheis", at = spec.npcAt("dimintheis"), options = listOf("Other"))
            expectState(0)
            expectCarrying("steel_gauntlets")
            talk("dimintheis", at = spec.npcAt("dimintheis"), options = listOf("Other"))
            expectCarrying("steel_gauntlets", 1)
        }

    /** Two sons visited: Dimintheis still says "Have you spoke to ..." and asks for no coins. */
    @Test
    fun GameTestState.`coins are asked for only after all three sons`() =
        runSpecPlaythrough(KEY, FAMILY_PEST, FamilyPest::class, FamilyCrest::class) { spec ->
            completeOtherQuest(FAMILY_CREST)
            standAt(spec.side(spec.npcAt("dimintheis"), 1, 0), teleport = true)
            talk(
                "dimintheis",
                at = spec.npcAt("dimintheis"),
                options = listOf("Have you got any quests for me?", "Oh come on, however menial, I want to help!"),
            )
            expectState(1)
            son("caleb_fitzharmon_2ops", spec.npcAt("caleb_fitzharmon_2ops"))
            son("johnathon_fitzharmon_2ops", spec.npcAt("johnathon_fitzharmon_2ops"))
            standAt(spec.side(spec.npcAt("dimintheis"), 1, 0), teleport = true)
            talk("dimintheis", at = spec.npcAt("dimintheis"), options = listOf("Family Pest"))
            expectState(1)
        }

    private fun PlaythroughBuilder.son(npc: String, at: CoordGrid) {
        standAt(at.translate(1, 0), teleport = true)
        talk(npc, at = at, options = listOf("Family Pest"))
    }

    private companion object {
        const val KEY = "family_pest"
    }
}
