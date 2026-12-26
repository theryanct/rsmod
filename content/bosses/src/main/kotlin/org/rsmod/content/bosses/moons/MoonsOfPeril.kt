package org.rsmod.content.bosses.moons

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.combat.commons.npc.combatDefaultRetaliateOp
import org.rsmod.api.config.refs.queues
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.player.features.bossDropMultiplier
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.player.worn.WornUnequipOp
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onNpcQueue
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossHitLandsEvent
import org.rsmod.content.bosses.toolkit.contains
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Moons of Peril's fight, shared by the three Moons (specs/blue_moon.toml, specs/eclipse_moon.toml and
 * specs/blood_moon.toml run each one's stats, three hits, chamber's way in and drops-free death). Wiki "Moons of Peril", "Moons of Peril/Strategies":
 * - Eyatlalli's glyph: "Surrounding the Moon are eight sigils ... the player should stand on the sigil that is imbued, or
 *   they will take rapid damage; this initially starts at 1 damage per tick, but will quickly double up to 16 damage per
 *   tick while also applying a stack of the curse". "The sigil will rotate clockwise after the Moon makes two standard
 *   attacks; upon hitting a full or new moon, the Moon will initiate a special attack. During a special attack, the
 *   player is generally allowed to stand anywhere in the arena." Her hits only reach a player on it (lands_if).
 * - The curse: "Each standard attack in the 3-hit cycle applies 1, 2, and 5 stacks ... maxes out at 127 and slowly
 *   degrades by 2 every 5 ticks ... disappears fully after defeating a Moon of Peril." What it does is each Moon's.
 * - After six standard attacks a special ([BlueMoonSpecials], [EclipseMoonSpecials], [BloodMoonSpecials]).
 * - The kill: the Moon is subdued; the player stands in the next campsite and may claim the Lunar Chest
 *   ([LunarChestScript]). A player who dies as she dies has subdued her all the same.
 * - The glyph's damage stops at the kill, on leaving her chamber, at logout and at death.
 * Not built: the Moons' self-damage (rsmod-backlog#1554); each
 * player's own health of the Moon (one health for all here). Estimates (the Wiki gives no number): the glyph she starts
 * on, the tiles of the eight sigils, the ticks after a rotation before the glyph hurts, her hits' timing (the spec).
 */
