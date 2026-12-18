package org.rsmod.content.generic.npcs.person.test

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.components
import org.rsmod.api.player.ui.ifCloseModals
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.npcs.person.GenericPerson
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid

class GenericPeopleTest {
    class Deps @Inject constructor(val npcTypes: NpcTypeList)

    /**
     * Op-coverage C1 (2026-12-12): Talk-to on men and women outside the `person` content group did
     * nothing (53 baseline rows). The Wiki gives them the standard Man / Woman dialogue.
     */
    @Test
    fun GameTestState.`unscripted men and women start the generic dialogue`() =
        runInjectedGameTest(Deps::class, null, GenericPerson::class) { deps ->
            for ((i, name) in listOf("man4", "zeah_woman", "shayzien_man_1").withIndex()) {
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
