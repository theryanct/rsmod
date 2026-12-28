package org.rsmod.content.bosses.mimic

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.isValidTarget
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.content.bosses.toolkit.contains
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.proj.ProjAnim
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.proj.ProjAnimTypeList
import org.rsmod.game.type.spot.SpotanimType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Mimic's own parts (specs/the_mimic.toml runs his stats, his melee, the attack weights, drops and the arena). Wiki
 * "The Mimic" and "The Mimic/Strategies":
 * - `mimic_candy`: "The Mimic throws six candies at you. If you fail to step out of the way, you will receive about 10
 *   damage. Three candies are purple, and there is one red, one blue, and one green candy." One falls on the player's
 *   tile, the others on walkable tiles within [CANDY_SPREAD] of it; [CANDY_LAND_TICKS] ticks later each hurts whoever
 *   stands on its tile for [CANDY_MIN]-[CANDY_MAX], through any prayer. The red, blue and green ones bring the Third
 *   Age Warrior, Mage and Ranger where they land, who go for the player; one of each at most, and one killed "respawns
 *   when another candy attack occurs" (the next candy of its colour brings it back). They drop nothing (drop_tables.tsv).
 * - `mimic_step`: "Sometimes, The Mimic will step one tile forward onto you": one tile towards the player (beside him,
 *   not diagonally), when the tiles there can be walked and he isn't frozen; the stomp below does the rest.
 * - The stomp, his own timer, every tick: "For every tick that you stand under The Mimic, you will receive damage. The
 *   damage scales as follows: 1-1-1-2-2-2-3-... and so on, capping out at 6 damage. Simply step away from The Mimic to
 *   stop and reset the damage counter." Everyone under him is stomped. The player he fights, under him, holds him there
 *   (he doesn't step off them), and each stomp of theirs is his attack: the next one, of any kind, waits his attack speed
 *   from the last stomp ([ATTACK_TICKS]). Our rule, not the Wiki's; another player under him holds nothing.
 * His minions go when he dies (the killing blow) and with his arena's reset (the player left, died or logged out).
 * Estimates (the Wiki gives none): [CANDY_SPREAD], [CANDY_LAND_TICKS], the candies' damage round the Wiki's "about 10",
 * [MINION_TICKS]; the spec's attack weights.
 */
public class MimicScript
@Inject
constructor(
    private val random: GameRandom,
    private val players: PlayerList,
    private val world: WorldRepository,
    private val collision: CollisionFlagMap,
    private val worldQueues: WorldQueueList,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val projAnimTypes: ProjAnimTypeList,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    private class Fight(val npc: Npc) {
        var over = false
        /** Stomp checks run (tests: once a tick). */
        var steps = 0
        /** Candy throws (tests). */
        var candies = 0
        /** Where thrown candies are still in flight (tests: a player steps off them). */
        val falling = ArrayList<CoordGrid>()
        /** Ticks in a row each player has stood under him. */
        val under = IdentityHashMap<Player, Int>()
        /** The player he steps onto, from his step until its re-op (he has no interaction meanwhile). */
        var stepTarget: Player? = null
        /** His Third Age minions, by candy colour. */
        val minions = HashMap<Candy, Npc>()
    }

    private val fights = IdentityHashMap<Npc, Fight>()

    private lateinit var spec: BossSpec

    override fun ScriptContext.startup() {
        spec = BossSpecLoader.load(KEY)
        // He waits on his spawn for the player (the cache's wander range 5 would walk him onto the entry tile and stomp
        // a player who stands still there).
        NpcWanderRules.holdInPlace(MimicNpcs.mimic.id)
        BossArenas.onSpawn(KEY) { npc -> start(npc) }
        BossArenas.onReset(KEY) { for (fight in fights.values.toList()) end(fight) }
        onEvent<BossHookEvent> {
            if (!isMimic(npc)) return@onEvent
            when (name) {
                CANDY_HOOK -> candy(npc, target)
                STEP_HOOK -> step(npc, target)
                else -> return@onEvent
            }
            answer()
        }
        // His killing blow as it lands (not onNpcHit: the boss toolkit binds that one for every boss).
        onEvent<NpcHitEvents.AnyImpact> { if (isMimic(npc) && npc.hitpoints <= 0) fights[npc]?.let { end(it) } }
        onEvent<GameLifecycle.StartCycle> { stompTicks() }
        live = this@MimicScript
    }

    private fun isMimic(npc: Npc): Boolean = npc.type.internalName == MAIN && BossArenas.isBoss(npc)

    private fun start(npc: Npc) {
        fights.remove(npc)?.let { end(it) }
        val fight = Fight(npc)
        fights[npc] = fight
    }

    private fun end(fight: Fight) {
        fight.over = true
        fights.remove(fight.npc)
        for (minion in fight.minions.values) {
            if (minion.isSlotAssigned) runCatching { npcRepo.del(minion, Int.MAX_VALUE) }
        }
        fight.minions.clear()
        fight.under.clear()
        fight.stepTarget = null
    }

    /* The candies */

    private fun candy(npc: Npc, target: Player) {
        val fight = fights[npc] ?: return
        fight.candies++
        val tiles = candyTiles(npc, target.coords)
        val colours = shuffled(CANDIES).take(tiles.size)
        // Estimate: the flight's shape (heights, arc) is the standard spell's; the cache's candy spotanims fly on it.
        val type = projAnimTypes[projanims.magic_spell]
        for ((tile, colour) in tiles.zip(colours)) {
            val proj = ProjAnim.fromNpcToCoord(npc, tile, colour.travel.id, type)
            world.projAnim(proj.copy(endTime = CANDY_LAND_TICKS * CYCLES_PER_TICK))
            // Hits are queued a tick before they show.
            fight.falling += tile
            worldQueues.add(CANDY_LAND_TICKS - 1) {
                fight.falling.remove(tile)
                land(fight, tile, colour, target)
            }
        }
    }

    private fun land(fight: Fight, tile: CoordGrid, colour: Candy, target: Player) {
        if (fight.over || !alive(fight.npc)) return
        world.spotanimMap(colour.burst, tile)
        for (victim in players) {
            if (victim.isValidTarget() && victim.coords == tile) {
                victim.queueHit(fight.npc, 1, HitType.Typeless, random.of(CANDY_MIN, CANDY_MAX))
            }
        }
        val kind = colour.minion ?: return
        val old = fight.minions[colour]
        if (old != null && old.isSlotAssigned && old.hitpoints > 0) return
        val minion = Npc(npcTypes[kind], tile)
        npcRepo.add(minion, MINION_TICKS)
        fight.minions[colour] = minion
        if (target.isValidTarget() && spec.contains(target.coords)) minion.opPlayer2(target, aiInteractions)
    }

    /** [list] in a random order (Fisher-Yates on the game's random). */
    private fun <T> shuffled(list: List<T>): List<T> {
        val out = list.toMutableList()
        for (i in out.lastIndex downTo 1) {
            val j = random.of(i + 1)
            val t = out[i]
            out[i] = out[j]
            out[j] = t
        }
        return out
    }

    /** The player's tile, then up to five more walkable tiles within [CANDY_SPREAD] of it, off his own. */
    internal fun candyTiles(npc: Npc, at: CoordGrid): List<CoordGrid> {
        val out = arrayListOf(at)
        val around =
            (-CANDY_SPREAD..CANDY_SPREAD).flatMap { dx -> (-CANDY_SPREAD..CANDY_SPREAD).map { dz -> at.translate(dx, dz) } }
                .filter { it != at && walkable(it) && !under(npc, it) }
        out += shuffled(around).take(CANDIES.size - 1)
        return out
    }

    /* The step */

    private fun step(npc: Npc, target: Player) {
        if (npc.frozenUntil > npc.currentMapClock + 1) return
        val sw = npc.coords
        val size = npc.visType.size
        val at = target.coords
        val dx = if (at.x < sw.x) -1 else if (at.x >= sw.x + size) 1 else 0
        val dz = if (at.z < sw.z) -1 else if (at.z >= sw.z + size) 1 else 0
        // Beside him, not diagonally: one tile straight onto them.
        if ((dx == 0) == (dz == 0)) return
        val dest = sw.translate(dx, dz)
        for (x in 0 until size) for (z in 0 until size) if (!walkable(dest.translate(x, z))) return
        // An npc on the row he steps onto (his minions fight the player from beside them) refuses the walk (StepFactory,
        // BLOCK_NPCS): he stays in his fight instead of leaving it for a step that never comes.
        val leading = (0 until size).map { i -> if (dz != 0) CoordGrid(sw.x + i, if (dz < 0) sw.z - 1 else sw.z + size, sw.level) else CoordGrid(if (dx < 0) sw.x - 1 else sw.x + size, sw.z + i, sw.level) }
        if (leading.any { collision[it.x, it.z, it.level] and CollisionFlag.BLOCK_NPCS != 0 }) return
        // Out of his fight for the step (his chase would take him back off the player), then back in it. The step runs
        // in the npc's turn, before movement: the walk moves him next tick, and the re-op waits until it has (one tick
        // sooner, the re-op's route replaced the walk and he never stepped: run 51810172899).
        // Until the re-op his fight has no interaction: [Fight.stepTarget] stays the player he fights, for the stomp.
        val fight = fights[npc]
        fight?.stepTarget = target
        npc.noneMode()
        npc.walk(dest)
        worldQueues.add(STEP_REOP_TICKS) {
            if (fight != null && fight.stepTarget === target) fight.stepTarget = null
            if (!alive(npc)) return@add
            // The player died or left in those ticks: back to his own mode, not left in mode None, idle for good. He
            // isn't aggressive (specs/the_mimic.toml), so he then waits to be hit.
            if (target.isValidTarget() && spec.contains(target.coords)) npc.opPlayer2(target, aiInteractions) else npc.resetMode()
        }
    }

    /*
     * The stomp: every live fight, once each tick as the tick starts. Never a world-queue entry that queues itself again:
     * the world queue is walked live, so two such loops (two fights) reach each other in the same walk and the tick never
     * ends (BossMoves tickLasting).
     */

    private fun stompTicks() {
        if (fights.isEmpty()) return
        for (fight in fights.values.toList()) {
            stomp(fight)
            frozenThrow(fight)
        }
    }

    /**
     * Frozen, he still throws (Wiki: only his melee is "if you are standing beside it"; a freeze keeps him from his melee
     * and stomp, not from his candies). He fights as a melee npc, walking in to a tile beside the player (never a
     * diagonal: his combat op only triggers there), so a frozen Mimic would do nothing: here his candies go at the player
     * he fights (his own target), when his next attack is due and the player is in his room, off his tiles and not
     * beside him (beside him his own attacks go on). Each throw is his attack: the next waits [ATTACK_TICKS].
     */
    private fun frozenThrow(fight: Fight) {
        val npc = fight.npc
        if (fight.over || !alive(npc)) return
        val now = npc.currentMapClock + 1
        if (npc.frozenUntil <= now || npc.actionDelay > now) return
        val target = (npc.interaction as? InteractionPlayer)?.target ?: return
        if (!target.isValidTarget() || !spec.contains(target.coords) || under(npc, target.coords)) return
        if (NpcAttackChoosers.meleeReach(npc, target) || NpcAttackChoosers.tilesApart(npc, target) > THROW_REACH) return
        npc.actionDelay = now + ATTACK_TICKS
        npc.anim(MimicSeqs.charge)
        candy(npc, target)
    }

    private fun stomp(fight: Fight) {
        if (fight.over) return
        val npc = fight.npc
        if (!alive(npc)) return
        fight.steps++
        // The tick starts before the npc's clock moves on: his own "now" is one ahead.
        val now = npc.currentMapClock + 1
        val victims = players.filter { it.isValidTarget() && under(npc, it.coords) }
        fight.under.keys.retainAll(victims.toSet())
        if (victims.isEmpty()) return
        // Only the player he fights holds him and has the stomp count as his attack (our rule, not the Wiki's: it says
        // only that the stomp hurts each tick under him). Any player under him held him once, and pushed his next attack
        // back: a second player standing under him kept him from walking to and attacking the one who killed him.
        // Out of his fight for a step (no interaction until the re-op), the player he fights is the step's target: else
        // the first stomp after his step held nobody, and the engine walked him off an idle player again.
        val target = (npc.interaction as? InteractionPlayer)?.target ?: fight.stepTarget
        if (target != null && target in victims) {
            npc.frozenUntil = maxOf(npc.frozenUntil, now + HOLD_TICKS)
            npc.actionDelay = maxOf(npc.actionDelay, now + ATTACK_TICKS)
        }
        for (victim in victims) {
            val ticks = (fight.under[victim] ?: 0) + 1
            fight.under[victim] = ticks
            victim.queueHit(npc, 1, HitType.Typeless, stompDamage(ticks))
        }
    }

    private fun under(npc: Npc, at: CoordGrid): Boolean {
        val sw = npc.coords
        val size = npc.visType.size
        return at.level == sw.level && at.x in sw.x until sw.x + size && at.z in sw.z until sw.z + size
    }

    private fun walkable(tile: CoordGrid): Boolean =
        collision.isZoneAllocated(tile.x, tile.z, tile.level) &&
            (collision[tile.x, tile.z, tile.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0

    private fun alive(npc: Npc): Boolean = npc.isSlotAssigned && npc.hitpoints > 0

    /** [npc]'s living minions (tests). */
    public fun minionsOf(npc: Npc): List<Npc> = fights[npc]?.minions?.values?.filter { alive(it) }.orEmpty()

    /** Starts a fight of [npc]'s as his arena's spawn does (tests: a second Mimic at once). */
    public fun track(npc: Npc): Unit = start(npc)

    /** How many times [npc] has thrown his candies this fight (tests). */
    public fun candiesOf(npc: Npc): Int = fights[npc]?.candies ?: -1

    /** The tiles [npc]'s candies are still falling on (tests). */
    public fun fallingOf(npc: Npc): List<CoordGrid> = fights[npc]?.falling?.toList() ?: emptyList()

    /** How many stomp checks [npc]'s fight has run (tests). */
    public fun stepsOf(npc: Npc): Int = fights[npc]?.steps ?: -1

    /** Ticks in a row [player] has stood under [npc] (tests). */
    public fun underTicks(npc: Npc, player: Player): Int = fights[npc]?.under?.get(player) ?: 0

    /** One candy colour: what flies, what bursts where it lands, the minion it brings. */
    internal enum class Candy {
        Purple,
        Red,
        Blue,
        Green;

        val minion: NpcType?
            get() =
                when (this) {
                    Purple -> null
                    Red -> MimicNpcs.warrior
                    Blue -> MimicNpcs.mage
                    Green -> MimicNpcs.ranger
                }

        val travel: SpotanimType
            get() =
                when (this) {
                    Purple -> MimicSpots.sweet_purple
                    Red -> MimicSpots.sweet_red
                    Blue -> MimicSpots.sweet_blue
                    Green -> MimicSpots.sweet_green
                }

        val burst: SpotanimType
            get() =
                when (this) {
                    Purple -> MimicSpots.explosion
                    Red -> MimicSpots.explosion_red
                    Blue -> MimicSpots.explosion_blue
                    Green -> MimicSpots.explosion_green
                }
    }

    public companion object {
        public const val KEY: String = "the_mimic"
        public const val MAIN: String = "trail_mimic_combat"
        public const val CANDY_HOOK: String = "mimic_candy"
        public const val STEP_HOOK: String = "mimic_step"
        /** Wiki: the red, blue and green candies bring the Third Age Warrior, Mage and Ranger. */
        public const val WARRIOR: String = "trail_mimic_spawn_melee"
        public const val MAGE: String = "trail_mimic_spawn_mage"
        public const val RANGER: String = "trail_mimic_spawn_ranger"

        /** The running script (tests). */
        public var live: MimicScript? = null

        /** Wiki: six candies, three purple, one red, one blue, one green. */
        internal val CANDIES: List<Candy> = listOf(Candy.Purple, Candy.Purple, Candy.Purple, Candy.Red, Candy.Blue, Candy.Green)

        /** Estimate: the other candies fall within this many tiles of the player. */
        public const val CANDY_SPREAD: Int = 2
        /** Estimate: ticks from the throw to the candies landing (time to step away, as the Wiki says one can). */
        public const val CANDY_LAND_TICKS: Int = 4
        /** Estimate round the Wiki's "about 10". */
        public const val CANDY_MIN: Int = 8
        public const val CANDY_MAX: Int = 12
        /** Estimate: a minion stays at most this long (the fight's end takes it first). */
        private const val MINION_TICKS = 1000

        /** The spec's speed of his attacks (Wiki attack speed 3): a stomp's wait for his next attack. */
        public const val ATTACK_TICKS: Int = 3
        /**
         * Estimate (the Wiki says only that he doesn't step off you): a player under him holds him this many ticks from
         * now, renewed each tick they stay.
         */
        private const val HOLD_TICKS = 2
        /** The step's walk has had its movement phase (the step runs before movement, on the tick of the attack). */
        private const val STEP_REOP_TICKS = 2
        /** Estimate (the Wiki gives no range): frozen, he throws at a player this many tiles off him, his room across. */
        public const val THROW_REACH: Int = 10
        public const val STOMP_MAX: Int = 6
        private const val CYCLES_PER_TICK = 30

        /** Wiki: the [ticks]-th tick in a row under him hurts 1-1-1-2-2-2-3-..., at most [STOMP_MAX]. */
        public fun stompDamage(ticks: Int): Int = minOf(STOMP_MAX, (ticks + 2) / 3)
    }
}

internal object MimicNpcs : NpcReferences() {
    val mimic = find(MimicScript.MAIN)
    val warrior = find(MimicScript.WARRIOR)
    val mage = find(MimicScript.MAGE)
    val ranger = find(MimicScript.RANGER)
}

internal object MimicSeqs : SeqReferences() {
    /** The spec's candy attack anim. */
    val charge = find("mimic_charge_ranged")
}

internal object MimicSpots : SpotanimReferences() {
    val sweet_purple = find("trail_mimic_sweet_purple")
    val sweet_green = find("trail_mimic_sweet_green")
    val sweet_red = find("trail_mimic_sweet_red")
    val sweet_blue = find("trail_mimic_sweet_blue")
    val explosion = find("trail_mimic_explosion")
    val explosion_green = find("trail_mimic_explosion_green")
    val explosion_red = find("trail_mimic_explosion_red")
    val explosion_blue = find("trail_mimic_explosion_blue")
}
