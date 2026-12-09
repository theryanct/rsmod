package org.rsmod.content.skills.mining.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.invAddGathered
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.features.invFullForGathering
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.miningLvl
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onGameStartup
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.stats.levelmod.InvisibleLevels
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.skills.mining.scripts.Mining.Companion.gemPreRoll
import org.rsmod.content.skills.mining.scripts.Mining.Companion.pickaxeAnim
import org.rsmod.content.skills.mining.scripts.Mining.Companion.pickaxeRollTicks
import org.rsmod.game.MapClock
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Shooting Stars (OSRS Wiki "Shooting Stars", "Crashed star", "Stardust"). Everything comes from
 * two generated data files ([StarData]; tools/skills/shooting_stars_to_tsv.py):
 * - stars.tsv: per size 1-9 the crashed star loc, Mining level, landing weight, xp per stardust,
 *   success chart and layer time; plus the landing cadence.
 * - star_sites.tsv: the Wiki's 82 landing sites.
 *
 * Engine:
 * - A world queue lands a star every 90 +/- 15 minutes (the first 20-50 minutes after boot) at a
 *   random site (never the previous one) and of a random size by the Wiki landing chances. Only
 *   one star exists per world: a new landing deletes the old star.
 * - The star (a 2x2 loc) goes on the first clear 2x2 footprint nearest the Wiki pin, by the real
 *   map collision, with a walkable tile beside it.
 * - Mine: like rocks (pickaxe interval, gem pre-roll, success chart), needs the layer's Mining
 *   level; each success gives one stardust and the size's xp.
 * - Layers last a fixed time of mining (Wiki: 7 minutes, counted only while someone mines it, no
 *   faster with more miners). The count is world state, ticked at most once per game tick however
 *   many players mine. A spent layer turns the loc into the next size down; size 1 disintegrates.
 * - Prospect: the size, its level and the layer's progress.
 * - The next landing (site, size, time) is planned when the previous one lands, so a POH
 *   telescope (stars.tsv telescope rows: Wiki accuracy 24/9/2 minutes) can show its region and a
 *   time window ahead of it.
 * - Star landing alerts ([Feature.StarLandingAlerts], a server QoL toggle): a landing messages
 *   every player with the toggle on, naming the region only.
 * [ShootingStarsHooks] lets tests land a star deterministically and read the plan.
 */
