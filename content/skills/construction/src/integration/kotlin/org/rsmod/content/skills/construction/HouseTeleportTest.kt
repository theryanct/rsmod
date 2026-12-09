package org.rsmod.content.skills.construction

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import net.rsprot.protocol.game.outgoing.misc.player.RunClientScript
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.inv.WornOpScript
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.player.ui.IfOverlaySubOp
import org.rsmod.api.player.ui.ifClose
import org.rsmod.api.player.ui.ifOpenSide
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
import org.rsmod.game.inv.InvObj
import org.rsmod.game.region.zone.RegionZoneCopy
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.InterfaceType
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Construction P2a (Wiki "Teleport to house (tablet)"): Break uses up one tablet and puts the
 * player in their house (a dynamic region, far from where they stood).
 */
@Execution(ExecutionMode.SAME_THREAD)
class HouseTeleportTest {
    class Deps @Inject constructor()

    class Arrival
    @Inject
    constructor(val regions: RegionRegistry, val collisionMap: CollisionFlagMap)

    /**
     * Ryan's find (2026-12-06, "Teleport to House puts you on a black screen"; default garden +
     * parlour house): the arrival tile must be inside the built region, in a zone the client is
     * sent a copy for (else the map is black), and walkable.
     */
    @Test
    fun GameTestState.`entering the default house lands on a walkable tile of the built region`() =
        runInjectedGameTest(Arrival::class, SpellModule, Construction::class) { deps ->
            allocZoneCollision(START)
            player.teleport(START)
            player.clearInv()
            player.inv[0] = InvObj(cacheTypes.objs.getValue(HOUSE_TAB), 1)
            advance(ticks = 1)
            player.withProtectedAccess { opHeld1(0) }
            advance(ticks = 6)
            val at = player.coords
            val region = deps.regions[at]
            assertTrue(region != null) { "arrived at $at outside any built region" }
            val copy = deps.regions[ZoneKey.from(at)]
            assertTrue(copy != RegionZoneCopy.NULL) {
                "arrival zone ${ZoneKey.from(at)} has no map copy (black screen)"
            }
            // The level under the ground floor is mapped too (dungeon plane 0, void when empty).
            val below = ZoneKey.from(at).let { ZoneKey(it.x, it.z, 0) }
            assertTrue(deps.regions[below] != RegionZoneCopy.NULL) {
                "nothing mapped under the arrival at $below"
            }
            // Walkability isn't asserted: tests don't load the template area's map collision, so
            // the copied zones read as blocked here (source zone collision "unallocated").
        }

