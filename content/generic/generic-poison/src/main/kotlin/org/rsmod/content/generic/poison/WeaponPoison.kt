package org.rsmod.content.generic.poison

import jakarta.inject.Inject
import kotlin.math.min
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.hitmark_groups
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.varns
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.npc.events.NpcPoisonEvents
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
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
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
 *
 * Venom on npcs (OSRS Wiki "Venom", "Serpentine helm"), on the same state and timer (one per npc):
 * - what envenoms (1 in N per damaging player hit): the trident of the swamp (magic, all four forms), the toxic staff
 *   of the dead and the toxic blowpipe (open item: it fires only there) 1 in 4, or always with a charged serpentine
 *   helm; the noxious halberd's melee 1 in 3, 1 in 2 with the helm; the helm alone: 1 in 2 with a poisoned weapon,
 *   1 in 6 with any other melee weapon. A roll that misses leaves weapon poison its own roll.
 * - its hits: 6, then 2 more each hit to 20, every 30 ticks (18 s). Poison never replaces it (2024 change).
 * - immunity: poison-immune npcs get nothing; venom-immune ones (the cache's `venom_immunity` param, else
 *   `venom_immune_npcs.tsv`, the Wiki's list) get poison instead.
 * - out of combat its timer stops (Mod Ash 2019), and 54 s out of combat clears it (2023 change).
 * - its damage counts for the player who applied it (hero points), so the kill and its loot are theirs; a dead npc's
 *   entry is dropped, so it respawns clean. A boss that changes form keeps it while the same npc changes type
 *   (transmog), and loses it when the form is a new npc: an estimate, the Wiki says nothing.
 * Estimates: the poison a venom-immune npc gets (6, as p++ melee); a new venom roll on an envenomed npc changes
 * nothing. Not built (named gaps): the Deadman toxic staff; chickens and cows (they use the timer for their own
 * sounds and can't be poisoned or envenomed: the Wiki's note); venom on players from these weapons (npcs only here).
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
        onEvent<NpcPoisonEvents.Inflict> { inflict(npc, damage, sourceUid) }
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

    private fun onHit(npc: Npc, hit: Hit) {
        // Dead (by any hit, poison and venom included): drop the entry, so a respawned npc starts clean.
        if (npc.hitpoints <= 0) {
            severity.remove(npc)
            return
        }
        val immune = poisonImmune(npc)
        // Venom too needs a damaging player hit; immunity is checked per effect below.
        if (!canPoison(hit.isFromPlayer, hit.damage, immune = false)) return
        // A cannon's hit is the player's, with their weapon in hand: neither poison nor venom of that weapon.
        val ammo = hit.secondaryType(objTypes)?.internalName
        if (ammo != null && ammo in VenomObjs.cannonballs) return
        val melee = hit.type == HitType.Melee
        val ranged = hit.type == HitType.Ranged
        // Ranged: arrows/bolts are the secondary obj; thrown darts/knives/javelins are the right hand.
        val obj =
            when {
                melee -> hit.righthandType(objTypes)
                ranged -> hit.secondaryType(objTypes)?.takeIf { it.id in poisoned } ?: hit.righthandType(objTypes)
                else -> null
            }
        val poisonTier = obj?.let { poisoned[it.id] }?.takeIf { !(melee && it.second) }
        val player = hit.resolvePlayerSource(playerList)
        val source = player?.uid?.packed ?: 0
        if (venomRoll(npc, hit, player, poisonTier != null, immune, source)) return
        if (immune || !melee && !ranged) return
        val (tier, _) = poisonTier ?: return
        if (!forceRoll && random.of(if (melee) MELEE_CHANCE else RANGED_CHANCE) != 0) return
        poisonAt(npc, startSeverity(tier, melee), source)
    }

    /**
     * Venom's roll (Wiki "Venom", "Serpentine helm"): true when it was rolled and landed, so weapon poison doesn't
     * roll on the same hit. A venom-immune npc is poisoned instead ([VENOM_AS_POISON]); one immune to poison too gets
     * nothing.
     */
    private fun venomRoll(npc: Npc, hit: Hit, player: Player?, poisonedWeapon: Boolean, poisonImmune: Boolean, source: Int): Boolean {
        val hat = player?.worn?.get(Wearpos.Hat.slot)?.id
        val helm = hat != null && hat in VenomObjs.helms
        val chance = venomChance(hit.righthandType(objTypes)?.id, hit.type, helm, poisonedWeapon) ?: return false
        if (!forceRoll && random.of(chance) != 0) return false
        when {
            poisonImmune -> Unit
            isVenomImmune(npc) -> poisonAt(npc, VENOM_AS_POISON, source)
            else -> envenom(npc, source)
        }
        return true
    }

    private fun isVenomImmune(npc: Npc): Boolean =
        npc.visType.paramOrNull(params.venom_immunity)?.let { it > 0 } == true ||
            VenomImmunity.isImmune(npc.visType.internalName) ||
            VenomImmunity.isImmune(npc.type.internalName)

    private fun poisonImmune(npc: Npc): Boolean =
        npc.visType.paramOrNull(params.poison_immunity) == 1 ||
            PoisonImmunity.isImmune(npc.visType.internalName) ||
            PoisonImmunity.isImmune(npc.type.internalName)

    /**
     * Poison from outside weapon poison ([NpcPoisonEvents.Inflict]: an enchanted emerald bolt, rsmod-backlog#1453) at
     * [damage] (severity 5 x damage: 5 gives 75 over 25 hits), through the same immunity; not on a dead npc.
     */
    private fun inflict(npc: Npc, damage: Int, source: Int) {
        if (npc.hitpoints <= 0 || poisonImmune(npc)) return
        poisonAt(npc, damage * 5, source)
    }

    /** Weapon poison at [start], unless the npc has venom (a 2024 change: poison never downgrades it). */
    private fun poisonAt(npc: Npc, start: Int, source: Int) {
        val current = severity[npc]
        if (current?.venom == true) return
        if (!replaces(current?.severity, start)) return
        severity[npc] = NpcPoison(start, source)
        if (current == null) npc.timer(WeaponPoisonTimers.npc_poison, POISON_TICKS)
    }

    /** Venom on the same timer as poison (Wiki: "monsters can not simultaneously be envenomed and poisoned"). */
    private fun envenom(npc: Npc, source: Int) {
        val current = severity[npc]
        if (current?.venom == true) return
        severity[npc] = NpcPoison(0, source, venom = true)
        if (current == null) npc.timer(WeaponPoisonTimers.npc_poison, POISON_TICKS)
    }

    private fun venomTick(npc: Npc, venom: NpcPoison) {
        if (npc.isOutOfCombat()) {
            // Out of combat its timer stops (Mod Ash 2019); 54 s out of combat clears it (the 2023 change).
            val out = npc.currentMapClock - (npc.vars[varns.lastattack] + constants.combat_activecombat_delay)
            if (out >= VENOM_RESET_TICKS) {
                severity.remove(npc)
                return
            }
            npc.timer(WeaponPoisonTimers.npc_poison, POISON_TICKS)
            return
        }
        val damage = venom.venomDamage
        val dealt =
            npc.queueHit(
                delay = 1,
                type = HitType.Typeless,
                damage = damage,
                modifier = modifier,
                hitmark = hitmark_groups.venom,
            ).damage
        // Its damage counts for the player who applied it, as their own hits do (the kill and its loot): what the hit
        // deals after the npc's own modifiers (a boss's shield), capped at its hitpoints.
        val points = min(dealt, npc.hitpoints)
        if (venom.sourceUid != 0 && points > 0) {
            PlayerUid(venom.sourceUid).resolve(playerList)?.let { npc.heroPoints(it, points) }
        }
        venom.venomDamage = min(VENOM_MAX, damage + VENOM_STEP)
        npc.timer(WeaponPoisonTimers.npc_poison, POISON_TICKS)
    }

    private fun tick(npc: Npc) {
        val poison = severity[npc] ?: return
        if (poison.venom) {
            venomTick(npc, poison)
            return
        }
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

    /**
     * Poisoned or envenomed npcs: severity (player-poison encoding; unused for venom), the poisoner's uid, and for
     * venom the next hit's damage.
     */
    class NpcPoison(var severity: Int, val sourceUid: Int, val venom: Boolean = false) {
        var venomDamage: Int = VENOM_START
    }

    companion object {
        internal val severity = java.util.WeakHashMap<Npc, NpcPoison>()

        /** Test seam: skip the 1 in 4 / 1 in 8 roll (reset it after use). */
        @Volatile var forceRoll: Boolean = false

        /** [npc]'s current poison severity, or null when it isn't poisoned (or is envenomed). */
        fun severityOf(npc: Npc): Int? = severity[npc]?.takeIf { !it.venom }?.severity

        /**
         * 1 in N for a venom roll on a hit with [weapon] (its obj id), or null when nothing on the player envenoms:
         * [helm] is a charged serpentine helm worn, [poisonedWeapon] a poisoned weapon or ammo on the hit.
         */
        fun venomChance(weapon: Int?, type: HitType, helm: Boolean, poisonedWeapon: Boolean): Int? =
            when {
                weapon != null && weapon in VenomObjs.venomWeapons ->
                    if (!VenomObjs.firesAs(weapon, type)) null else if (helm) 1 else VENOM_WEAPON_CHANCE
                weapon == VenomObjs.halberd.id ->
                    if (type != HitType.Melee) null else if (helm) HELM_POISONED_CHANCE else HALBERD_CHANCE
                helm && poisonedWeapon -> HELM_POISONED_CHANCE
                helm && type == HitType.Melee -> HELM_MELEE_CHANCE
                else -> null
            }

        /** The damage of [npc]'s next venom hit, or null when it isn't envenomed. */
        fun venomOf(npc: Npc): Int? = severity[npc]?.takeIf { it.venom }?.venomDamage

        /** Venom's hits from the start (Wiki "Venom damage": 6, then 2 more each hit, at most 20). */
        fun venomHits(count: Int): List<Int> = (0 until count).map { min(VENOM_MAX, VENOM_START + it * VENOM_STEP) }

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
        const val VENOM_START = 6
        const val VENOM_STEP = 2
        const val VENOM_MAX = 20
        /** Wiki "Venom" changes (15 March 2023): 54 seconds out of combat. */
        const val VENOM_RESET_TICKS = 90
        /** Trident of the swamp, toxic staff of the dead, toxic blowpipe: 25% (100% with the helm). */
        const val VENOM_WEAPON_CHANCE = 4
        /** Noxious halberd: 33% (the helm: 50%). */
        const val HALBERD_CHANCE = 3
        /** The serpentine helm with a poisoned weapon or the noxious halberd: 1 in 2. */
        const val HELM_POISONED_CHANCE = 2
        /** The serpentine helm with a non-poisoned melee weapon: 1 in 6. */
        const val HELM_MELEE_CHANCE = 6
        /** A venom-immune npc's poison from a venom roll: 6, as p++ melee (an estimate: the Wiki gives no number). */
        val VENOM_AS_POISON: Int = startSeverity(KP_TIER, melee = true)
    }
}

/**
 * `venom_immune_npcs.tsv`: the npc forms the Wiki lists as immune to venom but not poison, which the cache's
 * `venom_immunity` param doesn't mark.
 */
object VenomImmunity {
    private val immune: Set<String> by lazy {
        val text = WeaponPoison::class.java.getResourceAsStream("venom_immune_npcs.tsv")!!.bufferedReader().readText()
        text.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t')[0] }
            .toHashSet()
    }

    fun isImmune(internalName: String?): Boolean = internalName != null && internalName in immune

    val names: Set<String>
        get() = immune
}

/** What envenoms: the venom weapons, the noxious halberd and the charged serpentine helms. */
internal object VenomObjs : ObjReferences() {
    val trident = find("toxic_tots_charged")
    val trident_orn = find("toxic_tots_charged_orn")
    val trident_i = find("toxic_tots_i_charged")
    val trident_i_orn = find("toxic_tots_i_charged_orn")
    val sotd = find("toxic_sotd_charged")
    val blowpipe = find("toxic_blowpipe_loaded")
    val blowpipe_orn = find("toxic_blowpipe_loaded_ornament")
    val halberd = find("noxious_halberd")
    val helm = find("serpentine_helm_charged")
    val helm_tanzanite = find("serpentine_helm_charged_cyan")
    val helm_magma = find("serpentine_helm_charged_red")

    val venomWeapons: Set<Int> by lazy { listOf(trident, trident_orn, trident_i, trident_i_orn, sotd, blowpipe, blowpipe_orn).mapTo(HashSet()) { it.id } }
    private val tridents: Set<Int> by lazy { listOf(trident, trident_orn, trident_i, trident_i_orn).mapTo(HashSet()) { it.id } }
    private val blowpipes: Set<Int> by lazy { listOf(blowpipe, blowpipe_orn).mapTo(HashSet()) { it.id } }

    /**
     * Whether a hit of [type] is [weapon]'s own (a venom weapon's): the trident's spell is magic, the toxic staff casts
     * or hits in melee, the blowpipe shoots. Any other hit a player holding it deals (a cannon's) doesn't envenom.
     */
    fun firesAs(weapon: Int, type: HitType): Boolean =
        when (weapon) {
            in tridents -> type == HitType.Magic
            in blowpipes -> type == HitType.Ranged
            sotd.id -> type == HitType.Magic || type == HitType.Melee
            else -> false
        }

    /** Cannonballs: a hit naming one as its ammo is the cannon's, not the weapon in hand (Multicannon names it). */
    val cannonballs: Set<String> = setOf("mcannonball", "granite_cannonball")
    val helms: Set<Int> by lazy { listOf(helm, helm_tanzanite, helm_magma).mapTo(HashSet()) { it.id } }
}

/**
 * `poison_immune_npcs.tsv`: the npc forms the Wiki lists as immune to poison (Infobox Monster
 * `poisonresistance` = 100, per version), keyed by internal name. A table rather than the npc types'
 * `poison_immunity` param, so 1,135 types aren't edited. Its venom column feeds Monster Examine only.
 */
object PoisonImmunity {
    private val immune: Set<String> by lazy {
        val text = WeaponPoison::class.java.getResourceAsStream("poison_immune_npcs.tsv")!!.bufferedReader().readText()
        text.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t')[1] }
            .toHashSet()
    }

    /** The venom_immune column (`y`): read by Monster Examine's "Immune to venom." (rsmod-backlog#1370). */
    private val venomImmune: Set<String> by lazy {
        val text = WeaponPoison::class.java.getResourceAsStream("poison_immune_npcs.tsv")!!.bufferedReader().readText()
        text.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
            .filter { it.getOrNull(4)?.trim() == "y" }
            .mapTo(HashSet()) { it[1] }
    }

    fun isImmune(internalName: String?): Boolean = internalName != null && internalName in immune

    fun isVenomImmune(internalName: String?): Boolean = internalName != null && internalName in venomImmune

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
