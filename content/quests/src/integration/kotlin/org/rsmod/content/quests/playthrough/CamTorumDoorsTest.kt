package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.agility.GenericObstacles
import org.rsmod.map.CoordGrid

/**
 * Cam Torum's dwarf doors (skills/agility GenericObstacles: OSRS Wiki "Door (Cam Torum)", Squeeze-through) on the real
 * map with every live script: each door that opens onto a room is squeezed through from both sides and from both
 * tiles of its width, landing on the open tile across the doorway; Nahta's magic shop is walked to its owner from the
 * door; the door with wall behind it leaves the player where they were with a line; a guarded north door's guard
 * stops the player (Transcript:Guard (Cam Torum)), and each beard question costs a tenth of current Hitpoints. A stile
 * and a hole still land where the long-side rule always put them.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class CamTorumDoorsTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - every cam torum door is squeezed through both ways onto an open tile`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                for (door in DOORS) {
                    for ((from, to) in door.lanes()) {
                        standAt(from, teleport = true)
                        locOp(door.loc, OP, near = door.at, radius = 0)
                        expectNear(to, radius = 0, walkable = true)
                    }
                }
            }
        )
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    @Test
    fun GameTestState.`strict - nahta's shop is reached through its door, and left by it`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(SHOP_OUTSIDE, teleport = true)
                locOp(DOOR, OP, near = SHOP_DOOR, radius = 0)
                expectNear(SHOP_INSIDE, radius = 0, walkable = true)
                standAt(BY_NAHTA)
                standAt(SHOP_INSIDE)
                locOp(DOOR, OP, near = SHOP_DOOR, radius = 0)
                expectNear(SHOP_OUTSIDE, radius = 0, walkable = true)
            }
        )
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    @Test
    fun GameTestState.`strict - a door with wall behind it leaves the player where they were, with a line`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(BLIND_FRONT, teleport = true)
                locOp(DOOR, OP, near = BLIND_DOOR, radius = 0)
                expectMessage(GenericObstacles.DOOR_GOES_NOWHERE)
                expectNear(BLIND_FRONT, radius = 0, walkable = true)
            }
        )
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    @Test
    fun GameTestState.`strict - the guard stops a player at a north door, and each beard question hurts`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                // A test player starts at 1 Hitpoints, where a tenth rounds to nothing.
                setLevel("hitpoints", 50)
                var before = 0
                server("hitpoints before the guard") { before = it.hitpoints }
                worldNpc(GUARD, GUARD_AT)
                standAt(GUARDED_FRONT, teleport = true)
                locOp(
                    DOOR,
                    OP,
                    near = GUARDED_DOOR,
                    radius = 0,
                    options = listOf(BEARD, "If you insist...", "Okay, okay! I'm leaving."),
                    expectDialogue = true,
                )
                expectHeard("Why don't you ask me again?!")
                expectHeard("Ask me another question! I dare you!")
                expectNear(GUARDED_FRONT, radius = 0, walkable = true)
                // A tenth of current Hitpoints, rounded down, per question (Wiki "Guard (Cam Torum)").
                server("two beard questions cost a tenth each") {
                    val once = before - before / 10
                    val twice = once - once / 10
                    check(before >= 10 && it.hitpoints == twice) { "hitpoints $before -> ${it.hitpoints}, wanted $twice" }
                }
            }
        )
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    @Test
    fun GameTestState.`strict - a stile and a hole still cross along their long side`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                for (o in LONG_SIDE) {
                    standAt(o.from, teleport = true)
                    locOp(o.loc, o.op, near = o.at, radius = 0)
                    expectNear(o.to, radius = 0, walkable = true)
                }
            }
        )
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /** A 2-wide door at [at] (its south-west tile); [alongX]: 2x1 (through it north-south), else 1x2 (west-east). */
    private data class Door(val at: CoordGrid, val alongX: Boolean, val loc: String = DOOR) {
        /** (from, to) for both sides and both tiles of the width. */
        fun lanes(): List<Pair<CoordGrid, CoordGrid>> =
            (0..1).flatMap { i ->
                val a = if (alongX) at.translate(i, -1) else at.translate(-1, i)
                val b = if (alongX) at.translate(i, 1) else at.translate(1, i)
                listOf(a to b, b to a)
            }
    }

    /** A long-side obstacle, clicked from [from], lands on [to] (the rule before the dwarf doors, unchanged). */
    private data class LongSide(val loc: String, val op: String, val at: CoordGrid, val from: CoordGrid, val to: CoordGrid)

    private companion object {
        const val DOOR = "dungeonkit_imcando02_door01_2x1"
        const val TEUMO_DOOR = "vmq4_teumo_house_door"
        const val OP = "Squeeze-through"
        const val GUARD = "cam_torum_guard_2_west"
        const val BEARD = "Is it a dwarf with a really long beard?"

        private fun c(x: Int, z: Int, level: Int = 1) = CoordGrid(x, z, level)

        /** Every placed dwarf door with a room behind it (cache map; both tiles each side open). */
        val DOORS =
            listOf(
                Door(c(1403, 9557), alongX = true),
                Door(c(1403, 9566), alongX = true),
                Door(c(1415, 9553), alongX = false),
                Door(c(1415, 9569), alongX = false),
                Door(c(1431, 9555), alongX = false),
                Door(c(1431, 9567), alongX = false),
                Door(c(1448, 9555), alongX = false),
                Door(c(1464, 9553), alongX = false),
                Door(c(1464, 9569), alongX = false, loc = TEUMO_DOOR),
                Door(c(1479, 9553), alongX = false),
                Door(c(1479, 9569), alongX = false),
                // Cam Torum's basement.
                Door(c(1430, 9585, 0), alongX = false),
            )

        /** Nahta's magic shop (1421-1430 x 9565-9570): its east door, the tiles either side, and the tile by Nahta. */
        val SHOP_DOOR = c(1431, 9567)
        val SHOP_OUTSIDE = c(1432, 9567)
        val SHOP_INSIDE = c(1430, 9567)
        val BY_NAHTA = c(1425, 9568)

        /** The door at 1465,9582: wall on both tiles behind it. */
        val BLIND_DOOR = c(1465, 9582)
        val BLIND_FRONT = c(1465, 9581)

        /** The guarded building's door at 1426,9588 (north of Cam Torum) and the street guard nearest it. */
        val GUARDED_DOOR = c(1426, 9588)
        val GUARDED_FRONT = c(1426, 9587)
        val GUARD_AT = c(1437, 9593)

        val LONG_SIDE =
            listOf(
                // Fred's farm stile (1x2 on z): south <-> north.
                LongSide("qip_sheep_shearer_fullstyle", "Climb-over", c(3197, 3276, 0), c(3197, 3275, 0), c(3197, 3278, 0)),
                // The Lost Tribe cave's hole (1x3 on z): south -> north.
                LongSide("lost_tribe_hole_2", "Squeeze-through", c(3224, 9601, 0), c(3224, 9600, 0), c(3224, 9604, 0)),
            )
    }
}
