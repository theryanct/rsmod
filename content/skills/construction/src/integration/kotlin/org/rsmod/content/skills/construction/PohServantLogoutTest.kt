package org.rsmod.content.skills.construction

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.invs
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.runes.combo.ComboRuneRepository
import org.rsmod.api.spells.runes.compact.CompactRuneRepository
import org.rsmod.api.spells.runes.fake.FakeRuneRepository
import org.rsmod.api.spells.runes.staves.StaffSubstituteRepository
import org.rsmod.api.spells.runes.subs.RuneSubstituteRepository
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneRepository
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.inv.InvTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.varp.VarpType
import org.rsmod.map.CoordGrid

/**
 * theryanct/rsmod-backlog#19, "Logout from inside the POH is very delayed": the servant's trip
 * was a Normal queue, and PlayerLogoutProcess holds a logout while any queue but LongDiscard is
 * pending, so a logout waited for the whole trip (Rick: 100 ticks). The trip is now discardable
 * and a logout mid-trip banks the goods (Wiki "Servant": held items are banked when the player
 * leaves the house) and brings the servant home.
 *
 * The trip is started through [PohServantTrips.send] (what the house dialogue does after taking
 * the goods): the dialogue needs a built house with two bedrooms, which tests can't lay out.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PohServantLogoutTest {
    class Deps @Inject constructor(val invTypes: InvTypeList)

    @Test
    fun GameTestState.`a servant trip does not hold back a logout`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class, PohServants::class) {
            val plank = enterHouseAndSend(houseTab(), servantVarp())
            player.manualLogout = true
            // Rick's trip is 100 ticks: a logout held by it would still be pending after 10.
            advanceUntil({ player.loggingOut }, timeoutTicks = 10) {
                val queued = player.queueList.isNotEmpty
                "logout held back mid-trip (${plank.internalName}): queued=$queued"
            }
        }

    @Test
    fun GameTestState.`goods the servant carries are not lost across a logout and login`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class, PohServants::class) { deps ->
            val varp = servantVarp()
            val plank = enterHouseAndSend(houseTab(), varp)
            assertEquals(0, bank(deps, player).count(plank)) { "planks in the bank before the logout" }
            val loaded = relog()
            assertEquals(COUNT, bank(deps, loaded).count(plank)) {
                "planks lost over logout/login: inv=${loaded.inv.count(plank)}"
            }
            assertEquals(0, loaded.vars[varp] and AWAY_BIT) {
                "the servant is still away after logout/login (state ${loaded.vars[varp]})"
            }
        }

    @Test
    fun GameTestState.`the trip still comes back while the player stays logged in`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class, PohServants::class) {
            val varp = servantVarp()
            val plank = enterHouseAndSend(houseTab(), varp)
            advance(ticks = RICK_TRIP_TICKS / 2)
            assertEquals(0, player.inv.count(plank)) { "the goods came back before the trip ended" }
            advanceUntil({ player.inv.count(plank) == COUNT }, timeoutTicks = RICK_TRIP_TICKS) {
                "no planks after the trip: inv=${player.inv.count(plank)} state=${player.vars[varp]}"
            }
            assertEquals(0, player.vars[varp] and AWAY_BIT) { "the servant is still away" }
        }

    /** Breaks a house tablet (as [HouseTeleportTest]), hires Rick and sends him with the planks. */
    private fun GameTestScope.enterHouseAndSend(tab: UnpackedObjType, varp: VarpType): UnpackedObjType {
        allocZoneCollision(START)
        allocZoneCollision(RIMMINGTON_OUTSIDE)
        player.teleport(START)
        player.clearInv()
        player.inv[0] = InvObj(tab, 1)
        advance(ticks = 1)
        player.withProtectedAccess { opHeld1(0) }
        advance(ticks = 6)
        assertTrue(player.coords.chebyshevDistance(START) > 64) { "not in the house: ${player.coords}" }
        player.clearInv()
        player.setVarp(varp, RICK)
        val plank = firstObjType { it.internalName == "woodplank" }
        assertTrue(PohServantTrips.send(player, plank, COUNT)) { "Rick didn't set off" }
        advance(ticks = 1)
        return plank
    }

    private fun GameTestState.servantVarp(): VarpType =
        cacheTypes.varps.values.first { it.internalName == "poh_servant" }

    private fun GameTestState.houseTab(): UnpackedObjType = cacheTypes.objs.getValue(HOUSE_TAB)

    private fun bank(deps: Deps, player: Player): Inventory =
        player.invMap.getOrPut(deps.invTypes[invs.bank])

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
        /** poh_servant: Rick hired (bits 0-2 = servant index + 1). */
        const val RICK = 1
        /** poh_servant bit 7: the servant is out on a trip. */
        const val AWAY_BIT = 1 shl 7
        /** Rick's trip (Wiki "Servant"; PohServants). */
        const val RICK_TRIP_TICKS = 100
        const val COUNT = 6
        val START = CoordGrid(0, 50, 50, 10, 10)
        /** PohHouse's Rimmington "outside" tile (the default house location). */
        val RIMMINGTON_OUTSIDE = CoordGrid(2954, 3224, 0)
    }
}