class ShootingStars
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val xpMods: XpModifiers,
    private val invisibleLvls: InvisibleLevels,
    private val mapClock: MapClock,
    private val collision: CollisionFlagMap,
    private val worldQueues: WorldQueueList,
    private val random: GameRandom,
    private val playerList: PlayerList,
) : PluginScript() {
    /** The world's one crashed star (null when none has landed or the last one disintegrated). */
    private class Star(val site: StarData.Site, val coords: CoordGrid, var size: Int, var layerTicks: Int) {
        /** The map clock the layer was last worked on (one count per tick, however many miners). */
        var lastWorked = -1
    }

    /** The next landing, chosen ahead of time (what a telescope sees). */
    private class Plan(val site: StarData.Site, val size: Int, val cycle: Int, val windowSeed: Int)

    private var star: Star? = null
    private var lastSite: StarData.Site? = null
    private var scheduled = false
    private var plan: Plan? = null
    /** The map clock of the last landing (-1: none yet). */
    private var lastLanding = -1

    override fun ScriptContext.startup() {
        for (row in StarData.sizes) {
            val type = StarLocs.bySize.getValue(row.size)
            if (!isLocOpBound(type, 1)) onOpLoc1(type) { mine(it.loc) }
            if (!isLocOpBound(type, 2)) onOpLoc2(type) { prospect(it.loc) }
        }
        for (scope in StarData.telescopes) {
            val type = StarLocs.telescopes.getValue(scope.loc)
            if (!isLocOpBound(type, 1)) onOpLoc1(type) { observe(scope) }
        }
        onGameStartup { schedule() }
        onPlayerLogin { schedule() }
        ShootingStarsHooks.lander = { site, size, ticks -> land(StarData.site(site), size, ticks) }
        ShootingStarsHooks.sizeReader = { star?.size ?: 0 }
        ShootingStarsHooks.coordsReader = { star?.coords }
        ShootingStarsHooks.planner = { site, size, inTicks ->
            val at = StarData.site(site)
            plan = Plan(at, size, mapClock.cycle + inTicks, random.of(0, Int.MAX_VALUE - 1))
        }
        ShootingStarsHooks.planReader = { plan?.let { ShootingStarsHooks.Planned(it.site.name, it.site.region, it.size, it.cycle - mapClock.cycle) } }
    }

    /* Landing */

    private fun schedule() {
        if (scheduled) return
        scheduled = true
        val cadence = StarData.cadence
        // A plan set before the clock starts (tests: ShootingStarsHooks.plan) is kept.
        if (plan == null) planNext(random.of(cadence.firstMin, cadence.firstMax))
        worldQueues.add(CHECK_TICKS) { tick() }
    }

    private fun tick() {
        worldQueues.add(CHECK_TICKS) { tick() }
        val next = plan ?: return
        if (mapClock.cycle < next.cycle) return
        val cadence = StarData.cadence
        planNext(cadence.interval + random.of(-cadence.variance, cadence.variance))
        landPlanned(next)
    }

    /** Picks the next landing [inTicks] from now (the site never the last one, Wiki). */
    private fun planNext(inTicks: Int) {
        // Wiki: "A star will not land in the same spot twice in a row."
        val sites = StarData.sites.filter { it != lastSite && it != plan?.site }
        plan = Plan(random.pick(sites), rollSize(), mapClock.cycle + inTicks, random.of(0, Int.MAX_VALUE - 1))
    }

    private fun landPlanned(next: Plan) {
        if (land(next.site, next.size, null) != null) return
        // A site with no clear footprint (e.g. its map isn't loaded): another site instead.
        val sites = StarData.sites.filter { it != lastSite && it != next.site }
        repeat(LANDING_TRIES) {
            if (land(random.pick(sites), next.size, null) != null) return
        }
    }

    private fun rollSize(): Int {
        val landing = StarData.sizes.filter { it.weight > 0 }
        var pick = random.of(1, landing.sumOf { it.weight })
        return landing.first { row -> (pick <= row.weight).also { pick -= row.weight } }.size
    }

    /** Lands a [size] star at [site] (deleting the world's current star); null if nothing near is clear. */
    private fun land(site: StarData.Site, size: Int, layerTicks: Int?): CoordGrid? {
        val row = StarData.size(size)
        // Wiki: a new star deletes the world's current one.
        removeStar()
        val coords = footprint(site) ?: return null
        locRepo.add(coords, StarLocs.bySize.getValue(size), PERMANENT, LocAngle.West, LocShape.CentrepieceStraight)
        star = Star(site, coords, size, layerTicks ?: row.layerTicks)
        lastSite = site
        lastLanding = mapClock.cycle
        alert(site)
        return coords
    }

    /**
     * Authored (not Wiki): the landing alert, standing in for the out-of-game star lists OSRS
     * players use. The region only (the telescope's precision), to players with the toggle on.
     */
    private fun alert(site: StarData.Site) {
        for (player in playerList) {
            if (!player.isFeatureOn(Feature.StarLandingAlerts)) continue
            // Authored (not Wiki).
            player.mes("A shooting star has just landed somewhere in ${site.region}.")
        }
    }

    private fun removeStar() {
        val current = star ?: return
        star = null
        val loc = locRepo.findExact(current.coords, StarLocs.bySize.getValue(current.size)) ?: return
        locRepo.del(loc, PERMANENT)
    }

    private fun footprint(site: StarData.Site): CoordGrid? = StarPlacement.footprint(site, collision)

    /* Mining */

    /** The current star when [loc] is it (same tile and size), else null. */
    private fun current(loc: BoundLocInfo): Star? {
        val s = star ?: return null
        if (s.coords != loc.coords || StarLocs.bySize.getValue(s.size).id != loc.id) return null
        return s
    }

    private fun ProtectedAccess.mine(loc: BoundLocInfo) {
        val s = current(loc)
        if (s == null) {
            // The star shrank under us (or a stale click): carry on with what's there now.
            val now = star
            if (now != null && now.coords == loc.coords) opLoc1(boundStar(now) ?: return)
            return
        }
        val row = StarData.size(s.size)
        // Dusuri's dialogue asks whether the player has interacted with a shooting star.
        if (vars[StarVarBits.star_mined] == 0) vars[StarVarBits.star_mined] = 1
        val pickaxe = Mining.findPickaxe(player, objTypes)
        if (pickaxe == null) {
            mes("You need a pickaxe to mine this rock.")
            mes("You do not have a pickaxe which you have the Mining level to use.")
            return
        }
        if (player.miningLvl < row.level) {
            // Authored (not Wiki): the level message wording.
            mes("You need a Mining level of at least ${row.level} to mine this layer of the star.")
            return
        }
        val dust = StarObjs.stardust
        if (invTotal(inv, dust) == 0 && invFullForGathering(objTypes, listOf(dust))) {
            // Authored (not Wiki): the full-inventory wording, as for ore rocks.
            mes("Your inventory is too full to hold any more stardust.")
            return
        }
        val pickaxeType = objTypes[pickaxe]
        if (skillAnimDelay <= mapClock) {
            skillAnimDelay = mapClock + 4
            anim(pickaxeType.pickaxeAnim)
        }
        if (actionDelay < mapClock) {
            actionDelay = mapClock + pickaxeRollTicks(pickaxeType)
            spam("You swing your pick at the rock.")
        } else if (actionDelay == mapClock) {
            if (!gemPreRoll(objTypes, objRepo) && statRandom(stats.mining, row.low, row.high, invisibleLvls)) {
                // Authored (not Wiki): the success message.
                spam("You manage to mine some stardust.")
                invAddGathered(dust)
                statAdvance(stats.mining, row.xp * xpMods.get(player, stats.mining))
            }
            actionDelay = mapClock + pickaxeRollTicks(pickaxeType)
        }
        if (workLayer(s)) {
            val next = star
            if (next == null) {
                resetAnim()
                // Authored (not Wiki): the Wiki says the star crumbles away.
                mes("The star disintegrates into dust.")
                return
            }
            opLoc1(boundStar(next) ?: return)
            return
        }
        opLoc1(loc)
    }

    /** Counts this tick against the layer (once per tick); true when the layer ran out. */
    private fun workLayer(s: Star): Boolean {
        val now = this.mapClock.cycle
        if (s.lastWorked == now) return false
        s.lastWorked = now
        if (--s.layerTicks > 0) return false
        val loc = locRepo.findExact(s.coords, StarLocs.bySize.getValue(s.size))
        if (s.size <= 1) {
            star = null
            if (loc != null) locRepo.del(loc, PERMANENT)
            return true
        }
        s.size--
        s.layerTicks = StarData.size(s.size).layerTicks
        if (loc != null) locRepo.change(loc, StarLocs.bySize.getValue(s.size), PERMANENT)
        return true
    }

    private fun boundStar(s: Star): BoundLocInfo? {
        val type = StarLocs.bySize.getValue(s.size)
        val loc = locRepo.findExact(s.coords, type) ?: return null
        return BoundLocInfo(loc, locTypes[loc])
    }

    private fun ProtectedAccess.prospect(loc: BoundLocInfo) {
        val s = current(loc) ?: return
        val row = StarData.size(s.size)
        val done = 100 * (row.layerTicks - s.layerTicks) / row.layerTicks
        // Authored (not Wiki): the prospect wording (the Wiki: prospecting shows the size and the
        // layer's progress).
        mes("This is a size-${s.size} star. A Mining level of at least ${row.level} is required to mine this layer.")
        mes("It has been mined about $done percent of the way to the next layer.")
    }

    /**
     * Wiki "Telescope space": a telescope shows the region and a time window (24 / 9 / 2 minutes
     * by tier) of the next landing; after a recent landing, nothing.
     */
    private fun ProtectedAccess.observe(scope: StarData.Telescope) {
        val now = this@ShootingStars.mapClock.cycle
        val next = plan
        if (next == null || (lastLanding >= 0 && now - lastLanding < RECENT_TICKS)) {
            mes("You look through the telescope but you don't see anything interesting.")
            return
        }
        val (from, to) = window(next.cycle - now, scope.window, next.windowSeed)
        // Authored (not Wiki): the wording of the sighting.
        mes("You see a shooting star! The star looks like it will land in ${next.site.region} in the next $from to $to minutes.")
    }

    private companion object {
        /** Authored (not Wiki): how long after a landing a telescope shows nothing (15 minutes). */
        const val RECENT_TICKS = 1500

        /**
         * A [width]-minute window holding the landing [ticksLeft] away. Where the landing sits in
         * it comes from the plan's [seed], so looking again shows the same window.
         */
        fun window(ticksLeft: Int, width: Int, seed: Int): Pair<Int, Int> {
            val minutes = maxOf(0, ticksLeft) / TICKS_PER_MINUTE
            val from = maxOf(0, minutes - seed % (width + 1))
            return from to from + width
        }

        const val TICKS_PER_MINUTE = 100
        const val PERMANENT = Int.MAX_VALUE
        /** Authored (not Wiki): how often the landing clock is checked (one minute). */
        const val CHECK_TICKS = 100
        /** Authored (not Wiki): sites tried per landing when one has no clear footprint. */
        const val LANDING_TRIES = 5
    }
}

