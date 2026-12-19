package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI.Companion.MONKEY_MADNESS_I
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The bamboo gate into Marim (Ape Atoll), walked on the real map: whoever it lets through must come out
 * on the path behind it, both ways (theryanct/rsmod-backlog#1328: they ended up inside the fence).
 */
@Execution(ExecutionMode.SAME_THREAD)
class MarimGateTest {
    @Test
    fun GameTestState.`holding a greegree during monkey madness i`() =
        walking(MonkeyMadnessI.DISGUISED) {
            give(GREEGREE)
            heldOp(GREEGREE, "Hold")
            inAndOutByBothHalves()
        }

    @Test
    fun GameTestState.`with monkey madness i finished`() = walking(MonkeyMadnessI.COMPLETE) { inAndOutByBothHalves() }

    @Test
    fun GameTestState.`walking out without a greegree`() =
        walking(MonkeyMadnessI.ATOLL) {
            for (half in HALVES) {
                standAt(GARKOR_SIDE, teleport = true)
                out(half)
            }
        }

    /** With the greegree in the backpack the gate jails you; from the cell you walk into the village, then home. */
    @Test
    fun GameTestState.`jailed with the greegree in the backpack, then into the village and home`() =
        walking(MonkeyMadnessI.ATOLL) {
            give(GREEGREE)
            standAt(DOCK, teleport = true)
            locOp(HALVES.first(), "Open", near = GATE, radius = 3, side = Side.South)
            expectNear(JAIL_CELL, radius = 2, walkable = true)
            expectCarrying(GREEGREE)
            locOp("mm_jail_door", "Pick-lock", near = JAIL_CELL, radius = 4)
            heldOp(GREEGREE, "Hold")
            standAt(GARKOR_SIDE)
            expectNear(GARKOR_SIDE, radius = 0, walkable = true)
            idle(20) // A new world's clock starts near 0, which reads as "in combat a moment ago".
            ifButton("magic_spellbook:teleport_home_standard")
            idle(30)
            expectNear(CoordGrid(3221, 3218, 0), radius = 1)
        }

    /** Saves from when the gate left players inside the fence. */
    @Test
    fun GameTestState.`a player who logs in inside the fence stands before the gate`() =
        walking(MonkeyMadnessI.COMPLETE) {
            for (x in 2718..2722) {
                expectLoginRelocation(x..x, 2766..2766, BEFORE_GATE, "a save from inside the fence", level = 0)
                standAt(CoordGrid(x, 2766, 0), teleport = true)
                relog()
                expectNear(BEFORE_GATE, radius = 0, walkable = true)
            }
            standAt(DOCK)
            expectNear(DOCK, radius = 0, walkable = true)
        }

    private fun PlaythroughBuilder.inAndOutByBothHalves() {
        for (half in HALVES) {
            standAt(DOCK, teleport = true) // Lumdo's boat.
            locOp(half, "Open", near = GATE, radius = 3, side = Side.South)
            server("behind the gate") { player -> check(player.coords in INSIDE) { "$half: at ${player.coords}, not behind the gate" } }
            standAt(GARKOR_SIDE)
            out(half)
        }
    }

    private fun PlaythroughBuilder.out(half: String) {
        locOp(half, "Open", near = GATE, radius = 3, side = Side.North)
        server("before the gate") { player -> check(player.coords in OUTSIDE) { "$half: at ${player.coords}, not before the gate" } }
        standAt(DOCK)
        expectNear(DOCK, radius = 0, walkable = true)
    }

    /** Monkey Madness I at [stage], with every walk and click on the real map. */
    private fun GameTestState.walking(stage: Int, block: PlaythroughBuilder.() -> Unit) {
        PlaythroughMode.reset()
        PlaythroughMode.strict = true
        try {
            runPlaythrough(
                playthrough(MONKEY_MADNESS_I, MonkeyMadnessI::class, homeTeleport()) {
                    forceState(stage)
                    block()
                }
            )
        } finally {
            PlaythroughMode.reset() // Also the shared counters: StrictWalkCorsairDeckTest reads them.
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun homeTeleport(): KClass<out PluginScript> =
        (Class.forName("org.rsmod.content.skills.magic.teleports.HomeTeleportScript") as Class<out PluginScript>).kotlin

    private companion object {
        const val GREEGREE = "mm_monkey_greegree_for_normal_monkey"
        val HALVES = listOf("mm_bamboo_largedoor", "mm_bamboo_largedoor_left")
        val GATE = CoordGrid(2720, 2766, 0)
        val BEFORE_GATE = CoordGrid(2720, 2765, 0)
        val OUTSIDE = listOf(BEFORE_GATE, CoordGrid(2721, 2765, 0))
        val INSIDE = listOf(CoordGrid(2720, 2767, 0), CoordGrid(2721, 2767, 0))

        /** Where Lumdo lands you, the cell, and the path beside Garkor (2805,2762). */
        val DOCK = CoordGrid(2801, 2706, 0)
        val JAIL_CELL = CoordGrid(2771, 2793, 0)
        val GARKOR_SIDE = CoordGrid(2805, 2761, 0)
    }
}
