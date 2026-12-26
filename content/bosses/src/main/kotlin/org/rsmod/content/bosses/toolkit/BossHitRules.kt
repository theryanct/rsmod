package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.player.hit.modifier.PlayerHitModifier
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.player.hit.modifier.StandardPlayerHitModifier
import org.rsmod.api.player.hit.modifier.ThroughPrayerHitModifier
import org.rsmod.api.script.onEvent
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.game.entity.Npc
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
        // The content modifiers, as StandardPlayerHitModifier runs them after its prayer (PlayerHitModifiers.apply is
        // internal to the api): the share is already taken, so the rest goes through as a prayer-proof hit would.
        asSpecialHit { with(ThroughPrayerHitModifier) { modify(target) } }
    }
}

/** A special's hit that the protection prayer meets as any hit: [StandardPlayerHitModifier], marked a special's. */
public object SpecialStandardHitModifier : PlayerHitModifier {
    override fun HitBuilder.modify(target: Player) {
        asSpecialHit { with(StandardPlayerHitModifier) { modify(target) } }
    }
}

/** A special's hit that no prayer weakens: [ThroughPrayerHitModifier], marked a special's. */
public object SpecialThroughPrayerHitModifier : PlayerHitModifier {
    override fun HitBuilder.modify(target: Player) {
        asSpecialHit { with(ThroughPrayerHitModifier) { modify(target) } }
    }
}

/**
 * Runs [modify] marked as a special's hit: a plain attack's give-back ([BossHitRulesScript], `prayer_blocks`) isn't for
 * it, as it would take that attack's rolled damage.
 */
private inline fun asSpecialHit(modify: () -> Unit) {
    specialHit = true
    try {
        modify()
    } finally {
        specialHit = false
    }
}

/** While a special's hit runs the content modifiers ([asSpecialHit]): not a plain attack's. */
private var specialHit = false

internal fun prayed(type: HitType, target: Player): Boolean =
    when (type) {
        HitType.Melee -> target.vars[varbits.protect_from_melee] == 1
        HitType.Ranged -> target.vars[varbits.protect_from_missiles] == 1
        HitType.Magic -> target.vars[varbits.protect_from_magic] == 1
        HitType.Typeless -> false
    }

/**
 * Three rules of a listed boss's hits, each only for the specs that use it (see SCHEMA.md):
 * - `[[attacks]] prayer_blocks`: a plain attack of that style that the protection prayer only weakens (Vardorvis's
 *   melee: 75). The combat code has already taken it all away by then: the rolled damage is kept as the attack is
 *   queued (NpcAttackHitEvent) and given back, less the share, when the hit lands.
 * - `[npc] heal_percent`: he heals this share of the damage each of his hits deals the player, rounded down, as it
 *   lands (Vardorvis: 50).
 * - `[npc] hp_scaled`: these levels go in a straight line from his own (full hitpoints) to the given one (none
 *   left), set each time a hit lands on him and again at his spawn (Vardorvis: Strength up to 360, Defence down to 145).
 */
public class BossHitRulesScript @Inject constructor(private val npcList: NpcList) : PluginScript() {
    /** Npc name -> style -> the share the prayer takes away. */
    private val shares = HashMap<String, Map<HitType, Int>>()

    /** Npc name -> `heal_percent`. */
    private val heals = HashMap<String, Int>()

    /** Npc name -> `hp_scaled`. */
    private val scaled = HashMap<String, Map<String, Int>>()

    /** Rolled damage per (npc slot, target), in queue order. */
    private val pending = HashMap<Long, ArrayDeque<Int>>()

