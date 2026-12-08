package org.rsmod.content.other.diaries

import java.time.LocalDate
import java.time.ZoneOffset
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.varbit.VarBitReferences

/**
 * The OSRS daily reset (00:00 UTC) for every diary reward's daily uses. `daily_reset_lastcheckday`
 * is ONE day stamp shared by all of them, so a new day clears every counter together: a per-item
 * reset would see the stamp another item already moved to today and keep yesterday's uses.
 */
internal fun ProtectedAccess.diaryDailyReset() {
    val today = (LocalDate.now(ZoneOffset.UTC).toEpochDay() % DAY_WRAP).toInt()
    if (vars[DailyVarBits.last_check_day] == today) return
    vars[DailyVarBits.last_check_day] = today
    vars[DailyVarBits.western_rantz_arrows] = 0
    vars[DailyVarBits.lumbridge_energy_used] = 0
    vars[DailyVarBits.kandarin_flax_exchanged] = 0
    vars[DailyVarBits.lumbridge_alchs_used] = 0
    vars[DailyVarBits.falador_shield_used] = 0
    vars[DailyVarBits.woodland_teleports_used] = 0
    vars[DailyVarBits.lundail_claimed] = 0
    vars[DailyVarBits.morytania_legs_used] = 0
    vars[DailyVarBits.yanille_sand_claimed] = 0
}

/** daily_reset_lastcheckday is 13 bits wide. */
private const val DAY_WRAP = 8192L

/** The cache's server varbits for the diary rewards' daily uses (saved: Perm varps). */
internal object DailyVarBits : VarBitReferences() {
    val last_check_day = find("daily_reset_lastcheckday")
    /** Western banner: Rantz's free ogre arrows claimed today. */
    val western_rantz_arrows = find("western_rantz_arrows")
    val lumbridge_energy_used = find("lumbridge_energy_restore")
    val lumbridge_alchs_used = find("lumbridge_free_alchs")
    /** Kandarin headgear: the flax keeper's exchange done today. */
    val kandarin_flax_exchanged = find("seers_free_flax")
    val falador_shield_used = find("falador_shield_recharge")
    /** Rada's blessing's Kourend Woodland teleports today (3 bits). */
    val woodland_teleports_used = find("zeah_blessing_woodland_teleport")
    /** Lundail's free runes today (1 bit). */
    val lundail_claimed = find("lundail_last_claimed")
    /** Morytania legs' Ecto Teleports today (3 bits, on the same server varp as lumbridge_free_alchs). */
    val morytania_legs_used = find("morytania_legs_last_teleport")
    /** Bert's 84 buckets of sand delivered today (Hand in the Sand reward; 1 bit). */
    val yanille_sand_claimed = find("yanille_sand_claimed")
}
