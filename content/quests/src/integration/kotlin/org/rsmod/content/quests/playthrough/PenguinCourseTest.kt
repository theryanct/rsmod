package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.coldwar.ColdWar
import org.rsmod.content.quests.coldwar.ColdWar.Companion.COLD_WAR
import org.rsmod.content.quests.coldwar.PenguinAgility
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Penguin Agility Course on the real map (rsmod-backlog#1295: its water was put on the wrong level, so nobody could
 * start a lap). After the door out of the base every move is a click on the real ground or a real object, from where the
 * player stands, and the lap's flag isn't set by hand. Only a login (onto the saved tile)
 * and a talk (beside the npc) put the player on a tile.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PenguinCourseTest {
    @Test
    fun GameTestState.`a lap with a fall and a climb back out leads to cold war's next step`() =
        course { real ->
            out()
            real.walk(EDGE, ends = WATER_START)
            // Back up by the steps, and down again.
            real.click("peng_agility_steps01", STEPS, ends = SHORE)
            idle(5)
            server("not led straight down again") { check(it.coords == SHORE) { "at ${it.coords}" } }
            real.walk(EDGE, ends = WATER_START)
            // The first roll fails (second jump), for 1 damage; the others pass.
            var before = 0
            server("hitpoints before the fall") { before = it.hitpoints }
            fillRandom(0)
            pinRandom(99, 1)
            real.click("peng_agility_crushcourse_stepstone01", FIRST_STONE, ends = WATER_FALL)
            expectMessage("You slip and fall into the icy water!")
            idle(2)
            server("hurt by the fall") { check(it.hitpoints < before) { "hitpoints $before -> ${it.hitpoints}" } }
            real.lapFromWater()
            clearPins()
            expectVarbit("peng_pong_chat", 1)
            real.instructor()
            expectState(ColdWar.real(ColdWar.COURSE_DONE))
            // The next step: report to Larry on the iceberg, out of the suit.
            talk("peng_larry_ice", at = LARRY_ICE)
            expectVarbit("peng_transmog", 0)
            talk("peng_larry_ice")
            expectState(ColdWar.real(ColdWar.FIND_ROOM))
        }

    @Test
    fun GameTestState.`without the suit nobody goes down, and the instructor waits for a lap`() =
        course { real ->
            out()
            setVarbit("peng_transmog", 0)
            real.walk(EDGE, ends = EDGE)
            expectMessage("You need to be in your penguin suit to use the course.")
            setVarbit("peng_transmog", 1)
            real.walk(SHORE, ends = SHORE)
            real.walk(GATE_WEST, ends = GATE_WEST)
            real.instructor()
            expectState(ColdWar.real(ColdWar.DEBRIEFED))
        }

    @Test
    fun GameTestState.`below 30 agility nobody goes down, but anyone in the water can climb out`() =
        course { real ->
            out()
            real.walk(EDGE, ends = WATER_START)
            setLevel("agility", 29)
            real.click("peng_agility_crushcourse_stepstone01", FIRST_STONE, ends = null)
            expectMessage("You need an Agility level of 30 to attempt this.")
            real.click("peng_agility_steps01", STEPS, ends = SHORE)
            real.walk(EDGE, ends = EDGE)
            expectMessage("You need an Agility level of 30 to attempt this.")
        }

    /** Saves in the middle: the way on works after a login in the water, by the steps, at the ice's end and on the slide. */
    @Test
    fun GameTestState.`a player who logs in on the course can go on`() =
        course { real ->
            val old = "a save from when the water was on the wrong level"
            val slide = "a save a hard stop made halfway down the slide"
            val level1 = { c: CoordGrid -> c.copy(level = 1) }
            expectLoginRelocation(2634..2634, 4054..4054, WATER_START, old, level = 1)
            expectLoginRelocation(2629..2629, 4056..4056, WATER_FALL, old, level = 1)
            for (at in ICE_END + SLIDE) expectLoginRelocation(at.x..at.x, at.z..at.z, PEN, slide, level = 1)
            // On the shore: the steps are still watched.
            login(SHORE, SHORE)
            real.walk(EDGE, ends = WATER_START)
            login(WATER_START, WATER_START)
            real.click("peng_agility_steps01", STEPS, ends = SHORE)
            login(level1(WATER_START), WATER_START)
            real.click("peng_agility_steps01", STEPS, ends = SHORE)
            login(level1(WATER_FALL), WATER_FALL)
            fillRandom(0)
            real.click("peng_agility_crushcourse_stepstone01", FIRST_STONE, ends = FAR_SHORE)
            for (at in ICE_END + SLIDE) login(at, PEN)
            real.click("peng_agility_fencing_door", GATE, ends = GATE_WEST)
            real.walk(EDGE, ends = WATER_START)
            clearPins()
        }

    /** The lap isn't saved: after a restart a player in the water has no lap, and the one they finish must still count. */
    @Test
    fun GameTestState.`a lap from a login in the water counts, half a lap is told so`() =
        course { real ->
            val old = "a save from when the water was on the wrong level"
            expectLoginRelocation(2634..2634, 4054..4054, WATER_START, old, level = 1)
            login(WATER_START.copy(level = 1), WATER_START)
            fillRandom(0)
            real.click("peng_agility_crushcourse_stepstone01", FIRST_STONE, ends = FAR_SHORE)
            // Past the ice to the finish pen without the rest: a save from the slide.
            expectLoginRelocation(2663..2663, 4065..4065, PEN, "a save a hard stop made halfway down the slide", level = 1)
            login(SLIDE[0], PEN)
            real.click("peng_agility_fencing_door", GATE, ends = GATE_WEST)
            expectMessage("That wasn't a full lap.")
            expectVarbit("peng_pong_chat", 0)
            login(WATER_START.copy(level = 1), WATER_START)
            real.lapFromWater()
            clearPins()
            expectVarbit("peng_pong_chat", 1)
        }

    /** The sixth row's east tile is two across from the seventh row's only one, and nothing else leads off it. */
    @Test
    fun GameTestState.`every tile of the ice's sixth row leads on, and the instructor sends a full lap to the gate`() =
        course { real ->
            out()
            real.walk(EDGE, ends = WATER_START)
            fillRandom(0)
            real.lapFromWater(sixthRow = ICE_EAST.x) {
                talk("peng_agility_instructor", at = INSTRUCTOR)
                expectHeard("through the gate")
                expectState(ColdWar.real(ColdWar.DEBRIEFED))
            }
            expectVarbit("peng_pong_chat", 1)
            // A save from there goes on too.
            login(ICE_EAST, ICE_EAST)
            real.click("peng_agility_slippery_glitters07", CoordGrid(2664, 4071, 1), ends = CoordGrid(2664, 4071, 1))
            clearPins()
        }

    private fun PlaythroughBuilder.login(saved: CoordGrid, ends: CoordGrid) {
        standAt(saved, teleport = true)
        relog()
        idle(2)
        server("logged in from $saved") { check(it.coords == ends) { "at ${it.coords}, not at $ends" } }
    }

    private fun GameTestState.course(steps: PlaythroughBuilder.(PenguinLap) -> Unit) {
        val real = PenguinLap(checkNotNull(realCollision()) { "no real map" }, checkNotNull(realMapLocs()) { "no real objects" })
        runPlaythrough(
            playthrough(COLD_WAR, ColdWar::class, PenguinAgility::class, PlayerHitScript::class) {
                setLevel("agility", 30)
                setLevel("hitpoints", 50)
                setVarbit("peng_transmog", 1)
                forceState(ColdWar.real(ColdWar.DEBRIEFED))
                // What every real player at this stage has: each stage change sets them (ColdWar.syncVars).
                setVarbit("peng_multi_hide", 3)
                setVarbit("peng_multi_kgp", 1)
                real.b = this
                steps(real)
            }
        ) {
            real.load(this)
        }
    }

    internal companion object {
        val EDGE = CoordGrid(2636, 4054, 1)
        val SHORE = CoordGrid(2637, 4054, 1)
        val STEPS = CoordGrid(2635, 4054, 0)
        val WATER_START = CoordGrid(2634, 4054, 0)
        val WATER_FALL = CoordGrid(2629, 4056, 0)
        val FIRST_STONE = CoordGrid(2630, 4057, 0)
        val FAR_SHORE = CoordGrid(2635, 4067, 1)
        val SLIDE = listOf(CoordGrid(2663, 4065, 1), CoordGrid(2662, 4058, 1), CoordGrid(2657, 4044, 1))
        val ICE_END = listOf(CoordGrid(2664, 4069, 1), CoordGrid(2665, 4069, 1))
        val ICE_EAST = CoordGrid(2666, 4072, 1)
        val PEN = CoordGrid(2653, 4039, 1)
        val GATE = CoordGrid(2652, 4039, 1)
        val GATE_WEST = CoordGrid(2651, 4039, 1)
        val INSTRUCTOR = CoordGrid(2654, 4040, 1)
        val LARRY_ICE = CoordGrid(2661, 3990, 1)

        /** Out of the base by its north door, onto the course. */
        fun PlaythroughBuilder.out() {
            locOp("peng_base_double_door_mid_agility", "Open", near = CoordGrid(2633, 10404, 0))
            idle(15)
            server("outside the cliff door") { check(it.coords == CoordGrid(2643, 4033, 1)) { "at ${it.coords}" } }
        }
    }
}

