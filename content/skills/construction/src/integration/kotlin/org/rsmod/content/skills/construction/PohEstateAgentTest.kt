package org.rsmod.content.skills.construction

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.runes.combo.ComboRuneRepository
import org.rsmod.api.spells.runes.compact.CompactRuneRepository
import org.rsmod.api.spells.runes.fake.FakeRuneRepository
import org.rsmod.api.spells.runes.staves.StaffSubstituteRepository
import org.rsmod.api.spells.runes.subs.RuneSubstituteRepository
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneRepository
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid

/**
 * Construction P2a, the estate agent (Wiki "Estate agent"): the house portal only lets you in in
 * the house's own town, and every style the agent offers builds the house from its own room
 * templates (the cache's per-plane copies).
 */
@Execution(ExecutionMode.SAME_THREAD)
class PohEstateAgentTest {
    class Deps @Inject constructor()

    @Test
    fun GameTestState.`the portal only opens in the house's town`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class) {
            stand()
            PohHouse.setLocation(player, PohHouse.LOCATIONS.single { it.key == "taverley" })
            enter(locType("poh_rimmington_portal"))
            assertTrue(player.coords.chebyshevDistance(START) <= 2) { "entered from Rimmington: ${player.coords}" }
            enter(locType("poh_taverly_portal"))
            assertTrue(player.coords.chebyshevDistance(START) > 64) { "Taverley's portal didn't enter: ${player.coords}" }
        }

    @Test
    fun GameTestState.`every style builds the house`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class) {
            for (style in PohHouse.STYLES) {
                stand()
                PohHouse.setStyle(player, style)
                enter(locType("poh_rimmington_portal"))
                assertTrue(player.coords.chebyshevDistance(START) > 64) { "${style.label}: not entered (${player.coords})" }
                assertTrue(PohHouse.style(player) == style) { "${style.label}: saved as ${PohHouse.style(player).label}" }
            }
        }

    private fun GameTestScope.stand() {
        allocZoneCollision(START)
        player.teleport(START)
        advance(ticks = 1)
    }

    private fun GameTestState.locType(name: String): UnpackedLocType =
        cacheTypes.locs.types.values.first { it.internalName == name }

    private fun GameTestScope.enter(type: UnpackedLocType) {
        val loc = placeMapLoc(START.translate(2, 0), type)
        when (enterOp(type)) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            else -> player.opLoc5(loc)
        }
        advance(ticks = 4)
    }

    private fun enterOp(type: UnpackedLocType): Int = type.op.indexOfFirst { it.equals("Enter", ignoreCase = true) } + 1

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
        val START = CoordGrid(0, 50, 50, 10, 10)
    }
}