/**
 * Test and tooling hooks for [ShootingStars] (re-registered by every boot of the script).
 */
public object ShootingStarsHooks {
    @Volatile internal var lander: ((String, Int, Int?) -> CoordGrid?)? = null
    @Volatile internal var sizeReader: (() -> Int)? = null
    @Volatile internal var coordsReader: (() -> CoordGrid?)? = null
    @Volatile internal var planner: ((String, Int, Int) -> Unit)? = null
    @Volatile internal var planReader: (() -> Planned?)? = null

    /** The next planned landing: [ticksLeft] until it lands. */
    public data class Planned(val site: String, val region: String, val size: Int, val ticksLeft: Int)

    /** Plans the next landing: a [size] star at [site] in [inTicks] ticks (replaces the plan). */
    public fun plan(site: String, size: Int, inTicks: Int) {
        val plan = checkNotNull(planner) { "ShootingStars is not loaded." }
        plan(site, size, inTicks)
    }

    /** The next planned landing, or null before the landing clock has started. */
    public fun planned(): Planned? = planReader?.invoke()

    /** The Wiki landing region of [site]. */
    public fun region(site: String): String = StarData.site(site).region

    /** The landing site names (star_sites.tsv), in file order. */
    public val sites: List<String>
        get() = StarData.sites.map { it.name }