public class MoonsOfPerilScript
@Inject
constructor(
    private val random: GameRandom,
    private val players: PlayerList,
    private val npcRepo: NpcRepository,
    private val npcTypes: NpcTypeList,
    private val collision: CollisionFlagMap,
    private val mapClock: MapClock,
    private val unequipOp: WornUnequipOp,
    private val worldRepo: WorldRepository,
    private val ai: AiPlayerInteractions,
    private val npcInteractions: NpcInteractions,
    private val locRepo: LocRepository,
) : PluginScript() {
    /** What one player has of a Moon's fight. */
    public class Fighter {
        public var curse: Int = 0
        /** The glyph's next damage off it (1, doubling to 16). */
        public var burn: Int = BURN_FIRST
        internal var cursesTold: Int = 0
    }

    /** One Moon's fight, from her spawn to her death or reset. */
    public class Fight(public val npc: Npc, public val moon: Moon) {
        /** The imbued sigil, 0 (new moon) to 7 clockwise; 4 is the full moon. */
        public var focus: Int = START_FOCUS
        /** Standard attacks since her last special (or her spawn). */
        public var attacks: Int = 0
        /** Every standard attack of hers in this fight. */
        public var allAttacks: Int = 0
        /** The tick the glyph last moved: it doesn't hurt for [GRACE_TICKS] after. */
        public var movedAt: Int = 0
        /** A special is running: the glyph doesn't hurt (unless [glyphInSpecial]) and she doesn't attack. */
        public var special: Boolean = false
        /** Her running special keeps the glyph's burn off it (the Blood Moon's Blood Jaguar). */
        public var glyphInSpecial: Boolean = false
        /** Her next special is her full moon's (else her new moon's). */
        public var fullMoonNext: Boolean = true
        public val fighters: MutableMap<Player, Fighter> = IdentityHashMap()
        internal var marker: Npc? = null
        public var over: Boolean = false
    }

    private val fights = IdentityHashMap<Npc, Fight>()
    private lateinit var blue: BlueMoonSpecials
    private lateinit var eclipse: EclipseMoonSpecials
    private lateinit var blood: BloodMoonSpecials
    private lateinit var specs: Map<Moon, BossSpec>

    override fun ScriptContext.startup() {
        specs = Moon.entries.filter { it.built }.associateWith { BossSpecLoader.load(it.key) }
        blue =
            BlueMoonSpecials(
                this@MoonsOfPerilScript, random, npcRepo, npcTypes, collision, mapClock, players, unequipOp, worldRepo,
            )
        eclipse = EclipseMoonSpecials(this@MoonsOfPerilScript, random, npcRepo, npcTypes, collision, mapClock, npcInteractions)
        blood = BloodMoonSpecials(this@MoonsOfPerilScript, random, npcRepo, npcTypes, collision, mapClock, locRepo, players)
        for (moon in Moon.entries) {
            if (!moon.built) {
                onOpLoc1(moon.statue(MoonLocs)) { mes(UNBUILT_MESSAGE) }
                continue
            }
            NpcWanderRules.holdInPlace(moon.npc(MoonNpcs).id)
            // Hit in her special, she answers once it ends (as BossDelayedSpecials.holdRetaliation): the default
            // retaliation would set her attack delay and she would swing her npc's plain melee through it.
            onNpcQueue(moon.npc(MoonNpcs), queues.com_retaliate_player) {
                if (fights[npc]?.special == true) npc.queue(queues.com_retaliate_player, 1) else npc.combatDefaultRetaliateOp(ai)
            }
            BossArenas.onSpawn(moon.key) { npc -> start(npc, moon) }
            BossArenas.onReset(moon.key) { for (fight in fights.values.filter { it.moon == moon }) end(fight) }
        }
        onEvent<BossHitLandsEvent> { if (name == GLYPH_HOOK) landing(this) }
        onEvent<GameLifecycle.StartCycle> { tick() }
        onEvent<NpcKilledEvent> { fights[npc]?.let { killed(it, hero) } }
        onPlayerLogout { leave(player) }
        with(blue) { bind() }
        with(eclipse) { bind() }
        with(blood) { bind() }
        live = this@MoonsOfPerilScript
    }

    /* The fight */

    private fun start(npc: Npc, moon: Moon) {
        fights.remove(npc)?.let { end(it) }
        val fight = Fight(npc, moon)
        fight.movedAt = clock()
        fights[npc] = fight
        mark(fight)
    }

    public fun end(fight: Fight) {
        fight.over = true
        fights.remove(fight.npc)
        fight.marker?.let { if (it.isSlotAssigned) runCatching { npcRepo.del(it, Int.MAX_VALUE) } }
        fight.marker = null
        for (player in fight.fighters.keys.toList()) leaveFight(fight, player)
        if (fight.moon == Moon.Blue) blue.end(fight)
        if (fight.moon == Moon.Eclipse) eclipse.end(fight)
        if (fight.moon == Moon.Blood) blood.end(fight)
        if (fight.npc.isSlotAssigned) BossAttackLimits.limit(fight.npc, null)
    }

    /** The glyph's marker (the threat circle npc) on the imbued sigil. */
    private fun mark(fight: Fight) {
        fight.marker?.let { if (it.isSlotAssigned) runCatching { npcRepo.del(it, Int.MAX_VALUE) } }
        val marker = Npc(npcTypes[MoonNpcs.glyph], glyph(fight))
        npcRepo.add(marker, Int.MAX_VALUE)
        marker.noneMode()
        fight.marker = marker
    }

    /** The south-west tile of [fight]'s imbued sigil (each sigil is 2x2). */
    public fun glyph(fight: Fight): CoordGrid = glyphTile(fight.moon, fight.focus)

    public fun onGlyph(fight: Fight, coords: CoordGrid): Boolean {
        val sw = glyph(fight)
        return coords.level == sw.level && coords.x - sw.x in 0 until GLYPH_SIZE && coords.z - sw.z in 0 until GLYPH_SIZE
    }

    public fun fighter(fight: Fight, player: Player): Fighter = fight.fighters.getOrPut(player) { Fighter() }

    /** A `lands_if = "moon_glyph"` hit, as it lands: only on the glyph; the curse of each hit that got through. */
    private fun landing(event: BossHitLandsEvent) {
        val fight = fights[event.npc] ?: return event.answer(false)
        val player = event.target
        val lands = !fight.special && onGlyph(fight, player.coords)
        event.answer(lands)
        if (lands && event.accurate) curse(fight, player, CHAIN_CURSE[event.index])
        if (lands && event.accurate && fight.moon == Moon.Blood) blood.chainHit(fight, event)
        // The last of her three: one standard attack done (two of them move the glyph; six, her special).
        if (event.index == CHAIN_CURSE.lastIndex) attacked(fight)
    }

    private fun attacked(fight: Fight) {
        fight.attacks++
        fight.allAttacks++
        if (fight.attacks >= SPECIAL_AFTER) {
            fight.attacks = 0
            rotate(fight)
            special(fight)
        } else if (fight.attacks % ROTATE_AFTER == 0) {
            rotate(fight)
        }
    }

    /** The glyph moves one sigil clockwise. */
    public fun rotate(fight: Fight) {
        fight.focus = (fight.focus + 1) % SIGILS
        fight.movedAt = clock()
        mark(fight)
    }

    /** Her special now (tests: without six attacks first). */
    public fun special(fight: Fight) {
        fight.special = true
        BossAttackLimits.limit(fight.npc, emptySet())
        // Held: with no attack of hers allowed, the plain melee of her npc would still swing (with her reach). A few ticks
        // at a time, renewed each tick while the special runs ([tick]); her retaliation waits for its end (startup).
        hold(fight)
        val full = fight.fullMoonNext
        fight.fullMoonNext = !full
        when (fight.moon) {
            Moon.Blue -> blue.start(fight, full)
            Moon.Eclipse -> eclipse.start(fight, full)
            Moon.Blood -> blood.start(fight, full)
        }
    }

    /** Her special is over: the glyph moves on, and she attacks again. */
    public fun specialDone(fight: Fight) {
        if (fight.over) return
        fight.special = false
        fight.glyphInSpecial = false
        rotate(fight)
        BossAttackLimits.limit(fight.npc, null)
        fight.npc.actionDelay = clock() + 1
    }

    /** Her attack delay a few ticks on, never shortened (a finite hold: no clock sum can overflow). */
    private fun hold(fight: Fight) {
        fight.npc.actionDelay = maxOf(fight.npc.actionDelay, clock() + HOLD_TICKS)
    }

    /** Adds [stacks] to [player]'s curse (never above [CURSE_MAX]); each Moon's effect of it. */
    public fun curse(fight: Fight, player: Player, stacks: Int) {
        val fighter = fighter(fight, player)
        val before = fighter.curse
        fighter.curse = (before + stacks).coerceAtMost(CURSE_MAX)
        if (fight.moon == Moon.Blue) blue.cursed(fight, player, fighter, before)
    }

    private fun tick() {
        val now = clock()
        moveOn(now)
        for (fight in fights.values.toList()) {
            if (!fight.npc.isSlotAssigned || fight.npc.hitpoints <= 0) continue
            if (fight.special) hold(fight)
            val inside = inside(fight)
            for (player in fight.fighters.keys.toList()) if (player !in inside) leaveFight(fight, player)
            for (player in inside) fighter(fight, player)
            for ((player, fighter) in fight.fighters) {
                if (now % CURSE_DECAY_TICKS == 0 && fighter.curse > 0) fighter.curse = (fighter.curse - CURSE_DECAY).coerceAtLeast(0)
                burn(fight, player, fighter, now)
            }
            if (fight.moon == Moon.Blue) blue.tick(fight, now)
            if (fight.moon == Moon.Eclipse) eclipse.tick(fight, now)
            if (fight.moon == Moon.Blood) blood.tick(fight, now)
        }
    }

    /**
     * Off the glyph outside her specials: 1, doubling each tick to 16, and a stack of the curse. It runs from entry
     * (her spawn), also before anyone attacks: our choice, the Wiki is silent (she attacks on entry all the same).
     */
    private fun burn(fight: Fight, player: Player, fighter: Fighter, now: Int) {
        if ((fight.special && !fight.glyphInSpecial) || player.hitpoints <= 0) return
        if (onGlyph(fight, player.coords)) {
            fighter.burn = BURN_FIRST
            return
        }
        if (now - fight.movedAt < GRACE_TICKS) return
        player.queueHit(fight.npc, 1, HitType.Typeless, fighter.burn)
        fighter.burn = (fighter.burn * 2).coerceAtMost(BURN_MAX)
        curse(fight, player, 1)
    }

    /** Players alive in [fight]'s chamber. */
    public fun inside(fight: Fight): List<Player> {
        val spec = specs.getValue(fight.moon)
        return players.filter { it.isSlotAssigned && it.hitpoints > 0 && spec.contains(it.coords) }
    }

    /** [player] is out of [fight]: their curse and the Moon's own state of theirs go. */
    private fun leaveFight(fight: Fight, player: Player) {
        fight.fighters.remove(player) ?: return
        if (fight.moon == Moon.Blue) blue.left(fight, player)
        if (fight.moon == Moon.Eclipse) eclipse.left(fight, player)
        if (fight.moon == Moon.Blood) blood.left(fight, player)
    }

    private fun leave(player: Player) {
        for (fight in fights.values.toList()) leaveFight(fight, player)
    }

    /* The kill */

    /**
     * [hero] subdued [fight]'s Moon: it is theirs to claim at the Lunar Chest, alive or dying with her (a joint death is
     * a win). Every curse goes; a living hero in her chamber stands in the next campsite after [LEAVE_TICKS].
     */
    private fun killed(fight: Fight, hero: Player) {
        VarPlayerIntMapSetter.set(hero, fight.moon.subdued(MoonVarBits), 1)
        end(fight)
        leaving += Leaving(hero, fight.moon, clock() + LEAVE_TICKS, camp(hero, fight.moon))
    }

    /** A kill's hero, to stand in [camp] at [at] if still in the chamber then (a kill's leaving outlives its fight). */
    private class Leaving(val player: Player, val moon: Moon, val at: Int, val camp: CoordGrid)

    private val leaving = ArrayList<Leaving>()

    private fun moveOn(now: Int) {
        val due = leaving.filter { it.at <= now }
        leaving.removeAll(due)
        for (l in due) {
            val player = l.player
            if (!player.isSlotAssigned || player.hitpoints <= 0 || !specs.getValue(l.moon).contains(player.coords)) continue
            player.clearInteraction()
            PathingEntityCommon.telejump(player, collision, l.camp)
        }
    }

    /** The campsite a kill of [moon] leads to: Wiki "Moons of Peril": the next one along. */
    public fun camp(player: Player, moon: Moon): CoordGrid {
        val bloodDone = player.vars[MoonVarBits.blood_subdued] != 0
        val blueDone = player.vars[MoonVarBits.blue_subdued] != 0
        return when (moon) {
            Moon.Blue -> if (bloodDone) STREAMBOUND_CAMP else ANCIENT_PRISON_CAMP
            Moon.Blood -> if (blueDone) ANCIENT_PRISON_CAMP else EARTHBOUND_CAMP
            Moon.Eclipse -> if (bloodDone) STREAMBOUND_CAMP else EARTHBOUND_CAMP
        }
    }

    private fun clock(): Int = mapClock.cycle

    public fun fightOf(npc: Npc): Fight? = fights[npc]

    /* The Blue Moon's specials, for tests. */

    /** The ice blocks of her running Weapon Freeze, and the one on the glyph. */
    public fun iceBlocks(fight: Fight): Pair<List<Npc>, Npc?> = blue.specialOf(fight)?.let { it.blocks.toList() to it.theirs } ?: (emptyList<Npc>() to null)

    /** [player]'s punches on the glyph's block in her running Weapon Freeze, and whether it broke (null: not in it). */
    public fun freezeOf(fight: Fight, player: Player): Pair<Int, Boolean>? =
        blue.specialOf(fight)?.frozen?.get(player)?.let { it.punches to it.broken }

    /** The heals of her running Frost Storm so far (null: none running). */
    public fun stormHeals(fight: Fight): Int? = blue.specialOf(fight)?.takeIf { !it.full }?.heals

    /** The storms of her running Frost Storm. */
    public fun storms(fight: Fight): List<Npc> = blue.specialOf(fight)?.storms?.map { it.npc }.orEmpty()

    /* The Eclipse Moon's specials, for tests. */

    /** The shield of her running Searing Rays (null: none running). */
    public fun shieldOf(fight: Fight): Npc? = eclipse.specialOf(fight)?.takeIf { !it.full }?.shield

    /** The clones of her running Clones still to attack. */
    public fun clonesOf(fight: Fight): List<Npc> = eclipse.specialOf(fight)?.clones?.map { it.npc }.orEmpty()

    /* The Blood Moon's specials, for tests. */

    /** The tiles of her running Blood Rain where blood is falling or a pool lies. */
    public fun bloodPools(fight: Fight): Set<CoordGrid> =
        blood.specialOf(fight)?.takeIf { it.full }?.let { it.falling.keys + it.pools.keys }.orEmpty()

    /** The jaguars of her running Blood Jaguar. */
    public fun jaguarsOf(fight: Fight): List<Npc> = blood.specialOf(fight)?.jaguars?.map { it.npc }.orEmpty()

    /** Her running special's age at its last tick (null: none running). */
    public fun bloodAge(fight: Fight): Int? = blood.specialOf(fight)?.lastAge

    /** Her Blood Jaguar at [age]: its pools are up, and its jaguars attack. */
    public fun jaguarPoolsUp(age: Int): Boolean = blood.poolsUp(age)

    public fun jaguarCleaves(age: Int): Boolean = blood.cleavesAt(age)

    /** Her running Blood Jaguar's pool sets and attacks so far, and what [player] restored (null: none running). */
    public fun jaguarCounts(fight: Fight, player: Player): Triple<Int, Int, Int>? =
        blood.specialOf(fight)?.takeIf { !it.full }?.let { Triple(it.poolSets, it.cleaves, it.restored[player] ?: 0) }

    /** The fight whose chamber [player] stands in. */
    public fun fightOf(player: Player): Fight? = fights.values.firstOrNull { specs.getValue(it.moon).contains(player.coords) }

    public companion object {
        public const val GLYPH_HOOK: String = "moon_glyph"
        public const val UNBUILT_MESSAGE: String = "The statue does not respond."
        public const val START_FOCUS: Int = 1
        public const val SIGILS: Int = 8
        public const val FULL_MOON: Int = 4
        public const val NEW_MOON: Int = 0
        public const val GLYPH_SIZE: Int = 2
        /** Each Moon's npc is a 5x5. */
        public const val MOON_SIZE: Int = 5
        public const val ROTATE_AFTER: Int = 2
        public const val SPECIAL_AFTER: Int = 6
        public const val GRACE_TICKS: Int = 3
        public const val BURN_FIRST: Int = 1
        public const val BURN_MAX: Int = 16
        public val CHAIN_CURSE: List<Int> = listOf(1, 2, 5)
        public const val CURSE_MAX: Int = 127
        public const val CURSE_DECAY: Int = 2
        public const val CURSE_DECAY_TICKS: Int = 5
        /** Estimate (the Wiki gives no number): the ticks from her kill until the player stands in the next camp. */
        public const val LEAVE_TICKS: Int = 7
        /** Her hold in a special, renewed each tick. */
        public const val HOLD_TICKS: Int = 2

        /** South-west tile of each 2x2 sigil from the Moon's south-west tile, new moon first, clockwise (estimate). */
        public val GLYPH_OFFSETS: List<Pair<Int, Int>> = listOf(3 to -2, 0 to -2, -2 to 0, -2 to 3, 0 to 5, 3 to 5, 5 to 3, 5 to 0)

        /** Estimates: a walkable tile by each campsite's cooking stove (the Wiki names the caverns, not the tiles). */
        public val ANCIENT_PRISON_CAMP: CoordGrid = CoordGrid(1351, 9582, 0)
        public val STREAMBOUND_CAMP: CoordGrid = CoordGrid(1512, 9692, 0)
        public val EARTHBOUND_CAMP: CoordGrid = CoordGrid(1376, 9709, 0)

        public fun glyphTile(moon: Moon, focus: Int): CoordGrid {
            val (dx, dz) = GLYPH_OFFSETS[focus]
            return moon.southWest.translate(dx, dz)
        }

        /** The running script (tests). */
        public var live: MoonsOfPerilScript? = null
            internal set
    }
}

