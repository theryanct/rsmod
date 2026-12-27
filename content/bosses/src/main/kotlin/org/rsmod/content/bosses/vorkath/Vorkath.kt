package org.rsmod.content.bosses.vorkath

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.combat.NpcAttackChoice
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.commons.npc.combatDefaultRetaliateOp
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.BossRewards
import org.rsmod.api.death.NpcDeath
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.freeze.unfreeze
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.poison.applyVenom
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.route.StepFactory
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.spells.events.SpellHitEvent
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.timer.TimerReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossHitOnHimEvent
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.bosses.toolkit.contains
import org.rsmod.events.EventBus
import org.rsmod.events.UnboundEvent
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.loc.LocShape
import org.rsmod.game.map.collision.isWalkBlocked
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Vorkath's own parts (specs/vorkath.toml runs his stats, attacks, dragonfires, arena and drops). Wiki "Vorkath",
 * "Vorkath/Strategies", "Zombified Spawn":
 * - Asleep he shows `vorkath_sleeping`, whose only option is Poke: poked, he wakes and fights that player. Each time
 *   he appears (on entry, and after each kill: "It can immediately be reawoken") he is asleep again.
 * - The dragonfire bomb (`vorkath_bomb`): it "will land at the player's position when it was fired", 80-120 there and
 *   "half damage if the player is one tile away", whatever their dragonfire protection.
 * - The venomous dragonfire (`vorkath_venom`): it "Inflicts venom if not immune", protected or not.
 * - The zombified spawn (`vorkath_zombie`): "an icy breath toward the player that freezes them in place"; the spawn
 *   "always lands ten tiles away from the player", "has 38 Hitpoints and will walk towards the player. If it reaches
 *   the player, it will explode, dealing damage based on its current Hitpoints; this can deal up to 60 damage".
 *   "Vorkath is immune to damage as soon as the breath is launched, and remains as such until the spawn is killed or
 *   explodes"; then the freeze wears off. A landed Crumble Undead kills it at once. A spawn left when he dies does
 *   nothing ("Dead Vorkath": it deals 0).
 * - The acid (`vorkath_acid`): "acid pools around the area (with one landing on where the player stood), then fire
 *   dragonbreath every tick at the tile the player is standing on": 25-41 "regardless of the player's dragonfire
 *   protection"; a pool "will deal up to 10 damage, which Vorkath will leech as health"; "a flat 50% damage reduction"
 *   meanwhile.
 * - His hits taken (`vorkath_hits`): none in the spawn's phase, half in the acid's; thralls and recoil none (infobox).
 * While a special runs he makes no other attack (BossAttackLimits). His crater is multi-combat (multiway.json
 * "Vorkath"), so the player can fight the spawn while he has them.
 * One tick source: his engine timer (aiTimer, 1 tick) while he is awake.
 * Dragon Slayer II's Vorkath (`vorkath_quest`, specs/vorkath_quest.toml, a quest_boss) is fought here too, woken by the quest
 * ([VorkathQuestWakeEvent]) the moment the player is in the crater (Wiki: "will wake up and start attacking immediately after
 * entering his arena"). Wiki "Dragon Slayer II": the same pattern, "6 standard attacks in a row (in a random order) followed by
 * one of his two special attacks. He will then use 6 more standard attacks, then the other special attack": counted here (a
 * quest boss has no between_attacks), the special in the place of the seventh attack; the first at random, as the listed one's.
 * His numbers: the bomb 48-72 ("half damage" one tile away), the spawn "up to 30". His hits taken are the listed one's rule.
 * He gives no drop, kill count or pet; a player who is out of the crater while he is alive ends his fight and he goes (the
 * quest brings a new one, awake at full health, on the way back in).
 * Estimates (the Wiki gives no number): the bomb's flight ([BOMB_TICKS]); the rapid fire's length ([RAPID_TICKS]);
 * the acid pools' count and spread ([ACID_POOLS], [ACID_RADIUS]) and how long they stay; how long the spawn may walk
 * ([ZOMBIE_TICKS]).
 */
