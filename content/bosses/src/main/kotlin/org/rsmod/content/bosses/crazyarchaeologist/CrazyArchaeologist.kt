package org.rsmod.content.bosses.crazyarchaeologist

import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder

/**
 * The Crazy archaeologist: everything else is data. His books, punch and Rain of knowledge
 * (aoe_target) come from specs/crazy_archaeologist.toml (BossSpecEngine); drops from table 6618.
 */
object CrazyArchaeologistSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<CrazyArchaeologistSpawns>("spawns.toml")
    }
}
