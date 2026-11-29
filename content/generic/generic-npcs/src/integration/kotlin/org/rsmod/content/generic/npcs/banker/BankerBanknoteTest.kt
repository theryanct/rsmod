package org.rsmod.content.generic.npcs.banker

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.content
import org.rsmod.api.inv.NpcUOpScript
import org.rsmod.api.player.interact.NpcTInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.util.UncheckedType
import org.rsmod.map.CoordGrid

/**
 * Banknotes on a banker go through its Ap trigger (b94 made onApNpcU fire): used from 2 tiles
 * away, as across a bank booth, the banker answers at once without the player walking up.
 */
@OptIn(UncheckedType::class)
@Execution(ExecutionMode.SAME_THREAD)
class BankerBanknoteTest {
    class Deps
    @Inject
    constructor(val npcT: NpcTInteractions, val npcTypes: NpcTypeList, val objTypes: ObjTypeList)

    @Test
    fun GameTestState.`banknote used on a banker within 3 tiles opens the un-note menu`() =
        runInjectedGameTest(Deps::class, null, Banker::class, NpcUOpScript::class) { deps ->
            val start = useOnBanker(deps, "cert_logs")
            assertNotNull(chatModal(), "the un-note menu should open from the Ap trigger")
            assertEquals(start, player.coords, "the player should not walk up to the banker")
        }

    @Test
    fun GameTestState.`an unnoted item used on a banker within 3 tiles gets the banknote line`() =
        runInjectedGameTest(Deps::class, null, Banker::class, NpcUOpScript::class) { deps ->
            val start = useOnBanker(deps, "logs")
            assertNotNull(chatModal(), "the banker should answer from the Ap trigger")
            assertEquals(start, player.coords)
        }

    private fun GameTestScope.useOnBanker(deps: Deps, objName: String): CoordGrid {
        val bankerType = deps.npcTypes.values.first { it.isContentType(content.banker) }
        val objType = deps.objTypes.values.first { it.internalName == objName }
        val bankerAt = CoordGrid(0, 50, 50, 20, 20)
        val banker = spawnNpc(bankerAt, bankerType)
        val start = bankerAt.translateX(-2)
        player.teleport(start)
        player.clearInv()
        player.inv[0] = InvObj(objType.id, 1)
        deps.npcT.interact(player, banker, components.inv_items, 0, objType)
        advance(ticks = 2)
        return start
    }

    private fun GameTestScope.chatModal() = player.ui.getModalOrNull(components.chatbox_chatmodal)
}
