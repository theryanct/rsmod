package org.rsmod.content.bosses.toolkit

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecSpecial
import org.rsmod.events.EventBus
import org.rsmod.events.UnboundEvent
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.isType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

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
    private val players: PlayerList,
    private val npcList: NpcList,
    private val attacks: BossSpecAttacks,
    private val delayed: BossDelayedSpecials,
    private val npcTypes: NpcTypeList,
    private val forms: BossForms,
    private val topDamage: BossTopDamage,
    private val toolkitHooks: BossToolkitHitHooks,
    private val eventBus: EventBus,
) : PluginScript() {
    override fun ScriptContext.startup() {
        delayed.use(attacks)
        topDamage.start(this, BossSpecLoader.loadAll())
        for (spec in BossSpecLoader.loadAll()) {
            attacks.check(spec)
            // `undying`: each blow is undone as it lands (BossUndying). On this server's hooks, so a boot without the
            // engine has no undying left over from another.
            if (spec.npc.undying) for (n in spec.npc.fought) toolkitHooks.register(n, "undying:${spec.key}") { BossUndying.undo(npc) }
            for (special in spec.specials) {
                for (effect in special.effects) {
                    if (effect.effect !in BUILT_EFFECTS) {
                        throw BossSpecException("boss spec ${spec.key}: effect '${effect.effect}' is not built yet")
                    }
                }
                val unbuilt = special.trigger.keys - BUILT_TRIGGERS
                if (unbuilt.isNotEmpty()) {
                    throw BossSpecException("boss spec ${spec.key}: trigger $unbuilt is not built yet")
                }
            }
            attacks.registerEffects(spec)
            // A quest boss's hurt_by is QuestBossFight's, with the quest's own rule after it.
            if (!spec.questBoss && spec.npc.hurtBy.isNotEmpty()) forms.startSingle(this, spec) { _, _ -> }
            // `shielded_by` (BossAttackRules refuses it beside any other rule for hits on him).
            if (spec.npc.shieldedBy.isNotEmpty()) shield(this, spec)
            // `hit_hook`, then `flat_armour` (BossAttackRules refuses them beside any other rule for hits on him).
            if (spec.npc.flatArmour != null || spec.npc.hitHook != null) armour(this, spec)
            val hitTime = spec.specials.filter { it.effect == "pierce" || it.effect == "damage_per_missing_hp" }
            if (hitTime.isNotEmpty()) for (n in spec.npc.fought) hitModifiers[n] = spec to hitTime
            delayed.register(spec)
            if (SPEC_ATTACKS_HOOK in spec.hooks) {
                attacks.registerAttacks(spec) { npc, target, special -> delayed.start(npc, spec, special, target) }
            }
            val onHit = spec.specials.filter { "on_hit_chance" in it.trigger }
            if (onHit.isEmpty()) continue
            for (n in spec.npc.fought) BossHitHooks.register(n, "spec:${spec.key}") {
                if (!hit.isFromPlayer || hit.type == HitType.Typeless || npc.hitpoints <= 0 || !BossArenas.isBoss(npc)) {
                    return@register
                }
                // One roll per landed hit, none mid-special (underground) or just surfaced.
                if (delayed.isBusy(npc)) return@register
                val attacker = hit.resolvePlayerSource(players)
                val special = onHit.firstOrNull { rolls(npc, it) } ?: return@register
                fire(spec, special, npc, attacker)
            }
        }
        onEvent<NpcAttackHitEvent> {
            // every_attacks: a plain attack counts here, a counted special as it starts (its own as_attack hits don't).
            // A phase's `speed` on a plain melee (ranged and magic carry it in their choice).
            if (type == HitType.Melee) attacks.meleeSwung(npc)
            attacks.countFightAttack(npc)
            attacks.countBetween(npc)
            attacks.countCooldown(npc)
            delayed.countAttack(npc, target)
            attacks.attackEffect(npc, target, damage, accurate, type)
        }
        // A hook's special that is one of his standard attacks (Araxxor's cleave): every_attacks counts it too.
        onEvent<BossStandardAttackEvent> { attacks.countFightAttack(npc) }
        if (hitModifiers.isNotEmpty()) PlayerHitModifiers.register { target -> modifyHit(this, target) }
        delayed.runByDefault(this)
        val held = HashSet<String>()
        for (spec in BossSpecLoader.loadAll()) {
            if (spec.specials.none { it.telegraphTicks > 0 || it.effect in WAITING_EFFECTS }) continue
            held += spec.npc.names
            spec.attacks.mapNotNullTo(held) { it.whenForm }
        }
        for (type in npcTypes.values) {
            if ((type.internalName ?: continue) !in held) continue
            delayed.holdRetaliation(this, type)
        }
    }

    private val hitModifiers = HashMap<String, Pair<BossSpec, List<SpecSpecial>>>()

    /** `shielded_by`: every hit on him does 0 while one of those npcs lives in his arena (BossShields). */
    private fun shield(script: ScriptContext, spec: BossSpec) {
        val byName = npcTypes.values.associateBy { it.internalName }
        for (name in spec.npc.shieldedBy) {
            if (name !in byName) throw BossSpecException("boss spec ${spec.key}: shielded_by: unknown npc '$name'")
        }
        val shields = spec.npc.shieldedBy.toSet()
        for (name in spec.npc.names) {
            val type = byName[name] ?: throw BossSpecException("boss spec ${spec.key}: unknown npc '$name'")
            script.onModifyNpcHit(type) { if (BossShields.shielded(npc, spec, shields, npcList)) hit.damage = 0 }
        }
    }

    /**
     * `hit_hook` and `flat_armour`, once a hit, in that order: each player's hit on him goes to his own script first
     * ([BossHitOnHimEvent]: it may lower the hit and set the armour this one hit meets), then each melee and ranged hit
     * above 0 is less that armour (BossAttackRules.armoured). As every npc hit modifier, it runs as the hit is queued:
     * the xp and anything else paid by the damage follow the damage after it.
     */
    private fun armour(script: ScriptContext, spec: BossSpec) {
        val byName = npcTypes.values.associateBy { it.internalName }
        val hook = spec.npc.hitHook
        for (name in spec.npc.names) {
            val type = byName[name] ?: throw BossSpecException("boss spec ${spec.key}: unknown npc '$name'")
            script.onModifyNpcHit(type) {
                var armour = spec.npc.flatArmour
                if (hook != null && hit.isFromPlayer) {
                    val player = hit.sourceUid?.let { PlayerUid(it).resolve(players) }
                    val ask =
                        BossHitOnHimEvent(npc, player, hook, hit.type, hit.damage, armour, spec.npc.hitHookRaises, hit::isSecondaryObj)
                    eventBus.publish(ask)
                    if (!ask.answered) logger.error { "hit_hook '$hook' of ${npc.type.internalName}: no script answered its BossHitOnHimEvent" }
                    hit.damage = ask.damage
                    armour = ask.armour
                }
                hit.damage = BossAttackRules.armoured(armour, hit.type, hit.isFromPlayer, hit.damage)
            }
        }
    }

    private val logger = InlineLogger()

    /** Hit-time specials (on the queued hit, before it lands): pierce and damage_per_missing_hp. */
    private fun modifyHit(hit: HitBuilder, target: Player) {
        if (!hit.isFromNpc) return
        val npc = npcList[hit.sourceSlot ?: return] ?: return
        val (spec, specials) = hitModifiers[npc.type.internalName ?: return] ?: return
        if (!BossArenas.isBoss(npc)) return
        for (special in specials) {
            val p = special.params
            when (special.effect) {
                "pierce" -> {
                    val percent = (special.trigger["on_attack_percent"] as? Number)?.toInt() ?: 0
                    if (!BossSpecEngine.alwaysTrigger && random.of(1, 100) > percent) continue
                    BossSpecEngine.fired += "${spec.key}:${special.name}"
                    CombatHooks.notify { this.special(npc, "${spec.key}:${special.name}", special.trigger) }
                    val max = (p["max_hit"] as? Number)?.toInt() ?: spec.attacks.firstOrNull()?.maxHit ?: 0
                    val protectedMax = (p["max_hit_protected"] as? Number)?.toInt() ?: max
                    val prayed = target.vars[varbits.protect_from_melee] == 1
                    hit.damage = random.of(0, if (prayed) protectedMax else max)
                }
                "damage_per_missing_hp" -> {
                    val per = (p["percent_per_hp"] as? Number)?.toInt() ?: 1
                    val missing = (npc.baseHitpointsLvl - npc.hitpoints).coerceAtLeast(0)
                    if (missing > 0 && hit.damage > 0) {
                        hit.damage = hit.damage * (100 + missing * per) / 100
                    }
                }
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
        CombatHooks.notify { this.special(npc, "${spec.key}:${special.name}", special.trigger) }
        when (special.effect) {
            "burrow",
            "teleport" -> delayed.start(npc, spec, special, attacker)
            "heal" -> heal(special, npc)
        }
    }

    private fun heal(special: SpecSpecial, npc: Npc) {
        val p = special.params
        val max = npc.baseHitpointsLvl
        val amount =
            (p["amount"] as? Number)?.toInt() ?: ((p["percent"] as? Number)?.toInt() ?: 0) * max / 100
        npc.hitpoints = (npc.hitpoints + BossSolo.heal(npc, amount)).coerceAtMost(max)
    }

    private companion object {
        const val SPEC_ATTACKS_HOOK = "spec_attacks"
        /** Specials that wait (besides a telegraph): the boss is held until they end. */
        val WAITING_EFFECTS = setOf("aoe_target", "burrow", "teleport")
        val BUILT_EFFECTS =
            setOf(
                "burrow", "teleport", "heal", "charge", "aoe_tiles",
                "stat_drain", "energy_drain", "heal_by_damage", "damage_per_missing_hp", "pierce", "freeze",
                "player_teleport", "unequip", "aoe_target", "hits", "special_energy_drain", "hook", "dragonfire", "prayers_off",
                // BossSpecAttacks runs it (one target, or everyone in the arena); until Kree'arra only quest bosses,
                // which this engine never loads, used it.
                "knockback",
            ) + BossMovesScript.EFFECTS
        val BUILT_TRIGGERS =
            setOf("on_hit_chance", "hp_between", "after_attacks", "first_after", "cycle", "on_attack_percent", "needs_damage", "needs_hit", "passive") +
                BossAttackRules.EVERY_ATTACKS_ONLY + BossAttackRules.EVERY_ATTACKS + BossAttackRules.BETWEEN_ATTACKS + BossAttackRules.NOT_IN +
                BossAttackRules.BETWEEN_ONLY + BossAttackRules.AFTER_STYLE
    }
}

/**
 * [npc]'s special attack, run by his own hook, counts as one of his standard attacks for `every_attacks` (a special
 * publishes no NpcAttackHitEvent, where plain attacks are counted).
 */
public data class BossStandardAttackEvent(val npc: Npc) : UnboundEvent

/** `[npc] shielded_by` (SCHEMA.md). */
public object BossShields {
    /** How far from him a shield counts for a boss without an arena. */
    public const val RANGE: Int = 16

    /**
     * Whether [boss] is shielded now: a live npc showing one of [shields] (its own type or a transmog) stands in [spec]'s
     * arena, or within [RANGE] of him for a boss without one.
     */
    public fun shielded(boss: Npc, spec: BossSpec, shields: Set<String>, npcs: NpcList): Boolean =
        npcs.any { other ->
            other !== boss &&
                other.isSlotAssigned &&
                other.hitpoints > 0 &&
                (other.visType.internalName in shields || other.type.internalName in shields) &&
                if (spec.arena.southWest != null) spec.contains(other.coords) else other.coords.chebyshevDistance(boss.coords) <= RANGE
        }
}

/** Test seams for the generated spec tests. */
public object BossSpecEngine {
    /** Every special fired, as "boss:special" (tests assert each fires). */
    public val fired: MutableList<String> = ArrayList()

    /**
     * Every burrow/teleport out and in anim, with where the npc stood when it played (tests: an
     * npc's pending sequence is cleared by the end of the tick, so it can't be read afterwards).
     */
    public val relocationAnims: MutableList<RelocationAnim> = ArrayList()

    /** Every `aoe_target` landing so far (tests: a special cut short must not land). */
    public var aoeLandings: Int = 0

    /** Every `aoe_target` `split` thrown so far (tests: the first landing threw its further things). */
    public var aoeSplits: Int = 0

    /** Every player a `scatter_strikes` with `stun_ticks` stunned so far (tests: the key stuns, and nothing else does). */
    public var strikeStuns: Int = 0

    /**
     * The tiles of the last [AOE_THROWS_KEPT] `aoe_target` throws, a `split`'s too, in order (tests: where they land).
     * Kept short: the live server throws for as long as it runs.
     */
    public val aoeThrows: MutableList<List<CoordGrid>> = ArrayList()

    public const val AOE_THROWS_KEPT: Int = 16

    /** Adds [tiles] to [aoeThrows], dropping the oldest past [AOE_THROWS_KEPT]. */
    public fun recordThrow(tiles: List<CoordGrid>) {
        aoeThrows += tiles
        while (aoeThrows.size > AOE_THROWS_KEPT) aoeThrows.removeAt(0)
    }

    public data class RelocationAnim(val seq: String?, val at: CoordGrid)

    /** Tests: every chance roll succeeds and after_attacks specials come on the first attack. */
    public var alwaysTrigger: Boolean = false

    /** Tests: the first after_attacks special to use (by name), instead of a random one. */
    public var forceSpecial: String? = null
}

/** Open light sources a boss's dirt or water can put out, to their unlit form (lanterns are covered). */
public object BossLights : ObjReferences() {
    private val openPairs =
        listOf(
            find("lit_candle") to find("unlit_candle"),
            find("lit_black_candle") to find("unlit_black_candle"),
            find("torch_lit") to find("torch_unlit"),
            find("oil_lamp_lit") to find("oil_lamp_unlit"),
        )

    /** Built after type resolution (hashed type keys are unresolved at init). */
    private val open: Map<ObjType, ObjType> by lazy { openPairs.toMap() }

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

internal object SpecQueues : QueueReferences() {
    /** Custom queue (65701, world range): a boss's telegraphed special (charge, slam). */
    val special = find("boss_special")
}
