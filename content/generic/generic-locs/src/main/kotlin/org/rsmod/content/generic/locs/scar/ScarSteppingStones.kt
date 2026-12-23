package org.rsmod.content.generic.locs.scar

import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onApLoc1
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.generic.locs.transports.LocTransports
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Scar's stepping stones between the rift and Wizard Persten's camp (cache map: two dt2_scar_entry_stepping_stone
 * at 2031 and 2033,6430). One click crosses both, bank to bank, as the `loc_transports_hand.tsv` rows say (Shortest
 * Path: 2029,6430 <-> 2035,6430, no skill). Each bank is 2 tiles from its stone with a blocked edge between
 * (dt2_scar_falloff1 at 2030 and 2034), so the click works from the bank (an ap-op, as agility's stepping stones), and
 * the bank the player stands on picks the row. Agility's generic stepping stones (a hop onto the stone) leave this loc
 * alone (GenericObstacles): every tile round each stone is blocked, so a hop left the player stranded on it.
 * The Wiki gives no level, xp or failure for them (Desert Treasure II: "cross the stepping stone"): none here.
 *
 * The second stone, past the Leviathan (dt2_scar_stepping_stone at 2096,6382, Cross on its child
 * dt2_scar_stepping_stone_op), is laid out the same way (falloffs at 2095 and 2097): Shortest Path's 2094,6382 <->
 * 2098,6382, gated on DT2 (dt2_scar > 41). DT2 isn't built, so below that it leaves the player where they are.
 */
class ScarSteppingStones : PluginScript() {
    override fun ScriptContext.startup() {
        onApLoc1(ScarStoneLocs.stone) { if (isWithinApRange(it.loc, REACH)) cross(it.loc, ScarStoneLocs.stone.id) }
        onApLoc1(ScarStoneLocs.stone2_op) {
            if (!isWithinApRange(it.loc, REACH)) return@onApLoc1
            if (player.vars[ScarStoneVarBits.dt2_scar] <= STONE2_OPEN_AFTER) return@onApLoc1
            cross(it.loc, ScarStoneLocs.stone2_op.id)
        }
    }

    /** Crosses by the row keyed on [rowId] (the shown form) or on the placed loc's own id. */
    private suspend fun ProtectedAccess.cross(loc: BoundLocInfo, rowId: Int) {
        val row =
            LocTransports.best(rowId, CROSS, loc.coords, player.coords)
                ?: LocTransports.best(loc.id, CROSS, loc.coords, player.coords)
                ?: return
        delay(1)
        telejump(row.dest)
    }

    private companion object {
        /** From each bank to its stone (cache map). */
        const val REACH = 2
        const val CROSS = "Cross"
        /** Shortest Path's gate on the second stone: dt2_scar > 41. */
        const val STONE2_OPEN_AFTER = 41
    }
}

internal object ScarStoneLocs : LocReferences() {
    val stone = find("dt2_scar_entry_stepping_stone")
    val stone2_op = find("dt2_scar_stepping_stone_op")
}

internal object ScarStoneVarBits : VarBitReferences() {
    val dt2_scar = find("dt2_scar")
}