    /**
     * Lands a [size] star at [site] now (replacing the world's star), with [layerTicks] of mining
     * left on its first layer (null: a full layer). Returns the star's south-west tile.
     */
    public fun land(site: String, size: Int, layerTicks: Int? = null): CoordGrid {
        val land = checkNotNull(lander) { "ShootingStars is not loaded." }
        return checkNotNull(land(site, size, layerTicks)) { "No clear footprint near the site: $site" }
    }

    /** The world star's size (0 = no star). */
    public fun currentSize(): Int = sizeReader?.invoke() ?: 0

    /** The world star's south-west tile, or null. */
    public fun currentCoords(): CoordGrid? = coordsReader?.invoke()

    /**
     * Where a star at [site] goes on the map [collision] (its south-west tile), or null when
     * nothing near the Wiki pin is clear.
     */
    public fun placement(site: String, collision: CollisionFlagMap): CoordGrid? =
        StarPlacement.footprint(StarData.site(site), collision)

    /** Whether [site]'s Wiki pin lies on map that [collision] has loaded. */
    public fun mapLoaded(site: String, collision: CollisionFlagMap): Boolean {
        val s = StarData.site(site)
        return collision.isZoneAllocated(s.x, s.z, s.level)
    }
}

/** Where a star goes: the clear 2x2 footprint nearest a site's Wiki pin. */
internal object StarPlacement {
    private const val STAR_SIZE = 2
    /** Authored (not Wiki): how far from the Wiki pin a clear footprint is looked for. */
    private const val SEARCH_RADIUS = 8
    private const val WALK_BLOCKERS = CollisionFlag.BLOCK_WALK or CollisionFlag.LOC
    /** Blocked, a loc, or any wall on the tile. */
    private const val FOOTPRINT_BLOCKERS = WALK_BLOCKERS or 0xFF

