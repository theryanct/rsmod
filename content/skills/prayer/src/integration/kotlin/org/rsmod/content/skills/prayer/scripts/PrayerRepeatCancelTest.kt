package org.rsmod.content.skills.prayer.scripts

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.inv.LocUOpScript
import org.rsmod.api.player.interact.LocTInteractions
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.skills.prayer.scripts.AltarOffering
import org.rsmod.content.skills.prayer.scripts.Ectofuntus
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid

/**
 * Ryan (2026-11-29): offering bones on an altar trapped the player. The repeat was a `delay()` loop,
 * and a delayed player's walk/op clicks are dropped (MoveGameClickHandler), so nothing could stop
 * it. Repeats now run on a weak queue, which a walk or any new op clears.
 */
class PrayerRepeatCancelTest {
    class Deps @Inject constructor(val locT: LocTInteractions)

    @Test
    fun GameTestState.`offering repeats until the bones run out`() =
        runInjectedGameTest(Deps::class, null, AltarOffering::class, LocUOpScript::class) { deps ->
            val altar = placeAltar()
            player.clearInv()
            repeat(BONES) { player.inv[it] = InvObj(objs.bones) }

            deps.locT.interact(player, altar.first, altar.second, objs.bones, components.inv_items, 0)
            advanceUntil({ player.count(objs.bones) == 0 }, timeoutTicks = 40)
            assertTrue(player.statMap.getFineXP(stats.prayer) > 0)
        }

    @Test
    fun GameTestState.`walking away stops the offering`() =
        runInjectedGameTest(Deps::class, null, AltarOffering::class, LocUOpScript::class) { deps ->
            val altar = placeAltar()
            player.clearInv()
            repeat(BONES) { player.inv[it] = InvObj(objs.bones) }

            deps.locT.interact(player, altar.first, altar.second, objs.bones, components.inv_items, 0)
            // Right after an offer: under the old delay() loop the player is delayed here.
            advanceUntil({ player.count(objs.bones) < BONES }, timeoutTicks = 20)
            val left = player.count(objs.bones)
            val xp = player.statMap.getFineXP(stats.prayer)
            assertTrue(left in 1 until BONES, "expected a partial run, $left bones left")

            val start = player.coords
            player.moveGameClick(start.translateX(-4))
            advance(ticks = 12)
            assertNotEquals(start, player.coords, "the walk click was dropped")
            assertEquals(left, player.count(objs.bones), "offering kept consuming bones after the walk")
            assertEquals(xp, player.statMap.getFineXP(stats.prayer), "offering kept giving xp after the walk")
        }

    @Test
    fun GameTestState.`a new op stops the ectofuntus worship`() =
        runGameTest(Ectofuntus::class) {
            val type = findLocTypes { it.internalName == "ahoy_ectofuntus" }.first()
            val ecto = placeMapLoc(SQUARE, type)
            val meal = firstObjType { it.internalName == "pot_bonemeal" }
            val slime = firstObjType { it.internalName == "bucket_ectoplasm" }
            player.teleport(ecto.coords.translateX(-1))
            player.clearInv()
            repeat(BONES) {
                player.inv[it] = InvObj(meal)
                player.inv[BONES + it] = InvObj(slime)
            }

            player.opLoc1(ecto)
            advanceUntil({ player.count(meal) < BONES }, timeoutTicks = 20)
            val left = player.count(meal)
            assertTrue(left in 1 until BONES, "expected a partial run, $left bonemeal left")

            val start = player.coords
            player.moveGameClick(start.translateX(-4))
            advance(ticks = 12)
            assertNotEquals(start, player.coords, "the walk click was dropped")
            assertEquals(left, player.count(meal), "worship kept consuming bonemeal after the walk")
        }

    /**
     * Filling buckets at the Pool of Slime: one bucket per tick (Ectofuntus.fillSlime). The repeat
     * re-queues its own weak queue for 1 tick; before rsmod-backlog#1223 the processor counted that
     * down again in the same tick, so every bucket after the first filled in one tick.
     */
    @Test
    fun GameTestState.`slime fills one bucket per tick`() =
        runInjectedGameTest(Deps::class, null, Ectofuntus::class, LocUOpScript::class) { deps ->
            val type = findLocTypes { it.internalName == "ahoy_gloopbubbles" }.first()
            val pool = placeMapLoc(SQUARE, type)
            player.teleport(pool.coords.translateX(-1))
            val bucket = firstObjType { it.internalName == "bucket_empty" }
            player.clearInv()
            repeat(BONES) { player.inv[it] = InvObj(bucket) }

            deps.locT.interact(player, pool, type, bucket, components.inv_items, 0)
            val counts = mutableListOf(player.count(bucket))
            while (counts.last() > 0 && counts.size < 30) {
                advance(ticks = 1)
                counts += player.count(bucket)
            }
            assertEquals(0, counts.last(), "the buckets never all filled: $counts")
            val perTick = counts.zipWithNext { a, b -> a - b }
            assertTrue(perTick.all { it <= 1 }, "more than one bucket filled in a tick: $counts")
        }

    private fun GameTestScope.placeAltar(): Pair<org.rsmod.game.loc.BoundLocInfo, UnpackedLocType> {
        val type =
            findLocTypes {
                    it.name.contains("altar", ignoreCase = true) &&
                        it.op.any { op -> op != null && op.startsWith("Pray", ignoreCase = true) }
                }
                .first()
        val altar = placeMapLoc(SQUARE, type)
        player.teleport(altar.coords.translateX(-1))
        return altar to type
    }

    private companion object {
        const val BONES = 5
        /** An empty map square, so no real collision is in the way. */
        val SQUARE = CoordGrid(0, 50, 50, 34, 31)
    }
}
