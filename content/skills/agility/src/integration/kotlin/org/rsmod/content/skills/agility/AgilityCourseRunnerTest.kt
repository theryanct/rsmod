package org.rsmod.content.skills.agility

import jakarta.inject.Inject
import kotlin.math.abs
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.minigamePoints
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.registry.obj.ObjRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.agility.pyramid.PyramidBlockClock
import org.rsmod.content.skills.agility.pyramid.PyramidHazardTick
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocEntity
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.loc.LocZoneKey
import org.rsmod.game.map.LocZoneStorage
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.reach.ReachStrategy

/**
 * Every built agility course, lapped like a player (Ryan, 2026-11-29: "verify every agility course
 * can be completed"). The player is placed beside the first obstacle once; every later obstacle is
 * reached by the engine's own route (the client OpLoc packet on the loc's op slot, as clicked from
 * wherever the previous obstacle landed). Each obstacle must:
 * - not answer "I can't reach that!" / "Nothing interesting happens." / "You can't do that from
 *   here." (the Al Kharid tropical tree, the Barbarian ropeswing);
 * - play the reference anim in [AgilityCourseSeqs] (no generic Climb-over vault on a course net);
 * - land on its agility.tsv end tile, on a walkable tile (Draynor's narrow wall dropped the player
 *   in the air) unless [AgilityLandingTilesTest] allowlists that row;
 * - end in agilityLand (the seq cleared: the zip line held its slide pose) with the default BAS,
 *   and leave the player free to walk a tile (and back) on the next ticks.
 * A full lap must grant the obstacles' xp plus the course's lap bonus (agility.tsv, Wiki values).
 *
 * Real map locs are copied into the test world as the quest PlaythroughRunner does; collision is
 * the booted server's real map. Lines are printed as `AGILITY <course> ...`.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AgilityCourseRunnerTest {
    @Test fun GameTestState.`gnome stronghold course`() = runCourse("gnome")

    @Test fun GameTestState.`draynor rooftop course`() = runCourse("draynor")

    /** "Marks of grace per lap" off = OSRS: no mark goes to the inventory (it may spawn on the course). */
    @Test fun GameTestState.`draynor rooftop course with marks per lap off`() = runCourse("draynor", marksPerLap = false)

    /** Ryan (2026-11-29): toggle on with a full inventory, the lap's marks drop at the player's feet. */
    @Test
    fun GameTestState.`draynor lap with a full inventory drops the marks at the players feet`() {
        val mapLocs = realMapLocs()
        val map = collision
        val types = cacheLocs(this)
        val filler = cacheTypes.objs.values.first { it.internalName == "bronze_dagger" }
        runInjectedGameTest(GroundDeps::class, null, Agility::class, GenericObstacles::class) { deps ->
            player.setFeature(Feature.MarksOfGracePerLap, true)
            for (slot in 0 until player.inv.size) player.inv[slot] = InvObj(filler)
            CourseRun(this, map, mapLocs, "draynor", types, marksPerLap = false).lap()
            // lap() ends by walking the roof to the course mark tile: look where the lap finished
            // (the crate jump-down, 3103,3261,0, or its roof side), not under the player.
            val zones =
                listOf(0, 3).flatMap { level ->
                    (-8..8 step 8).flatMap { dx -> (-8..8 step 8).map { dz -> ZoneKey.from(CoordGrid(3103 + dx, 3261 + dz, level)) } }
                }.toSet()
            val dropped =
                zones.flatMap { deps.objs.findAll(it).toList() }.filter { it.type == AgilityObjs.mark_of_grace.id }.sumOf { it.count }
            check(dropped == player.minigamePoints(1)) { "AGILITY draynor full inventory: $dropped marks by the finish" }
        }
    }

    class GroundDeps @Inject constructor(val objs: ObjRegistry)

    /** Lumbridge & Draynor Easy (QH LumbridgeEasy notDrayAgi = bit 1): the real lap sets only it. */
    @Test
    fun GameTestState.`a draynor lap sets only the lumbridge diary agility bit`() {
        val mapLocs = realMapLocs()
        val map = collision
        val types = cacheLocs(this)
        runGameTest(Agility::class, GenericObstacles::class) {
            CourseRun(this, map, mapLocs, "draynor", types).lap()
            assertEquals(1L shl 1, AchievementDiaries().taskBits(player, DiaryRegion.Lumbridge))
        }
    }

    @Test fun GameTestState.`al kharid rooftop course`() = runCourse("alkharid")

    @Test fun GameTestState.`varrock rooftop course`() = runCourse("varrock")

    @Test fun GameTestState.`barbarian outpost course`() = runCourse("barbarian")

    @Test fun GameTestState.`canifis rooftop course`() = runCourse("canifis")

    @Test fun GameTestState.`falador rooftop course`() = runCourse("falador")

    @Test fun GameTestState.`seers rooftop course`() = runCourse("seers")

    @Test fun GameTestState.`pollnivneach rooftop course`() = runCourse("pollnivneach")

    @Test fun GameTestState.`rellekka rooftop course`() = runCourse("rellekka")

    @Test fun GameTestState.`ardougne rooftop course`() = runCourse("ardougne")

    @Disabled("not built: Wilderness Agility Course has no agility.tsv rows")
    @Test
    fun GameTestState.`wilderness course`() = runCourse("wilderness")

    @Disabled("not built: Ape Atoll Agility Course (Monkey Madness I) has no agility.tsv rows")
    @Test
    fun GameTestState.`ape atoll course`() = runCourse("apeatoll")

    /** Wiki: "level 48 Agility (cannot be boosted)"; "Your Agility boost won't help you here." */
    @Test
    fun GameTestState.`a boost does not open the ape atoll course`() {
        val result = attemptFirst("apeatoll", base = 47, current = 52, greegree = true)
        assertEquals(listOf("Your Agility boost won't help you here."), result.messages)
        assertEquals(result.from, result.to, "moved on a boost")
        assertEquals(0, result.xp, "xp on a boost")
    }

    @Test
    fun GameTestState.`a real level 48 crosses the first ape atoll obstacle`() {
        val result = attemptFirst("apeatoll", base = 48, current = 48, greegree = true)
        check(result.xp > 0 && result.to != result.from) { "level 48 did not cross: $result" }
    }

    /** Only Ape Atoll refuses boosts: elsewhere one still opens the obstacle. */
    @Test
    fun GameTestState.`a boost still opens the seers course`() {
        val result = attemptFirst("seers", base = 59, current = 60, greegree = false)
        check(result.xp > 0 && result.to != result.from) { "boosted 60 did not climb: $result" }
    }

    @Disabled("not built: Werewolf Agility Course has no agility.tsv rows")
    @Test
    fun GameTestState.`werewolf course`() = runCourse("werewolf")

    @Disabled(
        "built in quest code (content/quests coldwar/PenguinAgility.kt): lapped by ColdWarPlaythroughTest " +
            "`cold war agility course` in the quests integration suite"
    )
    @Test
    fun GameTestState.`penguin course`() = runCourse("penguin")

    /**
     * Ryan: the zip line played its anim, jumped straight to the end and left the player stuck in
     * the slide pose. It must exactmove along the line (3302 -> 3315 on z 3163, over its 7 ticks),
     * drop onto the level-1 roof, clear the seq and let the player walk.
     */
    @Test
    fun GameTestState.`al kharid zip line slides along the line and releases the player`() {
        val mapLocs = realMapLocs()
        val map = collision
        val types = cacheLocs(this)
        runGameTest(Agility::class, GenericObstacles::class) {
            CourseRun(this, map, mapLocs, "alkharid", types).zipline()
        }
    }

    /** A jump (Draynor wall scramble) and a walked crossing (tightrope), each cancelled part-way. */
    @Test
    fun GameTestState.`interrupted crossings still land with the default bas and no seq`() {
        val mapLocs = realMapLocs()
        val map = collision
        val types = cacheLocs(this)
        runGameTest(Agility::class, GenericObstacles::class) {
            val run = CourseRun(this, map, mapLocs, "draynor", types)
            run.interrupted(step = 5)
            run.interrupted(step = 2)
        }
    }

    /**
     * The ground steps (3354,2831,0) must be in the server map and lead onto level 1. Their level-0
     * tile carries its own LINK_BELOW, so GameMapDecoder.putLocs drops them at boot; the first
     * decoder fix duplicated level-0 locs and was withdrawn.
     */
    @Test
    fun GameTestState.`pyramid ground steps lead onto level 1`() {
        val mapLocs = realMapLocs()
        val map = collision
        val types = cacheLocs(this)
        val ids = locIdsByName(this)
        runGameTest(org.rsmod.content.skills.agility.pyramid.Pyramid::class, PlayerHitScript::class) {
            PyramidRun(this, map, mapLocs, types) { ids[it] }.groundStepsEntry()
        }
    }

    /**
     * Agility Pyramid: from level 1 (the steps' landing: the ground steps are tested above), every pyramid.tsv obstacle in file order (one op per
     * obstacle, on the hotspot nearest the player) and the steps up between levels, by the real
     * route; the five stone blocks on the way throw the player over (99 Agility never fails) and
     * the obstacle is clicked again, as in game. At the top the climbing rocks give the pyramid top
     * and the lap bonus, and the doorway returns the player to the base. Every obstacle and stone
     * block is checked like the course runners (reach, seq, walkable landing, default BAS, can
     * move) and the lap's xp must add up. The moving blocks are frozen here (timing hazards; see
     * `pyramid block pushes the player off the level`).
     */
    @Test
    fun GameTestState.`agility pyramid climb`() {
        val mapLocs = realMapLocs()
        val map = collision
        val types = cacheLocs(this)
        val ids = locIdsByName(this)
        val top = checkNotNull(cacheTypes.objs.values.firstOrNull { it.internalName == "agility_pyramid_gold_pyramid" })
        runGameTest(org.rsmod.content.skills.agility.pyramid.Pyramid::class, PlayerHitScript::class) {
            PyramidRun(this, map, mapLocs, types) { ids[it] }.climb(top.id)
        }
    }

    /** At 30 Agility with the roll forced to fail, the first stone block drops the player to the ground for 6. */
    @Test
    fun GameTestState.`pyramid stone block can drop the player a level`() {
        val mapLocs = realMapLocs()
        val map = collision
        val types = cacheLocs(this)
        val ids = locIdsByName(this)
        runGameTest(org.rsmod.content.skills.agility.pyramid.Pyramid::class, PlayerHitScript::class) {
            PyramidRun(this, map, mapLocs, types) { ids[it] }.stoneBlockFall()
        }
    }

    /** Standing on the level-1 block's walkway when it slides out pushes the player down for 8. */
    @Test
    fun GameTestState.`pyramid block pushes the player off the level`() {
        val mapLocs = realMapLocs()
        val map = collision
        val types = cacheLocs(this)
        val ids = locIdsByName(this)
        runGameTest(org.rsmod.content.skills.agility.pyramid.Pyramid::class, PlayerHitScript::class) {
            PyramidRun(this, map, mapLocs, types) { ids[it] }.blockPush()
        }
    }

    private fun GameTestState.runCourse(key: String, marksPerLap: Boolean = true) {
        val mapLocs = realMapLocs()
        val map = collision
        val types = cacheLocs(this)
        runGameTest(Agility::class, GenericObstacles::class) {
            player.setFeature(Feature.MarksOfGracePerLap, marksPerLap)
            CourseRun(this, map, mapLocs, key, types, marksPerLap).lap()
            // Kandarin Medium: "Complete a lap of the Barbarian agility course." (QH bit 12).
            if (key == "barbarian") {
                val bits = AchievementDiaries().taskBits(player, DiaryRegion.Kandarin)
                check(bits and (1L shl DiaryTask.KandarinBarbarianAgility.bit) != 0L) { "barbarian lap: Kandarin bits $bits" }
            }
        }
    }

    private fun GameTestState.attemptFirst(key: String, base: Int, current: Int, greegree: Boolean): CourseAttempt {
        val mapLocs = realMapLocs()
        val map = collision
        val types = cacheLocs(this)
        var result: CourseAttempt? = null
        runGameTest(Agility::class, GenericObstacles::class) {
            if (greegree) player.worn[Wearpos.RightHand.slot] = InvObj(AgilityObjs.ninja_greegrees.first())
            result = CourseRun(this, map, mapLocs, key, types).attemptFirst(base, current)
        }
        return checkNotNull(result)
    }

    private fun locIdsByName(state: GameTestState): Map<String, Int> =
        state.cacheTypes.locs.values.filter { it.internalName != null }.associate { it.internalName!! to it.id }

    private fun cacheLocs(state: GameTestState): (Int) -> UnpackedLocType? = { id ->
        state.cacheTypes.locs.getOrDefault(id, null)
    }

    private fun GameTestState.realMapLocs(): LocRegistry {
        var registry: LocRegistry? = null
        runAdvancedGameTest { advanced -> registry = advanced.readOnly.locRegistry }
        return checkNotNull(registry)
    }
}