/** Plays the course on the real map: [load] puts its ground and objects into the test world, then each step is a click. */
internal class PenguinLap(private val ground: CollisionFlagMap, private val mapLocs: LocRegistry) {
    lateinit var scope: GameTestScope

    /** The playthrough the steps are added to. */
    lateinit var b: PlaythroughBuilder

    fun load(into: GameTestScope) {
        scope = into
        val flags = GameTestScope::class.java.getDeclaredField("collision").apply { isAccessible = true }.get(into) as CollisionFlagMap
        for (level in 0..1) for (x in X step 8) for (z in Z step 8) {
            for (loc in mapLocs.findAll(ZoneKey.from(CoordGrid(x, z, level))).toList()) {
                into.placeMapLoc(loc.coords, into.locTypes[loc], loc.shape, loc.angle)
            }
        }
        // Last, so the ground is exactly the real one whatever placing the objects did to it.
        for (level in 0..1) for (x in X) for (z in Z) {
            if (!ground.isZoneAllocated(x, z, level)) continue
            flags.allocateIfAbsent(x, z, level)
            flags[x, z, level] = ground[x, z, level]
        }
    }

    fun walk(to: CoordGrid, ends: CoordGrid) = act("walk to $to", ends) { it.moveGameClick(to) }

    /** Clicks the first option of the real [loc] at exactly [at], from where the player stands. [ends] null: they must not move off. */
    fun click(loc: String, at: CoordGrid, ends: CoordGrid?) =
        act("click $loc at $at", ends) { player ->
            val id = PlaythroughNames.loc(loc)
            val found = mapLocs.findAll(ZoneKey.from(at)).toList().firstOrNull { it.id == id && it.coords == at }
            player.opLoc1(checkNotNull(found) { "SETUP: no real $loc at $at" }.let { BoundLocInfo(it, locTypes[it]) })
        }