/**
 * The three Moons; [built] = her fight is here (the others' statues say [MoonsOfPerilScript.UNBUILT_MESSAGE]).
 * [southWest]: her 5x5's south-west tile (her spec's spawn); the others' come with their items.
 */
public enum class Moon(public val key: String, public val label: String, private val sw: CoordGrid?) {
    Blood("blood_moon", "Blood Moon", CoordGrid(1390, 9630, 0)),
    Blue("blue_moon", "Blue Moon", CoordGrid(1438, 9678, 0)),
    Eclipse("eclipse_moon", "Eclipse Moon", CoordGrid(1486, 9630, 0));

    public val built: Boolean
        get() = sw != null

    public val southWest: CoordGrid
        get() = checkNotNull(sw) { "the $label isn't built" }

    /** Her kill count's name (her spec's `kc_key`, the collection log's). */
    public val kcName: String
        get() = label.lowercase()

    internal fun statue(locs: MoonLocs) =
        when (this) {
            Blood -> locs.statue_blood
            Blue -> locs.statue_blue
            Eclipse -> locs.statue_eclipse
        }

    internal fun npc(npcs: MoonNpcs) =
        when (this) {
            Blue -> npcs.blue
            Eclipse -> npcs.eclipse
            Blood -> npcs.blood
        }

