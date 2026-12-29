package org.rsmod.content.bosses.barrows

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.dig.DigSpots
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.bossDropMultiplier
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.player.ui.ifCloseOverlay
import org.rsmod.api.player.ui.ifOpenOverlay
import org.rsmod.api.player.ui.ifSetModel
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.random.shuffledBySeed
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Barrows (OSRS Wiki "Barrows", "Barrows/Strategies", "Chest (Barrows)"): the "barrows" hook of
 * the six brother specs (specs/barrows_*.toml carry their stats and set effects).
 *
 * - Dig on a mound (spade) -> that brother's crypt; the stairs lead back up.
 * - A sarcophagus spawns its brother once per run (leaving despawns him); the run's random tunnel
 *   brother's sarcophagus instead offers the hidden tunnel. The ladders lead out of the tunnels.
 * - Opening the chest raises the tunnel brother if he is not dead; searching it loots it
 *   ([BarrowsLoot]: Wiki rolls, unique chance and reward potential) and ends the run.
 * - Underground the brothers' faces drain 8 Prayer + 1 per brother killed every 30 ticks.
 *
 * State lives in the real client varbits (overlay, RuneLite): `barrows_killed_<brother>`,
 * `barrows_killed_monster` = reward potential (max 1012), `barrows_killed_count` = npcs slain this
 * run, `barrows_chest_open`; `total_barrows_chests` is the chest count. The tunnel brother and the
 * capped monster-level sum are in the custom `barrows_run` varp (world 65815).
 *
 * Tunnels: Wiki-spawned crypt monsters (spawns.toml); their combat levels feed the reward
 * potential. Per Ryan every door is open and there is no puzzle; the "Barrows doors + puzzle"
 * feature (off by default) restores the OSRS doors: a random layout per run, a monster on each
 * door opened (Wiki odds) and the chest-room shape puzzle (a wrong answer reshuffles the doors).
 * The barrows_overlay shows while underground.
 */
class BarrowsScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val locTypes: LocTypeList,
    private val aiInteractions: AiPlayerInteractions,
    private val npcList: NpcList,
    private val bus: EventBus,
    private val locRepo: LocRepository,
    private val players: PlayerList,
    private val diaries: AchievementDiaries,
    private val chestExtras: BarrowsChestExtras,
) : PluginScript() {
    /** Brothers raised for each player this run (despawned when he leaves or logs out). */
    private val raised = HashMap<Int, MutableMap<Brother, Npc>>()

    override fun ScriptContext.startup() {
        // Map locs are loaded before scripts start: open the tunnels (doors off by default).
        syncDoorLocs()
        DigSpots.register { digMound() }
        for (brother in Brother.entries) {
            val sarcophagus = locTypes.values.first { it.internalName == brother.sarcophagus }
            onOpLoc1(sarcophagus) { searchSarcophagus(brother) }
            val stairs = locTypes.values.first { it.internalName == brother.stairs }
            onOpLoc1(stairs) { climbStairs(brother) }
        }
        onOpLoc1(BarrowsLocs.ladder) { climbLadder() }
        onOpLoc1(BarrowsLocs.chest_closed) { openChest() }
        onOpLoc1(BarrowsLocs.chest_open) { searchChest() }
        onOpLoc2(BarrowsLocs.chest_open) { closeChest() }
        for (door in locTypes.values.filter { it.internalName?.let(DOOR::matches) == true }) {
            if (!isLocOpBound(door, 1)) onOpLoc1(door) { passDoor(it.loc.coords, it.loc.angleId) }
        }
        for ((i, button) in BarrowsComponents.answers.withIndex()) onIfModalButton(button) { answerPuzzle(i) }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        onPlayerSoftTimer(BarrowsTimers.drain) { drainPrayer(player) }
        onPlayerLogin {
            syncDoorLocs()
            if (underground(player.coords)) {
                player.softTimer(BarrowsTimers.drain, DRAIN_TICKS)
                player.ifOpenOverlay(BarrowsInterfaces.overlay, components.toplevel_target_overlay_hud, bus)
            }
        }
        onPlayerLogout {
            despawnRaised(player)
            puzzles.remove(player.uid.packed)
            syncDoorLocs(leaving = player)
            // Ryan's rule (2026-12-07, not OSRS): a logout below ground saves you outside, where you
            // went in: a crypt -> that brother's mound, the tunnels -> the surface.
            val here = player.coords
            if (underground(here)) {
                val crypt = Brother.entries.filter { here.level == 3 }.minByOrNull { it.stairsTile().chebyshevDistance(here) }
                player.coords = crypt?.mound() ?: SURFACE
            }
        }
    }

    /* Mounds, crypts, stairs */

    private suspend fun ProtectedAccess.digMound(): Boolean {
        val here = player.coords
        val brother = Brother.entries.firstOrNull { it.mound().chebyshevDistance(here) <= MOUND_RADIUS && here.level == 0 }
            ?: return false
        ensureTunnel(player)
        mes("You've broken into a crypt!")
        // A fixed in-crypt tile: telejumpNear(radius 2) could pick a void tile behind the crypt
        // wall (Ryan at Verac, 12-06).
        telejump(brother.cryptLanding())
        syncDoorLocs()
        player.softTimer(BarrowsTimers.drain, DRAIN_TICKS)
        ifOpenOverlay(BarrowsInterfaces.overlay, components.toplevel_target_overlay_hud)
        return true
    }

    private fun ProtectedAccess.climbStairs(brother: Brother) {
        despawnRaised(player)
        telejumpNear(brother.mound(), radius = 2)
        syncDoorLocs()
        player.clearSoftTimer(BarrowsTimers.drain)
        player.ifCloseOverlay(BarrowsInterfaces.overlay, bus)
    }

    private fun ProtectedAccess.climbLadder() {
        despawnRaised(player)
        VarPlayerIntMapSetter.set(player, BarrowsVarBits.ladder_visible, 0)
        telejumpNear(SURFACE, radius = 3)
        syncDoorLocs()
        player.clearSoftTimer(BarrowsTimers.drain)
        player.ifCloseOverlay(BarrowsInterfaces.overlay, bus)
    }

    /* Sarcophagi and the hidden tunnel */

    private suspend fun ProtectedAccess.searchSarcophagus(brother: Brother) {
        ensureTunnel(player)
        if (tunnelBrother(player) == brother) {
            val enter =
                choice2(
                    "Yeah I'm fearless!", true,
                    "No way, that looks scary!", false,
                    title = "You've found a hidden tunnel, do you want to enter?",
                )
            if (!enter) return
            VarPlayerIntMapSetter.set(player, BarrowsVarBits.ladder_visible, 1)
            telejumpNear(TUNNEL_ENTRANCES[random.of(TUNNEL_ENTRANCES.size)], radius = 2)
            return
        }
        if (killed(player, brother) || raised[player.uid.packed]?.get(brother)?.let(::alive) == true) {
            mes("You don't find anything.")
            return
        }
        raise(player, brother, near = player.coords)
    }

    /* The chest */

    private fun ProtectedAccess.openChest() {
        ensureTunnel(player)
        VarPlayerIntMapSetter.set(player, BarrowsVarBits.chest_open, 1)
        val tunnel = tunnelBrother(player) ?: return
        val up = raised[player.uid.packed]?.get(tunnel)?.let(::alive) == true
        if (!killed(player, tunnel) && !up) raise(player, tunnel, near = player.coords)
    }

    private fun ProtectedAccess.closeChest() {
        VarPlayerIntMapSetter.set(player, BarrowsVarBits.chest_open, 0)
    }

    /**
     * One brother's helm, body, legs and weapon worn, any charge (`_100`..`_0`) or Ahrim's ornament
     * versions; broken pieces can't be worn.
     */
    private fun ProtectedAccess.wearsBarrowsSet(): Boolean {
        val slots = listOf(Wearpos.Hat, Wearpos.Torso, Wearpos.Legs, Wearpos.RightHand)
        val names = slots.map { slot -> player.worn[slot.slot]?.let { objTypes[it].internalName } ?: return false }
        return BARROWS_BROTHERS.any { brother ->
            listOf("head", "body", "legs", "weapon").zip(names).all { (piece, name) ->
                Regex("barrows_${brother}_$piece(_ornament)?(_[0-9]+)?").matches(name ?: "")
            }
        }
    }

    private fun ProtectedAccess.searchChest() {
        val tunnel = tunnelBrother(player)
        if (tunnel != null && raised[player.uid.packed]?.get(tunnel)?.let(::alive) == true) {
            mes("You can't loot the chest while ${tunnel.display} is still fighting you.")
            return
        }
        val potential = player.vars[BarrowsVarBits.reward_potential]
        if (potential <= 0) {
            mes("The chest is empty.")
            return
        }
        val brothers = Brother.entries.filter { killed(player, it) }
        // The boss drop multiplier (default 1x) rolls the chest that many times (Ryan: the chest too).
        val rolls = player.bossDropMultiplier.coerceAtLeast(1)
        val loot = (1..rolls).flatMap { BarrowsLoot.roll(brothers, potential) { bound -> random.of(bound) } }
        for ((name, count) in loot) {
            val type = objTypes.values.first { it.internalName == name }
            invAddOrDropLogged(objRepo, type, count)
        }
        chestExtras.run(this, allSixKilled = brothers.size == Brother.entries.size)
        val chests = player.vars[BarrowsVarps.total_chests] + 1
        VarPlayerIntMapSetter.set(player, BarrowsVarps.total_chests, chests)
        mes("Your Barrows chest count is: <col=ff0000>$chests</col>.")
        // Morytania Elite: "Loot the Barrows chest while wearing any complete barrows set."
        if (wearsBarrowsSet()) diaries.complete(player, DiaryTask.MorytaniaBarrowsSet)
        endRun(player)
    }

    /* Brothers */

    private fun raise(player: Player, brother: Brother, near: CoordGrid) {
        val type = npcTypes.values.first { it.internalName == brother.npc }
        val npc = Npc(type, near)
        npcRepo.add(npc, RAISED_TICKS)
        raised.getOrPut(player.uid.packed) { HashMap() }[brother] = npc
        npc.opPlayer2(player, aiInteractions)
    }

    private fun killed(npc: Npc, hero: Player) {
        val name = npc.type.internalName ?: return
        if (name in TUNNEL_MONSTERS) {
            // Crypt monsters add their combat level to the reward potential (Wiki).
            if (underground(hero.coords)) addKill(hero, npc.type.vislevel)
            return
        }
        val brother = Brother.entries.firstOrNull { it.npc == name } ?: return
        val mine = raised[hero.uid.packed]
        if (mine?.get(brother) !== npc) return
        mine.remove(brother)
        if (killed(hero, brother)) return
        VarPlayerIntMapSetter.set(hero, brother.killedVarbit(), 1)
        addKill(hero, npc.type.vislevel)
    }

    /** One npc slain this run: its combat level into the (capped) sum, potential recomputed. */
    private fun addKill(player: Player, level: Int) {
        val run = player.vars[BarrowsVarps.run]
        val sum = minOf(LEVEL_SUM_CAP, ((run shr SUM_SHIFT) and SUM_MASK) + level)
        VarPlayerIntMapSetter.set(player, BarrowsVarps.run, (run and (SUM_MASK shl SUM_SHIFT).inv()) or (sum shl SUM_SHIFT))
        val brothers = Brother.entries.count { killed(player, it) }
        VarPlayerIntMapSetter.set(player, BarrowsVarBits.reward_potential, BarrowsLoot.rewardPotential(sum, brothers))
        VarPlayerIntMapSetter.set(player, BarrowsVarBits.slain_count, player.vars[BarrowsVarBits.slain_count] + 1)
    }

    private fun alive(npc: Npc): Boolean = npc.isSlotAssigned && npc.hitpoints > 0

    private fun despawnRaised(player: Player) {
        val mine = raised.remove(player.uid.packed) ?: return
        for (npc in mine.values) if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
    }

    /* Run state */

    private fun killed(player: Player, brother: Brother): Boolean = player.vars[brother.killedVarbit()] == 1

    private fun tunnelBrother(player: Player): Brother? {
        val index = player.vars[BarrowsVarps.run] and TUNNEL_MASK
        return if (index == 0) null else Brother.entries[index - 1]
    }

    /** The run's tunnel brother is picked once, on the run's first dig or search. */
    private fun ensureTunnel(player: Player) {
        val run = player.vars[BarrowsVarps.run]
        if (run and TUNNEL_MASK != 0) return
        val pick = random.of(1, Brother.entries.size)
        VarPlayerIntMapSetter.set(player, BarrowsVarps.run, (run and TUNNEL_MASK.inv()) or pick)
        if (doorsOn(player)) shuffleDoors(player) else openAllDoors(player)
    }

    private fun endRun(player: Player) {
        for (brother in Brother.entries) VarPlayerIntMapSetter.set(player, brother.killedVarbit(), 0)
        VarPlayerIntMapSetter.set(player, BarrowsVarBits.reward_potential, 0)
        VarPlayerIntMapSetter.set(player, BarrowsVarBits.slain_count, 0)
        VarPlayerIntMapSetter.set(player, BarrowsVarBits.chest_open, 0)
        VarPlayerIntMapSetter.set(player, BarrowsVarps.run, 0)
        for (door in BarrowsVarBits.doors.values) VarPlayerIntMapSetter.set(player, door, 0)
    }

    /*
     * Doors. Default (per Ryan): every tunnel door open, no puzzle, no door monsters; the door locs
     * are removed so the tunnels are open walkways. The "Barrows doors + puzzle" feature brings
     * back the OSRS tunnels: a random layout per run, a monster per opened door, the chest-room
     * puzzle. The door locs are shared, so they come back while any player with the feature on is
     * underground.
     */

    private fun doorsOn(player: Player): Boolean = player.isFeatureOn(Feature.BarrowsDoorsPuzzle)

    private fun openAllDoors(player: Player) {
        for (varbit in BarrowsVarBits.doors.values) VarPlayerIntMapSetter.set(player, varbit, 0)
    }

    /** The tunnels' door locs (the static map's), found on first use. */
    private val doorLocs: List<LocInfo> by lazy {
        val found = ArrayList<LocInfo>()
        for (x in TUNNEL_X step 8) for (z in TUNNEL_Z step 8) {
            for (loc in locRepo.findAll(ZoneKey.from(CoordGrid(x, z, 0)))) {
                if (locTypes[loc].internalName?.let(DOOR::matches) == true) found += loc
            }
        }
        found
    }

    private var doorsPresent = true

    private fun syncDoorLocs(leaving: Player? = null) {
        val want = players.any { it !== leaving && underground(it.coords) && doorsOn(it) }
        if (want == doorsPresent) return
        for (loc in doorLocs) {
            if (want) locRepo.add(loc, Int.MAX_VALUE) else locRepo.del(loc, Int.MAX_VALUE)
        }
        doorsPresent = want
    }

    private fun ProtectedAccess.passDoor(door: CoordGrid, angle: Int) {
        val dest = if (player.coords == door) door.translate(sideOf(angle).first, sideOf(angle).second) else door
        if (!doorsOn(player)) {
            telejump(dest)
            return
        }
        if (inChestRoom(dest) && !inChestRoom(player.coords) && !puzzleSolved(player)) {
            openPuzzle(door, angle)
            return
        }
        telejump(dest)
        if (!inChestRoom(dest)) doorMonster(player, dest)
    }

    private fun sideOf(angle: Int): Pair<Int, Int> =
        when (angle and 3) {
            0 -> -1 to 0
            1 -> 0 to 1
            2 -> 1 to 0
            else -> 0 to -1
        }

    /** Wiki: 12/128 a remaining brother, 52/128 a skeleton, 32/128 a bloodworm, 32/128 a crypt rat. */
    private fun doorMonster(player: Player, room: CoordGrid) {
        val crowd = npcList.count { it.coords.level == room.level && it.coords.chebyshevDistance(room) <= ROOM_RADIUS }
        if (crowd >= ROOM_CROWD) return
        val roll = random.of(128)
        if (roll < 12) {
            val up = raised[player.uid.packed].orEmpty()
            val remaining = Brother.entries.filter { !killed(player, it) && up[it]?.let(::alive) != true }
            if (remaining.isNotEmpty()) {
                raise(player, remaining[random.of(remaining.size)], room)
                return
            }
        }
        val name =
            when {
                roll < 64 -> SKELETONS[random.of(SKELETONS.size)]
                roll < 96 -> "barrows_bloodworm"
                else -> "barrows_rat"
            }
        val npc = Npc(npcTypes.values.first { it.internalName == name }, room)
        npcRepo.add(npc, RAISED_TICKS)
        npc.opPlayer2(player, aiInteractions)
    }

    /**
     * The run's door layout (`barrows_door_a..p`, 0 = open). The chest room gets exactly one open
     * door; the other rooms and the outer corridor get a random spanning tree (every ladder room can
     * reach the chest) plus a few extra open doors.
     */
    private fun shuffleDoors(player: Player) {
        val open = BarrowsDoors.layout { bound -> random.of(bound) }
        for ((letter, varbit) in BarrowsVarBits.doors) {
            VarPlayerIntMapSetter.set(player, varbit, if (letter in open) 0 else 1)
        }
    }

    private fun inChestRoom(c: CoordGrid): Boolean = c.level == 0 && c.x in 3546..3557 && c.z in 9689..9700

    /* The chest-room puzzle (barrows_puzzle): which shape comes next. */

    private class PendingPuzzle(val correct: Int, val door: CoordGrid, val angle: Int)

    private val puzzles = HashMap<Int, PendingPuzzle>()

    private fun ProtectedAccess.openPuzzle(door: CoordGrid, angle: Int) {
        val puzzle = PUZZLES[random.of(PUZZLES.size)]
        val order = puzzle.answers.shuffledBySeed(random.of(Int.MAX_VALUE).toLong())
        ifOpenMainModal(BarrowsInterfaces.puzzle)
        for ((i, component) in BarrowsComponents.sequence.withIndex()) player.ifSetModel(component, puzzle.sequence[i])
        for ((i, component) in BarrowsComponents.pictures.withIndex()) player.ifSetModel(component, order[i])
        for (button in BarrowsComponents.answers) ifSetEvents(button, -1..-1, IfEvent.Op1)
        // RuneLite's barrows plugin: the answer is the first sequence model minus 3.
        puzzles[player.uid.packed] = PendingPuzzle(order.indexOf(puzzle.sequence[0] - 3), door, angle)
    }

    private fun ProtectedAccess.answerPuzzle(index: Int) {
        val pending = puzzles.remove(player.uid.packed) ?: return
        ifClose()
        if (index != pending.correct) {
            // Wiki: a wrong answer shifts the doors around.
            shuffleDoors(player)
            mes("You got the puzzle wrong! The tunnels shift around you.")
            return
        }
        val run = player.vars[BarrowsVarps.run]
        VarPlayerIntMapSetter.set(player, BarrowsVarps.run, run or (1 shl PUZZLE_BIT))
        val across = pending.door.translate(sideOf(pending.angle).first, sideOf(pending.angle).second)
        telejump(if (inChestRoom(pending.door)) pending.door else across)
    }

    private fun puzzleSolved(player: Player): Boolean = player.vars[BarrowsVarps.run] and (1 shl PUZZLE_BIT) != 0

    /* Prayer drain */

    private fun drainPrayer(player: Player) {
        if (!underground(player.coords)) {
            player.clearSoftTimer(BarrowsTimers.drain)
            return
        }
        val brothers = Brother.entries.count { killed(player, it) }
        if (player.prayerLvl > 0) player.statSub(stats.prayer, constant = DRAIN_BASE + brothers, percent = 0)
    }

    private fun underground(c: CoordGrid): Boolean =
        c.x in 3520..3590 && c.z in 9660..9730 && (c.level == 0 || c.level == 3)

    private companion object {
        val BARROWS_BROTHERS = listOf("ahrim", "dharok", "guthan", "karil", "torag", "verac")
        val DOOR = Regex("barrows_door_([a-p]|unlocked)_[lr]")
        val TUNNEL_X = 3520..3583
        val TUNNEL_Z = 9664..9727
        val TUNNEL_MONSTERS =
            setOf(
                "barrows_bloodworm", "barrows_rat", "barrows_giantrat", "barrows_giantrat2", "barrows_giantrat3",
                "barrows_spider", "barrows_giantspider", "barrows_skeleton_unarmed", "barrows_skeleton_unarmed2",
                "barrows_skeleton_armed", "barrows_skeleton_armed2",
            )
        val SKELETONS =
            listOf("barrows_skeleton_unarmed", "barrows_skeleton_unarmed2", "barrows_skeleton_armed", "barrows_skeleton_armed2")
        const val ROOM_RADIUS = 6
        const val ROOM_CROWD = 11
        const val PUZZLE_BIT = 13
        val SURFACE = CoordGrid(3565, 3305, 0)
        val TUNNEL_ENTRANCES =
            listOf(CoordGrid(3534, 9712, 0), CoordGrid(3568, 9712, 0), CoordGrid(3534, 9678, 0), CoordGrid(3568, 9678, 0))
        const val MOUND_RADIUS = 4
        const val RAISED_TICKS = 1000
        const val DRAIN_TICKS = 30
        const val DRAIN_BASE = 8
        const val TUNNEL_MASK = 0x7
        const val SUM_SHIFT = 3
        const val SUM_MASK = 0x3FF
        const val LEVEL_SUM_CAP = 1000
    }
}

