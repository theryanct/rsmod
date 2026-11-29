package org.rsmod.content.travel.minecarts

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Lovakengj Minecart Network (OSRS Wiki): "Travel" on a station's minecart (or its conductor)
 * lists the twelve stations; a ride costs 20 coins, free after The Forsaken Tower (Wiki reward;
 * read straight from its cache quest varbit, so this module needs no quest dependency). The
 * carts' tiles come from the real map (MinecartDumpTest, 2026-11-29); you arrive on the free tile
 * beside the destination's cart. Ryan (b81): Travel on the Lovakengj cart
 * did nothing.
 */
class LovakengjMinecarts @Inject constructor(private val npcTypes: NpcTypeList) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        onOpLoc1(MinecartLocs.minecart) { travel() }
        var conductors = 0
        for (type in npcTypes.values) {
            if (!type.internalName.orEmpty().startsWith(CONDUCTOR_PREFIX)) continue
            val op = type.op.indexOfFirst { it.equals("Travel", ignoreCase = true) } + 1
            if (op == 0 || isNpcOpBound(type, op)) continue
            bind(type, op)
            conductors++
        }
        logger.info { "Lovakengj minecarts: ${Station.entries.size} stations, $conductors conductors." }
    }

    private fun ScriptContext.bind(type: UnpackedNpcType, op: Int) {
        when (op) {
            1 -> onOpNpc1(type) { travel() }
            2 -> onOpNpc2(type) { travel() }
            3 -> onOpNpc3(type) { travel() }
            4 -> onOpNpc4(type) { travel() }
            5 -> onOpNpc5(type) { travel() }
        }
    }

    private suspend fun ProtectedAccess.travel() {
        val stations = Station.entries
        val choice = menu(TITLE, hotkeys = true, stations.map { it.label })
        val dest = stations.getOrNull(choice) ?: return
        val here = stations.minBy { it.cart.chebyshevDistance(player.coords) }
        if (here == dest && here.cart.chebyshevDistance(player.coords) <= HERE_RADIUS) {
            mes("You're already at this station.") // Authored (not Wiki).
            return
        }
        val free = player.vars[MinecartVarBits.forsaken_tower] >= FORSAKEN_TOWER_COMPLETE
        if (!free && invTotal(inv, objs.coins) < FARE) {
            mes("You need $FARE coins to travel on the minecart.") // Authored (not Wiki).
            return
        }
        if (!free) invDel(inv, objs.coins, FARE)
        fadeOverlay(
            startColour = 0,
            startTransparency = 255,
            endColour = 0,
            endTransparency = 0,
            clientDuration = FADE_CYCLES,
        )
        delay(RIDE_TICKS)
        telejump(dest.arrival)
        delay(1)
        fadeOverlay(
            startColour = 0,
            startTransparency = 0,
            endColour = 0,
            endTransparency = 255,
            clientDuration = FADE_CYCLES,
        )
        closeFadeOverlay()
        mes("You arrive at ${dest.label}.") // Authored (not Wiki).
    }

    /** Wiki order (1-9, A-C): [cart] is the station minecart, [arrival] the free tile by it. */
    private enum class Station(val label: String, val cart: CoordGrid, val arrival: CoordGrid) {
        Arceuus("Arceuus", CoordGrid(1670, 3832, 0), CoordGrid(1670, 3833, 0)),
        FarmingGuild("Farming Guild", CoordGrid(1218, 3738, 0), CoordGrid(1218, 3737, 0)),
        HosidiusSouth("Hosidius South", CoordGrid(1808, 3480, 0), CoordGrid(1808, 3479, 0)),
        HosidiusWest("Hosidius West", CoordGrid(1655, 3542, 0), CoordGrid(1655, 3541, 0)),
        Kingstown("Kingstown", CoordGrid(1698, 3660, 0), CoordGrid(1697, 3660, 0)),
        KourendWoodland("Kourend Woodland", CoordGrid(1571, 3466, 0), CoordGrid(1572, 3466, 0)),
        Lovakengj("Lovakengj", CoordGrid(1518, 3732, 0), CoordGrid(1517, 3732, 0)),
        MountQuidamortem("Mount Quidamortem", CoordGrid(1254, 3548, 0), CoordGrid(1253, 3548, 0)),
        NorthernTundras("Northern Tundras", CoordGrid(1648, 3930, 0), CoordGrid(1648, 3931, 0)),
        PortPiscarilius("Port Piscarilius", CoordGrid(1760, 3710, 0), CoordGrid(1759, 3710, 0)),
        ShayzienEast("Shayzien East", CoordGrid(1590, 3621, 0), CoordGrid(1589, 3621, 0)),
        ShayzienWest("Shayzien West", CoordGrid(1414, 3577, 0), CoordGrid(1413, 3577, 0)),
    }

    private companion object {
        const val FARE = 20
        /** `lovaquest` at The Forsaken Tower's cache db end state. */
        const val FORSAKEN_TOWER_COMPLETE = 11
        const val TITLE = "Where would you like to travel to?"
        const val CONDUCTOR_PREFIX = "lovakengj_minecart_"
        const val HERE_RADIUS = 8
        const val RIDE_TICKS = 3
        const val FADE_CYCLES = 50
    }
}

internal object MinecartLocs : LocReferences() {
    val minecart = find("lovakengj_minecart")
}

internal object MinecartVarBits : VarBitReferences() {
    /** The Forsaken Tower's quest varbit (complete: free rides). */
    val forsaken_tower = find("lovaquest")
}
