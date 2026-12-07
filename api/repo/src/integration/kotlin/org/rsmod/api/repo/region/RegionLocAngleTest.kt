package org.rsmod.api.repo.region

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.map.zone.ZoneKey

/**
 * Ryan's POH finds (2026-12-07: windows stick out of the wall, costume room and workshop furniture
 * faces the wrong way): `findAll` gave a rotated zone's map locs their unrotated angle, and every
 * `LocRepository.change` (the house's window and furniture swaps) respawned them that way. A map
 * loc's angle must turn with its zone in all four rotations, matching `findType`, and survive a
 * change.
 */
class RegionLocAngleTest {
    class Deps @Inject constructor(val locs: LocRegistry, val locRepo: LocRepository)

    @Test
    fun GameTestState.`map locs in rotated region zones keep the zone's turn`() =
        runInjectedGameTest(Deps::class) { deps ->
            val normal = ZoneKey(NORMAL_ZONE_X, NORMAL_ZONE_Z, 0)
            val tile = normal.toCoords().translate(LOCAL_X, LOCAL_Z)
            allocZoneCollision(tile)
            val window = cacheTypes.locs.types.values.first { it.internalName == WINDOW }
            val swapped = cacheTypes.locs.types.values.first { it.internalName == SWAPPED }
            placeMapLoc(tile, window, LocShape.WallStraight, LocAngle.West)
            val template =
                RegionTemplate.create {
                    this[0, 0, 0] = normal
                    this[1, 0, 0] = normal.rotate90()
                    this[2, 0, 0] = normal.rotate180()
                    this[3, 0, 0] = normal.rotate270()
                }
            val region = createRegion(template)
            for (rotation in 0..3) {
                val zoneBase = region.southWest.translate(rotation * 8, 0)
                val expected = LocAngle.West.turn(rotation).id
                val found =
                    findLocs(zoneBase).singleOrNull { it.id == window.id }
                        ?: error("rotation $rotation: no window in ${ZoneKey.from(zoneBase)}")
                assertEquals(expected, found.angleId) { "rotation $rotation: findAll angle" }
                val exact = deps.locs.findType(found.coords, window.id)
                assertEquals(expected, exact?.angleId) { "rotation $rotation: findType angle" }
                // del of a findAll result works in every rotation (hotspots and doors outside
                // building mode), then the map loc comes back for the change below.
                check(deps.locRepo.del(found, Int.MAX_VALUE)) { "rotation $rotation: del refused" }
                check(findLocs(zoneBase).none { it.id == window.id }) {
                    "rotation $rotation: window not deleted"
                }
                deps.locRepo.add(found, Int.MAX_VALUE)
                deps.locRepo.change(found, swapped, Int.MAX_VALUE)
                val changed =
                    findLocs(zoneBase).singleOrNull {
                        it.id == swapped.id && it.coords == found.coords
                    }
                assertEquals(expected, changed?.angleId) {
                    "rotation $rotation: angle after change"
                }
            }
        }

    private companion object {
        const val NORMAL_ZONE_X = 400
        const val NORMAL_ZONE_Z = 400
        const val LOCAL_X = 2
        const val LOCAL_Z = 3
        const val WINDOW = "poh_dynamic_window"
        const val SWAPPED = "village_wall_window"
    }
}