/** The six brothers: crypt locs from the cache map, mound centres from the Wiki map. */
enum class Brother(
    val key: String,
    val display: String,
    val mx: Int,
    val mz: Int,
    val sx: Int,
    val sz: Int,
    /** The landing tile: just past the foot of the 1x3 stairs (cache map), inside the crypt. */
    val lx: Int,
    val lz: Int,
) {
    Ahrim("ahrim", "Ahrim the Blighted", 3565, 3289, 3558, 9703, 3557, 9703),
    Dharok("dharok", "Dharok the Wretched", 3575, 3298, 3557, 9718, 3556, 9718),
    Guthan("guthan", "Guthan the Infested", 3577, 3282, 3534, 9705, 3534, 9704),
    Karil("karil", "Karil the Tainted", 3566, 3275, 3546, 9685, 3546, 9684),
    Torag("torag", "Torag the Corrupted", 3553, 3283, 3565, 9683, 3568, 9683),
    Verac("verac", "Verac the Defiled", 3557, 3297, 3578, 9703, 3578, 9706);

    val npc: String get() = "barrows_$key"
    val sarcophagus: String get() = "barrow_${key}_sarcophagus"
    val stairs: String get() = "barrows_stairs_$key"

    fun mound(): CoordGrid = CoordGrid(mx, mz, 0)

    /** The stairs loc's tile (plane 3). */
    fun stairsTile(): CoordGrid = CoordGrid(sx, sz, 3)

    /** At the foot of the stairs, inside the crypt (plane 3). */
    fun cryptLanding(): CoordGrid = CoordGrid(lx, lz, 3)

    fun killedVarbit() = BarrowsVarBits.killed.getValue(this)
}

