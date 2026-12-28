package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.SpecHitByItem
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.type.TypeListMap
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.ScriptContext

/**
 * A quest boss's `[[npc.hit_by_items]]` (SCHEMA.md): each player's hit on him does the share of the first row its item
 * matches, else `hit_otherwise_percent`. It is his npc's one rule for hits on him, under all his names, with the
 * quest's own after it. Where it comes in the chain: the player's hit is rolled and made with every bonus of theirs
 * (their max hit included), then this share is taken of it as it is queued, then the quest's `onHit`, then the npc's
 * cache armour; what lands takes at most the hitpoints he has left.
 */
public class BossItemHits @Inject constructor(private val types: TypeListMap, private val players: PlayerList) {
    /**
     * [onHit]: the quest's rule, after this one. [refused]: told of a player's hit that matched no row while
     * `hit_otherwise_percent` is 0, for every such hit (Lucien's "mind trick": the quest ends the attack and says why;
     * Tanglefoot's "I can't deal any damage...").
     */
    public fun start(
        script: ScriptContext,
        spec: BossSpec,
        onHit: (Npc, HitBuilder) -> Unit,
        refused: ((Npc, Player) -> Unit)?,
    ) {
        val boss = spec.npc
        if (refused != null && boss.hitOtherwisePercent != 0) {
            throw BossSpecException("boss spec ${spec.key}: refused is for a boss whom nothing else hurts (hit_otherwise_percent = 0)")
        }
        val rows = boss.hitByItems.map { row -> row to row.objs.map { obj(spec, it) } }
        for (name in boss.names) {
            val type =
                types.npcs.types.values.firstOrNull { it.internalName == name }
                    ?: throw BossSpecException("boss spec ${spec.key}: unknown npc '$name'")
            script.onModifyNpcHit(type) {
                if (hit.isFromPlayer) {
                    val player = hit.sourceUid?.let { PlayerUid(it).resolve(players) }
                    val row = rows.firstOrNull { (each, objs) -> objs.any { matches(each, it, hit, player) } }?.first
                    hit.damage = BossAttackRules.itemDamage(boss, row, hit.damage)
                    if (row == null && refused != null && player != null) refused(npc, player)
                }
                onHit(npc, hit)
            }
        }
    }

    private fun matches(row: SpecHitByItem, obj: ObjType, hit: HitBuilder, player: Player?): Boolean =
        when (row.slot) {
            BossAttackRules.SLOT_WEAPON -> hit.isRighthandObj(obj)
            BossAttackRules.SLOT_AMMO_OR_SPELL -> hit.isSecondaryObj(obj)
            BossAttackRules.SLOT_WORN -> player != null && obj in player.worn
            else -> false
        }

    private fun obj(spec: BossSpec, name: String): ObjType =
        types.objs.types.values.firstOrNull { it.internalName == name }
            ?: throw BossSpecException("boss spec ${spec.key}: hit_by_items names an unknown obj '$name'")
}
