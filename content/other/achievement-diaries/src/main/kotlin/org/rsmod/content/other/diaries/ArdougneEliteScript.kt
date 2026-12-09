package org.rsmod.content.other.diaries

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.events.interact.HeldEquipEvents
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.events.CastleWarsBarrageEvent
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ardougne Elite hooks that belong to no skill:
 * - 42 "Imbue a Salve amulet at Nightmare Zone, or equip a Salve amulet that was imbued there.":
 *   wearing the Nightmare Zone salve amulet (i) or (ei).
 * - 45 "Cast Ice Barrage on another player within Castle Wars.": Castle Wars publishes
 *   [CastleWarsBarrageEvent] for each game played by talking to Lanthus (Trawler-style, Ryan 12-08).
 */
class ArdougneEliteScript @Inject constructor(private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<HeldEquipEvents.WearposChange> { equipped(player, wearpos, objType) }
        onEvent<CastleWarsBarrageEvent> { diaries.complete(player, DiaryTask.ArdyIceBarrage) }
    }

    private fun equipped(player: Player, wearpos: Wearpos, type: UnpackedObjType) {
        if (wearpos != Wearpos.Front) return
        if (type.id != ArdougneEliteObjs.salve_i.id && type.id != ArdougneEliteObjs.salve_ei.id) return
        // WearposChange also fires on unequip: credit only an amulet that is now worn.
        if (player.worn[Wearpos.Front.slot]?.id != type.id) return
        diaries.complete(player, DiaryTask.ArdySalveImbue)
    }
}

internal object ArdougneEliteObjs : ObjReferences() {
    val salve_i = find("nzone_salve_amulet")
    val salve_ei = find("nzone_salve_amulet_e")
}