    internal fun subdued(varbits: MoonVarBits) =
        when (this) {
            Blood -> varbits.blood_subdued
            Blue -> varbits.blue_subdued
            Eclipse -> varbits.eclipse_subdued
        }
}

internal object MoonNpcs : NpcReferences() {
    val blue = find("pmoon_boss_blue_moon")
    /** Eyatlalli's glyph on the imbued sigil (2x2). */
    val glyph = find("pmoon_boss_threat_circle")
    val ice_blocks = listOf(find("pmoon_boss_icicle_1"), find("pmoon_boss_icicle_2"), find("pmoon_boss_icicle_3"))
    val storm = find("pmoon_boss_winter_storm")
    val eclipse = find("pmoon_boss_eclipse_moon")
    /** Her Clones' clones and her Searing Rays' shield. */
    val eclipse_clone = find("pmoon_boss_eclipse_clone")
    val eclipse_shield = find("pmoon_boss_eclipse_moon_shield")
    val blood = find("pmoon_boss_blood_moon")
    /** Her Blood Jaguar's jaguars. */
    val jaguar = find("pmoon_boss_jaguar")
}

/**
 * The Moons stand on their spawn: the glyph's tiles are fixed from it. Not wandering ([NpcWanderRules.holdInPlace]) isn't
 * enough: with a player under her 5x5 she stepped away from them, and most glyph tiles then can't reach her in melee.
 */
