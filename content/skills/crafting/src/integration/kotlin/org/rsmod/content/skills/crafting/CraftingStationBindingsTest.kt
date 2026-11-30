package org.rsmod.content.skills.crafting

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.testing.GameTestState
import org.rsmod.events.EventBus
import org.rsmod.events.SuspendEvent
import org.rsmod.game.type.loc.UnpackedLocType

/**
 * Ryan (Dragon Slayer I blocker): the potter's wheel did nothing, so no unfired bowl. The cache
 * labels potter's wheels "Use" and Crafting only bound "Form". Class-wide: every cache loc named
 * like a crafting station (potter's wheel, spinning wheel, loom, pottery oven) has its station op
 * bound on the booted server's event bus, and its material used on it opens the menu too.
 * Unbound ones print as `UNBOUND STATION <internal> <id> op<n> '<text>' '<name>'`.
 */
class CraftingStationBindingsTest {
    @Test
    fun GameTestState.`every crafting station variant binds its op and its material`() = runAdvancedGameTest { _ ->
        val bus = eventBus
        val unbound = mutableListOf<String>()
        var checked = 0
        for (type in cacheTypes.locs.values) {
            val station = STATIONS.firstOrNull { it.name.equals(type.name.trim(), ignoreCase = true) } ?: continue
            val op = type.op.indexOfFirst { text -> text != null && station.ops.any { it.equals(text.trim(), true) } }
            if (op == -1) continue
            checked++
            val label = "${type.internalName ?: "loc_${type.id}"} ${type.id} op${op + 1} '${type.op[op]}' '${type.name}'"
            if (!bus.has(LOC_OP[op], type.id)) unbound += label
            val material = cacheTypes.objs.values.firstOrNull { it.internalName == station.material }
            if (material != null && !bus.locU(type, material.id)) unbound += "$label (use ${station.material})"
        }
        println("CRAFTING STATIONS: checked $checked station locs, ${unbound.size} unbound")
        unbound.forEach { println("UNBOUND STATION $it") }
        assertTrue(checked >= MIN_STATIONS) { "Only $checked crafting station locs found." }
        assertTrue(unbound.isEmpty()) { "Unbound crafting stations:\n" + unbound.joinToString("\n") }
    }

    private fun EventBus.has(type: Class<out SuspendEvent<*>>, key: Int): Boolean =
        @Suppress("UNCHECKED_CAST") contains(type as Class<SuspendEvent<*>>, key)

    private fun EventBus.locU(type: UnpackedLocType, obj: Int): Boolean =
        isClaimed(LocUEvents.Op::class.java, EventBus.composeLongKey(type.id, obj))

    private class Station(val name: String, val ops: List<String>, val material: String)

    private companion object {
        /** Potter's wheels (Barbarian Village, Crafting Guild, ...), wheels, looms, ovens. */
        const val MIN_STATIONS = 10

        val STATIONS =
            listOf(
                Station("Potter's wheel", listOf("Use", "Form"), "softclay"),
                Station("Spinning wheel", listOf("Spin"), "wool"),
                Station("Loom", listOf("Weave"), "jute_fibre"),
                Station("Pottery oven", listOf("Fire"), "pot_unfired"),
            )

        val LOC_OP =
            listOf(
                LocEvents.Op1::class.java,
                LocEvents.Op2::class.java,
                LocEvents.Op3::class.java,
                LocEvents.Op4::class.java,
                LocEvents.Op5::class.java,
            )
    }
}
