package org.rsmod.content.bosses.whisperer

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.registry.player.PlayerRegistry
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHitHooks
import org.rsmod.content.bosses.toolkit.BossHitOnHimEvent
import org.rsmod.content.bosses.toolkit.BossRealm
import org.rsmod.content.bosses.toolkit.BossSanity
import org.rsmod.content.bosses.toolkit.SpecialStandardHitModifier
import org.rsmod.content.bosses.toolkit.SpecialThroughPrayerHitModifier
import org.rsmod.content.bosses.toolkit.contains
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.proj.ProjAnim
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.proj.ProjAnimTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Whisperer's fight, its base (specs/whisperer.toml runs her stats, arena, realm, sanity and drops; rsmod-backlog
 * #402 step b). Wiki "The Whisperer" and its Strategies page:
 * - She waits as the Odd Figure. "The player must bring the blackstone fragment to initiate the fight ... without it,
 *   the player will refuse to fight her." Disturbing her "will cause her to fully emerge and attack", the player
 *   knocked back ([KNOCKBACK_TILES], [EMERGE_TICKS] and [FIRST_VOLLEY_TICKS]: Estimate, the Wiki gives no number).
 * - Every 10 ticks (infobox) a volley of three projectiles, ranged (up to 40) or magic (up to 36); "Protection prayers
 *   fully block the projectiles' damage if activated before the projectile hits the player". Its pattern by the
 *   specials used so far ([pattern]): all M or all R; after one or two, M-M-R or R-R-M; after three, M-R-M or R-M-R.
 * - "After each regular attack, four shadow tentacles will surface four tiles from the player, converging on the tile
 *   they were on when they first appeared": 20 damage and 20% sanity, "only one tentacle can hit the player at a time";
 *   an "X" at first, a "+" too after two specials; "only on a valid empty tile", not "on the arena edge" nor under her.
 * - Beside her: "two heavy hits in two ticks", "through prayer, always hits", "the second hit mirror[s] the first"; "if
 *   the player runs into melee distance in the middle of a volley, she will immediately cancel it for a melee attack".
 * - "Upon reaching 0 health, the Whisperer will heal 140 hitpoints, restore any drained stats, and pull the player into
 *   the Shadow Realm. She will alternate between ranged and magic every two attacks", starting with ranged, every 2
 *   ticks; "a single tentacle is launched alongside every attack".
 * Ours (no instances, one Whisperer on the static map): she fights one target, the player who disturbed her (then the
 * nearest inside); when they cross realms she crosses with them. Her target gone (dead, logged out, out of her arena by
 * any means): the next one inside, else she goes back to her own tile in the real realm as the Odd Figure, healed, and
 * every player still in the Shadow Realm comes back to the real one. The same at her death, and sanity is 100 again.
 * Her three specials and the bind after each: [WhispererSpecials] (step c).
 */