public class VorkathScript
@Inject
constructor(
    private val random: GameRandom,
    private val npcRepo: NpcRepository,
    private val locRepo: LocRepository,
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val worldRepo: WorldRepository,
    private val death: NpcDeath,
    private val collision: CollisionFlagMap,
    private val steps: StepFactory,
    private val aiInteractions: AiPlayerInteractions,
    private val clock: MapClock,
    private val eventBus: EventBus,
    private val questFight: QuestBossFight,
) : PluginScript() {
    public enum class Phase {
        None,
        Zombie,
        Acid,
    }

    /** One fight of his, from his poke to his kill or the arena's reset. */
    public class Fight(public val npc: Npc, public val target: Player, public val quest: Boolean = false) {
        public var phase: Phase = Phase.None
        /** The quest's Vorkath: standard attacks since his last special, the tick his next special comes, and which. */
        public var attacks: Int = 0
        public var specialAt: Int = -1
        public var next: Phase? = null
        public val bombMin: Int = if (quest) QUEST_BOMB_MIN else BOMB_MIN
        public val bombMax: Int = if (quest) QUEST_BOMB_MAX else BOMB_MAX
        public val explosionMax: Int = if (quest) QUEST_EXPLOSION_MAX else EXPLOSION_MAX
        public var spawn: Npc? = null
        /** The player his icy breath froze (the one he aimed it at), unfrozen when the spawn's phase ends. */
        public var frozen: Player? = null
        /** The tick the phase began (the spawn's walk, the rapid fire's count). */
        public var since: Int = 0
        public val acid: MutableSet<CoordGrid> = HashSet()
        public val pools: MutableList<LocInfo> = ArrayList()
        /** The tile the last rapid fireball flew at: it lands there next tick. */
        public var aimed: CoordGrid? = null
        /** Bombs in flight: the tick each lands, and where. */
        public val bombs: MutableList<Pair<Int, CoordGrid>> = ArrayList()
        public var bombsFired: Int = 0
        public var fireballs: Int = 0
    }

    private val fights = IdentityHashMap<Npc, Fight>()
    private val crumbled: MutableSet<Npc> = java.util.Collections.newSetFromMap(IdentityHashMap())
    private lateinit var spec: BossSpec

    /** The spawn only walks up to the player: it never attacks (it explodes beside them). */
    private val walkOnly = NpcAttackChoice.Special(1, retaliate = false) { _, _ -> }

    override fun ScriptContext.startup() {
        spec = BossSpecLoader.load(KEY)
        fights.clear()
        crumbled.clear()
        BossArenas.onSpawn(KEY) { npc -> sleep(npc) }
        // The arena's reset is the listed Vorkath's: a late one (his death over after a quest player came in) leaves the
        // quest's fight alone. The quest's Vorkath goes by his own player's way out ([gone]).
        BossArenas.onReset(KEY) { for (fight in fights.values.toList()) if (!fight.quest) end(fight) }
        onOpNpc1(VorkathNpcs.sleeping) { poke(it.npc, player) }
        onAiTimer(VorkathNpcs.vorkath) { tick(npc) }
        // A hit on him queues his retaliation, which runs after his timer: asleep or while a special runs he makes none
        // (with nothing allowed the default would make a plain attack). clearPhase takes the player up again.
        onNpcQueue(VorkathNpcs.vorkath, queues.com_retaliate_player) { if (retaliates(npc)) npc.combatDefaultRetaliateOp(aiInteractions) }
        onEvent<BossHookEvent> {
            if (npc.type.internalName != MAIN) return@onEvent
            when (name) {
                BOMB_HOOK -> bomb(npc, target)
                VENOM_HOOK -> target.applyVenom()
                ZOMBIE_HOOK -> zombie(npc, target)
                ACID_HOOK -> acid(npc, target)
                else -> return@onEvent
            }
            answer()
        }
        onEvent<BossHitOnHimEvent> { if (name == HIT_HOOK) hitOnHim(this) }
        onEvent<NpcKilledEvent> { if (npc.type.internalName == MAIN || npc.type.internalName == QUEST_MAIN) fights[npc]?.let { end(it) } }
        NpcAttackChoosers.register(SPAWN) { _, _ -> walkOnly }
        // Crumble Undead's SpellHitEvent comes before its hit is queued (and so modified): the first landed cast kills.
        onModifyNpcHit(VorkathNpcs.spawn) {
            if (npc in crumbled && hit.isSecondaryObj(objs.spell_crumble_undead)) {
                crumbled -= npc
                hit.damage = npc.hitpoints
            }
        }
        onEvent<SpellHitEvent> {
            val npc = target as? Npc ?: return@onEvent
            if (spell.id == objs.spell_crumble_undead.id && npc.type.internalName == SPAWN) crumbled += npc
        }
        // The spawn has no drop table, and an npc without one drops bones.
        onNpcQueue(VorkathNpcs.spawn, queues.death) { death.deathNoDrops(this) }
        startQuestForm()
        live = this@VorkathScript
    }

    /* Dragon Slayer II's Vorkath */

    private fun ScriptContext.startQuestForm() {
        questFight.start(
            this,
            QUEST_KEY,
            hooks = mapOf(QUEST_BOMB_HOOK to { npc, target -> bomb(npc, target) }, QUEST_VENOM_HOOK to { _, target -> target.applyVenom() }),
        )
        onEvent<VorkathQuestWakeEvent> { wake(npc, player) }
        onAiTimer(VorkathNpcs.quest) { tick(npc) }
        onNpcQueue(VorkathNpcs.quest, queues.com_retaliate_player) { if (retaliates(npc)) npc.combatDefaultRetaliateOp(aiInteractions) }
        onEvent<NpcAttackHitEvent> { if (npc.type.internalName == QUEST_MAIN) fights[npc]?.let { questAttack(it) } }
        onModifyNpcHit(VorkathNpcs.quest) { if (hit.isFromPlayer) hit.damage = hitRule(npc, hit.type, hit.damage) }
        // Every way out, from the player's side: his own timer stops once nobody is near him (an npc with no target and no
        // player in his map square sleeps), the player's runs wherever they went. A logout (a restart's too) ends it at once.
        onPlayerSoftTimer(VorkathTimers.crater) { questFightOf(player)?.let { if (!here(player)) gone(it) } ?: player.clearSoftTimer(VorkathTimers.crater) }
        onPlayerLogout { questFightOf(player)?.let { gone(it) } }
        // Not the boss: no drop (an npc without a table drops bones), no pet (BossRewards); KillCounts leaves him out too.
        onNpcQueue(VorkathNpcs.quest, queues.death) { death.deathNoDrops(this) }
        BossRewards.register { npc -> npc.type.internalName != QUEST_MAIN }
    }

    private fun wake(npc: Npc, player: Player) {
        fights.keys.removeIf { !it.isSlotAssigned }
        if (npc.type.internalName != QUEST_MAIN || npc in fights) return
        // A quest fight left by a player gone from the world unseen (a lost connection: no logout, no timer) goes now.
        for (old in fights.values.toList()) if (old.quest && !here(old.target)) gone(old)
        fights[npc] = Fight(npc, player, quest = true)
        npc.aiTimer(1)
        npc.opPlayer2(player, aiInteractions)
        player.softTimer(VorkathTimers.crater, 1)
    }

    private fun questFightOf(player: Player): Fight? = fights.values.firstOrNull { it.quest && it.target === player }

    /** The quest's Vorkath's player is out (any way): his fight is over, and he goes. */
    private fun gone(fight: Fight) {
        end(fight)
        fight.target.clearSoftTimer(VorkathTimers.crater)
        val npc = fight.npc
        // A dying one keeps his death: the win counts even if the player fell in the same tick (his death removes him).
        if (!npc.isSlotAssigned || npc.hitpoints <= 0) return
        npc.aiTimer(0)
        runCatching { npcRepo.del(npc, Int.MAX_VALUE) }
    }

    /** One standard attack of the quest's Vorkath: the sixth makes his next attack a special. */
    private fun questAttack(fight: Fight) {
        if (fight.phase != Phase.None || fight.specialAt >= 0) return
        fight.attacks++
        if (fight.attacks < QUEST_ATTACKS) return
        fight.attacks = 0
        fight.specialAt = clock.cycle + QUEST_ATTACK_SPEED
        BossAttackLimits.limit(fight.npc, emptySet())
    }

    private fun questSpecial(fight: Fight) {
        fight.specialAt = -1
        val special = fight.next ?: if (random.of(2) == 0) Phase.Zombie else Phase.Acid
        fight.next = if (special == Phase.Zombie) Phase.Acid else Phase.Zombie
        val npc = fight.npc
        if (special == Phase.Zombie) {
            npc.anim(VorkathSeqs.spawn)
            zombie(npc, fight.target)
        } else {
            npc.anim(VorkathSeqs.acid)
            acid(npc, fight.target)
        }
        // A player out of the crater gets neither: he takes them up again.
        if (fight.phase == Phase.None) {
            BossAttackLimits.limit(npc, null)
            if (here(fight.target)) npc.opPlayer2(fight.target, aiInteractions)
        }
    }

    public fun fightOf(npc: Npc): Fight? = fights[npc]

    /** Awake and in no special's pause: his retaliation is the default one. */
    private fun retaliates(npc: Npc): Boolean = npc.transmog == null && fights[npc]?.phase == Phase.None

    /* Sleeping and waking */

    private fun sleep(npc: Npc) {
        fights[npc]?.let { end(it) }
        npc.transmog(npcTypes[VorkathNpcs.sleeping], Int.MAX_VALUE)
        npc.hitpoints = npc.baseHitpointsLvl
    }

    private fun poke(npc: Npc, player: Player) {
        if (!BossArenas.isBoss(npc) || npc.transmog == null || npc in fights) return
        if (!spec.contains(player.coords)) return
        pokeRefusal?.invoke(player)?.let { line ->
            player.mes(line)
            return
        }
        npc.resetTransmog()
        fights[npc] = Fight(npc, player)
        npc.aiTimer(1)
        npc.opPlayer2(player, aiInteractions)
    }

    /** His fight is over (killed, or the arena reset): the spawn and pools go, the freeze ends, he may attack again. */
    private fun end(fight: Fight) {
        fights.remove(fight.npc)
        clearPhase(fight)
        fight.bombs.clear()
    }

    private fun clearPhase(fight: Fight) {
        // A killed spawn is left to its death queue (its death anim, then its removal); a live one goes now.
        fight.spawn?.let {
            crumbled -= it
            if (it.isSlotAssigned && it.hitpoints > 0) runCatching { npcRepo.del(it, Int.MAX_VALUE) }
        }
        fight.spawn = null
        fight.frozen?.let { if (it.isSlotAssigned) it.unfreeze(clearImmunity = true) }
        fight.frozen = null
        for (pool in fight.pools) runCatching { locRepo.del(pool, Int.MAX_VALUE) }
        fight.pools.clear()
        fight.acid.clear()
        fight.aimed = null
        val wasSpecial = fight.phase != Phase.None
        fight.phase = Phase.None
        BossAttackLimits.limit(fight.npc, null)
        // While a special ran he had nothing to attack with: he takes the player up again.
        val npc = fight.npc
        if (wasSpecial && npc in fights && npc.hitpoints > 0 && here(fight.target)) npc.opPlayer2(fight.target, aiInteractions)
    }

    private fun tick(npc: Npc) {
        val fight = fights[npc] ?: return
        if (!npc.isSlotAssigned || npc.hitpoints <= 0) return
        val now = clock.cycle
        if (fight.quest && !here(fight.target)) {
            // Out by any way, seen from his side too (the player's timer is the one that always runs).
            gone(fight)
            return
        }
        if (fight.specialAt in 0..now) questSpecial(fight)
        landBombs(fight, now)
        when (fight.phase) {
            Phase.None -> Unit
            Phase.Zombie -> tickZombie(fight, now)
            Phase.Acid -> tickAcid(fight, now)
        }
        // A respawn or a reset clears a limit: named again each tick while a special runs.
        val held = fight.phase != Phase.None || fight.specialAt >= 0
        BossAttackLimits.limit(npc, if (held) emptySet() else null)
        // While a special runs he has no attack on the player: with nothing allowed his chooser has none, and the combat
        // script would make a plain one in its place. His attack ends (his timer runs before his mode, each tick), also
        // one a hit on him gave him back; clearPhase takes the player up again.
        if (held && npc.mode != null) npc.resetMode()
    }

    /* The bomb */

    private fun bomb(npc: Npc, target: Player) {
        val fight = fights[npc] ?: return
        val tile = target.coords
        worldRepo.projAnim(npc, tile, VorkathSpots.bomb_travel, projanims.magic_spell)
        fight.bombs += (clock.cycle + BOMB_TICKS) to tile
        fight.bombsFired++
        // One of his standard attacks: it counts toward his next special as the others do.
        eventBus.publish(NpcAttackHitEvent(npc, target, HitType.Typeless, 0))
    }

    private fun landBombs(fight: Fight, now: Int) {
        if (fight.bombs.isEmpty()) return
        val due = fight.bombs.filter { it.first <= now }
        fight.bombs.removeAll(due)
        val target = fight.target
        for ((_, tile) in due) {
            if (!target.isSlotAssigned || target.coords.level != tile.level) continue
            when (target.coords.chebyshevDistance(tile)) {
                0 -> target.queueHit(fight.npc, 0, HitType.Typeless, random.of(fight.bombMin, fight.bombMax))
                1 -> target.queueHit(fight.npc, 0, HitType.Typeless, random.of(fight.bombMin / 2, fight.bombMax / 2))
            }
        }
    }

    /* The zombified spawn */

    private fun zombie(npc: Npc, hookTarget: Player) {
        val fight = fights[npc] ?: return
        // His fight is with the player who woke him: the spawn's phase (its walk, the freeze, its end) is theirs.
        val target = fight.target
        if (hookTarget !== target || !here(target)) return
        clearPhase(fight)
        fight.phase = Phase.Zombie
        fight.since = clock.cycle
        BossAttackLimits.limit(npc, emptySet())
        target.freeze(ZOMBIE_TICKS, source = npc, immunityTicks = 0, range = ARENA_REACH)
        fight.frozen = target
        val at = spawnTile(npc, target)
        worldRepo.projAnim(npc, at, VorkathSpots.spawn_travel, projanims.magic_spell)
        val spawn = Npc(npcTypes[VorkathNpcs.spawn], at)
        npcRepo.add(spawn, ZOMBIE_TICKS)
        spawn.opPlayer2(target, aiInteractions)
        fight.spawn = spawn
    }

    private fun tickZombie(fight: Fight, now: Int) {
        val spawn = fight.spawn
        val target = fight.target
        if (spawn == null || !spawn.isSlotAssigned || spawn.hitpoints <= 0 || !here(target) || now - fight.since > ZOMBIE_TICKS) {
            clearPhase(fight)
            return
        }
        if (spawn.coords.chebyshevDistance(target.coords) <= 1 && spawn.coords.level == target.coords.level) {
            val damage = fight.explosionMax * spawn.hitpoints / spawn.baseHitpointsLvl.coerceAtLeast(1)
            if (damage > 0) target.queueHit(spawn, 0, HitType.Typeless, damage)
            clearPhase(fight)
        }
    }

    /** A tile ten from the player (nearer if there is none) on the crater floor that the spawn walks from to them. */
    private fun spawnTile(boss: Npc, target: Player): CoordGrid {
        for (distance in ZOMBIE_DISTANCE downTo 1) {
            val ring = ArrayList<CoordGrid>()
            for (dx in -distance..distance) for (dz in -distance..distance) {
                if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dz)) != distance) continue
                val c = target.coords.translate(dx, dz)
                if (spec.contains(c) && walksTo(c, target.coords)) ring += c
            }
            if (ring.isNotEmpty()) return ring[random.of(ring.size)]
        }
        return target.coords
    }

    /** An npc steps straight at its target and stops at whatever is in the way: it doesn't route round it. */
    private fun walksTo(from: CoordGrid, to: CoordGrid): Boolean {
        if (collision.isWalkBlocked(from) || collision[from.x, from.z, from.level] and CollisionFlag.BLOCK_NPCS != 0) return false
        var at = from
        repeat(ZOMBIE_DISTANCE * 2) {
            if (at.chebyshevDistance(to) <= 1) return true
            at = steps.validated(at, to, extraFlag = CollisionFlag.BLOCK_NPCS)
            if (at == CoordGrid.NULL) return false
        }
        return false
    }

    /* The acid and rapid fire */

    private fun acid(npc: Npc, hookTarget: Player) {
        val fight = fights[npc] ?: return
        val target = fight.target
        if (hookTarget !== target || !here(target)) return
        clearPhase(fight)
        fight.phase = Phase.Acid
        fight.since = clock.cycle
        fight.fireballs = 0
        BossAttackLimits.limit(npc, emptySet())
        val loc = locTypes[VorkathLocs.acid]
        for (tile in poolTiles(npc, target)) {
            worldRepo.projAnim(npc, tile, VorkathSpots.acid_travel, projanims.magic_spell)
            fight.acid += tile
            // clearPhase takes them when the rapid fire ends; their own lifetime is only the fallback.
            fight.pools += locRepo.add(tile, loc, RAPID_TICKS + 1, LocAngle.West, LocShape.CentrepieceStraight)
        }
    }

    private fun tickAcid(fight: Fight, now: Int) {
        val target = fight.target
        if (!here(target)) {
            clearPhase(fight)
            return
        }
        // Last tick's fireball lands on the tile it flew at: a player who moved off it is missed.
        fight.aimed?.let { if (target.coords == it) target.queueHit(fight.npc, 0, HitType.Typeless, random.of(RAPID_MIN, RAPID_MAX)) }
        fight.aimed = null
        if (target.coords in fight.acid) {
            val hurt = random.of(0, ACID_MAX)
            target.queueHit(fight.npc, 0, HitType.Typeless, hurt)
            fight.npc.hitpoints = minOf(fight.npc.baseHitpointsLvl, fight.npc.hitpoints + hurt)
        }
        if (fight.fireballs >= RAPID_TICKS) {
            clearPhase(fight)
            return
        }
        fight.fireballs++
        fight.aimed = target.coords
        fight.npc.anim(VorkathSeqs.ranged)
        worldRepo.projAnim(fight.npc, target.coords, VorkathSpots.rapid_travel, projanims.magic_spell)
    }

    /** One pool on the player's tile; the others on free floor tiles round him. */
    private fun poolTiles(boss: Npc, target: Player): Set<CoordGrid> {
        val centre = boss.coords.translate(boss.visType.size / 2, boss.visType.size / 2)
        val pools = LinkedHashSet<CoordGrid>()
        pools += target.coords
        var tries = 0
        while (pools.size < ACID_POOLS && tries++ < ACID_POOLS * 4) {
            val c = centre.translate(random.of(-ACID_RADIUS, ACID_RADIUS), random.of(-ACID_RADIUS, ACID_RADIUS))
            if (spec.contains(c) && !collision.isWalkBlocked(c)) pools += c
        }
        return pools
    }

    /* His hits taken */

    private fun hitOnHim(event: BossHitOnHimEvent) {
        event.answer()
        event.damage = hitRule(event.npc, event.type, event.damage)
    }

    /** A player's hit on him: none typeless (infobox: thralls and recoil), none in the spawn's phase, half in the acid's. */
    private fun hitRule(npc: Npc, type: HitType, damage: Int): Int {
        if (type == HitType.Typeless) return 0
        return when (fights[npc]?.phase) {
            Phase.Zombie -> 0
            Phase.Acid -> damage / 2
            else -> damage
        }
    }

    private fun here(p: Player): Boolean = p.isSlotAssigned && spec.contains(p.coords)

    public companion object {
        public const val KEY: String = "vorkath"
        public const val MAIN: String = "vorkath"
        public const val SLEEPING: String = "vorkath_sleeping"
        public const val SPAWN: String = "vorkath_spawn"
        public const val BOMB_HOOK: String = "vorkath_bomb"
        public const val VENOM_HOOK: String = "vorkath_venom"
        public const val ZOMBIE_HOOK: String = "vorkath_zombie"
        public const val ACID_HOOK: String = "vorkath_acid"
        public const val HIT_HOOK: String = "vorkath_hits"

        /** Dragon Slayer II's Vorkath (specs/vorkath_quest.toml). */
        public const val QUEST_KEY: String = "vorkath_quest"
        public const val QUEST_MAIN: String = "vorkath_quest"
        public const val QUEST_BOMB_HOOK: String = "vorkath_quest_bomb"
        public const val QUEST_VENOM_HOOK: String = "vorkath_quest_venom"
        /** Wiki "Dragon Slayer II": the bomb 48-72, the spawn up to 30; a special after every six standard attacks. */
        public const val QUEST_BOMB_MIN: Int = 48
        public const val QUEST_BOMB_MAX: Int = 72
        public const val QUEST_EXPLOSION_MAX: Int = 30
        public const val QUEST_ATTACKS: Int = 6
        /** His attack speed (Infobox 5): the special comes when the seventh attack would. */
        public const val QUEST_ATTACK_SPEED: Int = 5

        /** Wiki: 80-120 on its tile, half one tile away. Estimate: it lands 3 ticks after it is thrown. */
        public const val BOMB_MIN: Int = 80
        public const val BOMB_MAX: Int = 120
        public const val BOMB_TICKS: Int = 3

        /** Wiki: up to 60 at full health; it lands ten tiles away. Estimate: how long it may walk (and the freeze). */
        public const val EXPLOSION_MAX: Int = 60
        public const val ZOMBIE_DISTANCE: Int = 10
        public const val ZOMBIE_TICKS: Int = 50

        /**
         * Wiki: 25-41 a fireball, up to 10 a pool. Estimates: 25 fireballs; 40 pools within 8 of his middle; for the quest's
         * Vorkath the 25-41 too (the post-quest figure; the Wiki gives none for him).
         */
        public const val RAPID_MIN: Int = 25
        public const val RAPID_MAX: Int = 41
        public const val ACID_MAX: Int = 10
        public const val RAPID_TICKS: Int = 25
        public const val ACID_POOLS: Int = 40
        public const val ACID_RADIUS: Int = 8

        /** How far from him the spawn's freeze holds: the crater. */
        public const val ARENA_REACH: Int = 24

        /** The running script (tests). */
        @Volatile public var live: VorkathScript? = null

        /**
         * Opt-in, from content code: who may not wake the boss. Given the poker it returns the line the poke gives
         * instead, or null to wake him as before. Only the boss's poke reads it, never the quest's Vorkath. One, replaced
         * on each boot. Dragon Slayer II: once its release is open, the boss is for players who completed the quest
         * (Vorkath.wiki:100, "After completing Dragon Slayer II, players may fight Vorkath again"), a flag this module
         * can't read.
         */
        @Volatile public var pokeRefusal: ((Player) -> String?)? = null
    }
}

