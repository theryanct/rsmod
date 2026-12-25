package org.rsmod.content.bosses.moons

import jakarta.inject.Inject
import java.util.IdentityHashMap
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.player.worn.WornUnequipOp
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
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
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Moons of Peril's fight, shared by the three Moons (specs/blue_moon.toml runs the Blue Moon's stats, her three
 * hits, her chamber's way in and her drops-free death). Wiki "Moons of Peril", "Moons of Peril/Strategies":
 * - Eyatlalli's glyph: "Surrounding the Moon are eight sigils ... the player should stand on the sigil that is imbued, or
 *   they will take rapid damage; this initially starts at 1 damage per tick, but will quickly double up to 16 damage per
 *   tick while also applying a stack of the curse". "The sigil will rotate clockwise after the Moon makes two standard
 *   attacks; upon hitting a full or new moon, the Moon will initiate a special attack. During a special attack, the
 *   player is generally allowed to stand anywhere in the arena." Her hits only reach a player on it (lands_if).
 * - The curse: "Each standard attack in the 3-hit cycle applies 1, 2, and 5 stacks ... maxes out at 127 and slowly
 *   degrades by 2 every 5 ticks ... disappears fully after defeating a Moon of Peril." What it does is each Moon's.
 * - After six standard attacks a special (the Blue Moon's: [BlueMoonSpecials]).
 * - The kill: the Moon is subdued; the player stands in the next campsite and may claim the Lunar Chest
 *   ([LunarChestScript]). A player who dies as she dies has subdued her all the same.
 * - The glyph's damage stops at the kill, on leaving her chamber, at logout and at death.
 * Not built: the Blood and Eclipse Moons (their statues say so); the Moons' self-damage (rsmod-backlog#1554); each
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
        /** A special is running: the glyph doesn't hurt and she doesn't attack. */
        public var special: Boolean = false
        /** Her next special is her full moon's (else her new moon's). */
        public var fullMoonNext: Boolean = true
        public val fighters: MutableMap<Player, Fighter> = IdentityHashMap()
        internal var marker: Npc? = null
        public var over: Boolean = false
    }

    private val fights = IdentityHashMap<Npc, Fight>()
    private lateinit var blue: BlueMoonSpecials
    private lateinit var specs: Map<Moon, BossSpec>

    override fun ScriptContext.startup() {
        specs = Moon.entries.filter { it.built }.associateWith { BossSpecLoader.load(it.key) }
        blue =
            BlueMoonSpecials(
                this@MoonsOfPerilScript, random, npcRepo, npcTypes, collision, mapClock, players, unequipOp, worldRepo,
                specs.getValue(Moon.Blue),
            )
        for (moon in Moon.entries) {
            if (!moon.built) {
                onOpLoc1(moon.statue(MoonLocs)) { mes(UNBUILT_MESSAGE) }
                continue
            }
            NpcWanderRules.holdInPlace(moon.npc(MoonNpcs).id)
            BossArenas.onSpawn(moon.key) { npc -> start(npc, moon) }
            BossArenas.onReset(moon.key) { for (fight in fights.values.filter { it.moon == moon }) end(fight) }
        }
        onEvent<BossHitLandsEvent> { if (name == GLYPH_HOOK) landing(this) }
        onEvent<GameLifecycle.StartCycle> { tick() }
        onEvent<NpcKilledEvent> { fights[npc]?.let { killed(it, hero) } }
        onPlayerLogout { leave(player) }
        with(blue) { bind() }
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
        val full = fight.fullMoonNext
        fight.fullMoonNext = !full
        when (fight.moon) {
            Moon.Blue -> blue.start(fight, full)
            else -> specialDone(fight)
        }
    }

    /** Her special is over: the glyph moves on, and she attacks again. */
    public fun specialDone(fight: Fight) {
        if (fight.over) return
        fight.special = false
        rotate(fight)
        BossAttackLimits.limit(fight.npc, null)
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
            val inside = inside(fight)
            for (player in fight.fighters.keys.toList()) if (player !in inside) leaveFight(fight, player)
            for (player in inside) fighter(fight, player)
            for ((player, fighter) in fight.fighters) {
                if (now % CURSE_DECAY_TICKS == 0 && fighter.curse > 0) fighter.curse = (fighter.curse - CURSE_DECAY).coerceAtLeast(0)
                burn(fight, player, fighter, now)
            }
            if (fight.moon == Moon.Blue) blue.tick(fight, now)
        }
    }

    /** Off the glyph outside her specials: 1, doubling each tick to 16, and a stack of the curse. */
    private fun burn(fight: Fight, player: Player, fighter: Fighter, now: Int) {
        if (fight.special || player.hitpoints <= 0) return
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
        return when (moon) {
            Moon.Blue -> if (bloodDone) STREAMBOUND_CAMP else ANCIENT_PRISON_CAMP
            Moon.Blood -> ANCIENT_PRISON_CAMP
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
        public const val ROTATE_AFTER: Int = 2
        public const val SPECIAL_AFTER: Int = 6
        public const val GRACE_TICKS: Int = 3
        public const val BURN_FIRST: Int = 1
        public const val BURN_MAX: Int = 16
        public val CHAIN_CURSE: List<Int> = listOf(1, 2, 5)
        public const val CURSE_MAX: Int = 127
        public const val CURSE_DECAY: Int = 2
        public const val CURSE_DECAY_TICKS: Int = 5
        public const val LEAVE_TICKS: Int = 7

        /** South-west tile of each 2x2 sigil from the Moon's south-west tile, new moon first, clockwise (estimate). */
        public val GLYPH_OFFSETS: List<Pair<Int, Int>> = listOf(3 to -2, 0 to -2, -2 to 0, -2 to 3, 0 to 5, 3 to 5, 5 to 3, 5 to 0)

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
    Blood("blood_moon", "Blood Moon", null),
    Blue("blue_moon", "Blue Moon", CoordGrid(1438, 9678, 0)),
    Eclipse("eclipse_moon", "Eclipse Moon", null);

    public val built: Boolean
        get() = sw != null

    public val southWest: CoordGrid
        get() = checkNotNull(sw) { "the $label isn't built" }

    internal fun statue(locs: MoonLocs) =
        when (this) {
            Blood -> locs.statue_blood
            Blue -> locs.statue_blue
            Eclipse -> locs.statue_eclipse
        }

    /** Her npc (the others' come with their items). */
    internal fun npc(npcs: MoonNpcs) =
        when (this) {
            Blue -> npcs.blue
            Blood, Eclipse -> error("the $label isn't built")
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
}

internal object MoonLocs : LocReferences() {
    val statue_blood = find("pmoon_entry_statue_blood")
    val statue_blue = find("pmoon_entry_statue_blue")
    val statue_eclipse = find("pmoon_entry_statue_eclipse")
    val brazier_unlit = find("pmoon_boss_brazier_unlit")
    val chest = find("chest_sun01_default01")
    val chest_open = find("chest_sun01_open01")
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
