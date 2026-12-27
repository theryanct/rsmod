package org.rsmod.content.other.teleportjewellery

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.script.onOpWorn2
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Wiki "Mythical cape": "The cape provides unlimited free teleports to the guild" (held "Teleport",
 * worn "Teleport": worn op 2, the first after Remove), and "While mounted, the player can use it to
 * teleport to the Myths' Guild" (Ryan P2 2026-12-06: the quest hall's guild trophy space and the
 * achievement gallery's cape hanger). Destination: the Wiki's "Teleport destination" map pin.
 * The house is never in the Wilderness; the worn/held cape follows the teleport jewellery's level 20.
 */
class MythicalCapeScript
@Inject
constructor(private val objTypes: ObjTypeList, private val locTypes: LocTypeList) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        if (!onOpHeldLabel(objTypes, MythicalCapeObjs.cape, "Teleport") { teleport(fromItem = true) }) {
            logger.warn { "Mythical cape: no held \"Teleport\" op." }
        }
        onOpWorn2(MythicalCapeObjs.cape) { teleport(fromItem = true) }
        for (mount in MythicalCapeLocs.mounts) {
            val op = locTypes[mount.id]?.op?.indexOfFirst { it.equals("Teleport", ignoreCase = true) }?.plus(1) ?: 0
            if (op == 0) {
                logger.warn { "Mythical cape mount $mount: no \"Teleport\" op." }
                continue
            }
            bind(mount, op) { teleport(fromItem = false) }
        }
    }

    private fun ScriptContext.bind(type: LocType, op: Int, action: suspend ProtectedAccess.() -> Unit) {
        if (isLocOpBound(type, op)) return
        when (op) {
            1 -> onOpLoc1(type) { action() }
            2 -> onOpLoc2(type) { action() }
            3 -> onOpLoc3(type) { action() }
            4 -> onOpLoc4(type) { action() }
            5 -> onOpLoc5(type) { action() }
        }
    }

    private suspend fun ProtectedAccess.teleport(fromItem: Boolean) {
        val refusal = MythicalCapeGate.refusal(player)
        if (refusal != null) {
            mes(refusal)
            return
        }
        if (org.rsmod.api.player.area.AreaBlocks.teleportBlocked(player)) return
        if (fromItem && TeleportJewelleryScript.wildernessLevel(player.coords) > MAX_WILDERNESS) {
            mes("You can't use this teleport after level $MAX_WILDERNESS Wilderness.")
            return
        }
        anim(JewellerySeqs.teleport)
        spotanim(JewellerySpots.teleport, height = SPOT_HEIGHT)
        soundSynth(JewellerySynths.teleport)
        delay(TELEPORT_DELAY)
        telejumpNear(MYTHS_GUILD)
        resetAnim()
        spotanim(null)
    }

    companion object {
        /** Wiki "Mythical cape" == Teleport destination == {{Map|2457,2850}}. */
        val MYTHS_GUILD = CoordGrid(2457, 2850, 0)
        const val MAX_WILDERNESS = 20
        const val TELEPORT_DELAY = 3
        const val SPOT_HEIGHT = 92
    }
}

/**
 * The cape's quest check, for every teleport (held, worn, mounted). Wiki "Mythical cape": a Dragon Slayer II reward. This
 * module can't see quest state, so the quest registers the check at startup (content/quests QuestEquipRequirements);
 * nothing registered = no check. The check returns the refusal line, or null to let the teleport go.
 */
public object MythicalCapeGate {
    @Volatile private var check: ((Player) -> String?)? = null

    public fun register(check: (Player) -> String?) {
        this.check = check
    }

    public fun refusal(player: Player): String? = check?.invoke(player)
}

internal object MythicalCapeObjs : ObjReferences() {
    val cape = find("mythical_cape")
}

internal object MythicalCapeLocs : LocReferences() {
    /** Quest hall guild trophy space, achievement gallery cape hanger. */
    val mounts = listOf(find("poh_trophy_mythical_cape"), find("poh_mounted_mythicalcape"))
}
