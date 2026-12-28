package org.rsmod.content.bosses.toolkit

import org.rsmod.content.bosses.spec.SpecPrayerSwitch
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType

/**
 * `prayer_switch` (SCHEMA.md): a boss who prays against nothing at first and, once a player hits him with one style
 * [SpecPrayerSwitch.inARow] times in a row, protects that style: its hits do nothing until he switches again. A hit of
 * another style starts the count again; a typeless hit (poison, recoil) neither counts nor breaks it. Melee and ranged
 * hits of 0 count (the Wiki counts attacks "regardless of if they hit"); a magic hit of 0 (a splash) neither counts nor
 * breaks it (the Wiki: "splashing an attack will not contribute"). When he switches he shows the overhead icon and says
 * the next of his lines (or his line for that style, `say_by_style`). Each npc's count is his own, whoever hits him, and
 * goes when he dies or leaves the world. The hit that makes him switch still lands: he prays as it hits him. The quest
 * may [lock] him on one style: he protects it from then on, whatever hits him, until he dies or leaves.
 *
 * Built for Mezan (Twilight's Promise; Wiki: "he will start praying against the one currently being used every four
 * attacks. If no attack style is used 4 times in a row ... then he will never use protection prayers"); in_a_row 1 and
 * the lock for Sigmund (Death to the Dorgeshuun).
 */
public class BossStreakPrayer(private val rule: SpecPrayerSwitch) {
    private class State {
        var protecting: HitType? = null
        var style: HitType? = null
        var inARow = 0
        var switches = 0
        var locked = false
    }

    // transient: the fight state of one npc, dropped when he dies.
    private val states = java.util.IdentityHashMap<Npc, State>()

    /** The style [npc] protects; null while he prays against nothing. */
    public fun protecting(npc: Npc): HitType? = states[npc]?.protecting

    /**
     * A player's hit of [type] and [damage] on [npc]: the damage it really does. It may make him protect [type], and then
     * [onSwitch] shows it (the icon and his line, by default).
     */
    public fun hit(npc: Npc, type: HitType, damage: Int, onSwitch: (HitType, String?) -> Unit = { style, line -> show(npc, style, line) }): Int {
        if (type == HitType.Typeless) return damage
        if (type == HitType.Magic && damage == 0) return 0
        val state = states.getOrPut(npc) { State() }
        val dealt = if (state.protecting == type) 0 else damage
        if (state.style == type) {
            state.inARow++
        } else {
            state.style = type
            state.inARow = 1
        }
        if (!state.locked && state.inARow >= rule.inARow && state.protecting != type) {
            state.protecting = type
            state.inARow = 0
            val byStyle = STYLES.entries.firstOrNull { it.value == type }?.let { rule.sayByStyle[it.key] }
            val line = byStyle ?: rule.say.takeIf { it.isNotEmpty() }?.let { it[state.switches % it.size] }
            state.switches++
            onSwitch(type, line)
        }
        return dealt
    }

    /**
     * The quest's call: [npc] protects [type] from now on and no hit makes him switch, until he dies or leaves the world.
     * Shown as a switch is ([line]: what he says, null nothing). Again on the same style: nothing new is shown.
     */
    public fun lock(npc: Npc, type: HitType, line: String?, onSwitch: (HitType, String?) -> Unit = { style, said -> show(npc, style, said) }) {
        require(type != HitType.Typeless) { "a prayer protects melee, ranged or magic" }
        val state = states.getOrPut(npc) { State() }
        if (state.locked && state.protecting == type) return
        state.locked = true
        state.protecting = type
        state.inARow = 0
        onSwitch(type, line)
    }

    /** [npc] died or left the world (a closed spar, a logout, his time up): his prayer goes with him. */
    public fun stop(npc: Npc) {
        states.remove(npc)
    }

    public companion object {
        /** `say_by_style`'s keys. */
        public val STYLES: Map<String, HitType> = mapOf("melee" to HitType.Melee, "ranged" to HitType.Ranged, "magic" to HitType.Magic)
    }

    private fun show(npc: Npc, style: HitType, line: String?) {
        npc.infoProtocol.setHeadIcon(BossPrayerSwitch.HEAD_ICON_SLOT, BossPrayerSwitch.PRAYER_HEAD_ICONS, BossPrayerSwitch.iconIndex(style))
        line?.let(npc::say)
    }
}