/**
 * Items other content adds to a Barrows chest search (His Faithful Servants' strange icon). Each
 * extra runs as the searching player after the loot, before the run ends; [allSixKilled] says
 * whether all six brothers died this run.
 */
@Singleton
class BarrowsChestExtras @Inject constructor() {
    private val extras = mutableListOf<ProtectedAccess.(allSixKilled: Boolean) -> Unit>()

    fun register(extra: ProtectedAccess.(allSixKilled: Boolean) -> Unit) {
        extras += extra
    }

    internal fun run(access: ProtectedAccess, allSixKilled: Boolean) {
        for (extra in extras) access.extra(allSixKilled)
    }
}

internal object BarrowsLocs : LocReferences() {
    val ladder = find("barrows_ladder")
    val chest_closed = find("barrows_stone_chest_closed")
    val chest_open = find("barrows_stone_chest_open")
}

internal object BarrowsVarBits : VarBitReferences() {
    val killed =
        mapOf(
            Brother.Ahrim to find("barrows_killed_ahrim"),
            Brother.Dharok to find("barrows_killed_dharok"),
            Brother.Guthan to find("barrows_killed_guthan"),
            Brother.Karil to find("barrows_killed_karil"),
            Brother.Torag to find("barrows_killed_torag"),
            Brother.Verac to find("barrows_killed_verac"),
        )
    /** Reward potential (RuneLite BARROWS_REWARD_POTENTIAL, max 1012). */
    val reward_potential = find("barrows_killed_monster")
    /** Npcs slain this run (RuneLite BARROWS_NPCS_SLAIN). */
    val slain_count = find("barrows_killed_count")
    val chest_open = find("barrows_chest_open")
    val ladder_visible = find("barrows_ladder_visible")
    /** Door letter -> its lock varbit (0 = open, 1 = locked: the multiloc's second form). */
    val doors = ('a'..'p').associateWith { find("barrows_door_$it") }
}

