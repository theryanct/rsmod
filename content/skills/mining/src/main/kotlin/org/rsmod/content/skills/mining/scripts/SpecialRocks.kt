package org.rsmod.content.skills.mining.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.gatheredStacksInto
import org.rsmod.api.player.features.invAddGatheredOrDrop
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.miningLvl
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.stats.levelmod.InvisibleLevels
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.skills.mining.scripts.Mining.Companion.gemPreRoll
import org.rsmod.content.skills.mining.scripts.Mining.Companion.pickaxeAnim
import org.rsmod.content.skills.mining.scripts.Mining.Companion.pickaxeTicks
import org.rsmod.game.MapClock
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Rocks with more than one product (OSRS Wiki Mining info, drop tables and success charts):
 * - Gem rocks (40, 65 xp): opal 60, jade 30, red topaz 15, sapphire 9, emerald 5, ruby 5, diamond 4
 *   (/128); the rock is empty for ~1 minute after each gem.
 * - Granite (45) and sandstone (35): the Wiki cascade - try the biggest size first; the rocks never
 *   deplete. Granite 5kg/2kg/500g 75/60/50 xp; sandstone 10/5/2/1kg 60/50/40/30 xp.
 * - Amethyst crystals (Mining Guild, 92, 240 xp): empty for ~75 seconds after each amethyst.
 * - Gold veins (Dondakan's mine, Between a Rock..., 40, 65 xp): the gold rock chart (Wiki: "a
 *   variant of gold rocks"); deplete to the depleted vein for 1 minute.
 * - Lovakite rocks (Lovakengj, 65, 60 xp, ~35 s respawn). The Wiki has no success chart yet ("Needs
 *   skilling success chart"), so the chart is Authored (adamantite's 2/25 nudged up).
 * - Limestone (10, 26.5 xp, chart 95/350): three limestones per rock, one stage per success (Full
 *   -> 2 -> 1 -> Pile of rock); the Wiki respawn is 23.4/11.4/5.4 s after one/two/three are mined,
 *   and the rock comes back full. Depleted gem/amethyst/lovakite rocks keep their look (no empty
 *   loc in the cache); mining them tells you they're empty until they're back.
 * - Ash piles (Fossil Island Volcano, 22, 10 xp): volcanic ash 19/20 (1 at 22, +1 per 15 levels, 6
 *   at 97) or soda ash 1/20; a 1/4 chance to deplete per product, back after ~30 s. Each attempt
 *   takes the mining gem pre-roll first (Wiki "Ash pile", Pre-roll: Template:MiningPreGemDropTable;
 *   "they can still receive gems"), like barronite below.
 * - Barronite rocks (Ruins of Camdozaal, 14): barronite shards 4-6 (76/100, 16 xp) or a barronite
 *   deposit (24/100, 32 xp) on every success; chart 80/100 (Mod Ash via the Wiki: "31% at level 1
 *   to 39% at level 99"). The Wiki: "Rocks deplete 20 seconds after they start being mined", and
 *   they are back after 1 minute. Authored: 20 s rounds to 33 ticks and 1 minute is 100 ticks; the
 *   timer is checked on each mining tick before that tick's roll. Entry to the ruins is gated by
 *   Below Ice Mountain (BelowIceMountain.enterRuins); the rocks themselves have no quest check
 *   (Wiki infobox "quest = No"). Each attempt takes the mining gem pre-roll first (Wiki
 *   "Barronite rocks", Pre-roll: Template:MiningPreGemDropTable), as ordinary rocks do: a hit
 *   gives a gem (or nothing) and no barronite or xp that attempt. Not done: tertiaries and the
 *   Charm of Mining.
 */
class SpecialRocks
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val invisibleLvls: InvisibleLevels,
    private val mapClock: MapClock,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    /** Rock tile -> map clock it can be mined again. */
    private val emptyUntil = HashMap<CoordGrid, Int>()

    /** Timer rocks ([SpecialRockData.Rock.depleteAfter]): rock tile -> map clock mining started. */
    private val minedSince = HashMap<CoordGrid, Int>()

    override fun ScriptContext.startup() {
        for ((name, rock) in SpecialRockData.rocks()) {
            val type = SpecialRockLocs.byName.getValue(name)
            val deplete = rock.depleteTo[name]
            if (!isLocOpBound(type, 1)) onOpLoc1(type) { mine(it.loc, rock, deplete) }
        }
    }

    private fun ProtectedAccess.mine(
        loc: BoundLocInfo,
        rock: SpecialRockData.Rock,
        deplete: SpecialRockData.Deplete?,
    ) {
        if (player.miningLvl < rock.level) {
            mes("You need a Mining level of ${rock.level} to mine this rock.")
            return
        }
        val pickaxe = Mining.findPickaxe(player, objTypes)
        if (pickaxe == null) {
            mes("You need a pickaxe to mine this rock.")
            return
        }
        val until = emptyUntil[loc.coords]
        if (until != null && this@SpecialRocks.mapClock.cycle < until) {
            mes("There's nothing left to mine in this rock right now.")
            return
        }
        if (inv.isFull() && !allProductsStack(rock)) {
            mes("Your inventory is too full to hold any more.")
            return
        }
        if (deplete != null && rock.depleteAfter > 0 && timerDepleted(loc, rock, deplete)) {
            resetAnim()
            return
        }
        val pickaxeType = objTypes[pickaxe]
        if (skillAnimDelay <= mapClock) {
            skillAnimDelay = mapClock + 4
            anim(pickaxeType.pickaxeAnim)
        }
        if (actionDelay < mapClock) {
            actionDelay = mapClock + pickaxeType.pickaxeTicks
            spam("You swing your pick at the rock.")
        } else if (actionDelay == mapClock) {
            // A gem pre-roll hit replaces this attempt's roll (no product, no xp).
            val product = if (rock.gemPreRoll && gemPreRoll(objTypes, objRepo)) null else roll(rock)
            if (product != null) {
                val obj = SpecialRockObjs.byName.getValue(product.obj)
                invAddGatheredOrDrop(objTypes, objRepo, obj, quantity(rock, product))
                statAdvance(stats.mining, product.xp * xpMods.get(player, stats.mining))
                // Karamja Medium: "Mine a red topaz from a gem rock." (Shilo Village's mine and its
                // underground part; authored bounds.)
                val c = loc.coords
                val shilo = c.x in 2810..2880 && (c.z in 2940..3010 || c.z in 9360..9420)
                if (product.obj == "uncut_red_topaz" && shilo) diaries.complete(player, DiaryTask.KaramjaRedTopaz)
                // Kourend & Kebos Hard: "Mine some Lovakite." (anywhere: its rocks are Lovakengj's)
                if (product.obj == "lovakite_ore") diaries.complete(player, DiaryTask.KourendLovakite)
                // Desert Hard: "Mine some Granite." (the Desert Quarry; the Wiki also counts Cape Conch)
                if (product.obj.startsWith("enakh_granite")) diaries.complete(player, DiaryTask.DesertGranite)
                val rolled = rock.depleteOneIn <= 1 || random.of(1, rock.depleteOneIn) == 1
                val depletes = rolled && !player.isFeatureOn(Feature.ResourcesNeverDeplete)
                if (depletes && deplete != null && rock.depleteAfter <= 0) {
                    locRepo.change(loc, SpecialRockLocs.byName.getValue(deplete.loc), deplete.ticks)
                    resetAnim()
                    return
                }
                if (depletes && rock.respawn > 0) {
                    emptyUntil[loc.coords] = this@SpecialRocks.mapClock.cycle + rock.respawn
                    resetAnim()
                    return
                }
            }
            actionDelay = mapClock + pickaxeType.pickaxeTicks
        }
        opLoc1(loc)
    }

    /**
     * Timer depletion: the rock depletes [SpecialRockData.Rock.depleteAfter] ticks after it starts
     * being mined, then stays empty for the [deplete] ticks. A rock left alone past its timer is
     * changed when next mined for whatever is left of that respawn, so the cycle runs from the first
     * swing whether or not anyone stayed on it. True when the rock just depleted.
     */
    private fun ProtectedAccess.timerDepleted(
        loc: BoundLocInfo,
        rock: SpecialRockData.Rock,
        deplete: SpecialRockData.Deplete,
    ): Boolean {
        if (player.isFeatureOn(Feature.ResourcesNeverDeplete)) return false
        val now = this@SpecialRocks.mapClock.cycle
        val start = minedSince[loc.coords]
        if (start == null || now >= start + rock.depleteAfter + deplete.ticks) {
            minedSince[loc.coords] = now
            return false
        }
        if (now < start + rock.depleteAfter) return false
        minedSince.remove(loc.coords)
        val left = start + rock.depleteAfter + deplete.ticks - now
        locRepo.change(loc, SpecialRockLocs.byName.getValue(deplete.loc), left)
        return true
    }

    /** Products that scale with level: one more every [SpecialRockData.Product.perLevels] levels. */
    private fun ProtectedAccess.quantity(
        rock: SpecialRockData.Rock,
        product: SpecialRockData.Product,
    ): Int {
        if (product.minQuantity > 0) return random.of(product.minQuantity, product.maxQuantity)
        if (product.perLevels <= 0) return 1
        val extra = (player.miningLvl - rock.level).coerceAtLeast(0) / product.perLevels
        return (1 + extra).coerceAtMost(product.maxQuantity)
    }

    /** Noted gathering: a full inventory is fine when every product the rock can give stacks. */
    private fun ProtectedAccess.allProductsStack(rock: SpecialRockData.Rock): Boolean {
        val products = if (rock.mode == SpecialRockData.Mode.Single) rock.products.take(1) else rock.products
        return products.all { gatheredStacksInto(objTypes, SpecialRockObjs.byName.getValue(it.obj)) }
    }

    /** Null = no success this roll. */
    private fun ProtectedAccess.roll(rock: SpecialRockData.Rock): SpecialRockData.Product? =
        when (rock.mode) {
            SpecialRockData.Mode.Single -> {
                val chart = rock.products.first()
                if (statRandom(stats.mining, chart.low, chart.high, invisibleLvls)) chart else null
            }
            // One success roll on the rock's chart, then a weighted product (gem rocks).
            SpecialRockData.Mode.Weighted -> {
                if (!statRandom(stats.mining, rock.low, rock.high, invisibleLvls)) {
                    null
                } else {
                    var pick = random.of(1, rock.products.sumOf { it.weight })
                    rock.products.first { p -> (pick <= p.weight).also { pick -= p.weight } }
                }
            }
            // Wiki cascade: biggest first, each with its own chart.
            SpecialRockData.Mode.Cascade ->
                rock.products.firstOrNull {
                    statRandom(stats.mining, it.low, it.high, invisibleLvls)
                }
        }
}

internal object SpecialRockData {
    enum class Mode {
        Single,
        Weighted,
        Cascade,
    }

    class Product(
        val obj: String,
        val xp: Double,
        val low: Int = 0,
        val high: Int = 0,
        val weight: Int = 0,
        /** >0: one more of this product every [perLevels] levels above the rock's level. */
        val perLevels: Int = 0,
        val maxQuantity: Int = 1,
        /** >0: a random quantity from [minQuantity] to [maxQuantity] (a Wiki drop-table range). */
        val minQuantity: Int = 0,
    )

    /** The loc a rock turns into after a product, and for how many ticks. */
    class Deplete(val loc: String, val ticks: Int)

    class Rock(
        val locs: List<String>,
        val level: Int,
        val mode: Mode,
        val products: List<Product>,
        /** Ticks the rock stays empty after a product (0 = never depletes). */
        val respawn: Int,
        val low: Int = 0,
        val high: Int = 0,
        /** Mined loc name -> what it turns into (overrides [respawn] for those locs). */
        val depleteTo: Map<String, Deplete> = emptyMap(),
        /** Chance (1 in N) that a product depletes the rock; 1 = every product. */
        val depleteOneIn: Int = 1,
        /** >0: the rock depletes this many ticks after it starts being mined (into [depleteTo]). */
        val depleteAfter: Int = 0,
        /** True: each attempt takes the mining gem pre-roll first (Mining.gemPreRoll). */
        val gemPreRoll: Boolean = false,
    )

    val list: List<Rock> =
        listOf(
            Rock(
                listOf("gemrock", "gemrock1"),
                40,
                Mode.Weighted,
                listOf(
                    Product("uncut_opal", 65.0, weight = 60),
                    Product("uncut_jade", 65.0, weight = 30),
                    Product("uncut_red_topaz", 65.0, weight = 15),
                    Product("uncut_sapphire", 65.0, weight = 9),
                    Product("uncut_emerald", 65.0, weight = 5),
                    Product("uncut_ruby", 65.0, weight = 5),
                    Product("uncut_diamond", 65.0, weight = 4),
                ),
                respawn = 99,
                low = 28,
                high = 70,
            ),
            Rock(
                listOf("enakh_granite_rocks"),
                45,
                Mode.Cascade,
                listOf(
                    Product("enakh_granite_medium", 75.0, 6, 64),
                    Product("enakh_granite_small", 60.0, 8, 75),
                    Product("enakh_granite_tiny", 50.0, 16, 100),
                ),
                respawn = 0,
            ),
            Rock(
                listOf("enakh_sandstone_rocks"),
                35,
                Mode.Cascade,
                listOf(
                    Product("enakh_sandstone_large", 60.0, 4, 50),
                    Product("enakh_sandstone_medium", 50.0, 8, 75),
                    Product("enakh_sandstone_small", 40.0, 16, 100),
                    Product("enakh_sandstone_tiny", 30.0, 25, 200),
                ),
                respawn = 0,
            ),
            Rock(
                listOf("amethystrock1", "amethystrock2"),
                92,
                Mode.Single,
                listOf(Product("amethyst", 240.0, -18, 10)),
                respawn = 125,
            ),
            Rock(
                listOf("dwarf_gold_mine", "dwarf_gold_mine_r", "dwarf_gold_mine_l"),
                40,
                Mode.Single,
                listOf(Product("gold_ore", 65.0, 7, 75)),
                respawn = 100,
                depleteTo =
                    listOf("dwarf_gold_mine", "dwarf_gold_mine_r", "dwarf_gold_mine_l")
                        .associateWith { Deplete("dwarf_gold_depleted", 100) },
            ),
            Rock(
                listOf("lovakite_rock1", "lovakite_rock2"),
                65,
                Mode.Single,
                listOf(Product("lovakite_ore", 60.0, 3, 30)),
                respawn = 58,
            ),
            Rock(
                listOf("limestone_rock1", "limestone_rock2", "limestone_rock3"),
                10,
                Mode.Single,
                listOf(Product("limestone", 26.5, 95, 350)),
                respawn = 0,
                depleteTo =
                    mapOf(
                        "limestone_rock1" to Deplete("limestone_rock2", 39),
                        "limestone_rock2" to Deplete("limestone_rock3", 19),
                        "limestone_rock3" to Deplete("limestone_rock_noore", 9),
                    ),
            ),
            Rock(
                listOf("fossil_ashpile"),
                22,
                Mode.Weighted,
                listOf(
                    Product("fossil_volcanic_ash", 10.0, weight = 19, perLevels = 15, maxQuantity = 6),
                    Product("soda_ash", 10.0, weight = 1),
                ),
                respawn = 0,
                // Authored: the Wiki has no ash-pile success chart; iron's 96/350 (level 15 rock).
                low = 96,
                high = 350,
                depleteTo = mapOf("fossil_ashpile" to Deplete("fossil_ashpile_empty", 50)),
                depleteOneIn = 4,
                gemPreRoll = true,
            ),
            Rock(
                listOf("camdozaalrock1", "camdozaalrock2"),
                14,
                Mode.Weighted,
                listOf(
                    Product("camdozaal_barronite_shard", 16.0, weight = 76, maxQuantity = 6, minQuantity = 4),
                    Product("camdozaal_barronite_deposit", 32.0, weight = 24),
                ),
                respawn = 0,
                low = 80,
                high = 100,
                depleteTo =
                    mapOf(
                        "camdozaalrock1" to Deplete("camdozaalrock1_empty", 100),
                        "camdozaalrock2" to Deplete("camdozaalrock2_empty", 100),
                    ),
                depleteAfter = 33,
                gemPreRoll = true,
            ),
        )

    fun rocks(): List<Pair<String, Rock>> = list.flatMap { rock -> rock.locs.map { it to rock } }
}

internal object SpecialRockLocs : LocReferences() {
    val byName: Map<String, LocType> =
        SpecialRockData.list
            .flatMap { rock -> rock.locs + rock.depleteTo.values.map { it.loc } }
            .distinct()
            .associateWith { find(it) }
}

internal object SpecialRockObjs : ObjReferences() {
    val byName: Map<String, ObjType> =
        SpecialRockData.list
            .flatMap { r -> r.products.map { it.obj } }
            .distinct()
            .associateWith { find(it) }
}
