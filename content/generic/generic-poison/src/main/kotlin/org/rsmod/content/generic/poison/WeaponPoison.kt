package org.rsmod.content.generic.poison

import jakarta.inject.Inject
import org.rsmod.api.config.refs.hitmark_groups
import org.rsmod.api.config.refs.params
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.npc.hit.modifier.StandardNpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcTimer
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Weapon poison (OSRS Wiki "Weapon poison", "(+)", "(++)"), driven by `weapon_poison.tsv` (generated
 * from the cache by tools/skills/weapon_poison_to_tsv.py: every weapon with `_p` / `_p+` / `_p++`
 * forms):
 * - applying: a vial on a melee weapon poisons that one weapon; on ammo (arrows, darts, bolts,
 *   knives, javelins) it poisons up to 5 of the stack. The vial is used up (an empty vial is left).
 * - effect: a damaging player hit with a poisoned weapon (melee: 1 in 4) or poisoned ammo (ranged:
 *   1 in 8) poisons the npc at 4 / 5 / 6 (melee) or 2 / 3 / 4 (ranged) damage, unless the npc type
 *   is poison-immune (cache param `poison_immunity`). The npc takes a poison hit every 30 ticks
 *   (18 s); damage N repeats five times before dropping to N - 1 (melee 4 totals 50), and ranged
 *   poison hits its first value once, then 1s (the Wiki's totals), like player poison's severity.
 * Authored: the apply messages. Not built: cleaning poison off with a cleaning cloth, the
 * keris's own effects.
 */
class WeaponPoison
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val playerList: PlayerList,
    private val random: GameRandom,
    private val modifier: StandardNpcHitModifier,
) : PluginScript() {
    /** Poisoned obj id -> (tier 1-3, ranged). */
    private val poisoned = HashMap<Int, Pair<Int, Boolean>>()

    /** Poisoned npcs: severity (player-poison encoding) and the poisoner's uid. */
    private val severity = java.util.WeakHashMap<Npc, NpcPoison>()

    private val logger = com.github.michaelbull.logging.InlineLogger()

    private class NpcPoison(var severity: Int, val sourceUid: Int)

    override fun ScriptContext.startup() {
        val byName = objTypes.values.associateBy { it.internalName }
        for (row in WeaponPoisonData.rows) {
            val base = byName[row.base] ?: continue
            val tiers = listOf(row.p, row.pp, row.ppp).map { byName[it] ?: return@map null }
            if (tiers.any { it == null }) continue
            for ((index, tier) in tiers.withIndex()) poisoned[tier!!.id] = (index + 1) to row.ammo
            for ((index, vial) in WeaponPoisonObjs.vials.withIndex()) {
                onOpHeldU(vial, base) { apply(vial, base, tiers[index]!!, row.ammo) }
            }
        }
        onEvent<NpcHitEvents.AnyImpact> { onHit(npc, hit) }
        onNpcTimer(WeaponPoisonTimers.npc_poison) { tick(npc) }
    }

    private fun ProtectedAccess.apply(vial: ObjType, base: ObjType, result: ObjType, ammo: Boolean) {
        val count = if (ammo) minOf(AMMO_PER_VIAL, invTotal(inv, base)) else 1
        if (count <= 0) return
        invDel(inv, vial, 1)
        invAdd(inv, WeaponPoisonObjs.vial_empty, 1)
        invDel(inv, base, count)
        invAdd(inv, result, count)
        val name = objTypes[base].name.lowercase()
        mes("You poison the $name.") // Authored (not Wiki).
    }

    private fun onHit(npc: Npc, hit: org.rsmod.game.hit.Hit) {
        logger.info {
            "WPOISON hit npc=${npc.visType.internalName} fromPlayer=${hit.isFromPlayer} dmg=${hit.damage} " +
                "type=${hit.type} right=${hit.righthandType(objTypes)?.internalName} " +
                "sec=${hit.secondaryType(objTypes)?.internalName} immune=${npc.visType.paramOrNull(params.poison_immunity)} " +
                "known=${poisoned.size}"
        }
        if (!hit.isFromPlayer || hit.damage <= 0) return
        if (npc.visType.paramOrNull(params.poison_immunity) == 1) return
        val melee = hit.type == HitType.Melee
        val ranged = hit.type == HitType.Ranged
        if (!melee && !ranged) return
        // Ranged: arrows/bolts are the secondary obj; thrown darts/knives/javelins are the right hand.
        val obj =
            if (melee) hit.righthandType(objTypes)
            else hit.secondaryType(objTypes)?.takeIf { it.id in poisoned } ?: hit.righthandType(objTypes)
        val (tier, isAmmo) = poisoned[obj?.id ?: return] ?: return
        if (melee && isAmmo) return
        if (random.of(if (melee) MELEE_CHANCE else RANGED_CHANCE) != 0) return
        // Wiki: melee 4 / 5 / 6, ranged 2 / 3 / 4.
        val damage = if (melee) 3 + tier else 1 + tier
        // Player-poison encoding: hit (s + 4) / 5 then s - 1. Melee repeats each value 5 times
        // (s = 5d: 4 -> 5 x 4, 5 x 3, 5 x 2, 5 x 1 = 50); ranged hits its first value once, then 1s
        // (s = 5 (d - 1) + 1: 2 -> 2 + 5 x 1 = 7).
        val start = if (melee) 5 * damage else 5 * (damage - 1) + 1
        val current = severity[npc]
        if (current != null && current.severity >= start) return
        val source = hit.resolvePlayerSource(playerList)?.uid?.packed ?: 0
        severity[npc] = NpcPoison(start, source)
        if (current == null) npc.timer(WeaponPoisonTimers.npc_poison, POISON_TICKS)
    }

    private fun tick(npc: Npc) {
        logger.info { "WPOISON tick npc=${npc.visType.internalName} sev=${severity[npc]?.severity}" }
        val poison = severity[npc] ?: return
        val damage = (poison.severity + 4) / 5
        npc.queueHit(
            delay = 1,
            type = HitType.Typeless,
            damage = damage,
            modifier = modifier,
            hitmark = hitmark_groups.poison_damage,
        )
        poison.severity--
        if (poison.severity <= 0) {
            severity.remove(npc)
            return
        }
        npc.timer(WeaponPoisonTimers.npc_poison, POISON_TICKS)
    }

    private companion object {
        const val AMMO_PER_VIAL = 5
        const val MELEE_CHANCE = 4
        const val RANGED_CHANCE = 8
        const val POISON_TICKS = 30
    }
}

/** `weapon_poison.tsv` rows. */
internal object WeaponPoisonData {
    class Row(val base: String, val p: String, val pp: String, val ppp: String, val ammo: Boolean)

    val rows: List<Row> by lazy {
        val text = WeaponPoison::class.java.getResourceAsStream("weapon_poison.tsv")!!.bufferedReader().readText()
        text.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
            .map { Row(it[0], it[1], it[2], it[3], it[4] == "ammo") }
            .toList()
    }
}

internal object WeaponPoisonObjs : ObjReferences() {
    /** Weapon poison, (+), (++): the order of the p / p+ / p++ columns. */
    val vials = listOf(find("weapon_poison"), find("weapon_poison+"), find("weapon_poison++"))
    val vial_empty = find("vial_empty")
}

internal object WeaponPoisonTimers : TimerReferences() {
    val npc_poison = find("npc_poison_tick")
}
