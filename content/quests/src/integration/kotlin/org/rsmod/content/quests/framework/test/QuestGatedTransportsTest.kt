package org.rsmod.content.quests.framework.test

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.content.generic.locs.transports.TransportQuests
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.TransportQuestGatesScript
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

/**
 * The quest gates of generic-locs' `loc_transports_gated.tsv`, read through [TransportQuests] (which
 * [TransportQuestGatesScript] fills from [BuiltQuests]):
 * - `quest:` Regicide's Huge Gate into Arandar (`overpass_gate_right` Enter, 2386,3335 ->
 *   2386,3333): Shortest Path needs Regicide. The way out (2386,3333 -> 2386,3335) is free:
 *   Arandar.wiki, "Prior to completion, the huge gate is a one-way exit".
 * - `stage:` the Burgh de Rott low fence (`burgh_agility_shortcut_fence` Jump-over, 3474,3221 ->
 *   3473,3221; 25 Agility): Shortest Path's `1990>39`, In Aid of the Myreque's own progress varbit.
 * And every quest the file names is one the script registers (an unregistered one never passes).
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestGatedTransportsTest {
    @Test
    fun GameTestState.`the huge gate into arandar needs regicide complete`() =
        runGameTest(TransportFallback::class, TransportQuestGatesScript::class) {
            val regicide = quest("Regicide")
            setUp(GATE_FROM, GATE_TO)
            player.setQuestState(regicide, 0)
            assertRefused("overpass_gate_right", "Enter", GATE_FROM)
            player.setQuestState(regicide, regicide.complete - 1)
            assertRefused("overpass_gate_right", "Enter", GATE_FROM)
            player.setQuestState(regicide, regicide.complete)
            assertMoves("overpass_gate_right", "Enter", GATE_FROM, GATE_TO)
        }

    @Test
    fun GameTestState.`the huge gate lets you out of arandar before regicide`() =
        runGameTest(TransportFallback::class, TransportQuestGatesScript::class) {
            setUp(GATE_TO, GATE_FROM)
            player.setQuestState(quest("Regicide"), 0)
            assertMoves("overpass_gate_right", "Enter", GATE_TO, GATE_FROM)
        }

    @Test
    fun GameTestState.`the burgh de rott fence needs in aid of the myreque past stage 39`() =
        runGameTest(TransportFallback::class, TransportQuestGatesScript::class) {
            val myreque = quest("In Aid of the Myreque")
            setUp(FENCE_FROM, FENCE_TO)
            player.setBaseLevel(stats.agility, 25)
            player.setCurrentLevel(stats.agility, 25)
            player.setQuestState(myreque, 39)
            assertRefused("burgh_agility_shortcut_fence", "Jump-over", FENCE_FROM)
            player.setQuestState(myreque, 40)
            assertMoves("burgh_agility_shortcut_fence", "Jump-over", FENCE_FROM, FENCE_TO)
        }

    /** The Abyss's rifts to altars behind a quest: Shortest Path needs Lost City (cosmic) and Troll Stronghold (law). */
    @Test
    fun GameTestState.`the abyss's cosmic and law rifts need their quests`() =
        runGameTest(TransportFallback::class, TransportQuestGatesScript::class) {
            for ((rift, needed, way) in
                listOf(
                    Triple("abyss_exit_to_cosmic", "Lost City", COSMIC),
                    Triple("abyss_exit_to_law", "Troll Stronghold", LAW),
                )) {
                val (from, to) = way
                setUp(from, to)
                player.setQuestState(quest(needed), quest(needed).complete - 1)
                assertRefused(rift, "Exit-through", from)
                player.setQuestState(quest(needed), quest(needed).complete)
                assertMoves(rift, "Exit-through", from, to)
            }
        }

    @Test
    fun GameTestState.`every quest the gated transports name is registered`() =
        runGameTest(TransportQuestGatesScript::class) {
            val text =
                checkNotNull(javaClass.classLoader.getResourceAsStream(GATED)) { "$GATED not found" }
                    .bufferedReader()
                    .use { it.readText() }
            val names =
                text.lines()
                    .filter { it.isNotBlank() && !it.startsWith("#") }
                    .flatMap { it.split('\t').getOrNull(11).orEmpty().split(';') }
                    .mapNotNull { clause ->
                        when {
                            clause.startsWith("quest:") -> clause.removePrefix("quest:")
                            clause.startsWith("stage:") -> clause.removePrefix("stage:").split('=', '<', '>').first()
                            else -> null
                        }
                    }
                    .toSet()
            assertTrue(names.isNotEmpty()) { "no quest gates read from $GATED" }
            val missing = names.filterNot { TransportQuests.isRegistered(it) }
            assertTrue(missing.isEmpty()) { "quests the gated transports need but nobody registers: $missing" }
        }

    private fun quest(name: String): QuestDef = BuiltQuests.all.first { it.name == name }

    private fun GameTestScope.setUp(from: CoordGrid, to: CoordGrid) {
        allocZoneCollision(from)
        allocZoneCollision(from.translateX(1))
        allocZoneCollision(to)
    }

    /** Places [name] one tile east of [from] (the row's origin) and uses [op] from [from]. */
    private fun GameTestScope.use(name: String, op: String, from: CoordGrid) {
        val type = findLocTypes { it.internalName == name }.first()
        val slot = type.op.indexOfFirst { it.equals(op, ignoreCase = true) } + 1
        check(slot in 1..3) { "$name has no '$op' op (ops=${type.op.toList()})" }
        val at = from.translateX(1)
        val loc =
            findLocs(at).firstOrNull { it.id == type.id }?.let { BoundLocInfo(it, type) }
                ?: placeMapLoc(at, type, LocShape.CentrepieceStraight, LocAngle.West)
        player.teleport(from)
        when (slot) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            else -> player.opLoc3(loc)
        }
    }

    private fun GameTestScope.assertMoves(name: String, op: String, from: CoordGrid, to: CoordGrid) {
        use(name, op, from)
        advanceUntil({ player.coords == to }, timeoutTicks = 10) { "$name '$op' from $from: at ${player.coords}, not $to" }
    }

    private fun GameTestScope.assertRefused(name: String, op: String, from: CoordGrid) {
        use(name, op, from)
        advance(ticks = 6)
        assertEquals(from, player.coords, "$name '$op' moved the player before its quest gate held")
    }

    private companion object {
        const val GATED = "org/rsmod/content/generic/locs/transports/loc_transports_gated.tsv"
        val GATE_FROM = CoordGrid(2386, 3335, 0)
        val GATE_TO = CoordGrid(2386, 3333, 0)
        val FENCE_FROM = CoordGrid(3474, 3221, 0)
        val FENCE_TO = CoordGrid(3473, 3221, 0)
        val COSMIC = CoordGrid(3028, 4837, 0) to CoordGrid(2142, 4836, 0)
        val LAW = CoordGrid(3049, 4839, 0) to CoordGrid(2464, 4826, 0)
    }
}
