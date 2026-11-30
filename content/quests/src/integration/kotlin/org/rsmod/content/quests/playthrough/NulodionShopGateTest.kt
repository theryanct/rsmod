package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dwarfcannon.DwarfCannon
import org.rsmod.content.quests.framework.ShopGates
import org.rsmod.content.quests.framework.setQuestState

/**
 * Ryan bought a dwarf multicannon from Nulodion's Trade before Dwarf Cannon. Wiki (Multicannon
 * parts for sale): "The Dwarf Cannon quest must be completed to access the store."
 */
// Isolated: ShopGates is a JVM-global registry.
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class NulodionShopGateTest {
    @Test
    fun GameTestState.`nulodion's store opens only after dwarf cannon`() {
        resetQuestTalk()
        runGameTest(DwarfCannon::class) {
            val type = npcTypes.values.first { it.internalName == "nulodion" }
            val npc = spawnNpc(player.coords.translateX(1), type)
            fun allowed(): Boolean? {
                var result: Boolean? = null
                player.withProtectedAccess { result = with(ShopGates) { shopAllowed(npc) } }
                advance(ticks = 1)
                return result
            }
            assertEquals(false, allowed(), "store open before the quest")
            player.setQuestState(DwarfCannon.DWARF_CANNON, DwarfCannon.DWARF_CANNON.complete)
            assertEquals(true, allowed(), "store shut after the quest")
        }
    }
}
