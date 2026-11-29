package org.rsmod.content.minigames.mta

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.invtx.invAdd
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.events.interact.NpcEvents
import org.rsmod.api.player.features.minigamePoints
import org.rsmod.api.player.output.Camera
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.player.ui.ifSetText
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.content.skills.magic.utility.TelegrabHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.inv.Inventory
import org.rsmod.game.movement.MoveSpeed
import org.rsmod.game.type.inv.InvTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

// Authored: this whole file is new for branch 5 (feat/mta-telekinetic).
/**
 * Mage Training Arena, branch 5: the Telekinetic Theatre (OSRS Wiki: Mage Training Arena/
 * Telekinetic Theatre, Maze Guardian, Telekinetic Guardian, Transcript:Telekinetic Guardian,
 * Telekinetic Grab).
 *
 * - Ten mazes ([MtaTeleRules.MAZES]: the cache map's walls and pads, the Wiki's start tiles).
 *   Entering the theatre (or New-maze) puts you at the mat of a random maze nobody else is using
 *   (shared map, not an instance: each player gets their own maze and statue while one is free).
 * - Telekinetic Grab on your Maze Guardian statue ([TelegrabHooks.npc]) pulls it towards the side
 *   of the maze you stand on until it hits a wall; from a corner the cast is wasted (runes and xp
 *   still count, the Wiki). The statue can't be grabbed again while it slides.
 * - Statue Observe toggles an overhead view (magictraining_tele_camstat); Reset puts it back on
 *   its start tile.
 * - The statue stopping on the pad solves the maze: 2 Telekinetic points and 250 Magic xp; every
 *   fifth maze adds 8 points, 1,000 xp, 10 law runes and full run energy. The streak survives
 *   leaving the room (the Wiki). The statue becomes the freed Maze Guardian; New-maze moves you on.
 * - The magictraining_tele overlay shows your Telekinetic points and the streak
 *   ([MtaArenaScript]'s HUD pass). The Telekinetic Guardians tell you about the room (transcript).
 * - Leaving by any route drops the maze (a new random one next time); the room has no items of
 *   its own to take. Logging out keeps the maze (and whether it was solved) for the relog; an
 *   unsolved statue starts again from its start tile.
 */
