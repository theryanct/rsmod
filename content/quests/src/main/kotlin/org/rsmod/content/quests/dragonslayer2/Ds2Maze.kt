package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import jakarta.inject.Singleton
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
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.KEY_FORGED
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.ownerKey
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Dragon Slayer II: Robert's Karamjan key piece, `ds2_karam` (6106): 20 once taken (Quest Helper).
 * The Karamjan Temple (Wiki) is a maze beneath the Kharazi Jungle's cave (2943,2894):
 * - agility traps (blocking: "Climb-over") and thieving spike traps (walk-over: "Disable", or
 *   they hit you), per tick while the player is in the maze;
 * - the key piece on the centre plinth; once taken, the entrance and centre plinths are a two-way
 *   transport (cache multilocs on ds2_karam);
 * - Malumac's skeleton (south-west dead end) holds his journal.
 *
 * The maze's locs are the spec's (dragon_slayer_ii.toml); the parts it calls are [Ds2MazeHooks]. This script keeps
 * the per-tick spike check (a player timer).
 *
 * The trap odds and damage aren't on the Wiki (only "the traps will do more damage than the
 * guardians", max hit 16): authored, flagged for the checker.
 *
 * The 30 Stone Guardians (ds2_golem_*) are world spawns on the Wiki's tiles (the quests' npcs.toml), in the cache's
 * multiway area; their stats, styles and aggression are the npc tables'.
 *
 * Gujuo's hint is [Ds2Gujuo], offered by Legends' Gujuo (the bullroarer's temp npc).
 *
 * Malumac's journal has no Read text: the Wiki gives it only as page images, with no transcript, so none is written.
 */
class Ds2Maze @Inject constructor(private val maze: Ds2MazeHooks) : PluginScript() {
    override fun ScriptContext.startup() {
        onPlayerTimer(Ds2MazeTimers.maze) { with(maze) { mazeTick() } }
    }

    companion object {
        const val PIECE = 20

        internal const val REQUIRED_LEVEL = 60
        internal const val FAIL_AT_REQUIREMENT = 30
        internal const val TRAP_MIN_HIT = 8
        internal const val TRAP_MAX_HIT = 20
        internal const val DISABLED_TICKS = 100
        internal const val REARM_TICKS = 5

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

/** The maze's parts the spec calls (DragonSlayerIIHooks adds them), and its per-tick state. */
@Singleton
public class Ds2MazeHooks @Inject constructor(private val locRepo: LocRepository, private val objRepo: ObjRepository) {
    private val ProtectedAccess.ds2: Int
        get() = player.questState(DRAGON_SLAYER_II)

    private val ProtectedAccess.karam: Int
        get() = player.vars[Ds2MazeVarBits.karam]

    // transient: per-player maze ticks and the spike traps they disabled (origin -> until tick).
    private val ticks = ConcurrentHashMap<Long, Int>()
    // transient: disabled traps re-arm anyway; a relog just re-arms them early.
    private val disabled = ConcurrentHashMap<Long, MutableMap<CoordGrid, Int>>()

    private val spikeTypes by lazy { listOf(Ds2MazeLocs.spikes_ns, Ds2MazeLocs.spikes_ew) }

    public fun addTo(hooks: QuestSpecHooks) {
        with(hooks) {
            action("enter_maze") { enterMaze() }
            action("leave_maze") { leaveMaze() }
            action("climb_trap_ns", QuestSpecHooks.ClickedLoc) { climbTrap(it, ns = true) }
            action("climb_trap_ew", QuestSpecHooks.ClickedLoc) { climbTrap(it, ns = false) }
            action("disable_trap", QuestSpecHooks.ClickedLoc) { disableTrap(it) }
            action("take_karam_piece") { takePiece() }
            action("maze_plinth", QuestSpecHooks.ClickedLoc) { usePlinth(it) }
        }
    }

    /* In and out */

    private fun ProtectedAccess.enterMaze() {
        telejump(Ds2Maze.INSIDE)
        ticks[player.ownerKey] = 0
        timer(Ds2MazeTimers.maze, 1)
    }

    private fun ProtectedAccess.leaveMaze() {
        stopMaze()
        telejump(Ds2Maze.OUTSIDE)
    }

    private fun ProtectedAccess.stopMaze() {
        clearTimer(Ds2MazeTimers.maze)
        ticks.remove(player.ownerKey)
        disabled.remove(player.ownerKey)
    }

    /* Traps */

    /** Over a blocking trap to the far side; a failed climb hurts and leaves you where you were. */
    private fun ProtectedAccess.climbTrap(loc: BoundLocInfo, ns: Boolean) {
        val here = player.coords
        val to =
            if (ns) {
                CoordGrid(here.x, if (here.z > loc.coords.z) loc.coords.z - 1 else loc.coords.z + 1, here.level)
            } else {
                CoordGrid(if (here.x > loc.coords.x) loc.coords.x - 1 else loc.coords.x + 1, here.z, here.level)
            }
        if (fails(stat(stats.agility))) {
            player.queueHit(delay = 0, type = HitType.Typeless, damage = random.of(Ds2Maze.TRAP_MIN_HIT, Ds2Maze.TRAP_MAX_HIT))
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
        disabled.getOrPut(player.ownerKey) { ConcurrentHashMap() }[loc.coords] = (ticks[player.ownerKey] ?: 0) + Ds2Maze.DISABLED_TICKS
        mes("You disable the trap.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.spring() {
        player.queueHit(delay = 0, type = HitType.Typeless, damage = random.of(Ds2Maze.TRAP_MIN_HIT, Ds2Maze.TRAP_MAX_HIT))
        mes("Spikes shoot up from the floor and hit you!") // Authored (not Wiki).
    }

    /** Authored odds: FAIL_AT_REQUIREMENT% at the quest's 60, falling to none by 90. */
    private fun ProtectedAccess.fails(level: Int): Boolean {
        val chance = (Ds2Maze.FAIL_AT_REQUIREMENT - (level - Ds2Maze.REQUIRED_LEVEL)).coerceAtLeast(0)
        return chance > 0 && random.of(1, 100) <= chance
    }

    /** Every tick in the maze: an armed spike trap under the player springs (then re-arms). */
    internal fun ProtectedAccess.mazeTick() {
        if (!Ds2Maze.inMaze(player.coords)) {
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
            traps[origin] = now + Ds2Maze.REARM_TICKS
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

    /* The plinths */

    private fun ProtectedAccess.takePiece() {
        if (ds2 < KEYS) {
            mes("You can't take that.") // Authored (not Wiki).
            return
        }
        // None once the pieces are closed (ds2PiecesOpen: after the forge, unless at 135 the dragon key is gone).
        if (!player.ds2PiecesOpen()) {
            mes("The plinth is empty.") // Authored (not Wiki).
            return
        }
        // One piece per player, as the other three (Ds2Keys, Ds2Crypt): held, worn or banked, none more. A save that
        // owns it below 20 still counts it, so it is never stuck.
        if (owns(Ds2MazeObjs.piece)) {
            mes("You already have this key piece.") // Authored (not Wiki).
            markTaken()
            return
        }
        // Never to the ground: a dropped piece would not be owned, and the plinth would hand out another.
        if (inv.isFull()) {
            mes(NO_ROOM)
            return
        }
        invAddOrDrop(objRepo, Ds2MazeObjs.piece)
        mes("You take the dragon key piece from the plinth.") // Authored (not Wiki).
        markTaken()
    }

    private fun ProtectedAccess.markTaken() {
        if (karam < Ds2Maze.PIECE) VarPlayerIntMapSetter.set(player, Ds2MazeVarBits.karam, Ds2Maze.PIECE)
        DragonSlayerII.countPieces(player)
    }

    /** Wiki: the plinths "can be used as a two-way transport between the entrance and centre". */
    private fun ProtectedAccess.usePlinth(loc: BoundLocInfo) {
        val toCentre = loc.coords.chebyshevDistance(Ds2Maze.ENTRY_PLINTH) <= 2
        // Wiki (destroy): "You'll have to recover it from the Karamjan Temple." Once taken, the centre plinth shows
        // only its teleport (the cache's multiloc on ds2_karam), so a lost piece comes back from it there: the entrance
        // plinth leads to the centre, the centre plinth hands the piece back (authored: the Wiki names no tile or op).
        // Only while the pieces are open (ds2PiecesOpen): after the forge a piece is no longer lost, unless at 135 the
        // dragon key is gone and the pieces are needed again.
        if (!toCentre && player.ds2PiecesOpen() && karam >= Ds2Maze.PIECE && !owns(Ds2MazeObjs.piece)) {
            if (inv.isFull()) {
                mes(NO_ROOM)
                return
            }
            invAddOrDrop(objRepo, Ds2MazeObjs.piece)
            mes("You recover the dragon key piece from the plinth.") // Authored (not Wiki).
            DragonSlayerII.countPieces(player)
            return
        }
        telejump(if (toCentre) Ds2Maze.BY_CENTRE else Ds2Maze.INSIDE)
    }

    private fun ProtectedAccess.owns(obj: ObjType): Boolean =
        carries(obj) || invTotal(worn, obj) > 0 || invTotal(bank, obj) > 0

    private companion object {
        const val NO_ROOM = "You don't have enough inventory space to take the key piece." // Authored (not Wiki).
    }
}

/**
 * Gujuo's temple hint (Transcript: "Talking to Gujuo"), for Legends' Gujuo to offer while the piece is still to find
 * (he is Legends' bullroarer npc). Authored (not Wiki, not Quest Helper): ds2_karam [ASKED] once asked, so the "again"
 * lines follow; Quest Helper's only value is the piece's 20.
 */
public object Ds2Gujuo {
    public const val ASKED: Int = 5

    private val dialogue by lazy { QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii") }

    public fun wants(player: Player): Boolean =
        player.questState(DRAGON_SLAYER_II) in KEYS until KEY_FORGED && player.vars[Ds2MazeVarBits.karam] < Ds2Maze.PIECE

    /** [dismiss]: Legends' own removal of its bullroarer Gujuo, at the transcript's "Gujuo disappears..." box. */
    public suspend fun ProtectedAccess.talkGujuo(npc: Npc, dismiss: () -> Unit) {
        val first = player.vars[Ds2MazeVarBits.karam] < ASKED
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "I'm looking for an ancient temple." to {
                            if (player.vars[Ds2MazeVarBits.karam] < ASKED) VarPlayerIntMapSetter.set(player, Ds2MazeVarBits.karam, ASKED)
                        }
                    ),
                // Legends' own: shown only before the guild (Legends' Gujuo), so never by now.
                visibility = mapOf("I've lost the totem pole you gave me." to { false }),
                boxes =
                    mapOf(
                        "Gujuo disappears into the Kharazi Jungle as swiftly as he appeared." to {
                            dismiss()
                            false
                        }
                    ),
            )
        runQuestSection(npc, dialogue, if (first) "Talking to Gujuo" else "Talking to Gujuo again", hooks)
    }
}

internal object Ds2MazeLocs : LocReferences() {
    val spikes_ns = find("ds2_thieving_trap_ns")
    val spikes_ew = find("ds2_thieving_trap_ew")
}

internal object Ds2MazeObjs : ObjReferences() {
    val piece = find("dragonkin_key_karam")
}

internal object Ds2MazeVarBits : VarBitReferences() {
    val karam = find("ds2_karam")
}

internal object Ds2MazeTimers : TimerReferences() {
    /** Custom timer (65798): the maze's spike traps, every tick inside. */
    val maze = find("ds2_maze_tick")
}