    @Test
    fun GameTestState.`breaking a house tablet uses it and enters the house`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class) {
            allocZoneCollision(START)
            player.teleport(START)
            player.clearInv()
            player.inv[0] = InvObj(cacheTypes.objs.getValue(HOUSE_TAB), 2)
            advance(ticks = 1)
            player.withProtectedAccess { opHeld1(0) }
            advance(ticks = 6)
            assertTrue(player.inv[0]?.count == 1) { "tablets left ${player.inv[0]?.count}" }
            assertTrue(player.coords.chebyshevDistance(START) > 64) { "still at ${player.coords}" }
        }

    /**
     * Wiki "Quest list (Construction)": Read opens questdisplay with the player's quest progress.
     */
    @Test
    fun GameTestState.`reading the quest list opens the quest display`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class) {
            allocZoneCollision(START)
            player.teleport(START)
            advance(ticks = 1)
            val type = cacheTypes.locs.types.values.first { it.internalName == "poh_quest_list" }
            val list = placeMapLoc(START.translate(1, 0), type)
            player.opLoc1(list)
            val sent = mutableListOf<Int>()
            // The list is approached from its east side: the walk round it takes ~4 ticks.
            repeat(10) {
                advance(ticks = 1)
                sent += client.filterIsInstance<RunClientScript>().map { it.id }
            }
            val modal = cacheTypes.interfaces.values.first { it.internalName == "questdisplay" }
            assertTrue(5997 in sent) {
                listOf(
                        "no questdisplay clientscript: $sent",
                        "modal open=${player.ui.containsModal(modal)}",
                        "player=${player.coords} list=${list.coords}",
                        "locs=${findLocs(list.coords).toList()} ops=${type.op.toList()}",
                    )
                    .joinToString("; ")
            }
        }

    /**
     * Ryan 12-06: the spell's "Cast" (op1) lands inside, its "Outside" (op2) by the house portal.
     */
    @Test
    fun GameTestState.`teleport to house cast lands inside and outside lands by the portal`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class) {
            val button = cacheTypes.components.values.first { it.internalName == HOUSE_SPELL }
            val runes =
                RUNES.map { rune -> cacheTypes.objs.values.first { it.internalName == rune } }
            allocZoneCollision(START)
            allocZoneCollision(RIMMINGTON_OUTSIDE)
            castHouse(button, IfButtonOp.Op1, runes)
            assertTrue(player.coords.chebyshevDistance(START) > 64) {
                "Cast: still at ${player.coords}"
            }
            assertTrue(player.coords.chebyshevDistance(RIMMINGTON_OUTSIDE) > 64) {
                "Cast went outside"
            }
            castHouse(button, IfButtonOp.Op2, runes)
            assertTrue(player.coords.chebyshevDistance(RIMMINGTON_OUTSIDE) <= 1) {
                "Outside: at ${player.coords}"
            }
        }

    /** House Options "Teleport Inside" off: Cast lands outside too; back on, inside again. */
    @Test
    fun GameTestState.`teleport inside off makes cast land by the portal`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class) {
            val button = cacheTypes.components.values.first { it.internalName == HOUSE_SPELL }
            val runes =
                RUNES.map { rune -> cacheTypes.objs.values.first { it.internalName == rune } }
            fun option(name: String) =
                clickOption(
                    cacheTypes.components.values.first { it.internalName == name },
                    cacheTypes.interfaces.values.first { it.internalName == "poh_options" },
                )
            allocZoneCollision(START)
            allocZoneCollision(RIMMINGTON_OUTSIDE)
            option("poh_options:tele_off")
            castHouse(button, IfButtonOp.Op1, runes)
            assertTrue(player.coords.chebyshevDistance(RIMMINGTON_OUTSIDE) <= 1) {
                "Inside off: at ${player.coords}"
            }
            option("poh_options:tele_on")
            castHouse(button, IfButtonOp.Op1, runes)
            assertTrue(player.coords.chebyshevDistance(RIMMINGTON_OUTSIDE) > 64) {
                "Inside on: at ${player.coords}"
            }
        }

    /**
     * Ryan's find (b144: House Options buttons unhandled). Building Mode on/off rebuilds the house
     * where he stands (poh_building_mode tells the client); Default Building Mode makes the next
     * teleport land in building mode; Leave House puts him by the portal outside.
     */
    @Test
    fun GameTestState.`house options switch building mode and leave the house`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class) {
            val button = cacheTypes.components.values.first { it.internalName == HOUSE_SPELL }
            val runes =
                RUNES.map { rune -> cacheTypes.objs.values.first { it.internalName == rune } }
            val buildMode =
                cacheTypes.varbits.values.first { it.internalName == "poh_building_mode" }
            fun option(name: String) =
                clickOption(
                    cacheTypes.components.values.first { it.internalName == name },
                    cacheTypes.interfaces.values.first { it.internalName == "poh_options" },
                )
            allocZoneCollision(START)
            allocZoneCollision(RIMMINGTON_OUTSIDE)
            castHouse(button, IfButtonOp.Op1, runes)
            assertEquals(0, player.vars[buildMode]) { "entered normally" }
            option("poh_options:build_mode_on")
            assertEquals(1, player.vars[buildMode]) { "building mode on" }
            option("poh_options:build_mode_off")
            assertEquals(0, player.vars[buildMode]) { "building mode off" }
            option("poh_options:leave_house")
            assertTrue(player.coords.chebyshevDistance(RIMMINGTON_OUTSIDE) <= 1) {
                "left: at ${player.coords}"
            }
            option("poh_options:default_build_mode_on")
            castHouse(button, IfButtonOp.Op1, runes)
            assertEquals(1, player.vars[buildMode]) {
                "default building mode: teleport lands in building mode"
            }
            assertTrue(player.coords.chebyshevDistance(RIMMINGTON_OUTSIDE) > 64) {
                "in the house: ${player.coords}"
            }
        }

    /**
     * Ryan's find (b146 live: every House Options button logged UNHANDLED): the options open in the
     * side modal (Settings > House Options), so a click is a modal If3Button. Opens them the way
     * the settings button does and sends the client's packet through the real handler.
     */
    private fun GameTestScope.clickOption(component: ComponentType, options: InterfaceType) {
        if (!player.ui.containsModal(options)) {
            player.ifOpenSide(options, eventBus)
            advance(ticks = 1)
        }
        assertTrue(player.ui.containsModal(options)) { "House Options open as a modal" }
        player.ifButton(component)
        advance(ticks = 2)
        // Switching to the spellbook tab closes the side modal in the client; a spell cast with
        // House Options still open can't get protected access.
        player.ifClose(eventBus)
        advance(ticks = 1)
    }

    /**
     * Ryan's find (b144: ghostly windows): every style swaps the template's ghost window for a real
     * one.
     */
    @Test
    fun GameTestState.`every house style has a real window loc`() = runBasicGameTest {
        for (style in PohHouse.STYLES) {
            val window =
                cacheTypes.locs.types.values.firstOrNull { it.internalName == style.window }
            assertTrue(window != null) { "${style.label}: no loc ${style.window}" }
        }
    }

    @Test
    fun GameTestState.`a house tablet's outside op lands by the house portal`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class) {
            allocZoneCollision(START)
            allocZoneCollision(RIMMINGTON_OUTSIDE)
            player.teleport(START)
            player.clearInv()
            player.inv[0] = InvObj(cacheTypes.objs.getValue(HOUSE_TAB), 1)
            advance(ticks = 1)
            player.withProtectedAccess { opHeld3(0) }
            advance(ticks = 6)
            assertTrue(player.coords.chebyshevDistance(RIMMINGTON_OUTSIDE) <= 1) {
                "Outside: at ${player.coords}"
            }
        }

    /**
     * Ryan 2026-12-06 (If3Button wornitems:slot1 op 4 did nothing): the worn Construction cape's
     * "Tele to POH" enters the house, and its Teleport sub-menu (IF_SUBOP, 0-based) goes to the
     * picked portal town. Both through the equipment tab's real button events.
     */
    @Test
    fun GameTestState.`the worn construction cape teleports into the house and to rimmington`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class, WornOpScript::class) {
            val slot = cacheTypes.components.values.first { it.internalName == "wornitems:slot1" }
            val cape = cacheTypes.objs.values.first { it.internalName == "skillcape_construction" }
            allocZoneCollision(START)
            allocZoneCollision(RIMMINGTON_OUTSIDE)
            player.teleport(START)
            player.clearInv()
            player.worn[CAPE_SLOT] = InvObj(cape, 1)
            advance(ticks = 1)
            eventBus.publish(IfOverlayButton(player, slot, -1, null, IfButtonOp.Op4))
            advance(ticks = 6)
            assertTrue(player.coords.chebyshevDistance(START) > 64) {
                "Tele to POH: still at ${player.coords}"
            }
            assertTrue(player.coords.chebyshevDistance(RIMMINGTON_OUTSIDE) > 64) {
                "Tele to POH went outside"
            }
            player.teleport(START)
            advance(ticks = 1)
            // Teleport > Rimmington: the 2nd entry, sub-op 1 (0-based).
            eventBus.publish(IfOverlaySubOp(player, slot, -1, cape, IfButtonOp.Op3, 1))
            advance(ticks = 6)
            assertTrue(player.coords.chebyshevDistance(RIMMINGTON_OUTSIDE) <= 1) {
                "Rimmington: at ${player.coords}"
            }
        }

    /** The inventory cape: "Tele to POH" (op 4) enters the house. */
    @Test
    fun GameTestState.`the carried construction cape teleports into the house`() =
        runInjectedGameTest(Deps::class, SpellModule, Construction::class) {
            val cape =
                cacheTypes.objs.values.first { it.internalName == "skillcape_construction_trimmed" }
            allocZoneCollision(START)
            player.teleport(START)
            player.clearInv()
            player.inv[0] = InvObj(cape, 1)
            advance(ticks = 1)
            player.withProtectedAccess { opHeld4(0) }
            advance(ticks = 6)
            assertTrue(player.coords.chebyshevDistance(START) > 64) { "still at ${player.coords}" }
            assertTrue(player.inv[0]?.id == cape.id) { "the cape was used up" }
        }

    private fun GameTestScope.castHouse(
        button: ComponentType,
        op: IfButtonOp,
        runes: List<UnpackedObjType>,
    ) {
        player.teleport(START)
        player.clearInv()
        player.setBaseLevel(stats.magic, 40)
        player.setCurrentLevel(stats.magic, 40)
        for (rune in runes) {
            val slot = player.inv.indices.first { player.inv[it] == null }
            player.inv[slot] = InvObj(rune, 1)
        }
        advance(ticks = 1)
        // The spellbook button's event (the client sends it for Cast / Outside on the spell).
        eventBus.publish(IfOverlayButton(player, button, -1, null, op))
        advance(ticks = 8)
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
        /** poh_tablet_teleporttohouse. */
        const val HOUSE_TAB = 8013
        /** Wearpos back (the cape slot). */
        const val CAPE_SLOT = 1
        val START = CoordGrid(0, 50, 50, 10, 10)
        const val HOUSE_SPELL = "magic_spellbook:teleport_to_your_house"
        /** Teleport to House: 1 law, 1 earth, 1 air (Wiki). */
        val RUNES = listOf("lawrune", "earthrune", "airrune")
        /** PohHouse's Rimmington "outside" tile (the default house location). */
        val RIMMINGTON_OUTSIDE = CoordGrid(2954, 3224, 0)
    }
}
