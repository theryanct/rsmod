package org.rsmod.content.skills.hunter

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseHunterLvl
import org.rsmod.api.player.stat.herbloreLvl
import org.rsmod.api.player.stat.hunterLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Spot-graph tracking, the second model of the tracking engine (`tracking.tsv` rows hunt, start,
 * spot, exit, arrive, end, catchxp, herb, drop; Herbiboar first, OSRS Wiki "Herbiboar"):
 * - Inspect a start (Hunter level gate, boostable): one of its exits (a footprint varbit toward a
 *   group of search spots) is revealed. The trail lands on one spot of that group: the Wiki's
 *   "Guaranteed tracks" row if there is one, else the group's only spot, else a random one.
 * - Inspect that spot (50 Hunter xp, Wiki): one of its unused exits is revealed; inspections other
 *   than the first and last roll the Wiki fossil table. A path uses each trail once; a spot with
 *   none left loses the trail (the Wiki's "confused you with its tracks" message).
 * - An exit toward a group with no search spot ends at that group's tunnel: Attack it for the Wiki
 *   Hunter xp by base Hunter level, and a herbiboar appears; Harvest it (Herblore gate) for 1-3
 *   herbs of one kind (+1 with the bonus tool worn or carried) by the Wiki herb chart, and 25
 *   Herblore xp per herb after the first.
 * Footprints are the cache's trail multilocs, shown by setting the trail varbit (3 = visible;
 * facing unverified, as for kebbits).
 * Authored (not Wiki): every message but the "confused" one, a random landing spot where the Wiki
 * has no guaranteed row, the fossil table as one shared roll, the herbiboar staying 100 ticks,
 * herbs dropped at the feet when the inventory is full.
 * Not built: Check count / Toggle warning (start ops), Search on the tunnel, herb sack, horn of
 * plenty, the Herbi pet, Hunters' Rumours, the start-over confirmation.
 */