class MtaTelekineticScript
@Inject
constructor(
    private val playerList: PlayerList,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val collision: CollisionFlagMap,
    private val invTypes: InvTypeList,
) : PluginScript() {
    private var cycle = 0

    override fun ScriptContext.startup() {
        val statue = MtaTeleNpcs.statue
        if (!eventBus.isClaimed(NpcEvents.Op1::class.java, statue.id)) onOpNpc1(statue) { observe(it.npc) }
        if (!eventBus.isClaimed(NpcEvents.Op3::class.java, statue.id)) onOpNpc3(statue) { reset(it.npc) }
        val freed = MtaTeleNpcs.freed
        if (!eventBus.isClaimed(NpcEvents.Op1::class.java, freed.id)) onOpNpc1(freed) { newMaze(it.npc) }
        val guardian = MtaTeleNpcs.guardian
        if (!eventBus.isClaimed(NpcEvents.Op1::class.java, guardian.id)) {
            onOpNpc1(guardian) { guardian(it.npc) }
        }
        TelegrabHooks.npc(
            owns = { npc -> npc.id == MtaTeleNpcs.statue.id },
            refuse = { access, npc -> access.refuseGrab(npc) },
            grabbed = { access, npc -> access.grabbed(npc) },
        )
        onEvent<GameLifecycle.LateCycle> { tick() }
        onPlayerLogout {
            // Keeps the maze (and the solved flag) for the relog; the statue goes.
            val session = MtaTelekinetic.forget(player)
            if (session != null) despawn(session)
            VarPlayerIntMapSetter.set(player, MtaTeleVarbits.camstat, 0)
            MtaTelekinetic.hudClosed(player)
        }
    }

    /* Sessions: starting, sliding and leaving */

    private fun tick() {
        cycle++
        for (player in playerList) {
            val inside = MtaTelekinetic.inRoom(player.coords)
            val session = MtaTelekinetic.session(player)
            if (inside && session == null) {
                start(player)
            } else if (!inside && session != null) {
                leave(player, session)
            } else if (session != null) {
                slideStep(player, session)
            }
        }
    }

    /** Starts the maze saved for the player (entry or relog), or the nearest one. */
    private fun start(player: Player) {
        val maze = MtaTelekinetic.savedMaze(player) ?: MtaTelekinetic.nearestMaze(player.coords)
        MtaTelekinetic.saveMaze(player, maze)
        val session = MtaTeleSession(maze)
        MtaTelekinetic.begin(player, session)
        VarPlayerIntMapSetter.set(player, MtaTeleVarbits.camstat, 0)
        val data = MtaTeleRules.MAZES[maze]
        session.npc =
            if (player.vars[MtaTeleVarbits.solved] == 1) {
                spawn(MtaTeleNpcs.freed, data.pad)
            } else {
                spawn(MtaTeleNpcs.statue, data.start)
            }
    }

    private fun leave(player: Player, session: MtaTeleSession) {
        MtaTelekinetic.forget(player)
        despawn(session)
        if (player.vars[MtaTeleVarbits.camstat] == 1) Camera.camReset(player)
        VarPlayerIntMapSetter.set(player, MtaTeleVarbits.camstat, 0)
        // The Wiki: leaving drops the maze (a new random one next time); the streak stays.
        VarPlayerIntMapSetter.set(player, MtaTeleVarbits.solved, 0)
        MtaTelekinetic.clearMaze(player)
    }

    private fun spawn(type: NpcType, coords: CoordGrid): Npc {
        val npc =
            Npc(npcTypes[type], coords).apply {
                mode = NpcMode.None
                // The 2024 change: the guardian moves faster.
                defaultMoveSpeed = MoveSpeed.Run
            }
        npcRepo.add(npc, Int.MAX_VALUE)
        return npc
    }

    private fun despawn(session: MtaTeleSession) {
        val npc = session.npc ?: return
        session.npc = null
        session.dest = null
        if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
    }

    private fun slideStep(player: Player, session: MtaTeleSession) {
        val dest = session.dest ?: return
        val npc = session.npc ?: return
        if (npc.coords != dest) {
            if (cycle < session.arriveBy) return
            // Authored: a slide the walker couldn't finish lands anyway (the walls are the map's).
            npc.telejump(collision, dest)
        }
        session.dest = null
        npc.resetTransmog()
        if (dest == MtaTeleRules.MAZES[session.maze].pad) solve(player, session)
    }

    /* Telekinetic Grab on the statue (TelegrabHooks.npc) */

    /** Before any runes: someone else's statue, or one already sliding, does nothing. */
    private fun ProtectedAccess.refuseGrab(npc: Npc): Boolean {
        val session = MtaTelekinetic.session(player)
        if (session == null || session.npc !== npc) {
            mes("That isn't your statue.") // Authored (not Wiki)
            return true
        }
        return session.dest != null
    }

    private fun ProtectedAccess.grabbed(npc: Npc) {
        val session = MtaTelekinetic.session(player) ?: return
        if (session.npc !== npc || session.dest != null || !npc.isSlotAssigned) return
        val maze = MtaTeleRules.MAZES[session.maze]
        // A corner (or a cast from anywhere off the maze's four sides) wastes the cast (the Wiki).
        val dir = MtaTeleRules.side(maze, player.coords.x, player.coords.z) ?: return
        val dest = MtaTeleRules.slide(maze, npc.coords, dir)
        if (dest == npc.coords) return
        session.dest = dest
        session.arriveBy = cycle + npc.coords.chebyshevDistance(dest) + SLIDE_GRACE
        npc.transmog(npcTypes[MtaTeleNpcs.moving], Int.MAX_VALUE)
        npc.walk(dest)
        npc.moveSpeed = MoveSpeed.Run
    }

    /* Solving */

    private fun solve(player: Player, session: MtaTeleSession) {
        if (player.vars[MtaTeleVarbits.solved] == 1) return
        VarPlayerIntMapSetter.set(player, MtaTeleVarbits.solved, 1)
        val streak = MtaTelekinetic.streak(player) + 1
        val bonus = MtaTeleRules.isBonus(streak)
        // The one reward credit: base points through the minigame multiplier, once.
        MtaPoints.add(player, MtaRoom.Telekinetic, player.minigamePoints(MtaTeleRules.points(streak)))
        player.statAdvance(stats.magic, MtaTeleRules.xp(streak))
        if (bonus) {
            val laws = MtaTeleRules.BONUS_LAWS
            val paid =
                player.invAdd(player.inv, MtaTeleObjs.law_rune, laws).success ||
                    player.invAdd(bankOf(player), MtaTeleObjs.law_rune, laws).success
            player.runEnergy = constants.run_max_energy
            MtaTelekinetic.setStreak(player, 0)
            // Authored (not Wiki): the 2024 messages aren't documented.
            player.mes("Congratulations! You've solved five mazes in a row and earned bonus Pizazz Points.")
            if (paid) player.mes("You are rewarded with 10 law runes and your run energy is restored.")
        } else {
            MtaTelekinetic.setStreak(player, streak)
            // Authored (not Wiki).
            player.mes("Congratulations! You have solved the maze. Mazes solved towards the bonus: $streak/5.")
        }
        // The statue turns back into the guardian (Telekinetic Guardian: "the statue will change
        // back into the Guardian").
        despawn(session)
        session.npc = spawn(MtaTeleNpcs.freed, MtaTeleRules.MAZES[session.maze].pad)
        MtaTelekinetic.refresh(player)
        MtaHud.refresh(player)
    }

    private fun bankOf(player: Player): Inventory = player.invMap.getOrPut(invTypes[invs.bank])

    /* Maze Guardian ops */

    private fun ProtectedAccess.observe(npc: Npc) {
        val session = MtaTelekinetic.session(player)
        if (session == null || session.npc !== npc) {
            mes("That isn't your statue.") // Authored (not Wiki)
            return
        }
        // The Telekinetic Guardian: "return your view to normal by selecting the same option again".
        if (vars[MtaTeleVarbits.camstat] == 1) {
            VarPlayerIntMapSetter.set(player, MtaTeleVarbits.camstat, 0)
            camReset()
            return
        }
        VarPlayerIntMapSetter.set(player, MtaTeleVarbits.camstat, 1)
        val maze = MtaTeleRules.MAZES[session.maze]
        // Authored (not Wiki): the camera values; high above the floor, a little south of it.
        camMoveTo(CoordGrid(maze.centre.x, maze.z0 - CAM_BACK, maze.level), CAM_HEIGHT, CAM_RATE, CAM_RATE2)
        camLookAt(maze.centre, 0, CAM_RATE, CAM_RATE2)
    }

    private fun ProtectedAccess.reset(npc: Npc) {
        val session = MtaTelekinetic.session(player)
        if (session == null || session.npc !== npc) {
            mes("That isn't your statue.") // Authored (not Wiki)
            return
        }
        session.dest = null
        npc.resetTransmog()
        npc.telejump(collision, MtaTeleRules.MAZES[session.maze].start)
    }

    /** New-maze: on to another free maze (the statue of the old one goes). */
    private fun ProtectedAccess.newMaze(npc: Npc) {
        val session = MtaTelekinetic.session(player)
        if (session == null || session.npc !== npc) {
            mes("That isn't your guardian.") // Authored (not Wiki)
            return
        }
        if (vars[MtaTeleVarbits.camstat] == 1) camReset()
        MtaTelekinetic.forget(player)
        despawn(session)
        // ProtectedAccess.random (the game's GameRandom).
        val next = MtaTelekinetic.entry(player, random, except = session.maze)
        telejump(next)
        start(player)
    }

    /* Telekinetic Guardian (Transcript:Telekinetic Guardian) */

    private suspend fun ProtectedAccess.guardian(npc: Npc) {
        startDialogue(npc) {
            chatPlayer(neutral, "Hi.")
            chatNpc(neutral, "Greetings young one. What is it you wish to know?")
            guardianOptions()
        }
    }

    private suspend fun Dialogue.guardianOptions() {
        while (true) {
            val choice =
                choice4(
                    "What do I have to do in this room?",
                    1,
                    "What are the rewards?",
                    2,
                    "Got any tips that may help me?",
                    3,
                    "Thanks, bye!",
                    4,
                )
            when (choice) {
                1 -> {
                    chatPlayer(quiz, "What do I have to do in this room?")
                    chatNpc(
                        neutral,
                        "In this room you will see a maze within which one of my fellow Guardians " +
                            "has been turned to stone for the purposes of this exercise. You must " +
                            "move the statue using your telekinetic grab spell to the exit square at",
                    )
                    chatNpc(
                        neutral,
                        "the edge of the maze to bring the Guardian back to life. Simply stand on " +
                            "the side that you wish for the statue to travel towards and cast the " +
                            "spell on the statue. Once you have solved the maze, the statue will change back",
                    )
                    chatNpc(
                        neutral,
                        "into the Guardian and he will award you with Telekinetic Pizazz Points and " +
                            "teleport you to the next maze. You can switch to a better view of the " +
                            "maze by selecting the 'Observe' option on the statue and return",
                    )
                    chatNpc(
                        neutral,
                        "your view to normal by selecting the same option again. There is also a " +
                            "'Reset' option on the statue just in case things aren't going too well.",
                    )
                }
                2 -> {
                    chatPlayer(quiz, "What are the rewards?")
                    chatNpc(
                        neutral,
                        "As well as the experience in casting magic, you will get Telekinetic Pizazz " +
                            "Points for each maze successfully solved and bonus points for completing " +
                            "five mazes in a row without returning to the entrance.",
                    )
                }
                3 -> {
                    chatPlayer(quiz, "Got any tips that may help me?")
                    chatNpc(
                        neutral,
                        "Have a good look at the maze before you try to solve it because this can " +
                            "save you time and runes required to navigate the maze. Although you will " +
                            "still be getting magic experience for moving the statue incorrectly, you",
                    )
                    chatNpc(
                        neutral,
                        "won't be progressing towards collecting Telekinetic Pizazz Points. Lastly, " +
                            "all the mazes can be solved in ten moves or less.",
                    )
                }
                else -> {
                    chatPlayer(neutral, "Thanks, bye!")
                    chatNpc(neutral, "Use what you've learned, young one.")
                    return
                }
            }
        }
    }

    private companion object {
        /** Extra ticks a slide may take before it is landed by force. */
        const val SLIDE_GRACE = 3

        // Authored (not Wiki): the Observe camera.
        const val CAM_BACK = 3
        const val CAM_HEIGHT = 2200
        const val CAM_RATE = 2
        const val CAM_RATE2 = 10
    }
}

