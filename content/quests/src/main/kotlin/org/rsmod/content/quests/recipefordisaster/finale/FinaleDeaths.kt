package org.rsmod.content.quests.recipefordisaster.finale

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.npc.access.StandardNpcAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.type.obj.ObjType

/**
 * The death of a finale boss with the Wiki's drop, or none. The generated drop tables have no row for
 * them, and an npc without a row drops bones. The drop is never noted and sends no loot notification.
 * Like the boss it is its owner's only ([FinaleOwner]): nobody else ever sees it.
 */
class FinaleDeaths
@Inject
constructor(private val death: NpcDeath, private val objRepo: ObjRepository, private val players: PlayerList) {
    suspend fun die(access: StandardNpcAccess, drop: ObjType? = null, count: Int = 1) {
        val hero = access.findHero(players)
        val at = access.coords
        death.deathNoDrops(access)
        if (drop == null || hero == null) return
        val ticks = constants.lootdrop_duration
        repeat(count) { objRepo.add(drop, at, ticks, hero, 1, reveal = ticks * 2) }
    }
}

internal object FinaleDrops : ObjReferences() {
    /** Wiki "Agrith-Na-Na": always. */
    val banana = find("banana")
    /** Wiki "Flambeed" and "Culinaromancer": always. */
    val cake = find("cake")
    /** Wiki "Karamel": always. */
    val choc_ice = find("elid_choc_ice")
    /** Wiki "Dessourt": always. */
    val chocolate_dust = find("chocolate_dust")
}
