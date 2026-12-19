package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.coldwar.ColdWar
import org.rsmod.content.quests.coldwar.ColdWar.Companion.COLD_WAR
import org.rsmod.content.quests.coldwar.PenguinAgility
import org.rsmod.content.quests.crabquest.CrabQuest
import org.rsmod.content.quests.crabquest.CrabQuest.Companion.CRAB_QUEST
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Places where a live quest may stop, played as a client plays them: the real map's ground and objects are loaded first,
 * then each click goes through the server's own click handler from where the player stands. Nobody is teleported to the
 * target. Each test has a control: a click of the same kind that must work, so a red result isn't the test's own fault.
 */
@Execution(ExecutionMode.SAME_THREAD)
class QuestTrapProofTest {
    /** rsmod-backlog#1295. Control: the course's gate, which is on the player's level. */
    @Test
    fun GameTestState.`the penguin course can be started and its water can be left`() {
        val real = checkNotNull(realCollision()) { "no real map loaded" }
        val locs = checkNotNull(realMapLocs()) { "no real objects loaded" }
        lateinit var scope: GameTestScope
        val stuck = ArrayList<String>()
        runPlaythrough(
            playthrough(COLD_WAR, PenguinAgility::class) {
                setLevel("agility", 99)
                setVarbit("peng_transmog", 1)
                forceState(ColdWar.real(ColdWar.DEBRIEFED))
                clickFrom("peng_agility_fencing_door", CoordGrid(2651, 4039, 1), CoordGrid(2652, 4039, 1), locs, { scope }) {
                    check(it == null) { "CONTROL: $it" }
                }
                clickFrom("peng_agility_steps01", CoordGrid(2636, 4054, 1), CoordGrid(2635, 4054, 1), locs, { scope }) {
                    if (it != null) stuck += it
                }
                clickFrom("peng_agility_crushcourse_stepstone01", CoordGrid(2629, 4056, 1), CoordGrid(2630, 4057, 1), locs, { scope }) {
                    if (it != null) stuck += it
                }
                server("the course can be run") { check(stuck.isEmpty()) { stuck.joinToString("\n") } }
            }
        ) {
            scope = this
            loadRealGround(this, real, locs, x = 2624..2671, z = 4032..4087, levels = 0..1)
        }
    }

    /** Teleports to [from] (the set-up), clicks the real [loc] nearest [at] on any level, and reports if nothing moved the player. */
    private fun PlaythroughBuilder.clickFrom(
        loc: String,
        from: CoordGrid,
        at: CoordGrid,
        locs: LocRegistry,
        scope: () -> GameTestScope,
        result: (String?) -> Unit,
    ) {
        lateinit var target: BoundLocInfo
        standAt(from, teleport = true)
        server("click $loc") { player ->
            val id = PlaythroughNames.loc(loc)
            val found =
                (0..1)
                    .flatMap { level -> locs.findAll(ZoneKey.from(CoordGrid(at.x, at.z, level))).toList() }
                    .filter { it.id == id }
                    .minByOrNull { maxOf(kotlin.math.abs(it.coords.x - at.x), kotlin.math.abs(it.coords.z - at.z)) }
            checkNotNull(found) { "SETUP: no real $loc near $at" }
            check(player.coords == from) { "SETUP: at ${player.coords}, not at $from" }
            val type = scope().locTypes[found]
            check(type.op[0] != null) { "SETUP: $loc has no first click option: ${type.op.toList()}" }
            target = BoundLocInfo(found, type)
            with(scope()) { player.opLoc1(target) }
        }
        idle(10)
        server("clicked $loc") { player ->
            result(if (player.coords != from) null else "$loc ${target.coords}: clicked from $from, and nothing happened")
        }
    }

    /** rsmod-backlog#1296. Control: the shells that do lie on the beach. */
    @Test
    fun GameTestState.`all seven good shells can be picked up on foot from the beach`() {
        val real = checkNotNull(realCollision()) { "no real map loaded" }
        val locs = checkNotNull(realMapLocs()) { "no real objects loaded" }
        lateinit var scope: GameTestScope
        val taken = ArrayList<String>()
        val missed = ArrayList<String>()
        runPlaythrough(
            playthrough(CRAB_QUEST, CrabQuest::class) {
                setLevel("sailing", 40)
                setLevel("fishing", 30)
                setVarbit("sailing_intro", 50)
                locOp("crab_bottle_multi", "Drink", near = BOTTLE, options = listOf("Yes."), expectDialogue = true)
                expectState(5)
                talk("crab_maincrab", at = MAIN_CRAB)
                expectState(25)
                for (name in (1..7).map { "crab_shell_$it" } + "big_net") {
                    val id = PlaythroughNames.obj(name)
                    var where = "not on the ground"
                    server("click take on $name") { player ->
                        val obj =
                            BEACH_X.firstNotNullOfOrNull { x ->
                                BEACH_Z.firstNotNullOfOrNull { z -> scope.objRepo.findAll(CoordGrid(x, z, 0)).firstOrNull { it.type == id } }
                            }
                        if (obj != null) {
                            where = "${obj.coords}, clicked from ${player.coords}"
                            with(scope) { player.opObj3(obj) }
                        }
                    }
                    idle(60)
                    server("took $name") { player ->
                        if (player.inv.any { it?.id == id }) taken += name else missed += "$name: $where, ended at ${player.coords}"
                    }
                }
                server("all taken") {
                    check(taken.isNotEmpty()) { "CONTROL: nothing could be picked up at all\n${missed.joinToString("\n")}" }
                    check(missed.isEmpty()) { "taken: $taken\nout of reach:\n${missed.joinToString("\n")}" }
                }
            }
        ) {
            scope = this
            loadRealGround(this, real, locs, x = BEACH_X, z = BEACH_Z, levels = 0..0)
        }
    }

    /** Puts the real map's objects and ground into the test world, as the live server has them from boot. */
    private fun loadRealGround(scope: GameTestScope, real: CollisionFlagMap, locs: LocRegistry, x: IntRange, z: IntRange, levels: IntRange) {
        val flags = GameTestScope::class.java.getDeclaredField("collision").apply { isAccessible = true }.get(scope) as CollisionFlagMap
        for (level in levels) {
            for (zx in x step 8) for (zz in z step 8) {
                for (loc in locs.findAll(ZoneKey.from(CoordGrid(zx, zz, level))).toList()) {
                    scope.placeMapLoc(loc.coords, scope.locTypes[loc], loc.shape, loc.angle)
                }
            }
        }
        // Last, so the ground is exactly the real one whatever placing the objects did to it.
        for (level in levels) for (tx in x) for (tz in z) {
            if (!real.isZoneAllocated(tx, tz, level)) continue
            flags.allocateIfAbsent(tx, tz, level)
            flags[tx, tz, level] = real[tx, tz, level]
        }
    }

    private companion object {
        val BOTTLE = CoordGrid(3055, 2638, 0)
        val MAIN_CRAB = CoordGrid(3056, 2638, 0)
        val BEACH_X = 3024..3071
        val BEACH_Z = 2616..2671
    }
}