internal object MoonNpcEditor : NpcEditor() {
    init {
        for (moon in listOf(MoonNpcs.blue, MoonNpcs.eclipse, MoonNpcs.blood, MoonNpcs.jaguar)) {
            edit(moon) {
                wanderRange = 0
                moveRestrict = nomove
            }
        }
    }
}

internal object MoonLocs : LocReferences() {
    val statue_blood = find("pmoon_entry_statue_blood")
    val statue_blue = find("pmoon_entry_statue_blue")
    val statue_eclipse = find("pmoon_entry_statue_eclipse")
    val brazier_unlit = find("pmoon_boss_brazier_unlit")
    val chest = find("chest_sun01_default01")
    val chest_open = find("chest_sun01_open01")
    /** The Blood Moon's falling blood and its pools. */
    val blood_rain = find("pmoon_boss_blood_rain")
    val blood_pool = find("pmoon_boss_blood_pool")
}

internal object MoonVarBits : VarBitReferences() {
    /** The game's own: 1 from a Moon's kill until the Lunar Chest pays it. */
    val blood_subdued = find("pmoon_boss_blood_dead")
    val blue_subdued = find("pmoon_boss_blue_dead")
    val eclipse_subdued = find("pmoon_boss_eclipse_dead")
    /** The Blue Moon's braziers' multilocs: 0 lit, 1 out (per player). */
    val brazier_left = find("pmoon_boss_blue_brazier_lit_left")
    val brazier_right = find("pmoon_boss_blue_brazier_lit_right")
}

