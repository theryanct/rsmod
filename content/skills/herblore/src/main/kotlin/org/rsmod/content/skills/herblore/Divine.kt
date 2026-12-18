package org.rsmod.content.skills.herblore

import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statAdd
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.stat.statHeal
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.varbit.VarBitType

/**
 * Divine potions (OSRS Wiki): for 5 minutes a boosted stat doesn't drain below the potion's
 * boost, then every stat the potion boosted drops back to its base level. The hold undoes the
 * one-point boost decay each tick ([PotionTimers.divine]); other drains still lower the stat.
 *
 * Client timer: each potion has its own cache varbit (`divineattack_potion_time` ...
 * `divinebattlemage_potion_time`, [DivineVarBits]), counted in ticks. Source (Joshua-F/osrs-dumps):
 * `[proc,buff_bar_get_value]` returns the varbit's value as is for the divine buff structs
 * (struct_3094..3101), whose `param_1277` is 4, and `[proc,buff_bar_time_to_cycles]` turns type 4
 * into value * 30 client cycles, one tick each (stamina's struct_3086 and antifire's struct_3102
 * are the same type 4, which is why [Stamina.UNIT_TICKS] and [Antifire.UNIT_TICKS] multiply by 10
 * and 30). The varbits are 9 bits (dump.varbit), so 500 fits. The drink sets the potion's varbit
 * to its ticks; it counts down one a tick with the hold and reaches 0 as the hold ends. The super
 * combat, bastion and battlemage potions set only their own varbit: the buff bar hides the
 * attack / strength / defence / ranging / magic ones while those are on.
 */
internal object Divine {
    const val HITPOINTS_COST = 10

    private class Hold(val level: Int, var ticks: Int)

    private val holds = HashMap<Int, HashMap<StatType, Hold>>()

    /** Sets the client timer varbit named [timer] to [ticks] (see the KDoc). */
    fun start(player: Player, timer: String, ticks: Int) {
        VarPlayerIntMapSetter.set(player, DivineVarBits.byName.getValue(timer), ticks)
        player.softTimer(PotionTimers.divine, 1)
    }

    fun hold(player: Player, stat: StatType, constant: Int, percent: Int, ticks: Int) {
        val base = player.statBase(stat)
        val level = base + constant + base * percent / 100
        holds.getOrPut(player.uid.packed) { HashMap() }[stat] = Hold(level, ticks)
        player.softTimer(PotionTimers.divine, 1)
    }

    fun tick(player: Player) {
        val timing = countDownTimers(player)
        val uid = player.uid.packed
        val held = holds[uid]
        if (held == null) {
            if (!timing) player.clearSoftTimer(PotionTimers.divine)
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
            if (!timing) player.clearSoftTimer(PotionTimers.divine)
        }
    }

    /** One tick off every running divine timer varbit; true while any is still above 0. */
    private fun countDownTimers(player: Player): Boolean {
        var running = false
        for (varbit in DivineVarBits.all) {
            val left = player.vars[varbit]
            if (left <= 0) continue
            VarPlayerIntMapSetter.set(player, varbit, left - 1)
            if (left - 1 > 0) running = true
        }
        return running
    }

    /**
     * At login: the holds live in memory only, so a saved timer varbit would show a timer for an
     * effect that is gone. Clear them. // Authored (not Wiki): logout behaviour is unsourced.
     */
    fun clearTimers(player: Player) {
        for (varbit in DivineVarBits.all) {
            if (player.vars[varbit] != 0) VarPlayerIntMapSetter.set(player, varbit, 0)
        }
    }

    /**
     * Ends every divine effect: the holds, the timer varbits and the tick. Boosted stats are left
     * as they are (a death restores them itself).
     *
     * On death: Wiki "Update:Misc Galore & Yama Tweaks" (11 June 2025), "Prayer Regeneration
     * Potions now reset in the same way that Divine Potions and the Saturated Heart do", on death
     * or in minigames that reset stats.
     *
     * On logout. // Authored (not Wiki): the Wiki doesn't say whether the effect survives a logout,
     * and the holds aren't saved (no save-format change), so the hold and its varbit end together
     * rather than a stale hold coming back on the next divine drink.
     */
    fun clear(player: Player) {
        holds.remove(player.uid.packed)
        clearTimers(player)
        player.clearSoftTimer(PotionTimers.divine)
    }
}

