package org.rsmod.content.bosses.kbd

import org.rsmod.api.type.builders.map.npc.MapNpcSpawnBuilder

/**
 * The King Black Dragon: everything else is data. Fight, levers and arena rules come from
 * specs/king_black_dragon.toml (BossArena); his four breaths from api/combat Dragonfire.kt
 * (dragonfire.tsv family "kbd"); drops from table 239; Prince Black Dragon from pets.tsv.
 */
object KingBlackDragonSpawns : MapNpcSpawnBuilder() {
    override fun onPackMapTask() {
        resourceFile<KingBlackDragonSpawns>("spawns.toml")
    }
}
