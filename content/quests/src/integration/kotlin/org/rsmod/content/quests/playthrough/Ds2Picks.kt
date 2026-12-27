package org.rsmod.content.quests.playthrough

import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.dragonslayer2.Ds2Crypt
import org.rsmod.content.quests.dragonslayer2.Ds2FossilMap
import org.rsmod.content.quests.dragonslayer2.Ds2Keys
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyrequeHooks
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.TOMB
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Dragon Slayer II's three random picks, played as the game picked them: Tristan's dig spot, the crypt's riddle, the
 * fossil map's layout. Each is read when its step runs, never pinned, and its clicks go through [PickClicks] inside
 * one server step ("random pick, clicks inside this step"): the runner checks no movement there, the helper does.
 * Where the game shows the answer (the orb's "right here", the plaque), the step checks it against the value read.
 */
internal object Ds2Picks {
    /**
     * Mort Myre: the spot the locator orb points to (varbit `ds2_mory_coord`, set when Ava hands the orb over), walked to
     * by move clicks along the way on foot from wherever the player stands in the swamp ([PickClicks.walkFar], on the
     * live map [flags]); the orb says "right here" there, the spade digs. The orb is felt first and the spot read after
     * it (a saved bridge spot the player can't cross is drawn again at a Feel). The bridge spot ([Ds2Keys.BRIDGE_SPOT])
     * is reached as a player does: on foot to the Hollows rope bridge's south tree, the op it shows, on foot again.
     */
    fun PlaythroughBuilder.tristanDig(world: () -> GameTestScope, mapLocs: LocRegistry?, flags: CollisionFlagMap) {
        server("Tristan's dig spot: random pick, clicks inside this step") { player ->
            val pick = PickClicks(world(), "Tristan's dig spot", mapLocs, PlaythroughTypes.deps)
            val here = player.coords
            pick.heldOp("ds2_orb", "Feel") { pick.heard(ORB_PULLS) || pick.heard(BURIED_HERE) }
            val index = pick.varbit("ds2_mory_coord")
            check(index in 1..Ds2Keys.DIG_SPOTS.size) { "Tristan's dig spot: ds2_mory_coord is $index, no spot picked" }
            val spot = Ds2Keys.DIG_SPOTS[index - 1]
            // The orb's pull must point at the spot read.
            if (here.level != spot.level || here.chebyshevDistance(spot) > Ds2Keys.DIG_RANGE) {
                val pull = "$ORB_PULLS ${Ds2Keys.direction(here, spot)}."
                check(pick.heard(pull)) { "Tristan's dig spot: spot $index $spot, the orb didn't say \"$pull\"" }
            }
            if (index == Ds2Keys.BRIDGE_SPOT) {
                pick.walkFar(InSearchOfTheMyrequeHooks.BRIDGE_SOUTH, flags)
                // The op the tree shows: "Cross-bridge" once the three pieces are mended, "Climb" before (a quest done
                // without them, an older save); both cross the whole bridge for anyone past its repair (HollowsBridgeTest).
                val mended = BRIDGE_RUNGS.all { pick.varbit(it) == 1 }
                pick.locOp(BRIDGE_TREE, BRIDGE_SOUTH_TREE, if (mended) "Cross-bridge" else "Climb", radius = 0, transport = true) {
                    player.coords == InSearchOfTheMyrequeHooks.BRIDGE_NORTH
                }
            }
            // Within the orb's range: the spot itself may be a tree or a pool.
            pick.walkFar(spot, flags, near = Ds2Keys.DIG_RANGE)
            pick.heldOp("ds2_orb", "Feel") { pick.heard(BURIED_HERE) }
            pick.heldOp("spade", "Dig", max = DIG_TICKS) { carries(player, "dragonkin_key_mory") }
            pick.done("spot $index $spot")
        }
    }

    /**
     * Camorra's tomb: the plaque read (the game picks the seating on the first reading, varp `ds2_crypt_riddle`), its
     * text checked against the seating read, then the four busts taken and placed north, east, south, west as it says.
     * Stands in the tomb room on level 1.
     */
    fun PlaythroughBuilder.cryptRiddle(world: () -> GameTestScope, mapLocs: LocRegistry?) {
        locOp("ds2_tombstone_camorra", "Inspect", near = TOMB, expectDialogue = true)
        expectHeardOf("the plaque of the seating the game picked") { player -> Ds2Crypt.riddleText(seating(player)) }
        server("the crypt's riddle: random pick, clicks inside this step") { player ->
            val pick = PickClicks(world(), "the crypt's riddle", mapLocs, PlaythroughTypes.deps)
            val index = pick.varp("ds2_crypt_riddle")
            val seating = seating(player)
            for (hero in HEROES.values) {
                pick.locOp("ds2_tomb_bust_$hero", TOMB, "Take", radius = TOMB_RADIUS) { carries(player, "ds2_bust_$hero") }
            }
            for ((plinth, id) in PLINTHS.zip(seating)) {
                val hero = HEROES.getValue(id)
                pick.useOnLoc("ds2_bust_$hero", "ds2_tomb_plinth_$plinth", TOMB, radius = TOMB_RADIUS) { !carries(player, "ds2_bust_$hero") }
            }
            check(pick.varbit("ds2_zeah") == Ds2Crypt.OPENED) { "the crypt's riddle: the busts sat as seating $index and the tomb stayed shut" }
            pick.done("seating $index ${seating.map { HEROES.getValue(it) }}")
        }
    }

    /**
     * The House on the Hill's map: the layout as the game shows it (the grid's piece and angle varbits), solved by
     * drags (a piece onto the slot it belongs in) and turns (Rotate-right once or twice, Rotate-left once). The puzzle
     * must be open.
     */
    fun PlaythroughBuilder.fossilMap(world: () -> GameTestScope, mapLocs: LocRegistry?) {
        // keepModal: the puzzle is the open modal, and a server step closes an idle one first.
        server("the fossil map: random pick, clicks inside this step", keepModal = true) { _ ->
            val pick = PickClicks(world(), "the fossil map", mapLocs, PlaythroughTypes.deps)
            fun piece(slot: Int) = pick.varbit("ds2_map_piece_${Ds2FossilMap.slotName(slot)}")
            fun angle(slot: Int) = pick.varbit("ds2_map_angle_${Ds2FossilMap.slotName(slot)}")
            val start = Ds2FossilMap.FREE.map { "${piece(it)}/${angle(it)}" }
            var drags = 0
            var turns = 0
            for ((i, slot) in Ds2FossilMap.FREE.withIndex()) {
                val wanted = i + 1
                if (piece(slot) != wanted) {
                    val from = Ds2FossilMap.FREE.first { piece(it) == wanted }
                    pick.drag(GRID, from, slot) { piece(slot) == wanted }
                    drags++
                }
            }
            // Each turn writes the slot's angle before the solved check, so the last one reads 0 too.
            for (slot in Ds2FossilMap.FREE) {
                val turnsHere =
                    when (angle(slot)) {
                        1 -> listOf(LEFT)
                        2 -> listOf(RIGHT, RIGHT)
                        3 -> listOf(RIGHT)
                        else -> emptyList()
                    }
                for (op in turnsHere) {
                    val after = (angle(slot) + if (op == RIGHT) 1 else 3) % 4
                    pick.button(GRID, sub = slot, op = op) { angle(slot) == after }
                    turns++
                }
            }
            check(pick.varbit("ds2") >= MAP_SOLVED_STATE) { "the fossil map: every piece placed and turned, and the map isn't solved" }
            pick.done("layout ${start.joinToString(",")} ($drags drags, $turns turns)")
        }
    }

    private fun seating(player: Player): List<Int> {
        val varp = PlaythroughTypes.varps.types.getValue(PlaythroughNames.varp("ds2_crypt_riddle"))
        val index = player.vars[varp]
        check(index in 1..Ds2Crypt.SEATINGS.size) { "the crypt's riddle: ds2_crypt_riddle is $index, no seating picked" }
        return Ds2Crypt.SEATINGS[index - 1]
    }

    private fun carries(player: Player, obj: String): Boolean {
        val id = PlaythroughNames.obj(obj)
        return player.inv.any { it?.id == id }
    }

    /**
     * Just inside the Gate of Nature (MorytaniaDiaryEasyTest's MORT_MYRE_SOUTH): the swamp's open ground, on foot to
     * every dig spot but the first (past the Hollows rope bridge). Where a staged test puts the player.
     */
    val SWAMP_INSIDE = CoordGrid(3444, 3457, 0)

    private const val ORB_PULLS = "The orb pulls you to the"
    /** The Hollows rope bridge's south tree (In Search of the Myreque): "Cross-bridge" once the bridge is mended. */
    private const val BRIDGE_TREE = "spooky_tree_base_forbridge"
    private val BRIDGE_SOUTH_TREE = CoordGrid(3502, 3426, 0)
    /** The bridge's three pieces (BridgeVarBits.rungs): the tree shows "Cross-bridge" once all are mended. */
    val BRIDGE_RUNGS = listOf("bridgerung1", "bridgerung2", "bridgerung3")
    private const val BURIED_HERE = "The key piece must be buried right here."
    private const val DIG_TICKS = 8
    private const val TOMB_RADIUS = 6
    private const val GRID = "ds2_fossil_map:grid"
    private const val RIGHT = 1
    private const val LEFT = 2
    private val MAP_SOLVED_STATE = org.rsmod.content.quests.dragonslayer2.DragonSlayerII.MAP_SOLVED

    /** The busts' names by the game's hero ids. */
    private val HEROES =
        mapOf(
            Ds2Crypt.BUST_TRISTAN to "tristan",
            Ds2Crypt.BUST_CAMORRA to "camorra",
            Ds2Crypt.BUST_AIVAS to "aivas",
            Ds2Crypt.BUST_ROBERT to "robert",
        )

    /** In [Ds2Crypt.SEAT_ORDER]'s order. */
    private val PLINTHS = listOf("north", "east", "south", "west")
}
