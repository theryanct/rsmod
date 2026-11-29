package org.rsmod.content.skills.agility

import jakarta.inject.Inject
import java.util.WeakHashMap
import kotlin.math.abs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.agilityLvl
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onApLoc1
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.skills.agility.AgilityData.Obstacle
import org.rsmod.content.skills.agility.AgilityData.Shortcut
import org.rsmod.content.skills.agility.AgilityData.Target
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Agility courses and shortcuts (data: `agility.tsv`).
 * - Each obstacle checks the level and either moves the player across ([agilityCross]: walked
 *   under a crossing BAS for log balances, tightropes, pipes; an exact move for jumps) or plays its
 *   anim and climbs/jumps after a delay (plane changes).
 * - Obstacles done in order are tracked per player; finishing the last one after a full lap gives
 *   the course's lap bonus and, on rooftop-style courses, a chance of a mark of grace spawning on
 *   the course for the player.
 * - Shortcuts cross to whichever side the player is not on.
 *
 * The op used is the loc type's first op (agility locs only have one, e.g. "Walk-across").
 */
class Agility
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    /** Player -> (course key, last obstacle step completed in order). */
    private val progress = WeakHashMap<Player, Pair<String, Int>>()

    private val courses by lazy { AgilityData.courses.associateBy { it.key } }
    private val lastSteps by lazy {
        AgilityData.obstacles.groupBy { it.course }.mapValues { (_, list) -> list.maxOf { it.step } }
    }

    override fun ScriptContext.startup() {
        val registered = HashSet<Int>()
        for (obstacle in AgilityData.obstacles) {
            for (name in obstacle.locs) {
                register(name, registered) { obstacle(obstacle) }
            }
        }
        // One loc type can sit at several shortcuts (Mount Karuulm, the Great Conch, copies in
        // other map squares): the row whose sides are nearest the player is the one used.
        val byLoc = LinkedHashMap<String, MutableList<Shortcut>>()
        for (shortcut in AgilityData.shortcuts) {
            for (name in shortcut.locs) {
                byLoc.getOrPut(name) { ArrayList() } += shortcut
            }
        }
        for ((name, rows) in byLoc) {
            register(name, registered) { shortcut(rows) }
            // Stepping stones sit in water: no walkable tile touches them, so the op route never
            // arrives. Like OSRS's ap range, they also answer from up to STONE_REACH tiles away.
            if (rows.any { it.anim == STEPPING_STONE_ANIM }) registerAp(name) { shortcut(rows) }
        }
    }

    private fun ScriptContext.registerAp(name: String, action: suspend ProtectedAccess.() -> Unit) {
        val loc = AgilityLocs.byName.getValue(name)
        val op = locTypes[loc].op.indexOfFirst { it != null && !it.equals("Examine", ignoreCase = true) }
        if (op != 0 || eventBus.isClaimed(LocEvents.Ap1::class.java, loc.id)) return
        onApLoc1(loc) { if (isWithinApRange(it.loc, STONE_REACH)) this.action() }
    }

    private fun ScriptContext.register(
        name: String,
        registered: MutableSet<Int>,
        action: suspend ProtectedAccess.() -> Unit,
    ) {
        val loc = AgilityLocs.byName.getValue(name)
        if (!registered.add(loc.id)) {
            return
        }
        val op = locTypes[loc].op.indexOfFirst { it != null && !it.equals("Examine", ignoreCase = true) }
        when (op + 1) {
            1 -> if (!isLocOpBound(loc, 1)) onOpLoc1(loc) { this.action() }
            2 -> if (!isLocOpBound(loc, 2)) onOpLoc2(loc) { this.action() }
            3 -> if (!isLocOpBound(loc, 3)) onOpLoc3(loc) { this.action() }
            4 -> if (!isLocOpBound(loc, 4)) onOpLoc4(loc) { this.action() }
            5 -> if (!isLocOpBound(loc, 5)) onOpLoc5(loc) { this.action() }
        }
    }

    private suspend fun ProtectedAccess.obstacle(obstacle: Obstacle) {
        if (player.agilityLvl < obstacle.level) {
            mes("You need an Agility level of ${obstacle.level} to attempt this.")
            return
        }
        val start = obstacle.start
        if (start != null && !isNear(start)) {
            mes("You can't do that from here.")
            return
        }
        move(obstacle.anim, obstacle.ticks, resolve(obstacle.end), obstacle.climb)
        statAdvance(stats.agility, obstacle.xp * xpMods.get(player, stats.agility))
        trackLap(obstacle)
    }

    private fun ProtectedAccess.trackLap(obstacle: Obstacle) {
        val last = progress[player]
        val previous = if (last != null && last.first == obstacle.course) last.second else 0
        val now = if (obstacle.step == 1 || obstacle.step == previous + 1) obstacle.step else 0
        if (obstacle.step != lastSteps[obstacle.course]) {
            progress[player] = obstacle.course to now
            return
        }
        progress.remove(player)
        if (now != obstacle.step) {
            return
        }
        val course = courses[obstacle.course] ?: return
        if (course.lapBonusXp > 0) {
            statAdvance(stats.agility, course.lapBonusXp * xpMods.get(player, stats.agility))
        }
        mes("You complete a lap of the ${course.title}.")
        val markSpawn = course.markSpawn
        if (course.markChance > 0 && markSpawn != null && random.of(course.markChance) == 0) {
            objRepo.add(AgilityObjs.mark_of_grace, resolve(markSpawn), MARK_DURATION, player)
            mes("A Mark of Grace appears on the course.")
        }
    }

    private suspend fun ProtectedAccess.shortcut(rows: List<Shortcut>) {
        val here = player.coords
        val shortcut =
            rows
                .filter { it.sideA.level == here.level || it.sideB.level == here.level }
                .minByOrNull { reach(it) }
        if (shortcut == null || reach(shortcut) > MAX_REACH) {
            mes("Nothing interesting happens.")
            return
        }
        val gate = shortcut.quest
        if (gate != null && !questDone(gate)) {
            mes("You need to complete ${gate.quest} to use this shortcut.")
            return
        }
        if (player.agilityLvl < shortcut.level) {
            mes("You need an Agility level of ${shortcut.level} to use this shortcut.")
            return
        }
        val a = resolve(shortcut.sideA)
        val b = resolve(shortcut.sideB)
        val end = if (distance(player.coords, a) <= distance(player.coords, b)) b else a
        move(shortcut.anim, shortcut.ticks, end, climb = false)
        if (shortcut.xp > 0) {
            statAdvance(stats.agility, shortcut.xp * xpMods.get(player, stats.agility))
        }
    }

    /** Tiles from the player to the nearer side of [row]. */
    private fun ProtectedAccess.reach(row: Shortcut): Int =
        minOf(distance(player.coords, resolve(row.sideA)), distance(player.coords, resolve(row.sideB)))

    private fun ProtectedAccess.questDone(gate: AgilityData.QuestGate): Boolean {
        val state =
            if (gate.varbit) player.vars[AgilityQuestVarBits.byName.getValue(gate.name)]
            else player.vars[AgilityQuestVarps.byName.getValue(gate.name)]
        return state >= gate.complete
    }

    private suspend fun ProtectedAccess.move(anim: String, ticks: Int, end: CoordGrid, climb: Boolean) {
        val seq = AgilitySeqs.byName.getValue(anim)
        if (climb) {
            anim(seq)
            delay(ticks)
            telejump(end)
            return
        }
        agilityCross(collision, seq, anim, ticks, end)
    }

    private fun ProtectedAccess.isNear(target: Target): Boolean {
        val coords = player.coords
        if (coords.level != target.level) return false
        val x = target.x
        val z = target.z
        return (x == null || abs(coords.x - x) <= 1) && (z == null || abs(coords.z - z) <= 1)
    }

    private fun ProtectedAccess.resolve(target: Target): CoordGrid =
        CoordGrid(target.x ?: player.coords.x, target.z ?: player.coords.z, target.level)

    private fun distance(a: CoordGrid, b: CoordGrid): Int = abs(a.x - b.x) + abs(a.z - b.z)

    private companion object {
        /** Marks of grace stay on the course for about ten minutes. */
        const val MARK_DURATION = 1000
        /**
         * A shortcut row is used only when the player is this close to one of its sides (a loc copy
         * in another map square has no row and must not move the player across the map).
         */
        const val MAX_REACH = 12

        const val STEPPING_STONE_ANIM = "human_steppingstonejump"
        /** Tiles from a stepping stone the jump starts from (shortcut sides sit 2 tiles off). */
        const val STONE_REACH = 2
    }
}
