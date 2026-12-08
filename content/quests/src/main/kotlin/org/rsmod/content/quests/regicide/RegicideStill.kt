package org.rsmod.content.quests.regicide

import jakarta.inject.Inject
import org.rsmod.api.invtx.invAdd
import org.rsmod.api.invtx.invDel
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onIfClose
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onApLocU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.questState
import org.rsmod.game.entity.Player
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Rimmington chemist's fractionalising still (OSRS Wiki "Regicide", "Making the barrel of
 * naphtha"): use a barrel of coal tar on it (with the chemist's permission) to open the still
 * (interface `regicide_still`). The pressure valve (closed / controlled / released) and the tar
 * regulator (closed / intake / afterburner) each have three positions, turned down or up by
 * clicking their left or right side. With tar flowing and the pressure valve closed, pressure
 * climbs; "controlled" holds it; "released" drops it to nothing. Coal raises the heat, which falls
 * away over time. While pressure and heat are in (or near) their green zones the bar fills; full,
 * closing the window turns the coal tar into naphtha. Leaving early loses the progress (not the tar).
 * Too much pressure pops the valves back to closed; too much heat (four coal at once) burns the
 * run out and it starts again.
 *
 * Cache layout (IF1 cs1, read from the interface): varp `regicide_still_total` is the bar (0-25
 * cells); varp `regicide_still_settings` is one-hot bits: 0-12 the pressure needle, 13-25 the heat
 * needle, 26-28 the pressure valve, 29-31 the tar regulator. Rates and zone bounds are authored to
 * fit the Wiki's play notes (tar full open then the valve to the middle in the green; two coal,
 * then one whenever the heat sags; "6-9 coal"; four at once overheats) (not Wiki numbers).
 */
