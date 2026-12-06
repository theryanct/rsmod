package org.rsmod.content.bosses.dks

import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder

/**
 * The Dagannoth Kings: Rex (melee), Prime (magic) and Supreme (ranged). Everything else is data:
 * specs/dagannoth_{rex,prime,supreme}.toml share one lair arena; the Kings' ladder in and out is
 * on dagannoth_rex.toml. They have no hook (plain attackers; their Wiki defences do the rest).
 */
object DagannothKingsSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<DagannothKingsSpawns>("spawns.toml")
    }
}
