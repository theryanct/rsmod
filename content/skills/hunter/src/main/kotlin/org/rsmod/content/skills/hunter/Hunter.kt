package org.rsmod.content.skills.hunter

import jakarta.inject.Inject
import kotlin.math.abs
import kotlin.math.min
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.player.features.invAddGathered
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hunterLvl
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isHeldOpBound
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpHeld2
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.script.onOpHeld5
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.skills.hunter.HunterData.Creature
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Hunter PR1 (OSRS Wiki levels, xp, catch charts and loot; data in `hunter.tsv`):
 * - **Bird snares**: "Lay" the snare on your tile (1 trap, +1 per 20 Hunter levels, max 5). A few
 *   ticks later the trap rolls against the best bird you can catch within 8 tiles using the wiki
 *   low/high chart: success shows the caught-bird trap, failure collapses it. "Check" a caught
 *   trap for xp + loot, "Dismantle" any of your traps to get the snare back. Unattended traps
 *   disappear after [TRAP_LIFE] ticks and drop the snare.
 * - **Box traps** (PR2): the same flow with a box trap for ferrets and grey/red/black chinchompas
 *   (Wiki levels, xp and catch charts; ferret has no Wiki chart - see hunter.tsv). Traps of both
 *   kinds share the per-level trap limit.
 * - **Butterflies**: "Catch" with a butterfly net wielded and an empty butterfly jar.
 * - Snare birds that are multinpcs (The Birds and the Wasps' honey buzzards) only count when the
 *   multinpc shows a catchable bird to the trap's owner; their catches feed the quest's cache
 *   varbits (see [BawProgress]). Wasp swarms are `Wasps.kt`.
 */
class Hunter
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val locRepo: LocRepository,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
    private val npcInteractions: NpcInteractions,
) : PluginScript() {
    private enum class State {
        Laid,
        Caught,
        Collapsed,
    }

    /** A trap item, the loc it lays, and the loc a failed catch leaves. */
    private enum class TrapKind(val kind: HunterData.Kind) {
        Snare(HunterData.Kind.Snare),
        Box(HunterData.Kind.Box);

        fun item(): ObjType = if (this == Snare) HunterObjs.bird_snare else HunterObjs.box_trap

        fun laid(): LocType = if (this == Snare) HunterLocs.snare_laid else HunterLocs.box_laid

        fun failed(): LocType = if (this == Snare) HunterLocs.snare_broken else HunterLocs.box_failed
    }

    private class Trap(
        val owner: Player,
        val kind: TrapKind,
        var state: State,
        var creature: Creature?,
        var tries: Int,
    )

    private val traps = HashMap<CoordGrid, Trap>()

    /** Trap kind -> (npc id -> creature) for the creatures each trap kind catches. */
    private val trappedByNpcId by lazy {
        TrapKind.entries.associateWith { trapKind ->
            HunterData.creatures
                .filter { it.kind == trapKind.kind }
                .flatMap { c -> c.npcs.mapNotNull { HunterNpcs.byName[it]?.id }.map { it to c } }
                .toMap()
        }
    }

    override fun ScriptContext.startup() {
        for (trapKind in TrapKind.entries) {
            val item = trapKind.item()
            when (objTypes[item].iop.indexOfFirst { it.equals("Lay", ignoreCase = true) } + 1) {
                1 -> if (!isHeldOpBound(item, 1)) onOpHeld1(item) { layTrap(trapKind) }
                2 -> if (!isHeldOpBound(item, 2)) onOpHeld2(item) { layTrap(trapKind) }
                3 -> if (!isHeldOpBound(item, 3)) onOpHeld3(item) { layTrap(trapKind) }
                4 -> if (!isHeldOpBound(item, 4)) onOpHeld4(item) { layTrap(trapKind) }
                5 -> if (!isHeldOpBound(item, 5)) onOpHeld5(item) { layTrap(trapKind) }
            }
        }
        val trapLocs =
            (TrapKind.entries.flatMap { listOf(it.laid(), it.failed()) } + HunterLocs.byName.values)
                .distinctBy { it.id }
        for (loc in trapLocs) {
            registerTrapOps(loc)
        }
        for (creature in HunterData.creatures.filter { it.kind == HunterData.Kind.Net }) {
            for (name in creature.npcs) {
                val npc = HunterNpcs.byName.getValue(name)
                val op = npcTypes[npc].op.indexOfFirst { it.equals("Catch", ignoreCase = true) } + 1
                when (op) {
                    1 -> if (!isNpcOpBound(npc, 1)) onOpNpc1(npc) { catchButterfly(it.npc, creature) }
                    2 -> if (!isNpcOpBound(npc, 2)) onOpNpc2(npc) { catchButterfly(it.npc, creature) }
                    3 -> if (!isNpcOpBound(npc, 3)) onOpNpc3(npc) { catchButterfly(it.npc, creature) }
                    4 -> if (!isNpcOpBound(npc, 4)) onOpNpc4(npc) { catchButterfly(it.npc, creature) }
                    5 -> if (!isNpcOpBound(npc, 5)) onOpNpc5(npc) { catchButterfly(it.npc, creature) }
                }
            }
        }
        onPlayerQueueWithArgs<CoordGrid>(HunterQueues.snare_check) { resolveTrap(it.args) }
        onPlayerLogout { leaveTraps(player) }
    }

    /**
     * A trap doesn't stand without its owner (manager's rule, rsmod-backlog#1706; the Wiki's Hunter and trap pages
     * say nothing about logging out): at logout each of [player]'s traps goes and its item falls for them, as a
     * timed-out trap's does. A catch is lost, as before. The logout event comes for a logout, a kick, a dropped
     * client and a server shutdown alike; only a crash skips it, and then nothing is left to give twice.
     */
    private fun leaveTraps(player: Player) {
        pruneGone()
        val mine = traps.entries.filter { it.value.owner === player }
        for ((coords, trap) in mine) {
            traps.remove(coords)
            val loc = trap.loc()?.let { locRepo.findExact(coords, it) } ?: continue
            if (locRepo.del(loc, Int.MAX_VALUE)) objRepo.add(trap.kind.item(), coords, SNARE_DROP_DURATION, player)
        }
    }

    /** The loc a tracked trap stands as now (each one despawns after [TRAP_LIFE]). */
    private fun Trap.loc(): LocType? =
        when (state) {
            State.Laid -> kind.laid()
            State.Collapsed -> kind.failed()
            State.Caught -> creature?.fullLoc?.let { HunterLocs.byName[it] }
        }

    /**
     * Drops every player's entries whose loc has gone, so they neither count toward the limit nor block the tile
     * (rsmod-backlog#1706): a caught or collapsed trap left alone, or a laid one whose checks ran out.
     */
    private fun pruneGone() {
        traps.entries.removeIf { (coords, trap) ->
            val gone = trap.loc()?.let { locRepo.findExact(coords, it) } == null
            // A laid trap still waiting for its check: drop its item here, as resolveTrap's timed-out path would.
            // The entry goes with it, so that later check finds nothing and drops nothing again.
            if (gone && trap.state == State.Laid) {
                objRepo.add(trap.kind.item(), coords, SNARE_DROP_DURATION, trap.owner)
            }
            gone
        }
    }

    /** Every trap loc's "Check" / "Dismantle" / "Take" op picks the trap up. */
    private fun ScriptContext.registerTrapOps(loc: LocType) {
        val ops = locTypes[loc].op
        for ((index, label) in ops.withIndex()) {
            val handled = TRAP_OPS.any { it.equals(label, ignoreCase = true) }
            if (!handled) continue
            when (index + 1) {
                1 -> if (!isLocOpBound(loc, 1)) onOpLoc1(loc) { pickUpTrap(it.loc) }
                2 -> if (!isLocOpBound(loc, 2)) onOpLoc2(loc) { pickUpTrap(it.loc) }
                3 -> if (!isLocOpBound(loc, 3)) onOpLoc3(loc) { pickUpTrap(it.loc) }
                4 -> if (!isLocOpBound(loc, 4)) onOpLoc4(loc) { pickUpTrap(it.loc) }
                5 -> if (!isLocOpBound(loc, 5)) onOpLoc5(loc) { pickUpTrap(it.loc) }
            }
        }
    }

    private suspend fun ProtectedAccess.layTrap(trapKind: TrapKind) {
        pruneGone()
        val limit = min(MAX_TRAPS, 1 + player.hunterLvl / 20)
        if (traps.values.count { it.owner === player } >= limit) {
            mes("You can't lay more than $limit traps at your Hunter level.")
            return
        }
        val coords = player.coords
        // Only solid objects block a trap; floor decoration (grass etc.) does not.
        val occupied = locRepo.findExact(coords, LocShape.CentrepieceStraight) != null
        if (traps.containsKey(coords) || occupied) {
            mes("You can't lay a trap here.")
            return
        }
        anim(HunterSeqs.lay_trap)
        delay(2)
        if (invTotal(inv, trapKind.item()) <= 0) {
            return
        }
        // Another player may have laid one here during the animation: theirs stays, this one keeps the item (#1706).
        pruneGone()
        if (traps.containsKey(coords) || locRepo.findExact(coords, LocShape.CentrepieceStraight) != null) {
            mes("You can't lay a trap here.")
            return
        }
        invDel(inv, trapKind.item(), 1)
        addTrapLoc(coords, trapKind.laid())
        traps[coords] = Trap(player, trapKind, State.Laid, creature = null, tries = 0)
        // A normal queue: the check is bound with onPlayerQueueWithArgs (a protected event); a
        // softQueue publishes PlayerQueueEvents.Soft instead, so no trap ever resolved.
        queue(HunterQueues.snare_check, random.of(8, 16), coords)
    }

    private fun ProtectedAccess.resolveTrap(coords: CoordGrid) {
        val trap = traps[coords] ?: return
        if (trap.owner !== player || trap.state != State.Laid) {
            return
        }
        if (locRepo.findExact(coords, trap.kind.laid()) == null) {
            // The trap timed out and despawned: leave the trap item on the ground.
            traps.remove(coords)
            objRepo.add(trap.kind.item(), coords, SNARE_DROP_DURATION, player)
            return
        }
        val creature = nearestCreature(coords, trap.kind)
        if (creature == null) {
            trap.tries++
            if (trap.tries < MAX_TRIES) {
                // Authored (not Wiki): Wiki "Bird snare" (read 12-29) gives no check interval (rsmod-backlog#1228).
                queue(HunterQueues.snare_check, random.of(10, 20), coords)
            }
            return
        }
        if (statRandom(stats.hunter, creature.low, creature.high, 0)) {
            addTrapLoc(coords, HunterLocs.byName.getValue(creature.fullLoc ?: return))
            trap.state = State.Caught
            trap.creature = creature
        } else {
            addTrapLoc(coords, trap.kind.failed())
            trap.state = State.Collapsed
        }
    }

    /** Best creature this trap kind catches, spawned within 8 tiles of [coords]. */
    private fun ProtectedAccess.nearestCreature(coords: CoordGrid, kind: TrapKind): Creature? =
        npcRepo
            .findAll(ZoneKey.from(coords), 1)
            .filter { abs(it.coords.x - coords.x) <= BIRD_RANGE && abs(it.coords.z - coords.z) <= BIRD_RANGE }
            .mapNotNull { npc ->
                // A multinpc (e.g. honey buzzards before the quest stage) counts only as the bird
                // it shows this player; hidden ones can't be caught.
                val shown =
                    if (npc.visType.isMultiNpc) {
                        npcInteractions.multiNpc(npc.visType, player.vars) ?: return@mapNotNull null
                    } else {
                        npc.visType
                    }
                trappedByNpcId.getValue(kind)[shown.id]
            }
            .filter { it.level <= player.hunterLvl }
            .maxByOrNull { it.level }

    private suspend fun ProtectedAccess.pickUpTrap(loc: BoundLocInfo) {
        val trap = traps[loc.coords]
        if (trap != null && trap.owner !== player) {
            mes("This isn't your trap.")
            return
        }
        anim(HunterSeqs.pick_up)
        delay(1)
        // Someone else took it (or it timed out) during the delay: no second item (rsmod-backlog#1706).
        if (!locRepo.del(loc, Int.MAX_VALUE)) return
        traps.remove(loc.coords)
        val creature = trap?.creature
        if (trap?.state == State.Caught && creature != null) {
            for (entry in creature.loot) {
                val count = if (entry.max > entry.min) random.of(entry.min, entry.max) else entry.min
                invAddOrDrop(objRepo, HunterObjs.byName.getValue(entry.obj), count)
            }
            statAdvance(stats.hunter, creature.xp * xpMods.get(player, stats.hunter))
            mes("You've caught a ${creature.title.lowercase()}.")
            // Desert Easy: "Catch a Golden Warbler."
            if (creature.title.equals(GOLDEN_WARBLER, ignoreCase = true)) {
                diaries.complete(player, DiaryTask.DesertWarbler)
            }
            // Fremennik Easy: "Catch a Cerulean twitch." (Quest Helper FremennikEasy's hunterArea,
            // the Rellekka Hunter area 2690-2748 x 3767-3838; twitches elsewhere don't count.)
            if ("hunting_bird_polar" in creature.npcs && loc.coords.x in 2690..2748 && loc.coords.z in 3767..3838) {
                diaries.complete(player, DiaryTask.FremennikTwitch)
            }
            // Western Provinces Easy: "Catch a Copper Longtail." (Wiki: in the Piscatoris Hunter
            // area; authored bounds around its longtail spawns, 2305-2364 x 3584-3604).
            val c = loc.coords
            if (creature.title == COPPER_LONGTAIL && c.x in 2295..2375 && c.z in 3570..3615) {
                diaries.complete(player, DiaryTask.WesternLongtail)
            }
            // Kourend & Kebos Medium: "Catch a Chinchompa in the Kourend Woodland." (its grey
            // chinchompas spawn at 1479-1487 x 3501-3508, npcs_members.toml; authored bounds around them).
            if ("hunting_chinchompa" in creature.npcs && c.x in 1465..1505 && c.z in 3485..3525) {
                diaries.complete(player, DiaryTask.KourendChinchompa)
            }
        }
        invAddOrDrop(objRepo, (trap?.kind ?: trapKindOf(loc)).item())
        if (trap?.state == State.Caught && creature != null) {
            with(BawProgress) { birdCaught(creature) }
        }
    }

    /** Untracked trap locs (e.g. after a restart) give back the item their loc belongs to. */
    private fun trapKindOf(loc: BoundLocInfo): TrapKind {
        val boxLocs = setOf(HunterLocs.box_laid.id, HunterLocs.box_failed.id) +
            HunterData.creatures.filter { it.kind == HunterData.Kind.Box }
                .mapNotNull { c -> c.fullLoc?.let { HunterLocs.byName[it]?.id } }
        return if (locTypes[loc].id in boxLocs) TrapKind.Box else TrapKind.Snare
    }

    private suspend fun ProtectedAccess.catchButterfly(npc: Npc, creature: Creature) {
        if (player.hunterLvl < creature.level) {
            mes("You need a Hunter level of ${creature.level} to catch a ${creature.title.lowercase()}.")
            return
        }
        if (invTotal(worn, HunterObjs.butterfly_net) <= 0) {
            mes("You need to be wielding a butterfly net to catch butterflies.")
            return
        }
        if (invTotal(inv, HunterObjs.butterfly_jar) <= 0) {
            mes("You need an empty butterfly jar to catch butterflies.")
            return
        }
        anim(HunterSeqs.net_swing)
        delay(2)
        if (!statRandom(stats.hunter, creature.low, creature.high, 0)) {
            mes("You fail to catch the butterfly.")
            return
        }
        invDel(inv, HunterObjs.butterfly_jar, 1)
        for (entry in creature.loot) {
            invAddGathered(HunterObjs.byName.getValue(entry.obj), entry.min)
        }
        statAdvance(stats.hunter, creature.xp * xpMods.get(player, stats.hunter))
        // Fremennik Medium: "Catch a Snowy knight."
        if ("butterfly_snowy" in creature.npcs) diaries.complete(player, DiaryTask.FremennikSnowyKnight)
        npcRepo.despawn(npc, BUTTERFLY_RESPAWN)
    }

    private fun addTrapLoc(coords: CoordGrid, type: LocType) {
        locRepo.add(coords, type, TRAP_LIFE, LocAngle.West, LocShape.CentrepieceStraight)
    }

    private companion object {
        const val GOLDEN_WARBLER = "Golden warbler"
        val TRAP_OPS = listOf("Check", "Dismantle", "Take", "Reset")
        const val MAX_TRAPS = 5
        const val MAX_TRIES = 10
        const val BIRD_RANGE = 8
        /** About three minutes, after which an unattended trap despawns. */
        const val TRAP_LIFE = 300
        const val SNARE_DROP_DURATION = 200
        const val BUTTERFLY_RESPAWN = 50
        /** hunter.tsv's title for hunting_bird_woodland. */
        const val COPPER_LONGTAIL = "Copper longtail"
    }
}
