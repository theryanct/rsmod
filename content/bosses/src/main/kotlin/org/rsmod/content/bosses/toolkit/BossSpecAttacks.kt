package org.rsmod.content.bosses.toolkit

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.combat.DragonfireAttack
import org.rsmod.api.combat.DragonfireRules
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.TrollRocks
import org.rsmod.api.combat.commons.player.combatPlayDefendAnim
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.spotanims
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.player.disablePrayers
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.interact.NpcApRanges
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.freeze.FREEZE_IMMUNITY_TICKS
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.freeze.stun
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.isValidTarget
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.player.vars.intVarp
import org.rsmod.api.player.worn.WornUnequipOp
import org.rsmod.api.player.worn.WornUnequipResult
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.route.RayCastValidator
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.SpecAttack
import org.rsmod.content.bosses.spec.SpecEffect
import org.rsmod.content.bosses.spec.SpecSpecial
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionNpc
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.map.collision.isZoneValid
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.TypeListMap
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.seq.SeqTypeList
import org.rsmod.game.type.spot.SpotanimType
import org.rsmod.game.type.stat.StatType
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * A boss of [size] at [boss] (his south-west tile) can't see a player at [player]: no line of sight from the player's
 * tile to his footprint over [lines]' map (another level: hidden). `hits` with `unless_hidden`; the real-map test too.
 */
public fun bossHiddenFrom(lines: RayCastValidator, boss: CoordGrid, size: Int, player: CoordGrid): Boolean {
    if (boss.level != player.level) return true
    return !lines.hasLineOfSight(player, boss, destWidth = size, destLength = size)
}

/**
 * A boss spec's `[[attacks]]` and what its attacks do to the player (`on_attack_percent`).
 *
 * Everyone who runs bosses has an own instance, which knows only the bosses registered with it: the engine
 * script has one for the bosses in [org.rsmod.content.bosses.spec.BossSpecFiles.all], each quest's boss has one
 * ([QuestBossFight]). It listens to nothing itself: its owner passes each attack on once.
 */
