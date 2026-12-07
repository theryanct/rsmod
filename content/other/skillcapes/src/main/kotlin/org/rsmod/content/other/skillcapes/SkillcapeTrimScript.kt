package org.rsmod.content.other.skillcapes

import jakarta.inject.Inject
import org.rsmod.api.config.refs.invs
import org.rsmod.api.player.events.StatLevelledUp
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.stat.Skillcapes
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.inv.InvReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.inv.InvType
import org.rsmod.game.type.inv.InvTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * OSRS Wiki "Cape of Accomplishment": once a player has 99 in a second skill, every untrimmed
 * skillcape they own becomes the trimmed one (hoods have no trimmed form). Checked on each level-up
 * ([StatLevelledUp]) and on login, which also fixes capes bought before the second 99 (Ryan
 * 2026-12-06: his Prayer cape stayed untrimmed after 99 Construction). Owned = inventory, worn,
 * bank and the POH costume room store (`poh_costume_storage`, which holds the cape rack).
 */
class SkillcapeTrimScript @Inject constructor(private val invTypes: InvTypeList) : PluginScript() {
    override fun ScriptContext.startup() {
        onPlayerLogin { trim(player, announce = false) }
        onEvent<StatLevelledUp> { trim(player, announce = true) }
    }

    private val untrimmedToTrimmed: Map<Int, ObjType> by lazy {
        Skillcapes.capeSkills.mapNotNull { SkillcapeSale.capes(it) }.associate { it.cape.id to it.trimmed }
    }

    private fun trim(player: Player, announce: Boolean) {
        if (Skillcapes.count99s(player) < 2) return
        var changed = 0
        for (inv in owned(player)) {
            for (slot in inv.objs.indices) {
                val obj = inv[slot] ?: continue
                val trimmed = untrimmedToTrimmed[obj.id] ?: continue
                inv[slot] = InvObj(trimmed, obj.count, obj.vars)
                changed++
            }
        }
        if (changed == 0) return
        player.rebuildAppearance()
        if (announce) player.mes("Your skillcapes have been trimmed.") // Authored (not Wiki).
    }

    private fun owned(player: Player): List<Inventory> =
        listOf(invs.inv, invs.worn, invs.bank, SkillcapeTrimInvs.costume_storage).map { type: InvType ->
            player.invMap.getOrPut(invTypes[type])
        }
}

internal object SkillcapeTrimInvs : InvReferences() {
    val costume_storage = find("poh_costume_storage")
}
