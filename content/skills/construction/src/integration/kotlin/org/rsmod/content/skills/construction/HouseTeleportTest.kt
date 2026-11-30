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
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Construction P2a (Wiki "Teleport to house (tablet)"): Break uses up one tablet and puts the player
 * in their house (a dynamic region, far from where they stood).
 */
@Execution(ExecutionMode.SAME_THREAD)
class HouseTeleportTest {
    class Deps @Inject constructor()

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