    override fun ScriptContext.startup() {
        for (spec in BossSpecLoader.loadAll()) {
            val names = listOf(spec.npc.main) + spec.npc.variants
            val byStyle = shares(spec)
            if (byStyle.isNotEmpty()) for (name in names) shares[name] = byStyle
            spec.npc.healPercent?.let { percent -> for (name in names) heals[name] = percent }
            if (spec.npc.hpScaled.isNotEmpty()) {
                for (name in names) scaled[name] = spec.npc.hpScaled
                BossArenas.onSpawn(spec.key) { npc -> scale(npc) }
                // A reset heals him in place: his levels go back with it.
                BossArenas.onReset(spec.key) { for (npc in npcList) if (npc.type.internalName in names) scale(npc) }
            }
        }
        // A quest's boss: only `prayer_blocks` (Robert the Strong's arrows, partly through Protect from Missiles).
        for (spec in BossSpecLoader.loadQuestBosses()) {
            val byStyle = shares(spec)
            if (byStyle.isNotEmpty()) for (name in listOf(spec.npc.main) + spec.npc.variants) shares[name] = byStyle
        }
        if (shares.isNotEmpty()) {
            onEvent<NpcAttackHitEvent> {
                val byStyle = shares[npc.type.internalName ?: return@onEvent] ?: return@onEvent
                if (type !in byStyle) return@onEvent
                pending.getOrPut(key(npc.slotId, target)) { ArrayDeque() }.addLast(damage)
            }
        }
        if (shares.isNotEmpty() || heals.isNotEmpty()) PlayerHitModifiers.register { target -> landing(this, target) }
        if (scaled.isNotEmpty()) {
            onEvent<NpcHitEvents.AnyImpact> { if ((npc.type.internalName ?: return@onEvent) in scaled) scale(npc) }
        }
    }

    private fun landing(hit: HitBuilder, target: Player) {
        if (!hit.isFromNpc) return
        val slot = hit.sourceSlot ?: return
        val npc = npcList[slot] ?: return
        val name = npc.type.internalName ?: return
        val percent = shares[name]?.get(hit.type)
        if (percent != null && !specialHit) {
            val rolled = pending[key(slot, target)]?.removeFirstOrNull()
            if (rolled != null && prayed(hit.type, target)) hit.damage = rolled * (100 - percent) / 100
        }
        val heal = heals[name] ?: return
        if (hit.damage <= 0 || npc.hitpoints <= 0 || !BossArenas.isBoss(npc)) return
        npc.hitpoints = minOf(npc.baseHitpointsLvl, npc.hitpoints + BossSolo.heal(npc, hit.damage * heal / 100))
        scale(npc)
    }

    /** [npc]'s `hp_scaled` levels for his hitpoints now. */
    private fun scale(npc: Npc) {
        val levels = scaled[npc.type.internalName ?: return] ?: return
        val max = npc.baseHitpointsLvl.coerceAtLeast(1)
        val missing = (max - npc.hitpoints).coerceIn(0, max)
        for ((stat, to) in levels) {
            val from = baseLevel(npc, stat)
            val level = from + Math.round((to - from) * missing.toDouble() / max).toInt()
            when (stat) {
                "attack" -> npc.attackLvl = level
                "strength" -> npc.strengthLvl = level
                "defence" -> npc.defenceLvl = level
                "magic" -> npc.magicLvl = level
                "ranged" -> npc.rangedLvl = level
            }
        }
    }

    private fun baseLevel(npc: Npc, stat: String): Int =
        when (stat) {
            "attack" -> npc.type.attack
            "strength" -> npc.type.strength
            "defence" -> npc.type.defence
            "magic" -> npc.type.magic
            else -> npc.type.ranged
        }

    private fun key(npcSlot: Int, target: Player): Long = (npcSlot.toLong() shl 32) or target.slotId.toLong()

    public companion object {
        /** The levels `hp_scaled` may move. */
        public val SCALED_STATS: Set<String> = setOf("attack", "strength", "defence", "magic", "ranged")

        /** The style -> share of [spec]'s attacks with `prayer_blocks` (the loader keeps one share per style). */
        public fun shares(spec: BossSpec): Map<HitType, Int> =
            spec.attacks.mapNotNull { a ->
                val share = a.prayerBlocks ?: return@mapNotNull null
                val type = BossAttackRules.styleType(a.style) ?: return@mapNotNull null
                type to share
            }.toMap()

        /** [hp] of [max]: the level `hp_scaled` gives a stat going [from] -> [to] (tests). */
        public fun scaledLevel(from: Int, to: Int, hp: Int, max: Int): Int =
            from + Math.round((to - from) * (max - hp).coerceIn(0, max).toDouble() / max).toInt()
    }
}