    /**
     * The south-west tile of the clear 2x2 footprint nearest [site]'s Wiki pin (the pin itself when
     * clear): no blocked, loc or wall flags on its four tiles, and a walkable tile beside it.
     */
    fun footprint(site: StarData.Site, collision: CollisionFlagMap): CoordGrid? {
        val candidates = ArrayList<Pair<Int, CoordGrid>>()
        for (dx in -SEARCH_RADIUS..SEARCH_RADIUS) {
            for (dz in -SEARCH_RADIUS..SEARCH_RADIUS) {
                candidates += (dx * dx + dz * dz) to CoordGrid(site.x + dx, site.z + dz, site.level)
            }
        }
        candidates.sortBy { it.first }
        return candidates.firstOrNull { (_, sw) -> clear(sw, collision) && approachable(sw, collision) }?.second
    }

    private fun clear(sw: CoordGrid, collision: CollisionFlagMap): Boolean {
        for (dx in 0 until STAR_SIZE) {
            for (dz in 0 until STAR_SIZE) {
                val f = collision[sw.x + dx, sw.z + dz, sw.level]
                if (f == CollisionFlagMap.DEFAULT_COLLISION_FLAG || f and FOOTPRINT_BLOCKERS != 0) return false
            }
        }
        return true
    }

    private fun approachable(sw: CoordGrid, collision: CollisionFlagMap): Boolean {
        for (dx in -1..STAR_SIZE) {
            for (dz in -1..STAR_SIZE) {
                if (dx in 0 until STAR_SIZE && dz in 0 until STAR_SIZE) continue
                val f = collision[sw.x + dx, sw.z + dz, sw.level]
                if (f != CollisionFlagMap.DEFAULT_COLLISION_FLAG && f and WALK_BLOCKERS == 0) return true
            }
        }
        return false
    }
}

internal object StarData {
    class Size(
        val size: Int,
        val loc: String,
        val level: Int,
        val weight: Int,
        val xp: Double,
        val low: Int,
        val high: Int,
        val layerTicks: Int,
    )

    class Site(val region: String, val name: String, val x: Int, val z: Int, val level: Int)

    class Cadence(val interval: Int, val variance: Int, val firstMin: Int, val firstMax: Int)

    /** A POH telescope loc and its Wiki accuracy (the window it shows, in minutes). */
    class Telescope(val loc: String, val window: Int)

    val telescopes: List<Telescope> by lazy {
        starRows.filter { it[0] == "telescope" }.map { Telescope(it[1], it[2].toInt()) }
    }

    private fun rows(file: String): List<List<String>> {
        val input =
            StarData::class.java.getResourceAsStream("/org/rsmod/content/skills/mining/$file")
                ?: error("Mining resource not found: $file")
        return input.bufferedReader().use { r ->
            r.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }
        }
    }

    private val starRows by lazy { rows("stars.tsv") }

    val sizes: List<Size> by lazy {
        starRows
            .filter { it[0] == "star" }
            .map { Size(it[1].toInt(), it[2], it[3].toInt(), it[4].toInt(), it[5].toDouble(), it[6].toInt(), it[7].toInt(), it[8].toInt()) }
            .sortedBy { it.size }
    }

    val cadence: Cadence by lazy {
        val c = starRows.single { it[0] == "cadence" }
        Cadence(c[1].toInt(), c[2].toInt(), c[3].toInt(), c[4].toInt())
    }

    val sites: List<Site> by lazy {
        rows("star_sites.tsv")
            .filter { it[0] == "site" }
            .map { Site(it[1], it[2], it[3].toInt(), it[4].toInt(), it[5].toInt()) }
    }

    fun size(size: Int): Size = sizes.first { it.size == size }

    fun site(name: String): Site = sites.firstOrNull { it.name == name } ?: error("Unknown star site: $name")
}

internal object StarLocs : LocReferences() {
    val bySize: Map<Int, LocType> = StarData.sizes.associate { it.size to find(it.loc) }
    val telescopes: Map<String, LocType> = StarData.telescopes.associate { it.loc to find(it.loc) }
}

internal object StarVarBits : VarBitReferences() {
    /** Set on the first Mine of a crashed star (Dusuri's "interacted with a shooting star"). */
    val star_mined = find("star_mined")
    /** Set when Dusuri offers to trade (gives him the Trade op: multinpc star_trader). */
    val star_trader_met = find("star_trader_met")
}

internal object StarObjs : ObjReferences() {
    val stardust = find("star_dust")
}
