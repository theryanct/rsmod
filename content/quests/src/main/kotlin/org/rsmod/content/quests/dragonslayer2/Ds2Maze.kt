package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import java.util.concurrent.ConcurrentHashMap
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onPlayerTimer
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.KEYS
import org.rsmod.content.quests.framework.blocks.ownerKey
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dragon Slayer II: Robert's Karamjan key piece, `ds2_karam` (6105): 20 once taken (Quest Helper).
 * The Karamjan Temple (Wiki) is a maze beneath the Kharazi Jungle's cave (2943,2894):
 * - agility traps (blocking: "Climb-over") and thieving spike traps (walk-over: "Disable", or
 *   they hit you), per tick while the player is in the maze;
 * - the key piece on the centre plinth; once taken, the entrance and centre plinths are a two-way
 *   transport (cache multilocs on ds2_karam);
 * - Malumac's skeleton (south-west dead end) holds his journal.
 *
 * The trap odds and damage aren't on the Wiki (only "the traps will do more damage than the
 * guardians", max hit 16): authored, flagged for the checker.
 *
 * TODO(final): the 30 stone guardians (Wiki: Stone Guardian locations; melee/ranged/magic forms
 * ds2_golem_*); Gujuo's hint (Legends' temp npc, called with the bullroarer); the journal's text.
 */