/** One player's maze while they are in the theatre (in memory; the maze index is also saved). */
internal class MtaTeleSession(val maze: Int) {
    /** The statue (unsolved) or the freed guardian (solved). */
    var npc: Npc? = null
    /** Where the sliding statue stops (null while it stands still). */
    var dest: CoordGrid? = null
    var arriveBy: Int = 0
}

/** The room's shared state: sessions, the saved maze and streak, entry and the overlay. */
internal object MtaTelekinetic {
    /** Identity-keyed; cleared on leaving and logout. */
    private val sessions = HashMap<Player, MtaTeleSession>()
    private val hud = HashSet<Player>()

    /** The theatre: every maze room on levels 0-2 north of the other rooms (core's split too). */
    fun inRoom(coords: CoordGrid): Boolean =
        coords.level in 0..2 &&
            coords.x in ROOM_MIN_X..ROOM_MAX_X &&
            coords.z in ROOM_MIN_Z..ROOM_MAX_Z

    fun session(player: Player): MtaTeleSession? = sessions[player]

    fun begin(player: Player, session: MtaTeleSession) {
        sessions[player] = session
    }

    fun forget(player: Player): MtaTeleSession? = sessions.remove(player)

    /** The maze closest to [coords] on its level (a relog without a saved maze). */
    fun nearestMaze(coords: CoordGrid): Int {
        var best = 0
        var bestDistance = Int.MAX_VALUE
        for ((index, maze) in MtaTeleRules.MAZES.withIndex()) {
            val dx = maxOf(maze.x0 - coords.x, 0, coords.x - maze.x1)
            val dz = maxOf(maze.z0 - coords.z, 0, coords.z - maze.z1)
            val distance = maxOf(dx, dz) + if (maze.level == coords.level) 0 else LEVEL_PENALTY
            if (distance < bestDistance) {
                best = index
                bestDistance = distance
            }
        }
        return best
    }

