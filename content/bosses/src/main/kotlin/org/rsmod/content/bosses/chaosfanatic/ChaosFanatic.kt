package org.rsmod.content.bosses.chaosfanatic

import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder

/**
 * The Chaos Fanatic: everything else is data. His spell and the disarm (unequip, weapon slot) come
 * from specs/chaos_fanatic.toml (BossSpecEngine); drops from table 6619.
 */
object ChaosFanaticSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<ChaosFanaticSpawns>("spawns.toml")
    }
}
