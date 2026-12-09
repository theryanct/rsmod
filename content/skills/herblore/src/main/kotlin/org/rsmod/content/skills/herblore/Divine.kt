package org.rsmod.content.skills.herblore

import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statAdd
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.stat.statHeal
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.stat.StatType

/**
 * Divine potions (OSRS Wiki): for 5 minutes a boosted stat doesn't drain below the potion's
 * boost, then every stat the potion boosted drops back to its base level. The hold undoes the
 * one-point boost decay each tick ([PotionTimers.divine]); other drains still lower the stat. The
 * state is server-side (the cache's `divine*_potion_time` client timers aren't written).
 */
internal object Divine {
    const val HITPOINTS_COST = 10

    private class Hold(val level: Int, var ticks: Int)

    private val holds = HashMap<Int, HashMap<StatType, Hold>>()

    fun hold(player: Player, stat: StatType, constant: Int, percent: Int, ticks: Int) {
        val base = player.statBase(stat)
        val level = base + constant + base * percent / 100
        holds.getOrPut(player.uid.packed) { HashMap() }[stat] = Hold(level, ticks)
        player.softTimer(PotionTimers.divine, 1)
    }

    fun tick(player: Player) {
        val uid = player.uid.packed
        val held = holds[uid]
        if (held == null) {
            player.clearSoftTimer(PotionTimers.divine)
            return
        }
        val iterator = held.entries.iterator()
        while (iterator.hasNext()) {
            val (type, hold) = iterator.next()
            hold.ticks--
            val current = player.stat(type)
            if (hold.ticks <= 0) {
                val base = player.statBase(type)
                if (current > base) player.statSub(type, current - base, 0)
                iterator.remove()
                continue
            }
            if (current == hold.level - 1) player.statAdd(type, 1, 0)
        }
        if (held.isEmpty()) {
            holds.remove(uid)
            player.clearSoftTimer(PotionTimers.divine)
        }
    }
}

/**
 * Prayer regeneration potion (OSRS Wiki): one Prayer point every 12 ticks for 8 minutes, 66 points
 * in all, up to the base level. Server-side count. Another dose starts the count again. // Authored (not Wiki).
 */
internal object PrayerRegen {
    private val left = HashMap<Int, Int>()

    fun drink(player: Player, restores: Int, interval: Int) {
        left[player.uid.packed] = restores
        player.softTimer(PotionTimers.prayer_regen, interval)
    }

    fun tick(player: Player) {
        val uid = player.uid.packed
        val remaining = left[uid] ?: 0
        if (remaining <= 0) {
            left.remove(uid)
            player.clearSoftTimer(PotionTimers.prayer_regen)
            return
        }
        if (player.stat(stats.prayer) < player.statBase(stats.prayer)) {
            player.statHeal(stats.prayer, 1, 0)
        }
        if (remaining == 1) {
            left.remove(uid)
            player.clearSoftTimer(PotionTimers.prayer_regen)
        } else {
            left[uid] = remaining - 1
        }
    }
}

internal object PotionTimers : TimerReferences() {
    /** Custom timer (65510). */
    val divine = find("divine_potion_tick")

    /** Custom timer (65511). */
    val prayer_regen = find("prayer_regen_tick")
}
