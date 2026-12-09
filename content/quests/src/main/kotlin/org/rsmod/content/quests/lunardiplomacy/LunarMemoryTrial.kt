package org.rsmod.content.quests.lunardiplomacy

import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlin.math.abs
import org.rsmod.api.config.Constants
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onApLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar Diplomacy dream trial 4, "Where am I?" (OSRS Wiki "Lunar Diplomacy" walkthrough, "Ethereal
 * Guide"; dialogue from the transcript). On the north-western island the Ethereal Guide sets the
 * memory challenge: cross the chasm southwards on the dream puffs, a 4 x 8 grid (columns x 1731,
 * 1734, 1737, 1740; rows z 5106 down to 5085, three tiles apart). Only one route of puffs is real;
 * a false puff collapses and returns you to the start, so the route has to be remembered. Jumps are
 * orthogonal only ("You can't jump diagonally!"). Jumping from the last row to the far platform
 * edge ends it: the guide hears the lesson and sends you back to the centre.
 *
 * The routes are the Wiki's ten paths ("Patterns are when facing north"), kept per player in
 * `lunar_floor_col_a..d` (one 8-bit column each). Quest Helper's `lunar_floor_prog` 1 marks it
 * done.
 *
 * Authored (not Wiki): the column bit layout (bit r = row r from the north, col a = west), when the
 * path is rolled (on first need, kept until the next dream entry), the jump/fall timings and seqs,
 * and where a fall or a jump back off the first row puts you (the island's landing tile).
 */
@Singleton
class LunarMemoryTrial
@Inject
constructor(private val npcTypes: NpcTypeList, private val locRepo: LocRepository) :
    LunarTrialPart {
    override val trial: LunarHooks.Trial = LunarHooks.Trial.Memory
    override val built: Boolean = true

    private val speakers: Map<String, NpcType> by lazy {
        mapOf("Ethereal Guide" to MemoryNpcs.guide, "Dream guide" to MemoryNpcs.guide)
    }

    override fun ScriptContext.bind(dream: LunarHooks) {
        onNpcOpLabel(npcTypes, MemoryNpcs.guide, "Talk-to") { talkGuide(dream, it) }
        onApLoc1(MemoryLocs.puff) { jumpPuff(dream, it.loc) }
        onApLoc1(MemoryLocs.edge) { jumpEdge(dream, it.loc) }
    }

    override fun ProtectedAccess.reset() {
        for (col in MemoryVarBits.cols) vars[col] = 0
    }

    // --- The guide ---------------------------------------------------------------------------

    private suspend fun ProtectedAccess.talkGuide(dream: LunarHooks, npc: Npc) {
        runQuestSection(npc, dream.dialogue, "Talking to the Ethereal Guide", speakers = speakers)
        if (active(dream)) ensurePath()
    }

    // --- The puffs ---------------------------------------------------------------------------

    private suspend fun ProtectedAccess.jumpPuff(dream: LunarHooks, loc: BoundLocInfo) {
        val target = cellOf(loc.coords) ?: return
        if (!active(dream)) return
        val here = player.coords
        val from = cellOf(here)
        if (from == null) {
            // On the island: only the first row is in reach; the engine walks you to the rim.
            if (!onStartSide(here) || target.row != 0) return
            if (!isWithinApRange(loc, JUMP_REACH)) return
        } else {
            // Over the chasm there is no route: never ask the engine to walk closer.
            val dx = abs(target.col - from.col)
            val dz = abs(target.row - from.row)
            if (dx == dz) {
                if (dx != 0) diagonal(dream)
                return
            }
            if (dx + dz != 1) return
        }
        ensurePath()
        jump(loc.coords)
        if (onPath(target)) return
        fall(loc)
    }

    private suspend fun ProtectedAccess.jumpEdge(dream: LunarHooks, loc: BoundLocInfo) {
        if (!active(dream)) return
        val from = cellOf(player.coords) ?: return
        val south = loc.coords.z == SOUTH_EDGE_Z
        val row = if (south) ROWS - 1 else 0
        if (from.row != row) return
        if (abs(loc.coords.x - player.coords.x) > 1) {
            diagonal(dream)
            return
        }
        if (!south) {
            jump(loc.coords)
            telejump(trial.island) // Authored (not Wiki): back to the island's landing tile.
            return
        }
        jump(loc.coords)
        runQuestSection(null, dream.dialogue, "Reaching the end of the path", speakers = speakers)
        vars[DreamVarBits.floor_prog] = 1
        reset()
        with(dream) { finishTrial(trial) }
    }

    private suspend fun ProtectedAccess.diagonal(dream: LunarHooks) {
        runQuestSection(null, dream.dialogue, "Attempting to jump diagonally between clouds")
    }

    /** One hop onto [to] (Authored (not Wiki): the seq and the timing). */
    private suspend fun ProtectedAccess.jump(to: CoordGrid) {
        val from = player.coords
        anim(MemorySeqs.jump) // Authored (not Wiki).
        exactMove(from, to, 0, JUMP_TICKS * CLIENT_CYCLES_PER_TICK, face(from, to))
        delay(JUMP_TICKS)
        if (player.coords != to) telejump(to)
    }

    /** Wiki: a false platform collapses and returns you to the start. */
    private suspend fun ProtectedAccess.fall(loc: BoundLocInfo) {
        locRepo.change(loc, MemoryLocs.puff_falling, FALL_TICKS) // Authored (not Wiki): duration.
        anim(MemorySeqs.fall)
        delay(FALL_TICKS)
        telejump(trial.island) // Authored (not Wiki): the start is the island's landing tile.
    }

    private fun ProtectedAccess.active(dream: LunarHooks): Boolean =
        with(dream) { state() } == LunarHooks.TRIALS && !trial.done(this)

    // --- The route ---------------------------------------------------------------------------

    private fun ProtectedAccess.ensurePath() {
        if (MemoryVarBits.cols.any { vars[it] != 0 }) return
        val path = PATHS[random.of(0, PATHS.size - 1)] // Authored (not Wiki): a random Wiki path.
        MemoryVarBits.cols.forEachIndexed { col, varbit -> vars[varbit] = path[col] }
    }

    private fun ProtectedAccess.onPath(cell: Cell): Boolean =
        ((vars[MemoryVarBits.cols[cell.col]] shr cell.row) and 1) == 1

    private data class Cell(val col: Int, val row: Int)

    private fun cellOf(c: CoordGrid): Cell? {
        if (c.level != LEVEL) return null
        val dx = c.x - FIRST_X
        val dz = FIRST_Z - c.z
        if (dx < 0 || dz < 0 || dx % SPACING != 0 || dz % SPACING != 0) return null
        val col = dx / SPACING
        val row = dz / SPACING
        return if (col < COLS && row < ROWS) Cell(col, row) else null
    }

    private fun onStartSide(c: CoordGrid): Boolean =
        c.level == LEVEL && c.z > FIRST_Z && c.x in (FIRST_X - 2)..(FIRST_X + SPACING * 3 + 2)

    private fun face(from: CoordGrid, to: CoordGrid): Int {
        val dx = to.x - from.x
        val dz = to.z - from.z
        return if (abs(dz) >= abs(dx)) {
            if (dz > 0) Constants.em_face_north else Constants.em_face_south
        } else {
            if (dx > 0) Constants.em_face_east else Constants.em_face_west
        }
    }

    companion object {
        const val LEVEL = 2
        const val FIRST_X = 1731
        const val FIRST_Z = 5106
        const val SPACING = 3
        const val COLS = 4
        const val ROWS = 8
        const val SOUTH_EDGE_Z = 5083
        const val JUMP_REACH = 3
        const val JUMP_TICKS = 1 // Authored (not Wiki).
        const val FALL_TICKS = 2 // Authored (not Wiki).
        const val CLIENT_CYCLES_PER_TICK = 30

        /**
         * The Wiki's ten paths, facing north: per path the four columns (west to east), each a row
         * mask with bit r = row r from the north (the X marks of the Wiki's grids).
         */
        val PATHS: List<IntArray> =
            listOf(
                intArrayOf(59, 42, 46, 224),
                intArrayOf(123, 74, 202, 14),
                intArrayOf(7, 116, 84, 220),
                intArrayOf(0, 115, 210, 30),
                intArrayOf(112, 83, 82, 222),
                intArrayOf(0, 115, 218, 14),
                intArrayOf(112, 91, 206, 0),
                intArrayOf(0, 115, 214, 28),
                intArrayOf(238, 58, 3, 0),
                intArrayOf(0, 192, 92, 119),
            )
    }
}

internal object MemoryNpcs : NpcReferences() {
    val guide = find("lunar_moon_dream_jumping_game_man")
}

internal object MemoryLocs : LocReferences() {
    val puff = find("quest_lunar_dream_puff_platform_multi")
    val puff_falling = find("quest_lunar_dream_puff_falling")
    val edge = find("quest_lunar_jumpgame_edge_dummy")
}

internal object MemorySeqs : SeqReferences() {
    val jump = find("human_jump_stones")
    val fall = find("quest_lunar_falling_on_platform")
}

internal object MemoryVarBits : VarBitReferences() {
    val cols =
        listOf(
            find("lunar_floor_col_a"),
            find("lunar_floor_col_b"),
            find("lunar_floor_col_c"),
            find("lunar_floor_col_d"),
        )
}
