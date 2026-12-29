package org.rsmod.content.skills.agility

import jakarta.inject.Inject
import java.util.WeakHashMap
import kotlin.math.abs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.features.minigamePoints
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.agilityLvl
import org.rsmod.api.player.stat.baseAgilityLvl
import org.rsmod.api.player.stat.rangedLvl
import org.rsmod.api.player.stat.strengthLvl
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
import org.rsmod.content.skills.agility.dorgesh.DorgeshState
import org.rsmod.content.skills.agility.dorgesh.DorgeshState.agilityLegAllowed
import org.rsmod.content.skills.agility.dorgesh.DorgeshState.agilityLegCrossed
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.isType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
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
    private val diaries: AchievementDiaries,
    private val objTypes: ObjTypeList,
) : PluginScript() {
    /** Player -> (course key, last obstacle step completed in order). */
    private val progress = WeakHashMap<Player, Pair<String, Int>>()

    private val courses by lazy { AgilityData.courses.associateBy { it.key } }
    private val lastSteps by lazy {
        AgilityData.obstacles.groupBy { it.course }.mapValues { (_, list) -> list.maxOf { it.step } }
    }
    /** A course's requirement: its lowest obstacle level (the Wiki's course table: Draynor 1, Ardougne 90). */
    private val courseLevels by lazy {
        AgilityData.obstacles.groupBy { it.course }.mapValues { (_, list) -> list.minOf { it.level } }
    }

    override fun ScriptContext.startup() {
        val registered = HashSet<Int>()
        // One loc type can be several steps of a course (the Barbarian Outpost crumbling walls):
        // the row whose start/end is nearest the player is the one used.
        val obstacleRows = LinkedHashMap<String, MutableList<Obstacle>>()
        for (obstacle in AgilityData.obstacles) {
            for (name in obstacle.locs) {
                obstacleRows.getOrPut(name) { ArrayList() } += obstacle
            }
        }
        for ((name, rows) in obstacleRows) {
            register(name, registered) { obstacle(rows, it) }
            // Obstacles used across a gap or over a wall edge (no walkable tile reaches them, so the
            // op route says "I can't reach that!"): also answer from AP_REACH tiles away.
            val reach = AP_REACH[name] ?: continue
            registerAp(name, reach) { obstacle(rows, it) }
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
            register(name, registered) { shortcut(rows, name, it) }
            // Stepping stones sit in water: no walkable tile touches them, so the op route never
            // arrives. Like OSRS's ap range, they also answer from up to STONE_REACH tiles away.
            if (rows.any { it.anim == STEPPING_STONE_ANIM }) {
                registerAp(name) { shortcut(rows, name, it) }
            } else {
                AP_REACH[name]?.let { reach -> registerAp(name, reach) { shortcut(rows, name, it) } }
            }
        }
    }

    private fun ScriptContext.registerAp(
        name: String,
        reach: Int = STONE_REACH,
        action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
    ) {
        val loc = AgilityLocs.byName.getValue(name)
        val op = locTypes[loc].op.indexOfFirst { it != null && !it.equals("Examine", ignoreCase = true) }
        if (op != 0 || eventBus.isClaimed(LocEvents.Ap1::class.java, loc.id)) return
        onApLoc1(loc) { if (isWithinApRange(it.loc, reach)) this.action(it.loc) }
    }

    private fun ScriptContext.register(
        name: String,
        registered: MutableSet<Int>,
        action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
    ) {
        val loc = AgilityLocs.byName.getValue(name)
        if (!registered.add(loc.id)) {
            return
        }
        val op = locTypes[loc].op.indexOfFirst { it != null && !it.equals("Examine", ignoreCase = true) }
        when (op + 1) {
            1 -> if (!isLocOpBound(loc, 1)) onOpLoc1(loc) { this.action(it.loc) }
            2 -> if (!isLocOpBound(loc, 2)) onOpLoc2(loc) { this.action(it.loc) }
            3 -> if (!isLocOpBound(loc, 3)) onOpLoc3(loc) { this.action(it.loc) }
            4 -> if (!isLocOpBound(loc, 4)) onOpLoc4(loc) { this.action(it.loc) }
            5 -> if (!isLocOpBound(loc, 5)) onOpLoc5(loc) { this.action(it.loc) }
        }
    }

    private suspend fun ProtectedAccess.obstacle(rows: List<Obstacle>, loc: BoundLocInfo) {
        val obstacle =
            if (rows.size == 1) {
                rows.single()
            } else {
                rows.minBy { distance(loc.coords, resolve(it.start ?: it.end)) }
            }
        if (player.agilityLvl < obstacle.level) {
            mes("You need an Agility level of ${obstacle.level} to attempt this.")
            return
        }
        // Wiki "Ape Atoll Agility Course": "level 48 Agility (cannot be boosted)", with this message.
        if (obstacle.course == APE_ATOLL && player.baseAgilityLvl < obstacle.level) {
            mes("Your Agility boost won't help you here.")
            return
        }
        // Wiki "Ape Atoll Agility Course": only a ninja monkey (small/medium) or Kruk greegree can
        // use it; otherwise "Only the stealthiest and most agile monkey can use this!".
        if (obstacle.course == APE_ATOLL && AgilityObjs.ninja_greegrees.none { player.worn[Wearpos.RightHand.slot]?.id == it.id }) {
            mes("Only the stealthiest and most agile monkey can use this!")
            return
        }
        val start = obstacle.start
        if (start != null && !isNear(start)) {
            mes("You can't do that from here.")
            return
        }
        move(obstacle.anim, obstacle.ticks, resolve(obstacle.end), obstacle.climb, start?.let { resolve(it) })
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
        // Kandarin Medium: "Complete a lap of the Barbarian agility course."
        if (course.key == "barbarian") diaries.complete(player, DiaryTask.KandarinBarbarianAgility)
        // Kandarin Hard: "Complete a lap of the Seers' Village agility course."
        if (course.key == "seers") diaries.complete(player, DiaryTask.KandarinSeersRooftop)
        // Fremennik Elite: "Complete a lap of the Rellekka agility course."
        if (course.key == "rellekka") diaries.complete(player, DiaryTask.FremennikRellekkaRooftop)
        if (course.lapBonusXp > 0) {
            statAdvance(stats.agility, course.lapBonusXp * xpMods.get(player, stats.agility))
        }
        mes("You complete a lap of the ${course.title}.")
        // Lumbridge & Draynor Easy: "Complete a lap of the Draynor Village agility course."
        if (course.key == "draynor") diaries.complete(player, DiaryTask.LumbDraynorAgility)
        // Lumbridge & Draynor Medium: "Complete a lap of the Al Kharid agility course."
        if (course.key == "alkharid") diaries.complete(player, DiaryTask.LumbAlKharidRooftop)
        // Morytania Medium: "Complete a lap of the Canifis agility course."
        if (course.key == "canifis") diaries.complete(player, DiaryTask.MorytaniaCanifisAgility)
        // Desert Hard: "Complete a lap of the Pollnivneach agility course."
        if (course.key == "pollnivneach") diaries.complete(player, DiaryTask.DesertPollnivneachRooftop)
        // Kourend & Kebos Easy: "Do a lap of either tier of the Shayzien Agility Course." (basic
        // tier built; the advanced tier isn't).
        if (course.key == "shayzien") diaries.complete(player, DiaryTask.KourendShayzienAgility)
        // Western Provinces Hard: "Complete a lap of the Ape Atoll agility course."
        if (course.key == APE_ATOLL) diaries.complete(player, DiaryTask.WesternApeAgility)
        // Western Provinces Easy: "Complete a lap of the Gnome agility course."
        if (course.key == "gnome") diaries.complete(player, DiaryTask.WesternGnomeAgility)
        // Wilderness Medium: "Complete a lap of the Wilderness Agility Course."
        if (course.key == "wilderness") diaries.complete(player, DiaryTask.WildernessAgility)
        // Varrock Medium: "Complete a lap of the Varrock Agility course."
        if (course.key == "varrock") diaries.complete(player, DiaryTask.VarrockAgility)
        // Falador Hard: "Complete a lap of the Falador rooftop agility course."
        if (course.key == "falador") diaries.complete(player, DiaryTask.FaladorRooftop)
        if (course.key == "ardougne") diaries.complete(player, DiaryTask.ArdyRooftop)
        if (course.markChance <= 0) {
            return
        }
        val bonus = if (course.key == "seers") seersMarkBonus() else 0
        if (player.isFeatureOn(Feature.MarksOfGracePerLap)) {
            awardLapMarks(bonus)
            return
        }
        val markSpawn = course.markSpawn
        // A [bonus]% more marks: the 1/markChance lap roll scaled by 1 + bonus/100. Wiki "Agility"
        // (Mod Ash): "If your unboosted level is 20 higher than required for the course, the rate is
        // reduced to 20% of its normal rate", not gradually. Wiki "Mark of grace": "Due to a coding error,
        // this rate reduction does not apply to the Canifis Rooftop Course."
        val nerfed =
            course.key != "canifis" && player.baseAgilityLvl >= (courseLevels[course.key] ?: 1) + MARK_NERF_LEVELS
        val scale = if (nerfed) MARK_NERF_DIVISOR else 1
        if (markSpawn != null && random.of(course.markChance * 100 * scale) < 100 + bonus) {
            objRepo.add(AgilityObjs.mark_of_grace, resolve(markSpawn), MARK_DURATION, player)
            mes("A Mark of Grace appears on the course.")
        }
    }

    /**
     * Ryan's "Marks of grace per lap" (::features, default on): 1 x the minigame point multiplier
     * per lap, into the inventory; with no room, on the floor at the player's feet (Ryan
     * 2026-11-29: drop at feet, not the bank). No mark spawns on the course. // authored
     */
    private fun ProtectedAccess.awardLapMarks(bonus: Int) {
        // Authored: the Seers' diary bonus (Kandarin headgear) is a [bonus]% chance of one more.
        val marks = player.minigamePoints(1) + (if (bonus > 0 && random.of(100) < bonus) 1 else 0)
        val mark = AgilityObjs.mark_of_grace
        if (!invAdd(inv, mark, marks).success) {
            objRepo.add(mark, player.coords, MARK_DURATION, player, count = marks)
            mes("Your inventory is full, so the marks drop at your feet.") // authored
        }
        val word = if (marks == 1) "Mark" else "Marks"
        mes("You receive $marks $word of Grace for the lap.")
    }

    /**
     * Wiki "Kandarin Diary" rewards: 5% more marks of grace on the Seers' Village Rooftop Course
     * (easy), 10% (medium), 15% (hard): active once the tier's reward is claimed (Wiki "Kandarin
     * headgear 2": "always active upon claiming rewards").
     */
    private fun ProtectedAccess.seersMarkBonus(): Int {
        val claimed = { tier: DiaryTier -> diaries.claimed(player, DiaryRegion.Kandarin, tier) }
        return when {
            claimed(DiaryTier.Hard) -> 15
            claimed(DiaryTier.Medium) -> 10
            claimed(DiaryTier.Easy) -> 5
            else -> 0
        }
    }

    private suspend fun ProtectedAccess.shortcut(rows: List<Shortcut>, name: String, loc: BoundLocInfo) {
        val other = OTHER_COPIES.firstOrNull { it.matches(name, loc.coords) }
        if (other != null) {
            mes(other.message)
            return
        }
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
            mes("You need to complete ${gate.quest} to use this shortcut.") // Authored (not Wiki).
            return
        }
        // Item and other-skill refusals are silent: neither the Wiki nor the cache gives their
        // lines (Wiki "Mith grapple": "Both items must be equipped"; levels per shortcut page).
        if (!hasItems(shortcut.items) || !hasSkills(shortcut.skills)) return
        val a = resolve(shortcut.sideA)
        val b = resolve(shortcut.sideB)
        val end = if (distance(player.coords, a) <= distance(player.coords, b)) b else a
        // A row's level is for side A to side B; [LEVEL_BACK] holds a level of its own for the way back.
        val need = if (end == a) LEVEL_BACK[shortcut.locs.first()] ?: shortcut.level else shortcut.level
        if (player.agilityLvl < need) {
            mes("You need an Agility level of $need to use this shortcut.") // Authored (not Wiki).
            return
        }
        val dorgesh = shortcut.locs.any { it in DorgeshState.COURSE_LOCS }
        // Dorgesh-Kaan Agility Course: delicate parts only go by the grapple route.
        if (dorgesh && !agilityLegAllowed()) return
        if (end == a && shortcut.locs.any { it in ONE_WAY_LOCS }) {
            // Authored (not Wiki); the item-gated rows refuse silently (no source gives a line).
            if (shortcut.items == null) mes("You can't climb back up the rocks from here.")
            return
        }
        val failure = shortcut.failure
        if (failure != null && failed(failure)) {
            fail(failure)
            return
        }
        move(shortcut.anim, shortcut.ticks, end, climb = shortcut.locs.any { it in CLIMB_LOCS })
        if (dorgesh) agilityLegCrossed()
        if (shortcut.xp > 0) {
            statAdvance(stats.agility, shortcut.xp * xpMods.get(player, stats.agility))
        }
        // Varrock Easy: "Jump over the fence south of Varrock." (3240,3334-3335)
        if ("lumbridge_sc_fencejump" in shortcut.locs && a.x in 3235..3245 && a.z in 3330..3340) {
            diaries.complete(player, DiaryTask.VarrockFence)
        }
        // Lumbridge & Draynor Hard: "Squeeze past the jutting wall on your way to the cosmic altar."
        if ("fairy_sc_juttingwall" in shortcut.locs) diaries.complete(player, DiaryTask.LumbJuttingWall)
        // Morytania Hard: "Use the shortcut to get to the bridge over the Salve." (either railing)
        if (shortcut.locs.any { it.startsWith("morytania_railing_sc_fence") }) {
            diaries.complete(player, DiaryTask.MorytaniaSalveBridge)
        }
        // Morytania Hard: "Climb up the advanced spike chain within Slayer Tower." (up to floor 2)
        if ("slayertower_sc_chainbottom" in shortcut.locs && end.level == 2) {
            diaries.complete(player, DiaryTask.MorytaniaAdvancedSpikes)
        }
        // Varrock Hard: "Squeeze through the obstacle pipe in Edgeville dungeon." (either way)
        if ("varrock_dungeon_pipe_sc" in shortcut.locs) diaries.complete(player, DiaryTask.VarrockObstaclePipe)
        // Falador Elite: "Jump over the strange floor in Taverley dungeon." (the jump never fails
        // here, so no damage is ever taken).
        if ("taverly_dungeon_floor_spikes_sc" in shortcut.locs) diaries.complete(player, DiaryTask.FaladorStrangeFloor)
        // Kandarin Easy: "Cross the Coal truck log shortcut." (2598-2603,3477, either way)
        if ("mine_log_balance1" in shortcut.locs) {
            diaries.complete(player, DiaryTask.KandarinLogShortcut)
        }
        // Western Medium: "Take the agility shortcut from the Grand Tree to Otto's Grotto." (the
        // Stronghold rocks, climbed out to the bottom rock's side, 2489,3520)
        if ("gnome_stronghold_sc_rock_top" in shortcut.locs && end.z >= GNOME_ROCKS_BOTTOM_Z) {
            diaries.complete(player, DiaryTask.WesternGnomeShortcut)
        }
        // Falador Easy: "Climb over the western Falador wall." (the crumbling wall, 2935,3355)
        if ("fai_falador_castle_crumble_mid" in shortcut.locs && a.x in 2930..2940 && a.z in 3350..3360) {
            diaries.complete(player, DiaryTask.FaladorWall)
        }
        // Wilderness Hard: "Take the agility shortcut from Trollheim into the Wilderness."
        if ("trollheim_wildy_climb_rocks" in shortcut.locs) diaries.complete(player, DiaryTask.WildernessTrollShortcut)
        // Western Elite: "Use the Elven overpass advanced cliffside shortcut." (the 85 row, either way)
        if ("elves_overpass_sc_rocks_top" in shortcut.locs && shortcut.level == ELVEN_ADVANCED_LEVEL) {
            diaries.complete(player, DiaryTask.WesternAdvancedShortcut)
        }
        // Kourend & Kebos Medium: "Use the boulder leap shortcut in the Arceuus essence mine."
        if ("archeuus_runestone_shortcut_boulder" in shortcut.locs) diaries.complete(player, DiaryTask.KourendBoulderLeap)
        // Falador Medium: "Grapple up and then jump off the north Falador wall." (Wiki "Rough
        // wall (Falador)": not without the grapple; these rows need it)
        if (shortcut.locs.any { it in FALADOR_GRAPPLE_WALLS }) {
            diaries.complete(player, DiaryTask.FaladorNorthWall)
        }
        // Ardougne Medium: "Grapple over Yanille's south wall." (Wiki "Wall (Yanille)": likewise)
        if ("xbows_yanille_castlewall" in shortcut.locs) {
            diaries.complete(player, DiaryTask.ArdyYanilleWall)
        }
        // Falador Medium: "Squeeze through the crevice in the Dwarven mines." (either way)
        if ("dwarf_mines_sc_wall_crack" in shortcut.locs) {
            diaries.complete(player, DiaryTask.FaladorDwarvenCrevice)
        }
    }

    /**
     * The shortcut's Wiki failure roll (agility.tsv columns 10-12): a skilling success chart
     * (low/high out of 256 on the Agility level, [statRandom]) or a flat percentage.
     */
    private fun ProtectedAccess.failed(failure: AgilityData.Failure): Boolean {
        val flat = failure.flatPercent
        if (flat != null) return random.of(100) < flat
        return !statRandom(stats.agility, failure.low, failure.high, 0)
    }

    /**
     * A failed attempt: the Wiki's damage, no xp. The player stays on the take-off side unless the
     * Wiki names where a fall lands. No chat line and no fall anim: no source gives either for
     * these shortcuts (the hit plays the default defend anim); rsmod-BACKLOG "Agility follow-ups".
     */
    private suspend fun ProtectedAccess.fail(failure: AgilityData.Failure) {
        arriveDelay()
        failure.landing?.let { agilityLand(resolve(it)) }
        queueHit(1, HitType.Typeless, random.of(failure.minDamage, failure.maxDamage))
    }

    /** Every obj (and one obj of each category) of agility.tsv column 13 worn or carried. */
    private fun ProtectedAccess.hasItems(items: AgilityData.Items?): Boolean {
        if (items == null) return true
        val wornObjs = worn.filterNotNull()
        val categories = items.wornCategories.map { AgilityItemCategories.byName.getValue(it) }
        val wornTypes = items.worn.map { AgilityItemObjs.byName.getValue(it) }
        val carriedTypes = items.carried.map { AgilityItemObjs.byName.getValue(it) }
        return wornTypes.all { type -> wornObjs.any { it.isType(type) } } &&
            categories.all { cat -> wornObjs.any { objTypes[it].isCategoryType(cat) } } &&
            carriedTypes.all { type -> inv.any { it.isType(type) } }
    }

    /** agility.tsv column 14: the other skills' levels (AgilityData.OTHER_SKILLS). */
    private fun ProtectedAccess.hasSkills(skills: Map<String, Int>): Boolean =
        skills.all { (stat, level) ->
            val current = if (stat == "strength") player.strengthLvl else player.rangedLvl
            current >= level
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

    private suspend fun ProtectedAccess.move(
        anim: String,
        ticks: Int,
        end: CoordGrid,
        climb: Boolean,
        start: CoordGrid? = null,
    ) {
        val seq = AgilitySeqs.byName.getValue(anim)
        if (climb) {
            AgilityTrace.report(player, AgilityTrace.Event.Anim(anim))
            try {
                anim(seq)
                delay(ticks)
            } finally {
                agilityLand(end)
            }
            return
        }
        agilityCross(collision, seq, anim, ticks, end, start)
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

    // A side on another floor (the Slayer Tower chains) is never the near side.
    private fun distance(a: CoordGrid, b: CoordGrid): Int =
        abs(a.x - b.x) + abs(a.z - b.z) + if (a.level != b.level) OTHER_FLOOR else 0

    private companion object {
        /** Levels over the course's requirement from which marks spawn at a fifth of the rate. */
        const val MARK_NERF_LEVELS = 20
        const val MARK_NERF_DIVISOR = 5

        /** Marks of grace stay on the course for about ten minutes. */
        const val MARK_DURATION = 1000
        const val APE_ATOLL = "apeatoll"
        /**
         * A shortcut row is used only when the player is this close to one of its sides (a loc copy
         * in another map square has no row and must not move the player across the map).
         */
        const val MAX_REACH = 12
        const val OTHER_FLOOR = 1000
        /** North of the Stronghold rocks' rockfalloff: the bottom rock (2489,3520) side. */
        const val GNOME_ROCKS_BOTTOM_Z = 3518

        const val STEPPING_STONE_ANIM = "human_steppingstonejump"

        /**
         * Course locs used from across a gap or over a wall edge, with the ap reach in tiles:
         * - Al Kharid tropical tree (3318,3166,1): behind the roof's south-edge wall
         *   (desertroofwall_noblockrange), used from the roof tile 3318,3165 (Ryan: "out of reach").
         * - Varrock wall (3191,3415,1): across the ruin's blocked floor from the ledge 3194-3197,3416.
         * - Pollnivneach market stall, banner, gap, tree, treetop and drying line: across the roof gaps
         *   (AgilityLocReachSweepTest / AgilityCourseRunnerTest, CI 46289454482).
         */
        val AP_REACH =
            mapOf(
                // Salve railing: used back from the path at 3427,3477, across the bank (CI 48003631521).
                "morytania_railing_sc_fence_1" to 4,
                "rooftops_kharid_bamboo_tree_top" to 2,
                "rooftops_varrock_wallswing" to 3,
                "rooftops_pollnivneach_marketstall" to 3,
                "rooftops_pollnivneach_hangingbanner" to 2,
                "rooftops_pollnivneach_gap" to 3,
                "rooftops_pollnivneach_tree" to 2,
                "rooftops_pollnivneach_treetop" to 2,
                "rooftops_pollnivneach_line" to 2,
                // Goblin Village tight gap: used from the south-east bank across the rocks
                // (shortcut sweep, CI 46294085365).
                "burthorpe_diary_shortcut" to 3,
                // Dorgesh-Kaan cable swings: both ropes hang at the gap's west edge (x 2728/2729) and
                // are swung from the east bank too (Wiki: the route is run back and forth; CI 47998981424).
                "dorgesh_caves_rope_swing" to 9,
                // Trollheim rocks into the Wilderness: ground rocks on a slope, climbed from the top tile
                // 2950,3681 beside them (shortcut sweep, CI 48048847920).
                "trollheim_wildy_climb_rocks" to 2,
                // Catherby grapple rocks (blockwalk, on the cliff top at 2869,3429): fired from the
                // Shortest Path origin 2866,3428 below, 3 tiles off.
                "xbows_rock_hilltop_basic" to 3,
            )
        /**
         * Tiles from a stepping stone the jump starts from: shortcut sides are the bank tiles, up to
         * 3 tiles off (Lumbridge Swamp stone 3151,3363: banks 3149 and 3154).
         */
        const val STONE_REACH = 3

        /**
         * Shortcut rows (by first loc) whose way back, side b to side a, needs another level. Wiki
         * "Pipe (Brimhaven Dungeon)": "34 Agility is required to get from the red dragons to black
         * demons, but the shortcut has no requirements when going the opposite direction".
         */
        val LEVEL_BACK = mapOf("karam_dungeon_pipe" to 1)

        /**
         * Shortcuts that lead to a different place, not across a gap: the animation plays, then the
         * player arrives (no slide). Wiki "Pile of rubble (Yanille Agility Dungeon)": the rocks lead to
         * another cave, 65 tiles away (rsmod-backlog#1144).
         */
        val CLIMB_LOCS = setOf("climbingcaverocks1", "climbingcaverocks2")

        /**
         * Shortcuts used from side a to side b only. Wiki "Rocks (Wilderness, Trollheim)": the final
         * step "is one-way and can not be used to leave the Wilderness".
         */
        val ONE_WAY_LOCS =
            setOf(
                "trollheim_wildy_climb_rocks",
                "archeuus_runestone_shortcut_boulder",
                // Wiki "Rocky handholds (God Wars Dungeon, Wilderness)": the final step is one-way.
                "godwars_climbing_rocks_plain_down",
                // Wiki "Rocks (Catherby)": "a one-way shortcut when using a grapple".
                "xbows_rock_hilltop_basic",
                // Grapples onto the Falador / Yanille wall tops: Shortest Path has them one way
                // only (down is the Jump rows).
                "xbows_fai_falador_castle_walls_hillskew",
                "xbows_fai_falador_castle_arches_hillskew",
                "xbows_yanille_castlewall",
            )
        /** Falador Medium's north wall grapple locs (Wiki "Rough wall (Falador)": 17049, 17050). */
        val FALADOR_GRAPPLE_WALLS =
            setOf(
                "xbows_fai_falador_castle_walls_hillskew",
                "xbows_fai_falador_castle_arches_hillskew",
            )
        /** Wiki "Rocks (Tirannwn)": the advanced shortcut's Agility level. */
        const val ELVEN_ADVANCED_LEVEL = 85

        /**
         * Copies of a shortcut loc type that are not the shortcut: they answer [OtherCopy.message]
         * and never move the player (the nearest-row rule alone would carry them across).
         * - Wiki "Big window": "Only the eastern window can be climbed through; attempting to climb
         *   through the western window results in a message informing the player that the broken
         *   wall beyond the other window would be easier to climb." Western window pin 3290,3158
         *   (the eastern one, the shortcut, is 3295,3158). The x/z tolerance of 2 around the pin is
         *   authored (not Wiki): the cache map placement isn't decoded locally (empty xteas).
         */
        private val OTHER_COPIES =
            listOf(
                OtherCopy(
                    name = "kharid_bigwindow",
                    xs = 3288..3292,
                    zs = 3156..3160,
                    level = 0,
                    // Authored from Wiki paraphrase (Wiki "Big window"; no verbatim text).
                    message = "The broken wall beyond the other window would be easier to climb.",
                ),
            )
    }

    /** A copy of loc [name] in [xs] x [zs] on [level] that is not the shortcut. */
    private class OtherCopy(
        val name: String,
        val xs: IntRange,
        val zs: IntRange,
        val level: Int,
        val message: String,
    ) {
        fun matches(loc: String, coords: CoordGrid): Boolean =
            loc == name && coords.level == level && coords.x in xs && coords.z in zs
    }
}
