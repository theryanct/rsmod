package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Keys
import org.rsmod.content.quests.dragonslayer2.Ds2Maze
import org.rsmod.map.CoordGrid

/**
 * Dragon Slayer II's saved number after a key piece: 125 + the pieces found, never lower than it was. Saves hold these
 * numbers, so they are written out here and don't come from our constants.
 *
 * The maze's plinth gives the last piece each time, the others are set as found before it: every mix of the other three,
 * so 1 to 4 pieces. None found can't happen here: a piece is always marked as found before they are counted.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2KeyPiecesTest {
    @Test
    fun GameTestState.`each piece saves 125 plus the pieces found`() =
        atThePlinth {
            for (others in MIXES) takePiece(others, before = 125 + others.size, after = 126 + others.size)
        }

    @Test
    fun GameTestState.`a number that lags behind catches up`() =
        atThePlinth {
            for (others in MIXES) takePiece(others, before = 125, after = 126 + others.size)
        }

    @Test
    fun GameTestState.`a higher number stays`() =
        atThePlinth {
            for (higher in 127..129) takePiece(emptyList(), before = higher, after = higher)
            takePiece(OTHERS, before = 130, after = 130)
            // After the forge (135 on, the remade key owned) the plinth gives no piece. A destroyed key at 135 opens the
            // pieces again: Ds2LostKeyItemsTest.
            for (later in listOf(135, 170)) {
                setVarbit("ds2_karam", 0)
                setVarbit("ds2", later)
                emptyInventory()
                give(DRAGON_KEY)
                locOp("ds2_maze_plinth_middle", "Take-from", near = Ds2Maze.CENTRE_PLINTH)
                expectMessage("The plinth is empty.")
                expectNotCarrying("dragonkin_key_karam")
                expectVarbit("ds2_karam", 0)
                expectState(later)
            }
        }

    /** An old save that owns the piece below 20: no second piece, but it is counted, so the quest goes on. */
    @Test
    fun GameTestState.`a piece already owned is counted and no second one is given`() =
        atThePlinth {
            emptyInventory()
            setVarbit("ds2_karam", 0)
            give("dragonkin_key_karam")
            locOp("ds2_maze_plinth_middle", "Take-from", near = Ds2Maze.CENTRE_PLINTH)
            expectMessage("You already have this key piece.")
            expectVarbit("ds2_karam", 20)
            expectState(126)
            onePiece("dragonkin_key_karam")
        }

    /** A full inventory: the piece stays on the plinth (never on the ground), then with room it is taken. */
    @Test
    fun GameTestState.`a full inventory leaves the piece on the plinth`() =
        atThePlinth {
            emptyInventory()
            setVarbit("ds2_karam", 0)
            give("lobster", 28)
            locOp("ds2_maze_plinth_middle", "Take-from", near = Ds2Maze.CENTRE_PLINTH)
            expectMessage(NO_ROOM)
            expectNotCarrying("dragonkin_key_karam")
            expectNotOnFloor("dragonkin_key_karam", near = Ds2Maze.CENTRE_PLINTH)
            expectVarbit("ds2_karam", 0)
            expectState(125)
            server("room for the piece") { it.inv[27] = null }
            locOp("ds2_maze_plinth_middle", "Take-from", near = Ds2Maze.CENTRE_PLINTH)
            expectCarrying("dragonkin_key_karam")
            expectState(126)
        }

    /** The way back to a lost piece: not into a full inventory, and not after the forge has used the pieces. */
    @Test
    fun GameTestState.`a lost piece comes back only with room and only before the forge`() =
        atThePlinth {
            emptyInventory()
            setVarbit("ds2_karam", 20)
            setVarbit("ds2", 126)
            give("lobster", 28)
            locOp("ds2_maze_plinth_middle", "Activate", near = Ds2Maze.CENTRE_PLINTH)
            expectMessage(NO_ROOM)
            expectNotCarrying("dragonkin_key_karam")
            expectNotOnFloor("dragonkin_key_karam", near = Ds2Maze.CENTRE_PLINTH)
            // Still by the plinth (not sent to the entrance).
            expectNear(Ds2Maze.CENTRE_PLINTH, radius = 2)
            server("room for the piece") { it.inv[27] = null }
            locOp("ds2_maze_plinth_middle", "Activate", near = Ds2Maze.CENTRE_PLINTH)
            expectMessage("You recover the dragon key piece from the plinth.")
            onePiece("dragonkin_key_karam")
            // After the forge (135, the remade key owned) the plinth is only the way out.
            emptyInventory()
            give(DRAGON_KEY)
            setVarbit("ds2", 135)
            standAt(Ds2Maze.BY_CENTRE, teleport = true)
            locOp("ds2_maze_plinth_middle", "Activate", near = Ds2Maze.CENTRE_PLINTH)
            expectNotCarrying("dragonkin_key_karam")
            expectNear(Ds2Maze.INSIDE, radius = 2, walkable = true)
        }

    /** Camorra's tomb: one piece, counted if owned, none into a full inventory, none after the forge. */
    @Test
    fun GameTestState.`camorra's tomb gives one piece with room and none after the forge`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *DragonSlayerIIPlaythroughTest.PIECE_SCRIPTS) {
                setVarbit("ds2", 125)
                setVarbit("ds2_zeah", 30)
                give("torch_lit")
                standAt(IN_CAMORRAS_DOORS, teleport = true)
                give("lobster", 27)
                locOp("ds2_tombstone_camorra", "Search", near = DragonSlayerIIPlaythroughTest.TOMB)
                expectMessage(NO_ROOM)
                expectNotCarrying("dragonkin_key_zeah")
                expectNotOnFloor("dragonkin_key_zeah", near = DragonSlayerIIPlaythroughTest.TOMB)
                expectState(125)
                server("room for the piece") { it.inv[27] = null }
                // The box closed at once: the piece is counted all the same.
                locOp("ds2_tombstone_camorra", "Search", near = DragonSlayerIIPlaythroughTest.TOMB, expectDialogue = true, closeAt = CloseAt.AfterPages(0))
                expectCarrying("dragonkin_key_zeah")
                expectVarbit("ds2_zeah", 35)
                expectState(126)
                locOp("ds2_tombstone_camorra", "Search", near = DragonSlayerIIPlaythroughTest.TOMB)
                expectMessage("You find nothing else in the tomb.")
                onePiece("dragonkin_key_zeah")
                // An old save that owns it below 35 is counted.
                setVarbit("ds2_zeah", 30)
                setVarbit("ds2", 125)
                locOp("ds2_tombstone_camorra", "Search", near = DragonSlayerIIPlaythroughTest.TOMB)
                expectVarbit("ds2_zeah", 35)
                expectState(126)
                onePiece("dragonkin_key_zeah")
                // After the forge (the remade key owned): nothing.
                emptyInventory()
                give(DRAGON_KEY)
                setVarbit("ds2", 135)
                locOp("ds2_tombstone_camorra", "Search", near = DragonSlayerIIPlaythroughTest.TOMB)
                expectMessage("You find nothing else in the tomb.")
                expectNotCarrying("dragonkin_key_zeah")
            }
        )

    /** Tristan's spot: one piece, counted if owned, none into a full inventory, none after the forge. */
    @Test
    fun GameTestState.`tristan's spot gives one piece with room and none after the forge`() =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *DragonSlayerIIPlaythroughTest.PIECE_SCRIPTS) {
                setVarbit("ds2", 125)
                setVarbit("ds2_mory", Ds2Keys.ORB)
                setVarbit("ds2_mory_coord", 1)
                standAt(Ds2Keys.DIG_SPOTS[0], teleport = true)
                give("spade")
                give("lobster", 27)
                heldOp("spade", "Dig")
                expectMessage(NO_ROOM)
                expectNotCarrying("dragonkin_key_mory")
                expectNotOnFloor("dragonkin_key_mory", near = Ds2Keys.DIG_SPOTS[0])
                expectState(125)
                server("room for the piece") { it.inv[27] = null }
                heldOp("spade", "Dig")
                expectCarrying("dragonkin_key_mory")
                expectState(126)
                heldOp("spade", "Dig")
                onePiece("dragonkin_key_mory")
                // An old save that owns it at the orb's stage is counted.
                setVarbit("ds2_mory", Ds2Keys.ORB)
                setVarbit("ds2", 125)
                heldOp("spade", "Dig")
                expectVarbit("ds2_mory", Ds2Keys.PIECE)
                expectState(126)
                onePiece("dragonkin_key_mory")
                // After the forge (the remade key owned): nothing.
                server("the piece is gone") { player -> drop(player, "dragonkin_key_mory") }
                give(DRAGON_KEY)
                setVarbit("ds2", 135)
                heldOp("spade", "Dig")
                expectNotCarrying("dragonkin_key_mory")
            }
        )

    private fun PlaythroughBuilder.emptyInventory() {
        server("an empty inventory") { player -> for (slot in 0..27) player.inv[slot] = null }
    }

    private fun PlaythroughBuilder.onePiece(obj: String) {
        server("one $obj, not two") { player ->
            val id = PlaythroughNames.obj(obj)
            val count = (0..27).sumOf { slot -> player.inv[slot]?.takeIf { it.id == id }?.count ?: 0 }
            check(count == 1) { "$count of $obj" }
        }
    }

    private fun drop(player: org.rsmod.game.entity.Player, obj: String) {
        val id = PlaythroughNames.obj(obj)
        for (slot in 0..27) if (player.inv[slot]?.id == id) player.inv[slot] = null
    }

    private fun GameTestState.atThePlinth(steps: PlaythroughBuilder.() -> Unit) =
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, DragonSlayerII::class, Ds2Maze::class) {
                setVarbit("ds2", 125)
                standAt(Ds2Maze.BY_CENTRE, teleport = true)
                steps()
            }
        )

    private fun PlaythroughBuilder.takePiece(others: List<Pair<String, Int>>, before: Int, after: Int) {
        for ((varbit, _) in OTHERS) setVarbit(varbit, 0)
        for ((varbit, found) in others) setVarbit(varbit, found)
        setVarbit("ds2_karam", 0)
        setVarbit("ds2", before)
        server("an empty inventory") { player -> for (slot in 0..27) player.inv[slot] = null }
        locOp("ds2_maze_plinth_middle", "Take-from", near = Ds2Maze.CENTRE_PLINTH)
        expectCarrying("dragonkin_key_karam")
        expectVarbit("ds2_karam", 20)
        expectState(after)
    }

    private companion object {
        /** The other pieces' varbits with the number each has once its piece is found. */
        val OTHERS = listOf("ds2_mory" to 55, "ds2_zeah" to 35, "ds2_frem" to 35)

        /** Every mix of them, from none to all three. */
        val MIXES = (0..7).map { mix -> OTHERS.filterIndexed { i, _ -> mix shr i and 1 == 1 } }

        const val NO_ROOM = "You don't have enough inventory space to take the key piece."

        /** The remade dragon key: owned from 135, the pieces stay shut. */
        const val DRAGON_KEY = "dragonkin_key"

        /** Inside Camorra's doors, where the crypt's way down ends (as the playthrough's stage test). */
        val IN_CAMORRAS_DOORS = CoordGrid(1504, 9943, 1)
    }
}
