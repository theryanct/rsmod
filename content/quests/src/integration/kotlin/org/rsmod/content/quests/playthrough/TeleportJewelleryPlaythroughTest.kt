package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.teleportjewellery.TeleportJewelleryScript
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot
import org.rsmod.content.quests.xmarksthespot.XMarksTheSpot.Companion.X_MARKS_THE_SPOT
import org.rsmod.map.CoordGrid

/**
 * Regression (Ryan): "Rub on a games necklace does nothing". Rubbing teleports and uses a charge;
 * the last charge crumbles. X Marks the Spot only hosts the run.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TeleportJewelleryPlaythroughTest {
    @Test
    fun GameTestState.`rubbing a games necklace teleports and uses a charge`() =
        runPlaythrough(
            playthrough(X_MARKS_THE_SPOT, XMarksTheSpot::class, TeleportJewelleryScript::class) {
                give("necklace_of_minigames_8")
                heldOp("necklace_of_minigames_8", "Rub", options = listOf("Burthorpe"))
                expectCarrying("necklace_of_minigames_7")
                expectNotCarrying("necklace_of_minigames_8")
            }
        )

    @Test
    fun GameTestState.`the last games necklace charge crumbles`() =
        runPlaythrough(
            playthrough(X_MARKS_THE_SPOT, XMarksTheSpot::class, TeleportJewelleryScript::class) {
                give("necklace_of_minigames_1")
                heldOp("necklace_of_minigames_1", "Rub", options = listOf("Burthorpe"))
                expectNotCarrying("necklace_of_minigames_1")
            }
        )

    /*
     * Regression (Ryan 2026-11-28 23:04): inventory Rub on glory/games necklace "does nothing"
     * while worn Rub works. These click the inventory op like the client (inv_items If3Button op6
     * -> HeldOpScript -> HeldOp4) instead of calling opHeld4 directly, then pick the menu option
     * through the real resume handler.
     */
    @Test
    fun GameTestState.`clicking Rub on a glory in the inventory teleports to Edgeville`() =
        runPlaythrough(
            playthrough(X_MARKS_THE_SPOT, XMarksTheSpot::class, TeleportJewelleryScript::class) {
                give("amulet_of_glory_6")
                heldOp("amulet_of_glory_6", "Rub", options = listOf("Edgeville"), click = true)
                expectCarrying("amulet_of_glory_5")
                expectNotCarrying("amulet_of_glory_6")
                expectNear(CoordGrid(3087, 3496), radius = 3)
            }
        )

    @Test
    fun GameTestState.`clicking Rub on a games necklace in the inventory teleports`() =
        runPlaythrough(
            playthrough(X_MARKS_THE_SPOT, XMarksTheSpot::class, TeleportJewelleryScript::class) {
                give("necklace_of_minigames_8")
                heldOp(
                    "necklace_of_minigames_8",
                    "Rub",
                    options = listOf("Burthorpe"),
                    click = true,
                )
                expectCarrying("necklace_of_minigames_7")
                expectNotCarrying("necklace_of_minigames_8")
            }
        )

    /**
     * Regression (Ryan 2026-11-29 10:08, live b95): inventory Rub > Burthorpe on a games necklace
     * logged nothing: rev 243 sends that pick as IF_SUBOP, which had no handler. This sends the
     * real packet; the pick teleports straight there and uses a charge.
     */
    @Test
    fun GameTestState.`inventory rub sub-menu burthorpe teleports via the subop packet`() =
        runPlaythrough(
            playthrough(X_MARKS_THE_SPOT, XMarksTheSpot::class, TeleportJewelleryScript::class) {
                give("necklace_of_minigames_8")
                // The 1st entry is packet subop=0.
                heldSubOp("necklace_of_minigames_8", "Rub", "Burthorpe", raw = 0)
                expectCarrying("necklace_of_minigames_7")
                expectNotCarrying("necklace_of_minigames_8")
                expectNear(CoordGrid(2899, 3553), radius = 4)
            }
        )

    @Test
    fun GameTestState.`inventory rub sub-menu edgeville on a glory teleports there`() =
        runPlaythrough(
            playthrough(X_MARKS_THE_SPOT, XMarksTheSpot::class, TeleportJewelleryScript::class) {
                give("amulet_of_glory_6")
                heldSubOp("amulet_of_glory_6", "Rub", "Edgeville")
                expectCarrying("amulet_of_glory_5")
                expectNear(CoordGrid(3087, 3496), radius = 3)
            }
        )

    /**
     * Regression (Ryan 2026-11-29 12:46, live): Rub > Barbarian Outpost (the 2nd sub-menu entry,
     * packet subop=1) teleported to Burthorpe because the index was read 1-based. The second
     * entry must land at the Barbarian Outpost, not the first entry's Burthorpe.
     */
    @Test
    fun GameTestState.`inventory rub sub-menu second entry is barbarian outpost not burthorpe`() =
        runPlaythrough(
            playthrough(X_MARKS_THE_SPOT, XMarksTheSpot::class, TeleportJewelleryScript::class) {
                give("necklace_of_minigames_8")
                // Exactly what Ryan's client sent for the 2nd entry: subop=1.
                heldSubOp("necklace_of_minigames_8", "Rub", "Barbarian Outpost", raw = 1)
                expectCarrying("necklace_of_minigames_7")
                expectNear(CoordGrid(2520, 3571), radius = 4)
            }
        )
}
