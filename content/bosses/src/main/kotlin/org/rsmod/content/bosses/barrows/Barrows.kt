package org.rsmod.content.bosses.barrows

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.dig.DigSpots
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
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
 * P2 (manager 2026-12-06): tunnel monsters (spawned on door opening, part of reward potential),
 * the random door layout and the chest-room puzzle. In P1 every door opens.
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
) : PluginScript() {
    /** Brothers raised for each player this run (despawned when he leaves or logs out). */
    private val raised = HashMap<Long, MutableMap<Brother, Npc>>()

    override fun ScriptContext.startup() {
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
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        onPlayerSoftTimer(BarrowsTimers.drain) { drainPrayer(player) }
        onPlayerLogin { if (underground(player.coords)) player.softTimer(BarrowsTimers.drain, DRAIN_TICKS) }
        onPlayerLogout { despawnRaised(player) }
    }

    /* Mounds, crypts, stairs */

    private suspend fun ProtectedAccess.digMound(): Boolean {
        val here = player.coords
        val brother = Brother.entries.firstOrNull { it.mound().chebyshevDistance(here) <= MOUND_RADIUS && here.level == 0 }
            ?: return false
        ensureTunnel(player)
        mes("You've broken into a crypt!")
        telejumpNear(brother.cryptLanding(), radius = 2)
        player.softTimer(BarrowsTimers.drain, DRAIN_TICKS)
        return true
    }

    private fun ProtectedAccess.climbStairs(brother: Brother) {
        despawnRaised(player)
        telejumpNear(brother.mound(), radius = 2)
        player.clearSoftTimer(BarrowsTimers.drain)
    }

    private fun ProtectedAccess.climbLadder() {
        despawnRaised(player)
        VarPlayerIntMapSetter.set(player, BarrowsVarBits.ladder_visible, 0)
        telejumpNear(SURFACE, radius = 3)
        player.clearSoftTimer(BarrowsTimers.drain)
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
        val loot = BarrowsLoot.roll(brothers, potential) { bound -> random.of(bound) }
        for ((name, count) in loot) {
            val type = objTypes.values.first { it.internalName == name }
            invAddOrDrop(objRepo, type, count)
        }
        val chests = player.vars[BarrowsVarps.total_chests] + 1
        VarPlayerIntMapSetter.set(player, BarrowsVarps.total_chests, chests)
        mes("Your Barrows chest count is: <col=ff0000>$chests</col>.")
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
        val brother = Brother.entries.firstOrNull { it.npc == npc.type.internalName } ?: return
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
    }

    private fun endRun(player: Player) {
        for (brother in Brother.entries) VarPlayerIntMapSetter.set(player, brother.killedVarbit(), 0)
        VarPlayerIntMapSetter.set(player, BarrowsVarBits.reward_potential, 0)
        VarPlayerIntMapSetter.set(player, BarrowsVarBits.slain_count, 0)
        VarPlayerIntMapSetter.set(player, BarrowsVarBits.chest_open, 0)
        VarPlayerIntMapSetter.set(player, BarrowsVarps.run, 0)
    }

    /* Doors (P1: every door opens) */

    private fun ProtectedAccess.passDoor(door: CoordGrid, angle: Int) {
        val (dx, dz) =
            when (angle and 3) {
                0 -> -1 to 0
                1 -> 0 to 1
                2 -> 1 to 0
                else -> 0 to -1
            }
        val across = door.translate(dx, dz)
        telejump(if (player.coords == door) across else door)
    }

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
        val DOOR = Regex("barrows_door_([a-p]|unlocked)_[lr]")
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
) {
    Ahrim("ahrim", "Ahrim the Blighted", 3565, 3289, 3558, 9703),
    Dharok("dharok", "Dharok the Wretched", 3575, 3298, 3557, 9718),
    Guthan("guthan", "Guthan the Infested", 3577, 3282, 3534, 9705),
    Karil("karil", "Karil the Tainted", 3566, 3275, 3546, 9685),
    Torag("torag", "Torag the Corrupted", 3553, 3283, 3565, 9683),
    Verac("verac", "Verac the Defiled", 3557, 3297, 3578, 9703);

    val npc: String get() = "barrows_$key"
    val sarcophagus: String get() = "barrow_${key}_sarcophagus"
    val stairs: String get() = "barrows_stairs_$key"

    fun mound(): CoordGrid = CoordGrid(mx, mz, 0)

    /** By the stairs, inside the crypt (plane 3). */
    fun cryptLanding(): CoordGrid = CoordGrid(sx, sz, 3)

    fun killedVarbit() = BarrowsVarBits.killed.getValue(this)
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
}

internal object BarrowsVarps : VarpReferences() {
    /** Custom (world 65815): bits 0-2 tunnel brother (1-6), bits 3-12 combat-level sum (cap 1000). */
    val run = find("barrows_run")
    val total_chests = find("total_barrows_chests")
}

internal object BarrowsTimers : TimerReferences() {
    val drain = find("barrows_prayer_drain")
}