/**
 * The Lunar Chest (Claim) in the Moons of Peril's camp. Wiki "Lunar Chest":
 * - It pays for the Moons subdued since the last claim, and only for them; each Moon's mark clears first, so nothing
 *   pays twice.
 * - "Each Moon defeated grants a 1/56 chance at receiving a unique from the respective Moon's set". The piece: one the
 *   player hasn't had yet, if any ("duplicate protection": the collection log's counts say which), else any of the set.
 * - Without a unique: the standard table, rolled once for one Moon, three times for two, six for all three.
 * - "all Moons must be defeated once in order to unlock the chest for the first time": until each Moon has a kill in the
 *   collection log it pays nothing, and the marks stay for the claim that opens it.
 * The boss drop multiplier (default 1x) claims that many times, as the Gauntlet's chest does.
 */
public class LunarChestScript
@Inject
constructor(
    private val random: GameRandom,
    private val objRepo: ObjRepository,
    private val objTypes: ObjTypeList,
    private val locTypes: LocTypeList,
) : PluginScript() {
    override fun ScriptContext.startup() {
        bindClaim(MoonLocs.chest)
        bindClaim(MoonLocs.chest_open)
    }

    private fun ScriptContext.bindClaim(loc: LocType) {
        when (locTypes[loc].op.indexOfFirst { it.equals(CLAIM, ignoreCase = true) } + 1) {
            1 -> onOpLoc1(loc) { claim() }
            2 -> onOpLoc2(loc) { claim() }
            3 -> onOpLoc3(loc) { claim() }
            else -> error("${loc.internalName} has no $CLAIM")
        }
    }

    private fun ProtectedAccess.claim() {
        val moons = Moon.entries.filter { player.vars[it.subdued(MoonVarBits)] != 0 }
        if (moons.isEmpty()) {
            mes(EMPTY_MESSAGE)
            return
        }
        // Locked until each Moon is subdued once (a kill in the collection log); the marks wait for it.
        if (Moon.entries.any { (player.collectionLog.kills[it.kcName] ?: 0) == 0 }) {
            mes(LOCKED_MESSAGE)
            return
        }
        // The marks go first: nothing below can pay twice.
        for (moon in moons) VarPlayerIntMapSetter.set(player, moon.subdued(MoonVarBits), 0)
        val times = player.bossDropMultiplier.coerceAtLeast(1)
        for ((obj, count) in (1..times).flatMap { roll(player, moons) }) invAddOrDropLogged(objRepo, obj, count)
    }

    /** What one claim pays [player] for [moons]. */
    public fun roll(player: Player, moons: List<Moon>): List<Pair<ObjType, Int>> {
        val uniques = moons.mapNotNull { moon -> if (random.of(UNIQUE_ODDS) == 0) piece(player, moon) else null }
        if (uniques.isNotEmpty()) return uniques.map { it to 1 }
        val out = ArrayList<Pair<ObjType, Int>>()
        repeat(STANDARD_ROLLS.getValue(moons.size)) {
            val row = pickRow()
            val type = if (row.noted) objTypes.cert(objTypes[row.obj]) else row.obj
            out += type to random.of(row.min..row.max)
        }
        return out
    }

    /** One piece of [moon]'s set: one [player] hasn't had, else any. */
    private fun piece(player: Player, moon: Moon): ObjType {
        val set = LunarLoot.sets.getValue(moon)
        val missing = set.filter { (player.collectionLog.obtained[it.id] ?: 0) == 0 }
        val from = missing.ifEmpty { set }
        return from[random.of(from.size)]
    }

    private fun pickRow(): LunarLoot.Row {
        var roll = random.of(LunarLoot.TOTAL_WEIGHT)
        for (row in LunarLoot.standard) {
            if (roll < row.weight) return row
            roll -= row.weight
        }
        return LunarLoot.standard.last()
    }

    public companion object {
        public const val CLAIM: String = "Claim"
        public const val UNIQUE_ODDS: Int = 56
        /** Standard rolls by the number of Moons claimed. */
        public val STANDARD_ROLLS: Map<Int, Int> = mapOf(1 to 1, 2 to 3, 3 to 6)
        /** Authored (the Wiki gives no line). */
        public const val EMPTY_MESSAGE: String = "The chest is empty. Subdue a Moon first."
        /** Authored (the Wiki gives no line). */
        public const val LOCKED_MESSAGE: String = "The chest won't open until all three Moons have been subdued."
    }
}

