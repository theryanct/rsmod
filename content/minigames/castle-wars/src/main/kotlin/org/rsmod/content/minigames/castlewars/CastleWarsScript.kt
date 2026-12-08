package org.rsmod.content.minigames.castlewars

import jakarta.inject.Inject
import java.util.WeakHashMap
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.PlayerDeath
import org.rsmod.api.invtx.invAdd
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.features.minigamePoints
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.spells.events.CastleWarsBarrageEvent
import org.rsmod.api.spells.events.SpellHitEvent
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.util.UncheckedType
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
 * - Flags: Capture on the enemy standard (its roof) wields its banner; Capture on your own standard
 *   while carrying it scores. Dying, leaving or the game ending puts the banner back.
 * - Opponents: four Battle mages of the other god (aggressive, Mage Arena's) guard their castle and
 *   the field. They don't take your flag (solo), so a game you score in is a shut-out win.
 * - Ardougne Elite: an Ice Barrage landing on one of them publishes [CastleWarsBarrageEvent].
 *
 * Not yet: the standards' empty-stand look while carried, barricades, tunnels, rocks, the catapult,
 * bandages and the supply tables, the overlays.
 */
@OptIn(UncheckedType::class)
class CastleWarsScript
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val collision: CollisionFlagMap,
    private val playerDeath: PlayerDeath,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val eventBus: EventBus,
    private val locRepo: org.rsmod.api.repo.loc.LocRepository,
    private val hitModifier: org.rsmod.api.npc.hit.modifier.NpcHitModifier,
) : PluginScript() {
    internal enum class Team(
        val waiting: CoordGrid,
        val respawn: CoordGrid,
        val cloak: () -> Int,
        val godName: String,
        /** The banner obj a player carries away from this team's standard. */
        val banner: () -> Int,
        /** The npc type this team fields against a solo player of the other team. */
        val soldier: () -> Int,
    ) {
        Saradomin(
            SARA_WAITING,
            SARA_RESPAWN,
            { CwObjs.cloak_saradomin.id },
            "Saradomin",
            { CwObjs.banner_saradomin.id },
            { CwNpcs.saradomin_mage.id },
        ),
        Zamorak(
            ZAM_WAITING,
            ZAM_RESPAWN,
            { CwObjs.cloak_zamorak.id },
            "Zamorak",
            { CwObjs.banner_zamorak.id },
            { CwNpcs.zamorak_mage.id },
        );

        val enemy: Team
            get() = if (this == Saradomin) Zamorak else Saradomin
    }

    internal class Game(val team: Team) {
        var tick = 0
        var playing = false
        var playedTicks = 0
        var score = 0
        var enemyScore = 0
        /** The player carries the enemy banner. */
        var carrying = false
        val opponents = ArrayList<Npc>()
        val barricades = ArrayList<Npc>()
        /** Tunnel rocks mined away this game (restored by Collapse or when the game ends). */
        val cleared = HashMap<CoordGrid, org.rsmod.game.loc.LocInfo>()
    }

    // transient: the running game; logout ends it and login moves the player out and takes
    // supplies.
    private val games = WeakHashMap<Player, Game>()

    override fun ScriptContext.startup() {
        onOpLoc1(CwLocs.saradomin_portal) { join(Team.Saradomin) }
        onOpLoc1(CwLocs.zamorak_portal) { join(Team.Zamorak) }
        onOpLoc1(CwLocs.guthix_portal) { join(null) }
        onOpLoc1(CwLocs.saradomin_exit) { leave("You leave the waiting room.") }
        onOpLoc1(CwLocs.zamorak_exit) { leave("You leave the waiting room.") }
        onOpLoc1(CwLocs.saradomin_quit) { leave("You leave the game.") }
        onOpLoc1(CwLocs.zamorak_quit) { leave("You leave the game.") }
        onOpLoc1(CwLocs.saradomin_standard) { standard(Team.Saradomin) }
        onOpLoc1(CwLocs.zamorak_standard) { standard(Team.Zamorak) }
        onEvent<SpellHitEvent> { barrageHit(caster, target, spell.id) }
        supplyTable(CwLocs.table_bandages_saradomin) { CwObjs.bandages }
        supplyTable(CwLocs.table_bandages_zamorak) { CwObjs.bandages }
        supplyTable(CwLocs.table_barricades) { CwObjs.barricade }
        supplyTable(CwLocs.table_rocks) { CwObjs.rock }
        supplyTable(CwLocs.table_rope) { CwObjs.rope }
        supplyTable(CwLocs.table_potion) { CwObjs.explosive_potion }
        supplyTable(CwLocs.table_pickaxes) { CwObjs.pickaxe }
        supplyTable(CwLocs.table_buckets) { CwObjs.bucket }
        onOpHeld1(CwObjs.bandages) { bandage(it.slot) }
        onOpHeld1(CwObjs.barricade) { setUpBarricade(it.slot) }
        onOpNpc3(CwNpcs.barricade_saradomin) { burn(it.npc) }
        onOpNpc3(CwNpcs.barricade_zamorak) { burn(it.npc) }
        onOpLoc1(CwLocs.tunnel_rocks) { mineRocks(it.loc) }
        onOpLoc1(CwLocs.cave_wall) { collapse(it.loc.coords) }
        onOpLoc1(CwLocs.catapult_saradomin) { catapult(Team.Saradomin) }
        onOpLoc1(CwLocs.catapult_zamorak) { catapult(Team.Zamorak) }
        onPlayerSoftTimer(CwTimers.tick) { player.gameTick() }
        onPlayerLogout { player.logoutGame() }
        onPlayerLogin { player.loginCleanup() }
        playerDeath.registerRespawn { player -> respawnFor(player) }
    }

    internal fun gameOf(player: Player): Game? = games[player]

    private fun respawnFor(player: Player): CoordGrid? {
        val game = games[player] ?: return null
        if (game.carrying) dropBanner(player, game)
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

    /**
     * Capture on a standard: the enemy's takes its banner (wielded, Wiki "Flag holding"); your own,
     * while carrying the enemy banner, scores a point and puts that banner back on its stand.
     */
    private fun ProtectedAccess.standard(owner: Team) {
        val game = games[player]
        if (game == null || !game.playing) {
            mes("You can only do that during a game.")
            return
        }
        if (owner == game.team) {
            if (!game.carrying) {
                mes("Bring the ${owner.enemy.godName} standard here to score.")
                return
            }
            dropBanner(player, game)
            game.score++
            val score = "${game.team.godName} ${game.score} - ${game.enemyScore}"
            mes("You capture the ${owner.enemy.godName} standard! $score.")
            return
        }
        if (game.carrying) {
            mes("You're already carrying their standard.")
            return
        }
        val hands = listOf(Wearpos.RightHand.slot, Wearpos.LeftHand.slot)
        val held = hands.count { player.worn[it] != null }
        if (player.inv.count { it == null } < held) {
            mes("You need free inventory space to hold the standard.")
            return
        }
        for (slot in hands) {
            val obj = player.worn[slot] ?: continue
            player.worn[slot] = null
            val free = player.inv.indexOfFirst { it == null }
            player.inv[free] = obj
        }
        player.worn[Wearpos.RightHand.slot] = InvObj(owner.banner(), 1)
        game.carrying = true
        mes("You take the ${owner.godName} standard! Take it back to your own.")
    }

    /** A supply table (Wiki "Tools"): Take-from gives 1, Take-5 five, only during a game. */
    private fun ScriptContext.supplyTable(
        table: org.rsmod.game.type.loc.LocType,
        obj: () -> org.rsmod.game.type.obj.ObjType,
    ) {
        onOpLoc1(table) { takeSupplies(obj(), 1) }
        onOpLoc2(table) { takeSupplies(obj(), 5) }
    }

    private fun ProtectedAccess.takeSupplies(obj: org.rsmod.game.type.obj.ObjType, count: Int) {
        val game = games[player]
        if (game == null || !game.playing) {
            mes("You can only take supplies during a game.")
            return
        }
        val free = player.inv.count { it == null }
        val stack = objTypes[obj].stackable
        val give = if (stack) count else minOf(count, free)
        if (give == 0 || invAdd(inv, obj, give).failure) {
            mes("You don't have enough inventory space.")
            return
        }
    }

    /** Wiki "Bandages": heal 10% of max Hitpoints (Castle Wars'). */
    private fun ProtectedAccess.bandage(slot: Int) {
        val obj = inv[slot] ?: return
        if (obj.id != CwObjs.bandages.id) return
        inv[slot] = if (obj.count > 1) InvObj(obj.id, obj.count - 1) else null
        statHeal(stats.hitpoints, 0, 10)
        mes("You use the bandages.")
    }

    /**
     * Wiki "Barricades": set one up on your tile (inside the arena, 10 per team), then step off it.
     * Anyone can Attack (50 Hitpoints) or Burn one (a tinderbox).
     */
    private fun ProtectedAccess.setUpBarricade(slot: Int) {
        val game = games[player]
        if (game == null || !game.playing || !player.coords.inArena()) {
            mes("You can only set up barricades in the arena during a game.")
            return
        }
        game.barricades.removeAll { !it.isSlotAssigned }
        if (game.barricades.size >= MAX_BARRICADES) {
            mes("Your team already has $MAX_BARRICADES barricades set up.")
            return
        }
        val obj = inv[slot] ?: return
        if (obj.id != CwObjs.barricade.id) return
        inv[slot] = if (obj.count > 1) InvObj(obj.id, obj.count - 1) else null
        val type =
            if (game.team == Team.Saradomin) CwNpcs.barricade_saradomin
            else CwNpcs.barricade_zamorak
        val here = player.coords
        val npc = Npc(npcTypes[type], here)
        npcRepo.add(npc, GAME_TICKS + MINUTE)
        game.barricades += npc
        val step = listOf(here.translate(-1, 0), here.translate(1, 0), here.translate(0, -1))
        telejump(step.firstOrNull { walkableTile(it) } ?: here.translate(0, 1))
    }

    private fun walkableTile(c: CoordGrid): Boolean =
        !collision.isZoneAllocated(c.x, c.z, c.level) ||
            (collision[c.x, c.z, c.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0

    private fun ProtectedAccess.burn(barricade: Npc) {
        if (inv.count { it?.id == CwObjs.tinderbox.id } == 0) {
            mes("You need a tinderbox to set the barricade alight.")
            return
        }
        val burning =
            if (barricade.id == CwNpcs.barricade_saradomin.id) {
                CwNpcs.barricade_burning_saradomin
            } else {
                CwNpcs.barricade_burning_zamorak
            }
        val at = barricade.coords
        npcRepo.del(barricade, Int.MAX_VALUE)
        npcRepo.add(Npc(npcTypes[burning], at), BURN_TICKS)
        mes("You set the barricade alight.")
    }

    private fun ProtectedAccess.hasPickaxe(): Boolean {
        val held = player.worn[Wearpos.RightHand.slot]
        val all = inv.filterNotNull() + listOfNotNull(held)
        return all.any { objTypes[it]?.internalName?.endsWith("pickaxe") == true }
    }

    /** Wiki "Underground": the rocks at a tunnel mouth are mined away with a pickaxe. */
    private suspend fun ProtectedAccess.mineRocks(rocks: org.rsmod.game.loc.BoundLocInfo) {
        val game = games[player]
        if (game == null || !game.playing) {
            mes("You can only do that during a game.")
            return
        }
        if (!hasPickaxe()) {
            mes("You need a pickaxe to clear these rocks.")
            return
        }
        anim(CwSeqs.mine)
        delay(MINE_TICKS)
        resetAnim()
        val info = org.rsmod.game.loc.LocInfo(rocks.layer, rocks.coords, rocks.entity)
        val left = GAME_TICKS - game.playedTicks
        if (locRepo.del(info, maxOf(left, 1))) {
            game.cleared[rocks.coords] = info
            mes("You clear the rocks.")
        }
    }

    /**
     * Wiki "Collapsible rocks": a pickaxe or an explosive potion brings a tunnel's cave wall down,
     * filling the passage again (the nearest mined-out mouth).
     */
    private fun ProtectedAccess.collapse(wall: CoordGrid) {
        val game = games[player]
        if (game == null || !game.playing) {
            mes("You can only do that during a game.")
            return
        }
        val mouth = game.cleared.keys.minByOrNull { it.chebyshevDistance(wall) }
        if (mouth == null || mouth.chebyshevDistance(wall) > 4) {
            mes("The passage is already blocked.")
            return
        }
        val potion = inv.indexOfFirst { it?.id == CwObjs.explosive_potion.id }
        if (!hasPickaxe() && potion < 0) {
            mes("You need a pickaxe or an explosive potion to collapse the cave wall.")
            return
        }
        if (!hasPickaxe()) inv[potion] = null
        val info = game.cleared.remove(mouth) ?: return
        locRepo.add(info, Int.MAX_VALUE)
        mes("The cave wall collapses!")
    }

    /**
     * Wiki "The catapult": fire a rock (its ammo, from the tables) at the enemy; everyone in the
     * 5x5 impact takes 5-15. The aiming window (x/y up to 30) is a chat menu of the targets that
     * matter here (authored).
     */
    private suspend fun ProtectedAccess.catapult(owner: Team) {
        val game = games[player]
        if (game == null || !game.playing) {
            mes("You can only do that during a game.")
            return
        }
        if (owner != game.team) {
            mes("That's the enemy's catapult.")
            return
        }
        val rock = inv.indexOfFirst { it?.id == CwObjs.rock.id }
        if (rock < 0) {
            mes("You need a rock to fire the catapult.")
            return
        }
        val spots = owner.enemy.guardSpots()
        var aim: CoordGrid? = null
        startDialogue {
            // Authored (not Wiki): the aiming window as a menu.
            aim = choice2("Their castle doors", spots[0], "The middle of the field", spots[3])
        }
        val target = aim ?: return
        val obj = inv[rock] ?: return
        inv[rock] = if (obj.count > 1) InvObj(obj.id, obj.count - 1) else null
        val impact = target.translate(random.of(5) - 2, random.of(5) - 2)
        var hit = 0
        for (npc in game.opponents) {
            if (!npc.isSlotAssigned || npc.coords.chebyshevDistance(impact) > 2) continue
            npc.queueHit(
                player,
                3,
                org.rsmod.game.hit.HitType.Typeless,
                random.of(5, 15),
                hitModifier,
            )
            hit++
        }
        mes(
            if (hit > 0) "The rock crashes down on $hit of them!"
            else "The rock lands without hitting anyone."
        )
    }

    /** Castle Wars' Ardougne Elite barrage: an Ice Barrage landing on an opponent in a game. */
    private fun barrageHit(caster: Player, target: PathingEntity, spell: Int) {
        if (spell != objs.spell_ice_barrage.id) return
        val game = games[caster] ?: return
        if (!game.playing || target !is Npc || target !in game.opponents) return
        eventBus.publish(CastleWarsBarrageEvent(caster, target))
    }

    private fun ProtectedAccess.leave(message: String) {
        val game = games.remove(player)
        if (game != null) endOpponents(player, game)
        takeCloaks(player)
        telejump(walkable(LOBBY))
        if (game != null) mes(message)
    }

    private fun Player.gameTick() {
        val game = games[this] ?: return clearSoftTimer(CwTimers.tick)
        if (!coords.inCastleWars()) {
            games.remove(this)
            endOpponents(this, game)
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
        val enemy = game.team.enemy
        for (spot in enemy.guardSpots()) {
            val npc = Npc(npcTypes.getValue(enemy.soldier()), walkable(spot))
            npcRepo.add(npc, GAME_TICKS + MINUTE)
            game.opponents += npc
        }
        mes("The game has begun! Take the enemy standard back to your own.")
    }

    private fun Player.endGame(game: Game) {
        games.remove(this)
        endOpponents(this, game)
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
        val game = games.remove(this)
        if (game != null) endOpponents(this, game)
        if (game != null || coords.inCastleWars()) {
            takeCloaks(this)
            if (coords.inCastleWars()) coords = LOBBY
        }
    }

    /** Game over for [player]: the opponents go and the banner leaves the player's hands. */
    private fun endOpponents(player: Player, game: Game) {
        if (game.carrying) dropBanner(player, game)
        for (npc in game.opponents + game.barricades) {
            if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
        }
        game.opponents.clear()
        game.barricades.clear()
        for (info in game.cleared.values) locRepo.add(info, Int.MAX_VALUE)
        game.cleared.clear()
        takeSupplies(player)
    }

    /** The carried enemy banner goes back to its standard. */
    private fun dropBanner(player: Player, game: Game) {
        game.carrying = false
        val banner = game.team.enemy.banner()
        val hand = Wearpos.RightHand.slot
        if (player.worn[hand]?.id == banner) player.worn[hand] = null
        for (slot in player.inv.indices) if (player.inv[slot]?.id == banner) player.inv[slot] = null
    }

    /** Game items stay in the game (Wiki: they're removed on leaving). */
    private fun takeSupplies(player: Player) {
        val ids =
            setOf(
                CwObjs.bandages.id,
                CwObjs.barricade.id,
                CwObjs.rock.id,
                CwObjs.rope.id,
                CwObjs.explosive_potion.id,
            )
        for (slot in player.inv.indices) if (player.inv[slot]?.id in ids) player.inv[slot] = null
    }

    /** Login: no game survives one. Inside the arena or the waiting rooms, back to the lobby. */
    private fun Player.loginCleanup() {
        takeCloaks(this)
        takeSupplies(this)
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
        /** Wiki: a team's limit (Castle Wars worlds; all of them here). */
        const val MAX_BARRICADES = 10
        /** Not on the Wiki: how long a burning barricade stays before it's gone. */
        const val BURN_TICKS = 8
        /** Not on the Wiki: how long clearing a tunnel's rocks takes. */
        const val MINE_TICKS = 5

        /** The lobby, by the portals. */
        val LOBBY = CoordGrid(2440, 3089, 0)
        val SARA_WAITING = CoordGrid(2377, 9489, 0)
        val ZAM_WAITING = CoordGrid(2421, 9526, 0)
        /** The respawn rooms (the spawn ladders' floor). */
        val SARA_RESPAWN = CoordGrid(2427, 3076, 1)
        val ZAM_RESPAWN = CoordGrid(2372, 3131, 1)

        /**
         * Where a team's soldiers stand against a solo player: outside its main doors and on the
         * field between the castles (solo-tuned, logged for Ryan: four Battle mages).
         */
        fun Team.guardSpots(): List<CoordGrid> =
            if (this == Team.Zamorak) {
                listOf(
                    CoordGrid(2372, 3116, 0),
                    CoordGrid(2375, 3114, 0),
                    CoordGrid(2390, 3112, 0),
                    CoordGrid(2398, 3106, 0),
                )
            } else {
                listOf(
                    CoordGrid(2427, 3091, 0),
                    CoordGrid(2424, 3093, 0),
                    CoordGrid(2409, 3097, 0),
                    CoordGrid(2401, 3103, 0),
                )
            }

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

        fun CoordGrid.inArena(): Boolean = x in 2368..2431 && z in 3072..3135

        fun CoordGrid.inCastleWars(): Boolean =
            (x in 2368..2431 && z in 3072..3135) || (x in 2360..2432 && z in 9470..9540)

        fun takeCloaks(player: Player) {
            val cloaks =
                setOf(
                    CwObjs.cloak_saradomin.id,
                    CwObjs.cloak_zamorak.id,
                    CwObjs.banner_saradomin.id,
                    CwObjs.banner_zamorak.id,
                )
            val back = player.worn[Wearpos.Back.slot]
            if (back != null && back.id in cloaks) player.worn[Wearpos.Back.slot] = null
            val hand = player.worn[Wearpos.RightHand.slot]
            if (hand != null && hand.id in cloaks) player.worn[Wearpos.RightHand.slot] = null
            for (slot in player.inv.indices) {
                val obj = player.inv[slot] ?: continue
                if (obj.id in cloaks) player.inv[slot] = null
            }
        }
    }
}
