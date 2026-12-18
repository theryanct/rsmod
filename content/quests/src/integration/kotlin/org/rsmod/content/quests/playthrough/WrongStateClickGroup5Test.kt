package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal.Companion.MERLINS_CRYSTAL
import org.rsmod.content.quests.misthalinmystery.MisthalinMystery
import org.rsmod.content.quests.misthalinmystery.MisthalinMystery.Companion.MISTHALIN_MYSTERY
import org.rsmod.content.quests.porcine.PorcineOfInterest
import org.rsmod.content.quests.porcine.PorcineOfInterest.Companion.PORCINE
import org.rsmod.content.quests.priestinperil.PriestInPeril
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.map.CoordGrid

/**
 * QH wiring sweep (rsmod-backlog #1085), kind 3, group 5: a click that is wrong for the quest's
 * state used to return silently. Each case clicks before the quest has reached its state (the
 * quest not started) and expects the reply a player sees, not nothing.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WrongStateClickGroup5Test {
    @Test
    fun GameTestState.`merlins crystal bat bones on the star too early say nothing happens`() =
        runPlaythrough(
            playthrough(MERLINS_CRYSTAL, MerlinsCrystal::class) {
                give("bat_bones")
                useOnLoc("bat_bones", "merlin_star", near = CoordGrid(2780, 3515, 0), radius = 2)
                expectMessage(NOTHING)
                expectCarrying("bat_bones")
            }
        )

    @Test
    fun GameTestState.`misthalin mystery a bucket on the barrel too early says nothing happens`() =
        runPlaythrough(
            playthrough(MISTHALIN_MYSTERY, MisthalinMystery::class) {
                give("bucket_empty")
                useOnLoc("bucket_empty", "mistmyst_barrel_water", near = CoordGrid(1615, 4829, 0), radius = 4)
                expectMessage(NOTHING)
                expectCarrying("bucket_empty")
            }
        )

    @Test
    fun GameTestState.`misthalin mystery a tinderbox on a candle too early says nothing happens`() =
        runPlaythrough(
            playthrough(MISTHALIN_MYSTERY, MisthalinMystery::class) {
                give("tinderbox")
                useOnLoc("tinderbox", "mistmyst_candle_unlit", near = CoordGrid(1644, 4829, 0), radius = 6)
                expectMessage(NOTHING)
            }
        )

    @Test
    fun GameTestState.`misthalin mystery a knife on the fireplace too early says nothing happens`() =
        runPlaythrough(
            playthrough(MISTHALIN_MYSTERY, MisthalinMystery::class) {
                give("knife")
                useOnLoc("knife", "mistmyst_fireplace_unlit", near = CoordGrid(1644, 4829, 0), radius = 16)
                expectMessage(NOTHING)
            }
        )

    @Test
    fun GameTestState.`priest in peril blessed water on the coffin too early says nothing happens`() =
        runPlaythrough(
            playthrough(PRIEST_IN_PERIL, PriestInPeril::class) {
                give("bucket_blessedwater")
                useOnLoc("bucket_blessedwater", "priestperil_coffin_noanim", near = CoordGrid(3413, 3486, 2), radius = 2)
                expectMessage(NOTHING)
                expectCarrying("bucket_blessedwater")
            }
        )

    @Test
    fun GameTestState.`porcine of interest a rope on the hole too early says nothing happens`() =
        runPlaythrough(
            playthrough(PORCINE, PorcineOfInterest::class) {
                give("rope")
                useOnLoc("rope", "porcine_hole_norope", near = CoordGrid(3150, 3347, 0), radius = 4)
                expectMessage(NOTHING)
                expectCarrying("rope")
            }
        )

    private companion object {
        const val NOTHING = "Nothing interesting happens."
    }
}
