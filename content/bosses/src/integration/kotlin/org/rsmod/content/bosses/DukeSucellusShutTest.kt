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
import org.rsmod.map.zone.ZoneKey

/**
 * Duke Sucellus's way in ships before he does (generic-locs loc_transports_hand.tsv: the Heavy Door's Enter, the asylum
 * stairs' Climb back; the quests module's DukeSucellusRouteTest clicks them on the real map). Until his spec ships the
 * asylum stays shut: the Heavy Door dt2_ghorrock_entry is a multiloc on the dt2_ghorrock varbit, which shows its noop
 * form at 0 and its Enter form (dt2_ghorrock_entry_op, the multiloc's default) at any other value; DT2 isn't built
 * (rsmod-backlog#229), so nothing sets the varbit, and only his spec's stand_in will place the Enter form. Today only
 * an admin teleport gets a player into the asylum, and the stairs are the way back out for them. When Duke ships, his
 * spec places the Enter form: this test goes with him (he flips the first check).
 */
@Execution(ExecutionMode.SAME_THREAD)
class DukeSucellusShutTest {
    @Test
    fun `no loaded boss spec places the heavy door's enter form yet`() {
        val rows = BossArenas.standInsOf(BossSpecLoader.loadAll())
        check(!opens(rows)) { "a loaded spec places $ENTRY_OP: ${rows.filter { it.into == ENTRY_OP }}" }
        // Must-fail: his spec's stand-in row is what opens it.
        val his = BossArenas.StandInRow("duke_sucellus", HEAVY_DOOR, ENTRY, ENTRY_OP, 0)
        check(opens(rows + his)) { "the check misses his stand-in" }
    }

    /** The Heavy Door's forms: noop at dt2_ghorrock 0, Enter (the default) at any other value. */
    @Test
    fun GameTestState.`the heavy door shows enter only when dt2_ghorrock is set`() =
        runGameTest {
            val door = findLocTypes { it.internalName == ENTRY }.first()
            val entryOp = findLocTypes { it.internalName == ENTRY_OP }.first()
            val noop = findLocTypes { it.internalName == ENTRY_NOOP }.first()
            val varbit = cacheTypes.varbits.values.first { it.internalName == VARBIT }
            check("Enter" in entryOp.op.toList()) { "$ENTRY_OP ops ${entryOp.op.toList()}" }
            check("Enter" !in door.op.toList() && "Enter" !in noop.op.toList()) { "$ENTRY / $ENTRY_NOOP have an Enter op" }
            check(door.multiVarBit == varbit.id) { "$ENTRY reads varbit ${door.multiVarBit}, not $VARBIT (${varbit.id})" }
            // Value 0 shows multiLoc[0]; any value past the list shows multiLocDefault.
            val forms = door.multiLoc.map { it.toInt() and 0xFFFF }
            check(forms == listOf(noop.id)) { "$ENTRY forms by value: $forms" }
            check(door.multiLocDefault == entryOp.id) { "$ENTRY default form ${door.multiLocDefault}, not $ENTRY_OP" }
        }

    /** The booted server's real map (every live script's startup ran) holds the Heavy Door itself, not its Enter form. */
    @Test
    fun GameTestState.`the real map's heavy door is not replaced by its enter form`() =
        runAdvancedGameTest { advanced ->
            val registry = advanced.readOnly.locRegistry
            val ids = registry.findAll(ZoneKey.from(HEAVY_DOOR)).filter { it.coords == HEAVY_DOOR }.map { it.id }.toList()
            val door = checkNotNull(cacheTypes.locs.values.firstOrNull { it.internalName == ENTRY })
            val entryOp = checkNotNull(cacheTypes.locs.values.firstOrNull { it.internalName == ENTRY_OP })
            check(door.id in ids && entryOp.id !in ids) { "Heavy Door at $HEAVY_DOOR on the real map: $ids" }
        }

    /** BossArenaScript places every spec's stand-ins again on login: none of them is the Enter form. */
    @Test
    fun GameTestState.`the heavy door has no enter form after a login`() =
        runGameTest(BossArenaScript::class) {
            val door = findLocTypes { it.internalName == ENTRY }.first()
            val entryOp = findLocTypes { it.internalName == ENTRY_OP }.first()
            allocZoneCollision(HEAVY_DOOR)
            placeMapLoc(HEAVY_DOOR, door, LocShape.CentrepieceStraight, LocAngle.West)
            player.placeAt(DOOR_LAND)
            relog()
            advance(ticks = 2)
            val ids = findLocs(HEAVY_DOOR).map { it.id }.toList()
            check(entryOp.id !in ids && door.id in ids) { "Heavy Door at $HEAVY_DOOR after a login: $ids" }
        }

    private fun opens(rows: List<BossArenas.StandInRow>): Boolean = rows.any { it.into == ENTRY_OP }

    private companion object {
        const val ENTRY = "dt2_ghorrock_entry"
        const val ENTRY_OP = "dt2_ghorrock_entry_op"
        const val ENTRY_NOOP = "dt2_ghorrock_entry_noop"
        const val VARBIT = "dt2_ghorrock"
        /** The cache map's Heavy Door (loc_transports_hand.tsv). */
        val HEAVY_DOOR = CoordGrid(2926, 10354, 0)
        /** The Enter row's origin and the stairs' landing. */
        val DOOR_LAND = CoordGrid(2927, 10353, 0)
    }
}
