package org.rsmod.content.skills.crafting

import jakarta.inject.Inject
import net.rsprot.protocol.game.incoming.buttons.If1Button
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.net.rsprot.handlers.If1ButtonHandler
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid

/**
 * Tanning through the real packet path (Ryan's find: the tanner interface opened but no click did
 * anything). The tanner is opened with a real Trade op (OpNpcHandler), and every Tan 1/5/X/All
 * click is an If1Button packet (interface 324 is if1: buttontype 1 text buttons) queued on the test
 * client and handled by the real [If1ButtonHandler]; Tan X answers the count dialog through the
 * real ResumePCountDialog handler. Prices per the Wiki "Tanner" columns.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TanningTest {
    class Deps @Inject constructor(val if1: If1ButtonHandler)

    @Test
    fun GameTestState.`tan 1 at Ellis tans one cowhide into soft leather for 1 coin`() =
        runInjectedGameTest(Deps::class, null, Tanning::class) { deps ->
            give(TanningObjs.cow_hide, 3)
            player.inv[27] = InvObj(TanningObjs.coins, 10)
            openTanner("ellis_tanner")

            click(deps, slot('a').one)
            assertEquals(2, player.count(TanningObjs.cow_hide))
            assertEquals(1, player.count(TanningObjs.leather))
            assertEquals(9, player.count(TanningObjs.coins))
            assertMessageSent("The tanner tans your hide.")
            assertModalNotOpen(TanningInterfaces.tanner)
        }

    @Test
    fun GameTestState.`tan 5 hard leather charges 3 coins each`() =
        runInjectedGameTest(Deps::class, null, Tanning::class) { deps ->
            give(TanningObjs.cow_hide, 7)
            player.inv[27] = InvObj(TanningObjs.coins, 100)
            openTanner("ellis_tanner")

            click(deps, slot('b').five)
            assertEquals(2, player.count(TanningObjs.cow_hide))
            assertEquals(5, player.count(TanningObjs.hard_leather))
            assertEquals(0, player.count(TanningObjs.leather))
            assertEquals(85, player.count(TanningObjs.coins))
            assertMessageSent("The tanner tans 5 hides for you.")
        }

    @Test
    fun GameTestState.`tan all green dragonhide charges 20 coins each`() =
        runInjectedGameTest(Deps::class, null, Tanning::class) { deps ->
            give(TanningObjs.dragonhide_green, 6)
            player.inv[27] = InvObj(TanningObjs.coins, 500)
            openTanner("ellis_tanner")

            click(deps, slot('e').all)
            assertEquals(0, player.count(TanningObjs.dragonhide_green))
            assertEquals(6, player.count(TanningObjs.dragon_leather))
            assertEquals(380, player.count(TanningObjs.coins))
            assertMessageSent("The tanner tans 6 hides for you.")
        }

    @Test
    fun GameTestState.`tan x black dragonhide asks for a count and tans that many`() =
        runInjectedGameTest(Deps::class, null, Tanning::class) { deps ->
            give(TanningObjs.dragonhide_black, 8)
            player.inv[27] = InvObj(TanningObjs.coins, 1000)
            openTanner("ellis_tanner")

            click(deps, slot('h').x)
            assertEquals(8, player.count(TanningObjs.dragonhide_black)) // Waiting on the count.
            player.resumeCountDialog(3)
            advance()
            assertEquals(5, player.count(TanningObjs.dragonhide_black))
            assertEquals(3, player.count(TanningObjs.dragon_leather_black))
            assertEquals(940, player.count(TanningObjs.coins))
            assertMessageSent("The tanner tans 3 hides for you.")
        }

    @Test
    fun GameTestState.`no coins tans nothing and partial coins tan what they cover`() =
        runInjectedGameTest(Deps::class, null, Tanning::class) { deps ->
            give(TanningObjs.cow_hide, 5)
            openTanner("ellis_tanner")

            click(deps, slot('a').all)
            assertEquals(5, player.count(TanningObjs.cow_hide))
            assertEquals(0, player.count(TanningObjs.leather))
            assertMessageSent("You haven't got enough coins to pay for soft leather.")
            assertModalOpen(TanningInterfaces.tanner)

            player.inv[27] = InvObj(TanningObjs.coins, 3)
            click(deps, slot('a').five)
            assertEquals(2, player.count(TanningObjs.cow_hide))
            assertEquals(3, player.count(TanningObjs.leather))
            assertEquals(0, player.count(TanningObjs.coins))
            assertMessagesSent(
                "The tanner tans 3 hides for you.",
                "You haven't got enough coins to pay for any more.",
            )
        }

    @Test
    fun GameTestState.`no hides of the clicked kind tans nothing`() =
        runInjectedGameTest(Deps::class, null, Tanning::class) { deps ->
            give(TanningObjs.cow_hide, 2)
            player.inv[27] = InvObj(TanningObjs.coins, 100)
            openTanner("ellis_tanner")

            click(deps, slot('f').one)
            assertEquals(100, player.count(TanningObjs.coins))
            assertEquals(2, player.count(TanningObjs.cow_hide))
            assertMessageSent("You don't have any of those hides to tan.")
        }

    @Test
    fun GameTestState.`sbott charges his higher prices`() =
        runInjectedGameTest(Deps::class, null, Tanning::class) { deps ->
            give(TanningObjs.dragonhide_red, 2)
            player.inv[27] = InvObj(TanningObjs.coins, 100)
            openTanner("werewolftanner")

            click(deps, slot('g').all)
            assertEquals(2, player.count(TanningObjs.dragon_leather_red))
            assertEquals(10, player.count(TanningObjs.coins))
        }

    /**
     * Scale-out report (never fails): every old-style (if1) component with an if1 button type (1
     * ok, 4 toggle, 5 select: the ones the client sends as If1Button), by interface, printed as
     * `IF1 BUTTON <interface> <id>: <components>`.
     */
    @Test
    fun GameTestState.`list if1 button components`() =
        runInjectedGameTest(Deps::class, null, Tanning::class) { _ ->
            val byInterface = sortedMapOf<Int, MutableList<String>>()
            for ((packed, type) in cacheTypes.components) {
                if (type.v3 || type.buttonType !in IF1_BUTTON_TYPES) continue
                val name = type.internalName ?: "${packed ushr 16}:${packed and 0xFFFF}"
                byInterface.getOrPut(packed ushr 16) { mutableListOf() } +=
                    "$name(bt${type.buttonType})"
            }
            for ((interfaceId, names) in byInterface) {
                val interfaceName =
                    cacheTypes.interfaces[interfaceId]?.internalName ?: "$interfaceId"
                println("IF1 BUTTON $interfaceName $interfaceId: ${names.joinToString(" ")}")
            }
            println("IF1 BUTTON TOTAL: ${byInterface.size} interfaces")
        }

    private fun slot(letter: Char): TanningComponents.SlotComponents =
        TanningComponents.slots[letter - 'a']

    private fun GameTestScope.give(hide: ObjType, count: Int) {
        player.clearInv()
        repeat(count) { player.inv[it] = InvObj(hide, 1) }
    }

    private fun GameTestScope.openTanner(npcName: String) {
        allocZoneCollision(TILE)
        allocZoneCollision(TILE.translateX(1))
        val type = npcTypes.values.first { it.internalName == npcName }
        val npc = spawnNpc(TILE.translateX(1), type)
        player.teleport(TILE)
        advance()
        player.opNpc3(npc)
        advanceUntil({ player.ui.containsModal(TanningInterfaces.tanner) }, timeoutTicks = 10) {
            "Trade on $npcName did not open the tanner interface."
        }
        advance()
    }

    /** One real If1Button packet for [comp], handled on the next tick. */
    private fun GameTestScope.click(deps: Deps, comp: ComponentType) {
        client.queue(deps.if1, If1Button(CombinedId(comp.interfaceId, comp.component)))
        advance()
    }

    private companion object {
        val TILE = CoordGrid(3274, 3192, 0)
        val IF1_BUTTON_TYPES = setOf(1, 4, 5)
    }
}
