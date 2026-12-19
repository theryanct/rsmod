package org.rsmod.content.skills.construction

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import net.rsprot.protocol.game.outgoing.misc.player.RunClientScript
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.net.rsprot.handlers.ResumePauseButtonHandler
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
import org.rsmod.content.skills.construction.Construction
import org.rsmod.content.skills.construction.PohHouse
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * A house's room templates come from its style's copy (PohHouse.STYLES): some hotspot locs differ
 * per style (the chapel's window space poh_chapelwindow_hotspot_<style>, the throne room's floor
 * space poh_throne_room_3_<style>). Build was bound only on the basic wood (Rimmington) ids, so in
 * any other style those spaces couldn't be built (op_coverage C1). The garden's tree and plant
 * spaces had no build options in any style.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PohStyleHotspotsTest {
    class Deps
    @Inject
    constructor(
        val resume: ResumePauseButtonHandler,
        val regions: RegionRegistry,
        val collision: CollisionFlagMap,
    )

    /** Every offered style's own window and throne-room spaces are spots with something to build. */
    @Test
    fun `every house style's own hotspots have spot rows`() {
        val rows = tsvRows()
        val spots = rows.filter { it[0] == "spot" }.map { it[1] to it[2] }.toSet()
        val windows = rows.filter { it[0] == "option" && it[1] == "chapel" && it[2] == "3" }
        val shutters = windows.firstOrNull { it[4] == "Shuttered window" }
        assertTrue(shutters != null) { "no chapel window options: $windows" }
        for (style in PohHouse.STYLES) {
            val door = style.door
            assertTrue("chapel" to "poh_chapelwindow_hotspot_$door" in spots) {
                "${style.label}: no chapel window spot poh_chapelwindow_hotspot_$door"
            }
            val floorLoc = "poh_throne_room_3_${THRONE_FLOOR[door] ?: door}"
            assertTrue("throne" to floorLoc in spots) { "${style.label}: no throne room spot $floorLoc" }
            // Floor space: the cage group (1), not the wall crests (2).
            val floor = rows.filter { it[0] == "spot" && it[1] == "throne" && it[2] == floorLoc }
            assertTrue(floor.isNotEmpty() && floor.all { it[3] == "1" }) {
                "${style.label}: throne floor space rows $floor, expected group 1"
            }
            // Wiki "Shuttered window": the style's own built loc.
            assertTrue("_$door=poh_${door}_window_shutters" in shutters!![10].split(';')) {
                "${style.label}: shuttered window locs ${shutters[10]}"
            }
        }
        // The window group came after the chapel's saved bits: it must be laid out last.
        assertTrue(rows.any { it == listOf("late", "chapel", "3") }) { "chapel window group not late" }
    }

    /**
     * In a Basic stone house (the lumbridge templates, plane 1) whose chapel has a Zamorak symbol:
     * Build on the chapel's own window space builds that style's decorative window in Zamorak's
     * version (Wiki "Chapel": the icon picks the god, its windows show it; "Decorative window":
     * level 69, 8 molten glass), and the garden's Big Tree space builds a tree ("Big Tree space":
     * Tree, level 5, a bagged tree, 31 Construction and 31 Farming xp).
     */
    @Test
    fun GameTestState.`a basic stone house builds its own zamorak chapel window and a garden tree`() =
        inHouse(room = CHAPEL, furniture = ZAMORAK_SYMBOL) { deps, roomSw, contents ->
            // The chapel's window space: the lumbridge style's own hotspot loc.
            val windowTile = roomSw(4, 5).translate(WINDOW.first, WINDOW.second)
            val window = find(windowTile, "poh_chapelwindow_hotspot_lumbridge")
            give(listOf("hammer" to 1, "poh_saw" to 1, "molten_glass" to 8))
            stand(windowTile)
            player.opLoc5(window)
            advance(ticks = 2)
            // Menu: Shuttered window, Decorative window, Stained glass.
            resumeFurniture(deps, contents, slot = 2)
            advance(ticks = 4)
            assertTrue(findOrNull(windowTile, "poh_lumbridge_window_zamorak") != null) {
                "no lumbridge zamorak decorative window at $windowTile ${messages()}"
            }

            // The garden's Big Tree space (the same loc in every style).
            val treeTile = roomSw(4, 4).translate(BIG_TREE.first, BIG_TREE.second)
            val space = find(treeTile, "poh_crude_garden_2")
            val farming = player.statMap.getFineXP(stats.farming)
            stand(treeTile.translate(2, 0))
            // Wiki "Bagged plant 1": planting needs a filled watering can. Without one: refused.
            give(listOf("hammer" to 1, "poh_saw" to 1, "poh_sapling_tree_1" to 1, "watering_can_0" to 1))
            player.opLoc5(space)
            advance(ticks = 2)
            resumeFurniture(deps, contents, slot = 1)
            advance(ticks = 4)
            assertTrue(findOrNull(treeTile, "poh_big_tree1_4") == null) { "a tree planted without a filled can" }
            assertTrue(player.inv.objs.any { it?.id == obj("poh_sapling_tree_1") }) { "the bagged tree was used up" }
            give(listOf("hammer" to 1, "poh_saw" to 1, "poh_sapling_tree_1" to 1, "watering_can_8" to 1))
            player.opLoc5(space)
            advance(ticks = 2)
            resumeFurniture(deps, contents, slot = 1)
            advance(ticks = 4)
            assertTrue(findOrNull(treeTile, "poh_big_tree1_4") != null) {
                "no tree at $treeTile ${messages()}"
            }
            // The Wiki doesn't say a dose is used: the can stays full.
            assertTrue(player.inv.objs.any { it?.id == obj("watering_can_8") }) { "the watering can was emptied" }
            assertTrue(player.statMap.getFineXP(stats.farming) > farming) { "no Farming xp for the tree" }
        }

    /**
     * Wiki "Formal garden" Big plant footnote: "A watering can with at least 1 dose is required for
     * placing bagged plants"; "Bagged sunflower": level 66, planted in the formal garden. The Big
     * plant 1 space (poh_posh_garden_2) refuses a Sunflower without a filled can, builds it with one.
     */
    @Test
    fun GameTestState.`a formal garden sunflower needs a filled watering can`() =
        plantsWithCan(FORMAL, "poh_posh_garden_2", SUNFLOWER, "poh_sapling_flowera1", "poh_flowera1_big")

    /**
     * Wiki "Superior garden" Topiary footnote: "A watering can with at least 1 dose is required.";
     * "Topiary bush": level 65, a bagged topiary hedge. The topiary space refuses it without a
     * filled can, builds it with one.
     */
    @Test
    fun GameTestState.`a superior garden topiary bush needs a filled watering can`() =
        plantsWithCan(SUPERIOR, "poh_superior_garden_hotspot_topiary", TOPIARY, "poh_sapling_hedge4", "poh_topiary_null")

    /** Build menu slot 1 on [spot] at room tile [at]: refused with an empty can, built with a full one. */
    private fun GameTestState.plantsWithCan(room: Int, spot: String, at: Pair<Int, Int>, bagged: String, built: String) =
        inHouse(room = room) { deps, roomSw, contents ->
            val tile = roomSw(4, 5).translate(at.first, at.second)
            val space = find(tile, spot)
            stand(tile.translate(2, 0))
            give(listOf("hammer" to 1, "poh_saw" to 1, bagged to 1, "watering_can_0" to 1))
            player.opLoc5(space)
            advance(ticks = 2)
            resumeFurniture(deps, contents, slot = 1)
            advance(ticks = 4)
            assertTrue(findOrNull(tile, built) == null) { "$built built without a filled can" }
            assertTrue(player.inv.objs.any { it?.id == obj(bagged) }) { "the $bagged was used up" }
            give(listOf("hammer" to 1, "poh_saw" to 1, bagged to 1, "watering_can_8" to 1))
            stand(tile.translate(2, 0))
            player.opLoc5(find(tile, spot))
            advance(ticks = 2)
            resumeFurniture(deps, contents, slot = 1)
            advance(ticks = 4)
            assertTrue(findOrNull(tile, built) != null) { "no $built at $tile ${messages()}" }
            assertTrue(player.inv.objs.none { it?.id == obj(bagged) }) { "the $bagged wasn't used" }
        }

    /**
     * Cosy cabin (unlocked by default, Ryan 12-13; the cache's xmas2020 templates, dx 16 plane 1):
     * its chapel's own window space (poh_chapelwindow_hotspot_xmas2020) builds its decorative
     * window in the icon's (Zamorak's) version, poh_xmas2020_window_zamorak.
     */
    @Test
    fun GameTestState.`a cosy cabin house builds its own zamorak chapel window`() =
        inHouse(room = CHAPEL, furniture = ZAMORAK_SYMBOL, door = "xmas2020") { deps, roomSw, contents ->
            val windowTile = roomSw(4, 5).translate(WINDOW.first, WINDOW.second)
            val window = find(windowTile, "poh_chapelwindow_hotspot_xmas2020")
            give(listOf("hammer" to 1, "poh_saw" to 1, "molten_glass" to 8))
            stand(windowTile)
            player.opLoc5(window)
            advance(ticks = 2)
            // Menu: Shuttered window, Decorative window, Stained glass.
            resumeFurniture(deps, contents, slot = 2)
            advance(ticks = 4)
            assertTrue(findOrNull(windowTile, "poh_xmas2020_window_zamorak") != null) {
                "no xmas2020 zamorak decorative window at $windowTile ${messages()}"
            }
        }

    /**
     * The throne room's poh_throne_room_3_<style> locs are its Floor space (Wiki "Floor space": ids
     * 15427-15432, options Floor decoration / Steel cage / Trapdoor / magic cages = the cache's
     * throneroom_cage_hotspot), not the wall crest group: an oak decoration built on the
     * Decoration space (poh_throne_room_3_q) leaves the floor unbuilt, and Build on the floor space
     * offers Floor decoration (not crests) and builds poh_floordecor_<style> (Wiki "Floor
     * decoration": level 61, 5 mahogany planks) on its four tiles.
     */
    @Test
    fun GameTestState.`a throne room floor space builds floor decoration, not crests`() = throneCrest("lumbridge")

    /** As above in a basic wood (Rimmington) house, whose floor space was grouped with the crests. */
    @Test
    fun GameTestState.`a basic wood throne room floor space builds floor decoration, not crests`() =
        throneCrest("rimmington")

    private fun GameTestState.throneCrest(door: String) =
        inHouse(room = THRONE, door = door) { deps, roomSw, contents ->
            val crestTile = roomSw(4, 5).translate(CREST.first, CREST.second)
            val crest = find(crestTile, "poh_throne_room_3_q")
            give(listOf("hammer" to 1, "poh_saw" to 1, "plank_oak" to 2))
            stand(crestTile)
            player.opLoc5(crest)
            advance(ticks = 2)
            resumeFurniture(deps, contents, slot = 1)
            advance(ticks = 4)
            assertTrue(findOrNull(crestTile, "poh_decor_oak_saradomin") != null) {
                "no oak decoration at $crestTile ${messages()}"
            }
            for ((x, z) in FLOOR) {
                val tile = roomSw(4, 5).translate(x, z)
                assertTrue(findOrNull(tile, "poh_decor_oak_saradomin") == null) { "a crest on the floor at $tile" }
                assertTrue(findOrNull(tile, "poh_throne_room_3_$door") != null) { "floor space gone at $tile" }
            }
            // Build on the floor space: the menu lists Floor decoration, no crest.
            val floorTile = roomSw(4, 5).translate(FLOOR[0].first, FLOOR[0].second)
            val floor = find(floorTile, "poh_throne_room_3_$door")
            give(listOf("hammer" to 1, "poh_saw" to 1, "plank_mahogany" to 5))
            stand(floorTile.translate(-1, 0))
            client.clearOutgoing()
            player.opLoc5(floor)
            val sent = client.filterIsInstance<RunClientScript>().toMutableList()
            repeat(2) {
                advance(ticks = 1)
                sent += client.filterIsInstance<RunClientScript>()
            }
            val entries = sent.filter { it.id == FURNITURE_ENTRY_SCRIPT }.map { (it.values[4] as String).substringBefore('|') }
            assertTrue(entries.firstOrNull() == "Floor decoration" && "Oak decoration" !in entries) {
                "floor space menu $entries ${messages()}"
            }
            resumeFurniture(deps, contents, slot = 1)
            advance(ticks = 4)
            for ((x, z) in FLOOR) {
                val tile = roomSw(4, 5).translate(x, z)
                assertTrue(findOrNull(tile, "poh_floordecor_$door") != null) { "no floor decoration at $tile ${messages()}" }
            }
        }

    /**
     * A house of style [door] (default Basic stone) in building mode: garden (4,4) and parlour (5,4) as a new house has them,
     * [room] north of the garden (slot 2) with furniture varp [furniture].
     */
    private fun GameTestState.inHouse(
        room: Int,
        furniture: Int = 0,
        door: String = "lumbridge",
        body: GameTestScope.(Deps, (Int, Int) -> CoordGrid, ComponentType) -> Unit,
    ) {
        val mapLocs = realMapLocs()
        val real = realCollision()
        runInjectedGameTest(Deps::class, SpellModule, Construction::class) { deps ->
            val style = PohHouse.STYLES.single { it.door == door }
            for (x in TEMPLATE_X) {
                for (z in TEMPLATE_Z) {
                    for (plane in setOf(0, style.plane)) {
                        loadZone(deps, mapLocs, real, ZoneKey(x + style.dx, z, plane))
                    }
                }
            }
            for (stat in listOf(stats.construction, stats.farming)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            PohHouse.setStyle(player, style)
            fun varp(name: String) = cacheTypes.varps.values.first { it.internalName == name }
            val layout1 = slot(4, 4, GARDEN) or (slot(5, 4, PARLOUR) shl SLOT_BITS)
            VarPlayerIntMapSetter.set(player, varp("poh_layout_1"), layout1)
            VarPlayerIntMapSetter.set(player, varp("poh_layout_2"), slot(4, 5, room))
            VarPlayerIntMapSetter.set(player, varp("poh_room_furniture_3"), furniture)
            val contents =
                cacheTypes.components.values.first {
                    it.internalName == "poh_furniture_creation:contents"
                }
            enterBuildMode()
            val sw = deps.regions[player.coords]?.southWest ?: error("not in a house: ${player.coords}")
            this.body(deps, { x, z -> sw.translate(x * 8, z * 8, GROUND_PLANE - sw.level) }, contents)
        }
    }

    private fun tsvRows(): List<List<String>> =
        checkNotNull(PohStyleHotspotsTest::class.java.getResourceAsStream("poh_rooms.tsv"))
            .bufferedReader()
            .readLines()
            .map { it.trimEnd('\r').split('\t') }

    /** A saved layout slot: x (4 bits), z (4), room type id (5), rotation 0 (Construction). */
    private fun slot(x: Int, z: Int, room: Int): Int = x or (z shl 4) or (room shl 8)

    /** The Rimmington house portal's "Build mode" (the house's town is Rimmington by default). */
    private fun GameTestScope.enterBuildMode() {
        allocZoneCollision(START)
        player.teleport(START)
        advance(ticks = 1)
        val type = locTypes.types.values.first { it.internalName == "poh_rimmington_portal" }
        val portal = placeMapLoc(START.translate(2, 0), type)
        val op = type.op.indexOfFirst { it.equals("Build mode", ignoreCase = true) } + 1
        when (op) {
            1 -> player.opLoc1(portal)
            2 -> player.opLoc2(portal)
            3 -> player.opLoc3(portal)
            4 -> player.opLoc4(portal)
            5 -> player.opLoc5(portal)
            else -> error("the portal has no Build mode op: ${type.op.toList()}")
        }
        advance(ticks = 4)
        assertTrue(RegionRegistry.inWorkingArea(player.coords)) { "not in the house: ${player.coords} ${messages()}" }
    }

    private fun GameTestScope.findOrNull(at: CoordGrid, name: String): BoundLocInfo? {
        val type = locTypes.types.values.first { it.internalName == name }
        val loc = findLocs(at).firstOrNull { it.id == type.id && it.coords == at } ?: return null
        return BoundLocInfo(loc, type)
    }

    private fun GameTestScope.find(at: CoordGrid, name: String): BoundLocInfo =
        findOrNull(at, name)
            ?: error("no $name at $at: ${findLocs(at).filter { it.coords == at }.map { locTypes.types[it.id]?.internalName }.toList()}")

    private fun GameTestScope.obj(name: String): Int =
        objTypes.types.values.first { it.internalName == name }.id

    private fun GameTestScope.stand(at: CoordGrid) {
        player.teleport(at)
        advance(ticks = 1)
    }

    private fun GameTestScope.give(items: List<Pair<String, Int>>) {
        player.clearInv()
        var slot = 0
        for ((name, count) in items) {
            val type = objTypes.types.values.first { it.internalName == name }
            if (type.isStackable || count == 1) {
                player.inv[slot++] = InvObj(type, count)
            } else {
                repeat(count) { player.inv[slot++] = InvObj(type, 1) }
            }
        }
    }

    /** "Build" on the furniture menu row [slot]: resume_pausebutton(contents, sub = slot). */
    private fun GameTestScope.resumeFurniture(deps: Deps, contents: ComponentType, slot: Int) {
        client.queue(deps.resume, ResumePauseButton(CombinedId(contents.interfaceId, contents.component), slot))
        advance(ticks = 1)
    }

    private fun GameTestScope.messages(): String =
        "messages=" + client.filterIsInstance<MessageGame>().map { it.message }.takeLast(6)

    /** Copies zone [zone]'s real collision and locs into the test world (as PohSuperiorGardenTest). */
    private fun GameTestScope.loadZone(deps: Deps, mapLocs: LocRegistry, real: CollisionFlagMap, zone: ZoneKey) {
        val base = zone.toCoords()
        if (real.isZoneAllocated(base.x, base.z, base.level)) {
            deps.collision.allocateIfAbsent(base.x, base.z, base.level)
            for (dx in 0 until 8) {
                for (dz in 0 until 8) {
                    val flags = real[base.x + dx, base.z + dz, base.level] and OCCUPANCY.inv()
                    if (flags != 0) deps.collision.add(base.x + dx, base.z + dz, base.level, flags)
                }
            }
        }
        val present = findLocs(base).map { it.coords to it.layer }.toHashSet()
        for (loc in mapLocs.findAll(zone)) {
            if (!present.add(loc.coords to loc.layer)) continue
            val type = locTypes.types[loc.id] ?: continue
            placeMapLoc(loc.coords, type, loc.shape, loc.angle)
        }
    }

    /** The booted server's map locs (a test scope starts with none). Read-only. */
    private fun GameTestState.realMapLocs(): LocRegistry {
        var registry: LocRegistry? = null
        runAdvancedGameTest { advanced -> registry = advanced.readOnly.locRegistry }
        return checkNotNull(registry)
    }

    /** The booted server's map collision. Read-only. */
    private fun GameTestState.realCollision(): CollisionFlagMap {
        var flags: CollisionFlagMap? = null
        runAdvancedGameTest { advanced -> flags = advanced.readOnly.collision }
        return checkNotNull(flags)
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
        val START = CoordGrid(0, 50, 50, 10, 10)
        /** The basic wood template block's zones and a ring round it (as PohSuperiorGardenTest). */
        val TEMPLATE_X = 231..241
        val TEMPLATE_Z = 879..889
        /** Saved room type ids (ConstructionData.roomIds). */
        const val GARDEN = 1
        const val PARLOUR = 2
        const val CHAPEL = 6
        const val THRONE = 17
        const val SUPERIOR = 9
        const val FORMAL = 26
        /** The rev 243 furniture menu's per-entry clientscript (ProtectedAccess.furnitureMenu). */
        const val FURNITURE_ENTRY_SCRIPT = 1404
        /**
         * The chapel's furniture varp with a Zamorak symbol built: the icon group (0) is the first
         * in its layout, tier 2 = the cache's second icon_hotspot option.
         */
        const val ZAMORAK_SYMBOL = 2
        const val SLOT_BITS = 15
        /** The house's ground floor plane. */
        const val GROUND_PLANE = 1
        /** Room-local tiles at rotation 0 (tools/construction/poh_template_scan.json). */
        val WINDOW = 0 to 2
        val BIG_TREE = 1 to 5
        /** Formal garden Big plant 1 space (poh_posh_garden_2); superior garden topiary space. */
        val SUNFLOWER = 1 to 6
        val TOPIARY = 0 to 6
        /** Throne room: a Decoration space tile and the four Floor space tiles. */
        val CREST = 3 to 7
        val FLOOR = listOf(3 to 3, 3 to 4, 4 to 3, 4 to 4)
        /**
         * Styles whose throne room template places another style's floor space loc (the cache's
         * templates, tools/construction/poh_template_scan.json "styles"): only Deathly mansion of
         * the seven added 12-13 has its own.
         */
        val THRONE_FLOOR =
            mapOf(
                "twisted" to "deathly",
                "hosidius" to "rimmington",
                "xmas2020" to "rimmington",
                "civitas" to "rimmington",
                "canifis" to "rellekka",
                "deadman" to "rimmington",
            )
        val OCCUPANCY = CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS
    }
}
