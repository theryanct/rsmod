package org.rsmod.content.quests.recipefordisaster.finale

import jakarta.inject.Inject
import org.rsmod.api.config.refs.varns
import org.rsmod.api.npc.vars.intVarn
import org.rsmod.api.npc.vars.typePlayerUidVarn
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.blocks.ownerKey
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitBuilder

/**
 * A finale boss belongs to the player it was spawned for: nobody else can hurt it, and it fights nobody
 * else. Authored (not Wiki): in OSRS the arena is each player's own, so the question never comes up; here
 * everyone shares one.
 */
class FinaleOwner @Inject constructor(private val spawns: TempSpawns, private val players: PlayerList) {
    private var Npc.aggressivePlayer by typePlayerUidVarn(varns.aggressive_player)
    private var Npc.lastCombat: Int by intVarn(varns.lastcombat)

    /**
     * Keeps [boss] down as being in combat with [owner]. The arena is single-way combat, so the game then
     * refuses everyone else's attacks and spells with its own "Someone else is fighting that.".
     */
    fun claim(boss: Npc, owner: Player) {
        boss.aggressivePlayer = owner.uid
        boss.lastCombat = owner.currentMapClock
    }

    /**
     * What gets past [claim] (an area spell, a thrall, a cannon): another player's [hit] on [boss] does
     * nothing, and doesn't turn the boss on them.
     */
    fun refuse(boss: Npc, hit: HitBuilder) {
        if (!hit.isFromPlayer) return
        val ownerKey = spawns.ownerOf(boss) ?: return
        if (hit.sourceSlot?.let { players[it] }?.ownerKey == ownerKey) return
        hit.damage = 0
        boss.aggressivePlayer = players.firstOrNull { it.ownerKey == ownerKey }?.uid
    }
}