/** One click on a course's first obstacle at a given level: what the player saw, and what it did. */
private data class CourseAttempt(val messages: List<String>, val from: CoordGrid, val to: CoordGrid, val xp: Int)

/** One course's lap (or a single obstacle) through the real op path. */
private class CourseRun(
    private val scope: GameTestScope,
    private val map: CollisionFlagMap,
    private val mapLocs: LocRegistry,
    private val key: String,
    private val locType: (Int) -> UnpackedLocType?,
    private val marksPerLap: Boolean = true,
) {
    private val player: Player
        get() = scope.player

    private val rows = AgilityCourseData.obstacles.filter { it.course == key }.sortedBy { it.step }
    private val events = ArrayList<AgilityTrace.Event>()
    private val log = StringBuilder()
    private val placed = HashSet<CoordGrid>()

    init {
        check(rows.isNotEmpty()) { "AGILITY $key: no agility.tsv obstacle rows (course not built)." }
        with(scope) { player.stats[stats.agility] = 99 }
    }

    fun lap() =
        traced {
            val course = AgilityCourseData.courses.first { it.key == key }
            placeBeside(rows.first())
            val before = player.statMap.getFineXP(stats.agility)
            val lapMessages = ArrayList<String>()
            val landings = ArrayList<CoordGrid>()
            val marksBefore = with(scope) { player.count(AgilityObjs.mark_of_grace) }
            for (row in rows) {
                if (key == "barbarian" && row.step == BARBARIAN_WALLS_STEP) ladderDown()
                lapMessages += cross(row)
                landings += player.coords
            }
            val gained = player.statMap.getFineXP(stats.agility) - before
            val expected = ((rows.sumOf { it.xp } + course.lapBonus) * 10).toInt()
            say("lap: gained ${gained / 10.0} xp, expected ${expected / 10.0} (obstacles + lap bonus ${course.lapBonus})")
            check(abs(gained - expected) <= rows.size + 1) {
                "AGILITY $key: lap gave ${gained / 10.0} xp, expected ${expected / 10.0}.\n$log"
            }
            check(lapMessages.any { it.startsWith("You complete a lap") }) {
                "AGILITY $key: no lap completion message.\n$log"
            }
            if (course.markChance > 0) {
                // "Marks of grace per lap" (default on) puts the lap's mark in the inventory; off, none.
                val marks = with(scope) { player.count(AgilityObjs.mark_of_grace) } - marksBefore
                if (marksPerLap) {
                    val expected = player.minigamePoints(1)
                    check(marks == expected) { "AGILITY $key: lap gave $marks marks of grace, expected $expected (toggle on).\n$log" }
                    check(lapMessages.none { it.startsWith("A Mark of Grace appears") }) {
                        "AGILITY $key: a mark spawned on the course with the toggle on.\n$log"
                    }
                } else {
                    check(marks == 0) { "AGILITY $key: $marks marks went to the inventory with the toggle off.\n$log" }
                }
            }
            course.markSpawn?.let { markReachable(it, landings) }
            say("PASS ${course.title}: ${rows.size} obstacles")
            print(log)
        }

    /** Clicks the first obstacle with Agility [base], boosted to [current]; nothing is asserted here. */
    fun attemptFirst(base: Int, current: Int): CourseAttempt {
        with(scope) {
            player.stats[stats.agility] = base
            player.setCurrentLevel(stats.agility, current)
        }
        val row = rows.first()
        placeBeside(row)
        val from = player.coords
        val before = player.statMap.getFineXP(stats.agility)
        val messages = ArrayList<String>()
        op(locFor(row))
        repeat(ATTEMPT_TICKS) {
            scope.advance()
            messages += scope.client.filterIsInstance<MessageGame>().map { it.message }
        }
        return CourseAttempt(messages, from, player.coords, player.statMap.getFineXP(stats.agility) - before)
    }

    fun zipline() =
        traced {
            val row = rows.first { it.locs.first() == "rooftops_kharid_slide_side" }
            placeBeside(row)
            cross(row)
            val move = events.filterIsInstance<AgilityTrace.Event.ExactMove>().singleOrNull()
            check(move != null) { "AGILITY zip line: no exactmove along the line (teleported?).\n$log" }
            check(move.from == CoordGrid(3302, 3163, 3) && move.to == CoordGrid(3315, 3163, 3)) {
                "AGILITY zip line: exactmove ${move.from} -> ${move.to}, expected 3302,3163,3 -> 3315,3163,3.\n$log"
            }
            check(move.cycles == row.ticks * 30) { "AGILITY zip line: ${move.cycles} client cycles.\n$log" }
            check(arrivalTicks >= row.ticks) { "AGILITY zip line: arrived after $arrivalTicks ticks.\n$log" }
            print(log)
        }

    fun interrupted(step: Int) =
        traced {
            val row = rows.first { it.step == step }
            placeBeside(row)
            val loc = locFor(row)
            events.clear()
            op(loc)
            // Cancel the script once the crossing has started (its anim reported), as a teleport,
            // death or logout does.
            var started = false
            for (tick in 1..20) {
                scope.advance()
                if (events.any { it is AgilityTrace.Event.Anim }) {
                    started = true
                    scope.advance()
                    break
                }
            }
            check(started) { "AGILITY interrupt ${row.key}: the crossing never started.\n$log" }
            player.cancelActiveCoroutine()
            scope.advance()
            val end = row.end.resolve(player.coords)
            say("interrupt ${row.key}: at ${player.coords} bas=${player.bas?.internalName} events=$events")
            check(row.end.matches(player.coords)) { "AGILITY interrupt ${row.key}: at ${player.coords}, not $end.\n$log" }
            check(player.bas == null) { "AGILITY interrupt ${row.key}: bas ${player.bas?.internalName} kept.\n$log" }
            check(events.any { it is AgilityTrace.Event.Land }) { "AGILITY interrupt ${row.key}: never landed.\n$log" }
            repeat(INTERRUPT_SETTLE_TICKS) { scope.advance() }
            checkCanMove(row)
            print(log)
        }

    private var arrivalTicks = 0

    /** Ops [row]'s loc and waits for the landing; returns the game messages seen. */
    private fun cross(row: AgilityCourseData.Obstacle): List<String> {
        val loc = locFor(row)
        events.clear()
        val from = player.coords
        op(loc)
        val messages = ArrayList<String>()
        var arrived = false
        arrivalTicks = 0
        for (tick in 1..MAX_TICKS) {
            scope.advance()
            messages += scope.client.filterIsInstance<MessageGame>().map { it.message }
            val bad = messages.firstOrNull { m -> REFUSALS.any { m.startsWith(it) } }
            check(bad == null) {
                "AGILITY $key ${row.step} ${row.locs.first()} at ${loc.coords}: '$bad' (player $from -> ${player.coords}).\n$log"
            }
            if (events.any { it is AgilityTrace.Event.Land } && row.end.matches(player.coords) && isIdle()) {
                arrived = true
                arrivalTicks = tick
                break
            }
        }
        val anim = events.filterIsInstance<AgilityTrace.Event.Anim>().firstOrNull()?.name
        say(
            "${row.step} ${row.locs.first()} at ${loc.coords}: $from -> ${player.coords} in $arrivalTicks ticks " +
                "anim=$anim bas=${player.bas?.internalName} events=$events messages=$messages"
        )
        check(arrived) {
            "AGILITY $key ${row.step} ${row.locs.first()}: never landed on ${row.end} (at ${player.coords}, " +
                "events=$events, messages=$messages).\n$log"
        }
        val expected = AgilityCourseSeqs.expected[row.key]
        check(anim == expected) { "AGILITY $key ${row.step}: anim $anim, expected $expected.\n$log" }
        val flags = AgilityCourseData.blockedFlags(map, player.coords)
        if (flags != null) {
            check(LANDING_ALLOWED.any { row.key == it }) {
                "AGILITY $key ${row.step}: landed on a non-walkable tile ${player.coords} ($flags).\n$log"
            }
            say("${row.step}: landing ${player.coords} is $flags (allowlisted in AgilityLandingTilesTest)")
        }
        scope.advance()
        check(player.bas == null) { "AGILITY $key ${row.step}: bas ${player.bas?.internalName} after landing.\n$log" }
        checkCanMove(row)
        return messages
    }

    /** Walks one tile off the landing and back (a jump stance / lock would keep the player put). */
    private fun checkCanMove(row: AgilityCourseData.Obstacle) {
        val here = player.coords
        val options =
            listOf(here.translate(1, 0), here.translate(-1, 0), here.translate(0, 1), here.translate(0, -1))
                .filter { AgilityCourseData.blockedFlags(map, it) == null }
        if (options.isEmpty()) {
            say("${row.step}: no walkable tile beside ${player.coords} (floored ridge); move check skipped")
            return
        }
        for (next in options) {
            with(scope) { player.moveGameClick(next) }
            scope.advance(MOVE_TICKS)
            if (player.coords == next) {
                // Back onto the landing for the next obstacle (the route may need a detour).
                with(scope) { player.moveGameClick(here) }
                scope.advance(MOVE_TICKS * 2)
                if (player.coords != here) {
                    say("${row.step}: walked off to $next but not back to $here (at ${player.coords}); placed back")
                    with(scope) { player.teleport(here) }
                    scope.advance()
                }
                return
            }
        }
        error("AGILITY $key ${row.step}: can't walk off $here to any of $options (stuck after landing).\n$log")
    }

    /** The row's loc nearest the player on its level, copied from the real map into the test world. */
    private fun locFor(row: AgilityCourseData.Obstacle): BoundLocInfo {
        val ids = row.locs.map { AgilityLocs.byName.getValue(it).id }.toSet()
        val here = player.coords
        // The instance at this row's take-off (one loc type can be several steps: the Barbarian
        // crumbling walls), else the one nearest the player.
        val anchor = row.start?.takeIf { it.x != null && it.z != null }?.resolve(here) ?: here
        val found =
            AgilityMapLocs.index(mapLocs)
                .filter { it.id in ids && it.coords.level == here.level }
                .minByOrNull { it.coords.chebyshevDistance(anchor) }
        check(found != null && found.coords.chebyshevDistance(here) <= LOC_RADIUS) {
            "AGILITY $key ${row.step}: no ${row.locs} within $LOC_RADIUS of $here (nearest ${found?.coords}).\n$log"
        }
        val type = checkNotNull(locType(found.id)) { "No loc type ${found.id}" }
        if (placed.add(found.coords)) {
            return scope.placeMapLoc(found.coords, type, found.shape, found.angle)
        }
        return BoundLocInfo(found, type)
    }

    private fun op(loc: BoundLocInfo) {
        val ops = checkNotNull(locType(loc.id)).op
        with(scope) {
            when (ops.indexOfFirst { it != null && !it.equals("Examine", ignoreCase = true) } + 1) {
                1 -> player.opLoc1(loc)
                2 -> player.opLoc2(loc)
                3 -> player.opLoc3(loc)
                4 -> player.opLoc4(loc)
                5 -> player.opLoc5(loc)
                else -> error("No op on ${loc.id}: ${ops.toList()}")
            }
        }
    }

    /**
     * OSRS mode (toggle off) drops marks on [mark]: it must be walk-reachable from a landing on its
     * level (Varrock's tile was out of reach).
     */
    private fun markReachable(mark: CoordGrid, landings: List<CoordGrid>) {
        val from =
            landings
                .filter { it.level == mark.level }
                .minByOrNull { kotlin.math.abs(it.x - mark.x) + kotlin.math.abs(it.z - mark.z) }
        checkNotNull(from) { "AGILITY $key: no landing on the mark level ${mark.level}.\n$log" }
        with(scope) {
            player.teleport(from)
            advance()
            player.moveGameClick(mark)
            repeat(MARK_WALK_TICKS) { if (player.coords != mark) advance() }
        }
        check(player.coords == mark) {
            "AGILITY $key: mark of grace tile $mark not reachable from $from (stopped at ${player.coords}).\n$log"
        }
        say("mark tile $mark reachable from $from")
    }

    /** Teleports beside [row]'s loc (only the first obstacle of a run): the walkable ring tile nearest its start. */
    private fun placeBeside(row: AgilityCourseData.Obstacle) {
        val ids = row.locs.map { AgilityLocs.byName.getValue(it).id }.toSet()
        val level = row.start?.level ?: if (row.climb) null else row.end.level
        val loc =
            AgilityMapLocs.index(mapLocs)
                .filter { it.id in ids && (level == null || it.coords.level == level) }
                .minByOrNull { candidate -> row.start?.let { distanceTo(candidate.coords, it) } ?: 0 }
        checkNotNull(loc) { "AGILITY $key ${row.step}: ${row.locs} not in the map." }
        val type = checkNotNull(locType(loc.id)) { "No loc type ${loc.id}" }
        val odd = loc.angleId and 1 != 0
        val width = if (odd) type.length else type.width
        val length = if (odd) type.width else type.length
        fun inside(tile: CoordGrid): Boolean =
            tile.x in loc.coords.x until loc.coords.x + width && tile.z in loc.coords.z until loc.coords.z + length
        val target = row.start?.takeIf { it.x != null && it.z != null }?.resolve(loc.coords)
        val tiles =
            (1..4).flatMap { r ->
                (-r..r + maxOf(width, length)).flatMap { dx ->
                    (-r..r + maxOf(width, length)).map { dz -> loc.coords.translate(dx, dz) }
                }
            }.distinct().sortedBy { tile -> target?.chebyshevDistance(tile) ?: tile.chebyshevDistance(loc.coords) }
        // Wall decorations (a rough wall, shapes 4-8) are used from their own tile (ReachStrategy
        // reachWallDeco), walls from the tile in front of their edge; a ring tile beside them
        // answered "I can't reach that!".
        val front =
            if (loc.shapeId in 4..8) {
                loc.coords
            } else if (loc.shapeId in 0..3) {
                when (loc.angleId) {
                    0 -> loc.coords.translate(-1, 0)
                    1 -> loc.coords.translate(0, 1)
                    2 -> loc.coords.translate(1, 0)
                    else -> loc.coords.translate(0, -1)
                }
            } else {
                null
            }
        val walkable =
            (listOfNotNull(target, front) + tiles)
                .filter { it == front || !inside(it) }
                .filter { AgilityCourseData.blockedFlags(map, it) == null }
        // A tile the engine's reach check accepts (a rough wall is used from one side only: the
        // corner / far side of the wall answered "I can't reach that!"), else the nearest walkable.
        val tile =
            front?.takeIf { it in walkable || loc.shapeId in 4..8 }
                ?: walkable.firstOrNull { reaches(it, loc, type) }
                ?: walkable.firstOrNull()
                ?: error("AGILITY $key ${row.step}: no walkable tile near ${loc.coords}.")
        with(scope) { player.teleport(tile) }
        scope.advance()
        say("start beside ${row.locs.first()} at ${loc.coords}: $tile")
    }

    private fun reaches(tile: CoordGrid, loc: LocInfo, type: UnpackedLocType): Boolean =
        tile.level == loc.coords.level &&
            ReachStrategy.reached(
                flags = map,
                level = tile.level,
                srcX = tile.x,
                srcZ = tile.z,
                destX = loc.coords.x,
                destZ = loc.coords.z,
                destWidth = type.width,
                destLength = type.length,
                srcSize = 1,
                locAngle = loc.angleId,
                locShape = loc.shapeId,
                blockAccessFlags = type.forceApproachFlags,
            )

    /** Barbarian Outpost: the ladder down from the ledge roof (generic ladder; not an agility row). */
    private fun ladderDown() {
        val ladder = AgilityMapLocs.byName(mapLocs, "barbarian_laddertop_norim", player.coords)
        if (ladder != null) {
            val type = checkNotNull(locType(ladder.id))
            val bound = if (placed.add(ladder.coords)) scope.placeMapLoc(ladder.coords, type, ladder.shape, ladder.angle) else BoundLocInfo(ladder, type)
            op(bound)
            repeat(LADDER_TICKS) { scope.advance() }
        }
        if (player.coords.level != 0) {
            // The generic ladder script is not loaded in this scope: step down as it would.
            say("WARN ladder did not move the player (${player.coords}); stepping down beside it")
            val bottom = CoordGrid(2532, 3546, 0)
            with(scope) { player.teleport(bottom) }
            scope.advance()
        }
        say("ladder down: ${player.coords}")
    }

    private fun isIdle(): Boolean = player.interaction == null && !player.isDelayed

    private fun distanceTo(coords: CoordGrid, tile: AgilityCourseData.Tile): Int =
        (tile.x?.let { abs(it - coords.x) } ?: 0) + (tile.z?.let { abs(it - coords.z) } ?: 0)

    private fun say(line: String) {
        log.append("AGILITY $key $line\n")
    }

    private inline fun traced(block: () -> Unit) {
        val me = player
        AgilityTrace.listener = { p, e -> if (p === me) events += e }
        try {
            block()
        } catch (t: Throwable) {
            print(log)
            throw t
        } finally {
            AgilityTrace.listener = null
        }
    }

    private companion object {
        const val MAX_TICKS = 60
        const val ATTEMPT_TICKS = 12
        const val MOVE_TICKS = 3
        const val LADDER_TICKS = 4
        const val LOC_RADIUS = 20
        const val INTERRUPT_SETTLE_TICKS = 4
        const val MARK_WALK_TICKS = 40
        const val BARBARIAN_WALLS_STEP = 5
        val REFUSALS =
            listOf(
                "I can't reach that",
                "Nothing interesting happens",
                "You can't do that from here",
                "You need an Agility level",
                "Invalid teleport",
                "You cannot climb that from this side",
            )
        /** Rows landing on a floored blockwalk tile (see AgilityLandingTilesTest.ALLOWLIST). */
        val LANDING_ALLOWED = setOf("draynor 2", "draynor 3", "pollnivneach 8", "ardougne 6")
    }
}

