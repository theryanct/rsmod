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
import org.rsmod.api.repo.obj.ObjRepository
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
 * theryanct/rsmod-backlog#1204, the servant's item-loss paths:
 * 1. a trip back with a full bank and a full inventory dropped the goods (now: in the house, an
 *    instance, the servant holds them until there's room; outside one, at the player's feet, the
 *    repo's invAddOrDrop convention; authored);
 * 2. a fired servant's goods weren't banked (Wiki "Servant": "Any items that the servant is holding
 *    will be deposited in the bank if the player leaves the house or if the servant is fired.");
 * 3. fire, re-hire, send overwrote the first trip's goods.
 *
 * Trips start through [PohServantTrips.send] and firing through [PohServantTrips.fire] (the house
 * dialogue needs a built house with two bedrooms, which tests can't lay out; as
 * [PohServantLogoutTest]).
 */
@Execution(ExecutionMode.SAME_THREAD)
class PohServantItemLossTest {
    class Deps @Inject constructor(val invTypes: InvTypeList, val objRepo: ObjRepository)

    @Test
    fun GameTestState.`a trip back to a full bank and inventory in the house loses no goods`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class, PohServants::class) { deps ->
            val varp = servantVarp()
            val plank = enterHouse(houseTab(), varp)
            val bank = bank(deps, player)
            var slot = 0
            // Distinct objs, none a plank's cert / placeholder / bought form (a bank add could merge
            // into one of those).
            for (type in cacheTypes.objs.values) {
                if (slot >= bank.size) break
                if (type.id == plank.id || type.isDummyItem || type.internalName.isNullOrEmpty()) continue
                if (type.isPlaceholder || type.isCert || type.isTransformation) continue
                if (plank.id in intArrayOf(type.certlink, type.placeholderlink, type.boughtlink)) continue
                bank[slot++] = InvObj(type, 1)
            }
            assertEquals(bank.size, slot) { "couldn't fill the bank" }
            val filler = firstObjType { !it.isStackable && it.internalName == "bronze_axe" }
            for (i in 0 until player.inv.size) player.inv[i] = InvObj(filler, 1)
            val spot = player.coords
            assertTrue(PohServantTrips.send(player, plank, COUNT)) { "Rick didn't set off" }
            advanceUntil({ player.vars[varp] and AWAY_BIT == 0 }, timeoutTicks = RICK_TRIP_TICKS + 5) {
                "the servant never came back (state ${player.vars[varp]})"
            }
            // In the house (an instance, gone once the player leaves) nothing goes on the floor:
            // the servant holds the planks.
            assertEquals(0, floor(deps, spot, plank)) { "planks dropped in the house instance" }
            // Room in the inventory again: the logout hands the held planks over.
            player.clearInv()
            val loaded = relog()
            val total = loaded.inv.count(plank) + bank(deps, loaded).count(plank)
            assertEquals(COUNT, total) {
                "planks lost: inv=${loaded.inv.count(plank)} bank=${bank(deps, loaded).count(plank)}"
            }
        }

    @Test
    fun GameTestState.`firing a servant mid-trip banks the goods at once`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class, PohServants::class) { deps ->
            val varp = servantVarp()
            val plank = enterHouse(houseTab(), varp)
            assertTrue(PohServantTrips.send(player, plank, COUNT)) { "Rick didn't set off" }
            advance(ticks = 5)
            PohServantTrips.fire(player)
            val bank = bank(deps, player)
            assertEquals(COUNT, bank.count(plank)) {
                "the fired servant's planks weren't banked: inv=${player.inv.count(plank)}"
            }
            advance(ticks = RICK_TRIP_TICKS + 5)
            assertEquals(COUNT, bank.count(plank) + player.inv.count(plank)) {
                "the cancelled trip changed the planks: bank=${bank.count(plank)} inv=${player.inv.count(plank)}"
            }
        }

    @Test
    fun GameTestState.`fire, re-hire and send keeps the first trip's goods`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class, PohServants::class) { deps ->
            val varp = servantVarp()
            val plank = enterHouse(houseTab(), varp)
            val oak = firstObjType { it.internalName == "plank_oak" }
            assertTrue(PohServantTrips.send(player, plank, COUNT)) { "Rick didn't set off" }
            advance(ticks = 5)
            PohServantTrips.fire(player)
            player.setVarp(varp, RICK)
            assertTrue(PohServantTrips.send(player, oak, OAK_COUNT)) { "the re-hired Rick didn't set off" }
            advanceUntil({ player.vars[varp] and AWAY_BIT == 0 }, timeoutTicks = RICK_TRIP_TICKS + 5) {
                "the second trip never came back (state ${player.vars[varp]})"
            }
            val bank = bank(deps, player)
            assertEquals(COUNT, bank.count(plank) + player.inv.count(plank)) {
                "the first trip's planks were lost: bank=${bank.count(plank)} inv=${player.inv.count(plank)}"
            }
            assertEquals(OAK_COUNT, bank.count(oak) + player.inv.count(oak)) {
                "the second trip's oak planks: bank=${bank.count(oak)} inv=${player.inv.count(oak)}"
            }
        }

    /** Breaks a house tablet (as [PohServantLogoutTest]) and hires Rick; returns the plank type. */
    private fun GameTestScope.enterHouse(tab: UnpackedObjType, varp: VarpType): UnpackedObjType {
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
        return firstObjType { it.internalName == "woodplank" }
    }

    private fun GameTestScope.floor(deps: Deps, spot: CoordGrid, type: UnpackedObjType): Int {
        var n = 0
        for (dx in -1..1) for (dz in -1..1) {
            for (obj in deps.objRepo.findAll(spot.translate(dx, dz))) if (obj.type == type.id) n += obj.count
        }
        return n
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
        const val OAK_COUNT = 3
        val START = CoordGrid(0, 50, 50, 10, 10)
        /** PohHouse's Rimmington "outside" tile (the default house location). */
        val RIMMINGTON_OUTSIDE = CoordGrid(2954, 3224, 0)
    }
}
