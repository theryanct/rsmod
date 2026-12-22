package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.player.hit.modifier.PlayerHitModifier
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.script.onEvent
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * A hit that the matching protection prayer only weakens: it takes [percent] of the damage away (a special's
 * `hits[].prayer_blocks`, Vardorvis's axes: 50).
 */
public class PartialPrayerHitModifier(private val percent: Int) : PlayerHitModifier {
    override fun HitBuilder.modify(target: Player) {
        if (prayed(type, target)) damage = damage * (100 - percent) / 100
        PlayerHitModifiers.apply(this, target)
    }
}

internal fun prayed(type: HitType, target: Player): Boolean =
    when (type) {
        HitType.Melee -> target.vars[varbits.protect_from_melee] == 1
        HitType.Ranged -> target.vars[varbits.protect_from_missiles] == 1
        HitType.Magic -> target.vars[varbits.protect_from_magic] == 1
        HitType.Typeless -> false
    }

/**
 * `[[attacks]] prayer_blocks` (see SCHEMA.md): a boss's plain attack of that style that the protection prayer only
 * weakens (Vardorvis's melee: 75). The combat code has already taken it all away by then: the rolled damage is kept
 * as the attack is queued (NpcAttackHitEvent) and given back, less the share, when the hit lands.
 */
public class BossPrayerBlockScript @Inject constructor(private val npcList: NpcList) : PluginScript() {
    /** Npc name -> style -> the share the prayer takes away. */
    private val shares = HashMap<String, Map<HitType, Int>>()

    /** Rolled damage per (npc slot, target), in queue order. */
    private val pending = HashMap<Long, ArrayDeque<Int>>()

    override fun ScriptContext.startup() {
        for (spec in BossSpecLoader.loadAll()) {
            val byStyle = shares(spec)
            if (byStyle.isEmpty()) continue
            for (name in listOf(spec.npc.main) + spec.npc.variants) shares[name] = byStyle
        }
        if (shares.isEmpty()) return
        onEvent<NpcAttackHitEvent> {
            val byStyle = shares[npc.type.internalName ?: return@onEvent] ?: return@onEvent
            if (type !in byStyle) return@onEvent
            pending.getOrPut(key(npc.slotId, target)) { ArrayDeque() }.addLast(damage)
        }
        PlayerHitModifiers.register { target -> giveBack(this, target) }
    }

    private fun giveBack(hit: HitBuilder, target: Player) {
        if (!hit.isFromNpc) return
        val slot = hit.sourceSlot ?: return
        val npc = npcList[slot] ?: return
        val percent = shares[npc.type.internalName ?: return]?.get(hit.type) ?: return
        val rolled = pending[key(slot, target)]?.removeFirstOrNull() ?: return
        if (prayed(hit.type, target)) hit.damage = rolled * (100 - percent) / 100
    }

    private fun key(npcSlot: Int, target: Player): Long = (npcSlot.toLong() shl 32) or target.slotId.toLong()

    public companion object {
        /** The style -> share of [spec]'s attacks with `prayer_blocks` (the loader keeps one share per style). */
        public fun shares(spec: BossSpec): Map<HitType, Int> =
            spec.attacks.mapNotNull { a ->
                val share = a.prayerBlocks ?: return@mapNotNull null
                val type = BossAttackRules.styleType(a.style) ?: return@mapNotNull null
                type to share
            }.toMap()
    }
}