/** Real map locs of the agility data rows, indexed once (map + boot-spawned locs, by reflection). */
internal object AgilityMapLocs {
    @Volatile private var cached: List<LocInfo>? = null

    fun index(registry: LocRegistry): List<LocInfo> {
        cached?.let { return it }
        val ids = AgilityLocs.byName.values.map { it.id }.toHashSet() + ids(registry, "barbarian_laddertop_norim")
        val out = ArrayList<LocInfo>()
        val storage = registry.zoneStorage()
        for (map in listOf(storage.mapLocs, storage.spawnedLocs)) {
            map.forEachZone { zone, zoneLocs ->
                val iter = zoneLocs.byte2IntEntrySet().iterator()
                while (iter.hasNext()) {
                    val entry = iter.next()
                    val entity = LocEntity(entry.intValue)
                    if (entity.id !in ids) continue
                    val locKey = LocZoneKey(entry.byteKey)
                    val coords = CoordGrid(zone.x * 8 + locKey.x, zone.z * 8 + locKey.z, zone.level)
                    out += LocInfo(locKey.layer, coords, entity)
                }
            }
        }
        cached = out
        return out
    }

    /** The [id] loc nearest [near] within 2 tiles on its level (map + boot-spawned locs). */
    fun byId(registry: LocRegistry, id: Int, near: CoordGrid): LocInfo? {
        val storage = registry.zoneStorage()
        val found = ArrayList<LocInfo>()
        for (map in listOf(storage.mapLocs, storage.spawnedLocs)) {
            map.forEachZone { zone, zoneLocs ->
                if (zone.level == near.level && abs(zone.x * 8 - near.x) <= 16 && abs(zone.z * 8 - near.z) <= 16) {
                    val iter = zoneLocs.byte2IntEntrySet().iterator()
                    while (iter.hasNext()) {
                        val entry = iter.next()
                        val entity = LocEntity(entry.intValue)
                        if (entity.id != id) continue
                        val locKey = LocZoneKey(entry.byteKey)
                        val coords = CoordGrid(zone.x * 8 + locKey.x, zone.z * 8 + locKey.z, zone.level)
                        if (coords.chebyshevDistance(near) <= 2) found += LocInfo(locKey.layer, coords, entity)
                    }
                }
            }
        }
        return found.minByOrNull { it.coords.chebyshevDistance(near) }
    }

