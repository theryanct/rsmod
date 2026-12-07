package org.rsmod.content.quests.playthrough

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.invs
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.throneofmiscellania.ManagingMiscellania
import org.rsmod.content.quests.throneofmiscellania.ThroneOfMiscellania
import org.rsmod.content.quests.throneofmiscellania.ThroneOfMiscellania.Companion.THRONE_OF_MISCELLANIA
import org.rsmod.map.CoordGrid

/**
 * Managing Miscellania (before Royal Trouble): Ghrim's collect into the bank, the daily pay /
 * points / approval drop (Module:Miscellania calculator), the 30-day pause, the manage interface's
 * worker buttons and 10-subject cap, raking the castle herb plot, a gem for Miner Magnus and Fremennik
 * Hard's "Obtain 100% support".
 */
@Execution(ExecutionMode.SAME_THREAD)
class ManagingMiscellaniaTest {
    private fun GameTestState.kingdom(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(THRONE_OF_MISCELLANIA, ThroneOfMiscellania::class, ManagingMiscellania::class) {
                forceState(ThroneOfMiscellania.COMPLETE)
                setVarp("misc_kingdom_day", TODAY)
                setVarp("misc_kingdom_visit", TODAY)
                setVarbit("misc_approval", 127)
                block()
            }
        )

    @Test
    fun GameTestState.`collecting sends the goods to the bank`() = kingdom {
        setVarbit("misc_points_wood", 10)
        setVarbit("misc_restotal_lowbits", 10_000)
        talk("misc_advisor_ghrim", at = GHRIM, options = listOf("How is the Kingdom faring?", "Yes"))
        expectVarbit("misc_restotal_lowbits", 0)
        server("10 lumberjacks on 10,000 points: 7,812 maple logs in the bank") { player ->
            val bank = player.invMap.values.first { it.type.id == invs.bank.id }
            val logs = bank.objs.filterNotNull().filter { it.id == MAPLE_LOGS }.sumOf { it.count }
            assertEquals(10 * 160 * 10_000 / 2048, logs)
        }
    }

    @Test
    fun GameTestState.`a day pays the subjects and the approval drops`() = kingdom {
        setVarp("misc_kingdom_day", TODAY - 1)
        setVarbit("misc_coffers", 500_000)
        // No workers yet: the points accrue but nothing is gathered, so there is no collect prompt.
        talk("misc_advisor_ghrim", at = GHRIM, options = listOf("How is the Kingdom faring?"))
        // pay min(5 + 50,000, 50,000) = 50,000; floor(50,000*100/8333) = 600; 600*127/100 = 762.
        expectVarbit("misc_coffers", 450_000)
        expectVarbit("misc_restotal_lowbits", 762)
        // 127 - ceil((160 - 127)/15) = 124.
        expectVarbit("misc_approval", 124)
    }

    @Test
    fun GameTestState.`no visit for over 30 days pauses the kingdom`() = kingdom {
        setVarp("misc_kingdom_day", TODAY - 5)
        setVarp("misc_kingdom_visit", TODAY - 40)
        setVarbit("misc_coffers", 500_000)
        talk("misc_advisor_ghrim", at = GHRIM, options = listOf("How is the Kingdom faring?"))
        expectVarbit("misc_coffers", 500_000)
        expectVarbit("misc_approval", 127)
    }

    @Test
    fun GameTestState.`the worker buttons keep to ten subjects`() = kingdom {
        setVarbit("misc_points_mine", 9)
        talk("misc_advisor_ghrim", at = GHRIM, options = listOf("How is the Kingdom faring?"))
        ifButton("misc_both_manage:miscb_if_wood_up")
        expectVarbit("misc_points_wood", 1)
        ifButton("misc_both_manage:miscb_if_wood_up")
        expectVarbit("misc_points_wood", 1)
        ifButton("misc_both_manage:miscb_if_mining_down")
        expectVarbit("misc_points_mine", 8)
        ifButton("misc_both_manage:miscb_if_herbs_chooseflax")
        expectVarbit("misc_herbs_or_flax", 1)
    }

    @Test
    fun GameTestState.`raking the castle herb plot wins approval`() = kingdom {
        setVarbit("misc_approval", 64)
        setLevel("farming", 10)
        give("rake")
        locOp("misc_herb_multiloc", "Rake", near = HERB_PLOT, radius = 2)
        idle(16)
        expectVarbit("misc_herb_multivar", 3)
        expectVarbit("misc_approval", 67)
        expectCarrying("weeds", 3)
    }

    @Test
    fun GameTestState.`a gem for miner magnus is worth two`() = kingdom {
        setVarbit("misc_approval", 64)
        give("uncut_sapphire")
        useOnNpc("uncut_sapphire", "misc_miner", at = MAGNUS, expectDialogue = false)
        idle(2)
        expectNotCarrying("uncut_sapphire")
        expectVarbit("misc_approval", 66)
    }

    @Test
    fun GameTestState.`reaching 100 percent completes the fremennik hard task`() = kingdom {
        setVarbit("misc_approval", 125)
        give("uncut_sapphire")
        useOnNpc("uncut_sapphire", "misc_miner", at = MAGNUS, expectDialogue = false)
        idle(2)
        expectVarbit("misc_approval", 127)
        expectVarbit("fremennik_hard_count", 1)
    }

    private companion object {
        val TODAY: Int = LocalDate.now(ZoneOffset.UTC).toEpochDay().toInt()
        const val MAPLE_LOGS = 1517
        /** ThroneOfMiscellaniaPlaythroughTest's: Ghrim in the castle, 1_39_60_4_17. */
        val GHRIM = CoordGrid(39 * 64 + 4, 60 * 64 + 17, 1)
        /** npcs_members_infobox.toml: Miner Magnus at 0_39_60_30_53. */
        val MAGNUS = CoordGrid(39 * 64 + 30, 60 * 64 + 53, 0)
        /** Cache map: misc_herb_multiloc at 2526,3848. */
        val HERB_PLOT = CoordGrid(2526, 3848, 0)
    }
}
