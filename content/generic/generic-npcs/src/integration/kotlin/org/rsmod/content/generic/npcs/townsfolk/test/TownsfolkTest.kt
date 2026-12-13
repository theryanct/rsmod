package org.rsmod.content.generic.npcs.townsfolk.test

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.components
import org.rsmod.api.player.ui.ifCloseModals
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.npcs.townsfolk.TownsfolkScript
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid

class TownsfolkTest {
    class Deps @Inject constructor(val npcTypes: NpcTypeList)

    /**
     * Op-coverage C1 (2026-12-12): Talk-to on unnamed townsfolk with a Wiki dialogue pool of their
     * own did nothing. One npc per pool shape: npc speaks first (Cam Torum guard, The Warrens),
     * player opener (Aldarin citizen), multi-turn variants (Gnome).
     */
    @Test
    fun GameTestState.`unscripted townsfolk start their own dialogue`() =
        runInjectedGameTest(Deps::class, null, TownsfolkScript::class) { deps ->
            val names =
                listOf(
                    "cam_torum_guard_1",
                    "aldarin_citizen_poor_m_1",
                    "gnome",
                    "warrens_citizen_1",
                )
            for ((i, name) in names.withIndex()) {
                val type = deps.npcTypes.values.first { it.internalName == name }
                val at = CoordGrid(0, 50, 50, 20 + i * 6, 20)
                val npc = spawnNpc(at, type)
                player.teleport(at.translateX(-1))
                player.opNpc1(npc)
                advance(ticks = 3)
                val modal = player.ui.getModalOrNull(components.chatbox_chatmodal)
                assertNotNull(modal, "$name: Talk-to opened no dialogue")
                player.ifCloseModals(eventBus)
                advance(ticks = 1)
            }
        }
}
