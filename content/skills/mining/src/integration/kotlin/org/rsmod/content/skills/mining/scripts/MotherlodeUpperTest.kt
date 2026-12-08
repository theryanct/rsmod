package org.rsmod.content.skills.mining.scripts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.TypeListMap
import org.rsmod.map.CoordGrid

/**
 * Motherlode Mine's upper level (Wiki "Motherlode Mine", Ryan 12-07): the ladder climbs only once
 * Percy's restricted mine is bought (57 Mining), and the upper hopper takes pay-dirt only once its
 * own unlock is bought.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MotherlodeUpperTest {
    @Test
    fun `the upper veins are tagged in motherlode tsv`() {
        val veins =
            checkNotNull(
                    Motherlode::class
                        .java
                        .getResourceAsStream("/org/rsmod/content/skills/mining/motherlode.tsv")
                )
                .bufferedReader()
                .use { it.readLines() }
                .map { it.trimEnd('\r').split('\t') }
                .filter { it[0] == "vein" }
        val upper = veins.count { it.getOrNull(5) == "1" }
        // Wiki: 64 upper veins; the cache map places 61 on the raised (bridged) floor.
        assertTrue(upper in 55..70) { "upper veins: $upper of ${veins.size}" }
    }

    @Test
    fun GameTestState.`the ladder refuses without the restricted mine and climbs with it`() =
        runGameTest(Motherlode::class) {
            setUp(mining = 60)
            val restricted =
                cacheTypes.varbits.values.first {
                    it.internalName == "motherlode_in_restricted_area"
                }
            val base =
                cacheTypes.locs.types.values.first { it.internalName == "motherlode_ladder_bottom" }
            val ladder = placeMapLoc(LADDER, base)

            player.opLoc1(ladder)
            advance(ticks = 5)
            assertEquals(0, player.vars[restricted]) { "climbed without the unlock" }
            assertTrue(player.coords.z < LADDER.z) { "moved without the unlock: ${player.coords}" }

            setFlags(cacheTypes, FLAG_UPPER)
            player.opLoc1(ladder)
            advance(ticks = 5)
            assertEquals(1, player.vars[restricted]) { "the top ladder isn't the active one" }
            assertTrue(player.coords.z > LADDER.z) { "still below the ladder: ${player.coords}" }
        }

    @Test
    fun GameTestState.`the ladder refuses below 57 mining even with the unlock`() =
        runGameTest(Motherlode::class) {
            setUp(mining = 56)
            setFlags(cacheTypes, FLAG_UPPER)
            val base =
                cacheTypes.locs.types.values.first { it.internalName == "motherlode_ladder_bottom" }
            val ladder = placeMapLoc(LADDER, base)
            player.opLoc1(ladder)
            advance(ticks = 5)
            assertTrue(player.coords.z < LADDER.z) { "climbed at 56 Mining: ${player.coords}" }
        }

    @Test
    fun GameTestState.`the upper hopper needs its own unlock`() =
        runGameTest(Motherlode::class) {
            setUp(mining = 60, at = UPPER_HOPPER.translate(0, -1))
            setFlags(cacheTypes, FLAG_UPPER)
            val paydirt = cacheTypes.objs.values.first { it.internalName == "paydirt" }
            val hopperType =
                cacheTypes.locs.types.values.first { it.internalName == "motherlode_hopper" }
            val hopper = placeMapLoc(UPPER_HOPPER, hopperType)
            player.inv[0] = InvObj(paydirt, 1)

            player.opLoc1(hopper)
            advance(ticks = 4)
            assertEquals(1, player.inv.count(paydirt)) {
                "the locked upper hopper took the pay-dirt"
            }

            setFlags(cacheTypes, FLAG_UPPER or FLAG_HOPPER)
            random.next = 2 // The 1-in-30 strut break roll: no break.
            player.opLoc1(hopper)
            advance(ticks = 4)
            assertEquals(0, player.inv.count(paydirt)) { "the unlocked upper hopper refused" }
        }

    private fun GameTestScope.setUp(mining: Int, at: CoordGrid = LADDER.translate(0, -1)) {
        allocZoneCollision(at)
        allocZoneCollision(LADDER.translate(0, 3))
        player.teleport(at)
        player.setBaseLevel(stats.mining, mining)
        player.setCurrentLevel(stats.mining, mining)
        advance(ticks = 1)
    }

    private fun GameTestScope.setFlags(types: TypeListMap, flags: Int) {
        val varp = types.varps.values.first { it.internalName == "motherlode_flags" }
        VarPlayerIntMapSetter.set(player, varp, flags)
    }

    private companion object {
        const val FLAG_UPPER = 2
        const val FLAG_HOPPER = 4
        /** Wiki map pins. */
        val LADDER = CoordGrid(3755, 5673, 0)
        val UPPER_HOPPER = CoordGrid(3755, 5677, 0)
    }
}
