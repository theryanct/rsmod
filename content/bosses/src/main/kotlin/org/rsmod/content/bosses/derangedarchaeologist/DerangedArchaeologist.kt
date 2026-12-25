package org.rsmod.content.bosses.derangedarchaeologist

import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder

/**
 * The Deranged archaeologist: everything else is data. His books, punch and "Learn to Read!" (aoe_target with
 * distinct, edge_damage, split and lands_after_death) come from specs/deranged_archaeologist.toml (BossSpecEngine);
 * drops from table 7806.
 */
object DerangedArchaeologistSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<DerangedArchaeologistSpawns>("spawns.toml")
    }
}
