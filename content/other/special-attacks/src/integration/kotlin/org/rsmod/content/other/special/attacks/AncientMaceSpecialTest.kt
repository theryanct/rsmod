package org.rsmod.content.other.special.attacks

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState

/** Ancient mace, Favour of the War God (Wiki): 100% energy. */
class AncientMaceSpecialTest {
    @Test
    fun GameTestState.`the cache gives the ancient mace a 100 percent special`() = runBasicGameTest {
        val mace = cacheTypes.objs.values.first { it.internalName == "ancient_goblin_mace" }
        val energy = cacheTypes.enums.values.first { it.internalName == "sa_energy_requirements" }
        // Without an energy entry the special registry refuses the weapon (SpecialEnergyNotMapped).
        assertEquals(1000, energy.primitiveMap[mace.id], "sa_energy_requirements[ancient_goblin_mace]")
    }
}
