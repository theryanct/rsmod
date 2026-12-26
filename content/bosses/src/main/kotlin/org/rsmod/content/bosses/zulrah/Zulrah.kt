package org.rsmod.content.bosses.zulrah

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.combat.commons.npc.combatDefaultRetaliateOp
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.NpcRespawnedEvent
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.interact.NpcApRanges
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.poison.applyVenom
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossHitOnHimEvent
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.content.bosses.toolkit.BossMoveEvent
import org.rsmod.content.bosses.toolkit.bossHiddenFrom
import org.rsmod.content.bosses.toolkit.contains
import org.rsmod.events.EventBus
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.map.collision.isWalkBlocked
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Zulrah's own parts (specs/zulrah.toml runs her stats, attacks, venom clouds, tail, arena and drops). Wiki "Zulrah"
 * and "Zulrah/Strategies":
 * - Her rotations: the fight opens with her green form in the middle filling the shrine with venom clouds, then one of
 *   the four rotations (at random), phase by phase. Each phase is a form, a spot and its attacks in order, from the
 *   Wiki's rotation lists. Every attack of her spec runs `zulrah_step` last: it names her next attack
 *   ([BossAttackLimits]), once an attack. When a phase's attacks are spent she dives (once her last attack is done) and
 *   resurfaces as the next. Each rotation ends with her green in the middle (Ranged x5, then clouds), which "counts as
 *   the first phase of the new rotation".
 * - "Jad" phases alternate Ranged and Magic, starting as the Wiki says per rotation.
 * - While she is under: no attack (nothing named), no op on her, and a hit on her does nothing until she resurfaces,
 *   when it is dealt ("If struck with a hit just as it dives, the hit will register on Zulrah shortly after it
 *   resurfaces"): no kill while she is under.
 * - "Damage at Zulrah is capped at 50, with any hits greater than this amount dealing 45-50 damage instead" (her
 *   `hit_hook`).
 * - Venom (`zulrah_venom`): her ranged and magic hits whose accuracy roll passed, "even if blocked by a protection
 *   prayer"; snakelings' hits that deal damage ("Zulrah and its snakelings inflict venom with their attacks").
 * - Snakelings (`zulrah_orb`): a white orb lands [ORB_LAND_TICKS] later on an island tile, melee or magic at random
 *   ("Each snakeling attacks with either magic or melee, but never both"). They "die off if they have been lingering
 *   around for more than 40 seconds" and "automatically die off with Zulrah when it is killed"; they go with her
 *   fight's end too (a reset: leaving, logging out, dying). An orb that lands while she is under brings its snakeling
 *   as she resurfaces ("The summoned snakeling will only appear after Zulrah reemerges").
 * - Her kill: "A Zul-andra teleport scroll will also be dropped near the player" (its Read is the arena's exit).
 * One tick source: her engine timer (aiTimer, 1 tick), nothing on the world queue re-queues itself.
 * Estimates: [DIVE_TICKS] (the Wiki gives none), [ORB_LAND_TICKS], [EXIT_TICKS]. Authored: her four spots (her 5x5's
 * south-west tile, placed on the shrine's map).
 */
public class ZulrahScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val players: PlayerList,
    private val collision: CollisionFlagMap,
    private val clock: MapClock,
    private val aiInteractions: AiPlayerInteractions,
    private val lines: RayCastValidator,
) : PluginScript() {
    private lateinit var events: EventBus

    /** A hit on her while she was under: dealt as she resurfaces. */
    public class Deferred(public val player: Player, public val type: HitType, public val damage: Int)

    /** A white orb in flight: its snakeling comes at [at] (or as she resurfaces, if she is under then). */
    public class Orb(public val at: Int, public val target: Player)

    /** One fight of hers. */
    public class Fight(public val npc: Npc) {
        public var rotation: Int = 0
        /** The phase she is in; [phaseIndex] -1: the opening, [ROTATIONS] size: the closing green middle. */
        public var phase: Phase = OPENING
        public var phaseIndex: Int = -1
        /** The next of [phase]'s attacks. */
        public var stepIndex: Int = 0
        /** Every attack she has made this fight (one `zulrah_step` each). */
        public var attacks: Int = 0
        /** Her aimed attacks spent with no hit on a player she couldn't see ([unseen]), of [attacks]. */
        public var unseenSpent: Int = 0
        /** Her phase's attacks are spent: she dives once her last is done. */
        public var spent: Boolean = false
        public var diving: Boolean = false
        public var surfaceAt: Int = -1
        public var target: Player? = null
        public val deferred: MutableList<Deferred> = ArrayList()
        /** Hits on her already in flight as she dived (their damage set as they were queued): back as she surfaces. */
        public val held: MutableList<Any?> = ArrayList()
        public val orbs: MutableList<Orb> = ArrayList()
        public val snakelings: MutableList<Npc> = ArrayList()
        /** The forms she surfaced as, in order (the opening's green first). */
        public val forms: MutableList<Form> = ArrayList()
        public var over: Boolean = false
    }

    private val fights = IdentityHashMap<Npc, Fight>()

    private lateinit var spec: BossSpec

    override fun ScriptContext.startup() {
        spec = BossSpecLoader.load(KEY)
        events = eventBus
        BossArenas.onSpawn(KEY) { npc -> start(npc) }
        BossArenas.onReset(KEY) { for (fight in fights.values.toList()) end(fight) }
        for (form in Form.entries) onAiTimer(form.npc) { tick(npc) }
        // A player's shot in flight as she dives queues her retaliation as it lands: under water she makes none (her
        // mode is gone, so the default would make a plain attack). Up again she targets the player herself.
        for (form in Form.entries) {
            onNpcQueue(form.npc, queues.com_retaliate_player) { if (fights[npc]?.diving != true) npc.combatDefaultRetaliateOp(aiInteractions) }
        }
        onEvent<BossHookEvent> {
            if (npc.type.internalName != MAIN) return@onEvent
            when (name) {
                STEP_HOOK -> stepped(npc, target)
                ORB_HOOK -> orb(npc, target)
                VENOM_HOOK -> target.applyVenom()
                else -> return@onEvent
            }
            answer()
        }
        onEvent<BossHitOnHimEvent> { if (name == HIT_HOOK) hitOnHer(this) }
        onEvent<NpcAttackHitEvent> {
            if (npc.type.internalName in SNAKELINGS && accurate && type != HitType.Typeless) target.applyVenom()
        }
        onEvent<NpcKilledEvent> { if (npc.type.internalName == MAIN) killed(npc, hero) }
        onEvent<NpcRespawnedEvent> { if (npc.type.internalName == MAIN) fights[npc]?.let { end(it) } }
        live = this@ZulrahScript
    }

    public fun fightOf(npc: Npc): Fight? = fights[npc]

    /** Whether [npc] (her, where she is now) can see a player on [tile]: the line of sight her attacks need ([unseen]). */
    public fun sees(npc: Npc, tile: CoordGrid): Boolean = !bossHiddenFrom(lines, npc.coords, npc.visType.size, tile)

    /** Players in her shrine. */
    public fun inside(): List<Player> = players.filter { it.isSlotAssigned && spec.contains(it.coords) }

    /* Her rotation */

    private fun start(npc: Npc) {
        fights.remove(npc)?.let { end(it) }
        val fight = Fight(npc)
        fight.rotation = forceRotation ?: random.of(ROTATIONS.size)
        fights[npc] = fight
        // Her reach: her types keep the npc_attacks.tsv row's (TYPE_REACH), as the Hydra's spawn holds his approach.
        NpcApRanges[npc] = REACH
        // She spawns green in the middle: the opening.
        show(fight, OPENING)
        npc.aiTimer(1)
    }

    /** Her fight is over: her snakelings go, she is green and seen again, nothing is named for her. */
    public fun end(fight: Fight) {
        fight.over = true
        fights.remove(fight.npc)
        for (s in fight.snakelings) if (s.isSlotAssigned) runCatching { npcRepo.del(s, Int.MAX_VALUE) }
        fight.snakelings.clear()
        fight.orbs.clear()
        fight.deferred.clear()
        fight.held.clear()
        val npc = fight.npc
        npc.untargetableUntil = -1
        NpcApRanges.clear(npc)
        if (npc.transmog != null) npc.resetTransmog()
        npc.showAllOps()
        BossAttackLimits.limit(npc, null)
    }

    /** Her `zulrah_step`: one attack made; her next is named, or she dives once it is done. */
    private fun stepped(npc: Npc, target: Player) {
        val fight = fights[npc] ?: return
        fight.target = target
        fight.attacks++
        fight.stepIndex++
        name(fight)
    }

    /** The attack she makes next (its names), or none: spent (she dives) or under. */
    private fun next(fight: Fight): Set<String> {
        if (fight.diving || fight.spent) return emptySet()
        return fight.phase.steps.getOrNull(fight.stepIndex) ?: emptySet()
    }

    private fun name(fight: Fight) {
        if (!fight.diving && fight.stepIndex >= fight.phase.steps.size) fight.spent = true
        BossAttackLimits.limit(fight.npc, next(fight))
    }

    /** She shows [phase]: its form, at its spot, its attacks from the first. */
    private fun show(fight: Fight, phase: Phase) {
        val npc = fight.npc
        fight.phase = phase
        fight.stepIndex = 0
        fight.spent = false
        if (phase.form == Form.Green) {
            if (npc.transmog != null) npc.resetTransmog()
        } else {
            npc.transmog(npcTypes[phase.form.npc], Int.MAX_VALUE)
        }
        if (npc.coords != phase.spot.grid) npc.telejump(collision, phase.spot.grid)
        fight.forms += phase.form
        name(fight)
    }

    /**
     * A player in her shrine she can't see (a pillar between them): her attack, due now, can't be made at them (it
     * needs line of sight), and her phase would wait for it for good. Derived, not quoted: the Wiki calls such tiles
     * safespots and advises hiding through a phase, which works only if the phase runs on. So the attack is spent at
     * her pace (its speed): an aimed one (a shot, the tail) with no hit; a barrage or an orb, which lands on the island
     * and not on the player, as it would be made. Then her step, as after any attack: the phase runs on and she dives
     * on time. With nobody in her shrine she still waits.
     */
    private fun unseen(fight: Fight, now: Int) {
        val npc = fight.npc
        val target = fight.target?.takeIf { it.isSlotAssigned && spec.contains(it.coords) } ?: inside().firstOrNull() ?: return
        if (sees(npc, target.coords)) return
        val names = next(fight)
        val attack = spec.attacks.firstOrNull { it.name in names } ?: return
        npc.actionDelay = now + attack.speed
        if (attack.name in AIMED) {
            fight.unseenSpent++
        } else {
            // Made as she makes it: her attack's animation, then what it does.
            attack.anim?.let { ZulrahSeqs.byName[it] }?.let { npc.anim(it) }
            val special = spec.specials.firstOrNull { it.name == attack.special }
            for (effect in special?.effects.orEmpty()) {
                when {
                    effect.effect != HOOK_EFFECT -> events.publish(BossMoveEvent(npc, target, effect))
                    effect.params["name"] == ORB_HOOK -> orb(npc, target)
                }
            }
        }
        stepped(npc, target)
    }

    /** Her phase is spent and her last attack done: she sinks. */
    private fun dive(fight: Fight, now: Int) {
        val npc = fight.npc
        fight.diving = true
        fight.surfaceAt = now + DIVE_TICKS
        // Nobody targets her under water: a player mid-attack stops, as at a burrow.
        npc.untargetableUntil = fight.surfaceAt
        npc.anim(ZulrahSeqs.sink)
        npc.hideAllOps()
        BossAttackLimits.limit(npc, emptySet())
        // Her attack on the player ends as she sinks: with nothing named her chooser has no attack, and the combat
        // script would make a plain one in its place (two a dive). Up again, she targets the player herself (surface).
        npc.resetMode()
        npc.clearQueue(queues.com_retaliate_player)
        // "If struck with a hit just as it dives, the hit will register on Zulrah shortly after it resurfaces".
        val queued = npc.queueList.iterator() ?: return
        while (queued.hasNext()) {
            val entry = queued.next()
            if (entry.id != ZulrahQueues.hit.id) continue
            fight.held += entry.args
            queued.remove()
        }
        queued.cleanUp()
    }

    /** Up as the next phase; the hits she took under are dealt now, then the snakelings of orbs that landed. */
    private fun surface(fight: Fight, now: Int) {
        val npc = fight.npc
        fight.diving = false
        npc.untargetableUntil = -1
        fight.phaseIndex++
        val phases = ROTATIONS[fight.rotation]
        val phase =
            if (fight.phaseIndex < phases.size) {
                phases[fight.phaseIndex]
            } else {
                // The rotation is done: green in the middle, the first phase of the next one.
                fight.rotation = forceRotation ?: random.of(ROTATIONS.size)
                fight.phaseIndex = -1
                CLOSING
            }
        show(fight, phase)
        // Her first attack waits as long as one of her attacks would: a player sees her new form before it comes.
        npc.actionDelay = now + SURFACE_TICKS
        npc.anim(ZulrahSeqs.emerge)
        npc.showAllOps()
        for (args in fight.held) npc.queue(ZulrahQueues.hit, 1, args)
        fight.held.clear()
        val hits = fight.deferred.toList()
        fight.deferred.clear()
        for (hit in hits) if (hit.player.isSlotAssigned) npc.queueHit(hit.player, 1, hit.type, hit.damage, NO_MODIFIER)
        landOrbs(fight, now)
        val target = fight.target
        if (target != null && target.isSlotAssigned && spec.contains(target.coords) && npc.hitpoints > 0) {
            npc.opPlayer2(target, aiInteractions)
        }
    }

    private fun tick(npc: Npc) {
        val fight = fights[npc] ?: return
        if (fight.over || !npc.isSlotAssigned || npc.hitpoints <= 0) return
        val now = clock.cycle
        when {
            fight.diving -> if (now >= fight.surfaceAt) surface(fight, now)
            fight.spent -> if (now >= npc.actionDelay) dive(fight, now)
            now >= npc.actionDelay -> unseen(fight, now)
        }
        // The spawn and a reset clear a limit (BossAttackLimits): named again each tick.
        BossAttackLimits.limit(npc, next(fight))
        if (!fight.diving) landOrbs(fight, now)
        fight.snakelings.removeAll { !it.isSlotAssigned || it.hitpoints <= 0 }
    }

    /* Her hits taken */

    private fun hitOnHer(event: BossHitOnHimEvent) {
        event.answer()
        val fight = fights[event.npc] ?: return
        val capped = if (event.damage > DAMAGE_CAP) random.of(CAP_MIN, DAMAGE_CAP) else event.damage
        if (fight.diving) {
            // Re-queued unmodified as she surfaces, so capped here.
            event.player?.let { fight.deferred += Deferred(it, event.type, capped) }
            event.damage = 0
            return
        }
        event.damage = capped
    }

    /* Snakelings */

    private fun orb(npc: Npc, target: Player) {
        val fight = fights[npc] ?: return
        fight.orbs += Orb(clock.cycle + ORB_LAND_TICKS, target)
    }

    private fun landOrbs(fight: Fight, now: Int) {
        if (fight.orbs.isEmpty()) return
        val due = fight.orbs.filter { it.at <= now }
        fight.orbs.removeAll(due)
        for (orb in due) snakeling(fight, orb.target)
    }

    private fun snakeling(fight: Fight, target: Player) {
        val tile = islandTiles().filter { t -> fight.snakelings.none { it.coords == t } && players.none { it.coords == t } }
            .let { if (it.isEmpty()) null else it[random.of(it.size)] } ?: return
        val type = if (random.of(2) == 0) ZulrahNpcs.snakeling_melee else ZulrahNpcs.snakeling_magic
        val snakeling = Npc(npcTypes[type], tile)
        // "die off if they have been lingering around for more than 40 seconds".
        npcRepo.add(snakeling, SNAKELING_TICKS)
        fight.snakelings += snakeling
        if (target.isSlotAssigned && spec.contains(target.coords)) snakeling.opPlayer2(target, aiInteractions)
    }

    /** The island's walkable tiles. */
    public fun islandTiles(): List<CoordGrid> {
        val out = ArrayList<CoordGrid>()
        for (x in ISLAND_SW.x..ISLAND_NE.x) for (z in ISLAND_SW.z..ISLAND_NE.z) {
            val tile = CoordGrid(x, z, ISLAND_SW.level)
            if (!collision.isWalkBlocked(tile)) out += tile
        }
        return out
    }

    /* Her kill */

    private fun killed(npc: Npc, hero: Player) {
        fights[npc]?.let { end(it) }
        locRepo.add(hero.coords, locTypes[ZulrahLocs.exit], EXIT_TICKS, LocAngle.West, LocShape.GroundDecor)
    }

    /* Rotation data (Wiki "Zulrah/Strategies", "Rotations") */

    public enum class Form(internal val npc: NpcType) {
        Green(ZulrahNpcs.ranged),
        Red(ZulrahNpcs.melee),
        Blue(ZulrahNpcs.magic),
    }

    /** Where she surfaces: her 5x5's south-west tile. Authored, placed on the shrine's map. */
    public enum class Spot(public val grid: CoordGrid) {
        Middle(CoordGrid(2266, 3072, 0)),
        South(CoordGrid(2266, 3061, 0)),
        West(CoordGrid(2256, 3070, 0)),
        East(CoordGrid(2276, 3070, 0)),
    }

    /** A phase: [form] at [spot], and its attacks in order, each the attack names she may use for it. */
    public class Phase(public val form: Form, public val spot: Spot, public val steps: List<Set<String>>)

    public companion object {
        public const val KEY: String = "zulrah"
        public const val MAIN: String = "snakeboss_boss_ranged"
        public const val STEP_HOOK: String = "zulrah_step"
        public const val ORB_HOOK: String = "zulrah_orb"
        public const val VENOM_HOOK: String = "zulrah_venom"
        public const val HIT_HOOK: String = "zulrah_hits"
        public const val DAMAGE_CAP: Int = 50
        public const val CAP_MIN: Int = 45
        /** Estimate: the Wiki gives no dive length. */
        public const val DIVE_TICKS: Int = 4
        /** Estimate: from her surfacing to her first attack; the Wiki gives none, so her attack speed (specs' 3). */
        public const val SURFACE_TICKS: Int = 3
        /** Estimate: a white orb's flight. */
        public const val ORB_LAND_TICKS: Int = 2
        /** Wiki: 40 seconds. */
        public const val SNAKELING_TICKS: Int = 67
        /** Estimate: how long the Zul-andra teleport scroll stays after a kill. */
        public const val EXIT_TICKS: Int = 500
        /** Her reach (specs' `range`): the island from each of her spots. Held per npc ([NpcApRanges]) through her fight. */
        public const val REACH: Int = 20
        /**
         * Her types' own attack range: npc_attacks.tsv's ranged row gives her serpentine form 7 (NpcRangedMagicEditor,
         * api/combat), which a second editor may not change; her other forms get the same, so none fights as a melee
         * npc. Her fight's reach is [REACH], held per npc.
         */
        public const val TYPE_REACH: Int = 7
        public val SNAKELINGS: Set<String> = setOf("snakeboss_minion_melee", "snakeboss_minion_magic")
        private val NO_MODIFIER: NpcHitModifier = NpcHitModifier {}

        /** The shrine's island (the U round her middle spot). */
        public val ISLAND_SW: CoordGrid = CoordGrid(2262, 3068, 0)
        public val ISLAND_NE: CoordGrid = CoordGrid(2274, 3078, 0)

        /** Tests: the rotation every fight takes (null: at random). */
        @Volatile public var forceRotation: Int? = null

        /** The script running (tests). */
        @Volatile public var live: ZulrahScript? = null

        /* Her attacks, by her spec's names */

        private val RANGED = setOf("ranged")
        private val MAGIC = setOf("magic")
        private val TANZANITE = setOf("tanzanite_magic", "tanzanite_ranged")
        private val TAIL = setOf("tail")
        private val ORB = setOf("orb")
        /** Her attacks aimed at the player (not at the island): spent with no hit on one she can't see. */
        private val AIMED: Set<String> = RANGED + MAGIC + TANZANITE + TAIL
        private const val HOOK_EFFECT = "hook"
        /** Her barrages in turn: the clouds nearest the player first, so four fill the shrine. */
        private val CLOUDS = listOf(setOf("clouds_near"), setOf("clouds_mid"), setOf("clouds_far"))

        /** A phase's parts, built in order: [attacks] her form's attack, [clouds] barrages, [orbs] snakeling orbs. */
        private class Builder(val form: Form) {
            val steps = ArrayList<Set<String>>()
            private var barrages = 0

            fun attacks(n: Int) = repeat(n) {
                steps +=
                    when (form) {
                        Form.Green -> RANGED
                        Form.Blue -> TANZANITE
                        Form.Red -> TAIL
                    }
            }

            fun melee(n: Int) = repeat(n) { steps += TAIL }

            fun clouds(n: Int) = repeat(n) { steps += CLOUDS[barrages++ % CLOUDS.size] }

            fun orbs(n: Int) = repeat(n) { steps += ORB }

            /** "an alternating series of N snakeling orbs and venom cloud barrages". */
            fun alternate(n: Int, orbFirst: Boolean) =
                repeat(n) { i -> if ((i % 2 == 0) == orbFirst) orbs(1) else clouds(1) }

            /** The "Jad" phase: N attacks alternating Ranged and Magic. */
            fun jad(n: Int, magicFirst: Boolean) = repeat(n) { i -> steps += if ((i % 2 == 0) == magicFirst) MAGIC else RANGED }
        }

        private fun phase(form: Form, spot: Spot, parts: Builder.() -> Unit): Phase =
            Phase(form, spot, Builder(form).apply(parts).steps.toList())

        /** Phase 1 of the fight: green in the middle, "spewing out 4 venom cloud barrages". */
        public val OPENING: Phase = phase(Form.Green, Spot.Middle) { clouds(4) }

        /** The last phase of every rotation (and the first of the next): "attacking with Ranged 5 times, followed by 4
         * venom cloud barrages". */
        public val CLOSING: Phase = phase(Form.Green, Spot.Middle) { attacks(5); clouds(4) }

        /** Phases 2 on of each rotation (Wiki), up to the closing green middle phase. */
        public val ROTATIONS: List<List<Phase>> =
            listOf(
                // Rotation 1
                listOf(
                    phase(Form.Red, Spot.Middle) { melee(2) },
                    phase(Form.Blue, Spot.Middle) { attacks(4) },
                    phase(Form.Green, Spot.South) { attacks(5); orbs(2); clouds(2); orbs(2) },
                    phase(Form.Red, Spot.Middle) { melee(2) },
                    phase(Form.Blue, Spot.West) { attacks(5) },
                    phase(Form.Green, Spot.South) { clouds(3); orbs(4) },
                    phase(Form.Blue, Spot.South) { attacks(5); alternate(5, orbFirst = true) },
                    phase(Form.Green, Spot.West) { jad(10, magicFirst = false); clouds(4) },
                    phase(Form.Red, Spot.Middle) { melee(2) },
                ),
                // Rotation 2
                listOf(
                    phase(Form.Red, Spot.Middle) { melee(2) },
                    phase(Form.Blue, Spot.Middle) { attacks(4) },
                    phase(Form.Green, Spot.West) { clouds(3); orbs(4) },
                    phase(Form.Blue, Spot.South) { attacks(5); orbs(2); clouds(2); orbs(2) },
                    phase(Form.Red, Spot.Middle) { melee(2) },
                    phase(Form.Green, Spot.East) { attacks(5) },
                    phase(Form.Blue, Spot.South) { attacks(5); alternate(5, orbFirst = true) },
                    phase(Form.Green, Spot.West) { jad(10, magicFirst = false); clouds(4) },
                    phase(Form.Red, Spot.Middle) { melee(2) },
                ),
                // Rotation 3
                listOf(
                    phase(Form.Green, Spot.East) { attacks(5); orbs(3) },
                    phase(Form.Red, Spot.Middle) { alternate(6, orbFirst = false); melee(2) },
                    phase(Form.Blue, Spot.West) { attacks(5) },
                    phase(Form.Green, Spot.South) { attacks(5) },
                    phase(Form.Blue, Spot.East) { attacks(5) },
                    phase(Form.Green, Spot.Middle) { clouds(3); orbs(3) },
                    phase(Form.Green, Spot.West) { attacks(5) },
                    phase(Form.Blue, Spot.Middle) { attacks(5); clouds(2); orbs(3) },
                    phase(Form.Green, Spot.East) { jad(10, magicFirst = true) },
                    phase(Form.Blue, Spot.Middle) { orbs(4) },
                ),
                // Rotation 4
                listOf(
                    phase(Form.Blue, Spot.East) { orbs(4); attacks(6) },
                    phase(Form.Green, Spot.South) { attacks(4); clouds(2) },
                    phase(Form.Blue, Spot.West) { orbs(4); attacks(4) },
                    phase(Form.Red, Spot.Middle) { melee(2); clouds(2) },
                    phase(Form.Green, Spot.East) { attacks(4) },
                    phase(Form.Green, Spot.South) { orbs(6); clouds(3) },
                    phase(Form.Blue, Spot.West) { attacks(5); orbs(4) },
                    phase(Form.Green, Spot.Middle) { attacks(4) },
                    phase(Form.Blue, Spot.Middle) { attacks(4); clouds(3) },
                    phase(Form.Green, Spot.East) { jad(8, magicFirst = true) },
                    phase(Form.Blue, Spot.Middle) { orbs(4) },
                ),
            )
    }
}

/**
 * Her forms: one type reach ([ZulrahScript.TYPE_REACH]) on every one, so none fights as a melee npc; none walks (she moves only
 * by her dives); each its own Wiki defences, which accuracy reads from the form she shows (infobox: serpentine magic
 * -45, ranged 50; magma magic 0, ranged 300; tanzanite magic 300, ranged 0; no melee defence on any).
 */
internal object ZulrahFormsEditor : NpcEditor() {
    init {
        val defences = mapOf(ZulrahNpcs.ranged to (-45 to 50), ZulrahNpcs.melee to (0 to 300), ZulrahNpcs.magic to (300 to 0))
        for ((form, defence) in defences) {
            val (magic, ranged) = defence
            edit(form) {
                // The serpentine form's is npc_attacks.tsv's (one editor per field): the same value on the others.
                if (form != ZulrahNpcs.ranged) attackRange = ZulrahScript.TYPE_REACH
                wanderRange = 0
                moveRestrict = nomove
                param[params.defence_stab] = 0
                param[params.defence_slash] = 0
                param[params.defence_crush] = 0
                param[params.defence_magic] = magic
                param[params.defence_light] = ranged
                param[params.defence_standard] = ranged
                param[params.defence_heavy] = ranged
            }
        }
    }
}

/**
 * Her snakelings' Wiki stats ("Snakeling" infobox) that the cache leaves out: the melee one's +120 stab bonus and both
 * kinds' -40 ranged defences. Their levels, magic bonuses and other defences are the cache's, as the Wiki gives them.
 */
internal object ZulrahSnakelingsEditor : NpcEditor() {
    init {
        for (snakeling in listOf(ZulrahNpcs.snakeling_melee, ZulrahNpcs.snakeling_magic)) {
            edit(snakeling) {
                if (snakeling == ZulrahNpcs.snakeling_melee) param[params.attack_stab] = 120
                param[params.defence_light] = -40
                param[params.defence_standard] = -40
                param[params.defence_heavy] = -40
            }
        }
    }
}

internal object ZulrahNpcs : NpcReferences() {
    val ranged = find("snakeboss_boss_ranged")
    val melee = find("snakeboss_boss_melee")
    val magic = find("snakeboss_boss_magic")
    val snakeling_melee = find("snakeboss_minion_melee")
    val snakeling_magic = find("snakeboss_minion_magic")
}

internal object ZulrahSeqs : SeqReferences() {
    val sink = find("snakeboss_sinkfast")
    val emerge = find("snakeboss_emergefast")
    private val acidx1 = find("snakeboss_attack_acidx1")
    private val acidx3 = find("snakeboss_attack_acidx3")

    /** Her spec's attack animations (specs/zulrah.toml `anim`), by name. */
    val byName by lazy { mapOf("snakeboss_attack_acidx1" to acidx1, "snakeboss_attack_acidx3" to acidx3) }
}

/** Every npc's queued hits (the game's own `hit` queue): hers are held while she is under. */
internal object ZulrahQueues : QueueReferences() {
    val hit = find("hit")
}

internal object ZulrahLocs : LocReferences() {
    val exit = find("snakeboss_exit")
}
