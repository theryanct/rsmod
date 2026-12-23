package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid

/**
 * `[arena] stand_ins` from every spec, with an arena area or not (BossArenaScript): the demonic gorillas' spec has no
 * arena, only the Monkey Madness II stand-in on the way in (the fence's Pass-through form on both of its tiles). The
 * trips themselves are generic-locs' CrashSiteCavernTest (the hand rows on the real map).
 */
@Execution(ExecutionMode.SAME_THREAD)
class CrashSiteFenceTest {
    /** The rows the arena script places: the gorilla's two and Vardorvis's four, each tile and loc once. */
    @Test
    fun `every spec's stand-ins are placed, arena or not, each once`() {
        val rows = BossArenas.standInsOf(BossSpecLoader.loadAll())
        val gorilla = BossSpecLoader.load("demonic_gorilla")
        check(gorilla.arena.southWest == null) { "the gorilla spec has an arena area: ${gorilla.arena}" }
        check(rows.filter { it.key == "demonic_gorilla" }.map { it.at } == FENCES) { "gorilla stand-ins: $rows" }
        check(rows.count { it.key == "vardorvis" } == 4) { "vardorvis stand-ins: $rows" }
        val twice = rows.groupBy { Triple(it.at, it.from, it.into) }.filterValues { it.size > 1 }
        check(twice.isEmpty()) { "placed twice: $twice" }
        // A spec listing a swap another spec already lists places nothing more.
        val doubled = BossArenas.standInsOf(listOf(gorilla, gorilla))
        check(doubled.size == 2) { "a doubled spec's stand-ins: $doubled" }
    }

    /** On both tiles a login swaps the map's fence for its Pass-through form, and Vardorvis's rocks stand once. */
    @Test
    fun GameTestState.`the fence's Pass-through form is placed on both tiles on login and stays`() =
        runGameTest(BossArenaScript::class) {
            val fence = findLocTypes { it.internalName == "mm2_stronghold_fence_multi" }.first()
            val opening = findLocTypes { it.internalName == "mm2_stronghold_fence_broken" }.first()
            val rocks = findLocTypes { it.internalName == "dt2_stranglewood_boss_entry" }.first()
            val rocksOp = findLocTypes { it.internalName == "dt2_stranglewood_boss_entry_op" }.first()
            check("Pass-through" in opening.op.toList()) { "${opening.internalName} ops ${opening.op.toList()}" }
            for (at in FENCES) {
                allocZoneCollision(at)
                placeMapLoc(at, fence, LocShape.WallStraight, LocAngle.South)
            }
            allocZoneCollision(VARDORVIS_ROCKS)
            placeMapLoc(VARDORVIS_ROCKS, rocks, LocShape.CentrepieceStraight, LocAngle.West)
            player.placeAt(FENCES.first().translate(0, -1))
            repeat(2) { n ->
                relog()
                advance(ticks = 2)
                for (at in FENCES) {
                    val ids = findLocs(at).map { it.id }.toList()
                    check(ids.count { it == opening.id } == 1 && fence.id !in ids) { "login ${n + 1}: fence at $at: $ids" }
                }
                val ids = findLocs(VARDORVIS_ROCKS).map { it.id }.toList()
                check(ids.count { it == rocksOp.id } == 1 && rocks.id !in ids) { "login ${n + 1}: Vardorvis's rocks: $ids" }
            }
        }

    private companion object {
        /** specs/demonic_gorilla.toml stand_ins: the fence's two placements on the cache map (wall, south side). */
        val FENCES = listOf(CoordGrid(2435, 3520, 0), CoordGrid(1987, 5568, 0))
        /** specs/vardorvis.toml stand_ins: his rocks (dt2_stranglewood_boss_entry into its Climb-over form). */
        val VARDORVIS_ROCKS = CoordGrid(1118, 3428, 0)
    }
}
