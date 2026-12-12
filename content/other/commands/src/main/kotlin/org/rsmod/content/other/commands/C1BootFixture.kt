package org.rsmod.content.other.commands

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocEntity
import org.rsmod.game.loc.LocInfo
import org.rsmod.routefinder.loc.LocLayerConstants
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

internal typealias c1_fixture_locs = C1FixtureLocs

/**
 * Loc types for [C1BootFixture]: never placed by this server's content, one op each, and no
 * script binds them (if one ever does, the boot fixture says so: pick another type).
 */
internal object C1FixtureLocs : LocReferences() {
    /** Must-fail: its op1 "Level" has no handler, so the boot dump must list it. */
    val unbound = find("barrel_kelda_stout")

    /** Must-pass: its op1 "Buy" is bound below, so the boot dump must not list it. */
    val bound = find("rotten_tomato_crate")
}

/**
 * C1 op coverage boot fixture (v8), only with `-Drsmod.c1fixture=true` (tools/ci/boot-test.sh sets
 * it with UNBOUNDOPS=1). On the first cycle it spawns [C1FixtureLocs.unbound] and
 * [C1FixtureLocs.bound] in the Lumbridge castle map square (12850, built area A), and binds the
 * bound one's op1. boot-test.sh then checks the ::unboundops dump lists the first and not the
 * second; tools/quest-check/op_coverage.py drops the fixture row before gating.
 */
class C1BootFixture @Inject constructor(private val locRepo: LocRepository) : PluginScript() {
    private val logger = InlineLogger()
    private var spawned = false

    override fun ScriptContext.startup() {
        if (System.getProperty(PROPERTY) != "true") return
        onOpLoc1(c1_fixture_locs.bound) {}
        onEvent<GameLifecycle.LateCycle> { spawn() }
    }

    private fun spawn() {
        if (spawned) return
        spawned = true
        val unbound = place(UNBOUND_AT, c1_fixture_locs.unbound.id)
        val bound = place(BOUND_AT, c1_fixture_locs.bound.id)
        // boot-test.sh requires "unbound=true bound=true": a rejected spawn must not let the
        // "not listed" half of the fixture pass by default.
        logger.info { "c1fixture: spawned unbound=$unbound bound=$bound at $UNBOUND_AT, $BOUND_AT" }
    }

    private fun place(coords: CoordGrid, type: Int): Boolean {
        val shape = LocShape.CentrepieceStraight
        val entity = LocEntity(type, shape.id, LocAngle.West.id)
        return locRepo.add(LocInfo(LocLayerConstants.of(shape.id), coords, entity), Int.MAX_VALUE)
    }

    private companion object {
        const val PROPERTY = "rsmod.c1fixture"
        /** Free tiles (no map loc) in map square 50,50: Lumbridge castle grounds. */
        val UNBOUND_AT = CoordGrid(3220, 3236, 0)
        val BOUND_AT = CoordGrid(3222, 3236, 0)
    }
}