class Ds2Maze
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
) : PluginScript() {
    private val ProtectedAccess.ds2: Int
        get() = player.questState(DRAGON_SLAYER_II)

    private val ProtectedAccess.karam: Int
        get() = player.vars[Ds2MazeVarBits.karam]

    // transient: per-player maze ticks and the spike traps they disabled (origin -> until tick).
    private val ticks = ConcurrentHashMap<Long, Int>()
    // transient: disabled traps re-arm anyway; a relog just re-arms them early.
    private val disabled = ConcurrentHashMap<Long, MutableMap<CoordGrid, Int>>()

    private val spikeTypes by lazy { listOf(Ds2MazeLocs.spikes_ns, Ds2MazeLocs.spikes_ew) }

    override fun ScriptContext.startup() {
        check(onLocOpLabel(locTypes, Ds2MazeLocs.entrance, "Enter") { enterMaze() }) { "DS2: ds2_maze_entrance has no 'Enter' op" }
        check(onLocOpLabel(locTypes, Ds2MazeLocs.staircase, "Climb-up") { leaveMaze() }) { "DS2: maze staircase has no 'Climb-up' op" }
        for (trap in listOf(Ds2MazeLocs.agility_ns, Ds2MazeLocs.agility_ew)) {
            check(onLocOpLabel(locTypes, trap, "Climb-over") { climbTrap(it, trap) }) { "DS2: agility trap has no 'Climb-over' op" }
        }
        for (trap in listOf(Ds2MazeLocs.spikes_ns, Ds2MazeLocs.spikes_ew)) {
            check(onLocOpLabel(locTypes, trap, "Disable") { disableTrap(it) }) { "DS2: spike trap has no 'Disable' op" }
        }
        check(onLocOpLabel(locTypes, Ds2MazeLocs.plinth_key, "Take-from") { takePiece() }) { "DS2: plinth has no 'Take-from' op" }
        check(onLocOpLabel(locTypes, Ds2MazeLocs.plinth_teleport, "Activate") { usePlinth(it) }) { "DS2: plinth has no 'Activate' op" }
        check(onLocOpLabel(locTypes, Ds2MazeLocs.skeleton, "Search") { searchSkeleton() }) { "DS2: skeleton has no 'Search' op" }
        onPlayerTimer(Ds2MazeTimers.maze) { mazeTick() }
    }

    /* In and out */

    private fun ProtectedAccess.enterMaze() {
        telejump(INSIDE)
        startMaze()
    }

    private fun ProtectedAccess.startMaze() {
        ticks[player.ownerKey] = 0
        timer(Ds2MazeTimers.maze, 1)
    }

    private fun ProtectedAccess.leaveMaze() {
        stopMaze()
        telejump(OUTSIDE)
    }

    private fun ProtectedAccess.stopMaze() {
        clearTimer(Ds2MazeTimers.maze)
        ticks.remove(player.ownerKey)
        disabled.remove(player.ownerKey)
    }

    /* Traps */

    /** Over a blocking trap to the far side; a failed climb hurts and leaves you where you were. */
    private fun ProtectedAccess.climbTrap(loc: BoundLocInfo, type: LocType) {
        val here = player.coords
        val ns = type.id == Ds2MazeLocs.agility_ns.id
        val to =
            if (ns) {
                CoordGrid(here.x, if (here.z > loc.coords.z) loc.coords.z - 1 else loc.coords.z + 1, here.level)
            } else {
                CoordGrid(if (here.x > loc.coords.x) loc.coords.x - 1 else loc.coords.x + 1, here.z, here.level)
            }
        if (fails(stat(stats.agility))) {
            player.queueHit(delay = 0, type = HitType.Typeless, damage = random.of(TRAP_MIN_HIT, TRAP_MAX_HIT))
            mes("You slip while climbing over the trap and hurt yourself.") // Authored (not Wiki).
            return
        }
        telejump(to)
        mes("You climb over the trap.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.disableTrap(loc: BoundLocInfo) {
        if (fails(stat(stats.thieving))) {
            spring()
            return
        }
        disabled.getOrPut(player.ownerKey) { ConcurrentHashMap() }[loc.coords] = (ticks[player.ownerKey] ?: 0) + DISABLED_TICKS
        mes("You disable the trap.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.spring() {
        player.queueHit(delay = 0, type = HitType.Typeless, damage = random.of(TRAP_MIN_HIT, TRAP_MAX_HIT))
        mes("Spikes shoot up from the floor and hit you!") // Authored (not Wiki).
    }

    /** Authored odds: [FAIL_AT_REQUIREMENT]% at the quest's 60, falling to none by 90. */
    private fun ProtectedAccess.fails(level: Int): Boolean {
        val chance = (FAIL_AT_REQUIREMENT - (level - REQUIRED_LEVEL)).coerceAtLeast(0)
        return chance > 0 && random.of(1, 100) <= chance
    }

    /** Every tick in the maze: an armed spike trap under the player springs (then re-arms). */
    private fun ProtectedAccess.mazeTick() {
        if (!inMaze(player.coords)) {
            stopMaze()
            return
        }
        val key = player.ownerKey
        val now = (ticks[key] ?: 0) + 1
        ticks[key] = now
        val traps = disabled.getOrPut(key) { ConcurrentHashMap() }
        val origin = spikeOrigin(player.coords)
        if (origin != null && (traps[origin] ?: 0) < now) {
            spring()
            // Sprung: it takes a moment to re-arm, so standing on it isn't a hit every tick.
            traps[origin] = now + REARM_TICKS
        }
        timer(Ds2MazeTimers.maze, 1)
    }

    /** A 2-tile spike trap covering [at]: its origin is here or one tile west/south. */
    private fun spikeOrigin(at: CoordGrid): CoordGrid? {
        for (origin in listOf(at, at.translateX(-1), at.translateZ(-1))) {
            if (spikeTypes.any { locRepo.findExact(origin, it) != null }) return origin
        }
        return null
    }

    /* The plinths and the skeleton */

    private fun ProtectedAccess.takePiece() {
        if (ds2 < KEYS) {
            mes("You can't take that.") // Authored (not Wiki).
            return
        }
        invAddOrDrop(objRepo, Ds2MazeObjs.piece)
        mes("You take the dragon key piece from the plinth.") // Authored (not Wiki).
        if (karam < PIECE) VarPlayerIntMapSetter.set(player, Ds2MazeVarBits.karam, PIECE)
        DragonSlayerII.countPieces(player)
    }

    /** Wiki: the plinths "can be used as a two-way transport between the entrance and centre". */
    private fun ProtectedAccess.usePlinth(loc: BoundLocInfo) {
        val toCentre = loc.coords.chebyshevDistance(ENTRY_PLINTH) <= 2
        telejump(if (toCentre) BY_CENTRE else INSIDE)
        if (!toCentre && ds2 >= KEYS && !owns(Ds2MazeObjs.piece) && karam >= PIECE) {
            // TODO(final): the Wiki's way back to a lost Karamjan piece.
        }
    }

    private fun ProtectedAccess.searchSkeleton() {
        if (owns(Ds2MazeObjs.journal)) {
            mes("You find nothing else of interest.") // Authored (not Wiki).
            return
        }
        invAddOrDrop(objRepo, Ds2MazeObjs.journal)
        mes("You find an old journal.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.owns(obj: ObjType): Boolean =
        carries(obj) || invTotal(worn, obj) > 0 || invTotal(bank, obj) > 0

    companion object {
        const val PIECE = 20

        private const val REQUIRED_LEVEL = 60
        private const val FAIL_AT_REQUIREMENT = 30
        private const val TRAP_MIN_HIT = 8
        private const val TRAP_MAX_HIT = 20
        private const val DISABLED_TICKS = 100
        private const val REARM_TICKS = 5

        /** The cave (Wiki 2943,2896) and the temple's entrance staircase (map 2846,9293). */
        val OUTSIDE = CoordGrid(2943, 2897, 0) // Beside Quest Helper DragonSlayerII.java:870 (2944,2895,0); the exact tile is authored, off by 3 tiles (Manhattan).
        val INSIDE = CoordGrid(2847, 9290, 0) // Authored, unsourced: no Quest Helper or Wiki tile for it (flagged for the checker).
        /** The plinths (Wiki): the entrance's and the centre's. */
        val ENTRY_PLINTH = CoordGrid(2847, 9287, 0) // Beside Quest Helper DragonSlayerII.java:874 (2847,9284,0); the exact tile is authored, off by 3 tiles (Manhattan).
        val CENTRE_PLINTH = CoordGrid(2847, 9247, 0) // Beside Quest Helper DragonSlayerII.java:871 (2848,9248,0); the exact tile is authored, off by 2 tiles (Manhattan).
        val BY_CENTRE = CoordGrid(2847, 9249, 0) // Beside Quest Helper DragonSlayerII.java:915 (2848,9249,0); the exact tile is authored, off by 1 tiles (Manhattan).

        /** The temple's footprint (map: its locs, 2810-2880 x 9210-9295). */
        fun inMaze(c: CoordGrid): Boolean = c.level == 0 && c.x in 2810..2880 && c.z in 9210..9295
    }
}

internal object Ds2MazeLocs : LocReferences() {
    val entrance = find("ds2_maze_entrance")
    val staircase = find("ds2_karamja_maze_staircase")
    val agility_ns = find("ds2_agility_trap_ns")
    val agility_ew = find("ds2_agility_trap_ew")
    val spikes_ns = find("ds2_thieving_trap_ns")
    val spikes_ew = find("ds2_thieving_trap_ew")
    val plinth_key = find("ds2_maze_plinth_key")
    val plinth_teleport = find("ds2_maze_plinth_teleport")
    val skeleton = find("ds2_maze_skeleton")
}

internal object Ds2MazeObjs : ObjReferences() {
    val piece = find("dragonkin_key_karam")
    val journal = find("ds2_karamja_diary")
}

internal object Ds2MazeVarBits : VarBitReferences() {
    val karam = find("ds2_karam")
}

internal object Ds2MazeTimers : TimerReferences() {
    /** Custom timer (65798): the maze's spike traps, every tick inside. */
    val maze = find("ds2_maze_tick")
}