/** The Lunar Chest's loot (Wiki "Lunar Chest"). */
internal object LunarLoot {
    class Row(val obj: ObjType, val min: Int, val max: Int, val weight: Int, val noted: Boolean = false)

    val sets: Map<Moon, List<ObjType>> by lazy {
        mapOf(
            Moon.Blood to listOf(LunarObjs.dual_macuahuitl, LunarObjs.blood_helm, LunarObjs.blood_chest, LunarObjs.blood_legs),
            Moon.Blue to listOf(LunarObjs.frost_spear, LunarObjs.blue_helm, LunarObjs.blue_chest, LunarObjs.blue_legs),
            Moon.Eclipse to listOf(LunarObjs.atlatl, LunarObjs.eclipse_helm, LunarObjs.eclipse_chest, LunarObjs.eclipse_legs),
        )
    }

    /** The standard table: weights out of 30. */
    val standard: List<Row> by lazy {
        listOf(
            Row(LunarObjs.atlatl_dart, 72, 120, 5),
            Row(LunarObjs.blessed_bone_shard, 160, 179, 2),
            Row(LunarObjs.babywyrm_bones, 42, 54, 1, noted = true),
            Row(LunarObjs.sun_kissed_bones, 6, 12, 3, noted = true),
            Row(LunarObjs.swamp_tar, 79, 119, 4),
            Row(LunarObjs.water_orb, 30, 45, 2, noted = true),
            Row(LunarObjs.supercompost, 6, 12, 3, noted = true),
            Row(LunarObjs.soft_clay, 15, 25, 3, noted = true),
            Row(LunarObjs.harralander, 12, 18, 3, noted = true),
            Row(LunarObjs.irit, 12, 18, 1, noted = true),
            Row(LunarObjs.maple_seed, 1, 2, 2),
            Row(LunarObjs.yew_seed, 1, 1, 1),
        )
    }

