package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.crabquest.CrabQuest
import org.rsmod.content.quests.crabquest.CrabQuest.Companion.CRAB_QUEST
import org.rsmod.game.obj.Obj
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Crab Quest's shells and fishing net, picked up as a client does it: the real island's ground and objects are loaded
 * first, then each "Take" goes through the server's own click handler from where the player stands, and the player walks.
 * Three of the seven shells lay in the sea (rsmod-backlog#1296).
 */
@Execution(ExecutionMode.SAME_THREAD)
class CrabShellsTest {
    @Test
    fun GameTestState.`every shell and the net can be picked up on foot, also right after a relog`() {
        lateinit var scope: GameTestScope
        var owner: Long? = null
        runOnIsland({ scope = it }) {
            canStart()
            // The first login of a test player has another owner number than every later one (rsmod-backlog#1292),
            // and the shells belong to that number. Live it never changes, so log in again before they are dropped.
            relog()
            server("who owns the drops") { owner = checkNotNull(it.observerUUID) { "no owner number" } }
            locOp("crab_bottle_multi", "Drink", near = BOTTLE, options = listOf("Yes."), expectDialogue = true)
            expectState(CrabQuest.STARTED)
            talk("crab_maincrab", at = MAIN_CRAB)
            expectState(CrabQuest.SHELLS)
            for (obj in SHELLS.take(3)) take(obj) { scope }
            relog()
            server("still the same owner") { check(it.observerUUID == owner) { "owner $owner became ${it.observerUUID}" } }
            for (obj in SHELLS.drop(3) + BAD_SHELLS + "big_net") take(obj) { scope }
            talk("crab_maincrab", at = MAIN_CRAB)
            expectState(CrabQuest.INSTRUMENT)
            for (shell in 1..7) expectVarbit("crab_seashell_$shell", 1)
        }
    }

    /** A save from before the fix: at the shells, one handed in, nothing left on the ground. */
    @Test
    fun GameTestState.`a save at the shells gets the missing ones back by drinking again`() {
        lateinit var scope: GameTestScope
        runOnIsland({ scope = it }) {
            canStart()
            setVarbit("crab_seashell_1", 1)
            forceState(CrabQuest.SHELLS)
            // A real save has the quest's copy of its state too.
            setVarbit("crab_main_temp", CrabQuest.SHELLS)
            relog()
            server("nothing lies on the island") {
                val left = (SHELLS + BAD_SHELLS).filter { scope.onIsland(it) != null }
                check(left.isEmpty()) { "SETUP: already there: $left" }
            }
            locOp("crab_bottle_multi", "Drink", near = BOTTLE, expectDialogue = true)
            server("not the shell he has") { check(scope.onIsland(SHELLS[0]) == null) { "${SHELLS[0]} was dropped again" } }
            for (obj in SHELLS.drop(1)) take(obj) { scope }
            talk("crab_maincrab", at = MAIN_CRAB)
            expectState(CrabQuest.INSTRUMENT)
            for (shell in 1..7) expectVarbit("crab_seashell_$shell", 1)
        }
    }

    private fun GameTestState.runOnIsland(scope: (GameTestScope) -> Unit, steps: PlaythroughBuilder.() -> Unit) {
        val real = checkNotNull(realCollision()) { "no real map loaded" }
        val locs = checkNotNull(realMapLocs()) { "no real objects loaded" }
        runPlaythrough(playthrough(CRAB_QUEST, CrabQuest::class) { steps() }) {
            scope(this)
            loadIsland(real, locs)
        }
    }

    private fun PlaythroughBuilder.canStart() {
        setLevel("sailing", 40)
        setLevel("fishing", 30)
        setVarbit("sailing_intro", 50)
    }

    /** Clicks "Take" on [name] from wherever the player stands, and fails if it isn't in the inventory after the walk. */
    private fun PlaythroughBuilder.take(name: String, scope: () -> GameTestScope) {
        val id = PlaythroughNames.obj(name)
        var where = ""
        server("take $name") { player ->
            val obj = checkNotNull(scope().onIsland(name)) { "$name does not lie on the island" }
            where = "${obj.coords}, clicked from ${player.coords}"
            with(scope()) { player.opObj3(obj) }
        }
        idle(WALK_TICKS)
        server("took $name") { player ->
            check(player.inv.any { it?.id == id }) { "$name at $where: not picked up, the player ended at ${player.coords}" }
        }
    }

    private fun GameTestScope.onIsland(name: String): Obj? {
        val id = PlaythroughNames.obj(name)
        return ISLAND_X.firstNotNullOfOrNull { x ->
            ISLAND_Z.firstNotNullOfOrNull { z -> objRepo.findAll(CoordGrid(x, z, 0)).firstOrNull { it.type == id } }
        }
    }

    /** Puts the real map's objects and ground into the test world, as the live server has them from boot. */
    private fun GameTestScope.loadIsland(real: CollisionFlagMap, locs: LocRegistry) {
        val flags = GameTestScope::class.java.getDeclaredField("collision").apply { isAccessible = true }.get(this) as CollisionFlagMap
        for (x in ISLAND_X step 8) for (z in ISLAND_Z step 8) {
            for (loc in locs.findAll(ZoneKey.from(CoordGrid(x, z, 0))).toList()) placeMapLoc(loc.coords, locTypes[loc], loc.shape, loc.angle)
        }
        // Last, so the ground is exactly the real one whatever placing the objects did to it.
        for (x in ISLAND_X) for (z in ISLAND_Z) {
            if (!real.isZoneAllocated(x, z, 0)) continue
            flags.allocateIfAbsent(x, z, 0)
            flags[x, z, 0] = real[x, z, 0]
        }
    }

    private companion object {
        val SHELLS = (1..7).map { "crab_shell_$it" }
        val BAD_SHELLS = listOf("crab_shell_bad1", "crab_shell_bad2")
        val BOTTLE = CoordGrid(3055, 2638, 0)
        val MAIN_CRAB = CoordGrid(3056, 2638, 0)
        val ISLAND_X = 3024..3071
        val ISLAND_Z = 2616..2671

        /** The longest walk between two of them is about 50 tiles. */
        const val WALK_TICKS = 60
    }
}
