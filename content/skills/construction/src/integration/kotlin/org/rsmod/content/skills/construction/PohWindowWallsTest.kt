package org.rsmod.content.skills.construction

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.runes.combo.ComboRuneRepository
import org.rsmod.api.spells.runes.compact.CompactRuneRepository
import org.rsmod.api.spells.runes.fake.FakeRuneRepository
import org.rsmod.api.spells.runes.staves.StaffSubstituteRepository
import org.rsmod.api.spells.runes.subs.RuneSubstituteRepository
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneRepository
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.loc.LocLayer
import org.rsmod.game.loc.LocShape
import org.rsmod.game.region.zone.RegionZoneCopy
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.varp.VarpType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * Backlog theryanct/rsmod-backlog#25 (Ryan, b144: "window wall sections render ghostly"). The
 * cache's room templates put `poh_dynamic_window` (13830, a placeholder "Window") on every window
 * wall tile of every style's copy; the house swaps it for the style's own window loc
 * ([PohHouse.Style.window], b146) and keeps the placement's wall shape and its angle turned with
 * the room (findAll angle fix, b163). The template placements are read from the booted map (the
 * cache's map, not a copy in this test): each style's parlour zone has 8 window tiles (the
 * Wilderness theme's ruined walls only 4), each one wall loc, shape 0 (WallStraight), nothing
 * else on the wall layer (template scan of the rev 243 cache,
 * tools/construction/poh_template_scan.json).
 *
 * One house per style: a garden and four parlours turned 0-3 quarter turns. In every parlour each
 * template window is, at its turned tile, exactly one wall-layer loc: the style's window, the
 * template's shape, the template's angle + the room's turn. No placeholder is left.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PohWindowWallsTest {
    class Deps @Inject constructor(val regions: RegionRegistry)

    @Test
    fun GameTestState.`every style's windows match the template placements in all four turns`() {
        val mapLocs = realMapLocs()
        val placeholder = locType(PLACEHOLDER)
        val portalType = locType("poh_rimmington_portal")
        val layoutVarps =
            (1..LAYOUT_VARPS_USED).map { n ->
                cacheTypes.varps.values.first { it.internalName == "poh_layout_$n" }
            }
        runInjectedGameTest(Deps::class, SpellModule, Construction::class) { deps ->
            val templates = PohHouse.STYLES.associateWith { parlourZone(it) }
            for (style in PohHouse.STYLES) {
                copyZone(mapLocs, parlourZone(style))
                copyZone(mapLocs, ZoneKey(GARDEN_X + style.dx, GARDEN_Z, style.plane))
            }
            copyZone(mapLocs, VOID)
            for (style in PohHouse.STYLES) {
                val template = templates.getValue(style)
                val windows = mapLocs.findAll(template).filter { it.id == placeholder.id }.toList()
                val expected = if (style.door == "deadman") RUINED_WINDOWS else TEMPLATE_WINDOWS
                assertEquals(expected, windows.size) {
                    "${style.label}: template $template has ${windows.size} poh_dynamic_window"
                }
                val window = locType(style.window)
                stand()
                setLayout(layoutVarps)
                PohHouse.setStyle(player, style)
                enter(portalType)
                val region =
                    checkNotNull(deps.regions[player.coords]) {
                        "${style.label}: not in a house (${player.coords})"
                    }
                val parlours =
                    region.toZoneList().mapNotNull { zone ->
                        val copy = deps.regions[zone]
                        if (copy == RegionZoneCopy.NULL || copy.normalZone() != template) null
                        else zone to copy.rotation
                    }
                assertEquals(PARLOUR_TURNS.sorted(), parlours.map { it.second }.sorted()) {
                    "${style.label}: parlour turns in the region ${parlours.map { it.second }}"
                }
                for ((zone, turn) in parlours) {
                    val base = zone.toCoords()
                    val locs = findLocs(base).toList()
                    assertTrue(locs.none { it.id == placeholder.id }) {
                        "${style.label} turn $turn: poh_dynamic_window left in $zone"
                    }
                    for (placed in windows) {
                        val lx = placed.coords.x and 7
                        val lz = placed.coords.z and 7
                        val at =
                            when (turn) {
                                1 -> base.translate(lz, 7 - lx)
                                2 -> base.translate(7 - lx, 7 - lz)
                                3 -> base.translate(7 - lz, lx)
                                else -> base.translate(lx, lz)
                            }
                        val wall = locs.filter { it.coords == at && it.layer == LocLayer.Wall.id }
                        val where = "${style.label} turn $turn: template ($lx,$lz) -> $at"
                        assertEquals(1, wall.size) { "$where: wall-layer locs $wall" }
                        val loc = wall.single()
                        assertEquals(window.id, loc.id) { "$where: loc ${loc.id}, not the window" }
                        assertEquals(LocShape.WallStraight, placed.shape) { "$where: template" }
                        assertEquals(placed.shapeId, loc.shapeId) { "$where: shape" }
                        assertEquals((placed.angleId + turn) and 3, loc.angleId) { "$where: angle" }
                    }
                }
            }
        }
    }

    private fun GameTestState.realMapLocs(): LocRegistry {
        var registry: LocRegistry? = null
        runAdvancedGameTest { advanced -> registry = advanced.readOnly.locRegistry }
        return checkNotNull(registry) { "no booted map loc registry" }
    }

    private fun GameTestState.locType(name: String): UnpackedLocType =
        cacheTypes.locs.types.values.first { it.internalName == name }

    /** Copies [zone]'s map locs from the booted map into the test world (empty map). */
    private fun GameTestScope.copyZone(mapLocs: LocRegistry, zone: ZoneKey) {
        val base = zone.toCoords()
        allocZoneCollision(base)
        val present = findLocs(base).map { it.coords to it.layer }.toHashSet()
        for (loc in mapLocs.findAll(zone)) {
            if (!present.add(loc.coords to loc.layer)) continue
            val type = locTypes.types[loc.id] ?: continue
            placeMapLoc(loc.coords, type, loc.shape, loc.angle)
        }
    }

    /**
     * A garden (entrance, slot 0) with parlours west, north, east and south of it, turned 0-3
     * quarter turns. Saved slot bits (ConstructionConfigs ROOM_SLOT_BITS, Construction.setSlot): x,
     * z << 4, room id << 8, turn << 13; two slots per poh_layout varp. Room ids from
     * ConstructionData's saved ids (garden 1, parlour 2).
     */
    private fun GameTestScope.setLayout(varps: List<VarpType>) {
        val slots =
            listOf(slot(START_X, START_Z, GARDEN_ID, 0)) +
                PARLOUR_SPOTS.zip(PARLOUR_TURNS).map { (spot, turn) ->
                    slot(spot.first, spot.second, PARLOUR_ID, turn)
                }
        for ((n, varp) in varps.withIndex()) {
            val low = slots.getOrElse(n * 2) { 0 }
            val high = slots.getOrElse(n * 2 + 1) { 0 }
            VarPlayerIntMapSetter.set(player, varp, low or (high shl SLOT_BITS))
        }
    }

    private fun slot(x: Int, z: Int, room: Int, turn: Int): Int =
        x or (z shl 4) or (room shl 8) or (turn shl 13)

    private fun GameTestScope.stand() {
        allocZoneCollision(START)
        player.teleport(START)
        advance(ticks = 1)
    }

    private fun GameTestScope.enter(type: UnpackedLocType) {
        val loc = placeMapLoc(START.translate(2, 0), type)
        when (type.op.indexOfFirst { it.equals("Enter", ignoreCase = true) } + 1) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            else -> player.opLoc5(loc)
        }
        advance(ticks = 4)
    }

    private object SpellModule : AbstractModule() {
        override fun configure() {
            install(MagicSpellModule())
            bind(ComboRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(CompactRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(FakeRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(RuneSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(StaffSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(UnlimitedRuneRepository::class.java).`in`(Scopes.SINGLETON)
        }
    }

    private companion object {
        const val PLACEHOLDER = "poh_dynamic_window"

        /** poh_dynamic_window placements in a parlour template (rev 243 cache map scan). */
        const val TEMPLATE_WINDOWS = 8

        /** The Wilderness theme's (cache deadman set) parlour: 0,2 2,0 2,7 and 5,0 only. */
        const val RUINED_WINDOWS = 4

        /** poh_rooms.tsv basic-wood template zones: parlour 232,887; garden 232,881. */
        const val PARLOUR_X = 232
        const val PARLOUR_Z = 887
        const val GARDEN_X = 232
        const val GARDEN_Z = 881

        /** PohTemplates.void: the black zone around the house. */
        val VOID = ZoneKey(236, 881, 0)

        /** ConstructionData saved room ids. */
        const val GARDEN_ID = 1
        const val PARLOUR_ID = 2

        /** PohTemplates.START_X / START_Z: the garden's grid slot. */
        const val START_X = 4
        const val START_Z = 4

        val PARLOUR_SPOTS = listOf(3 to 4, 4 to 5, 5 to 4, 4 to 3)
        val PARLOUR_TURNS = listOf(0, 1, 2, 3)

        /** Five slots in poh_layout_1..3 (15 bits each). */
        const val LAYOUT_VARPS_USED = 3
        const val SLOT_BITS = 15

        val START = CoordGrid(0, 50, 50, 10, 10)

        fun parlourZone(style: PohHouse.Style): ZoneKey =
            ZoneKey(PARLOUR_X + style.dx, PARLOUR_Z, style.plane)
    }
}
