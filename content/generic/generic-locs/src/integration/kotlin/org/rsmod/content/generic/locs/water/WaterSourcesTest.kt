package org.rsmod.content.generic.locs.water

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.components
import org.rsmod.api.inv.LocUOpScript
import org.rsmod.api.player.interact.HeldUInteractions
import org.rsmod.api.player.interact.LocTInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid

/**
 * Ryan (2026-11-29): jugs couldn't be filled at water sources. Every container x source kind from
 * the Wiki "Water source" table, the well's limits, the walk-away stop and soft clay.
 */
class WaterSourcesTest {
    class Deps @Inject constructor(val locT: LocTInteractions, val heldU: HeldUInteractions)

    @Test
    fun GameTestState.`every container fills at a sink, a fountain and a water pump`() =
        runInjectedGameTest(Deps::class, null, WaterSources::class, LocUOpScript::class) { deps ->
            for (sourceName in listOf("sink", "fountain", "water pump", "waterpump", "well")) {
                val source = placeSource(sourceName) ?: continue
                for (fill in WaterObjs.fills.distinctBy { it.empty }) {
                    if (sourceName == "well" && fill.kind !in WELL_KINDS) continue
                    player.clearInv()
                    repeat(COUNT) { player.inv[it] = InvObj(fill.empty) }
                    deps.locT.interact(player, source.first, source.second, fill.empty, components.inv_items, 0)
                    advanceUntil({ player.count(fill.full) == COUNT }, timeoutTicks = 30)
                    assertEquals(0, player.count(fill.empty), "$sourceName left an empty ${fill.noun}")
                }
            }
        }

    /** Ryan's log: a jug on the Lumbridge kitchen sink (14868) and the Varrock square fountain (7143) did nothing. */
    @Test
    fun GameTestState.`jugs and buckets fill at the Lumbridge kitchen sink and the Varrock fountain`() =
        runInjectedGameTest(Deps::class, null, WaterSources::class, LocUOpScript::class) { deps ->
            for (id in listOf(LUMBRIDGE_KITCHEN_SINK, VARROCK_SQUARE_FOUNTAIN)) {
                val type = findLocTypes { it.id == id }.single()
                val loc = placeMapLoc(SQUARE, type)
                player.teleport(loc.coords.translateX(-1))
                for (fill in listOf(WaterObjs.fills.first { it.empty == WaterObjs.jug_empty }, WaterObjs.fills.first { it.empty == WaterObjs.bucket_empty })) {
                    player.clearInv()
                    player.inv[0] = InvObj(fill.empty)
                    deps.locT.interact(player, loc, type, fill.empty, components.inv_items, 0)
                    advanceUntil({ player.count(fill.full) == 1 }, timeoutTicks = 20)
                }
            }
        }

    @Test
    fun GameTestState.`a well doesn't fill vials, jugs or bowls`() =
        runInjectedGameTest(Deps::class, null, WaterSources::class, LocUOpScript::class) { deps ->
            val well = placeSource("well") ?: return@runInjectedGameTest
            for (obj in listOf(WaterObjs.vial_empty, WaterObjs.jug_empty, WaterObjs.bowl_empty)) {
                player.clearInv()
                player.inv[0] = InvObj(obj)
                deps.locT.interact(player, well.first, well.second, obj, components.inv_items, 0)
                advance(ticks = 6)
                assertEquals(1, player.count(obj), "a well filled $obj")
            }
        }

    @Test
    fun GameTestState.`walking away stops filling`() =
        runInjectedGameTest(Deps::class, null, WaterSources::class, LocUOpScript::class) { deps ->
            val sink = placeSource("sink") ?: error("no Sink loc type")
            player.clearInv()
            repeat(MANY) { player.inv[it] = InvObj(WaterObjs.jug_empty) }
            deps.locT.interact(player, sink.first, sink.second, WaterObjs.jug_empty, components.inv_items, 0)
            advanceUntil({ player.count(WaterObjs.jug_water) >= 1 }, timeoutTicks = 20)
            val start = player.coords
            player.moveGameClick(start.translateX(-4))
            advance(ticks = 12)
            val filled = player.count(WaterObjs.jug_water)
            advance(ticks = 12)
            assertEquals(filled, player.count(WaterObjs.jug_water), "filling went on after the walk")
            assertTrue(filled < MANY, "every jug filled before the walk could stop it")
        }

    @Test
    fun GameTestState.`water on clay makes soft clay and returns the container`() =
        runInjectedGameTest(Deps::class, null, WaterSources::class) { deps ->
            player.teleport(SQUARE)
            for (water in WaterObjs.clayWater) {
                player.clearInv()
                player.inv[0] = InvObj(water.full)
                player.inv[1] = InvObj(water.full)
                player.inv[2] = InvObj(WaterObjs.clay)
                player.inv[3] = InvObj(WaterObjs.clay)
                val full = objTypes[water.full]
                val clay = objTypes[WaterObjs.clay]
                player.withProtectedAccess { deps.heldU.interact(this, player.inv, full, 0, clay, 2) }
                advanceUntil({ player.count(WaterObjs.softclay) == 2 }, timeoutTicks = 20)
                assertEquals(2, player.count(water.empty), "${water.noun}s not returned")
                assertEquals(0, player.count(WaterObjs.clay))
            }
        }

    private fun GameTestScope.placeSource(name: String): Pair<BoundLocInfo, UnpackedLocType>? {
        val type = findLocTypes { it.name.equals(name, ignoreCase = true) }.firstOrNull() ?: return null
        val loc = placeMapLoc(SQUARE, type)
        player.teleport(loc.coords.translateX(-1))
        return loc to type
    }

    private companion object {
        /** A normal, empty map square (not the instance region at 100,100). */
        val SQUARE = CoordGrid(0, 50, 50, 34, 31)
        const val COUNT = 3
        const val LUMBRIDGE_KITCHEN_SINK = 14868
        const val VARROCK_SQUARE_FOUNTAIN = 7143
        const val MANY = 20
        val WELL_KINDS = setOf(WaterSources.Kind.Bucket, WaterSources.Kind.Cup, WaterSources.Kind.WateringCan)
    }
}
