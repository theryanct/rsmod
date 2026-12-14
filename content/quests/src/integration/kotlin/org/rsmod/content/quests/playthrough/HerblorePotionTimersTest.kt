package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.content.skills.herblore.HerbloreMixes
import org.rsmod.game.type.varbit.VarBitType

/**
 * The client buff-bar timer varbits of the divine and prayer regeneration potions (backlog #902
 * part c). Units from the client scripts (Joshua-F/osrs-dumps `[proc,buff_bar_get_value]`,
 * `[proc,buff_bar_time_to_cycles]`, the buff structs' `param_1277` 4): the divine
 * `divine*_potion_time` varbits count ticks, `prayer_regeneration_potion_timer` counts 12-tick
 * restores. Durations from the OSRS Wiki: divine 5 minutes (500 ticks); prayer regeneration 66
 * points, one every 12 ticks. The potions are given: drinking is under test, not making them.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HerblorePotionTimersTest {
    private fun GameTestState.run(block: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, Herblore::class, HerbloreMixes::class) {
                completeOtherQuest(DRUIDIC_RITUAL)
                block()
            }
        )

    private fun GameTestState.varbit(name: String): VarBitType =
        cacheTypes.varbits.getValue(PlaythroughNames.varbit(name))

    /**
     * Drinks [potion] (a 4-dose obj) and checks [timer] then reads [full] less at most the ticks
     * since the drink (the timer counts from the drink tick); returns the value and its map clock.
     */
    private fun PlaythroughBuilder.drinkSets(
        potion: String,
        timer: VarBitType,
        full: Int,
        unitTicks: Int,
        read: (Int, Int) -> Unit,
    ) {
        var before = 0
        idle(3) // the drink delay of the dose before
        server("$potion: clock before") { p -> before = p.currentMapClock }
        heldOp("4dose$potion", "Drink")
        expectCarrying("3dose$potion")
        server("$potion: timer set") { p ->
            val value = p.vars[timer]
            val units = (p.currentMapClock - before) / unitTicks + 1
            assertTrue(
                value in (full - units)..full,
                "$potion: ${timer.internalName} = $value, expected $full less at most $units",
            )
            read(value, p.currentMapClock)
        }
    }

    @Test
    fun GameTestState.`each divine potion sets its own tick timer varbit to 500 and counts it down`() {
        val potions =
            listOf(
                "divineattack" to "divineattack_potion_time",
                "divinestrength" to "divinestrength_potion_time",
                "divinedefence" to "divinedefence_potion_time",
                "divinerange" to "divinerange_potion_time",
                "divinemagic" to "divinemagic_potion_time",
                "divinecombat" to "divinecombat_potion_time",
                "divinebastion" to "divinebastion_potion_time",
                "divinebattlemage" to "divinebattlemage_potion_time",
            )
        run {
            setLevel("hitpoints", 99) // 10 Hitpoints a drink: 8 drinks leave 19
            for ((potion, name) in potions) {
                give("4dose$potion")
                val timer = varbit(name)
                var value = 0
                var clock = 0
                drinkSets(potion, timer, 500, 1) { v, c ->
                    value = v
                    clock = c
                }
                idle(20)
                server("$potion: one a tick") { p ->
                    val ticks = p.currentMapClock - clock
                    assertEquals(value - ticks, p.vars[timer], "$name after $ticks ticks")
                }
            }
            idle(510)
            server("all expired") { p ->
                for ((_, name) in potions) assertEquals(0, p.vars[varbit(name)], "$name after 5 minutes")
            }
        }
    }

    @Test
    fun GameTestState.`a divine super combat sets only its own timer, cleared when the boost ends`() {
        val combat = varbit("divinecombat_potion_time")
        val others =
            listOf("divineattack_potion_time", "divinestrength_potion_time", "divinedefence_potion_time")
        run {
            setLevel("hitpoints", 99)
            setLevel("attack", 99)
            give("4dosedivinecombat")
            drinkSets("divinecombat", combat, 500, 1) { _, _ -> }
            server("only the combat timer") { p ->
                for (name in others) assertEquals(0, p.vars[varbit(name)], name)
            }
            idle(510)
            server("cleared with the boost") { p ->
                assertEquals(0, p.vars[combat], "divinecombat_potion_time after 5 minutes")
                assertEquals(99, p.stat(stats.attack), "attack back to base")
            }
        }
    }

    @Test
    fun GameTestState.`prayer regeneration sets its 12-tick timer varbit to 66 and counts it down`() {
        val timer = varbit("prayer_regeneration_potion_timer")
        run {
            setLevel("prayer", 99)
            server("drain prayer") { p -> p.statSub(stats.prayer, 90, 0) }
            give("4dose1prayer_regeneration")
            var value = 0
            var clock = 0
            drinkSets("1prayer_regeneration", timer, 66, 12) { v, c ->
                value = v
                clock = c
            }
            idle(120)
            server("one a restore") { p ->
                val ticks = p.currentMapClock - clock
                val dropped = value - p.vars[timer]
                assertTrue(dropped in ticks / 12..ticks / 12 + 1, "dropped $dropped in $ticks ticks")
            }
            idle(800)
            server("expired") { p -> assertEquals(0, p.vars[timer], "timer after 66 restores") }
        }
    }
}
