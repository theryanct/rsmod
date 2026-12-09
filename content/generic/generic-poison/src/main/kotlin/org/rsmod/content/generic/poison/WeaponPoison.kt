package org.rsmod.content.generic.poison

import jakarta.inject.Inject
import org.rsmod.api.config.refs.hitmark_groups
import org.rsmod.api.config.refs.params
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.npc.hit.modifier.StandardNpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.npc.isOutOfCombat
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
 *   (18 s), damage floor((severity + 4) / 5), severity - 1 per hit (player poison's rule). Melee
 *   starts at 5 x damage (each value five times: 4 totals 50), ranged 14 lower (its first value
 *   once, then each lower one five times: 2 / 3 / 4 total 7 / 18 / 34).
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

    private val severity
        get() = Companion.severity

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
        // Karambwan paste (kp) spears / hastae: poison like (p++) melee, 6 (Wiki "Karambwan paste").
        for (type in objTypes.values) {
            if (type.internalName?.endsWith("_kp") == true) poisoned[type.id] = KP_TIER to false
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
        // Dead (by any hit, poison included): drop the entry in case the Npc object respawns.
        if (npc.hitpoints <= 0) {
            severity.remove(npc)
            return
        }
        val immune =
            npc.visType.paramOrNull(params.poison_immunity) == 1 ||
                PoisonImmunity.isImmune(npc.visType.internalName) ||
                PoisonImmunity.isImmune(npc.type.internalName)
        if (!canPoison(hit.isFromPlayer, hit.damage, immune)) return
        val melee = hit.type == HitType.Melee
        val ranged = hit.type == HitType.Ranged
        if (!melee && !ranged) return
        // Ranged: arrows/bolts are the secondary obj; thrown darts/knives/javelins are the right hand.
        val obj =
            if (melee) hit.righthandType(objTypes)
            else hit.secondaryType(objTypes)?.takeIf { it.id in poisoned } ?: hit.righthandType(objTypes)
        val (tier, isAmmo) = poisoned[obj?.id ?: return] ?: return
        if (melee && isAmmo) return
        if (!forceRoll && random.of(if (melee) MELEE_CHANCE else RANGED_CHANCE) != 0) return
        val start = startSeverity(tier, melee)
        val current = severity[npc]
        if (!replaces(current?.severity, start)) return
        val source = hit.resolvePlayerSource(playerList)?.uid?.packed ?: 0
        severity[npc] = NpcPoison(start, source)
        if (current == null) npc.timer(WeaponPoisonTimers.npc_poison, POISON_TICKS)
    }

    private fun tick(npc: Npc) {
        val poison = severity[npc] ?: return
        // Wiki Notes: a poisoned npc that goes out of combat is cured at once.
        if (npc.isOutOfCombat()) {
            severity.remove(npc)
            return
        }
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

    /** Poisoned npcs: severity (player-poison encoding) and the poisoner's uid. */
    class NpcPoison(var severity: Int, val sourceUid: Int)

    companion object {
        internal val severity = java.util.WeakHashMap<Npc, NpcPoison>()

        /** Test seam: skip the 1 in 4 / 1 in 8 roll (reset it after use). */
        @Volatile var forceRoll: Boolean = false

        /** [npc]'s current poison severity, or null when it isn't poisoned. */
        fun severityOf(npc: Npc): Int? = severity[npc]?.severity

        /**
         * Starting severity (player-poison encoding: hit (s + 4) / 5, then s - 1). Wiki: melee starts
         * at 4 / 5 / 6, each value five times (s = 5d: totals 50 / 75 / 105); ranged at 2 / 3 / 4 is
         * 14 lower (its first value once, then five of each: totals 7 / 18 / 34).
         */
        fun startSeverity(tier: Int, melee: Boolean): Int =
            if (melee) 5 * (3 + tier) else 5 * tier + 1

        /**
         * Wiki Notes: a successful roll at the same tier resets the duration; a weaker one keeps the
         * stronger poison (authored: the Wiki is silent on downgrades).
         */
        fun replaces(current: Int?, start: Int): Boolean = current == null || current <= start

        /** Mod Ash (Wiki "Poison"): a player's hit must deal damage; immune npcs never roll. */
        fun canPoison(fromPlayer: Boolean, damage: Int, immune: Boolean): Boolean =
            fromPlayer && damage > 0 && !immune

        /** The poison hits [severity] deals until it wears off. */
        fun hits(severity: Int): List<Int> = (severity downTo 1).map { (it + 4) / 5 }

        const val KP_TIER = 3
        const val AMMO_PER_VIAL = 5
        const val MELEE_CHANCE = 4
        const val RANGED_CHANCE = 8
        const val POISON_TICKS = 30
    }
}

/**
 * `poison_immune_npcs.tsv`: the npc forms the Wiki lists as immune to poison (Infobox Monster
 * `poisonresistance` = 100, per version), keyed by internal name. A table rather than the npc types'
 * `poison_immunity` param, so 1,135 types aren't edited. Its venom column is stored, not yet used.
 */
object PoisonImmunity {
    private val immune: Set<String> by lazy {
        val text = WeaponPoison::class.java.getResourceAsStream("poison_immune_npcs.tsv")!!.bufferedReader().readText()
        text.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t')[1] }
            .toHashSet()
    }

    fun isImmune(internalName: String?): Boolean = internalName != null && internalName in immune

    val size: Int
        get() = immune.size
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
