package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie
import org.rsmod.content.quests.eyesofglouphrie.EyesOfGlouphrie.Companion.EYES_OF_GLOUPHRIE
import org.rsmod.content.quests.framework.QuestCompletionVarsScript
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocInfo
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Brimstail's crystal bridge on the real map (rsmod-backlog#1305). The singing bowl stands on an island in a rift; the
 * bridge to it appears when the quest is done (OSRS Wiki "Crystal bridge"; varbit eyeglo_crystal_bridge, the bridge
 * multilocs' var). After the quest a player crosses it ("Walk-across") and grows the reward seed into a crystal saw at
 * the bowl (Western Provinces Medium). Every click here is on the real objects from where the player stands.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EyesOfGlouphrieCrystalBridgeTest {
    /** A save that finished the quest before the bridge was set: the login raises it (QuestCompletionVarsScript). */
    @Test
    fun GameTestState.`after the quest the bridge leads to the bowl and the seed becomes a saw`() =
        bridge {
            forceState(EyesOfGlouphrie.COMPLETE)
            relogHere(restart = false)
            expectVarbit("eyeglo_crystal_bridge", 1)
        }

    /** During the quest there is no bridge: the click does nothing and the player stays on the cave's side. */
    @Test
    fun GameTestState.`during the quest there is no bridge`() =
        runReal {
            forceState(EyesOfGlouphrie.KING_TOLD)
            standAt(BRIMSTAIL, teleport = true)
            expectVarbit("eyeglo_crystal_bridge", 0)
            server("Walk-across on the real bridge") { player -> clickBridge(player) }
            idle(TICKS)
            server("still on the cave's side of the rift") {
                check(it.coords.x !in ISLAND_X || it.coords.z !in ISLAND_Z) { "on the island at ${it.coords}" }
            }
        }

    private fun GameTestState.bridge(done: PlaythroughBuilder.() -> Unit) =
        runReal {
            done()
            give("crystal_seed_old_small")
            standAt(BRIMSTAIL, teleport = true)
            server("Walk-across on the real bridge") { player -> clickBridge(player) }
            idle(TICKS)
            server("on the island, on open floor") {
                check(it.coords.x in ISLAND_X && it.coords.z in ISLAND_Z) { "at ${it.coords}; ${describeBridges()}" }
                checkFloor(it.coords)
            }
            server("Sing-crystal on the real bowl") { player ->
                val bowl = realLoc("eyeglo_singing_bowl") { it.coords == BOWL }
                with(scope) { player.opLoc3(bowl) }
            }
            idle(TICKS)
            expectCarrying("eyeglo_crystal_saw")
            expectNotCarrying("crystal_seed_old_small")
            server("Walk-across back") { player -> clickBridge(player) }
            idle(TICKS)
            server("back on the cave's side, on open floor") {
                check(it.coords.x !in ISLAND_X || it.coords.z !in ISLAND_Z) { "still on the island at ${it.coords}" }
                checkFloor(it.coords)
            }
        }

    /** The real ground at [at] lets a player stand there (the map's own collision, copied in). */
    private fun checkFloor(at: CoordGrid) {
        val flags = GameTestScope::class.java.getDeclaredField("collision").apply { isAccessible = true }.get(scope) as CollisionFlagMap
        val blocked = flags[at.x, at.z, at.level] and (CollisionFlag.GROUND_DECOR or CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)
        check(blocked == 0) { "standing on a blocked tile $at (flags ${flags[at.x, at.z, at.level]})" }
    }

    private lateinit var scope: GameTestScope
    private lateinit var mapLocs: List<LocInfo>

    private fun clickBridge(player: org.rsmod.game.entity.Player) {
        val names = setOf("eyeglo_brimstails_bridge_multiloc_north", "eyeglo_brimstails_bridge_multiloc_south")
        val ids = names.map { PlaythroughNames.loc(it) }.toSet()
        val nearest =
            checkNotNull(mapLocs.filter { it.id in ids }.minByOrNull { it.coords.chebyshevDistance(player.coords) }) {
                "SETUP: no real crystal bridge near ${player.coords}"
            }
        with(scope) { player.opLoc1(BoundLocInfo(nearest, scope.locTypes[nearest])) }
    }

    private fun realLoc(name: String, where: (LocInfo) -> Boolean): BoundLocInfo {
        val id = PlaythroughNames.loc(name)
        val found = checkNotNull(mapLocs.firstOrNull { it.id == id && where(it) }) { "SETUP: no real $name" }
        return BoundLocInfo(found, scope.locTypes[found])
    }

    private fun describeBridges(): String =
        mapLocs
            .filter { scope.locTypes[it].internalName.orEmpty().startsWith("eyeglo_brimstails_bridge") }
            .joinToString { "${scope.locTypes[it].internalName} at ${it.coords} shape ${it.shape} angle ${it.angle}" }

    private fun GameTestState.runReal(steps: PlaythroughBuilder.() -> Unit) {
        val ground = checkNotNull(realCollision()) { "no real map" }
        val real = checkNotNull(realMapLocs()) { "no real objects" }
        val locs = ArrayList<LocInfo>()
        for (x in X step 8) for (z in Z step 8) locs += real.findAll(ZoneKey.from(CoordGrid(x, z, 0))).toList()
        mapLocs = locs.distinct()
        runPlaythrough(playthrough(EYES_OF_GLOUPHRIE, EyesOfGlouphrie::class, QuestCompletionVarsScript::class) { steps() }) {
            scope = this
            for (loc in mapLocs) placeMapLoc(loc.coords, locTypes[loc], loc.shape, loc.angle)
            // Last, so the ground is exactly the real one whatever placing the objects did to it.
            val flags = GameTestScope::class.java.getDeclaredField("collision").apply { isAccessible = true }.get(this) as CollisionFlagMap
            for (x in X) for (z in Z) {
                if (!ground.isZoneAllocated(x, z, 0)) continue
                flags.allocateIfAbsent(x, z, 0)
                flags[x, z, 0] = ground[x, z, 0]
            }
        }
    }

    private companion object {
        val BOWL = CoordGrid(2388, 9813, 0)
        val BRIMSTAIL = CoordGrid(2409, 9816, 0)
        val X = 2376..2423
        val Z = 9800..9831
        val ISLAND_X = 2386..2390
        val ISLAND_Z = 9810..9816

        /** Enough for the walk round the rift. */
        const val TICKS = 40
    }
}
