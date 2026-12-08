package org.rsmod.content.minigames.castlewars

import jakarta.inject.Inject
import java.util.WeakHashMap
import org.rsmod.api.death.PlayerDeath
import org.rsmod.api.invtx.invAdd
import org.rsmod.api.player.features.minigamePoints
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Castle Wars (OSRS Wiki "Castle Wars"; manager 12-07: Ryan plays solo, so the other team is npc
 * opponents). Each player runs their own game, like Guardians of the Rift:
 * - The lobby portals (Saradomin, Zamorak, Guthix = either team) take you to your team's waiting
 *   room wearing its cloak. Capes and food may not be taken in (Wiki "Restrictions").
 * - The game starts [WAIT_TICKS] later (2 minutes: the Wiki's non-Castle-Wars-world wait) in your
 *   team's respawn room and lasts [GAME_TICKS] (20 minutes).
 * - Dying in the game keeps everything (a safe minigame) and respawns you in the respawn room.
 * - At the end: tickets by the Wiki's non-Castle-Wars-world table (a shut-out win 3/1, a win 2/1, a
 *   0-0 draw 1, a scoring draw 2), only after [MIN_PLAYED_TICKS] (15 minutes) in the game and only
 *   with a free inventory slot, scaled by the minigame point multiplier. Lanthus's reward shop
 *   stays free (Ryan's call; tickets are shown, harmless).
 * - Leaving (the portals, logging out, or getting out of the area any other way) ends the game
 *   without tickets; the cloak is taken back.
 *
 * Not yet: flags and score, npc opponents, the Ardougne Elite barrage, barricades, tunnels, rocks,
 * the catapult, bandages and the supply tables, the overlays.
 */
class CastleWarsScript
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val collision: CollisionFlagMap,
    private val playerDeath: PlayerDeath,
) : PluginScript() {
    internal enum class Team(
        val waiting: CoordGrid,
        val respawn: CoordGrid,
        val cloak: () -> Int,
        val godName: String,
    ) {
        Saradomin(SARA_WAITING, SARA_RESPAWN, { CwObjs.cloak_saradomin.id }, "Saradomin"),
        Zamorak(ZAM_WAITING, ZAM_RESPAWN, { CwObjs.cloak_zamorak.id }, "Zamorak"),
    }

    internal class Game(val team: Team) {
        var tick = 0
        var playing = false
        var playedTicks = 0
        var score = 0
        var enemyScore = 0
    }

    private val games = WeakHashMap<Player, Game>()

    override fun ScriptContext.startup() {
        onOpLoc1(CwLocs.saradomin_portal) { join(Team.Saradomin) }
        onOpLoc1(CwLocs.zamorak_portal) { join(Team.Zamorak) }
        onOpLoc1(CwLocs.guthix_portal) { join(null) }
        onOpLoc1(CwLocs.saradomin_exit) { leave("You leave the waiting room.") }
        onOpLoc1(CwLocs.zamorak_exit) { leave("You leave the waiting room.") }
        onOpLoc1(CwLocs.saradomin_quit) { leave("You leave the game.") }
        onOpLoc1(CwLocs.zamorak_quit) { leave("You leave the game.") }
        onPlayerSoftTimer(CwTimers.tick) { player.gameTick() }
        onPlayerLogout { player.logoutGame() }
        onPlayerLogin { player.loginCleanup() }
        playerDeath.registerRespawn { player -> respawnFor(player) }
    }

    internal fun gameOf(player: Player): Game? = games[player]

    private fun respawnFor(player: Player): CoordGrid? {
        val game = games[player] ?: return null
        return walkable(if (game.playing) game.team.respawn else game.team.waiting)
    }

    private fun ProtectedAccess.join(choice: Team?) {
        if (games[player] != null) {
            mes("You're already in a game.")
            return
        }
        if (player.worn[Wearpos.Back.slot] != null) {
            mes("You can't wear a cape into the Castle Wars arena.")
            return
        }
        val food = player.inv.firstOrNull { it != null && isFood(it) }
        if (food != null) {
            mes("You may not take food into the arena.")
            return
        }
        // Solo: both teams are always even, so the Guthix portal picks at random.
        val team = choice ?: if (random.of(2) == 0) Team.Saradomin else Team.Zamorak
        player.worn[Wearpos.Back.slot] = InvObj(team.cloak(), 1)
        games[player] = Game(team)
        telejump(walkable(team.waiting))
        mes("You join the ${team.godName} team. The next game starts in 2 minutes.")
        player.softTimer(CwTimers.tick, 1)
    }

    /** The pin, or the nearest walkable tile to it (the pins are read off the map by hand). */
    private fun walkable(pin: CoordGrid): CoordGrid {
        if (!collision.isZoneAllocated(pin.x, pin.z, pin.level)) return pin
        for (r in 0..3) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) != r) continue
                    val c = pin.translate(dx, dz)
                    val flags = collision[c.x, c.z, c.level]
                    if ((flags and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0) return c
                }
            }
        }
        return pin
    }

    private fun isFood(obj: InvObj): Boolean =
        objTypes[obj].iop.any { it.equals("Eat", ignoreCase = true) }

    private fun ProtectedAccess.leave(message: String) {
        val game = games.remove(player)
        takeCloaks(player)
        telejump(walkable(LOBBY))
        if (game != null) mes(message)
    }

    private fun Player.gameTick() {
        val game = games[this] ?: return clearSoftTimer(CwTimers.tick)
        if (!coords.inCastleWars()) {
            games.remove(this)
            takeCloaks(this)
            clearSoftTimer(CwTimers.tick)
            mes("You have left Castle Wars.")
            return
        }
        game.tick++
        if (!game.playing) {
            if (game.tick == WAIT_TICKS - MINUTE) mes("The next game starts in 1 minute.")
            if (game.tick >= WAIT_TICKS) startGame(game)
            return
        }
        game.playedTicks++
        val left = GAME_TICKS - game.playedTicks
        if (left > 0 && left % (5 * MINUTE) == 0) mes("${left / MINUTE} minutes remain.")
        if (left == MINUTE) mes("1 minute remains.")
        if (left <= 0) endGame(game)
    }

    private fun Player.startGame(game: Game) {
        game.playing = true
        game.playedTicks = 0
        PathingEntityCommon.teleport(this, collision, walkable(game.team.respawn))
        mes("The game has begun! Take the enemy standard back to your own.")
    }

    private fun Player.endGame(game: Game) {
        games.remove(this)
        clearSoftTimer(CwTimers.tick)
        takeCloaks(this)
        PathingEntityCommon.teleport(this, collision, walkable(LOBBY))
        val result =
            when {
                game.score > game.enemyScore -> "You are victorious!"
                game.score < game.enemyScore -> "You were slaughtered..."
                else -> "You have met your equal."
            }
        mes("The game is over. ${game.team.godName} ${game.score} - ${game.enemyScore}. $result")
        if (game.playedTicks < MIN_PLAYED_TICKS) return
        val tickets = tickets(game.score, game.enemyScore)
        val count = minigamePoints(tickets)
        if (invAdd(inv, CwObjs.ticket, count).failure) {
            mes("You have no space for your Castle Wars tickets.")
            return
        }
        mes("You receive $count Castle Wars ${if (count == 1) "ticket" else "tickets"}.")
    }

    private fun Player.logoutGame() {
        if (games.remove(this) != null || coords.inCastleWars()) {
            takeCloaks(this)
            if (coords.inCastleWars()) coords = LOBBY
        }
    }

    /** Login: no game survives one. Inside the arena or the waiting rooms, back to the lobby. */
    private fun Player.loginCleanup() {
        takeCloaks(this)
        if (coords.inCastleWars()) {
            PathingEntityCommon.teleport(this, collision, walkable(LOBBY))
            mes("The game ended while you were away.")
        }
    }

    internal companion object {
        const val MINUTE = 100
        const val WAIT_TICKS = 2 * MINUTE
        const val GAME_TICKS = 20 * MINUTE
        const val MIN_PLAYED_TICKS = 15 * MINUTE

        /** The lobby, by the portals. */
        val LOBBY = CoordGrid(2440, 3089, 0)
        val SARA_WAITING = CoordGrid(2377, 9489, 0)
        val ZAM_WAITING = CoordGrid(2421, 9526, 0)
        /** The respawn rooms (the spawn ladders' floor). */
        val SARA_RESPAWN = CoordGrid(2427, 3076, 1)
        val ZAM_RESPAWN = CoordGrid(2372, 3131, 1)

        /** Wiki "Rewards", non-Castle-Wars worlds. */
        fun tickets(score: Int, enemy: Int): Int =
            when {
                score > enemy && enemy == 0 -> 3
                score > enemy -> 2
                score < enemy && score == 0 -> 1
                score < enemy -> 1
                score == 0 -> 1
                else -> 2
            }

        fun CoordGrid.inCastleWars(): Boolean =
            (x in 2368..2431 && z in 3072..3135) || (x in 2360..2432 && z in 9470..9540)

        fun takeCloaks(player: Player) {
            val cloaks = setOf(CwObjs.cloak_saradomin.id, CwObjs.cloak_zamorak.id)
            val back = player.worn[Wearpos.Back.slot]
            if (back != null && back.id in cloaks) player.worn[Wearpos.Back.slot] = null
            for (slot in player.inv.indices) {
                val obj = player.inv[slot] ?: continue
                if (obj.id in cloaks) player.inv[slot] = null
            }
        }
    }
}
