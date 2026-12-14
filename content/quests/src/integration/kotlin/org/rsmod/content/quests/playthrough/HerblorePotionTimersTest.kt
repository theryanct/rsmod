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
import org.rsmod.game.entity.Player

/**
 * The client buff-bar timer varbits of the divine and prayer regeneration potions (backlog #902
 * part c). Units from the client scripts (Joshua-F/osrs-dumps `[proc,buff_bar_get_value]`,
 * `[proc,buff_bar_time_to_cycles]`, the buff structs' `param_1277` 4): the divine
 * `divine*_potion_time` varbits count ticks, `prayer_regeneration_potion_timer` counts 12-tick
 * restores. Durations from the OSRS Wiki: divine 5 minutes (500 ticks); prayer regeneration 66
 * points, one every 12 ticks. The potions are given: drinking is under test, not making them.
 * Slack: a few ticks pass between the drink and the first read (the drink's own delay).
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

    /** [player]'s value of the varbit [name] (resolved while the playthrough runs). */
    private fun GameTestState.read(player: Player, name: String): Int =
        player.vars[cacheTypes.varbits.getValue(PlaythroughNames.varbit(name))]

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
                idle(3) // the drink delay of the dose before
                heldOp("4dose$potion", "Drink")
                expectCarrying("3dose$potion")
                var first = 0
                server("$potion: timer set") { p ->
                    first = read(p, name)
                    assertTrue(first in 495..500, "$name = $first right after the drink, expected 500")
                }
                // The server step's own tick and 20 idle ticks: 21 ticks.
                idle(20)
                server("$potion: one a tick") { p ->
                    val dropped = first - read(p, name)
                    assertTrue(dropped in 20..22, "$name dropped $dropped in 21 ticks")
                }
            }
            idle(510)
            server("all expired") { p ->
                for ((_, name) in potions) assertEquals(0, read(p, name), "$name after 5 minutes")
            }
        }
    }

    @Test
    fun GameTestState.`a divine super combat sets only its own timer, cleared when the boost ends`() {
        val others =
            listOf("divineattack_potion_time", "divinestrength_potion_time", "divinedefence_potion_time")
        run {
            setLevel("hitpoints", 99)
            setLevel("attack", 99)
            give("4dosedivinecombat")
            heldOp("4dosedivinecombat", "Drink")
            expectCarrying("3dosedivinecombat")
            server("only the combat timer") { p ->
                val combat = read(p, "divinecombat_potion_time")
                assertTrue(combat in 495..500, "divinecombat_potion_time = $combat, expected 500")
                for (name in others) assertEquals(0, read(p, name), name)
            }
            idle(510)
            server("cleared with the boost") { p ->
                assertEquals(0, read(p, "divinecombat_potion_time"), "divinecombat_potion_time after 5 minutes")
                assertEquals(99, p.stat(stats.attack), "attack back to base")
            }
        }
    }

    @Test
    fun GameTestState.`prayer regeneration sets its 12-tick timer varbit to 66 and counts it down`() {
        val name = "prayer_regeneration_potion_timer"
        run {
            setLevel("prayer", 99)
            server("drain prayer") { p -> p.statSub(stats.prayer, 90, 0) }
            give("4dose1prayer_regeneration")
            heldOp("4dose1prayer_regeneration", "Drink")
            expectCarrying("3dose1prayer_regeneration")
            var first = 0
            server("timer set") { p ->
                first = read(p, name)
                assertTrue(first in 65..66, "$name = $first right after the drink, expected 66")
            }
            // The server step's own tick and 120 idle ticks: 121 ticks, ten 12-tick units.
            idle(120)
            server("one a restore") { p ->
                val dropped = first - read(p, name)
                assertTrue(dropped in 9..11, "$name dropped $dropped in 121 ticks")
            }
            idle(800)
            server("expired") { p -> assertEquals(0, read(p, name), "$name after 66 restores") }
        }
    }
}