    const val TOTAL_WEIGHT = 30
}

internal object LunarObjs : ObjReferences() {
    val frost_spear = find("frostmoon_spear")
    val blue_helm = find("frost_moon_helm")
    val blue_chest = find("frost_moon_chestplate")
    val blue_legs = find("frost_moon_tassets")
    val atlatl = find("eclipse_atlatl")
    val eclipse_helm = find("eclipse_moon_helm")
    val eclipse_chest = find("eclipse_moon_chestplate")
    val eclipse_legs = find("eclipse_moon_tassets")
    val dual_macuahuitl = find("dual_macuahuitl")
    val blood_helm = find("blood_moon_helm")
    val blood_chest = find("blood_moon_chestplate")
    val blood_legs = find("blood_moon_tassets")

    val atlatl_dart = find("atlatl_dart")
    val blessed_bone_shard = find("blessed_bone_shard")
    val babywyrm_bones = find("babywyrm_bones")
    val sun_kissed_bones = find("sun_kissed_bone")
    val swamp_tar = find("swamp_tar")
    val water_orb = find("water_orb")
    val supercompost = find("bucket_supercompost")
    val soft_clay = find("softclay")
    val harralander = find("unidentified_harralander")
    val irit = find("unidentified_irit")
    val maple_seed = find("maple_seed")
    val yew_seed = find("yew_seed")
}
