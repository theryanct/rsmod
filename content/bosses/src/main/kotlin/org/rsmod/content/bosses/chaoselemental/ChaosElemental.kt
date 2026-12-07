package org.rsmod.content.bosses.chaoselemental

import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder

/**
 * The Chaos Elemental: everything else is data. Discord, Confusion (player_teleport) and Madness
 * (unequip) come from specs/chaos_elemental.toml (BossSpecEngine); drops from table 2054; the pet
 * from pets.tsv.
 */
object ChaosElementalSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<ChaosElementalSpawns>("spawns.toml")
    }
}
