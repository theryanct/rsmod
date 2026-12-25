package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SoloScale
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * `[stats.solo]` (SCHEMA.md): a group boss scaled for one player, only for the specs that have the block.
 * - `hp_percent`: his hitpoints are that share of the cache's (the Wiki's), set at each spawn and respawn; a reset
 *   heals him to the scaled full.
 * - `damage_percent`: every hit of his on a player, after the difficulty's share, and only then capped at the
 *   player's hitpoints.
 * - `heal_percent`: read by whatever heals him ([BossSolo.heal]: his own heals and his minions' for him).
 */
public class BossSoloScaleScript @Inject constructor(private val npcList: NpcList) : PluginScript() {
    override fun ScriptContext.startup() {
        BossSolo.byNpc.clear()
        for (spec in BossSpecLoader.loadAll()) {
            if (!spec.solo.scales) continue
            for (name in spec.npc.names) BossSolo.byNpc[name] = spec.solo
            if (spec.solo.hpPercent != 100) BossArenas.onSpawn(spec.key) { npc -> BossSolo.scaleHitpoints(npc) }
        }
        if (BossSolo.byNpc.values.any { it.damagePercent != 100 }) {
            PlayerHitModifiers.register {
                if (!isFromNpc) return@register
                val npc = npcList[sourceSlot ?: return@register] ?: return@register
                val scale = BossSolo.of(npc) ?: return@register
                if (scale.damagePercent != 100 && damage > 0) damage = maxOf(1, damage * scale.damagePercent / 100)
            }
            // The share is of his whole hit: capped at the player's hitpoints after it, not before (else below 8
            // hitpoints every hit of a 25% boss would do 1).
            PlayerHitModifiers.capAfterModifiers { npc -> BossSolo.of(npc)?.let { it.damagePercent != 100 } == true }
        }
    }
}

/** The `[stats.solo]` of the boss npcs whose spec has one (by `main`, variants and `spawns_as`). */
public object BossSolo {
    internal val byNpc = HashMap<String, SoloScale>()

    public fun of(npc: Npc): SoloScale? =
        (byNpc[npc.type.internalName ?: ""] ?: byNpc[npc.visType.internalName ?: ""])?.takeIf { BossArenas.isBoss(npc) }

    /** [amount] of healing for [npc], scaled by his spec's `heal_percent` (unchanged for any other npc). */
    public fun heal(npc: Npc, amount: Int): Int = of(npc)?.heal(amount) ?: amount

    /** Sets [npc]'s hitpoints to his spec's `hp_percent` of the cache's, full. */
    internal fun scaleHitpoints(npc: Npc) {
        val scale = of(npc) ?: return
        val full = maxOf(1, npc.type.hitpoints * scale.hpPercent / 100)
        npc.baseHitpointsLvl = full
        npc.hitpoints = full
    }
}
