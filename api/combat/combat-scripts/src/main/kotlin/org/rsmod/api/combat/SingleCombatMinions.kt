package org.rsmod.api.combat

import org.rsmod.game.entity.Npc

/**
 * Minions a player may attack in single-way combat while their boss is the one attacking them; any
 * other second npc is refused ("I'm already under attack."). A fixed table, by npc internal name.
 *
 * Vorkath's zombified spawn: he freezes the player, sends it and is immune until it dies, so it has to
 * be attackable (Wiki "Vorkath/Strategies": "Casting Crumble Undead will instantly kill the spawn";
 * "Zombified Spawn": it can also be killed with a blowpipe or trident).
 */
internal object SingleCombatMinions {
    private val bossByMinion = mapOf("vorkath_spawn" to "vorkath")

    fun allows(attacker: Npc?, target: Npc): Boolean {
        val boss = target.visType.internalName?.let(bossByMinion::get) ?: return false
        return attacker?.visType?.internalName == boss
    }
}