public class BossSpecAttacks
@Inject
constructor(
    private val random: GameRandom,
    private val collision: CollisionFlagMap,
    private val seqTypes: SeqTypeList,
    private val statTypes: StatTypeList,
    private val unequipOp: WornUnequipOp,
    private val worldRepo: WorldRepository,
    // TypeListMap: the test injector doesn't bind every list by itself.
    private val types: TypeListMap,
    private val accuracy: AccuracyFormulae,
    private val eventBus: EventBus,
    private val dragonfire: DragonfireAttack,
    private val lines: RayCastValidator,
    private val queues: WorldQueueList,
    private val aiInteractions: AiPlayerInteractions,
    private val players: PlayerList,
) {
    private var Player.specialEnergy by intVarp(varps.sa_energy)

    /** The npc the spec's fight belongs to. */
    internal fun npcType(spec: BossSpec): UnpackedNpcType = npcType(spec, spec.npc.main)

    /** The boss's main npc and what players may see in its place. */
    internal fun allTypes(spec: BossSpec): List<UnpackedNpcType> =
        spec.npc.names.map { npcType(spec, it) }

    private fun npcType(spec: BossSpec, name: String): UnpackedNpcType =
        types.npcs.types.values.firstOrNull { it.internalName == name }
            ?: throw BossSpecException("boss spec ${spec.key}: unknown npc '$name'")

    internal val seqsByName by lazy { seqTypes.values.associateBy { it.internalName } }
    internal val spotsByName by lazy { types.spotanims.types.values.associateBy { it.internalName } }
    private val objsByName by lazy { types.objs.types.values.associateBy { it.internalName } }
    private val statsByName by lazy { statTypes.values.associateBy { it.internalName } }
    private val steps by lazy { StepValidator(collision) }

    /* on_attack_percent: effects on the player each boss attack may apply (Barrows set effects). */

    private val attackEffects = HashMap<String, Pair<BossSpec, List<SpecSpecial>>>()

    /** Plain attacks left before a spec_attacks special may be picked again (`cooldown_attacks`). */
    private val specialCooldown = java.util.IdentityHashMap<Npc, Int>()

    /** Npcs whose `cooldown_first` window was opened (once each: their first attack choice). */
    private val cooledFirst: MutableSet<Npc> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())

    private val hooks = HashMap<String, (Npc, Player) -> Unit>()

    /** What the effect `hook` with this [name] does. Before the boss that uses it is registered. */
    public fun hook(name: String, action: (npc: Npc, target: Player) -> Unit) {
        check(hooks.put(name, action) == null) { "boss hook '$name' registered twice" }
    }

    /** Fails if [spec] asks for something that would silently do nothing, or names what doesn't exist. */
    public fun check(spec: BossSpec) {
        val problems = ArrayList(BossAttackRules.problems(spec))
        for (special in spec.specials) {
            special.unlessWorn.filter { it !in objsByName }.mapTo(problems) { "unknown obj '$it'" }
            for (e in special.effects) {
                if (e.effect == "stat_drain") drainedStats(e.params).filter { it !in statsByName }.mapTo(problems) { "unknown stat '$it'" }
                (e.params["anim"] as? String)?.let { if (it !in seqsByName) problems += "unknown seq '$it'" }
                (e.params["tile_spotanim"] as? String)?.let { if (it !in spotsByName) problems += "unknown spotanim '$it'" }
                if (e.effect == "dragonfire") problems += fireProblems(spec, special, e.params["family"] as? String)
                if (e.effect == "hook") problems += hookProblems(spec, e.params["name"] as? String, "hook")
                if (e.effect == "hits") {
                    for (hit in (e.params["hits"] as? List<*>).orEmpty()) {
                        val name = (hit as? Map<*, *>)?.get("lands_if") as? String ?: continue
                        // Only his own script can answer it: a quest's hooks return nothing.
                        if (spec.questBoss) problems += "lands_if is for a listed boss" else problems += hookProblems(spec, name, "lands_if hook")
                    }
                }
            }
        }
        for (phase in spec.phases) {
            val hook = phase["on_enter"] as? String ?: continue
            problems += hookProblems(spec, hook, "phase hook")
        }
        // `hit_hook`: only his own script can answer it (a quest boss is refused beside it by BossAttackRules).
        spec.npc.hitHook?.let { if (!spec.questBoss) problems += hookProblems(spec, it, "hit_hook") }
        if (problems.isNotEmpty()) throw BossSpecException("boss spec ${spec.key}: " + problems.joinToString("; "))
    }

    /**
     * A quest's boss: its owner registered [name] ([hook]). A listed boss: his spec names it in `hooks`, and his own
     * script answers its [BossHookEvent] (nobody else starts it, so the scripts' start order doesn't matter).
     */
    private fun hookProblems(spec: BossSpec, name: String?, what: String): List<String> =
        when {
            name == null -> listOf("a $what without a name")
            spec.questBoss && name !in hooks -> listOf("nobody registered the $what '$name'")
            !spec.questBoss && name !in hooks && name !in spec.hooks -> listOf("the $what '$name' isn't in the spec's hooks")
            else -> emptyList()
        }

    /**
     * The fire's numbers are dragonfire.tsv's (or, with `family`, that family's): a spec that says something else would
     * be wrong about them. `family` is for an npc not in the table (it never breathes with the shared dragon anim), so
     * each attack of the special names its own anim.
     */
    private fun fireProblems(spec: BossSpec, special: SpecSpecial, family: String?): List<String> {
        val npc = spec.npc.main
        val attacks = spec.attacks.filter { it.special == special.name }
        val max =
            if (family != null) {
                // An unknown family and a missing anim: BossAttackRules.problems.
                if (!DragonfireRules.breathesFamily(family)) return emptyList()
                if (DragonfireRules.rows.containsKey(npc)) return listOf("$npc is in dragonfire.tsv: its fire is its row's, not a family")
                DragonfireRules.familyMaxHit(family, shield = false, prayer = false, regularAntifire = false, superAntifire = false)
            } else {
                if (!DragonfireRules.breathes(npc)) return listOf("$npc has no fire in dragonfire.tsv")
                DragonfireRules.maxHit(npc, shield = false, prayer = false, regularAntifire = false, superAntifire = false)
            }
        return attacks.filter { it.maxHit != max }.map { "attack ${it.name}: the fire of $npc hits up to $max" }
    }

    public fun registerEffects(spec: BossSpec) {
        val onAttack = spec.specials.filter(BossAttackRules::followsAttack)
        if (onAttack.isNotEmpty()) for (n in spec.npc.fought) attackEffects[n] = spec to onAttack
    }

    /* every_attacks: specials on fixed attacks of the fight (Cerberus's triple, souls and lava). */

    /** Bosses with `every_attacks` specials (by main npc), lowest `priority` first. */
    private val countedSpecials = HashMap<String, List<SpecSpecial>>()

    /** Attacks each such boss has made this fight; its reset and its respawn clear it. */
    private val fightAttacks = java.util.IdentityHashMap<Npc, Int>()

    /** The `skip_percent` roll for one attack (number, special, skipped): the chooser runs every tick, the roll once. */
    private val skipRolls = java.util.IdentityHashMap<Npc, Triple<Int, String, Boolean>>()

    /** `as_attack` hits of a counted special still to come: part of the attack it already counted. */
    private val ownHitsLeft = java.util.IdentityHashMap<Npc, Int>()

    /** One plain attack of [npc]'s (NpcAttackHitEvent): only bosses with `every_attacks` specials count. */
    public fun countFightAttack(npc: Npc) {
        if ((npc.type.internalName ?: return) !in countedSpecials) return
        val own = ownHitsLeft[npc] ?: 0
        if (own > 0) {
            if (own == 1) ownHitsLeft.remove(npc) else ownHitsLeft[npc] = own - 1
            return
        }
        fightAttacks[npc] = (fightAttacks[npc] ?: 0) + 1
    }

    /** [special] (`every_attacks`) is [npc]'s attack: it counts once, its own `as_attack` hits don't. */
    public fun countSpecialAttack(npc: Npc, special: SpecSpecial) {
        fightAttacks[npc] = (fightAttacks[npc] ?: 0) + 1
        skipRolls.remove(npc)
        val own =
            special.effects.filter { it.effect == "hits" && it.params["as_attack"] == true }
                .sumOf { (it.params["hits"] as? List<*>)?.size ?: 0 }
        if (own > 0) ownHitsLeft[npc] = own else ownHitsLeft.remove(npc)
    }

    /** Attacks [npc] has made this fight (tests). */
    public fun fightAttacks(npc: Npc): Int = fightAttacks[npc] ?: 0

    /**
     * The `every_attacks` special due on [npc]'s next attack: the lowest `priority` among those whose `n % every_attacks
     * == at` and whose `hp_below` gate is open (hitpoints strictly below it). The others due on it don't come later. With
     * `skip_percent` that attack is a plain one instead (rolled once per attack). Null: a plain attack.
     */
    public fun dueSpecial(npc: Npc): SpecSpecial? {
        val specials = countedSpecials[npc.type.internalName ?: return null] ?: return null
        val n = fightAttacks(npc) + 1
        val due =
            specials.firstOrNull { s ->
                val every = (s.trigger.getValue(BossAttackRules.EVERY_ATTACKS) as Number).toInt()
                val at = (s.trigger[BossAttackRules.AT] as? Number)?.toInt() ?: 0
                val below = (s.trigger[BossAttackRules.HP_BELOW] as? Number)?.toInt()
                n % every == at && (below == null || npc.hitpoints < below)
            } ?: return null
        val skip = (due.trigger[BossAttackRules.SKIP_PERCENT] as? Number)?.toInt() ?: 0
        if (skip <= 0) return due
        val roll =
            skipRolls[npc]?.takeIf { it.first == n && it.second == due.name }
                ?: Triple(n, due.name, !BossSpecEngine.alwaysTrigger && random.of(1, 100) <= skip).also { skipRolls[npc] = it }
        return if (roll.third) null else due
    }

    /*
     * between_attacks: after lo..hi plain attacks (rolled again each time) his next attack is one of these specials,
     * the first at random, then each in turn; one whose `not_in` box holds the target is passed over (Amoxliatl: Unstable
     * Ice has no room on the pathway to her platform, so there she only uses Icicle Crash).
     * `group`: each group of specials has its own count of the plain attacks (Duke Sucellus: his gaze and his gas
     * flare); `first_after` the group's first count, `by_hp` its count below a share of his hitpoints, `not_after` never
     * as the attack straight after one of those specials (it stays due). Of two groups due at once the spec's order picks.
     */

    /** Bosses with `between_attacks` specials (by main npc): each group's specials, in the spec's order. */
    private val betweenSpecials = HashMap<String, List<List<SpecSpecial>>>()

    /** Plain attacks since the group's last special, how many are due, the last one used and the one picked for now. */
    private class Between(var plain: Int, var due: Int, var last: String?, var pick: String?)

    /** Per boss: each group's count (by its first special's name), and whether his last attack was a special (which). */
    private class BetweenFight(val groups: LinkedHashMap<String, Between> = LinkedHashMap(), var lastSpecial: String? = null)

    private val between = java.util.IdentityHashMap<Npc, BetweenFight>()

    /** [spec]'s `between_attacks` specials ([registerAttacks] does it; tests may alone). */
    public fun registerBetween(spec: BossSpec) {
        val list = spec.specials.filter { BossAttackRules.BETWEEN_ATTACKS in it.trigger }
        if (list.isEmpty()) return
        betweenSpecials[spec.npc.main] = list.groupBy { it.trigger[BossAttackRules.GROUP] as? String }.values.toList()
        BossArenas.onReset(spec.key) { between.keys.removeIf { it.type.internalName == spec.npc.main } }
        BossArenas.onSpawn(spec.key) { npc -> between.remove(npc) }
    }

    private fun betweenOf(npc: Npc, group: List<SpecSpecial>): Between =
        between.getOrPut(npc) { BetweenFight() }.groups.getOrPut(group[0].name) {
            val first = (group[0].trigger[BossAttackRules.FIRST_AFTER] as? Number)?.toInt()
            Between(0, first ?: rollBetween(group[0]), null, null)
        }

    private fun rollBetween(special: SpecSpecial): Int {
        val (lo, hi) = (special.trigger.getValue(BossAttackRules.BETWEEN_ATTACKS) as List<*>).map { (it as Number).toInt() }
        return random.of(lo, hi)
    }

    /** The count due now: `by_hp`'s below his share of hitpoints (the lowest that holds), else the rolled one. */
    private fun dueNow(npc: Npc, group: List<SpecSpecial>, state: Between): Int {
        val rows = BossAttackRules.betweenByHp(group[0].trigger[BossAttackRules.BY_HP]) ?: return state.due
        val max = npc.baseHitpointsLvl.takeIf { it > 0 } ?: return state.due
        val percent = npc.hitpoints * 100 / max
        // A group's first count (`first_after`) stands as given.
        if (state.last == null && BossAttackRules.FIRST_AFTER in group[0].trigger) return state.due
        return rows.lastOrNull { percent < it.first }?.second ?: state.due
    }

    /** One plain attack of [npc]'s (NpcAttackHitEvent). */
    public fun countBetween(npc: Npc) {
        val groups = betweenSpecials[npc.type.internalName ?: return] ?: return
        for (group in groups) betweenOf(npc, group).plain++
        between[npc]?.lastSpecial = null
    }

    /** Plain attacks [npc] has made since his last `between_attacks` special (tests; the first group's count). */
    public fun plainSinceSpecial(npc: Npc): Int = between[npc]?.groups?.values?.firstOrNull()?.plain ?: 0

    /** Plain attacks [npc] has made since the last special of [special]'s group (tests). */
    public fun plainSince(npc: Npc, special: String): Int {
        val group = betweenSpecials[npc.type.internalName ?: return 0]?.firstOrNull { g -> g.any { it.name == special } } ?: return 0
        return between[npc]?.groups?.get(group[0].name)?.plain ?: 0
    }

    /**
     * The `between_attacks` special due as [npc]'s next attack at [target], or null: a plain one. The chooser asks every
     * tick, so the pick stays until it is used or the target steps into its `not_in` box.
     */
    public fun dueBetween(npc: Npc, target: Player): SpecSpecial? {
        val groups = betweenSpecials[npc.type.internalName ?: return null] ?: return null
        for (group in groups) {
            val state = betweenOf(npc, group)
            if (state.plain < dueNow(npc, group, state) && !BossSpecEngine.alwaysTrigger) continue
            val lastSpecial = between[npc]?.lastSpecial
            val open =
                group.filter {
                    !BossAttackRules.inBox(it.trigger[BossAttackRules.NOT_IN], target.coords) &&
                        (lastSpecial == null || lastSpecial !in notAfter(it))
                }
            if (open.isEmpty()) continue
            open.firstOrNull { it.name == state.pick }?.let { return it }
            val forced = BossSpecEngine.forceSpecial?.let { name -> open.firstOrNull { it.name == name } }
            val last = group.indexOfFirst { it.name == state.last }
            val next =
                forced
                    ?: if (last < 0) open[random.of(open.size)]
                    else (1..group.size).map { group[(last + it) % group.size] }.first { it in open }
            state.pick = next.name
            return next
        }
        return null
    }

    private fun notAfter(special: SpecSpecial): List<String> =
        (special.trigger[BossAttackRules.NOT_AFTER] as? List<*>)?.mapNotNull { it as? String }.orEmpty()

    /** [special] (`between_attacks`) is [npc]'s attack: its group's count starts again (the chooser's attack does it; tests may). */
    public fun usedBetween(npc: Npc, special: SpecSpecial) {
        val group = betweenSpecials[npc.type.internalName ?: return]?.firstOrNull { g -> g.any { it.name == special.name } } ?: return
        val state = betweenOf(npc, group)
        state.plain = 0
        state.due = rollBetween(special)
        state.last = special.name
        state.pick = null
        between[npc]?.lastSpecial = special.name
    }

    /** [spec]'s `every_attacks` specials ([registerAttacks] does it; tests may alone). */
    public fun registerCounted(spec: BossSpec) {
        val counted =
            spec.specials.filter { BossAttackRules.EVERY_ATTACKS in it.trigger }
                .sortedBy { (it.trigger[BossAttackRules.PRIORITY] as? Number)?.toInt() ?: 0 }
        if (counted.isEmpty()) return
        for (n in spec.npc.fought) countedSpecials[n] = counted
        BossArenas.onReset(spec.key) { resetFight(spec) }
        BossArenas.onSpawn(spec.key) { npc ->
            fightAttacks.remove(npc)
            skipRolls.remove(npc)
            ownHitsLeft.remove(npc)
        }
    }

    /** [spec]'s boss is reset ([BossArenas.onReset]): his next fight counts from its first attack again. */
    public fun resetFight(spec: BossSpec) {
        val names = spec.npc.names
        fightAttacks.keys.removeIf { it.type.internalName in names }
        skipRolls.keys.removeIf { it.type.internalName in names }
        ownHitsLeft.keys.removeIf { it.type.internalName in names }
        // `cooldown_first`: his next fight opens inside the window again.
        cooledFirst.removeIf { it.type.internalName in names }
    }

    /* [[phases]]: the attacks he uses by his current hitpoints (Scurrius), and a hook as he enters one. */

    /**
     * One `[[phases]]` entry: below [belowPercent] of his hitpoints only [attacks] (null: all), [onEnter] as he enters.
     * [belowPercent] null: his first phase, above every threshold (Scurrius: tail and bricks only). [speed]: every plain
     * attack in the phase takes that many ticks instead of its own (Duke Sucellus's enrage: 4); null: their own. [at]: the
     * tile (his south-west) he is moved to as he enters it, from either side (Galvek: the bow, the west and east sides, the
     * middle); null: he stays. [resetDefence]: entering it, his Defence goes back to its base level (Galvek: "he will reset
     * his Defence to its original level after every phase").
     */
    public class BossPhase(
        public val belowPercent: Int?,
        public val attacks: Set<String>?,
        public val onEnter: String?,
        public val speed: Int? = null,
        public val at: CoordGrid? = null,
        public val resetDefence: Boolean = false,
    )

    /** Bosses whose last pick was a plain melee in a phase with a `speed`: that speed (its hit event applies it). */
    private val meleeSpeed = java.util.IdentityHashMap<Npc, Int>()

    /** The phase `speed` of [npc] now, or null: his attacks' own. */
    public fun phaseSpeed(npc: Npc): Int? {
        val list = phases[npc.type.internalName ?: return null] ?: return null
        val now = phaseOf(npc)
        return if (now < 0) null else list[now].speed
    }

    /**
     * A plain melee of [npc]'s has just been swung (NpcAttackHitEvent, the tick it was): in a phase with a `speed`, his
     * next attack waits that long instead of his npc's own attack rate. A ranged or magic one already took it (the
     * chooser's choice carries it); a special keeps its own.
     */
    public fun meleeSwung(npc: Npc) {
        val speed = meleeSpeed.remove(npc) ?: return
        npc.actionDelay = npc.currentMapClock + speed
    }

    /** Bosses with `[[phases]]` (by main npc), highest threshold first. */
    private val phases = HashMap<String, List<BossPhase>>()

    /** The phase each such boss is in (its index; none: above every threshold). */
    private val phaseIn = java.util.IdentityHashMap<Npc, Int>()

    /** [spec]'s `[[phases]]`, read once ([registerAttacks] does it; tests may alone). */
    public fun registerPhases(spec: BossSpec) {
        if (spec.phases.isEmpty()) return
        val read = phasesOf(spec)
        for (n in spec.npc.fought) phases[n] = read
        BossArenas.onReset(spec.key) { resetPhases(spec) }
        BossArenas.onSpawn(spec.key) { npc -> phaseIn.remove(npc) }
    }

    /**
     * Any limit his script set ([BossAttackLimits]) ends with a reset of his arena or a respawn: for every boss the
     * engine runs, with `[[phases]]` or not (a hook may limit him without phases).
     */
    public fun registerLimitClear(spec: BossSpec) {
        val names = spec.npc.names
        BossArenas.onReset(spec.key) { BossAttackLimits.clear(names) }
        BossArenas.onSpawn(spec.key) { npc -> BossAttackLimits.limit(npc, null) }
    }

    private fun phasesOf(spec: BossSpec): List<BossPhase> =
        spec.phases.map { p ->
            BossPhase(
                belowPercent = (p["below_hp_percent"] as? Number)?.toInt(),
                attacks = (p["attacks"] as? List<*>)?.map { it as String }?.toSet(),
                onEnter = p["on_enter"] as? String,
                speed = (p["speed"] as? Number)?.toInt(),
                at = (p["at"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() }?.takeIf { it.size == 3 }?.let { (x, z, level) -> CoordGrid(x, z, level) },
                resetDefence = p["reset_defence"] == true,
            )
        }

    /** [spec]'s boss is reset (and the player who fought him gone): no phase, no limit. */
    public fun resetPhases(spec: BossSpec) {
        val names = spec.npc.names
        phaseIn.keys.removeIf { it.type.internalName in names }
        BossAttackLimits.clear(names)
    }

    /** [BossAttackLimits.limit]. */
    public fun limitAttacks(npc: Npc, names: Set<String>?) {
        BossAttackLimits.limit(npc, names)
    }

    /**
     * The hook [name]: one its owner registered with [hook] (a quest's boss), else [BossHookEvent] for a listed boss's own
     * script (Scurrius), which `check` made sure his spec names in `hooks`.
     */
    private fun runHook(name: String, npc: Npc, target: Player) {
        val action = hooks[name]
        if (action != null) {
            action(npc, target)
            return
        }
        val event = BossHookEvent(npc, target, name)
        eventBus.publish(event)
        if (event.answered) return
        // Never silently nothing: his script isn't running, or doesn't know this name.
        unanswered += "${npc.type.internalName}:$name"
        while (unanswered.size > UNANSWERED_KEPT) unanswered.removeAt(0)
        logger.error { "boss hook '$name' of ${npc.type.internalName} at ${npc.coords}: no script answered its BossHookEvent" }
    }

    /**
     * Hooks published that no script answered ("npc:name"), oldest first: tests fail on them. Only the last
     * [UNANSWERED_KEPT] are kept (a live server would otherwise grow it each unanswered run; the log has them all).
     */
    public val unanswered: MutableList<String> = ArrayList()

    private val UNANSWERED_KEPT = 64

    private val logger = InlineLogger()

    /**
     * The phase [npc] is in now, by his current hitpoints (healing takes him back): the last whose threshold they are
     * below; above every threshold his first phase if it has none, else -1 (all his attacks).
     */
    public fun phaseOf(npc: Npc): Int {
        val list = phases[npc.type.internalName ?: return -1] ?: return -1
        val percent = npc.hitpoints * 100 / npc.baseHitpointsLvl.coerceAtLeast(1)
        val below = list.indexOfLast { it.belowPercent != null && percent < it.belowPercent }
        return if (below < 0 && list.first().belowPercent == null) 0 else below
    }

    /**
     * The attack names [npc] may use now (null: all). Entering a phase, from either side, runs its `on_enter` hook once
     * (Wiki Scurrius/Strategies: healed above 30% he "will reset back to phase 2 and attempt to heal again").
     */
    public fun allowedAttacks(npc: Npc, target: Player): Set<String>? {
        val list = phases[npc.type.internalName ?: return BossAttackLimits.of(npc)]
        var allowed: Set<String>? = null
        if (list != null) {
            val now = phaseOf(npc)
            if ((phaseIn[npc] ?: -1) != now) {
                phaseIn[npc] = now
                if (now >= 0) enter(npc, target, list[now])
            }
            if (now >= 0) allowed = list[now].attacks
        }
        val limit = BossAttackLimits.of(npc) ?: return allowed
        return if (allowed == null) limit else allowed intersect limit
    }

    /** [npc] enters [phase]: its `at` and `reset_defence` first, so its `on_enter` hook finds him there. */
    private fun enter(npc: Npc, target: Player, phase: BossPhase) {
        phase.at?.let {
            if (npc.coords != it) {
                npc.teleport(collision, it)
                // A teleport ends his interaction: he goes on fighting the player (as BossMoves' dash).
                npc.opPlayer2(target, aiInteractions)
            }
        }
        if (phase.resetDefence) npc.defenceLvl = npc.baseDefenceLvl
        phase.onEnter?.let { name -> runHook(name, npc, target) }
    }

    /** A plain attack counts down a `cooldown_attacks` window (Chaos Fanatic: 12 reds). */
    public fun countCooldown(npc: Npc) {
        specialCooldown.computeIfPresent(npc) { _, left -> if (left > 1) left - 1 else null }
    }

    /** [type]: the attack's hit type, for `after_style` (null: unknown, so an `after_style` special doesn't follow it). */
    public fun attackEffect(npc: Npc, target: Player, damage: Int, accurate: Boolean, type: HitType? = null) {
        val (spec, specials) = attackEffects[npc.type.internalName ?: return] ?: return
        if (!BossArenas.isBoss(npc) || npc.hitpoints <= 0) return
        for (special in specials) {
            // `after_style`: only after his attacks of that style (Duke Sucellus's slam after his melee icicles).
            val style = special.trigger[BossAttackRules.AFTER_STYLE] as? String
            if (style != null && BossAttackRules.STYLE_HITS[style] != type) continue
            if (special.trigger["needs_damage"] == true && damage <= 0) continue
            // Wiki "per successful hit": the accuracy roll passed (prayer-blocked and 0 rolls count).
            if (special.trigger["needs_hit"] == true && !accurate) continue
            if (special.unlessWorn.any { target.wears(it) }) continue
            val percent = (special.trigger["on_attack_percent"] as Number).toInt()
            // A certain effect rolls nothing.
            if (percent < 100 && !BossSpecEngine.alwaysTrigger && random.of(1, 100) > percent) continue
            happens(spec, special, npc)
            for (effect in special.effects) apply(effect, npc, target, damage, attack = null)
        }
    }

    private fun Player.wears(name: String): Boolean {
        val id = objsByName.getValue(name).id
        return (0 until worn.size).any { worn[it]?.id == id }
    }

    internal fun happens(spec: BossSpec, special: SpecSpecial, npc: Npc) {
        // Only the listed bosses' tests read it, and it is never emptied.
        if (!spec.questBoss) BossSpecEngine.fired += "${spec.key}:${special.name}"
        CombatHooks.notify { this.special(npc, "${spec.key}:${special.name}", special.trigger) }
    }

    /** An `immediate` special: all of it on the tick of the [attack] that names it. */
    private fun runNow(spec: BossSpec, attack: SpecAttack, special: SpecSpecial, npc: Npc, target: Player) {
        happens(spec, special, npc)
        animNamed(npc, attack.anim)
        special.telegraphText?.let { npc.say(it) }
        val heals = healsByHits(special)
        for (effect in special.effects) {
            when {
                heals && effect.effect == "heal_by_damage" -> Unit
                heals && effect.effect == "hits" -> healingHits(npc, target, attack, effect.params)
                // `everyone_in_arena`: the same hits for each player in his arena, each rolled and defended on its own
                // (General Graardor's slam, Kree'arra's tornadoes: "hitting all players in the room").
                effect.effect == "hits" && effect.params[BossAttackRules.EVERYONE_IN_ARENA] == true ->
                    for (player in inArena(spec, target)) apply(effect, npc, player, damage = 0, attack)
                // ... and a `knockback` for each of them (Kree'arra: "Both of these attacks hit all players in the room, and
                // can knock the player back a tile"): never out of his arena, whatever the walls allow.
                // Ours: the throw moves them without ending what they were doing. The page ("Kree'arra/Strategies") says only
                // that it "can knock the player back a tile", nothing of their attack; ranging him from the open is its own
                // play. The move's telejump clears their interaction, so it is put back.
                effect.effect == "knockback" && effect.params[BossAttackRules.EVERYONE_IN_ARENA] == true ->
                    for (player in inArena(spec, target)) {
                        val kept = player.interaction
                        knockback(npc, player, effect.params) { spec.contains(it) }
                        if (kept != null && player.interaction == null) player.interaction = kept
                    }
                else -> apply(effect, npc, target, damage = 0, attack)
            }
        }
    }

    /** [target] first, then every other player [spec]'s arena holds (the arena's own rule: [BossSpec.holds]). */
    private fun inArena(spec: BossSpec, target: Player): List<Player> =
        listOf(target) + players.filter { it !== target && spec.holds(it) }

    /** `heal_by_damage` in an immediate special: he heals by what its hits dealt, each as it lands. */
    private fun healsByHits(special: SpecSpecial): Boolean = special.effects.any { it.effect == "heal_by_damage" }

    private fun healingHits(npc: Npc, target: Player, attack: SpecAttack, params: Map<String, Any?>) {
        for ((dealt, delay) in hits(npc, target, attack, params)) healAsItLands(npc, dealt, delay)
    }

    /**
     * Heals [npc] by [dealt] (a hit as queued: after the protection prayer and the player's hitpoints) as it lands,
     * [delay] ticks on, unless he is dead or gone by then. A 0 heals nothing.
     */
    private fun healAsItLands(npc: Npc, dealt: Int, delay: Int) {
        if (dealt <= 0) return
        queues.add(maxOf(1, delay)) {
            if (!npc.isSlotAssigned || npc.hitpoints <= 0) return@add
            npc.hitpoints = minOf(npc.baseHitpointsLvl, npc.hitpoints + BossSolo.heal(npc, dealt))
        }
    }

    /** His `every_ticks` specials, on each tick of his timer: only while he fights a player he stands next to. */
    internal fun beside(spec: BossSpec, npc: Npc) {
        val target = (npc.interaction as? InteractionPlayer)?.target ?: return
        if (npc.hitpoints <= 0 || !target.isValidTarget() || !NpcAttackChoosers.meleeReach(npc, target)) return
        for (special in spec.specials) {
            val every = (special.trigger[BossAttackRules.EVERY_TICKS] as? Number)?.toInt() ?: continue
            if (npc.currentMapClock % every != 0) continue
            for (effect in special.effects) apply(effect, npc, target, damage = 0, BossAttackRules.sceneAttack(special))
        }
    }

    /** A scene ([BossDelayedSpecials.scene]): all of it at once, but not its hits ([sceneHit]). */
    internal fun runScene(spec: BossSpec, special: SpecSpecial, npc: Npc, target: Player) {
        happens(spec, special, npc)
        for (effect in special.effects) if (effect.effect != "hits") apply(effect, npc, target, damage = 0, BossAttackRules.sceneAttack(special))
    }

    /** It always lands, a tick after he swings. */
    internal fun sceneHit(npc: Npc, target: Player, hit: BossAttackRules.Hit) {
        target.queueHit(npc, 1, hit.type, if (hit.alwaysMax) hit.maxHit else random.of(hit.minHit..hit.maxHit), modifier = hit.modifier)
    }

    /** One effect on the player. [damage]: of the attack it follows; [attack]: the one that runs it as a special. */
    private fun apply(effect: SpecEffect, npc: Npc, target: Player, damage: Int, attack: SpecAttack?) {
        val p = effect.params
        when (effect.effect) {
            "stat_drain" -> {
                for (name in drainedStats(p)) {
                    val drained: StatType = statsByName.getValue(name)
                    val level = target.stat(drained)
                    val after = BossAttackRules.afterDrain(level, target.statBase(drained), p)
                    if (after < level) target.statSub(drained, constant = level - after, percent = 0)
                }
                (p["message"] as? String)?.let { target.mes(it) }
            }
            "energy_drain" -> {
                val pct = (p["percent"] as? Number)?.toInt() ?: 0
                target.runEnergy = (target.runEnergy - target.runEnergy * pct / 100).coerceAtLeast(0)
                (p["message"] as? String)?.let { target.mes(it) }
            }
            "special_energy_drain" -> {
                val pct = (p["percent"] as? Number)?.toInt() ?: 0
                target.specialEnergy = (target.specialEnergy - target.specialEnergy * pct / 100).coerceAtLeast(0)
                (p["message"] as? String)?.let { target.mes(it) }
            }
            "heal_by_damage" -> {
                if (damage > 0) npc.hitpoints = minOf(npc.baseHitpointsLvl, npc.hitpoints + BossSolo.heal(npc, damage))
            }
            // Every prayer off at once (Amoxliatl's Icicle Crash): the player may pray again straight away.
            "prayers_off" -> {
                target.disablePrayers()
                (p["message"] as? String)?.let { target.mes(it) }
            }
            // Freeze/bind (api/player PlayerFreeze): params ticks, optional immunity_ticks,
            // message (sent only when the freeze lands, not during immunity), stun (a Wiki stun, not
            // only a bind: also Player.stun for the same ticks, which Auto Retaliate reads; rsmod-backlog#1399).
            "freeze" -> {
                val ticks = (p["ticks"] as? Number)?.toInt() ?: return
                val immunity = (p["immunity_ticks"] as? Number)?.toInt() ?: FREEZE_IMMUNITY_TICKS
                if (target.freeze(ticks, source = npc, immunityTicks = immunity)) {
                    if (p["stun"] == true) target.stun(ticks)
                    if (p["stop_player"] == true) {
                        target.abortRoute()
                        target.clearInteraction()
                    }
                    (p["message"] as? String)?.let { target.mes(it) }
                }
            }
            "player_teleport" -> playerTeleport(npc, target, p)
            "knockback" -> knockback(npc, target, p)
            "unequip" -> unequip(target, p)
            "hits" -> { hits(npc, target, checkNotNull(attack), p) }
            // The attack's own projectile and anim, if it names them (Vorkath's three fires); else the dragon's.
            "dragonfire" -> dragonfire.breathe(npc, target, attack?.projectile?.let(::spot), attack?.anim?.let(::seq), p["family"] as? String)
            "hook" -> runHook(p["name"] as String, npc, target)
            // Multi-tick specials (BossMovesScript).
            in BossMovesScript.EFFECTS -> eventBus.publish(BossMoveEvent(npc, target, effect))
        }
    }

    private fun drainedStats(p: Map<String, Any?>): List<String> =
        (p["stats"] as? List<*> ?: listOf(p["stat"])).map { it.toString() }

    /**
     * `hits`: the attack's projectile, one roll of `lands_one_in` for all of it (no accuracy: without the param
     * it always lands), what the player sees of it, then each hit. A miss hits 0. A hit with `accuracy` can miss by
     * itself, by the npc's accuracy for the hit's style. With `as_attack` the player defends and each hit is told to
     * everyone who follows attacks, as a plain attack's is, but with what prayer left of it.
     */
    private fun hits(npc: Npc, target: Player, attack: SpecAttack, p: Map<String, Any?>): List<Pair<Int, Int>> {
        val flight =
            attack.projectile?.let {
                val path = if (attack.style == "ranged") projanims.arrow else projanims.magic_spell
                worldRepo.projAnim(npc, target, spot(it), path).durations
            }
        val lands = BossAttackRules.lands((p["lands_one_in"] as? Number)?.toInt()) { random.of(it) }
        (if (lands) attack.impactSpotanim else attack.missSpotanim)?.let {
            // Without a projectile: at once, at the attack's opt-in `impact_height` (else on the ground, as before).
            if (flight != null) {
                target.spotanim(spot(it), delay = flight.clientDelay, height = IMPACT_HEIGHT)
            } else {
                target.spotanim(spot(it), height = attack.impactHeight ?: 0)
            }
        }
        // `chain`: once a hit misses, every hit after it does.
        val chain = p["chain"] == true
        var missed = false
        val rolled =
            BossAttackRules.hits(attack, p).map { hit ->
                val landed = lands && BossAttackRules.chainLands(chain, missed) { rollsIn(npc, target, hit) }
                if (!landed) missed = true
                val damage =
                    when {
                        !landed -> 0
                        // `current_hp_percent`: that share of the player's hitpoints now, no roll (Blood Forfeit).
                        hit.currentHpPercent != null -> target.hitpoints * hit.currentHpPercent / 100
                        hit.alwaysMax -> hit.maxHit
                        else -> {
                            val max = if (hit.type == HitType.Ranged) TrollRocks.maxHit(npc.type.internalName.orEmpty(), target, hit.maxHit) else hit.maxHit
                            // `min_hit`: a hit that gets through deals at least that (never above what the max allows).
                            random.of(minOf(hit.minHit, max)..max)
                        }
                    }
                Triple(hit, landed, damage)
            }
        // `self_cost_percent`: he gives up that share of his own hitpoints as he throws them, never his last one.
        (p["self_cost_percent"] as? Number)?.toInt()?.let { pct -> npc.hitpoints = maxOf(1, npc.hitpoints - npc.hitpoints * pct / 100) }
        val asAttack = p["as_attack"] == true
        val sentHits = ArrayList<Pair<Int, Int>>()
        for ((hit, landed, damage) in rolled) {
            val delay = hit.delay ?: maxOf(1, checkNotNull(flight).serverDelay)
            // `prayer_at_landing`: the player's prayer is judged as it lands, not as it is thrown (a hit is judged as it
            // is queued): Amoxliatl's icicle, thrown as her prayers go off ("Protect from Magic, put back on, negates it").
            // `unless_hidden`: judged as it lands, `delay` ticks after the attack (the attack's tick is 0): a player the
            // boss can't see then (a pillar between them, the real map's line of sight to his footprint) is missed, with
            // `hidden_message` (Duke Sucellus's Freezing Gaze, Wiki: "not standing directly behind a pillar 5 ticks (3
            // seconds) after the attack is initiated"). Where the player stands as that tick begins counts: the world
            // queue runs before players move, and the hit queued then lands in the same tick.
            if (hit.unlessHidden && delay > 1) {
                queues.add(delay) {
                    if (!npc.isSlotAssigned || npc.hitpoints <= 0 || !target.isSlotAssigned) return@add
                    if (hidden(npc, target)) {
                        hit.hiddenMessage?.let { target.mes(it) }
                    } else {
                        target.queueHit(npc, 1, hit.type, damage, modifier = hit.modifier)
                        // `prayers_off`: the hit got to them (Robert the Strong's Strong Arrow).
                        if (hit.prayersOff) target.disablePrayers()
                    }
                }
                continue
            }
            // `lands_if`: judged as it lands, as `unless_hidden` is, by his own script (where the player stands then).
            val landsIf = hit.landsIf
            if (landsIf != null) {
                val index = rolled.indexOfFirst { it.first === hit }
                queues.add(delay) {
                    if (!npc.isSlotAssigned || npc.hitpoints <= 0 || !target.isSlotAssigned) return@add
                    val asks = BossHitLandsEvent(npc, target, landsIf, index, landed)
                    eventBus.publish(asks)
                    if (!asks.answered) logger.error { "lands_if '$landsIf' of ${npc.type.internalName}: no script answered its BossHitLandsEvent" }
                    if (asks.lands) {
                        val sent = target.queueHit(npc, 1, hit.type, damage, modifier = hit.modifier)
                        asks.dealt?.invoke(sent.damage)
                    }
                }
                continue
            }
            if (hit.prayerAtLanding && delay > 1) {
                queues.add(delay - 1) {
                    if (!npc.isSlotAssigned || npc.hitpoints <= 0 || !target.isSlotAssigned) return@add
                    val sent = target.queueHit(npc, 1, hit.type, damage, modifier = hit.modifier)
                    // With `as_attack`, told as it lands, with what the prayer then left of it (the Phantom Muspah's
                    // magic). Amoxliatl's icicle, the only other one, has no `as_attack`: nothing changes for her.
                    if (asAttack) eventBus.publish(NpcAttackHitEvent(npc, target, hit.type, sent.damage, landed))
                }
                continue
            }
            val sent = target.queueHit(npc, delay, hit.type, damage, modifier = hit.modifier)
            sentHits += sent.damage to delay
            if (asAttack) eventBus.publish(NpcAttackHitEvent(npc, target, hit.type, sent.damage, landed))
        }
        if (asAttack) target.combatPlayDefendAnim(types.objs)
        return sentHits
    }

    /**
     * The `hits` effects of [special] at [target], as they run when [attack] (which names it) is [npc]'s attack. Tests
     * only (a made-up spec, without a fight): boot never calls it.
     */
    public fun runHits(npc: Npc, target: Player, attack: SpecAttack, special: SpecSpecial) {
        val heals = healsByHits(special)
        for (effect in special.effects) {
            if (effect.effect != "hits") continue
            if (heals) healingHits(npc, target, attack, effect.params) else hits(npc, target, attack, effect.params)
        }
    }

    /** [runHits] for [spec]'s boss, whose arena `everyone_in_arena` reads, as [runNow] does. Tests only. */
    public fun runHits(spec: BossSpec, npc: Npc, target: Player, attack: SpecAttack, special: SpecSpecial) {
        for (effect in special.effects) {
            if (effect.effect != "hits") continue
            val players = if (effect.params[BossAttackRules.EVERYONE_IN_ARENA] == true) inArena(spec, target) else listOf(target)
            for (player in players) hits(npc, player, attack, effect.params)
        }
    }

    /**
     * The whole `immediate` special of [attack] (its hits and the rest, a room-wide knockback included), as [npc]'s fight
     * runs it when [attack] is his attack ([runNow]). Tests only: [runHits] runs only the hits.
     */
    public fun runImmediate(spec: BossSpec, npc: Npc, target: Player, attack: SpecAttack) {
        val special = spec.specials.single { it.name == attack.special }
        require(special.immediate) { "boss spec ${spec.key}: special ${special.name} is not immediate" }
        runNow(spec, attack, special, npc, target)
    }

    /** [npc] can't see [target]: no line of sight from the player's tile to his footprint (another level: hidden). */
    internal fun hidden(npc: Npc, target: Player): Boolean = bossHiddenFrom(lines, npc.coords, npc.visType.size, target.coords)

    /**
     * Whether [hit] of [npc] gets through [target]'s defence: always, unless it has `accuracy`; then by his accuracy
     * roll for its style (`against_magic_defence`: his ranged against their magic defence). The `hits` effect asks this
     * of each hit; public for the tests that count it over many rolls.
     */
    public fun rollsIn(npc: Npc, target: Player, hit: BossAttackRules.Hit): Boolean =
        !hit.accuracy || if (hit.against != null) accurateAgainst(npc, target, hit.against) else accurate(npc, target, hit.type, hit.againstMagicDefence, hit.againstRangedDefence)

    private fun accurate(npc: Npc, target: Player, type: HitType, againstMagicDefence: Boolean, againstRangedDefence: Boolean): Boolean =
        when (type) {
            // Magical ranged (Thermy, Wiki infobox): his ranged attack against the player's magic defence.
            HitType.Ranged ->
                if (againstMagicDefence) accuracy.rollMagicalRangedAccuracy(npc, target, random) else accuracy.rollRangedAccuracy(npc, target, random)
            // Ranged magic (Kree'arra): his magic attack against the player's ranged defence.
            HitType.Magic ->
                if (againstRangedDefence) accuracy.rollRangedMagicAccuracy(npc, target, random) else accuracy.rollMagicAccuracy(npc, target, random)
            else -> error("accuracy of a $type hit")
        }

    /** `against`: a typeless hit's accuracy, as his melee of that kind against the player's defence of it. */
    private fun accurateAgainst(npc: Npc, target: Player, against: String): Boolean =
        accuracy.rollMeleeAccuracy(npc, target, MELEE_TYPES.getValue(against), random)

    internal fun spot(name: String): SpotanimType = spotsByName[name] ?: throw BossSpecException("unknown spotanim '$name'")

    private fun seq(name: String): SeqType = seqsByName[name] ?: throw BossSpecException("unknown seq '$name'")

    /**
     * Chaos Elemental's Confusion: the player lands on a free tile `min`-`max` tiles away, farther
     * from the boss than before (Wiki: "somewhere nearby, away from it").
     */
    internal fun playerTeleport(npc: Npc, target: Player, p: Map<String, Any?>) {
        val min = (p["min"] as? Number)?.toInt() ?: 2
        val max = (p["max"] as? Number)?.toInt() ?: 5
        val dest = awayTile(npc, target.coords, min, max) ?: return
        PathingEntityCommon.telejump(target, collision, dest)
        (p["message"] as? String)?.let { target.mes(it) }
    }

    /**
     * Chaos Elemental's Madness / Chaos Fanatic's disarm: up to `max` worn items go to free inventory
     * slots; a full inventory blocks it (Wiki strategies: inventory-blocking food).
     */
    internal fun unequip(target: Player, p: Map<String, Any?>) {
        val max = (p["max"] as? Number)?.toInt() ?: 4
        // Optional `slots`: Wearpos names (e.g. ["RightHand"]) the effect may take from.
        val only = (p["slots"] as? List<*>)?.mapNotNull { n -> Wearpos.entries.firstOrNull { it.name.equals(n as? String, ignoreCase = true) }?.slot }
        val slots = (0 until target.worn.size).filter { target.worn[it] != null && (only == null || it in only) }.toMutableList()
        // Fisher-Yates on the game random (tests can pin it).
        for (i in slots.size - 1 downTo 1) {
            val j = random.of(0, i)
            slots[i] = slots[j].also { slots[j] = slots[i] }
        }
        var moved = 0
        for (slot in slots) {
            if (moved >= max || target.inv.freeSpace() == 0) break
            if (unequipOp.unequip(target, slot, target.worn, target.inv) is WornUnequipResult.Success) moved++
        }
        if (moved > 0) (p["message"] as? String)?.let { target.mes(it) }
    }

    /**
     * `knockback` (Dad's giant swing): the player flies up to `tiles` tiles straight away from him, tile by tile, and
     * stops before the first step that can't be walked (a wall, a closed gate), so he never lands on a blocked tile or
     * behind one. Then he is stunned for `stun_ticks`, also when he didn't move (Wiki: near a wall only the stun).
     * Another player on the tile is no wall: two may end up on one tile.
     */
    internal fun knockback(npc: Npc, target: Player, p: Map<String, Any?>, stays: (CoordGrid) -> Boolean = { true }) {
        // `unless_prayer`: protection prayers that stop the throw and the stun (the Ice Troll King: Magic or Missiles).
        val stoppedBy = (p["unless_prayer"] as? List<*>)?.map { it.toString() }.orEmpty()
        if (stoppedBy.any { target.praysAgainst(it) }) return
        val tiles = (p["tiles"] as? Number)?.toInt() ?: 0
        val (dx, dz) = awayFrom(npc, target.coords)
        var at = target.coords
        var moved = 0
        while (moved < tiles && (dx != 0 || dz != 0)) {
            if (!steps.canTravel(at.level, at.x, at.z, dx, dz)) break
            // [stays]: the room-wide knockback keeps everyone in the arena (a door or an open edge is no wall).
            if (!stays(at.translate(dx, dz))) break
            at = at.translate(dx, dz)
            moved++
        }
        (p["anim"] as? String)?.let { target.anim(seq(it)) }
        if (moved > 0) PathingEntityCommon.telejump(target, collision, at)
        (p["stun_ticks"] as? Number)?.toInt()?.takeIf { it > 0 }?.let { stun(npc, target, it) }
        (p["message"] as? String)?.let { target.mes(it) }
    }

    /**
     * Wiki "Stun (status)": no walking and no attacking for [ticks], but eating and teleporting still work. The walk
     * is a freeze without immunity after it; the attack waits for the player's action delay, which eating only adds to.
     */
    private fun stun(npc: Npc, target: Player, ticks: Int): Unit = stunPlayer(npc, target, ticks)

    /** The step that moves [from] straight away from [npc]'s footprint (0,0 under him). */
    private fun awayFrom(npc: Npc, from: CoordGrid): Pair<Int, Int> {
        val size = npc.visType.size
        val dx =
            when {
                from.x < npc.coords.x -> -1
                from.x > npc.coords.x + size - 1 -> 1
                else -> 0
            }
        val dz =
            when {
                from.z < npc.coords.z -> -1
                from.z > npc.coords.z + size - 1 -> 1
                else -> 0
            }
        return dx to dz
    }

    /** A free tile [min]-[max] tiles from [from] that is farther from [npc] than [from] (20 tries). */
    private fun awayTile(npc: Npc, from: CoordGrid, min: Int, max: Int): CoordGrid? {
        val centre = npc.coords.translate(npc.type.size / 2, npc.type.size / 2)
        val now = from.chebyshevDistance(centre)
        repeat(AWAY_TRIES) {
            val dx = random.of(-max, max)
            val dz = random.of(-max, max)
            if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) < min) return@repeat
            val c = from.translate(dx, dz)
            if (c.chebyshevDistance(centre) <= now) return@repeat
            if (!collision.isZoneValid(c) || collision[c.x, c.z, c.level] and BLOCKING != 0) return@repeat
            return c
        }
        return null
    }

    /**
     * `hooks = ["spec_attacks"]`: the boss fights with its spec `[[attacks]]` (weighted pick per
     * attack; a melee style, or any range-1 attack, only when the player stands in melee reach,
     * which uses the npc's own melee). `when` limits an attack to one form (the shown npc), `when_prayer` and
     * `unless_prayer` to what the player prays;
     * `special` runs that `[[specials]]` entry as the attack (Vet'ion's lightning): [start] does, or
     * this class itself if it is `immediate`. The npc also needs its ranged reach in api/combat
     * npc_hybrid.tsv, and so does every npc he changes into (Hydra's forms: HydraFormsEditor). A boss
     * whose attacks name a `distance` and has none for where he is walks up.
     * [after] is called when an `immediate` special is done.
     */
    public fun registerAttacks(
        spec: BossSpec,
        after: (npc: Npc, target: Player) -> Unit = { _, _ -> },
        start: (npc: Npc, target: Player, special: SpecSpecial) -> Unit,
    ) {
        val choices =
            spec.attacks.map { a ->
                val seq = a.anim?.let(::seq)
                val travel = a.projectile?.let(::spot)
                val impact = a.impactSpotanim?.let(::spot)
                a.missSpotanim?.let(::spot)
                val special =
                    a.special?.let { name ->
                        spec.specials.firstOrNull { it.name == name }
                            ?: throw BossSpecException("boss spec ${spec.key}: attack ${a.name} names unknown special '$name'")
                    }
                val choice: NpcAttackChoice =
                    when {
                        special != null ->
                            NpcAttackChoice.Special(a.speed) { npc, target ->
                                if (a.cooldownAttacks > 0) specialCooldown[npc] = a.cooldownAttacks
                                if (BossAttackRules.EVERY_ATTACKS in special.trigger) countSpecialAttack(npc, special)
                                if (BossAttackRules.BETWEEN_ATTACKS in special.trigger) usedBetween(npc, special)
                                if (special.immediate) {
                                    runNow(spec, a, special, npc, target)
                                    after(npc, target)
                                } else {
                                    start(npc, target, special)
                                }
                            }
                        a.style == "ranged" -> NpcAttackChoice.Ranged(a.maxHit, a.speed, anim = seq, impact = impact, travel = travel)
                        a.style == "magic" -> NpcAttackChoice.Magic(a.maxHit, a.speed, anim = seq, impact = impact, travel = travel)
                        a.meleeReach != null -> NpcAttackChoice.LongMelee
                        // A plain melee at the spec's `speed` (rsmod-backlog#1585: it was the npc's attack rate).
                        a.style.startsWith("melee") -> NpcAttackChoice.Melee(a.speed)
                        else -> throw BossSpecException("boss spec ${spec.key}: attack style '${a.style}' has no spec_attacks mapping")
                    }
                a to choice
            }
        // `skip_if_inv_full` specials are never chosen into a full pack (Wiki Chaos Elemental
        // strategies: inventory-blocking food makes it "never use its Madness attack").
        val skipWhenFull =
            spec.attacks.filter { a -> spec.specials.firstOrNull { it.name == a.special }?.params?.get("skip_if_inv_full") == true }
                .map { it.name }.toSet()
        val measures = spec.attacks.any { it.meleeReach != null }
        val asksTargeted = spec.attacks.any { it.whenTargeted != null }
        val counted = spec.specials.filter { BossAttackRules.EVERY_ATTACKS in it.trigger }.map { it.name }.toSet()
        val betweens = spec.specials.filter { BossAttackRules.BETWEEN_ATTACKS in it.trigger }.map { it.name }.toSet()
        // `cooldown_first`: the fight opens inside that attack's window (his first special comes after it).
        val firstWindow = spec.attacks.filter { it.cooldownFirst }.maxOfOrNull { it.cooldownAttacks } ?: 0
        if (firstWindow > 0) {
            // A reset or a respawn (the same npc again) starts a new fight: inside the window again. A quest's boss is a
            // new npc each time, whose fight opens inside it anyway.
            val names = spec.npc.names
            BossArenas.onReset(spec.key) { cooledFirst.removeIf { it.type.internalName in names } }
            BossArenas.onSpawn(spec.key) { npc -> cooledFirst.remove(npc) }
        }
        registerCounted(spec)
        registerBetween(spec)
        registerLimitClear(spec)
        registerPhases(spec)
        for (n in spec.npc.fought) NpcAttackChoosers.register(n) { npc, target ->
            if (!BossArenas.isBoss(npc)) return@register null
            // [[phases]] first: entering one may move him (`at`), so his reach is measured from where he then stands.
            val allowed = allowedAttacks(npc, target)
            val reach = NpcAttackChoosers.meleeReach(npc, target)
            val tiles = if (measures) clearTiles(npc, target) else BossAttackRules.tilesWhen(reach)
            val form = npc.visType.internalName
            // While a `cooldown_attacks` window runs only plain attacks are picked (the chooser runs
            // every tick; the window counts real attacks, see NpcAttackHitEvent).
            if (firstWindow > 0 && cooledFirst.add(npc)) specialCooldown[npc] = firstWindow
            val cooling = (specialCooldown[npc] ?: 0) > 0
            // `when_targeted`: whether a player in his arena targets him now (read only for a spec that asks).
            val targeted = if (asksTargeted) targetedBy(spec, npc) else null
            val reachable =
                spec.attacks.filter {
                    (it.whenTargeted == null || it.whenTargeted == targeted) &&
                    BossAttackRules.reaches(it, reach, tiles) &&
                        BossAttackRules.suits(it) { style -> target.praysAgainst(style) } &&
                        (it.whenForm == null || it.whenForm == form) &&
                        !(cooling && it.special != null) &&
                        !(it.name in skipWhenFull && target.inv.freeSpace() == 0)
                }
            // [[phases]] and his hook's limit: everything limited away, he waits (no walking up to melee).
            if (allowed != null && allowed.isEmpty()) return@register null
            val usable =
                BossAttackRules.farWaits(spec, if (allowed == null) reachable else reachable.filter { it.name in allowed }, tiles)
            val forced = BossSpecEngine.forceSpecial?.let { name -> usable.firstOrNull { it.special == name } }
            // every_attacks: on its attack the due special is the attack (out of its reach, a plain one); its
            // attack is never picked by weight.
            val due =
                when {
                    forced != null -> null
                    counted.isNotEmpty() -> dueSpecial(npc)?.let { s -> usable.firstOrNull { it.special == s.name } }
                    // between_attacks: after its count the due special is the attack (out of its reach, a plain one).
                    betweens.isNotEmpty() -> dueBetween(npc, target)?.let { s -> usable.firstOrNull { it.special == s.name } }
                    else -> null
                }
            val plain = usable.filter { it.special !in counted && it.special !in betweens }
            val attack = forced ?: due ?: BossAttackRules.choose(plain, spec.singleWithoutRoll, reach, tiles) { random.of(it) }
            // Melee out of reach isn't swung: he waits there, walking up.
            if (attack == null) {
                if (!spec.byDistance) return@register null
                // A listed boss (npc_hybrid reach, asked from afar) walks up: nothing he has reaches from here
                // (Vardorvis, CI 51195808248: he stood at his reach and never came in). His mode rebuilds the
                // interaction each tick, so NpcApRanges holds it (as Obor's).
                if (!spec.questBoss) {
                    NpcApRanges[npc] = 1
                    npc.interaction?.apRange = 1
                }
                return@register NpcAttackChoice.Melee()
            }
            // Something reaches: his own reach again.
            if (spec.byDistance && !spec.questBoss) NpcApRanges.clear(npc)
            val choice = choices.first { it.first === attack }.second
            // A phase's `speed`: a plain attack takes it instead of its own; a special keeps its own.
            val speed = phaseSpeed(npc)
            meleeSpeed.remove(npc)
            when {
                speed == null -> choice
                choice is NpcAttackChoice.Ranged -> choice.copy(speed = speed)
                choice is NpcAttackChoice.Magic -> choice.copy(speed = speed)
                choice is NpcAttackChoice.Melee || choice === NpcAttackChoice.LongMelee -> {
                    meleeSpeed[npc] = speed
                    choice
                }
                else -> choice
            }
        }
    }

    /**
     * Whether a player in [spec]'s arena targets [npc]: their interaction is with him (an attack, a spell, or the
     * walk up to either). Kree'arra's Strategies: "Kree'arra must be targeted off-tick (when the player is not
     * attacking) or he will attempt to use Melee."
     */
    private fun targetedBy(spec: BossSpec, npc: Npc): Boolean =
        players.any { p -> (p.interaction as? InteractionNpc)?.target === npc && spec.holds(p) }

    /** For `melee_reach`: how far away [target] is, or out of any reach with something in between. */
    private fun clearTiles(npc: Npc, target: Player): Int {
        if (npc.coords.level != target.coords.level) return BossAttackRules.tilesWhen(close = false)
        val size = npc.visType.size
        val clear = lines.hasLineOfWalk(target.coords, npc.coords, destWidth = size, destLength = size)
        return if (clear) NpcAttackChoosers.tilesApart(npc, target) else BossAttackRules.tilesWhen(close = false)
    }

    /** [style]: `melee`, `ranged` or `magic`. */
    private fun Player.praysAgainst(style: String): Boolean =
        when (style) {
            "melee" -> vars[varbits.protect_from_melee]
            "ranged" -> vars[varbits.protect_from_missiles]
            "magic" -> vars[varbits.protect_from_magic]
            else -> error("no prayer protects from $style")
        } == 1

    internal fun animNamed(npc: Npc, name: Any?) {
        val seq = (name as? String)?.let { seqsByName[it] } ?: return
        npc.anim(seq)
    }

    internal companion object {
        /** The stun of every effect with `stun_ticks` (knockback, scatter_strikes): see [stun]. */
        internal fun stunPlayer(npc: Npc, target: Player, ticks: Int) {
            target.abortRoute()
            target.clearInteraction()
            if (!target.freeze(ticks, source = npc, immunityTicks = 0)) {
                // Already frozen, or immune after a freeze (the Ice Troll King's ice): a stun is no freeze and still holds
                // him, so the hold lasts at least the stun, and any immunity he had runs on from its end.
                val until = target.currentMapClock + ticks
                if (target.frozenUntil < until) {
                    target.frozenUntil = until
                    target.freezeSource = npc
                    target.freezeRange = NPC_STUN_RANGE
                }
                target.freezeImmuneUntil = maxOf(target.freezeImmuneUntil, target.frozenUntil)
            }
            target.stun(ticks)
            target.actionDelay = maxOf(target.actionDelay, target.currentMapClock + ticks)
            target.spotanim(spotanims.stunned, height = STUN_HEIGHT)
        }

        /** `against`'s names (BossAttackRules.MELEE_KINDS) as the accuracy formulae's melee kinds. */
        private val MELEE_TYPES = mapOf("stab" to MeleeAttackType.Stab, "slash" to MeleeAttackType.Slash, "crush" to MeleeAttackType.Crush)
        private const val AWAY_TRIES = 20
        private const val IMPACT_HEIGHT = 124
        /** As the stun of a pickpocket or a wall beast. */
        private const val STUN_HEIGHT = 100
        /** As freeze()'s npc default: the stun ends if he is farther than this. */
        private const val NPC_STUN_RANGE = 12
        val BLOCKING =
            CollisionFlag.LOC or CollisionFlag.BLOCK_WALK or CollisionFlag.WALL_NORTH or
                CollisionFlag.WALL_EAST or CollisionFlag.WALL_SOUTH or CollisionFlag.WALL_WEST
    }
}