    /**
     * Picks a random maze nobody is in (any maze when all ten are taken), saves it and returns its
     * mat. Clears the solved flag (a new maze). Used by the theatre portal and New-maze.
     */
    fun entry(player: Player, random: GameRandom, except: Int = -1): CoordGrid {
        val busy = sessions.entries.filter { it.key !== player }.map { it.value.maze }.toSet()
        val free = MtaTeleRules.MAZES.indices.filter { it != except && it !in busy }
        val pool = free.ifEmpty { MtaTeleRules.MAZES.indices.filter { it != except } }
        val maze = pool[random.of(pool.size)]
        VarPlayerIntMapSetter.set(player, MtaTeleVarbits.solved, 0)
        saveMaze(player, maze)
        return MtaTeleRules.MAZES[maze].mat
    }

    /*
     * The saved maze and the streak share magictraining_tele_points_old (13 bits, Perm):
     * bits 0-2 the streak (0..4), bits 3-6 the maze index + 1 (0 = none).
     */

    fun streak(player: Player): Int = player.vars[MtaTeleVarbits.streak] and STREAK_MASK

    fun setStreak(player: Player, streak: Int) {
        val packed = (player.vars[MtaTeleVarbits.streak] and STREAK_MASK.inv()) or (streak and STREAK_MASK)
        VarPlayerIntMapSetter.set(player, MtaTeleVarbits.streak, packed)
    }

