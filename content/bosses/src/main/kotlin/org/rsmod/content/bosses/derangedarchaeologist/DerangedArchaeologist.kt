package org.rsmod.content.bosses.derangedarchaeologist

import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder

/**
 * The Deranged archaeologist (Fossil Island, Tar Swamp): everything else is data. His ranged and
 * melee hits and "Learn to Read!" books (aoe_target with direct_damage) come from
 * specs/deranged_archaeologist.toml (BossSpecEngine); drops from table 7806. Fossil Island itself
 * needs Bone Voyage (its barge), so the quest unlock is kept.
 */
object DerangedArchaeologistSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<DerangedArchaeologistSpawns>("spawns.toml")
    }
}