public class WhispererScript
@Inject
constructor(
    private val random: GameRandom,
    private val players: PlayerList,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val world: WorldRepository,
    private val collision: CollisionFlagMap,
    private val mapClock: MapClock,
    private val worldQueues: WorldQueueList,
    private val accuracy: AccuracyFormulae,
    private val projAnimTypes: ProjAnimTypeList,
    private val registry: PlayerRegistry,
    private val locRepo: LocRepository,
    private val death: NpcDeath,
) : PluginScript() {
    /** One fight, from her emerging to her death or reset. */
    public class Fight(public val npc: Npc) {
        public var target: Player? = null
        public var nextAttackAt: Int = 0
        /** The volley's shots still to come, one a tick ([VOLLEY_SHOT_TICKS]). */
        public val volley: ArrayDeque<HitType> = ArrayDeque()
        public var nextShotAt: Int = 0
        /** Specials finished (her volley pattern and the "+" go by it); [specialsStarted] counts the thresholds met. */
        public var specialsUsed: Int = 0
        public var specialsStarted: Int = 0
        /** Her specials' order (public for tests, which set it). */
        public var rotation: List<WhispererSpecials.Kind> = emptyList()
        /** The special running, if any (read by tests). */
        public var special: WhispererSpecials.Run? = null
            internal set
        internal var bind: WhispererSpecials.Bind? = null
        /** A threshold was met by a blow: the special starts on her next turn. */
        public var specialDue: Boolean = false
        public var enraged: Boolean = false
        public var enragedAttacks: Int = 0
        /** She stands in the Shadow Realm (moved with her target). */
        public var inTwin: Boolean = false
        public val tentacles: MutableList<Tentacle> = ArrayList()
        public var over: Boolean = false
    }

    /** One tentacle, [step] tiles along from [from] towards [aim] (it hits at most once, with its set's [hit]). */
    public class Tentacle(public val npc: Npc, public val from: CoordGrid, public val aim: CoordGrid, public val set: TentacleSet) {
        public var step: Int = 0

        public val at: CoordGrid
            get() = CoordGrid(from.x + Integer.signum(aim.x - from.x) * step, from.z + Integer.signum(aim.z - from.z) * step, from.level)
    }

    /** The tentacles of one attack: one hit between them. */
    public class TentacleSet(public val target: Player) {
        public var hit: Boolean = false
    }

    private val fights = IdentityHashMap<Npc, Fight>()
    private val emerging = HashSet<Npc>()
    /** Her npc -> the Odd Figure it stands in for (hidden while she is out). */
    private val figures = IdentityHashMap<Npc, Npc>()
    /** Players told, this wait, that they stand where the figure comes back. */
    private val toldWaiting: MutableSet<Player> = java.util.Collections.newSetFromMap(IdentityHashMap())
    /** Players whose fragment [charge] made active (her targets): un-charged when they leave. */
    private val charged: MutableSet<Player> = java.util.Collections.newSetFromMap(IdentityHashMap())
    private lateinit var spec: BossSpec
    private lateinit var specials: WhispererSpecials

    override fun ScriptContext.startup() {
        spec = BossSpecLoader.load(KEY)
        NpcWanderRules.holdInPlace(WhispererNpcs.boss.id)
        // Her attacks are her script's turns ([step]): a hit on her starts nothing of the engine's own.
        onNpcQueue(WhispererNpcs.boss, queues.com_retaliate_player) {}
        // A lost soul has no drop table, and an npc without one drops bones (review 14260d13b, 8; Vorkath's spawn the same):
        // its death still credits the kill (NpcKilledEvent, which soulKilled counts).
        onNpcQueue(WhispererSpecialNpcs.soul_vulnerable, queues.death) { death.deathNoDrops(this) }
        // A reset while she is dying (her last player left, logged out or died as the blow landed) waits for her death:
        // NpcDeath drops and counts only after its sequence, and a reset's sleep removed her in it (review 14260d13b, 3;
        // BossArena.reset's own isDying guard covers only on-entry bosses). Her death then ends the fight.
        BossArenas.onReset(KEY) { for (fight in fights.values.toList()) if (!dying(fight)) end(fight, died = false) }
        // The fragment works only in her fight: one taken out of the arena (teleport, death elsewhere, logout) goes back
        // to its plain form (review 14260d13b, 4); a login with one still charged (a crash) the same.
        onPlayerLogout { if (player in charged) charge(player, false) }
        onPlayerLogin { if (player.vars[WhispererVarbits.allowed] != 0 || holdsActive(player)) charge(player, false) }
        onOpNpc1(WhispererNpcs.figure) { disturb(it.npc) }
        specials = WhispererSpecials(random, npcRepo, npcTypes, locRepo, collision, ::offset, ::inside)
        // As a blow lands: at 0, once, her enrage instead of her death; past a threshold, her next special.
        BossHitHooks.register(MAIN, KEY) { landed(npc) }
        onEvent<BossHitOnHimEvent> { if (name == HIT_HOOK) hitOnHer(this) }
        onEvent<NpcKilledEvent> {
            fights[npc]?.let { end(it, died = true) }
            for (fight in fights.values) if (specials.soulKilled(fight.special, npc)) break
        }
        onEvent<GameLifecycle.StartCycle> { if (fights.isNotEmpty()) tick() }
        live = this@WhispererScript
    }

    private fun clock(): Int = mapClock.cycle

    /* Her specials and the bind (WhispererSpecials) */

    /** A blow landed on her: at 0 her enrage, once all three specials have begun; past a threshold, her next one. */
    private fun landed(npc: Npc) {
        val fight = fights[npc] ?: return
        if (fight.enraged) {
            // Her death blow: in the Shadow Realm she and everyone there come back to the real map now, before her death
            // drops her loot (at her tile, where they can reach it).
            if (npc.hitpoints <= 0) backToReal(fight)
            return
        }
        if (npc.hitpoints <= 0 && fight.specialsStarted < WhispererSpecials.THRESHOLDS.size) {
            // Ours: a blow past her last thresholds to 0 leaves her at 1 for the specials still to come.
            npc.clearQueue(queues.death)
            npc.hitpoints = 1
        }
        if (npc.hitpoints <= 0) {
            enrage(npc)
            return
        }
        if (fight.special == null && specials.due(fight.specialsStarted, npc.hitpoints)) fight.specialDue = true
    }

    /**
     * During a special she takes less; "Thralls are unaffected" (Wiki): a thrall's hit is left whole. ThrallScript queues it
     * from its owner, so it is told by its Resurrect spell (the hit's secondary obj, as PhantomMuspah's isThrall).
     */
    private fun hitOnHer(hit: BossHitOnHimEvent) {
        hit.answer()
        val fight = fights[hit.npc] ?: return
        if (fight.special == null) return
        if (THRALL_SPELLS.any { hit.isSecondaryObj(it) }) return
        val attacker = hit.player ?: return
        hit.damage = specials.reduce(hit.damage, BossRealm.inTwinOfSpec(spec, attacker.coords))
    }

    /** Her special or bind takes this turn: true when it did (no volley, no melee of her own besides the bind's). */
    private fun specialTurn(fight: Fight, target: Player, now: Int): Boolean {
        val npc = fight.npc
        val run = fight.special
        if (run != null) {
            if (!specials.step(npc, run, now)) return true
            fight.special = null
            fight.specialsUsed++
            fight.nextAttackAt = now + speed(fight)
            // "If the Whisperer is damaged below the next special attack health threshold, she will begin that special
            // rather than launch the bind."
            if (specials.due(fight.specialsStarted, npc.hitpoints)) fight.specialDue = true
            else fight.bind = specials.bind(npc, target, fight.specialsUsed, now)
        }
        if (fight.specialDue && !fight.enraged) {
            startSpecial(fight, target, now)
            return true
        }
        val bind = fight.bind ?: return run != null
        if (bind.landed && beside(npc, bind.target)) {
            melee(fight, bind.target, now)
            specials.release(bind)
            fight.bind = null
            return true
        }
        if (specials.bindStep(npc, bind, fight.specialsUsed, now)) {
            fight.bind = null
            fight.nextAttackAt = maxOf(fight.nextAttackAt, now + 1)
            return false
        }
        return true
    }

    private fun startSpecial(fight: Fight, target: Player, now: Int) {
        fight.specialDue = false
        fight.bind?.let { specials.release(it) }
        fight.bind = null
        fight.volley.clear()
        clearTentacles(fight)
        val kind = fight.rotation[fight.specialsStarted]
        fight.specialsStarted++
        fight.special = specials.start(fight.npc, kind, target, now)
    }

    private fun clearSpecial(fight: Fight) {
        specials.clear(fight.special)
        fight.special = null
        fight.bind?.let { specials.release(it) }
        fight.bind = null
        fight.specialDue = false
    }

    /* The Odd Figure */

    /**
     * Her npc goes and the Odd Figure comes back: at once after a reset, [delay] ticks after her death (the infobox's
     * respawn, 30). The figure is the map's own world spawn, hidden while she is out.
     */
    private fun sleep(npc: Npc, delay: Int) {
        emerging.remove(npc)
        val figure = figures.remove(npc)
        // After a reset she goes now; after her death the death itself removes her (no permanent spawn).
        if (delay <= 0 && npc.isSlotAssigned) runCatching { npcRepo.del(npc, Int.MAX_VALUE) }
        if (figure == null) return
        if (delay <= 0) wake(figure) else worldQueues.add(delay) { wake(figure) }
    }

    /** The figure comes back on its tile; while a player stands on its 3x3 it waits a tick at a time (nobody inside it). */
    private fun wake(figure: Npc) {
        if (figure.isSlotAssigned) return
        val sw = figure.spawnCoords
        val size = figure.type.size
        val blocking = players.filter { p ->
            p.isSlotAssigned && p.coords.level == sw.level && p.coords.x - sw.x in 0 until size && p.coords.z - sw.z in 0 until size
        }
        if (blocking.isNotEmpty()) {
            // Ours: one line, once a wait, so an empty floor doesn't look broken.
            for (p in blocking) if (toldWaiting.add(p)) p.mes(WAIT_LINE)
            worldQueues.add(1) { wake(figure) }
            return
        }
        toldWaiting.clear()
        npcRepo.add(figure, Int.MAX_VALUE)
    }

    /** Everyone in the Shadow Realm to the same tile of the real one, and her with them. */
    private fun backToReal(fight: Fight) {
        val (dx, dz) = offset()
        for (p in players.filter { it.isSlotAssigned && BossRealm.inTwinOfSpec(spec, it.coords) }) {
            BossRealm.move(registry, p, p.coords.translate(-dx, -dz))
        }
        if (fight.inTwin && fight.npc.isSlotAssigned) moveHer(fight, -dx, -dz)
        fight.inTwin = false
    }

    private fun ProtectedAccess.disturb(figure: Npc) {
        if (!spec.contains(figure.coords) || figure in emerging) return
        if (!fragmentReady(this)) return
        emerging += figure
        knockBack(figure)
        val target = player
        worldQueues.add(EMERGE_TICKS) { emerge(figure, target) }
    }

    /**
     * The Wiki's refusal without the fragment. Ours, until Desert Treasure II gives it (Ketla, rsmod-backlog#1466): a
     * player with no fragment anywhere (inventory, bank) gets one here; one in the bank only has to be brought.
     * DT2 removes this function's first branch.
     */
    private fun fragmentReady(access: ProtectedAccess): Boolean {
        with(access) {
            if (FRAGMENTS.any { it in inv }) return true
            if (FRAGMENTS.any { it in bank }) {
                mes(REFUSE_LINE)
                return false
            }
            if (inv.freeSpace() < 1) {
                mes(NO_SPACE_LINE)
                return false
            }
            invAdd(inv, WhispererObjs.fragment, 1)
            mes(GIVEN_LINE)
            return true
        }
    }

    /** Back along the line from her middle tile, up to [KNOCKBACK_TILES], never onto or past a blocked tile. */
    private fun ProtectedAccess.knockBack(npc: Npc) {
        val centre = npc.coords.translate(1, 1)
        val dx = Integer.signum(player.coords.x - centre.x)
        val dz = Integer.signum(player.coords.z - centre.z)
        if (dx == 0 && dz == 0) return
        var land = player.coords
        for (i in 1..KNOCKBACK_TILES) {
            val next = land.translate(dx, dz)
            if (!open(next) || !spec.contains(next)) break
            land = next
        }
        if (land != player.coords) telejump(land)
    }

    private fun emerge(figure: Npc, target: Player) {
        emerging.remove(figure)
        if (!figure.isSlotAssigned) return
        val at = figure.coords
        npcRepo.del(figure, Int.MAX_VALUE)
        // Not a permanent spawn: her death removes her, and the figure comes back (sleep).
        val npc = Npc(npcTypes[WhispererNpcs.boss], at)
        npcRepo.add(npc, HER_LIFETIME)
        // Her target is her script's ([target]): no hunt of the engine's, which would give her a mode and a walk.
        npc.setHunt(0)
        hold(npc)
        figures[npc] = figure
        npc.anim(WhispererSeqs.spawn)
        val fight = Fight(npc)
        fight.target = target.takeIf { inside(it) }
        fight.nextAttackAt = clock() + FIRST_VOLLEY_TICKS
        fight.rotation = specials.rotation()
        fights[npc] = fight
        fight.target?.let { charge(it, true) }
    }

    /**
     * The fragment works only in her fight: as it starts for [p] (her target) it becomes the active form and
     * whisperer_allowed_to_switch_realms is set, the fork's way ("Your blackstone fragment pulses with dark energy...");
     * at its end both go back. A no-op when already so.
     */
    private fun charge(p: Player, on: Boolean) {
        if (on) charged += p else charged -= p
        val want = if (on) 1 else 0
        if (p.vars[WhispererVarbits.allowed] != want) VarPlayerIntMapSetter.set(p, WhispererVarbits.allowed, want)
        val from = if (on) WhispererObjs.fragment else WhispererObjs.fragment_active
        val to = if (on) WhispererObjs.fragment_active else WhispererObjs.fragment
        val slot = p.inv.indices.firstOrNull { p.inv[it]?.id == from.id } ?: return
        p.inv[slot] = InvObj(to)
        if (on) p.mes(PULSE_LINE)
    }

    private fun holdsActive(p: Player): Boolean = p.inv.indices.any { p.inv[it]?.id == WhispererObjs.fragment_active.id }

    /** Charged players who are no longer in her arena (either realm): theirs goes back. */
    private fun unchargeLeavers() {
        for (p in charged.toList()) if (!p.isSlotAssigned || !spec.contains(p.coords)) charge(p, false)
    }

    /* The fight */

    private fun tick() {
        val now = clock()
        for (fight in fights.values.toList()) {
            if (fight.over) continue
            step(fight, now)
            hold(fight.npc)
        }
        if (charged.isNotEmpty()) unchargeLeavers()
    }

    /**
     * Her turns are this script's: no engine mode. She is a held type (holdInPlace) and each telejump of hers (a special's
     * place, her realm) clears her mode, so a tick in the wander mode would put her back on her spawn tile (Phantom
     * Muspah's hops, trace 52461707154): her mode is None after every turn.
     */
    private fun hold(npc: Npc) {
        if (npc.isSlotAssigned && npc.mode != NpcMode.None) npc.mode = NpcMode.None
    }

    /** Her death has begun: at 0 after her enrage (the first 0 is her enrage, never a death). */
    private fun dying(fight: Fight): Boolean = fight.npc.isSlotAssigned && fight.enraged && fight.npc.hitpoints <= 0

    private fun step(fight: Fight, now: Int) {
        val npc = fight.npc
        if (!npc.isSlotAssigned) {
            // Gone with no NpcKilledEvent (her killer logged out: no hero, so no event) or by any other way: the fight
            // ends here, else it would wait for ever and the figure stay away (review 14260d13b, 3).
            end(fight, died = true)
            return
        }
        if (npc.hitpoints <= 0) return
        npc.actionDelay = maxOf(npc.actionDelay, now + HOLD_TICKS)
        moveTentacles(fight)
        val target = target(fight)
        if (target == null) {
            end(fight, died = false)
            return
        }
        charge(target, true)
        follow(fight, target)
        npc.facePlayer(target)
        if (specialTurn(fight, target, now)) return
        if (beside(npc, target)) {
            if (fight.volley.isNotEmpty()) {
                // "She will immediately cancel it for a melee attack."
                fight.volley.clear()
                fight.nextAttackAt = now
            }
            if (now >= fight.nextAttackAt) melee(fight, target, now)
            return
        }
        if (fight.volley.isNotEmpty()) {
            if (now >= fight.nextShotAt) shot(fight, target, fight.volley.removeFirst(), now)
            if (fight.volley.isEmpty() && !fight.enraged) tentacles(fight, target, if (plusAllowed(fight) && random.of(2) == 0) PLUS else X)
            return
        }
        if (now < fight.nextAttackAt) return
        fight.nextAttackAt = now + speed(fight)
        if (fight.enraged) {
            val style = if ((fight.enragedAttacks / 2) % 2 == 0) HitType.Ranged else HitType.Magic
            fight.enragedAttacks++
            shot(fight, target, style, now)
            val dir = (if (random.of(2) == 0) X else PLUS)[random.of(4)]
            tentacles(fight, target, listOf(dir))
            return
        }
        fight.volley.addAll(pattern(fight))
        fight.nextShotAt = now
        shot(fight, target, fight.volley.removeFirst(), now)
    }

    /** Her target: the one she has while they stay in her arena (either realm), else the nearest living player in it. */
    private fun target(fight: Fight): Player? {
        fight.target?.let { if (inside(it)) return it }
        val npc = fight.npc
        val next = players.filter { inside(it) }.minByOrNull { npc.coords.chebyshevDistance(it.coords) }
        fight.target = next
        return next
    }

    private fun inside(p: Player): Boolean = p.isSlotAssigned && p.hitpoints > 0 && spec.contains(p.coords)

    /** Ours: one Whisperer, in her target's realm. Her spawn tile goes with her (her leash is measured from it). */
    private fun follow(fight: Fight, target: Player) {
        val theirs = BossRealm.inTwinOfSpec(spec, target.coords)
        if (theirs == fight.inTwin) return
        val (dx, dz) = offset()
        val sign = if (theirs) 1 else -1
        moveHer(fight, dx * sign, dz * sign)
        fight.inTwin = theirs
    }

    private fun moveHer(fight: Fight, dx: Int, dz: Int) {
        val npc = fight.npc
        npc.telejump(collision, npc.coords.translate(dx, dz))
        npc.spawnCoords = npc.spawnCoords.translate(dx, dz)
        clearTentacles(fight)
    }

    private fun offset(): Pair<Int, Int> {
        val realm = checkNotNull(BossRealm.of(KEY)) { "whisperer: no [arena] realm" }
        return realm.dx to realm.dz
    }

    public fun speed(fight: Fight): Int = if (fight.enraged) ENRAGED_SPEED else SPEED

    /** The three styles of her next volley, by the specials used so far (Strategies). */
    public fun pattern(fight: Fight): List<HitType> {
        val first = if (random.of(2) == 0) HitType.Magic else HitType.Ranged
        val other = if (first == HitType.Magic) HitType.Ranged else HitType.Magic
        return when {
            fight.specialsUsed >= 3 -> listOf(first, other, first)
            fight.specialsUsed >= 1 -> listOf(first, first, other)
            else -> listOf(first, first, first)
        }
    }

    private fun plusAllowed(fight: Fight): Boolean = fight.specialsUsed >= 2

    private fun shot(fight: Fight, target: Player, style: HitType, now: Int) {
        val npc = fight.npc
        fight.nextShotAt = now + VOLLEY_SHOT_TICKS
        npc.anim(if (style == HitType.Magic) WhispererSeqs.magic else WhispererSeqs.ranged)
        val spot = if (style == HitType.Magic) WhispererSpots.magic else WhispererSpots.ranged
        val proj = ProjAnim.fromCoordToCoord(npc.coords.translate(1, 1), target.coords, spot.id, projAnimTypes[projanims.magic_spell])
        world.projAnim(proj.copy(endTime = FLIGHT_TICKS * CYCLES_PER_TICK))
        val landed = if (style == HitType.Magic) accuracy.rollMagicAccuracy(npc, target, random) else accuracy.rollRangedAccuracy(npc, target, random)
        val damage = if (landed) random.of(0, if (style == HitType.Magic) MAGIC_MAX else RANGED_MAX) else 0
        // The prayer counts as it lands (the hit is queued the tick before it shows).
        worldQueues.add(FLIGHT_TICKS - 1) {
            if (!fight.over && inside(target)) target.queueHit(npc, 1, style, damage, modifier = SpecialStandardHitModifier)
        }
    }

    /** Two hits in two ticks, through prayer, no accuracy roll, the second as the first. */
    private fun melee(fight: Fight, target: Player, now: Int) {
        val npc = fight.npc
        fight.nextAttackAt = now + speed(fight)
        npc.anim(WhispererSeqs.melee)
        val damage = random.of(0, MELEE_MAX)
        target.queueHit(npc, 1, HitType.Melee, damage, modifier = SpecialThroughPrayerHitModifier)
        target.queueHit(npc, 2, HitType.Melee, damage, modifier = SpecialThroughPrayerHitModifier)
    }

    /* Tentacles */

    private fun tentacles(fight: Fight, target: Player, dirs: List<Pair<Int, Int>>) {
        val aim = target.coords
        val set = TentacleSet(target)
        for ((dx, dz) in dirs) {
            val from = aim.translate(dx * TENTACLE_DISTANCE, dz * TENTACLE_DISTANCE)
            if (!validTentacleTile(fight, from)) continue
            val npc = Npc(npcTypes[WhispererNpcs.tentacle], from)
            npcRepo.add(npc, TENTACLE_DISTANCE + TENTACLE_LINGER_TICKS)
            npc.anim(WhispererSeqs.tentacle_spawn)
            fight.tentacles += Tentacle(npc, from, aim, set)
        }
    }

    /** Open, in her arena's area (her realm's), not on its edge (a side of it blocked), not under her. */
    private fun validTentacleTile(fight: Fight, tile: CoordGrid): Boolean {
        if (!open(tile) || !spec.contains(tile)) return false
        if (CARDINALS.any { (dx, dz) -> !open(tile.translate(dx, dz)) }) return false
        val npc = fight.npc
        val under = tile.x - npc.coords.x in 0 until npc.size && tile.z - npc.coords.z in 0 until npc.size
        return !under
    }

    /** Each tick a tentacle takes a step towards its aim; one on its target's tile hits them (once a set). */
    private fun moveTentacles(fight: Fight) {
        val done = ArrayList<Tentacle>()
        for (t in fight.tentacles) {
            if (!t.npc.isSlotAssigned) {
                done += t
                continue
            }
            if (t.step < TENTACLE_DISTANCE) t.step++
            val at = t.at
            if (t.step == TENTACLE_DISTANCE) t.npc.anim(WhispererSeqs.tentacle_attack)
            val target = t.set.target
            if (!t.set.hit && inside(target) && target.coords == at) {
                t.set.hit = true
                target.queueHit(fight.npc, 0, HitType.Typeless, TENTACLE_DAMAGE)
                BossSanity.change(target, -TENTACLE_SANITY)
            }
            if (t.step >= TENTACLE_DISTANCE) done += t
        }
        fight.tentacles.removeAll(done.toSet())
    }

    private fun clearTentacles(fight: Fight) {
        for (t in fight.tentacles) if (t.npc.isSlotAssigned) runCatching { npcRepo.del(t.npc, Int.MAX_VALUE) }
        fight.tentacles.clear()
    }

    /* Enrage and the end */

    /** At 0 once: 140 hitpoints, her stats back, everyone inside pulled into the Shadow Realm. */
    private fun enrage(npc: Npc) {
        val fight = fights[npc] ?: return
        if (fight.enraged) return
        fight.enraged = true
        clearSpecial(fight)
        npc.clearQueue(queues.death)
        npc.hitpoints = ENRAGE_HEAL
        npc.attackLvl = npc.baseAttackLvl
        npc.strengthLvl = npc.baseStrengthLvl
        npc.defenceLvl = npc.baseDefenceLvl
        npc.magicLvl = npc.baseMagicLvl
        npc.rangedLvl = npc.baseRangedLvl
        fight.volley.clear()
        clearTentacles(fight)
        val (dx, dz) = offset()
        for (p in players.filter { inside(it) }) {
            if (!BossRealm.inTwinOfSpec(spec, p.coords)) BossRealm.move(registry, p, p.coords.translate(dx, dz))
            p.mes(ENRAGE_LINE)
        }
        fight.nextAttackAt = clock() + ENRAGED_SPEED
    }

    /**
     * The fight is over ([died]: her death; else her reset with no target left). Everyone in the Shadow Realm comes back
     * to the same tile in the real one, sanity 100; she goes back to her own tile in the real realm.
     */
    public fun end(fight: Fight, died: Boolean) {
        fight.over = true
        fights.remove(fight.npc)
        clearSpecial(fight)
        fight.volley.clear()
        clearTentacles(fight)
        backToReal(fight)
        for (p in players.filter { it.isSlotAssigned && spec.contains(it.coords) }) {
            BossSanity.change(p, FULL_SANITY)
            charge(p, false)
        }
        val npc = fight.npc
        sleep(npc, if (died) RESPAWN_TICKS else 0)
    }

    private fun beside(npc: Npc, target: Player): Boolean {
        val far = npc.size - 1
        val dx = maxOf(npc.coords.x - target.coords.x, target.coords.x - (npc.coords.x + far), 0)
        val dz = maxOf(npc.coords.z - target.coords.z, target.coords.z - (npc.coords.z + far), 0)
        // Beside a side (not a corner): the reach of a melee hit.
        return npc.coords.level == target.coords.level && maxOf(dx, dz) == 1 && minOf(dx, dz) == 0
    }

    private fun open(tile: CoordGrid): Boolean =
        collision.isZoneAllocated(tile.x, tile.z, tile.level) && collision[tile.x, tile.z, tile.level] and BLOCKING == 0

    /** Tests: the live fights. */
    public fun fight(npc: Npc): Fight? = fights[npc]

    public companion object {
        /** The nine Resurrect spells (ThrallScript: the thrall's hit carries its spell). */
        private val THRALL_SPELLS =
            listOf(
                objs.spell_resurrect_lesser_ghost, objs.spell_resurrect_lesser_skeleton, objs.spell_resurrect_lesser_zombie,
                objs.spell_resurrect_superior_ghost, objs.spell_resurrect_superior_skeleton, objs.spell_resurrect_superior_zombie,
                objs.spell_resurrect_greater_ghost, objs.spell_resurrect_greater_skeleton, objs.spell_resurrect_greater_zombie,
            )

        public const val KEY: String = "whisperer"
        public const val MAIN: String = "whisperer"
        public const val HIT_HOOK: String = "whisperer_hits"
        /** Infobox: attack speed 10; her enrage: "increase her attack speed to 2 ticks". */
        public const val SPEED: Int = 10
        public const val ENRAGED_SPEED: Int = 2
        public const val RANGED_MAX: Int = 40
        public const val MAGIC_MAX: Int = 36
        public const val MELEE_MAX: Int = 42
        public const val TENTACLE_DAMAGE: Int = 20
        public const val TENTACLE_SANITY: Int = 20
        public const val TENTACLE_DISTANCE: Int = 4
        public const val ENRAGE_HEAL: Int = 140
        public const val FULL_SANITY: Int = 100
        /** Infobox: respawn 30 (the Odd Figure again, 30 ticks after her death). */
        public const val RESPAWN_TICKS: Int = 30
        /** Her npc's lifetime: no permanent spawn (a fight never lasts this long; a reset removes her first). */
        private const val HER_LIFETIME: Int = 1_000_000

        /** Estimate (the Wiki says only "knock the player back"): the original server's 3. */
        public const val KNOCKBACK_TILES: Int = 3
        /** Estimate: her emerging after the disturb, and her first volley after that (the original server's 4 and 4). */
        public const val EMERGE_TICKS: Int = 4
        public const val FIRST_VOLLEY_TICKS: Int = 4
        /** Estimate: a volley's three shots one tick apart, each 3 ticks in flight (the Wiki gives neither). */
        public const val VOLLEY_SHOT_TICKS: Int = 1
        public const val FLIGHT_TICKS: Int = 3
        /** Estimate: a tentacle stays a tick after its last step (its attack anim). */
        public const val TENTACLE_LINGER_TICKS: Int = 1

        /** Ours: no Wiki text for the refusal, the stand-in's gift or a full inventory. */
        public const val REFUSE_LINE: String = "I should bring my blackstone fragment before I disturb this."
        public const val GIVEN_LINE: String = "You notice a blackstone fragment by the figure and pick it up."
        public const val NO_SPACE_LINE: String = "You need a free inventory space to pick up the blackstone fragment."
        /** Ours: the figure waits for the player on its tiles to step off. */
        public const val WAIT_LINE: String = "Something stirs beneath you. Step aside and the figure will return."
        /** Ours (no Wiki line found). */
        public const val ENRAGE_LINE: String = "The Whisperer pulls you into the Shadow Realm!"
        /** Ours (the original server's line). */
        public const val PULSE_LINE: String = "Your blackstone fragment pulses with dark energy..."

        private const val CYCLES_PER_TICK = 30
        private const val HOLD_TICKS = 2
        private val BLOCKING = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
        private val CARDINALS = listOf(0 to 1, 0 to -1, 1 to 0, -1 to 0)
        /** The "X" (diagonals) and the "+" (cardinals), four tiles out. */
        public val X: List<Pair<Int, Int>> = listOf(1 to 1, 1 to -1, -1 to 1, -1 to -1)
        public val PLUS: List<Pair<Int, Int>> = CARDINALS
        private val FRAGMENTS by lazy { listOf(WhispererObjs.fragment, WhispererObjs.fragment_active, WhispererObjs.fragment_initial) }

        /** The running script (tests). */
        public var live: WhispererScript? = null
            internal set
    }
}

internal object WhispererNpcs : NpcReferences() {
    val boss = find("whisperer")
    val figure = find("whisperer_spawn")
    val tentacle = find("whisperer_tentacle")
}

internal object WhispererVarbits : VarBitReferences() {
    val allowed = find("whisperer_allowed_to_switch_realms")
}

internal object WhispererObjs : ObjReferences() {
    val fragment = find("blackstone_fragment")
    val fragment_active = find("blackstone_fragment_active")
    val fragment_initial = find("blackstone_fragment_initial")
}

internal object WhispererSeqs : SeqReferences() {
    val spawn = find("npc_whisperer_01_spawn_01")
    val melee = find("npc_whisperer_01_attack_melee_01")
    val ranged = find("npc_whisperer_01_attack_ranged_01")
    val magic = find("npc_whisperer_01_attack_magic_01")
    val tentacle_spawn = find("vfx_whisperer_tentacle_01_spawn_01")
    val tentacle_attack = find("vfx_whisperer_tentacle_01_attack_01")
}

internal object WhispererSpots : SpotanimReferences() {
    val ranged = find("proj_whisperer_01_ranged_01")
    val magic = find("proj_whisperer_01_magic_01")
}