    fun savedMaze(player: Player): Int? {
        val stored = player.vars[MtaTeleVarbits.streak] shr MAZE_SHIFT
        return if (stored in 1..MtaTeleRules.MAZES.size) stored - 1 else null
    }

    fun saveMaze(player: Player, maze: Int) {
        val packed = streak(player) or ((maze + 1) shl MAZE_SHIFT)
        VarPlayerIntMapSetter.set(player, MtaTeleVarbits.streak, packed)
    }

    fun clearMaze(player: Player) {
        VarPlayerIntMapSetter.set(player, MtaTeleVarbits.streak, streak(player))
    }

    /* Overlay (magictraining_tele) */

    fun isHudOpen(player: Player): Boolean = player in hud

    fun hudOpened(player: Player) {
        hud += player
        refresh(player)
    }

    fun hudClosed(player: Player) {
        hud -= player
    }

    fun refresh(player: Player) {
        if (player !in hud) {
            return
        }
        player.ifSetText(MtaTeleComponents.points, MtaPoints.get(player, MtaRoom.Telekinetic).toString())
        player.ifSetText(MtaTeleComponents.solved, streak(player).toString())
    }

    private const val STREAK_MASK = 0x7
    private const val MAZE_SHIFT = 3
    private const val LEVEL_PENALTY = 1000

    /** Region 13463 north of core's Telekinetic split (z 9670; the other rooms are near 9640). */
    private const val ROOM_MIN_X = 3328
    private const val ROOM_MAX_X = 3391
    private const val ROOM_MIN_Z = 9670
    private const val ROOM_MAX_Z = 9727
}