internal object BarrowsVarps : VarpReferences() {
    /** Custom (world 65815): bits 0-2 tunnel brother (1-6), bits 3-12 combat-level sum (cap 1000). */
    val run = find("barrows_run")
    val total_chests = find("total_barrows_chests")
}

internal object BarrowsTimers : TimerReferences() {
    val drain = find("barrows_prayer_drain")
}

internal object BarrowsInterfaces : InterfaceReferences() {
    val overlay = find("barrows_overlay")
    val puzzle = find("barrows_puzzle")
}

internal object BarrowsComponents : ComponentReferences() {
    val sequence = listOf(find("barrows_puzzle:1"), find("barrows_puzzle:2"), find("barrows_puzzle:3"))
    val pictures = listOf(find("barrows_puzzle:pic_a"), find("barrows_puzzle:pic_b"), find("barrows_puzzle:pic_c"))
    val answers = listOf(find("barrows_puzzle:a"), find("barrows_puzzle:b"), find("barrows_puzzle:c"))
}

/**
 * The four door puzzles: the three sequence models and the three answer models (cache model ids,
 * source = person: luna-rs/luna and OpenRune's barrows puzzles agree, and RuneLite's barrows
 * plugin confirms the rule "answer = first sequence model - 3").
 */
public class BarrowsPuzzle(public val sequence: List<Int>, public val answers: List<Int>)

public val PUZZLES: List<BarrowsPuzzle> =
    listOf(
        BarrowsPuzzle(listOf(6716, 6717, 6718), listOf(6713, 6714, 6715)),
        BarrowsPuzzle(listOf(6722, 6723, 6724), listOf(6719, 6720, 6721)),
        BarrowsPuzzle(listOf(6728, 6729, 6730), listOf(6725, 6726, 6727)),
        BarrowsPuzzle(listOf(6734, 6735, 6736), listOf(6731, 6732, 6733)),
    )

/** The tunnel monsters (Wiki LocLines; the spawn generator skips the tunnels' instance map id). */
object BarrowsSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<BarrowsSpawns>("spawns.toml")
    }
}