    /** Every map tile holding [id] (diagnostics). */
    fun allOf(registry: LocRegistry, id: Int): List<CoordGrid> {
        val storage = registry.zoneStorage()
        val out = ArrayList<CoordGrid>()
        for (map in listOf(storage.mapLocs, storage.spawnedLocs)) {
            map.forEachZone { zone, zoneLocs ->
                val iter = zoneLocs.byte2IntEntrySet().iterator()
                while (iter.hasNext()) {
                    val entry = iter.next()
                    if (LocEntity(entry.intValue).id != id) continue
                    val locKey = LocZoneKey(entry.byteKey)
                    out += CoordGrid(zone.x * 8 + locKey.x, zone.z * 8 + locKey.z, zone.level)
                }
            }
        }
        return out
    }

    fun byName(registry: LocRegistry, name: String, near: CoordGrid): LocInfo? {
        val wanted = ids(registry, name)
        return index(registry)
            .filter { it.id in wanted && it.coords.level == near.level }
            .minByOrNull { it.coords.chebyshevDistance(near) }
            ?.takeIf { it.coords.chebyshevDistance(near) <= 6 }
    }

    private fun ids(registry: LocRegistry, name: String): Set<Int> = setOfNotNull(LADDER_IDS[name])

    private fun LocRegistry.zoneStorage(): LocZoneStorage {
        val field = LocRegistry::class.java.getDeclaredField("locZones")
        field.isAccessible = true
        return field.get(this) as LocZoneStorage
    }

