package org.rsmod.content.other.trails

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.rsmod.api.death.ClueDrops
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.inv.InvObj

/**
 * Quest unlock gate on scroll boxes (X Marks the Spot, Wiki reward "The ability to receive scroll
 * boxes"; Ryan 12-08 quest unlocks gated; checklist-unlocks-batch3 12). A beginner clue drop while
 * holding a beginner clue: with QuestGates on and X Marks the Spot not complete there is no drop; once
 * it is complete the drop is a scroll box. Ryan's UnlimitedClues toggle still has to allow it: off,
 * no box even after the quest; QuestGates off, the toggle alone decides.
 */
class ScrollBoxQuestGateTest {
    @Test
    fun GameTestState.`scroll boxes need x marks the spot and the unlimited clues toggle`() =
        runGameTest(TrailScript::class) {
            val clue = firstObjType { it.internalName == "trail_clue_beginner" }
            val box = firstObjType { it.internalName == "league_clue_box_beginner" }
            val xMarks = cacheTypes.varbits.types.values.first { it.internalName == "cluequest" }
            val resolver = checkNotNull(ClueDrops.resolver) { "TrailScript set no clue drop resolver" }
            player.clearInv()
            player.inv[0] = InvObj(clue)
            player.setFeature(Feature.UnlimitedClues, true)
            player.setFeature(Feature.QuestGates, true)

            VarPlayerIntMapSetter.set(player, xMarks, X_MARKS_COMPLETE - 1)
            assertNull(resolver.resolve(player, "beginner"), "a scroll box before X Marks the Spot")

            VarPlayerIntMapSetter.set(player, xMarks, X_MARKS_COMPLETE)
            assertEquals(box.id, resolver.resolve(player, "beginner")?.id, "no scroll box after X Marks the Spot")

            player.setFeature(Feature.UnlimitedClues, false)
            assertNull(resolver.resolve(player, "beginner"), "a scroll box with Ryan's toggle off")

            player.setFeature(Feature.UnlimitedClues, true)
            player.setFeature(Feature.QuestGates, false)
            VarPlayerIntMapSetter.set(player, xMarks, 0)
            assertEquals(box.id, resolver.resolve(player, "beginner")?.id, "QuestGates off: the toggle alone decides")
        }

    private companion object {
        /** XMarksTheSpot's complete state (`cluequest` varbit). */
        const val X_MARKS_COMPLETE = 8
    }
}
