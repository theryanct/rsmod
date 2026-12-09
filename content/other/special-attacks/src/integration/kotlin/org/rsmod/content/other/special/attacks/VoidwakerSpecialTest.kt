package org.rsmod.content.other.special.attacks

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.special.attacks.melee.VoidwakerSpecialAttack

/** Voidwaker, Disrupt (Wiki): 50% energy; a guaranteed Magic hit of 50-150% of the melee max. */
class VoidwakerSpecialTest {
    @Test
    fun `disrupt rolls between half and one and a half of the max hit`() {
        for (max in listOf(0, 1, 30, 47)) {
            assertEquals(max / 2, VoidwakerSpecialAttack.rollDisrupt(max, 0), "low roll, max $max")
            assertEquals(max / 2 + max, VoidwakerSpecialAttack.rollDisrupt(max, max), "high roll, max $max")
        }
    }

    @Test
    fun GameTestState.`the cache gives the voidwaker a 50 percent special`() = runBasicGameTest {
        val voidwaker = cacheTypes.objs.values.first { it.internalName == "voidwaker" }
        val energy = cacheTypes.enums.values.first { it.internalName == "sa_energy_requirements" }
        // Without an energy entry the special registry refuses the weapon (SpecialEnergyNotMapped).
        assertEquals(500, energy.primitiveMap[voidwaker.id], "sa_energy_requirements[voidwaker]")
    }
}
