package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.obj.plugin.ObjTakenEvent
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Kalphite Lair's main entrance (OSRS Wiki "Kalphite Lair": "Players will need a rope to
 * enter the lair ... every time they visit"): a rope used on the tunnel entrance ties it
 * (`kalphite_rope_1`: the multiloc shows its Climb-down form), the rope is used up, and climbing
 * back out unties it. The climb itself is the loc transport (TransportFallback, which credits
 * Desert Easy "Enter the Kalphite Hive.").
 *
 * Desert Easy "Collect 5 Potato Cactus from the Kalphite Hive.": potato cacti taken from the ground
 * in the lair (3150-3520 x 9400-9530) count to 5.
 */
class KalphiteLairScript @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        onOpLocU(KalphiteLocs.entrance, KalphiteObjs.rope) { tieRope() }
        // The tied entrance's Climb-down is the multiloc child's op (the base has none, so the
        // transport table's base-id rows never match it).
        onOpLoc1(KalphiteLocs.entrance_withrope) { climbDown() }
        onEvent<ObjTakenEvent> {
            if (obj == KalphiteObjs.potato_cactus.id && at.x in 3150..3520 && at.z in 9400..9530) {
                diaries.progress(player, DiaryTask.DesertPotatoCactus, need = 5)
            }
        }
    }

    private suspend fun ProtectedAccess.climbDown() {
        delay(1)
        telejump(LAIR_LANDING)
        diaries.complete(player, DiaryTask.DesertKalphiteHive)
    }

    private fun ProtectedAccess.tieRope() {
        if (vars[KalphiteVarBits.rope] != 0) return
        invDel(inv, KalphiteObjs.rope, 1)
        VarPlayerIntMapSetter.set(player, KalphiteVarBits.rope, 1)
        mes("You tie the rope around a nearby rock and lower it into the tunnel.") // Authored (not Wiki).
    }
}

/** The tunnel entrance's transport-row landing (loc_transports.tsv, 3827 Climb-down). */
private val LAIR_LANDING = CoordGrid(3483, 9510, 2)

internal object KalphiteLocs : LocReferences() {
    val entrance = find("kalphite_burrow_entrance")
    val entrance_withrope = find("kalphite_burrow_entrance_withrope")
}

internal object KalphiteObjs : ObjReferences() {
    val rope = find("rope")
    val potato_cactus = find("cactus_potato")
}

internal object KalphiteVarBits : VarBitReferences() {
    val rope = find("kalphite_rope_1")
}
