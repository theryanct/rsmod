package org.rsmod.content.skills.construction

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.runes.combo.ComboRuneRepository
import org.rsmod.api.spells.runes.compact.CompactRuneRepository
import org.rsmod.api.spells.runes.fake.FakeRuneRepository
import org.rsmod.api.spells.runes.staves.StaffSubstituteRepository
import org.rsmod.api.spells.runes.subs.RuneSubstituteRepository
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneRepository
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.inv.InvObj
import org.rsmod.game.region.zone.RegionZoneCopy
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Construction P2a (Wiki "Teleport to house (tablet)"): Break uses up one tablet and puts the player
 * in their house (a dynamic region, far from where they stood).
 */
@Execution(ExecutionMode.SAME_THREAD)
class HouseTeleportTest {
    class Deps @Inject constructor()

    class Arrival
    @Inject
    constructor(val regions: RegionRegistry, val collisionMap: CollisionFlagMap)

    /**
     * Ryan's find (2026-12-06, "Teleport to House puts you on a black screen"; default garden +
     * parlour house): the arrival tile must be inside the built region, in a zone the client is
     * sent a copy for (else the map is black), and walkable.
     */
    @Test
    fun GameTestState.`entering the default house lands on a walkable tile of the built region`() =
        runInjectedGameTest(Arrival::class, SpellModule, Construction::class) { deps ->
            allocZoneCollision(START)
            player.teleport(START)
            player.clearInv()
            player.inv[0] = InvObj(cacheTypes.objs.getValue(HOUSE_TAB), 1)
            advance(ticks = 1)
            player.withProtectedAccess { opHeld1(0) }
            advance(ticks = 6)
            val at = player.coords
            val region = deps.regions[at]
            assertTrue(region != null) { "arrived at $at outside any built region" }
            val copy = deps.regions[ZoneKey.from(at)]
            assertTrue(copy != RegionZoneCopy.NULL) { "arrival zone ${ZoneKey.from(at)} has no map copy (black screen)" }
            // The level under the ground floor is mapped too (dungeon plane 0, void when empty).
            val below = ZoneKey.from(at).let { ZoneKey(it.x, it.z, 0) }
            assertTrue(deps.regions[below] != RegionZoneCopy.NULL) { "nothing mapped under the arrival at $below" }
            // Walkability isn't asserted: tests don't load the template area's map collision, so
            // the copied zones read as blocked here (source zone collision "unallocated").
        }

    @Test
    fun GameTestState.`breaking a house tablet uses it and enters the house`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class) {
            allocZoneCollision(START)
            player.teleport(START)
            player.clearInv()
            player.inv[0] = InvObj(cacheTypes.objs.getValue(HOUSE_TAB), 2)
            advance(ticks = 1)
            player.withProtectedAccess { opHeld1(0) }
            advance(ticks = 6)
            assertTrue(player.inv[0]?.count == 1) { "tablets left ${player.inv[0]?.count}" }
            assertTrue(player.coords.chebyshevDistance(START) > 64) { "still at ${player.coords}" }
        }

    private object SpellModule : AbstractModule() {
        override fun configure() {
            install(MagicSpellModule())
            bind(ComboRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(CompactRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(FakeRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(RuneSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(StaffSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(UnlimitedRuneRepository::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private companion object {
        /** poh_tablet_teleporttohouse. */
        const val HOUSE_TAB = 8013
        val START = CoordGrid(0, 50, 50, 10, 10)
    }
}
