package org.rsmod.content.bosses.toolkit

import jakarta.inject.Inject
import org.rsmod.api.player.output.mes
import org.rsmod.api.random.GameRandom
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecSpecial
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.isType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.seq.SeqTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Runs every boss spec's `[[specials]]` (SCHEMA.md). One engine for all bosses: a spec names an
 * effect from the vocabulary and its params; unique mechanics are named Kotlin hooks, never forks.
 *
 * Built so far: `burrow`, `teleport`, `heal` (triggered `on_hit_chance` within `hp_between`). A spec
 * using an effect or trigger that is not built yet fails boot, so nothing silently does nothing.
 */
public class BossSpecEngineScript
@Inject
constructor(
    private val random: GameRandom,
    private val collision: CollisionFlagMap,
    private val players: PlayerList,
    private val seqTypes: SeqTypeList,
) : PluginScript() {
    private val seqsByName by lazy { seqTypes.values.associateBy { it.internalName } }

    override fun ScriptContext.startup() {
        for (spec in BossSpecLoader.loadAll()) {
            for (special in spec.specials) {
                if (special.effect !in BUILT_EFFECTS) {
                    throw BossSpecException("boss spec ${spec.key}: effect '${special.effect}' is not built yet")
                }
                val unbuilt = special.trigger.keys - BUILT_TRIGGERS
                if (unbuilt.isNotEmpty()) {
                    throw BossSpecException("boss spec ${spec.key}: trigger $unbuilt is not built yet")
                }
            }
            val onHit = spec.specials.filter { "on_hit_chance" in it.trigger }
            if (onHit.isEmpty()) continue
            BossHitHooks.register(spec.npc.main, "spec:${spec.key}") {
                if (!hit.isFromPlayer || hit.type == HitType.Typeless || npc.hitpoints <= 0) {
                    return@register
                }
                val attacker = hit.resolvePlayerSource(players)
                val special = onHit.firstOrNull { rolls(npc, it) } ?: return@register
                fire(spec, special, npc, attacker)
            }
        }
    }

    private fun rolls(npc: Npc, special: SpecSpecial): Boolean {
        val range = special.trigger["hp_between"] as? List<*>
        if (range != null) {
            val percent = npc.hitpoints * 100 / npc.baseHitpointsLvl.coerceAtLeast(1)
            val lo = (range[0] as Number).toInt()
            val hi = (range[1] as Number).toInt()
            if (percent !in lo..hi) return false
        }
        val chance = (special.trigger["on_hit_chance"] as Number).toInt()
        return BossSpecEngine.alwaysTrigger || random.of(chance) == 0
    }

    private fun fire(spec: BossSpec, special: SpecSpecial, npc: Npc, attacker: Player?) {
        BossSpecEngine.fired += "${spec.key}:${special.name}"
        when (special.effect) {
            "burrow",
            "teleport" -> relocate(special, npc, attacker)
            "heal" -> heal(special, npc)
        }
    }

    /** `burrow`/`teleport`: out anim, optional light dousing, drop targets, move, in anim. */
    private fun relocate(special: SpecSpecial, npc: Npc, attacker: Player?) {
        val p = special.params
        anim(npc, p["out_anim"])
        if (p["douse_lights"] == true) {
            for (player in players) {
                if (player.coords.level != npc.coords.level) continue
                if (npc.coords.chebyshevDistance(player.coords) > npc.type.size) continue
                if (BossLights.douse(player)) {
                    player.mes(p["douse_message"] as? String ?: "Your light source has been extinguished!")
                }
            }
        }
        if (p["clear_target"] != false) attacker?.clearInteraction()
        val minDistance = (p["min_distance"] as? Number)?.toInt() ?: 0
        val spots =
            (p["spots"] as List<*>)
                .map { s -> (s as List<*>).map { (it as Number).toInt() } }
                .map { CoordGrid(it[0], it[1], it.getOrElse(2) { 0 }) }
                .filter { it.chebyshevDistance(npc.coords) > minDistance }
        if (spots.isEmpty()) return
        npc.resetMode()
        npc.telejump(collision, spots[random.of(spots.size)])
        anim(npc, p["in_anim"])
    }

    private fun heal(special: SpecSpecial, npc: Npc) {
        val p = special.params
        val max = npc.baseHitpointsLvl
        val amount =
            (p["amount"] as? Number)?.toInt() ?: ((p["percent"] as? Number)?.toInt() ?: 0) * max / 100
        npc.hitpoints = (npc.hitpoints + amount).coerceAtMost(max)
    }

    private fun anim(npc: Npc, name: Any?) {
        val seq = (name as? String)?.let { seqsByName[it] } ?: return
        npc.anim(seq)
    }

    private companion object {
        val BUILT_EFFECTS = setOf("burrow", "teleport", "heal")
        val BUILT_TRIGGERS = setOf("on_hit_chance", "hp_between")
    }
}

/** Test seams for the generated spec tests. */
public object BossSpecEngine {
    /** Every special fired, as "boss:special" (tests assert each fires). */
    public val fired: MutableList<String> = ArrayList()

    /** Tests: every on-hit chance roll succeeds. */
    public var alwaysTrigger: Boolean = false
}

/** Open light sources a boss's dirt or water can put out, to their unlit form (lanterns are covered). */
public object BossLights : ObjReferences() {
    private val open: Map<ObjType, ObjType> =
        mapOf(
            find("lit_candle") to find("unlit_candle"),
            find("lit_black_candle") to find("unlit_black_candle"),
            find("torch_lit") to find("torch_unlit"),
            find("oil_lamp_lit") to find("oil_lamp_unlit"),
        )

    /** Puts out [player]'s open lights; true if any went out. */
    public fun douse(player: Player): Boolean {
        var changed = false
        for ((slot, obj) in player.inv.objs.withIndex()) {
            if (obj == null) continue
            val unlit = open.entries.firstOrNull { obj.isType(it.key) }?.value ?: continue
            player.inv[slot] = InvObj(unlit, obj.count)
            changed = true
        }
        return changed
    }
}
