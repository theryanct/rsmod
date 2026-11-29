package org.rsmod.api.game.process.player

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.objs
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.events.interact.NpcUEvents
import org.rsmod.api.player.interact.LocTInteractions
import org.rsmod.api.player.interact.NpcTInteractions
import org.rsmod.api.script.onApLocU
import org.rsmod.api.script.onApNpcU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.factory.locTypeFactory
import org.rsmod.api.testing.factory.npcTypeFactory
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Regression (2026-11-29, world): item-on-loc/npc arrives as an inv_items "T" op and the inv
 * bridge only forwards the OP, so onApLocU/onApNpcU binds never fired (Banker banknote at the
 * counter, Mountain Daughter's pole/stones). The T-ap dispatch now resolves the U-ap event when
 * one is bound, and resolves nothing otherwise (so the op path still runs).
 */
class ItemOnApDispatchTest {
    class Deps @Inject constructor(val locT: LocTInteractions, val npcT: NpcTInteractions)

    @Test
    fun GameTestState.`item on loc - a bound U-ap is the ap trigger, op-only stays op`() =
        runInjectedGameTest(Deps::class, null, ApTestScript::class) { deps ->
            player.inv[0] = InvObj(objs.bucket_empty)
            val apLoc = placeMapLoc(CoordGrid(0, 50, 50, 20, 20), apRock)
            val opLoc = placeMapLoc(CoordGrid(0, 50, 50, 24, 20), opRock)

            val ap = deps.locT.apTrigger(player, apLoc, objs.bucket_empty, components.inv_items, 0)
            assertNotNull(ap)
            assertTrue(ap is LocUEvents.Ap, "expected the LocU ap event, got $ap")

            val none = deps.locT.apTrigger(player, opLoc, objs.bucket_empty, components.inv_items, 0)
            assertNull(none, "op-only use must not get an ap trigger (it would end at ap range)")

            // The held obj must match the slot (no ap for a stale/moved item).
            player.inv[0] = null
            assertNull(deps.locT.apTrigger(player, apLoc, objs.bucket_empty, components.inv_items, 0))
        }

    @Test
    fun GameTestState.`item on npc - a bound U-ap is the ap trigger, op-only stays op`() =
        runInjectedGameTest(Deps::class, null, ApTestScript::class) { deps ->
            player.inv[0] = InvObj(objs.bucket_empty)
            val apNpc = spawnNpc(CoordGrid(0, 50, 50, 20, 24), apMan)
            val opNpc = spawnNpc(CoordGrid(0, 50, 50, 24, 24), opMan)

            val ap = deps.npcT.apTrigger(player, apNpc, components.inv_items, 0, objs.bucket_empty)
            assertNotNull(ap)
            assertTrue(ap is NpcUEvents.Ap, "expected the NpcU ap event, got $ap")

            val none = deps.npcT.apTrigger(player, opNpc, components.inv_items, 0, objs.bucket_empty)
            assertNull(none, "op-only use must not get an ap trigger")
        }

    private class ApTestScript : PluginScript() {
        override fun ScriptContext.startup() {
            onApLocU(apRock, objs.bucket_empty) { mes("ap") }
            onOpLocU(opRock, objs.bucket_empty) { mes("op") }
            onApNpcU(apMan, objs.bucket_empty) { mes("ap") }
            onOpNpcU(opMan, objs.bucket_empty) { mes("op") }
        }
    }

    private companion object {
        // Unique ids: every test script in this module is loaded together.
        val apRock = locTypeFactory.create(id = 64_911) { name = "Ap rock" }
        val opRock = locTypeFactory.create(id = 64_912) { name = "Op rock" }
        val apMan = npcTypeFactory.create(id = 64_913) { name = "Ap man" }
        val opMan = npcTypeFactory.create(id = 64_914) { name = "Op man" }
    }
}
