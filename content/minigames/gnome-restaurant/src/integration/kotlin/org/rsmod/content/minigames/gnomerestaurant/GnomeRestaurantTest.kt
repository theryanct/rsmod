package org.rsmod.content.minigames.gnomerestaurant

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.inv.NpcUOpScript
import org.rsmod.api.player.interact.NpcTInteractions
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.util.UncheckedType
import org.rsmod.map.CoordGrid

/**
 * Gnome Restaurant deliveries: an easy order for Femi (customer 2) of a toad batta (food 6),
 * delivered by using the hand-made batta on her; the wrong food and a premade batta are refused.
 */
@OptIn(UncheckedType::class)
@Execution(ExecutionMode.SAME_THREAD)
class GnomeRestaurantTest {
    class Deps
    @Inject
    constructor(val npcT: NpcTInteractions, val npcTypes: NpcTypeList, val objTypes: ObjTypeList, val diaries: AchievementDiaries)

    @Test
    fun GameTestState.`delivering the ordered food tips and completes the diary task`() =
        runInjectedGameTest(Deps::class, null, GnomeRestaurant::class, NpcUOpScript::class) { deps ->
            useOnFemi(deps, "toad_batta")
            assertEquals(0, count(deps, "toad_batta"), "the batta was not handed over")
            assertEquals(0, count(deps, "aluft_delivery_box"), "the delivery box should be discarded")
            assertTrue(count(deps, "coins") in 2..500, "easy tip: 2-500 coins, got ${count(deps, "coins")}")
            assertEquals(0, player.vars[AluftVarbits.started], "the order should be finished")
            assertEquals(1, player.vars[AluftVarbits.easy_deliveries], "easy delivery count")
            val bits = deps.diaries.taskBits(player, DiaryRegion.Western)
            assertTrue(bits and (1L shl 22) != 0L, "Western Medium bit 22 (gnome delivery) not set: $bits")
        }

    @Test
    fun GameTestState.`the wrong food keeps the order`() =
        runInjectedGameTest(Deps::class, null, GnomeRestaurant::class, NpcUOpScript::class) { deps ->
            useOnFemi(deps, "worm_batta")
            assertNotNull(player.ui.getModalOrNull(components.chatbox_chatmodal), "the wrong-food box should show")
            assertEquals(1, count(deps, "worm_batta"))
            assertEquals(1, player.vars[AluftVarbits.started], "the order should still be open")
        }

    @Test
    fun GameTestState.`a premade batta is refused`() =
        runInjectedGameTest(Deps::class, null, GnomeRestaurant::class, NpcUOpScript::class) { deps ->
            useOnFemi(deps, "premade_toad_batta")
            assertEquals(1, count(deps, "premade_toad_batta"))
            assertEquals(1, player.vars[AluftVarbits.started], "the order should still be open")
        }

    private fun GameTestScope.count(deps: Deps, name: String): Int {
        val id = deps.objTypes.values.first { it.internalName == name }.id
        return player.inv.objs.filterNotNull().filter { it.id == id }.sumOf { it.count }
    }

    private fun GameTestScope.useOnFemi(deps: Deps, objName: String) {
        VarPlayerIntMapSetter.set(player, AluftVarbits.started, 1)
        VarPlayerIntMapSetter.set(player, AluftVarbits.customer, FEMI)
        VarPlayerIntMapSetter.set(player, AluftVarbits.order, TOAD_BATTA)
        val femi = spawnNpc(AT, deps.npcTypes.values.first { it.internalName == "grandtree_femi" })
        val objType = deps.objTypes.values.first { it.internalName == objName }
        player.teleport(AT.translateX(-1))
        player.clearInv()
        player.inv[0] = InvObj(objType.id, 1)
        player.inv[1] = InvObj(deps.objTypes.values.first { it.internalName == "aluft_delivery_box" }.id, 1)
        deps.npcT.interact(player, femi, components.inv_items, 0, objType)
        advance(ticks = 4)
    }

    private companion object {
        /** GnomeRestaurant.CUSTOMERS: Femi is the second; FOODS: the toad batta is the sixth. */
        const val FEMI = 2
        const val TOAD_BATTA = 6
        /** An empty map square, so no real collision is in the way. */
        val AT = CoordGrid(0, 50, 50, 20, 20)
    }
}
