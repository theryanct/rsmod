package org.rsmod.content.generic.food

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj

/**
 * Wiki "Hunter meat": a hunter meat heals "an initial amount before doing so again after 7 ticks"; "If a second hunter
 * meat is eaten before the second heal occurs, the pending second heal will be cancelled and replaced with the newest
 * second heal. The second heal will not be cancelled when eating any other type of food". Wiki "Cooked dashing kebbit":
 * "The secondary heal also restores 10 points of run energy." A player who logs out before it lands doesn't get it.
 * Eaten by the inventory op ([Eating]).
 */
class HunterMeatsTest {
    @Test
    fun GameTestState.`a sunlight antelope heals 12, then 9 seven ticks after the bite`() =
        runGameTest(Eating::class) {
            low()
            val bite = eat("antelopesun_cooked")
            assertEquals(LOW + 12, player.hitpoints) { "the first heal" }
            advanceTo(bite + HunterMeats.DELAY - 1)
            assertEquals(LOW + 12, player.hitpoints) { "the second heal came before 7 ticks" }
            advanceTo(bite + HunterMeats.DELAY + 1)
            assertEquals(LOW + 12 + 9, player.hitpoints) { "the second heal" }
            advance(ticks = HunterMeats.DELAY * 2)
            assertEquals(LOW + 12 + 9, player.hitpoints) { "a second heal came twice" }
        }

    @Test
    fun GameTestState.`every hunter meat's second heal is its Wiki number`() =
        runGameTest(Eating::class) {
            for ((meat, second) in HunterMeats.second) {
                low()
                eat(meat)
                val first = player.hitpoints - LOW
                advance(ticks = HunterMeats.DELAY + 1)
                assertEquals(LOW + first + second.heal, player.hitpoints) { "$meat: ${first}+${second.heal}" }
            }
            assertEquals(WIKI, HunterMeats.second.mapValues { it.value.heal }) { "the Wiki's second heals" }
        }

    @Test
    fun GameTestState.`a newer hunter meat replaces the pending second heal`() =
        runGameTest(Eating::class) {
            low()
            // A kyatt (9, then 8), then a larupia (6, then 5) before the kyatt's second heal: only the larupia's lands.
            eat("kyatt_cooked")
            eat("larupia_cooked")
            assertEquals(LOW + 9 + 6, player.hitpoints) { "the two first heals" }
            advance(ticks = HunterMeats.DELAY + 1)
            assertEquals(LOW + 9 + 6 + 5, player.hitpoints) { "the larupia's second heal alone" }
        }

    @Test
    fun GameTestState.`other food leaves the pending second heal alone`() =
        runGameTest(Eating::class) {
            low()
            // The shark's bite is 5 ticks after the graahk's (8, then 6), before its second heal.
            val bite = eat("graahk_cooked")
            val shark = eat("shark")
            assertTrue(shark < bite + HunterMeats.DELAY) { "the shark came after the second heal" }
            advance(ticks = HunterMeats.DELAY + 1)
            assertEquals(LOW + 8 + 20 + 6, player.hitpoints) { "the graahk's second heal after the shark" }
        }

    @Test
    fun GameTestState.`the dashing kebbit's second heal gives 10 run energy`() =
        runGameTest(Eating::class) {
            low()
            player.runEnergy = 0
            val bite = eat("dashingkebbit_cooked")
            advanceTo(bite + HunterMeats.DELAY - 1)
            val before = player.runEnergy
            advanceTo(bite + HunterMeats.DELAY + 1)
            assertEquals(LOW + 13 + 10, player.hitpoints) { "13, then 10" }
            // 10 of 100 run energy, beside the two ticks' own recovery (15 + agility/10 each, under 2 * RECOVERY).
            val gain = player.runEnergy - before
            val tenth = constants.run_max_energy / 10
            assertTrue(gain in tenth..tenth + 2 * RECOVERY) { "run energy gained on the second heal: $gain, not $tenth" }
        }

    @Test
    fun GameTestState.`many players' second heals land on the same tick`() =
        runGameTest(Eating::class) {
            val meat = objTypes.values.first { it.internalName == "kyatt_cooked" }
            val op = meat.iop.indexOfFirst { it.equals("Eat", ignoreCase = true) } + 1
            val players = listOf(player) + (1 until CROWD).map { registerPlayer(player.coords.translate(it % 8, it / 8)) }
            for (p in players) {
                p.setBaseLevel(stats.hitpoints, 99)
                p.setCurrentLevel(stats.hitpoints, LOW)
                p.inv[0] = InvObj(meat)
            }
            advance(ticks = 1)
            // All bite on one tick: all second heals are due on one tick.
            for (p in players) p.withProtectedAccess { if (op == 1) opHeld1(0) else opHeld2(0) }
            advance(ticks = HunterMeats.DELAY + 2)
            val wrong = players.filter { it.hitpoints != LOW + 9 + 8 }.map { it.hitpoints }
            assertTrue(wrong.isEmpty()) { "${wrong.size} of $CROWD without both heals: $wrong" }
        }

    @Test
    fun GameTestState.`a second heal pending at logout never lands`() =
        runGameTest(Eating::class) {
            low()
            eat("antelopemoon_cooked")
            val after = player.hitpoints
            assertEquals(LOW + 14, after) { "the first heal" }
            relog()
            advance(ticks = HunterMeats.DELAY * 2)
            assertEquals(after, player.hitpoints) { "the second heal landed after the logout" }
        }

    private fun GameTestScope.low() {
        player.setBaseLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.hitpoints, LOW)
    }

    private fun GameTestScope.advanceTo(cycle: Int) {
        while (mapClock.cycle < cycle) advance(ticks = 1)
    }

    /** Eats [name] from the first slot by its inventory op; the map cycle of the bite. */
    private fun GameTestScope.eat(name: String): Int {
        val food = objTypes.values.first { it.internalName == name }
        val op = food.iop.indexOfFirst { it.equals("Eat", ignoreCase = true) } + 1
        assertTrue(op > 0) { "$name has no Eat op: ${food.iop.toList()}" }
        player.inv[0] = InvObj(food)
        // Eating refuses while the player's clock is below 0, as it is before the first tick.
        advance(ticks = 1)
        val bite = mapClock.cycle
        player.withProtectedAccess {
            when (op) {
                1 -> opHeld1(0)
                2 -> opHeld2(0)
                3 -> opHeld3(0)
                4 -> opHeld4(0)
                else -> opHeld5(0)
            }
        }
        assertEquals(null, player.inv[0]) { "the $name wasn't eaten" }
        // Past the 3-tick eat delay before the next bite.
        advance(ticks = 3)
        return bite
    }

    private companion object {
        const val LOW = 10
        /** Players whose second heals land on one tick. */
        const val CROWD = 24
        /** The most a tick's own run energy recovery gives (PlayerRunUpdateProcessor: 15 + agility/10, no graceful). */
        const val RECOVERY = 25
        /** Wiki "Food/All food" notes (rsmod-backlog#1546): the second number of each. */
        val WIKI =
            mapOf(
                "antelopesun_cooked" to 9, "antelopemoon_cooked" to 12, "dashingkebbit_cooked" to 10, "fennecfox_cooked" to 8,
                "kyatt_cooked" to 8, "graahk_cooked" to 6, "barbkebbit_cooked" to 5, "larupia_cooked" to 5,
                "wildkebbit_cooked" to 4,
            )
    }
}