    /** Non-agility locs a course runner uses (loc.sym ids). */
    private val LADDER_IDS = mapOf("barbarian_laddertop_norim" to 42487)
}

/** The Agility Pyramid climb and its hazards through the real op path (see the tests' docs). */
private class PyramidRun(
    private val scope: GameTestScope,
    private val map: CollisionFlagMap,
    private val mapLocs: LocRegistry,
    private val locType: (Int) -> UnpackedLocType?,
    private val locId: (String) -> Int?,
) {
    private val player: Player
        get() = scope.player

    private val events = ArrayList<AgilityTrace.Event>()
    private val log = StringBuilder()
    private val placed = HashSet<CoordGrid>()
    private val rows = AgilityCourseData.rows("pyramid/pyramid.tsv")

    fun climb(topObj: Int) =
        traced {
            PyramidBlockClock.frozen = true
            try {
                with(scope) {
                    player.stats[stats.agility] = 99
                    player.setBaseLevel(stats.hitpoints, 99)
                    player.setCurrentLevel(stats.hitpoints, 99)
                }
                startOnLevel1()
                val xp = player.statMap.getFineXP(stats.agility)
                var expectedXp = 0.0
                var obstaclesDone = 0
                var tilts = 0
                var topTaken = false
                var lastGroup: List<String>? = null
                for (row in rows) {
                    when (row[0]) {
                        "stairs" -> {
                            if (row[1] != "agility_pyramid_steps1") continue
                            val at = tile(row[2])
                            if (at.level != player.coords.level || at.chebyshevDistance(player.coords) > 15) continue
                            val dest = tile(row[3])
                            op(row[1], at)
                            waitFor("stairs ${row[2]}") { player.coords == dest && isIdle() }
                        }
                        "obstacle" -> {
                            val group = listOf(row[4], row[6], row[7])
                            if (group == lastGroup) continue
                            lastGroup = group
                            // The climbing rocks are beside the top steps' landing, before the last
                            // stone block and jump round to the doorway (Wiki "Pyramid top").
                            if (tile(row[2]) == TOP_JUMP) {
                                op("agility_pyramid_wall_rocks", TOP_ROCKS)
                                waitFor("climbing rocks") { isIdle() && player.inv.objs.any { it?.id == topObj } }
                                topTaken = true
                            }
                            tilts += cross(row)
                            expectedXp += row[3].toDouble()
                            obstaclesDone++
                        }
                    }
                }
                expectedXp += tilts * STONE_BLOCK_XP
                check(tilts == STONE_BLOCKS) { "PYRAMID: crossed $tilts stone blocks, expected $STONE_BLOCKS.\n$log" }
                // The climbing rocks gave the pyramid top and the lap bonus (capped 1,000 at 99).
                check(topTaken) { "PYRAMID: never reached the climbing rocks.\n$log" }
                expectedXp += LAP_BONUS_AT_99
                val gained = (player.statMap.getFineXP(stats.agility) - xp) / 10.0
                say("TOP: $obstaclesDone obstacles + $tilts stone blocks + bonus: $gained xp (expected $expectedXp)")
                check(abs(gained - expectedXp) < 0.5) { "PYRAMID: lap gave $gained xp, expected $expectedXp.\n$log" }
                // Back down: the doorway returns to the base.
                op("agility_pyramid_door_hotspot", TOP_DOOR)
                waitFor("doorway") { player.coords == BOTTOM && isIdle() }
                canMove("bottom")
                say("PASS pyramid: $obstaclesDone obstacles, $tilts stone blocks, $gained xp, back at ${player.coords}")
                check(obstaclesDone > 10) { "PYRAMID: only $obstaclesDone obstacles crossed.\n$log" }
            } finally {
                PyramidBlockClock.frozen = false
            }
        }

    fun stoneBlockFall() =
        traced {
            with(scope) {
                player.stats[stats.agility] = 30
                player.setBaseLevel(stats.hitpoints, 99)
                player.setCurrentLevel(stats.hitpoints, 99)
            }
            startOnLevel1()
            val xp = player.statMap.getFineXP(stats.agility)
            // Walk north up the west side: the route stops on the first stone block (3354,2841,1).
            events.clear()
            scope.random.next = 0
            with(scope) { player.moveGameClick(CoordGrid(3354, 2847, 1)) }
            waitFor("stone block fall") { events.any { it is AgilityTrace.Event.Land } && isIdle() }
            scope.advance(2)
            val anim = events.filterIsInstance<AgilityTrace.Event.Anim>().firstOrNull()?.name
            say("stone block fall: anim=$anim at ${player.coords} hp=${player.hitpoints} events=$events")
            check(anim == "agility_pyramid_tilt_fall") { "PYRAMID stone block: anim $anim.\n$log" }
            check(player.coords.level == 0) { "PYRAMID stone block: not dropped a level (${player.coords}).\n$log" }
            check(player.hitpoints == 99 - 6) { "PYRAMID stone block: hp ${player.hitpoints}, expected 93.\n$log" }
            check(player.statMap.getFineXP(stats.agility) == xp) { "PYRAMID stone block: xp on a fall.\n$log" }
            check(player.bas == null) { "PYRAMID stone block: bas ${player.bas?.internalName}.\n$log" }
            check(AgilityCourseData.blockedFlags(map, player.coords) == null) {
                "PYRAMID stone block: landed on a blocked tile ${player.coords}.\n$log"
            }
            canMove("stone block fall")
        }

    fun blockPush() =
        traced {
            with(scope) {
                player.stats[stats.agility] = 99
                player.setBaseLevel(stats.hitpoints, 99)
                player.setCurrentLevel(stats.hitpoints, 99)
            }
            startOnLevel1()
            events.clear()
            // The level-1 block slides east over x 3374-3375, z 2847-2848 for 5 ticks of every 15.
            with(scope) { player.teleport(EAST_BLOCK_WALKWAY) }
            waitFor("pyramid block push") { events.any { it is AgilityTrace.Event.Land } && isIdle() }
            scope.advance(2)
            val anim = events.filterIsInstance<AgilityTrace.Event.Anim>().firstOrNull()?.name
            say("block push: anim=$anim at ${player.coords} hp=${player.hitpoints} events=$events")
            check(anim == "agility_pyramid_block_push_2") { "PYRAMID block: anim $anim.\n$log" }
            check(player.coords.level == 0) { "PYRAMID block: not pushed down a level (${player.coords}).\n$log" }
            check(player.hitpoints == 99 - 8) { "PYRAMID block: hp ${player.hitpoints}, expected 91.\n$log" }
            check(player.bas == null) { "PYRAMID block: bas ${player.bas?.internalName}.\n$log" }
            canMove("block push")
        }

    fun groundStepsEntry() = traced {
        // The pyramid needs 30 Agility (the steps answered "You need an Agility level of 30").
        with(scope) { player.stats[stats.agility] = 99 }
        groundSteps()
    }

    /**
     * Starts on level 1 at the ground steps' landing (3354,2833,1), with the hazard tick the steps
     * would start; the steps themselves are `pyramid ground steps lead onto level 1`.
     */
    private fun startOnLevel1() {
        val first = rows.first { it[0] == "stairs" }
        with(scope) { player.teleport(walkableNear(tile(first[3]))) }
        PyramidHazardTick.start(player)
        scope.advance()
        say("start on level 1 at ${player.coords}")
    }

    /** The ground steps (3354,2831,0) must be in the server map (GameMapDecoder LINK_BELOW). */
    private fun groundSteps() {
        val first = rows.first { it[0] == "stairs" }
        val at = tile(first[2])
        val id = checkNotNull(locId(first[1]))
        checkNotNull(AgilityMapLocs.byId(mapLocs, id, at)) {
            "PYRAMID: ground steps ${first[2]} not in the server map (dropped at boot: GameMapDecoder LINK_BELOW)."
        }
        with(scope) { player.teleport(walkableNear(at.translate(0, -1))) }
        scope.advance()
        val dest = tile(first[3])
        op(first[1], at)
        waitFor("ground steps") { player.coords == dest && isIdle() }
    }

    /** One obstacle; returns the stone blocks thrown over on the way (each re-clicks the obstacle). */
    private fun cross(row: List<String>): Int {
        val at = tile(row[2])
        val a = checkNotNull(AgilityCourseData.tile(row[6]))
        val b = checkNotNull(AgilityCourseData.tile(row[7]))
        val label = "${row[1]} ${row[2]}"
        var tilts = 0
        val level = player.coords.level
        while (true) {
            events.clear()
            op(row[1], at)
            var tilted = false
            waitFor(label) {
                val anims = events.filterIsInstance<AgilityTrace.Event.Anim>().map { it.name }
                val landed = events.any { it is AgilityTrace.Event.Land } && isIdle()
                tilted = landed && TILT_ANIM in anims && row[4] !in anims
                tilted || (landed && row[4] in anims && (a.matches(player.coords) || b.matches(player.coords)))
            }
            if (tilted) {
                tilts++
                check(tilts <= 2) { "PYRAMID $label: thrown over $tilts stone blocks on the way.\n$log" }
                landingChecks("stone block before $label", TILT_ANIM, level)
                continue
            }
            landingChecks(label, row[4], level)
            return tilts
        }
    }

    private fun landingChecks(label: String, expected: String, level: Int) {
        val anim = events.filterIsInstance<AgilityTrace.Event.Anim>().firstOrNull()?.name
        check(anim == expected) { "PYRAMID $label: anim $anim, expected $expected.\n$log" }
        check(player.coords.level == level) { "PYRAMID $label: fell to ${player.coords}.\n$log" }
        scope.advance()
        check(player.bas == null) { "PYRAMID $label: bas ${player.bas?.internalName}.\n$log" }
        val flags = AgilityCourseData.blockedFlags(map, player.coords)
        check(flags == null) { "PYRAMID $label: landed on ${player.coords} ($flags).\n$log" }
        canMove(label)
    }

    /** Walks one tile off the landing and back (not onto a stone block's or moving block's walkway). */
    private fun canMove(label: String) {
        val here = player.coords
        val options =
            listOf(here.translate(1, 0), here.translate(-1, 0), here.translate(0, 1), here.translate(0, -1))
                .filter { AgilityCourseData.blockedFlags(map, it) == null && HAZARD_TILES.none { h -> h(it) } }
        if (options.isEmpty()) {
            say("$label: no walkable tile beside $here; move check skipped")
            return
        }
        for (next in options) {
            with(scope) { player.moveGameClick(next) }
            scope.advance(3)
            if (player.coords == next) {
                with(scope) { player.moveGameClick(here) }
                scope.advance(6)
                if (player.coords != here) {
                    say("$label: walked off to $next but not back to $here (at ${player.coords}); placed back")
                    with(scope) { player.teleport(here) }
                    scope.advance()
                }
                return
            }
        }
        error("PYRAMID $label: can't walk off $here to any of $options (stuck after landing).\n$log")
    }

    private fun waitFor(label: String, done: () -> Boolean) {
        val from = player.coords
        val messages = ArrayList<String>()
        for (tick in 1..60) {
            scope.advance()
            messages += scope.client.filterIsInstance<MessageGame>().map { it.message }
            val bad = messages.firstOrNull { m -> PYRAMID_REFUSALS.any { m.startsWith(it) } }
            check(bad == null) { "PYRAMID $label: '$bad' ($from -> ${player.coords}).\n$log" }
            if (done()) {
                say("$label: $from -> ${player.coords} in $tick ticks events=$events messages=$messages")
                return
            }
        }
        error("PYRAMID $label: not done after 60 ticks ($from -> ${player.coords}, events=$events, $messages).\n$log")
    }

    private fun op(name: String, at: CoordGrid) {
        val id = checkNotNull(locId(name)) { "No loc sym $name" }
        val real =
            AgilityMapLocs.byId(mapLocs, id, at)
                ?: error(
                    "PYRAMID: no $name ($id) within 2 of $at in the map " +
                        "(all: ${AgilityMapLocs.allOf(mapLocs, id).take(12)}).\n$log"
                )
        val type = checkNotNull(locType(real.id))
        val bound =
            if (placed.add(real.coords)) scope.placeMapLoc(real.coords, type, real.shape, real.angle)
            else BoundLocInfo(real, type)
        val slot = type.op.indexOfFirst { it != null && !it.equals("Examine", ignoreCase = true) } + 1
        with(scope) {
            when (slot) {
                1 -> player.opLoc1(bound)
                2 -> player.opLoc2(bound)
                else -> player.opLoc3(bound)
            }
        }
    }

    private fun tile(text: String): CoordGrid = checkNotNull(AgilityCourseData.tile(text)).resolve(CoordGrid.NULL)

    private fun walkableNear(tile: CoordGrid): CoordGrid =
        (0..3).asSequence()
            .flatMap { r -> (-r..r).asSequence().flatMap { dx -> (-r..r).asSequence().map { dz -> tile.translate(dx, dz) } } }
            .firstOrNull { AgilityCourseData.blockedFlags(map, it) == null } ?: tile

    private fun isIdle(): Boolean = player.interaction == null && !player.isDelayed

    private fun say(line: String) {
        log.append("PYRAMID $line\n")
    }

    private inline fun traced(block: () -> Unit) {
        val me = player
        AgilityTrace.listener = { p, e -> if (p === me) events += e }
        try {
            block()
            print(log)
        } catch (t: Throwable) {
            print(log)
            throw t
        } finally {
            AgilityTrace.listener = null
        }
    }

    private companion object {
        val PYRAMID_REFUSALS =
            listOf("I can't reach that", "Nothing interesting happens", "You can't do that from here", "Invalid teleport")

        const val TILT_ANIM = "agility_pyramid_tilting_floor"
        const val STONE_BLOCKS = 5
        const val STONE_BLOCK_XP = 12.0
        const val LAP_BONUS_AT_99 = 1000.0
        val TOP_ROCKS = CoordGrid(3043, 4697, 3)
        val TOP_JUMP = CoordGrid(3046, 4697, 3)
        val TOP_DOOR = CoordGrid(3045, 4696, 3)
        val BOTTOM = CoordGrid(3364, 2829, 0)
        val EAST_BLOCK_WALKWAY = CoordGrid(3374, 2847, 1)

        private fun box(x: Int, z: Int, level: Int): (CoordGrid) -> Boolean = { c ->
            c.level == level && c.x in x..x + 1 && c.z in z..z + 1
        }

        /** Stone block footprints and moving block walkways (Pyramid.kt PyramidHazards). */
        val HAZARD_TILES =
            listOf(
                box(3354, 2841, 1),
                box(3368, 2849, 2),
                box(3374, 2835, 1),
                box(3048, 4699, 2),
                box(3044, 4699, 3),
                box(3374, 2847, 1),
                box(3366, 2847, 3),
            )
    }
}
