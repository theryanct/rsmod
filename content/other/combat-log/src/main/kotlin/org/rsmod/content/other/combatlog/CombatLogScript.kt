package org.rsmod.content.other.combatlog

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import kotlin.math.ceil
import org.rsmod.api.combat.commons.npc.attackRate
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ryan 2026-12-07: every attack goes to `.data/logs/combat.log` (logger `combat`, see logback), one
 * line per queued hit:
 *
 * `HIT t=<tick> <source> -> <target> type=<style> roll=<hit|miss|-> dmg=<damage>/<max|-> spec=<name|->
 * pray=<target's overhead> delay=<ticks>`
 *
 * plus a `SPEC` line each time a boss special fires. Two checks go to gameplay-problems.log (WARN):
 * - `COMBAT_CADENCE`: an npc attacks again sooner than its attack rate, or a player attacks before
 *   their previous attack's delay ran out.
 * - `SPEC_RATE`: a boss special fires more often than its spec trigger allows (`after_attacks`:
 *   fewer basic attacks between specials than the minimum; `on_attack_percent` /
 *   `on_hit_chance`: far more fires in the last [WINDOW] attacks / hits than the odds give).
 *
 * Why (manager): the Chaos Fanatic disarmed about every 9 s and nothing in the logs could show his
 * attack speed. Cheap by design: a few map lookups per attack, async appender.
 */
