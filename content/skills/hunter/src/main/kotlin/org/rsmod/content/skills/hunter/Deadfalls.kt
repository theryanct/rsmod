package org.rsmod.content.skills.hunter

import jakarta.inject.Inject
import kotlin.math.abs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hunterLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Hunter deadfalls (OSRS Wiki Hunter info + catch charts): "Set-trap" on a deadfall boulder with
 * logs (kept on a 75% roll) and a knife sets the deadfall; a few ticks later it rolls against the best
 * kebbit/fox the player can catch within 8 tiles: success shows the caught boulder ("Check" for xp
 * and loot), failure lets the boulder fall back. "Dismantle" a set deadfall to undo it (a log that
 * was used isn't given back).
 *
 * Wild 23, barb-tailed 33, prickly 37, sabre-toothed 51 kebbits and the pyre fox 57. Baits are not
 * needed (they only lure creatures in OSRS); the barb-tailed kebbit's Wiki "barb-tail harpoon"
 * drop is left out. At most [MAX_TRAPS] deadfalls per player, at any Hunter level (rsmod-backlog#1705).
 */
class Deadfalls
@Inject
constructor(
    private val locRepo: LocRepository,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private class Trap(val owner: Player, val boulder: BoundLocInfo, var caught: Prey?)

    private val traps = HashMap<CoordGrid, Trap>()

    override fun ScriptContext.startup() {
        onOpLoc1(DeadfallLocs.boulder) { setTrap(it.loc) }
        onOpLoc1(DeadfallLocs.set) { dismantle(it.loc) }
        for (prey in Prey.entries) {
            onOpLoc1(prey.full()) { check(it.loc) }
        }
        onPlayerQueueWithArgs<CoordGrid>(DeadfallQueues.deadfall_check) { resolve(it.args) }
        onPlayerLogout { leaveTraps(player) }
    }

    /**
     * A trap doesn't stand without its owner (manager's rule, rsmod-backlog#1706; the Wiki's Hunter and Deadfall
     * pages say nothing about logging out): at logout each of [player]'s deadfalls falls back to the plain boulder.
     * No log comes back (a used log is used, as when dismantling) and a catch is lost, as before.
     */
    private fun leaveTraps(player: Player) {
        pruneGone()
        val mine = traps.values.filter { it.owner === player }
        for (trap in mine) {
            traps.remove(trap.boulder.coords)
            reset(trap.boulder)
        }
    }

    /** The trap's loc still stands: set, or showing its catch (both revert after [TRAP_LIFE]). */
    private fun Trap.standing(): Boolean =
        locRepo.findExact(boulder.coords, caught?.full() ?: DeadfallLocs.set) != null

    /** Drops every player's entries whose loc has gone (timed out), so they neither count nor block (#1706). */
    private fun pruneGone() {
        traps.values.removeIf { !it.standing() }
    }

    private suspend fun ProtectedAccess.setTrap(boulder: BoundLocInfo) {
        val lowest = Prey.entries.minOf { it.level }
        if (player.hunterLvl < lowest) {
            mes("You need a Hunter level of at least $lowest to set a deadfall.")
            return
        }
        // Wiki "Deadfall" (revid 15354638): "Clicking a boulder with a [[knife]] or [[fletching knife]] and any type of
        // [[Log (disambiguation)|log]] in the inventory ... will set the trap" (rsmod-backlog#1707).
        if (!player.hasTool(DeadfallObjs.knife) && !player.hasTool(DeadfallObjs.fletching_knife)) {
            mes("You need a knife to set up a deadfall.")
            return
        }
        if (heldLog() == null) {
            mes("You need some logs to set up a deadfall.")
            return
        }
        pruneGone()
        // Wiki "Deadfall" (revid 15354638, Changes, 19 August 2026): "The deadfall trap limit has increased from 1 to 2."
        if (traps.values.count { it.owner === player } >= MAX_TRAPS) {
            // Authored (not Wiki): the page gives no message for the limit.
            mes("You can't lay more than $MAX_TRAPS deadfalls at once.")
            return
        }
        if (traps.containsKey(boulder.coords)) {
            mes("Someone has already set a deadfall here.")
            return
        }
        anim(HunterSeqs.lay_trap)
        delay(2)
        // Another player may have set it during the animation: they keep it, this one keeps the log (#1706).
        pruneGone()
        if (traps.containsKey(boulder.coords)) {
            mes("Someone has already set a deadfall here.")
            return
        }
        // Wiki "Deadfall" (revid 15354638, Changes, 19 August 2026): "Placing a deadfall trap now has a 75% chance to
        // preserve the log used to build it." So the log goes on a 1-in-4 roll.
        // The log is looked up again: it may have been dropped during the animation (then no trap).
        val log = heldLog() ?: return
        val logUsed = random.randomBoolean(LOG_USED_IN)
        if (logUsed && invDel(inv, log, 1).failure) {
            return
        }
        locRepo.change(boulder, DeadfallLocs.set, TRAP_LIFE)
        traps[boulder.coords] = Trap(player, boulder, caught = null)
        // Wiki "Deadfall" (Changes, 19 August 2026; read 12-29, page last edited 23 September 2026): "Deadfall traps
        // begin attempting catches after 8 ticks (4.8 seconds), reduced from 15 ticks (9 seconds)."
        queue(DeadfallQueues.deadfall_check, FIRST_ATTEMPT_TICKS, boulder.coords)
    }

    /**
     * The first log of [DeadfallObjs.trapLogs] in the inventory. Which one goes first when several are held is
     * Authored (not Wiki): the list's order, which is Woodcutting's tables in order (Normal, then Hardwood, then
     * Other), with magic logs moved to the very end. The log basket isn't in our game, so its logs aren't read
     * (Wiki "Deadfall" change of 23 September 2026).
     */
    private fun ProtectedAccess.heldLog(): ObjType? = DeadfallObjs.trapLogs.firstOrNull { invTotal(inv, it) > 0 }

    private fun ProtectedAccess.resolve(coords: CoordGrid) {
        val trap = traps[coords] ?: return
        if (trap.owner !== player || trap.caught != null) {
            return
        }
        if (locRepo.findExact(coords, DeadfallLocs.set) == null) {
            traps.remove(coords)
            return
        }
        val prey = nearestPrey(coords)
        if (prey == null) {
            // Authored (not Wiki): the re-check after a miss; the Wiki gives no interval (rsmod-backlog#1228).
            queue(DeadfallQueues.deadfall_check, random.of(10, 20), coords)
            return
        }
        if (statRandom(stats.hunter, prey.low, prey.high, 0)) {
            locRepo.change(trap.boulder, prey.full(), TRAP_LIFE)
            trap.caught = prey
        } else {
            traps.remove(coords)
            reset(trap.boulder)
            mes("The ${prey.title} escapes the deadfall.")
        }
    }

    private fun ProtectedAccess.nearestPrey(coords: CoordGrid): Prey? =
        npcRepo
            .findAll(ZoneKey.from(coords), 1)
            .filter { abs(it.coords.x - coords.x) <= RANGE && abs(it.coords.z - coords.z) <= RANGE }
            .mapNotNull { npc -> Prey.entries.firstOrNull { it.npc().id == npc.id } }
            .filter { it.level <= player.hunterLvl }
            .maxByOrNull { it.level }

    private suspend fun ProtectedAccess.check(loc: BoundLocInfo) {
        val trap = traps[loc.coords]
        val prey = trap?.caught ?: return
        if (trap.owner !== player) {
            mes("This isn't your trap.")
            return
        }
        anim(HunterSeqs.pick_up)
        delay(1)
        traps.remove(loc.coords)
        reset(trap.boulder)
        for (obj in prey.loot()) {
            invAddOrDrop(objRepo, obj)
        }
        statAdvance(stats.hunter, prey.xp * xpMods.get(player, stats.hunter))
        mes("You've caught a ${prey.title}.")
    }

    private suspend fun ProtectedAccess.dismantle(loc: BoundLocInfo) {
        val trap = traps[loc.coords]
        if (trap != null && trap.owner !== player) {
            mes("This isn't your trap.")
            return
        }
        anim(HunterSeqs.pick_up)
        delay(1)
        traps.remove(loc.coords)
        reset(trap?.boulder ?: loc)
    }

    /** Back to the plain boulder (the temporary trap loc expires on the next tick). */
    private fun reset(boulder: BoundLocInfo) {
        locRepo.change(boulder, DeadfallLocs.boulder, 1)
    }

    /** Wiki Hunter info (level, xp), Skilling success chart, "Always" drops; cache npc/loc names. */
    private enum class Prey(
        val title: String,
        val level: Int,
        val xp: Double,
        val low: Int,
        val high: Int,
        val npc: () -> NpcType,
        val full: () -> LocType,
        val loot: () -> List<ObjType>,
    ) {
        Wild("wild kebbit", 23, 102.4, 29, 385, { DeadfallNpcs.wild }, { DeadfallLocs.full_claw },
            { listOf(DeadfallObjs.bones, DeadfallObjs.kebbit_claws, DeadfallObjs.raw_wild_kebbit) }),
        BarbTailed("barb-tailed kebbit", 33, 134.4, -220, 1037, { DeadfallNpcs.barbed }, { DeadfallLocs.full_barbed },
            { listOf(DeadfallObjs.bones, DeadfallObjs.raw_barbed_kebbit) }),
        Prickly("prickly kebbit", 37, 147.2, -70, 331, { DeadfallNpcs.prickly }, { DeadfallLocs.full_spike },
            { listOf(DeadfallObjs.bones, DeadfallObjs.kebbit_spike) }),
        SabreToothed("sabre-toothed kebbit", 51, 160.0, -434, 820, { DeadfallNpcs.sabre }, { DeadfallLocs.full_sabre },
            { listOf(DeadfallObjs.bones, DeadfallObjs.kebbit_teeth) }),
        PyreFox("pyre fox", 57, 177.6, -475, 750, { DeadfallNpcs.pyre_fox }, { DeadfallLocs.full_fennec },
            { listOf(DeadfallObjs.bones, DeadfallObjs.fox_fur, DeadfallObjs.raw_pyre_fox) }),
    }

    private companion object {
        const val MAX_TRAPS = 2
        /** The log is used up 1 time in 4 (kept 75%). */
        const val LOG_USED_IN = 4
        const val RANGE = 8
        const val TRAP_LIFE = 300
        const val FIRST_ATTEMPT_TICKS = 8
    }
}

internal object DeadfallLocs : LocReferences() {
    val boulder = find("hunting_deadfall_boulder")
    val set = find("hunting_deadfall_trap")
    val full_claw = find("hunting_deadfall_full_claw")
    val full_barbed = find("hunting_deadfall_full_barbed")
    val full_spike = find("hunting_deadfall_full_spike")
    val full_sabre = find("hunting_deadfall_full_sabre")
    val full_fennec = find("hunting_deadfall_full_fennec")
}

internal object DeadfallNpcs : NpcReferences() {
    val wild = find("huntingbeast_claws")
    val barbed = find("huntingbeast_barbedtail")
    val prickly = find("huntingbeast_spiky")
    val sabre = find("huntingbeast_sabreteeth")
    val pyre_fox = find("varlamore_hunterfox01")
}

internal object DeadfallObjs : ObjReferences() {
    val knife = find("knife")
    val fletching_knife = find("fletching_knife")
    val logs = find("logs")

    /**
     * The logs a deadfall takes (rsmod-backlog#1707). Wiki "Deadfall" (revid 15354638): "any type of log" except
     * "[[Redwood logs]] and [[arctic pine logs]] '''cannot''' be used". "Log" there links Log (disambiguation)
     * (revid 15417892), whose woodcutting logs are Woodcutting's Logs tables (revid 15443902): Normal, Hardwood and
     * Other logs. Its Special logs (scrapey tree, juniper, bark, ...) are left out, as they aren't plain logs.
     */
    val trapLogs: List<ObjType> =
        listOf(
            logs, find("oak_logs"), find("willow_logs"), find("maple_logs"), find("yew_logs"),
            find("teak_logs"), find("mahogany_logs"), find("camphor_logs"), find("ironwood_logs"),
            find("rosewood_logs"), find("achey_tree_logs"), find("jatoba_logs"), find("magic_logs"),
        )
    val bones = find("bones")
    val kebbit_claws = find("huntingbeast_claws")
    val raw_wild_kebbit = find("huntingbeast_wild_meat")
    val raw_barbed_kebbit = find("huntingbeast_barbed_meat")
    val kebbit_spike = find("huntingbeast_spike")
    val kebbit_teeth = find("huntingbeast_sabreteeth")
    val fox_fur = find("hunting_fennecfox_fur")
    val raw_pyre_fox = find("hunting_fennecfox_meat")
}

internal object DeadfallQueues : QueueReferences() {
    val deadfall_check = find("hunter_deadfall_check")
}