class SpotTracking
@Inject
constructor(
    private val random: GameRandom,
    private val xpMods: XpModifiers,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val npcTypes: NpcTypeList,
) : PluginScript() {
    private class Trail(val hunt: SpotTrackingData.Hunt) {
        val used = HashSet<String>()
        /** The spot the revealed tracks lead to (inspect it next). */
        var at: SpotTrackingData.Spot? = null
        var end: SpotTrackingData.End? = null
        var caught = false
        var npc: Npc? = null
    }

    private val trails = HashMap<Int, Trail>()

    override fun ScriptContext.startup() {
        for (hunt in SpotTrackingData.hunts) {
            for (start in hunt.starts.values) {
                val loc = SpotTrackingRefs.locs.getValue(start.loc)
                if (!isLocOpBound(loc, 1)) onOpLoc1(loc) { start(hunt, start) }
            }
            for (spot in hunt.spots.values) {
                val loc = SpotTrackingRefs.locs.getValue(spot.loc)
                if (!isLocOpBound(loc, 1)) onOpLoc1(loc) { inspect(hunt, spot) }
            }
            val tunnel = SpotTrackingRefs.locs.getValue(hunt.tunnelLoc)
            if (!isLocOpBound(tunnel, 1)) onOpLoc1(tunnel) { attack(hunt, it.loc) }
            if (!isLocOpBound(tunnel, 2)) onOpLoc2(tunnel) { search(hunt, it.loc) }
            val npc = SpotTrackingRefs.npcs.getValue(hunt.npc)
            if (!isNpcOpBound(npc, 1)) onOpNpc1(npc) { harvest(hunt, it.npc) }
        }
    }

    private fun ProtectedAccess.start(hunt: SpotTrackingData.Hunt, start: SpotTrackingData.Start) {
        if (player.hunterLvl < hunt.hunterLevel) {
            mes("You need a Hunter level of ${hunt.hunterLevel} to track this creature.") // Authored.
            return
        }
        reset(player)
        val trail = Trail(hunt)
        trails[player.uid.packed] = trail
        val exits = start.exits
        if (exits.isEmpty()) {
            mes("You can't find any tracks here.") // Authored (not Wiki).
            return
        }
        reveal(trail, exits[random.of(exits.size)], first = true)
    }

    private fun ProtectedAccess.inspect(hunt: SpotTrackingData.Hunt, spot: SpotTrackingData.Spot) {
        val trail = trails[player.uid.packed]?.takeIf { it.hunt === hunt }
        if (trail == null || trail.at !== spot) {
            mes("You find nothing of interest.") // Authored (not Wiki).
            return
        }
        trail.at = null
        statAdvance(stats.hunter, hunt.inspectXp * xpMods.get(player, stats.hunter))
        val exits = spot.exits.filter { it.varbit !in trail.used }
        if (exits.isEmpty()) {
            reset(player)
            mes(CONFUSED)
            return
        }
        val exit = exits[random.of(exits.size)]
        reveal(trail, exit, first = false)
        // Wiki: the first and last inspections of a trail give no fossil roll.
        if (trail.end == null) rollDrop(hunt)
    }

    /** Shows [exit]'s footprints: the tracks land on a spot of its group, or end at its tunnel. */
    private fun ProtectedAccess.reveal(trail: Trail, exit: SpotTrackingData.Exit, first: Boolean) {
        show(exit.varbit)
        trail.used += exit.varbit
        val hunt = trail.hunt
        val group = hunt.groups[exit.group]
        if (group.isNullOrEmpty()) {
            trail.end = hunt.ends.getValue(exit.group)
            mes("The tracks lead into a tunnel.") // Authored (not Wiki).
            return
        }
        val guaranteed =
            hunt.arrivals.firstOrNull { it.varbit == exit.varbit && it.group == exit.group && (first || !it.firstOnly) }
        trail.at = guaranteed?.spot ?: if (group.size == 1) group[0] else group[random.of(group.size)]
        mes("You find some tracks.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.rollDrop(hunt: SpotTrackingData.Hunt) {
        if (hunt.drops.isEmpty()) return
        var roll = random.of(hunt.dropDenominator)
        for (drop in hunt.drops) {
            if (roll < drop.weight) {
                val count = if (drop.min == drop.max) drop.min else random.of(drop.min, drop.max)
                invAddOrDrop(objRepo, SpotTrackingRefs.objs.getValue(drop.obj), count)
                return
            }
            roll -= drop.weight
        }
    }

    private fun ProtectedAccess.attack(hunt: SpotTrackingData.Hunt, loc: BoundLocInfo) {
        val trail = trails[player.uid.packed]?.takeIf { it.hunt === hunt }
        val end = trail?.end
        if (trail == null || end == null || end.coords != loc.coords || trail.caught) {
            mes("There's nothing hiding here.") // Authored (not Wiki).
            return
        }
        trail.caught = true
        val xp = hunt.catchXp(player.baseHunterLvl)
        statAdvance(stats.hunter, xp * xpMods.get(player, stats.hunter))
        val npc =
            Npc(npcTypes[SpotTrackingRefs.npcs.getValue(hunt.npc)], end.npcCoords).apply {
                mode = NpcMode.None
            }
        npcRepo.add(npc, duration = NPC_TICKS)
        trail.npc = npc
        mes("You stun the creature as it emerges from the tunnel.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.search(hunt: SpotTrackingData.Hunt, loc: BoundLocInfo) {
        val trail = trails[player.uid.packed]?.takeIf { it.hunt === hunt }
        if (trail != null && trail.end?.coords == loc.coords && !trail.caught) {
            mes("Something is hiding in the tunnel.") // Authored (not Wiki).
        } else {
            mes("You search but find nothing.") // Authored (not Wiki).
        }
    }

    private fun ProtectedAccess.harvest(hunt: SpotTrackingData.Hunt, npc: Npc) {
        val trail = trails[player.uid.packed]?.takeIf { it.hunt === hunt }
        val end = trail?.end
        if (trail == null || end == null || !trail.caught || npc.coords.chebyshevDistance(end.npcCoords) > HARVEST_RANGE) {
            mes("This isn't the creature you stunned.") // Authored (not Wiki).
            return
        }
        if (player.herbloreLvl < hunt.herbloreLevel) {
            mes("You need a Herblore level of ${hunt.herbloreLevel} to harvest this creature.") // Authored.
            return
        }
        val tool = SpotTrackingRefs.objs.getValue(hunt.bonusTool)
        val bonus = if (tool in inv || tool in player.worn) 1 else 0
        val count = random.of(hunt.herbsMin, hunt.herbsMax) + bonus
        val herb = SpotTrackingRefs.objs.getValue(rollHerb(hunt))
        reset(player)
        invAddOrDrop(objRepo, herb, count)
        if (count > 1) {
            statAdvance(stats.herblore, hunt.herbXp * (count - 1) * xpMods.get(player, stats.herblore))
        }
        mes("You harvest herbs from the creature.") // Authored (not Wiki).
    }

    /** The Wiki herb chart's cascade (in its order, inside each herb's level range), else guam. */
    private fun ProtectedAccess.rollHerb(hunt: SpotTrackingData.Hunt): String {
        val level = player.herbloreLvl
        for (herb in hunt.herbs) {
            if (level !in herb.minLevel..herb.maxLevel) continue
            if (statRandom(stats.herblore, herb.low, herb.high, 0)) return herb.obj
        }
        return hunt.fallbackHerb
    }

    private fun ProtectedAccess.show(varbit: String) {
        VarPlayerIntMapSetter.set(player, SpotTrackingRefs.varbits.getValue(varbit), VISIBLE)
    }

    /** Hides every footprint of the player's trail and sends its herbiboar away. */
    private fun reset(player: Player) {
        val trail = trails.remove(player.uid.packed) ?: return
        for (name in trail.used) {
            val varbit = SpotTrackingRefs.varbits.getValue(name)
            if (player.vars[varbit] != 0) VarPlayerIntMapSetter.set(player, varbit, 0)
        }
        val npc = trail.npc
        if (npc != null && npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
    }

    private companion object {
        /** Trail multiloc value 3: "hunting_trail_visible_*". */
        const val VISIBLE = 3
        /** Authored (not Wiki): how far from its tunnel the player's stunned herbiboar is accepted. */
        const val HARVEST_RANGE = 10
        /** Authored (not Wiki): how long the stunned herbiboar waits. */
        const val NPC_TICKS = 100
        /** Wiki "Herbiboar" (Hunting technique). */
        const val CONFUSED =
            "The creature has successfully confused you with its tracks, leading you round in " +
                "circles. You'll need to start again."
    }
}

/** The spot-graph rows of `tracking.tsv`. */
internal object SpotTrackingData {
    val ROWS = setOf("hunt", "start", "spot", "exit", "arrive", "end", "catchxp", "herb", "drop")

    class Exit(val varbit: String, val group: String)

    class Start(val name: String, val loc: String, val coords: CoordGrid) {
        val exits = ArrayList<Exit>()
    }

    class Spot(val name: String, val group: String, val loc: String, val coords: CoordGrid) {
        val exits = ArrayList<Exit>()
    }

    class Arrival(val varbit: String, val group: String, val spot: Spot, val firstOnly: Boolean)

    class End(val group: String, val coords: CoordGrid, val npcCoords: CoordGrid)

    class Herb(val obj: String, val low: Int, val high: Int, val minLevel: Int, val maxLevel: Int)

    class Drop(val obj: String, val weight: Int, val min: Int, val max: Int)

    class Hunt(
        val key: String,
        val hunterLevel: Int,
        val herbloreLevel: Int,
        val inspectXp: Double,
        val tunnelLoc: String,
        val npc: String,
        val bonusTool: String,
        val fallbackHerb: String,
        val herbsMin: Int,
        val herbsMax: Int,
        val herbXp: Double,
        val dropDenominator: Int,
    ) {
        val starts = LinkedHashMap<String, Start>()
        val spots = LinkedHashMap<String, Spot>()
        val arrivals = ArrayList<Arrival>()
        val ends = LinkedHashMap<String, End>()
        val xpByLevel = sortedMapOf<Int, Double>()
        val herbs = ArrayList<Herb>()
        val drops = ArrayList<Drop>()
        /** Group -> its search spots. */
        val groups: Map<String, List<Spot>> by lazy { spots.values.groupBy { it.group } }

        /** The Wiki xp for [baseLevel], clamped to the table's range. */
        fun catchXp(baseLevel: Int): Double {
            val level = baseLevel.coerceIn(xpByLevel.firstKey(), xpByLevel.lastKey())
            return xpByLevel.getValue(level)
        }
    }

    val hunts: List<Hunt> by lazy { load() }

    private fun coords(x: String, z: String, level: String) = CoordGrid(x.toInt(), z.toInt(), level.toInt())

    private fun load(): List<Hunt> {
        val text = Tracking::class.java.getResourceAsStream("tracking.tsv")!!.bufferedReader().readText()
        val byKey = LinkedHashMap<String, Hunt>()
        for (line in text.lineSequence()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val p = line.split('\t')
            if (p[0] !in ROWS) continue
            if (p[0] == "hunt") {
                byKey[p[1]] =
                    Hunt(
                        p[1], p[2].toInt(), p[3].toInt(), p[4].toDouble(), p[5], p[6], p[7], p[8],
                        p[9].toInt(), p[10].toInt(), p[11].toDouble(), p[12].toInt(),
                    )
                continue
            }
            val h = byKey.getValue(p[1])
            when (p[0]) {
                "start" -> h.starts[p[2]] = Start(p[2], p[3], coords(p[4], p[5], p[6]))
                "spot" -> h.spots[p[2]] = Spot(p[2], p[3], p[4], coords(p[5], p[6], p[7]))
                "exit" -> {
                    val exit = Exit(p[3], p[4])
                    val from = h.starts[p[2]]?.exits ?: h.spots.getValue(p[2]).exits
                    from += exit
                }
                "arrive" -> h.arrivals += Arrival(p[2], p[3], h.spots.getValue(p[4]), p[5] == "first")
                "end" -> h.ends[p[2]] = End(p[2], coords(p[3], p[4], p[5]), coords(p[6], p[7], p[5]))
                "catchxp" -> h.xpByLevel[p[2].toInt()] = p[3].toDouble()
                "herb" -> h.herbs += Herb(p[2], p[3].toInt(), p[4].toInt(), p[5].toInt(), p[6].toInt())
                "drop" -> h.drops += Drop(p[2], p[3].toInt(), p[4].toInt(), p[5].toInt())
            }
        }
        for (h in byKey.values) {
            val exits = h.starts.values.flatMap { it.exits } + h.spots.values.flatMap { it.exits }
            for (exit in exits) {
                check(exit.group in h.groups || exit.group in h.ends) {
                    "tracking.tsv: ${h.key} exit ${exit.varbit} leads to ${exit.group}: no spot or end"
                }
            }
        }
        return byKey.values.toList()
    }
}

internal object SpotTrackingRefs {
    val locs: Map<String, LocType> by lazy { SpotTrackingLocs.byName }
    val varbits: Map<String, VarBitType> by lazy { SpotTrackingVarBits.byName }
    val objs: Map<String, ObjType> by lazy { SpotTrackingObjs.byName }
    val npcs: Map<String, NpcType> by lazy { SpotTrackingNpcs.byName }
}

internal object SpotTrackingLocs : LocReferences() {
    val byName: Map<String, LocType> =
        SpotTrackingData.hunts
            .flatMap { h -> h.starts.values.map { it.loc } + h.spots.values.map { it.loc } + h.tunnelLoc }
            .distinct()
            .associateWith { find(it) }
}

internal object SpotTrackingVarBits : VarBitReferences() {
    val byName: Map<String, VarBitType> =
        SpotTrackingData.hunts
            .flatMap { h -> h.starts.values.flatMap { it.exits } + h.spots.values.flatMap { it.exits } }
            .map { it.varbit }
            .distinct()
            .associateWith { find(it) }
}

internal object SpotTrackingObjs : ObjReferences() {
    val byName: Map<String, ObjType> =
        SpotTrackingData.hunts
            .flatMap { h -> h.herbs.map { it.obj } + h.drops.map { it.obj } + h.fallbackHerb + h.bonusTool }
            .distinct()
            .associateWith { find(it) }
}

internal object SpotTrackingNpcs : NpcReferences() {
    val byName: Map<String, NpcType> = SpotTrackingData.hunts.map { it.npc }.distinct().associateWith { find(it) }
}