class CombatLogScript
@Inject
constructor(
    private val npcList: NpcList,
    private val players: PlayerList,
    private val mapClock: MapClock,
) : PluginScript(), CombatListener {
    private class Roll(val tick: Int, var style: String, var success: Boolean?, var max: Int?)

    private class SpecFire(val tick: Int, val name: String)

    private class NpcStats {
        var lastAttack = -1
        var attacks = 0
        var hitsTaken = 0
        /** Attack count at the last `after_attacks` special. */
        var attacksAtSpecial = -1
        /** special name -> attack (or hit) counts at each fire, newest last. */
        val fires = HashMap<String, ArrayDeque<Int>>()
    }

    private val rolls = HashMap<Long, Roll>()
    private val specs = HashMap<Long, SpecFire>()
    private val npcStats = HashMap<Long, NpcStats>()
    private val playerDelay = HashMap<Long, Pair<Int, Int>>()
    private val throttle = HashMap<String, Int>()

    private val tick: Int
        get() = mapClock.cycle

    override fun ScriptContext.startup() {
        CombatHooks.listener = this@CombatLogScript
    }

    override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {
        roll(source, style).success = success
        if (source is Npc) npcAttacked(source)
    }

    override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {
        roll(source, style).max = max
    }

    private fun roll(source: PathingEntity, style: String): Roll {
        val key = key(source)
        val current = rolls[key]
        if (current != null && current.tick == tick) {
            current.style = style
            return current
        }
        if (rolls.size > MAX_KEYS) rolls.entries.removeIf { tick - it.value.tick > STALE }
        return Roll(tick, style, null, null).also { rolls[key] = it }
    }

    override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
        val source = source(hit)
        val now = tick
        if (target is Npc) stats(target).hitsTaken++
        if (!logger.isInfoEnabled) return
        val sourceKey = source?.let(::key)
        val roll = sourceKey?.let { rolls[it] }?.takeIf { it.tick == now }
        val spec = sourceKey?.let { specs[it] }?.takeIf { now - it.tick <= SPEC_ATTRIBUTION }
        val rolled =
            when (roll?.success) {
                true -> "hit"
                false -> "miss"
                null -> "-"
            }
        logger.info {
            "HIT t=$now ${describe(source)} -> ${describe(target)} type=${hit.type} roll=$rolled " +
                "dmg=${hit.damage}/${roll?.max ?: "-"} spec=${spec?.name ?: "-"} " +
                "pray=${prayer(target)} delay=$delay"
        }
    }

    override fun attackDelay(player: Player, cycles: Int) {
        val key = key(player)
        val now = tick
        val previous = playerDelay.put(key, now to cycles)
        if (previous == null) return
        val (lastTick, lastCycles) = previous
        val gap = now - lastTick
        // gap 0: one attack setting its clock twice (a special after the basic setup) is fine.
        if (gap in 1 until lastCycles) {
            warnThrottled("cadence:${player.username}", CADENCE_THROTTLE) {
                "COMBAT_CADENCE player=${player.username} at=${player.coords} attacked after $gap " +
                    "ticks, previous attack set a $lastCycles-tick delay"
            }
        }
    }

    private fun npcAttacked(npc: Npc) {
        val stats = stats(npc)
        val now = tick
        val gap = now - stats.lastAttack
        // gap 0: one attack rolling several targets (aoe) or several rolls (multi-hit).
        if (gap == 0) return
        val rate = runCatching { npc.attackRate() }.getOrDefault(0)
        if (stats.lastAttack >= 0 && rate > 0 && gap < rate) {
            warnThrottled("cadence:${npc.visType.id}", CADENCE_THROTTLE) {
                "COMBAT_CADENCE ${describe(npc)} attacked after $gap ticks, attack rate $rate"
            }
        }
        stats.lastAttack = now
        stats.attacks++
    }

    override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
        val now = tick
        specs[key(source)] = SpecFire(now, name)
        logger.info { "SPEC t=$now ${describe(source)} name=$name trigger=$trigger" }
        if (source !is Npc) return
        val stats = stats(source)
        val afterAttacks = trigger["after_attacks"] as? List<*>
        val percent = (trigger["on_attack_percent"] as? Number)?.toDouble()
        val chance = (trigger["on_hit_chance"] as? Number)?.toDouble()
        when {
            afterAttacks != null -> {
                val min = (afterAttacks.firstOrNull() as? Number)?.toInt() ?: return
                val since = stats.attacks - stats.attacksAtSpecial
                if (stats.attacksAtSpecial >= 0 && since < min) {
                    specRate(source, name) {
                        "only $since basic attacks since the last special, trigger after_attacks=$afterAttacks"
                    }
                }
                stats.attacksAtSpecial = stats.attacks
            }
            percent != null -> {
                val limit = maxOf(MIN_LIMIT, ceil(WINDOW * percent / 100.0 * SLACK).toInt())
                val inWindow = recordFire(stats, name, stats.attacks)
                if (inWindow > limit) {
                    specRate(source, name) {
                        "$inWindow fires in the last $WINDOW attacks, on_attack_percent=$percent allows ~$limit"
                    }
                }
            }
            chance != null && chance > 0 -> {
                val limit = maxOf(MIN_LIMIT, ceil(WINDOW / chance * SLACK).toInt())
                val inWindow = recordFire(stats, name, stats.hitsTaken)
                if (inWindow > limit) {
                    specRate(source, name) {
                        "$inWindow fires in the last $WINDOW hits taken, on_hit_chance=1/${chance.toInt()} allows ~$limit"
                    }
                }
            }
        }
    }

    /** Records a fire at [count] (attacks or hits) and returns the fires within the last [WINDOW]. */
    private fun recordFire(stats: NpcStats, name: String, count: Int): Int {
        val fires = stats.fires.getOrPut(name) { ArrayDeque() }
        fires.addLast(count)
        while (fires.isNotEmpty() && count - fires.first() >= WINDOW) fires.removeFirst()
        return fires.size
    }

    private inline fun specRate(npc: Npc, name: String, crossinline detail: () -> String) {
        warnThrottled("spec:${npc.visType.id}:$name", SPEC_THROTTLE) {
            "SPEC_RATE ${describe(npc)} special=$name: ${detail()}"
        }
    }

    private inline fun warnThrottled(key: String, ticks: Int, crossinline message: () -> String) {
        val now = tick
        val last = throttle[key]
        if (last != null && now - last < ticks) return
        throttle[key] = now
        logger.warn { message() }
    }

    private fun stats(npc: Npc): NpcStats {
        if (npcStats.size > MAX_KEYS) npcStats.entries.removeIf { tick - it.value.lastAttack > STALE * 10 }
        return npcStats.getOrPut(key(npc)) { NpcStats() }
    }

    private fun source(hit: Hit): PathingEntity? =
        runCatching {
                when {
                    hit.isFromNpc -> hit.resolveNpcSource(npcList)
                    hit.isFromPlayer -> hit.resolvePlayerSource(players)
                    else -> null
                }
            }
            .getOrNull()

    private fun key(entity: PathingEntity): Long =
        when (entity) {
            is Player -> PLAYER_FLAG or (entity.username.hashCode().toLong() and 0xFFFFFFFFL)
            else -> System.identityHashCode(entity).toLong() and 0xFFFFFFFFL
        }

    private fun describe(entity: PathingEntity?): String =
        when (entity) {
            null -> "-"
            is Player -> "player=${entity.username}"
            is Npc ->
                "npc=${entity.visType.id}:${entity.visType.internalName ?: entity.visType.name} " +
                    "at=${entity.coords}"
            else -> "entity=$entity"
        }

    private fun prayer(target: PathingEntity): String =
        when (target) {
            is Player ->
                when (val icon = target.overheadIcon) {
                    null -> "none"
                    0 -> "melee"
                    1 -> "missiles"
                    2 -> "magic"
                    else -> "icon$icon"
                }
            else -> "-"
        }

    private companion object {
        private val logger = InlineLogger("combat")
        private const val PLAYER_FLAG = 1L shl 40
        /** A spec fired this many ticks before a hit is named on that hit (telegraphs, repeats). */
        private const val SPEC_ATTRIBUTION = 3
        private const val WINDOW = 50
        /** Over the odds by this factor before SPEC_RATE (random runs are fine). */
        private const val SLACK = 2.5
        private const val MIN_LIMIT = 4
        private const val CADENCE_THROTTLE = 100
        private const val SPEC_THROTTLE = 500
        private const val MAX_KEYS = 20_000
        private const val STALE = 50
    }
}
