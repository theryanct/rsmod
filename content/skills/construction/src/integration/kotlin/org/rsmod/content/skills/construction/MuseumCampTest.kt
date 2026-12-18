package org.rsmod.content.skills.construction

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.banks.BankBooth
import org.rsmod.content.generic.locs.water.WaterSources
import org.rsmod.content.skills.construction.MuseumCamp
import org.rsmod.content.skills.cooking.scripts.Cooking
import org.rsmod.content.skills.crafting.Crafting
import org.rsmod.events.EventBus
import org.rsmod.events.SuspendEvent
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varp.VarpLifetime
import org.rsmod.map.CoordGrid

/**
 * Museum Camp builds on Fossil Island (Wiki "Museum Camp" base camp table; see [MuseumCamp]). Each
 * base loc (31427-31432) is placed in an empty square and opped directly, so the multiloc path
 * (base -> unbuilt or built child on the cache varbit) is what runs.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MuseumCampTest {
    @Test
    fun GameTestState.`builds refuse below the level, without a hammer or without materials`() =
        runGameTest(MuseumCamp::class) {
            for (build in BUILDS) {
                val loc = place(build, lane = 0)
                // One level short (boosted level counts: the Wiki marks it boostable).
                setConstruction(build.level - 1)
                giveAll(build)
                player.opLoc1(loc)
                awaitMessage("You need a Construction level of ${build.level} to build that.")
                advance(ticks = BUILD_WAIT)
                assertEquals(0, player.vars[varbit(build)])

                setConstruction(build.level)
                giveAll(build, hammer = false)
                player.opLoc1(loc)
                awaitMessage("You need a hammer to build that.")
                advance(ticks = BUILD_WAIT)
                assertEquals(0, player.vars[varbit(build)])

                // Hammer (and tinderbox) but one material short.
                giveAll(build, dropFirstMaterial = true)
                player.opLoc1(loc)
                awaitMessage("You don't have the materials to build that.")
                advance(ticks = BUILD_WAIT)
                assertEquals(0, player.vars[varbit(build)])
            }
        }

    @Test
    fun GameTestState.`each build takes its materials, gives its xp and switches the loc`() =
        runGameTest(MuseumCamp::class) {
            for (build in BUILDS) {
                val loc = place(build, lane = 1)
                setConstruction(build.level)
                giveAll(build)
                val xpBefore = player.statMap.getXP(stats.construction)
                player.opLoc1(loc)
                advance(ticks = BUILD_WAIT)

                assertEquals(1, player.vars[varbit(build)], "${build.base} varbit after building")
                assertEquals(build.xp, player.statMap.getXP(stats.construction) - xpBefore, "${build.base} xp")
                for ((name, _) in build.materials) {
                    assertEquals(0, player.count(obj(name)), "${build.base}: $name left")
                }
                assertEquals(0, player.count(obj("nails_bronze")), "${build.base}: nails left")
                assertEquals(1, player.count(obj("hammer")), "${build.base}: hammer kept")
                if (build.tinderbox) assertEquals(1, player.count(obj("tinderbox")), "tinderbox kept")

                // The base's multiloc shows the built child at this varbit value.
                val base = locTypes[loc]
                assertEquals(build.varbit, base.multiVarBit, "${build.base} multivar")
                val shown = base.multiLoc[player.vars[varbit(build)]].toInt() and 0xFFFF
                assertEquals(locType(build.built).id, shown, "${build.base} resolved child")

                // Building again does nothing (already built).
                giveAll(build)
                player.opLoc1(loc)
                advance(ticks = BUILD_WAIT)
                assertTrue(player.count(obj(build.materials.first().first)) == build.materials.first().second) {
                    "${build.base} consumed materials a second time"
                }
            }
        }

    @Test
    fun GameTestState.`the built bank chest opens the bank and the built wheel opens spinning`() =
        runGameTest(MuseumCamp::class, BankBooth::class, Crafting::class) {
            val chest = place(BUILDS.first { it.base == "fossil_bank_chest" }, lane = 2)
            player.setVarBit(cacheTypes.varbits.getValue(VARBIT_BANK), 1)
            player.opLoc1(chest)
            advance(ticks = 3)
            assertModalOpen(interfaces.bank_main)
            player.ifClose()
            advance(ticks = 1)

            val wheel = place(BUILDS.first { it.base == "fossil_spinning_wheel" }, lane = 2)
            player.setVarBit(cacheTypes.varbits.getValue(VARBIT_WHEEL), 1)
            player.clearInv()
            player.inv[0] = InvObj(obj("wool"), 1)
            player.opLoc2(wheel)
            advanceUntil({ player.ui.getModalOrNull(components.chatbox_chatmodal) != null }, timeoutTicks = 10)
        }

    @Test
    fun GameTestState.`every built form has its generic op bound`() =
        runGameTest(BankBooth::class, WaterSources::class, Cooking::class, Crafting::class) {
            fun has(type: Class<out SuspendEvent<*>>, key: Int): Boolean =
                @Suppress("UNCHECKED_CAST") eventBus.contains(type as Class<SuspendEvent<*>>, key)
            val chest = locType("fossil_bank_chest_built").id
            assertTrue(has(LocEvents.Op1::class.java, chest)) { "bank chest Use" }
            val pot = locType("fossil_range_built").id
            assertTrue(has(LocEvents.Op1::class.java, pot)) { "cooking pot Cook" }
            val wheel = locType("fossil_spinning_wheel_built").id
            assertTrue(has(LocEvents.Op2::class.java, wheel)) { "spinning wheel Spin" }
            val loom = locType("fossil_loom_built").id
            assertTrue(has(LocEvents.Op2::class.java, loom)) { "loom Weave" }
            val well = locType("fossil_well_built").id
            val bucket = obj("bucket_empty").id
            assertTrue(eventBus.isClaimed(LocUEvents.Op::class.java, EventBus.composeLongKey(well, bucket))) {
                "well bucket fill"
            }
        }

    @Test
    fun GameTestState.`built state survives a relog and the camp varbits sit on a perm varp`() =
        runGameTest(MuseumCamp::class, BankBooth::class) {
            for (id in VARBITS) {
                val vb = cacheTypes.varbits.getValue(id)
                assertTrue(cacheTypes.varps.getValue(vb.varpId).scope == VarpLifetime.Perm) {
                    "varbit $id (${vb.internalName}) is not on a Perm varp"
                }
            }
            val build = BUILDS.first { it.base == "fossil_bank_chest" }
            val chest = place(build, lane = 3)
            setConstruction(build.level)
            giveAll(build)
            player.opLoc1(chest)
            advance(ticks = BUILD_WAIT)
            assertEquals(1, player.vars[varbit(build)])

            relog()
            assertEquals(1, player.vars[varbit(build)], "bank chest built state after relog")
            player.teleport(chest.coords.translateX(-1))
            advance(ticks = 1)
            player.opLoc1(chest)
            advance(ticks = 3)
            assertModalOpen(interfaces.bank_main)
        }

    /* Helpers */

    /**
     * Places [build]'s base loc on its own tile: one lane (x) per test, one row (z) per build. A
     * second loc placed on a tile after locDel never resolves in the test world, so no tile is reused.
     */
    private fun GameTestScope.place(build: Build, lane: Int): BoundLocInfo {
        val tile = ORIGIN.translate(lane * LANE_STEP, BUILDS.indexOf(build) * ROW_STEP)
        val stand = tile.translateX(-1)
        allocZoneCollision(tile)
        allocZoneCollision(stand)
        val loc = placeMapLoc(tile, locType(build.base))
        player.teleport(stand)
        advance(ticks = 1)
        return loc
    }

    /** advance() clears captured messages each tick, so poll for [text] instead of checking after. */
    private fun GameTestScope.awaitMessage(text: String) {
        advanceUntil({ runCatching { assertMessageSent(text) }.isSuccess }, timeoutTicks = BUILD_WAIT) {
            "message not sent: $text"
        }
    }

    private fun GameTestScope.setConstruction(level: Int) {
        player.setBaseLevel(stats.construction, level)
        player.setCurrentLevel(stats.construction, level)
    }

    /** Hammer, any tinderbox and every material of [build] (bronze nails) in a cleared inventory. */
    private fun GameTestScope.giveAll(build: Build, hammer: Boolean = true, dropFirstMaterial: Boolean = false) {
        player.clearInv()
        var slot = 0
        if (hammer) player.inv[slot++] = InvObj(obj("hammer"), 1)
        if (build.tinderbox) player.inv[slot++] = InvObj(obj("tinderbox"), 1)
        for ((index, material) in build.materials.withIndex()) {
            val (name, count) = material
            val give = if (dropFirstMaterial && index == 0) count - 1 else count
            repeat(give) { player.inv[slot++] = InvObj(obj(name), 1) }
        }
        if (build.nails > 0) player.inv[slot] = InvObj(obj("nails_bronze"), build.nails)
    }

    private fun GameTestState.varbit(build: Build): VarBitType = cacheTypes.varbits.getValue(build.varbit)

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private fun GameTestScope.locType(name: String): UnpackedLocType = findLocTypes { it.internalName == name }.first()

    /** One Wiki row (Museum Camp base camp table) with its cache base loc, built child and varbit. */
    private class Build(
        val base: String,
        val built: String,
        val varbit: Int,
        val level: Int,
        val xp: Int,
        val materials: List<Pair<String, Int>>,
        val nails: Int = 5,
        val tinderbox: Boolean = false,
    )

    private companion object {
        /** Long enough for the 3-tick build. */
        const val BUILD_WAIT = 6

        const val VARBIT_BANK = 5800
        const val VARBIT_WHEEL = 5804
        val VARBITS = 5800..5805

        /** A corner of an unmapped square (x 640, z 640), so no real loc or collision is in the way. */
        val ORIGIN = CoordGrid(0, 10, 10, 8, 8)
        const val LANE_STEP = 8
        const val ROW_STEP = 4

        val BUILDS =
            listOf(
                Build("fossil_cleaning_bench", "fossil_cleaning_bench_built", 5801, 5, 100, listOf("woodplank" to 5)),
                Build(
                    "fossil_bank_chest",
                    "fossil_bank_chest_built",
                    5800,
                    21,
                    250,
                    listOf("plank_oak" to 2, "iron_bar" to 1),
                ),
                Build(
                    "fossil_well",
                    "fossil_well_built",
                    5802,
                    22,
                    500,
                    listOf("plank_oak" to 2, "bucket_empty" to 1, "rope" to 1),
                ),
                Build(
                    "fossil_range",
                    "fossil_range_built",
                    5803,
                    24,
                    800,
                    listOf("softclay" to 3, "iron_bar" to 1, "logs" to 2),
                    nails = 0,
                    tinderbox = true,
                ),
                Build(
                    "fossil_spinning_wheel",
                    "fossil_spinning_wheel_built",
                    5804,
                    28,
                    1000,
                    listOf("plank_oak" to 4),
                ),
                Build("fossil_loom", "fossil_loom_built", 5805, 29, 1000, listOf("plank_oak" to 2, "rope" to 1)),
            )
    }
}
