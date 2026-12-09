package org.rsmod.content.other.special.attacks

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState

/** The ancient mace's Favour of the War God (Wiki: 100% special energy). */
class AncientMaceSpecialTest {
    @Test
    fun GameTestState.`the ancient mace special costs all the special energy`() = runBasicGameTest {
        val energy = cacheTypes.enums.values.first { it.internalName == "sa_energy_requirements" }
        val mace = cacheTypes.objs.values.first { it.internalName == "ancient_goblin_mace" }
        assertEquals(1000, energy.primitiveMap[mace.id], "sa_energy_requirements[ancient_goblin_mace]")
    }
}