/**
 * He never walks (he lies in the crater's middle); his spawn may follow the player across the whole crater (an npc
 * drops a target beyond its max range from its spawn tile, 7 by default, less than the ten tiles it lands away).
 */
internal object VorkathNpcEditor : NpcEditor() {
    /** The quest Vorkath's melee strength bonus: the Wiki's 32 melee from his strength 268. */
    internal const val QUEST_MELEE_STRENGTH: Int = 9

    init {
        edit(VorkathNpcs.vorkath) {
            wanderRange = 0
            moveRestrict = nomove
        }
        edit(VorkathNpcs.quest) {
            wanderRange = 0
            moveRestrict = nomove
            // The Wiki's quest melee max is 32; strength 268 with no bonus makes the game's formula 28. A +9 melee strength
            // bonus is the smallest that gives 32 ((277 * 73 + 320) / 640): the Infobox's strbns 0 (one field for
            // both forms) can't give the 32 it lists for him, so the max hit, a Wiki number, decides.
            param[params.melee_strength] = QUEST_MELEE_STRENGTH
        }
        edit(VorkathNpcs.spawn) { maxRange = 24 }
    }
}

internal object VorkathTimers : TimerReferences() {
    /** Custom timer (65738, world range): is the quest's Vorkath's player still in the crater? Each tick. */
    val crater = find("vorkath_quest_crater")
}

internal object VorkathNpcs : NpcReferences() {
    val vorkath = find("vorkath")
    val sleeping = find("vorkath_sleeping")
    val spawn = find("vorkath_spawn")
    val quest = find("vorkath_quest")
}

internal object VorkathLocs : LocReferences() {
    val acid = find("vorkath_acid")
}

internal object VorkathSeqs : SeqReferences() {
    val ranged = find("ds2_vorkath_ranged")
    val spawn = find("ds2_vorkath_spawn")
    val acid = find("ds2_vorkath_acid")
}

internal object VorkathSpots : SpotanimReferences() {
    val bomb_travel = find("vorkath_area_travel")
    val rapid_travel = find("vorkath_area_small_travel")
    val acid_travel = find("vorkath_acid_travel")
    val spawn_travel = find("vorkath_spawn_travel")
}

/**
 * Dragon Slayer II's Vorkath ([npc], vorkath_quest) is in the crater with [player], who has just come in: he wakes and
 * fights them (published by the quest, content/quests Ds2Ungael).
 */
public class VorkathQuestWakeEvent(public val npc: Npc, public val player: Player) : UnboundEvent
