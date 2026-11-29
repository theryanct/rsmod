package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.clocktower.ClockTower
import org.rsmod.content.quests.clocktower.ClockTower.Companion.CLOCK_TOWER
import org.rsmod.map.CoordGrid

/**
 * Clock Tower, one step per OSRS Wiki Quick guide step: Brother Kojo, then the four cogs from the
 * cellar onto their spindles (red ground floor, blue first floor, black cellar, white top floor:
 * the rat pen's levers, poison in the trough, the far gate) and back to Kojo. One cog at a time.
 *
 * Cog and poison coords are the Wiki's item spawns, the trough its {{Map}} pin. The spindles sit
 * on the tower's central column (Wiki: red faces north, blue south, black east, white west); the
 * column's centre is estimated, each spindle name is unique so a wide radius picks the right one.
 * The runner puts the player next to each cog, so the cellar's doors and the blue cog's zoo
 * passage (secret wall) aren't walked.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ClockTowerPlaythroughTest {
    @Test
    fun GameTestState.`clock tower playthrough`() =
        runPlaythrough(
            playthrough(CLOCK_TOWER, ClockTower::class) {
                allCogsPlaced()
                // Finishing off: Kojo's reward.
                talk("brother_kojo")
                expectComplete()
                expectCarrying("coins", 500)
            }
        )

    /** Interruption: walking off from Kojo's reward chat pays nothing; talking again does. */
    @Test
    fun GameTestState.`clock tower close the reward then talk again`() =
        runPlaythrough(
            playthrough(CLOCK_TOWER, ClockTower::class) {
                allCogsPlaced()
                talkAndClose("brother_kojo", closeAfter = 1)
                expectState(ClockTower.STARTED + 4)
                expectNotCarrying("coins")
                talk("brother_kojo")
                expectComplete()
                expectCarrying("coins", 500)
            }
        )

    /** Quick guide: starting out and the four cogs. */
    private fun PlaythroughBuilder.allCogsPlaced() {
        // Starting out: Brother Kojo.
        talk("brother_kojo", at = KOJO, options = listOf("Yes."))
        expectState(ClockTower.STARTED)
        // Red cog: by the ogres, onto the ground floor's spindle.
        pickUp("redcog", near = RED_COG, radius = 3)
        expectCarrying("redcog")
        useOnLoc("redcog", "brokeclockpole_red", near = COLUMN, radius = 10)
        expectState(ClockTower.STARTED + 1)
        expectNotCarrying("redcog")
        // Blue cog: through the zoo's passage, onto the first floor's spindle.
        pickUp("bluecog", near = BLUE_COG, radius = 3)
        useOnLoc("bluecog", "brokeclockpole_blue", near = COLUMN.translateLevel(1), radius = 10)
        expectState(ClockTower.STARTED + 2)
        // Black cog: in the fire; a bucket of water cools it. Onto the cellar's spindle.
        give("bucket_water")
        pickUp("blackcog", near = BLACK_COG, radius = 3)
        expectCarrying("blackcog")
        expectCarrying("bucket_empty")
        useOnLoc("blackcog", "brokeclockpole_black", near = CELLAR_COLUMN, radius = 14)
        expectState(ClockTower.STARTED + 3)
        // White cog: rat poison, both levers, poison in the trough, the far gate.
        pickUp("rat_poison", near = RAT_POISON, radius = 3)
        expectCarrying("rat_poison")
        // TODO(coords): the levers are on the rat pen's north wall (no Wiki pin); ctlevera2 /
        // ctleverb2 are the other variants if CI names those.
        locOp("ctlevera", "Pull", near = TROUGH, radius = 10)
        locOp("ctleverb", "Pull", near = TROUGH, radius = 10)
        useOnLoc("rat_poison", "ctfoodtrough", near = TROUGH, radius = 3)
        expectNotCarrying("rat_poison")
        // TODO(coords): the pen's western gate, estimated from the white cog's spawn.
        locOp("ctratgatec", "Go-through", near = WHITE_COG, radius = 8)
        pickUp("whitecog", near = WHITE_COG, radius = 3)
        expectCarrying("whitecog")
        useOnLoc("whitecog", "brokeclockpole_white", near = COLUMN.translateLevel(2), radius = 10)
        expectState(ClockTower.STARTED + 4)
    }

    private companion object {
        val KOJO = coords("0_40_50_9_49")
        /** The tower's central column (Wiki building polygon: middle room 2564-2574, 3239-3246). */
        val COLUMN = CoordGrid(2569, 3242, 0)
        /** TODO(coords): the cellar under the column (ladder from the middle room), estimated. */
        val CELLAR_COLUMN = CoordGrid(2569, 9642, 0)
        val RED_COG = CoordGrid(2583, 9613, 0)
        val BLUE_COG = CoordGrid(2574, 9633, 0)
        val BLACK_COG = CoordGrid(2613, 9639, 0)
        val WHITE_COG = CoordGrid(2578, 9655, 0)
        val RAT_POISON = CoordGrid(2564, 9662, 0)
        /** Food trough (Clock Tower) (Wiki map). */
        val TROUGH = CoordGrid(2586, 9654, 0)
    }
}