class RegicideStill @Inject constructor() : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLocU(RegicideLocs.still, RegicideObjs.barrel_tar) { openStill() }
        // The still stands in a fenced pen by the chemist's house: the barrel is used over the fence.
        onApLocU(RegicideLocs.still, RegicideObjs.barrel_tar) { if (isWithinApRange(it.loc, OVER_FENCE)) openStill() }
        onIfModalButton(StillComponents.add_coal) { addCoal() }
        onIfModalButton(StillComponents.pressure_down) { turn(player, pressureValve = -1) }
        onIfModalButton(StillComponents.pressure_up) { turn(player, pressureValve = +1) }
        onIfModalButton(StillComponents.tar_down) { turn(player, tar = -1) }
        onIfModalButton(StillComponents.tar_up) { turn(player, tar = +1) }
        onPlayerSoftTimer(StillTimers.tick) { tick(player) }
        onIfClose(StillInterfaces.still) { close(player) }
    }

    private fun ProtectedAccess.openStill() {
        val state = player.questState(Regicide.REGICIDE)
        if (state < Regicide.BOOK || player.vars[RegicideVarBits.chemist_chat] == 0) {
            mes("You should ask the chemist before using his still.") // Authored (not Wiki).
            return
        }
        write(player, Still())
        VarPlayerIntMapSetter.set(player, StillVarps.total, 0)
        ifOpenMainModal(StillInterfaces.still)
        player.softTimer(StillTimers.tick, 1)
    }

    private fun ProtectedAccess.addCoal() {
        if (!carries(RegicideObjs.coal)) {
            mes("You have no coal left.") // Authored (not Wiki).
            return
        }
        invDel(inv, RegicideObjs.coal)
        val s = read(player)
        write(player, s.copy(heat = minOf(MAX, s.heat + HEAT_PER_COAL)))
        if (s.heat + HEAT_PER_COAL >= MAX) overheat(player)
    }

    private fun turn(player: Player, pressureValve: Int = 0, tar: Int = 0) {
        val s = read(player)
        var next = s.copy(valve = (s.valve + pressureValve).coerceIn(0, 2), tar = (s.tar + tar).coerceIn(0, 2))
        if (next.valve == RELEASED) next = next.copy(pressure = 0)
        write(player, next)
    }

    private fun tick(player: Player) {
        if (!player.ui.containsModal(StillInterfaces.still)) {
            player.clearSoftTimer(StillTimers.tick)
            return
        }
        val clock = player.currentMapClock
        var s = read(player)
        // Pressure: climbs with tar flowing into a closed valve (faster on afterburner).
        val rise = when (s.tar) { 1 -> INTAKE_RISE_TICKS; 2 -> AFTERBURNER_RISE_TICKS; else -> 0 }
        if (s.valve == CLOSED && rise > 0 && clock % rise == 0) s = s.copy(pressure = s.pressure + 1)
        if (s.valve == RELEASED) s = s.copy(pressure = 0)
        if (s.pressure >= MAX) {
            player.mes("The pressure valve pops and the still's valves close.") // Authored (not Wiki).
            write(player, Still(heat = s.heat))
            return
        }
        // Heat falls away.
        if (s.heat > 0 && clock % HEAT_DECAY_TICKS == 0) s = s.copy(heat = s.heat - 1)
        write(player, s)
        // Distilling: tar flowing, pressure and heat in (or by) their green zones.
        val total = player.vars[StillVarps.total]
        if (total < FULL && s.tar > 0 && s.pressure in PRESSURE_OK && s.heat in HEAT_OK && clock % FILL_TICKS == 0) {
            VarPlayerIntMapSetter.set(player, StillVarps.total, total + 1)
            if (total + 1 == FULL) player.mes("The still has drawn off enough naphtha; close it to collect.") // Authored (not Wiki).
        }
    }

    private fun overheat(player: Player) {
        player.mes("The still overheats! You'll have to start again.") // Authored (not Wiki).
        VarPlayerIntMapSetter.set(player, StillVarps.total, 0)
        write(player, Still())
    }

    private fun close(player: Player) {
        player.clearSoftTimer(StillTimers.tick)
        val done = player.vars[StillVarps.total] >= FULL
        VarPlayerIntMapSetter.set(player, StillVarps.total, 0)
        VarPlayerIntMapSetter.set(player, StillVarps.settings, 0)
        if (!done) return
        if (player.invDel(player.inv, RegicideObjs.barrel_tar).success) {
            player.invAdd(player.inv, RegicideObjs.barrel_naphtha)
            player.mes("You fill the barrel with naphtha.") // Authored (not Wiki).
        }
    }

    /** One still's dials; [pressure] and [heat] are needle positions 0-12. */
    private data class Still(val pressure: Int = 0, val heat: Int = 0, val valve: Int = CLOSED, val tar: Int = 0)

    private fun read(player: Player): Still {
        val bits = player.vars[StillVarps.settings]
        fun pos(from: Int, count: Int): Int = (0 until count).firstOrNull { bits and (1 shl (from + it)) != 0 } ?: 0
        return Still(pos(0, 13), pos(13, 13), pos(26, 3), pos(29, 3))
    }

    private fun write(player: Player, s: Still) {
        val bits =
            (1 shl s.pressure.coerceIn(0, 12)) or
                (1 shl (13 + s.heat.coerceIn(0, 12))) or
                (1 shl (26 + s.valve)) or
                (1 shl (29 + s.tar))
        VarPlayerIntMapSetter.set(player, StillVarps.settings, bits)
    }

    private companion object {
        const val MAX = 12
        const val FULL = 25
        const val CLOSED = 0
        const val RELEASED = 2
        const val HEAT_PER_COAL = 3
        const val HEAT_DECAY_TICKS = 4
        const val INTAKE_RISE_TICKS = 3
        const val AFTERBURNER_RISE_TICKS = 1
        const val FILL_TICKS = 2
        /** Green zones (first segment the needles reach) with a position of slack either side. */
        val PRESSURE_OK = 3..8
        val HEAT_OK = 4..9
    }
}

internal object StillInterfaces : InterfaceReferences() {
    val still = find("regicide_still")
}

internal object StillComponents : ComponentReferences() {
    val add_coal = find("regicide_still:regicide_add_coal")
    val pressure_down = find("regicide_still:regicide_pressure_valve_down")
    val pressure_up = find("regicide_still:regicide_pressure_valve_up")
    val tar_down = find("regicide_still:regicide_tar_valve_down")
    val tar_up = find("regicide_still:regicide_tar_valve_up")
}

internal object StillVarps : VarpReferences() {
    val total = find("regicide_still_total")
    val settings = find("regicide_still_settings")
}

internal object StillTimers : TimerReferences() {
    /** Custom timer (65760): the still's dials move each tick while it's open. */
    val tick = find("regicide_still_tick")
}

/** Tiles: the pen's fence stands between the path and the still. */
private const val OVER_FENCE = 2