/**
 * Prayer regeneration potion (OSRS Wiki): one Prayer point every 12 ticks for 8 minutes, 66 points
 * in all, up to the base level. Another dose starts the count again. // Authored (not Wiki).
 *
 * The count left is the cache varbit `prayer_regeneration_potion_timer` ([PrayerRegenVarBits]), in
 * 12-tick units: Joshua-F/osrs-dumps `[proc,buff_bar_get_value]` shows struct_1014 (Prayer
 * Regeneration) as `buff_bar_timecalc_iteration(.., %prayer_regeneration_potion_timer, 12)`, i.e.
 * the varbit * 12, and its `param_1277` 4 means ticks (see [Divine]). 8 bits, so 66 fits. One
 * unit is one restore, so the drink sets it to the Wiki's 66 and each restore takes one off.
 */
internal object PrayerRegen {
    fun drink(player: Player, restores: Int, interval: Int) {
        VarPlayerIntMapSetter.set(player, PrayerRegenVarBits.timer, restores)
        player.softTimer(PotionTimers.prayer_regen, interval)
    }

    fun tick(player: Player) {
        val remaining = player.vars[PrayerRegenVarBits.timer]
        if (remaining <= 0) {
            player.clearSoftTimer(PotionTimers.prayer_regen)
            return
        }
        if (player.stat(stats.prayer) < player.statBase(stats.prayer)) {
            player.statHeal(stats.prayer, 1, 0)
        }
        VarPlayerIntMapSetter.set(player, PrayerRegenVarBits.timer, remaining - 1)
        if (remaining == 1) player.clearSoftTimer(PotionTimers.prayer_regen)
    }

    /** At login, as [Divine.clearTimers]: the timer isn't running. // Authored (not Wiki). */
    fun clearTimer(player: Player) {
        if (player.vars[PrayerRegenVarBits.timer] != 0) {
            VarPlayerIntMapSetter.set(player, PrayerRegenVarBits.timer, 0)
        }
    }

    /**
     * Ends the effect: the varbit and the restore tick. On death, Wiki "Prayer regeneration potion"
     * changes (11 June 2025): "Prayer regeneration potions now reset on death or when a player
     * engages in minigames that reset their stats." On logout, as [Divine.clear] // Authored (not
     * Wiki): unsourced, and the timer isn't saved.
     */
    fun clear(player: Player) {
        clearTimer(player)
        player.clearSoftTimer(PotionTimers.prayer_regen)
    }
}

internal object DivineVarBits : VarBitReferences() {
    val attack = find("divineattack_potion_time")
    val strength = find("divinestrength_potion_time")
    val defence = find("divinedefence_potion_time")
    val range = find("divinerange_potion_time")
    val magic = find("divinemagic_potion_time")
    val combat = find("divinecombat_potion_time")
    val bastion = find("divinebastion_potion_time")
    val battlemage = find("divinebattlemage_potion_time")

    val all: List<VarBitType> by lazy {
        listOf(attack, strength, defence, range, magic, combat, bastion, battlemage)
    }

    val byName: Map<String, VarBitType> by lazy {
        mapOf(
            "divineattack_potion_time" to attack,
            "divinestrength_potion_time" to strength,
            "divinedefence_potion_time" to defence,
            "divinerange_potion_time" to range,
            "divinemagic_potion_time" to magic,
            "divinecombat_potion_time" to combat,
            "divinebastion_potion_time" to bastion,
            "divinebattlemage_potion_time" to battlemage,
        )
    }
}

internal object PrayerRegenVarBits : VarBitReferences() {
    val timer = find("prayer_regeneration_potion_timer")
}

internal object PotionTimers : TimerReferences() {
    /** Custom timer (65510). */
    val divine = find("divine_potion_tick")

    /** Custom timer (65511). */
    val prayer_regen = find("prayer_regen_tick")
}