    /** From the water, as after a fall or the steps: the stones, four icicle crossings, nine rows of ice, the slide and the gate. */
    fun lapFromWater(sixthRow: Int = 2665, beforeGate: () -> Unit = {}) {
        click("peng_agility_crushcourse_stepstone01", PenguinCourseTest.FIRST_STONE, ends = PenguinCourseTest.FAR_SHORE)
        for ((x, z) in listOf(2644 to 4083, 2652 to 4080, 2658 to 4082, 2662 to 4082)) {
            click("peng_iciclepillar_clickzone", CoordGrid(x, z, 1), ends = CoordGrid(x + 1, z, 1))
        }
        walk(CoordGrid(2665, 4078, 1), ends = CoordGrid(2665, 4078, 1))
        for ((row, x) in listOf(2665, 2665, 2665, 2665, 2665, sixthRow, 2664, 2664, 2664).withIndex()) {
            val at = CoordGrid(x, 4077 - row, 1)
            click("peng_agility_slippery_glitters0${row + 1}", at, ends = if (row == 8) PenguinCourseTest.PEN else at)
        }
        beforeGate()
        click("peng_agility_fencing_door", PenguinCourseTest.GATE, ends = PenguinCourseTest.GATE_WEST)
    }

    /** From outside the finish pen: in by the gate, then to the instructor in it. */
    fun instructor() {
        click("peng_agility_fencing_door", PenguinCourseTest.GATE, ends = PenguinCourseTest.GATE)
        walk(PenguinCourseTest.PEN, ends = PenguinCourseTest.PEN)
        b.talk("peng_agility_instructor", at = PenguinCourseTest.INSTRUCTOR)
    }

    /** One click, then time for the walk and whatever it starts; after that the player stands on [ends], or where they were for null. */
    private fun act(what: String, ends: CoordGrid?, click: GameTestScope.(Player) -> Unit) {
        var from = CoordGrid.ZERO
        b.server(what) { player ->
            from = player.coords
            with(scope) { click(player) }
        }
        b.idle(TICKS)
        b.server("$what: where it led") { player ->
            if (ends == null) {
                check(player.coords.level == from.level) { "$what from $from led to ${player.coords}" }
            } else {
                check(player.coords == ends) { "$what from $from: at ${player.coords}, not at $ends" }
            }
        }
    }

    private companion object {
        /** Enough for the longest walk on the course and for the stones or the slide after it. */
        const val TICKS = 50
        val X = 2624..2671
        val Z = 4032..4095
    }
}
