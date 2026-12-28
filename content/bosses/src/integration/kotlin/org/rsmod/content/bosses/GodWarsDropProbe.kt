package org.rsmod.content.bosses

import org.rsmod.api.death.NpcDropsEvent
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Probe for the God Wars kill tests (focused 52382779477: no drop at all after a kill): what NpcDeath published for each
 * kill (NpcKilledEvent's hero, NpcDropsEvent's roll) and every obj on the ground in the zones round the boss.
 */
class GodWarsDropProbe : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<NpcKilledEvent> { seen += "killed ${npc.type.internalName} hero ${hero.coords}" }
        onEvent<NpcDropsEvent> { seen += "dropped ${npc.type.internalName} for ${hero.coords}: ${drops.map { it.first.internalName to it.second }}" }
    }

    companion object {
        val seen = ArrayList<String>()

        /** The events so far and the ground objs in the 5x5 zones round [boss]'s tile. */
        fun GameTestScope.report(objRepo: ObjRepository, boss: Npc, at: CoordGrid): String {
            val objs = ArrayList<String>()
            for (dx in -16..16 step 8) for (dz in -16..16 step 8) {
                for (o in objRepo.findAll(ZoneKey.from(at.translate(dx, dz)))) objs += "${objTypes[o].internalName}@${o.coords}"
            }
            return "DROP-PROBE ${boss.type.internalName} at ${boss.coords} visible=${boss.isVisible}: events $seen; objs $objs"
        }
    }
}
