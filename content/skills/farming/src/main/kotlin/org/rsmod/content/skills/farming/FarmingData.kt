package org.rsmod.content.skills.farming

import org.rsmod.map.CoordGrid

/**
 * Farming PR1 data: allotments, herbs and flowers at Falador, Catherby, Ardougne and Port
 * Phasmatys.
 *
 * - Levels, xp, seeds per patch and growth times: OSRS Wiki `Farming info` templates.
 * - Save-a-life chances (level 1 -> 99): the Wiki seed pages ("chance to not consume a harvest
 *   life ... scales from X% at level 1 to Y% at level 99").
 * - Varbit values: decoded from the patch locs' multiloc tables in the cache (e.g. allotment
 *   value 6 = potato seed, 7-9 growing, 10 fully grown, +64 = watered; 0-2 weeds, 3 cleared).
 * - Patch -> transmit varbit letter: the multiloc varbit of each patch loc in the cache.
 */
internal object FarmingData {
    enum class Kind(val noun: String, val wateredOffset: Int) {
        Allotment("allotment", 64),
        Herb("herb patch", 0),
        Flower("flower patch", 64),
        Hops("hops patch", 64),
        Tree("tree patch", 0),
        FruitTree("fruit tree patch", 0),
        Bush("bush patch", 0),
        Cactus("cactus patch", 0),
        Hardwood("hardwood tree patch", 0),
        Belladonna("belladonna patch", 0),
        Mushroom("mushroom patch", 0),
        SpiritTree("spirit tree patch", 0),
        /** Wiki "Celastrus tree": bark harvested with an axe, no regrowth; then chop and clear. */
        Celastrus("celastrus patch", 0),
        /**
         * Wiki "Redwood tree (Farming)": health check, then four sides cut for logs (no stump); a
         * grown tree is too large to clear, Alexandra removes it for 2,000 coins.
         */
        Redwood("redwood tree patch", 0),
        /** Wiki "Anima seed": kronos, iasor or attas; no crop, 8 x 640 min, then it dies. */
        Anima("anima patch", 0),
    }

    /** Trees chopped for logs (health check, stump that regrows). */
    val woodKinds = setOf(Kind.Tree, Kind.Hardwood, Kind.SpiritTree)

    /** Kinds planted from a sapling with a spade. */
    val saplingKinds = setOf(Kind.Tree, Kind.FruitTree, Kind.Hardwood, Kind.SpiritTree, Kind.Celastrus, Kind.Redwood)

    /** Kinds whose "produce" is not a crop the tool leprechaun notes (logs, or none at all). */
    val unnotedKinds = woodKinds + Kind.Redwood + Kind.Anima

    /** PR3 kinds: health check when grown, then fruit/berries that regrow. */
    val fruitKinds = setOf(Kind.FruitTree, Kind.Bush, Kind.Cactus, Kind.Celastrus)

    class Crop(
        val key: String,
        val kind: Kind,
        val seed: String,
        val seedsPer: Int,
        val produce: String,
        val level: Int,
        val plantXp: Double,
        val harvestXp: Double,
        /** Growth cycles (stages before fully grown) and minutes per cycle. */
        val cycles: Int,
        val minutesPerCycle: Int,
        /** Varbit value of the freshly planted stage; growing stages follow, then fully grown. */
        val seedValue: Int,
        /** Chance (percent) to keep a harvest life at level 1 / 99; 0 = fixed [fixedYield]. */
        val save1: Double,
        val save99: Double,
        val fixedYield: Int = 0,
        /** Level at which [save1] applies (the Wiki gives hops' chances from their level). */
        val saveLevel: Int = 1,
        /** Trees: check-health xp and chopping (Woodcutting level, logs, xp). */
        val checkXp: Double = 0.0,
        val woodLevel: Int = 0,
        val logs: String = "",
        val woodXp: Double = 0.0,
        /** PR3 kinds: explicit stage values from the cache multilocs (tools/skills/farming_pr3.py). */
        val grownOverride: Int? = null,
        val fruitValue: Int = 0,
        val maxFruit: Int = 0,
        val checkOverride: Int? = null,
        val stumpOverride: Int? = null,
        /** Minutes for one fruit/berry to regrow (Wiki: fruit trees 40, bushes 20). */
        val regrowMinutes: Int = 0,
        /** Harvest lives before compost (Wiki: bittercap 6 picks). */
        val baseLives: Int = 3,
        /** Gardener payment to protect the patch (Wiki), or null. */
        val payment: String? = null,
        val paymentCount: Int = 0,
    ) {
        /** Fully grown (for trees: waiting for a health check; fruit kinds: no fruit left). */
        val grownValue: Int
            get() = grownOverride ?: (seedValue + cycles)

        /** Trees: health checked (choppable); fruit kinds: waiting for the health check. */
        val checkedValue: Int
            get() = checkOverride ?: (seedValue + cycles + 1)

        val stumpValue: Int
            get() = stumpOverride ?: (seedValue + cycles + 2)

        fun saveChance(level: Int): Double {
            val from = saveLevel.coerceIn(1, 98)
            val progress = (level.coerceIn(from, 99) - from).toDouble() / (99 - from)
            return save1 + (save99 - save1) * progress
        }
    }

    private fun allotment(
        key: String,
        level: Int,
        plantXp: Double,
        harvestXp: Double,
        cycles: Int,
        seedValue: Int,
        save1: Double,
    ) =
        Crop(
            key = key,
            kind = Kind.Allotment,
            seed = "${key}_seed",
            seedsPer = 3,
            produce = key,
            level = level,
            plantXp = plantXp,
            harvestXp = harvestXp,
            cycles = cycles,
            minutesPerCycle = 10,
            seedValue = seedValue,
            save1 = save1,
            save99 = 70.7,
        )

    private fun herb(
        key: String,
        seed: String,
        produce: String,
        level: Int,
        plantXp: Double,
        harvestXp: Double,
        seedValue: Int,
        save1: Double,
    ) =
        Crop(
            key = key,
            kind = Kind.Herb,
            seed = seed,
            seedsPer = 1,
            produce = produce,
            level = level,
            plantXp = plantXp,
            harvestXp = harvestXp,
            cycles = 4,
            minutesPerCycle = 20,
            seedValue = seedValue,
            save1 = save1,
            save99 = 31.6,
        )

    private fun flower(
        key: String,
        produce: String,
        level: Int,
        plantXp: Double,
        harvestXp: Double,
        seedValue: Int,
        yield: Int,
    ) =
        Crop(
            key = key,
            kind = Kind.Flower,
            seed = "${key}_seed",
            seedsPer = 1,
            produce = produce,
            level = level,
            plantXp = plantXp,
            harvestXp = harvestXp,
            cycles = 4,
            minutesPerCycle = 5,
            seedValue = seedValue,
            save1 = 0.0,
            save99 = 0.0,
            fixedYield = yield,
        )

    private fun hops(
        key: String,
        seed: String,
        seedsPer: Int,
        produce: String,
        level: Int,
        plantXp: Double,
        harvestXp: Double,
        cycles: Int,
        seedValue: Int,
        saveAtLevel: Double,
    ) =
        Crop(
            key = key,
            kind = Kind.Hops,
            seed = seed,
            seedsPer = seedsPer,
            produce = produce,
            level = level,
            plantXp = plantXp,
            harvestXp = harvestXp,
            cycles = cycles,
            minutesPerCycle = 10,
            seedValue = seedValue,
            save1 = saveAtLevel,
            save99 = 70.7,
            saveLevel = level,
        )

    private fun tree(
        key: String,
        level: Int,
        plantXp: Double,
        checkXp: Double,
        cycles: Int,
        seedValue: Int,
        woodLevel: Int,
        woodXp: Double,
        sapling: String = "plantpot_${key}_sapling",
        payment: String? = null,
        paymentCount: Int = 0,
    ) =
        Crop(
            key = key,
            kind = Kind.Tree,
            seed = sapling,
            seedsPer = 1,
            produce = "${key}_logs",
            level = level,
            plantXp = plantXp,
            harvestXp = 0.0,
            cycles = cycles,
            minutesPerCycle = 40,
            seedValue = seedValue,
            save1 = 0.0,
            save99 = 0.0,
            checkXp = checkXp,
            woodLevel = woodLevel,
            logs = "${key}_logs",
            woodXp = woodXp,
            payment = payment,
            paymentCount = paymentCount,
        )

    val crops: List<Crop> =
        listOf(
            allotment("potato", 1, 8.0, 9.0, 4, 6, 39.8),
            allotment("onion", 5, 9.5, 10.5, 4, 13, 41.4),
            allotment("cabbage", 7, 10.0, 11.5, 4, 20, 42.2),
            allotment("tomato", 12, 12.5, 14.0, 4, 27, 44.1),
            allotment("sweetcorn", 20, 17.0, 19.0, 6, 34, 34.8),
            allotment("strawberry", 31, 26.0, 29.0, 6, 43, 40.6),
            // Wiki "Watermelons": 47 Farming, 48.5 / 54.5 xp, 8 x 10 min; seed value 52 (cache
            // farming_veg_patch multiloc); yield save 49.6% at 1 (Wiki "Watermelon seed").
            allotment("watermelon", 47, 48.5, 54.5, 8, 52, 49.6),
            herb("guam", "guam_seed", "unidentified_guam", 9, 11.0, 12.5, 4, 10.2),
            herb(
                "marrentill",
                "marrentill_seed",
                "unidentified_marentill",
                14,
                13.5,
                15.0,
                11,
                11.3,
            ),
            herb("tarromin", "tarromin_seed", "unidentified_tarromin", 19, 16.0, 18.0, 18, 12.5),
            herb(
                "harralander",
                "harralander_seed",
                "unidentified_harralander",
                26,
                21.5,
                24.0,
                25,
                14.5,
            ),
            flower("marigold", "marigold", 2, 8.5, 47.0, 8, 1),
            flower("rosemary", "rosemary", 11, 12.0, 66.5, 13, 1),
            flower("nasturtium", "nasturtium", 24, 19.5, 111.0, 18, 1),
            flower("woad", "woadleaf", 25, 20.5, 115.5, 23, 3),
            flower("limpwurt", "limpwurt_root", 26, 21.5, 120.0, 28, 3),
            hops("barley", "barley_seed", 4, "barley", 3, 8.5, 9.5, 4, 49, 40.6),
            hops(
                "hammerstone",
                "hammerstone_hop_seed",
                4,
                "hammerstone_hops",
                4,
                9.0,
                10.0,
                4,
                4,
                41.4,
            ),
            hops(
                "asgarnian",
                "asgarnian_hop_seed",
                4,
                "asgarnian_hops",
                8,
                10.9,
                12.0,
                5,
                11,
                44.1,
            ),
            hops("jute", "jute_seed", 3, "jute_fibre", 13, 13.0, 14.5, 5, 56, 47.7),
            hops(
                "yanillian",
                "yanillian_hop_seed",
                4,
                "yanillian_hops",
                16,
                14.5,
                16.0,
                6,
                19,
                49.2,
            ),
            // Wiki farmer payments: oak 1 basket of tomatoes, willow 1 basket of apples.
            tree("oak", 15, 14.0, 467.3, 4, 8, 15, 37.5, payment = "basket_tomato_5", paymentCount = 1),
            tree("willow", 30, 25.0, 1456.5, 6, 15, 30, 67.5, payment = "basket_apple_5", paymentCount = 1),
        ) + Pr3.crops + // PR3: appended only (the saved crop id is the list index).
            // Batch B (2026-11-28): appended after PR3, so farming_pr3.tsv crop rows are now FROZEN
            // (a new tsv crop row would shift these saved ids). New crops go at the end of this list.
            // Herb stage values from the rev-243 herb patch multiloc (huasca sits at 60, so kwuarm+
            // are not +7 steps); xp from the Wiki "(plant)" pages; save1 = (low CTS + 1) / 256.
            listOf(
                herb("ranarr", "ranarr_seed", "unidentified_ranarr", 32, 26.5, 30.5, 32, 15.6),
                herb("toadflax", "toadflax_seed", "unidentified_toadflax", 38, 34.0, 38.5, 39, 17.2),
                herb("irit", "irit_seed", "unidentified_irit", 44, 43.0, 48.5, 46, 18.4),
                herb("avantoe", "avantoe_seed", "unidentified_avantoe", 50, 54.5, 61.5, 53, 19.9),
                herb("kwuarm", "kwuarm_seed", "unidentified_kwuarm", 56, 69.0, 78.0, 68, 21.5),
                herb("snapdragon", "snapdragon_seed", "unidentified_snapdragon", 62, 87.5, 98.5, 75, 22.7),
                herb("cadantine", "cadantine_seed", "unidentified_cadantine", 67, 106.5, 120.0, 82, 23.8),
                herb("lantadyme", "lantadyme_seed", "unidentified_lantadyme", 73, 134.5, 151.5, 89, 25.4),
                herb("dwarf_weed", "dwarf_weed_seed", "unidentified_dwarf_weed", 79, 170.5, 192.0, 96, 26.6),
                herb("torstol", "torstol_seed", "unidentified_torstol", 85, 199.5, 224.5, 103, 28.1),
                // Wiki farmer payments: maple 1 basket of oranges, magic 25 coconuts.
                tree("maple", 45, 45.0, 3403.4, 8, 24, 45, 100.0, payment = "basket_orange_5", paymentCount = 1),
                tree("yew", 60, 81.0, 7069.9, 10, 35, 60, 175.0),
                tree(
                    "magic",
                    75,
                    145.5,
                    13768.3,
                    12,
                    48,
                    75,
                    250.0,
                    "plantpot_magic_tree_sapling",
                    payment = "coconut",
                    paymentCount = 25,
                ),
            ) +
            // Wiki "Celastrus tree" / "Special patches": level 85, 204 planting xp (the patch
            // table; the tree infobox says 200), 14,130 check-health, 23.5 per bark, 5 x 160 min,
            // at least 3 bark (no regrowth), 8 potato cacti to protect. Stage values: the
            // farming_celastrus_patch_1 multiloc (farming_transmit_l): 8 seedling, 9-12 growing,
            // 13 check-health, 14/15/16 = 3/2/1 bark, 17 empty (Chop), 28 stump.
            listOf(
                Crop(
                    key = "celastrus",
                    kind = Kind.Celastrus,
                    seed = "plantpot_celastrus_tree_sapling",
                    seedsPer = 1,
                    produce = "celastrus_wood",
                    level = 85,
                    plantXp = 204.0,
                    harvestXp = 23.5,
                    cycles = 5,
                    minutesPerCycle = 160,
                    seedValue = 8,
                    save1 = 0.0,
                    save99 = 0.0,
                    checkXp = 14_130.0,
                    grownOverride = CELASTRUS_EMPTY,
                    fruitValue = CELASTRUS_ONE_BARK,
                    maxFruit = 3,
                    checkOverride = 13,
                    stumpOverride = 28,
                    regrowMinutes = 0,
                    payment = "cactus_potato",
                    paymentCount = 8,
                ),
                // Wiki "Calquat tree": level 72, 129.5 planting xp, 12,096 check-health, 48.5 per
                // fruit, 8 x 160 min, 6 fruit regrowing (as fruit trees, 40 min each), 8 poison ivy
                // berries to protect. Stage values: the farming_calquat_tree_patch multiloc
                // (farming_transmit_a): 4 seedling, 5-11 growing, 12 fully grown (no fruit),
                // 13-18 = 1-6 fruit, 33 stump, 34 check-health.
                Crop(
                    key = "calquat",
                    kind = Kind.FruitTree,
                    seed = "plantpot_calquat_sapling",
                    seedsPer = 1,
                    produce = "calquat_fruit",
                    level = 72,
                    plantXp = 129.5,
                    harvestXp = 48.5,
                    cycles = 8,
                    minutesPerCycle = 160,
                    seedValue = 4,
                    save1 = 0.0,
                    save99 = 0.0,
                    checkXp = 12_096.0,
                    grownOverride = 12,
                    fruitValue = 13,
                    maxFruit = 6,
                    checkOverride = 34,
                    stumpOverride = 33,
                    regrowMinutes = 40,
                    payment = "poisonivy_berries",
                    paymentCount = 8,
                ),
            ) +
            // The Farming Guild's redwood and anima patches (2026-12-13), appended after calquat:
            // the saved crop id is the list index, and these four fill the 6-bit crop field
            // (ids 1-63): the next crop needs a wider state layout.
            listOf(
                // Wiki "Redwood tree (Farming)" Farming info: level 90, 230 planting xp, 22,450
                // check-health, 10 x 640 min, 6 dragonfruit to protect; Woodcutting 90 for redwood
                // logs (380 xp: the woodcutting module's redwood tree params). Stage values: the
                // farming_redwood_tree_patch_0_* multilocs (farming_transmit_i): 8 seedling, 9-17
                // growing, 37 grown (Check-health), 18 checked (all four sides standing), 40 + mask
                // with sides cut out ([REDWOOD_SIDE_LOCS] order).
                Crop(
                    key = "redwood",
                    kind = Kind.Redwood,
                    seed = "plantpot_redwood_tree_sapling",
                    seedsPer = 1,
                    produce = "redwood_logs",
                    level = 90,
                    plantXp = 230.0,
                    harvestXp = 0.0,
                    cycles = 10,
                    minutesPerCycle = 640,
                    seedValue = 8,
                    save1 = 0.0,
                    save99 = 0.0,
                    checkXp = 22_450.0,
                    woodLevel = 90,
                    logs = "redwood_logs",
                    woodXp = 380.0,
                    grownOverride = REDWOOD_GROWN,
                    checkOverride = REDWOOD_CHECKED,
                    payment = "dragonfruit",
                    paymentCount = 6,
                ),
                // Wiki "Attas plant" / "Iasor plant" / "Kronos plant" Farming info: level 76, 100
                // planting xp, 8 x 640 min, no payment, no crop. Stage values: the
                // farming_anima_patch_1 multiloc (farming_transmit_m): seedling, 3 growing, 3 fully
                // grown, withering (the cache's `_fullygrown_diseased` child), dead = seed + 8.
                anima("attas", seedValue = 8),
                anima("iasor", seedValue = 17),
                anima("kronos", seedValue = 26),
            )

    init {
        // The state varp stores crop index + 1 in 6 bits ([Farming] State.pack).
        check(crops.size <= 63) { "Farming: ${crops.size} crops overflow the 6-bit saved crop id" }
    }

    /** An anima plant: the seed is its own "produce" (it gives none; never noted or harvested). */
    private fun anima(key: String, seedValue: Int) =
        Crop(
            key = key,
            kind = Kind.Anima,
            seed = "${key}_seed",
            seedsPer = 1,
            produce = "${key}_seed",
            level = 76,
            plantXp = 100.0,
            harvestXp = 0.0,
            cycles = 8,
            minutesPerCycle = 640,
            seedValue = seedValue,
            save1 = 0.0,
            save99 = 0.0,
        )

    /** farming_pr3.tsv: fruit trees and bushes (tools/skills/farming_pr3.py). */
    private object Pr3 {
        val rows: List<List<String>> =
            (FarmingData::class.java.getResourceAsStream("farming_pr3.tsv")
                    ?: error("Farming resource not found: farming_pr3.tsv"))
                .bufferedReader()
                .use { it.readLines() }
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .map { it.split('\t') }

        val crops: List<Crop> =
            rows.filter { it[0] == "crop" }.map { p ->
                val kind = Kind.valueOf(p[2])
                Crop(
                    key = p[1],
                    kind = kind,
                    seed = p[3],
                    seedsPer = 1,
                    produce = p[4],
                    level = p[5].toInt(),
                    plantXp = p[6].toDouble(),
                    harvestXp = p[8].toDouble(),
                    cycles = p[9].toInt(),
                    minutesPerCycle = p[10].toInt(),
                    seedValue = p[11].toInt(),
                    save1 = 0.0,
                    save99 = 0.0,
                    checkXp = p[7].toDouble(),
                    grownOverride = p[12].toInt(),
                    fruitValue = p[13].toInt(),
                    maxFruit = p[14].toInt(),
                    checkOverride = p[15].toInt(),
                    stumpOverride = p[16].toIntOrNull(),
                    regrowMinutes =
                        when (kind) {
                            Kind.FruitTree -> 40
                            Kind.Bush -> 20
                            else -> p[10].toInt()
                        },
                    fixedYield = p.getOrNull(23)?.toIntOrNull() ?: 0,
                    woodLevel = p.getOrNull(19)?.toIntOrNull() ?: 0,
                    woodXp = p.getOrNull(20)?.toDoubleOrNull() ?: 0.0,
                    logs = p.getOrNull(21)?.takeIf { it != "-" } ?: "",
                    baseLives = p.getOrNull(22)?.toIntOrNull() ?: 3,
                    payment = p[17].takeIf { it != "-" },
                    paymentCount = p[18].toInt(),
                )
            }

        /** (key, kind, loc, transmit, x, z, level) */
        val patches: List<List<String>> = rows.filter { it[0] == "patch" }
    }

    /**
     * A farming patch: its base loc, the transmit varbit that drives its visuals, its varps.
     * [extraLocs]: further base locs of one big patch on the same transmit varbit (the redwood's
     * nine ground and ten upper locs).
     */
    class Patch(
        val key: String,
        val kind: Kind,
        val loc: String,
        val transmit: String,
        val extraLocs: List<String> = emptyList(),
    ) {
        val stateVarp = "farming_${key}_state"
        val timeVarp = "farming_${key}_time"

        val locs: List<String>
            get() = listOf(loc) + extraLocs
    }

    /** A compost bin: its base loc, transmit varbit and varps (state + closed minute). */
    class Bin(val key: String, val loc: String, val transmit: String) {
        val stateVarp = "farming_${key}_state"
        val timeVarp = "farming_${key}_time"
    }

    /** [levels]: map levels whose players see it (default: the centre's level only). */
    class Area(
        val key: String,
        val centre: CoordGrid,
        val patches: List<Patch>,
        val bin: Bin? = null,
        val levels: IntRange = centre.level..centre.level,
    )

    private fun area(
        key: String,
        centre: CoordGrid,
        veg1: Int,
        veg2: Int,
        flower: Int,
        herb: Int,
        bin: Int,
    ) =
        Area(
            key,
            centre,
            listOf(
                Patch(
                    "${key}_veg1",
                    Kind.Allotment,
                    "farming_veg_patch_$veg1",
                    "farming_transmit_a",
                ),
                Patch(
                    "${key}_veg2",
                    Kind.Allotment,
                    "farming_veg_patch_$veg2",
                    "farming_transmit_b",
                ),
                Patch(
                    "${key}_flower",
                    Kind.Flower,
                    "farming_flower_patch_$flower",
                    "farming_transmit_c",
                ),
                Patch("${key}_herb", Kind.Herb, "farming_herb_patch_$herb", "farming_transmit_d"),
            ),
            Bin("${key}_bin", "farming_compost_bin_$bin", "farming_transmit_e"),
        )

    private fun single(
        key: String,
        centre: CoordGrid,
        kind: Kind,
        loc: String,
        transmit: String = "farming_transmit_a",
        extraLocs: List<String> = emptyList(),
        levels: IntRange = centre.level..centre.level,
    ) = Area(key, centre, listOf(Patch(key, kind, loc, transmit, extraLocs)), levels = levels)

    /** Celastrus bark stages count down: 3 bark at 14, 2 at 15, 1 at [CELASTRUS_ONE_BARK]. */
    const val CELASTRUS_ONE_BARK = 16
    const val CELASTRUS_EMPTY = 17

    /** Redwood stage values (farming_transmit_i): grown waiting for its check, checked and whole. */
    const val REDWOOD_GROWN = 37
    const val REDWOOD_CHECKED = 18

    /** A checked redwood with sides cut out shows `40 + mask` (mask bit = index here; 41-55). */
    const val REDWOOD_SIDES_BASE = 40

    /**
     * The redwood's four choppable sides (Wiki: "four spaces for chopping"), in mask-bit order: the
     * cache multilocs show each side's `_empty` child at the values whose `value - 40` has that bit.
     */
    val REDWOOD_SIDE_LOCS =
        listOf(
            "farming_redwood_tree_patch_1_2",
            "farming_redwood_tree_patch_1_4",
            "farming_redwood_tree_patch_1_6",
            "farming_redwood_tree_patch_1_8",
        )

    /** Per-side respawn clock for the redwood (see [Farming] redwood sides). */
    const val REDWOOD_SIDES_VARP = "farming_redwood_guild_sides"

    /** The redwood patch key (Alexandra's patch). */
    const val REDWOOD_PATCH = "redwood_guild"

    /** The anima patch key (Attas reads it). */
    const val ANIMA_PATCH = "anima_guild"

    /**
     * Gardeners who look after one kind of patch in an area with several (Gnome Stronghold, where the
     * tree and the fruit tree patch share a map region): Bolongo the fruit tree, Prissy Scilla the tree.
     */
    val GARDENER_KINDS =
        mapOf("farming_gardener_fruit_1" to Kind.FruitTree, "farming_gardener_tree_gnome" to Kind.Tree)

    val areas: List<Area> =
        listOf(
            area("falador", CoordGrid(3055, 3308), 1, 2, 1, 1, bin = 1),
            area("catherby", CoordGrid(2810, 3463), 3, 4, 2, 2, bin = 2),
            area("ardougne", CoordGrid(2666, 3373), 5, 6, 3, 3, bin = 4),
            area("morytania", CoordGrid(3601, 3525), 7, 8, 4, 4, bin = 3),
            single("tree_taverley", CoordGrid(2936, 3438), Kind.Tree, "farming_tree_patch_1"),
            single("tree_falador", CoordGrid(3004, 3373), Kind.Tree, "farming_tree_patch_2"),
            single("tree_varrock", CoordGrid(3229, 3459), Kind.Tree, "farming_tree_patch_3"),
            single("tree_lumbridge", CoordGrid(3193, 3231), Kind.Tree, "farming_tree_patch_4"),
            single("tree_gnome", CoordGrid(2436, 3415), Kind.Tree, "farming_tree_patch_5"),
            single("hops_yanille", CoordGrid(2576, 3105), Kind.Hops, "farming_hops_patch_1"),
            single("hops_seers", CoordGrid(2811, 3337), Kind.Hops, "farming_hops_patch_2"),
            single("hops_lumbridge", CoordGrid(3229, 3315), Kind.Hops, "farming_hops_patch_3"),
            single("hops_mcgrubor", CoordGrid(2666, 3525), Kind.Hops, "farming_hops_patch_4"),
            // The Farming Guild's advanced tier (map 1243,3749; varps 65598-65599).
            single(
                "celastrus_guild",
                CoordGrid(1243, 3749),
                Kind.Celastrus,
                "farming_celastrus_patch_1",
                "farming_transmit_l",
            ),
            // Tai Bwo Wannai's calquat patch (map 2795,3100; varps 65495-65496).
            single("calquat_tai_bwo_wannai", CoordGrid(2796, 3101), Kind.FruitTree, "farming_calquat_tree_patch"),
            // The Farming Guild's redwood (varps 65489-65493, skilling overflow): one patch drawn by
            // 19 base locs on farming_transmit_i, a 3 x 3 grid on the ground (1225-1231 x
            // 3751-3757), nine on the platform (level 1, the four Cut sides among them) and the
            // crown (level 2). Map tiles: tools/skills/farming_patches.json.
            single(
                REDWOOD_PATCH,
                CoordGrid(1228, 3754),
                Kind.Redwood,
                "farming_redwood_tree_patch_0_5",
                "farming_transmit_i",
                extraLocs =
                    (1..9).filter { it != 5 }.map { "farming_redwood_tree_patch_0_$it" } +
                        (1..9).map { "farming_redwood_tree_patch_1_$it" } +
                        "farming_redwood_tree_patch_2_1",
                levels = 0..2,
            ),
            // The Farming Guild's anima patch (map 1231,3722, 3 x 3; farming_transmit_m).
            single(ANIMA_PATCH, CoordGrid(1232, 3723), Kind.Anima, "farming_anima_patch_1", "farming_transmit_m"),
        )

    /**
     * Base areas plus the PR3 patches: a patch joins the area in the same 64x64 map region (the
     * client's transmit varbits are per region), otherwise it gets its own area.
     */
    val allAreas: List<Area> by lazy {
        val extra = HashMap<String, MutableList<Patch>>()
        val own = ArrayList<Area>()
        for (p in Pr3.patches) {
            val patch = Patch(p[1], Kind.valueOf(p[2]), p[3], p[4])
            val coords = CoordGrid(p[5].toInt(), p[6].toInt(), p[7].toInt())
            val host = areas.firstOrNull { it.centre.x shr 6 == coords.x shr 6 && it.centre.z shr 6 == coords.z shr 6 }
            if (host != null) {
                check(host.patches.none { it.transmit == patch.transmit }) {
                    "Farming: ${patch.key} shares ${patch.transmit} with area ${host.key}"
                }
                extra.getOrPut(host.key) { ArrayList() } += patch
            } else {
                own += Area(patch.key, coords, listOf(patch))
            }
        }
        areas.map { a -> extra[a.key]?.let { Area(a.key, a.centre, a.patches + it, a.bin, a.levels) } ?: a } + own
    }

    val patches: List<Patch> by lazy { allAreas.flatMap { it.patches } }

    val bins: List<Bin> = areas.mapNotNull { it.bin }

    /** Varp names for the PR3 patches (skilling range 65900+), in [Pr3] order. */
    val pr3VarpNames: List<String> by lazy {
        Pr3.patches.flatMap { listOf("farming_${it[1]}_state", "farming_${it[1]}_time") }
    }

    /** The tool leprechaun's store (tools, watering can, buckets, compost) in one varp. */
    const val STORE_VARP = "farming_leprechaun_store"

    val varpNames: List<String> by lazy {
        patches.flatMap { listOf(it.stateVarp, it.timeVarp) } +
            bins.flatMap { listOf(it.stateVarp, it.timeVarp) } +
            STORE_VARP +
            REDWOOD_SIDES_VARP
    }

    /** Items a compost bin takes for regular compost (supercompost is not in PR2). */
    val compostables: List<String> =
        listOf(
            "weeds",
            "potato",
            "onion",
            "cabbage",
            "sweetcorn",
            "strawberry",
            "unidentified_guam",
            "unidentified_marentill",
            "unidentified_tarromin",
            "unidentified_harralander",
            "marigold",
            "rosemary",
            "nasturtium",
            "woadleaf",
            "barley",
            "hammerstone_hops",
            "asgarnian_hops",
            "jute_fibre",
            "yanillian_hops",
        )

    /** Items that make supercompost (Wiki "Supercompost" list; a regular item makes the bin compost). */
    val supercompostables: List<String> =
        listOf(
            "avantoe",
            "cadantine",
            "calquat_fruit",
            "coconut",
            "coconut_shell",
            "dragonfruit",
            "dwarf_weed",
            "ent_branch",
            "unidentified_avantoe",
            "unidentified_cadantine",
            "unidentified_dwarf_weed",
            "unidentified_kwuarm",
            "unidentified_lantadyme",
            "unidentified_snapdragon",
            "unidentified_toadflax",
            "unidentified_torstol",
            "jangerberries",
            "kwuarm",
            "lantadyme",
            "magic_roots",
            "maple_roots",
            "oak_roots",
            "papaya",
            "pineapple",
            "snapdragon",
            "snape_grass",
            "tentipineapple",
            "toadflax",
            "torstol",
            "watermelon",
            "white_berries",
            "willow_roots",
            "yew_roots",
        )

    /** Wiki: a closed bin of supercompost takes about 90 minutes to rot. */
    const val SUPER_ROT_MINUTES = 90

    /** Wiki: a closed bin of compost takes about 40 minutes to rot. */
    const val ROT_MINUTES = 40

    /** Farmed oak/willow stumps grow back after this many minutes (approximation). */
    const val STUMP_MINUTES = 15

    /** Players within this many tiles of an area's 64x64 map square see its patch states. */
    const val AREA_RADIUS = 40

    /** Wiki "Redwood tree (Farming)": each log has a 1/11 chance to deplete its side. */
    const val REDWOOD_DEPLETE_CHANCE = 11

    /**
     * Wiki "Redwood tree (Farming)": "When a slot is depleted, it will take 200 ticks (2 minutes)
     * to respawn."
     */
    const val REDWOOD_RESPAWN_TICKS = 200

    /** Wiki "Redwood tree (Farming)": Alexandra's fee to remove the tree. */
    const val REDWOOD_REMOVAL_COINS = 2_000

    /**
     * Wiki "Attas plant": +5% of the base chance to save a harvest life while it lives ("approximately
     * 3.5 days (8 x 640 mins)", the benefits remain until it dies).
     */
    const val ATTAS_SAVE_MULTIPLIER = 1.05

    const val RAKE_XP = 4.0

    /* Disease (Wiki "Disease (Farming)") */

    /**
     * A crop's disease odds and its diseased/dead stage values.
     *
     * [chances]: out of 128, per growth cycle, by the patch's compost (0 none, 1 compost, 2
     * supercompost, 3 ultracompost): the Wiki table "Disease Chance per Cycle" / "with Compost" /
     * "with Supercompost" / "with Ultracompost" (which already holds the 1/128 floor).
     *
     * [stages]: the growing stages that can turn diseased. The roll is made as the crop ends that
     * stage's cycle; diseased, it stays at the stage (Wiki: "the crop stops growing and does not
     * advance to the next stage"). Wiki: never in the first stage (stage 0, the seed) nor once
     * fully grown.
     *
     * Stage values (cache multilocs, rev 243): stage s (1-based) shows [diseasedValue] + s - 1
     * diseased and [deadValue] + s - 1 dead.
     */
    class DiseaseSpec(val chances: List<Int>, val stages: IntRange, val diseasedValue: Int, val deadValue: Int) {
        init {
            check(stages.first >= 1 && stages.last <= MAX_DISEASE_STAGE) { "disease stages $stages" }
        }
    }

    /**
     * Wiki "Farming", "Growth timing": the growth tick clocks, "every 5 minutes, every 10 minutes,
     * every 20 minutes, every 40 minutes, and so on" (the table: 5, 10, 20, 40, 80, 160, 320, 640).
     */
    private val GROWTH_TICK_MINUTES = listOf(5, 10, 20, 40, 80, 160, 320, 640)

    /**
     * Wiki "Disease (Farming)": a diseased crop's cycle is "one tier slower than if it were
     * healthy". 640 minutes, the slowest tier, has no slower one: unsourced, it stays 640 (no crop
     * that catches disease here grows on it).
     */
    fun diseasedCycleMinutes(minutesPerCycle: Int): Int =
        GROWTH_TICK_MINUTES.firstOrNull { it > minutesPerCycle } ?: minutesPerCycle

    /**
     * Wiki "Iasor seed" / "Disease (Farming)" (Mod Ash 12 April 2019): "Iasor reduces the chance
     * to 20% of what it would otherwise have been", "rounded down to the nearest 1/128th", "to a
     * minimum chance of 1/128 per growth cycle". The table's "with Ultracompost and Iasor" column
     * (1/128 for every rated crop) is what this gives with ultracompost; for the other compost
     * tiers, 20% of the table value rounded down is a reading (the Wiki gives no other column).
     */
    fun iasorChance(chance: Int): Int = maxOf(1, chance * 2 / 10)

    /**
     * Wiki "Disease (Farming)": "Players may treat plants in diseased herb, flower, allotment,
     * hops, hardwood tree, celastrus, belladonna, cactus, and mushroom patches with plant cure".
     */
    val plantCureKinds =
        setOf(
            Kind.Herb, Kind.Flower, Kind.Allotment, Kind.Hops, Kind.Hardwood, Kind.Celastrus,
            Kind.Belladonna, Kind.Cactus, Kind.Mushroom,
        )

    /**
     * Wiki "Disease (Farming)": "For diseased trees, fruit trees, spirit trees and bushes, the
     * player may use secateurs on the plant to trim the diseased branch".
     */
    val pruneKinds = setOf(Kind.Tree, Kind.FruitTree, Kind.SpiritTree, Kind.Bush)

    /**
     * Wiki "Disease (Farming)" (Mod Lenny, 4 June 2021): pruning succeeds 75% of the time ("a
     * straight 1/4 chance of 'There are still some diseased leaves left.'"), rolled out of 100.
     */
    const val PRUNE_SUCCESS_PERCENT = 75

    /**
     * Patches where a crop can turn diseased (a disease-rated crop grows there and the patch is
     * not disease-free): their stage locs get the Cure / Prune ops. The calquat patch grows only
     * the calquat (no Wiki rate).
     */
    fun diseaseReachable(patch: Patch): Boolean =
        patch.key !in diseaseFreePatches &&
            patch.kind in setOf(Kind.Herb, Kind.FruitTree, Kind.Tree) &&
            !patch.loc.startsWith("farming_calquat")

    /** The highest stage the 4-bit saved disease stage can hold. */
    const val MAX_DISEASE_STAGE = 15

    /**
     * Wiki "Disease (Farming)" table: "All Herbs", 3 cycles with a chance, 27/128, compost 14/128,
     * supercompost 6/128, ultracompost 3/128. Cache farming_herb_patch_N: diseased stages 1-3 at
     * 128 + 3 per herb in the multiloc's order (huasca sits at 173, so kwuarm+ follow avantoe),
     * dead herbs 170-172 for every herb.
     */
    private val HERB_CHANCES = listOf(27, 14, 6, 3)
    private val HERB_DISEASED =
        mapOf(
            "guam" to 128,
            "marrentill" to 131,
            "tarromin" to 134,
            "harralander" to 137,
            "ranarr" to 140,
            "toadflax" to 143,
            "irit" to 146,
            "avantoe" to 149,
            "kwuarm" to 152,
            "snapdragon" to 155,
            "cadantine" to 158,
            "lantadyme" to 161,
            "dwarf_weed" to 164,
            "torstol" to 167,
        )
    private const val HERB_DEAD = 170

    /**
     * Wiki table: "All Fruit trees", 18/128, 9/128, 4/128, 2/128, and "fruit trees can become
     * diseased in 4 of their 6 growth cycles". Which 4: stages 1-4 is this server's reading (the
     * cache has diseased variants for stages 1-5). Cache farming_fruit_tree_patch_N: stage s
     * diseased at seed + 12 + s, dead at seed + 18 + s (e.g. apple 8: 21-25 / 27-31).
     */
    private val FRUIT_TREE_CHANCES = listOf(18, 9, 4, 2)
    private val FRUIT_TREES = listOf("apple", "banana", "orange", "curry", "pineapple", "papaya", "palm", "dragonfruit")

    /**
     * Wiki table: "Maple Trees" 7 cycles 13/128, 7, 3, 2; "Magic Tree" 11 cycles 9/128, 5, 2, 1.
     * Cache farming_tree_patch_N: stage s diseased at seed + 64 + s, dead at seed + 128 + s (maple
     * 24: 89-95 / 153-159; magic 48: 113-123 / 177-187).
     */
    private val TREE_CHANCES = mapOf("maple" to listOf(13, 7, 3, 2), "magic" to listOf(9, 5, 2, 1))

    /**
     * Crops that can catch disease. Every other crop has no Wiki disease rate, so disease stays
     * off for it (tagged, one line per kind):
     * - no Wiki disease rate: allotments potato, onion, cabbage, tomato, sweetcorn, strawberry,
     *   watermelon;
     * - no Wiki disease rate: flowers marigold, rosemary, nasturtium, woad, limpwurt;
     * - no Wiki disease rate: hops barley, hammerstone, asgarnian, jute, yanillian;
     * - no Wiki disease rate: trees oak, willow, yew; the calquat; hardwoods teak, mahogany;
     *   the spirit tree; celastrus; the redwood;
     * - no Wiki disease rate: bushes redberry, cadavaberry, dwellberry, jangerberry, whiteberry
     *   (poison ivy: Wiki "Poison ivy bushes are immune to disease"); cactus, potato cactus;
     *   belladonna; bittercap;
     * - no Wiki disease rate: the anima plants attas, iasor, kronos.
     */
    val disease: Map<String, DiseaseSpec> by lazy {
        val byKey = crops.associateBy { it.key }
        val out = HashMap<String, DiseaseSpec>()
        for ((key, value) in HERB_DISEASED) {
            out[key] = DiseaseSpec(HERB_CHANCES, 1..3, value, HERB_DEAD)
        }
        for (key in FRUIT_TREES) {
            val seed = byKey.getValue(key).seedValue
            out[key] = DiseaseSpec(FRUIT_TREE_CHANCES, 1..4, seed + 13, seed + 19)
        }
        for ((key, chances) in TREE_CHANCES) {
            val crop = byKey.getValue(key)
            out[key] = DiseaseSpec(chances, 1 until crop.cycles, crop.seedValue + 65, crop.seedValue + 129)
        }
        out
    }

    /**
     * Wiki "Disease (Farming)", "Eliminating disease risk": the My Arm's herb patch (Troll
     * Stronghold) and the Harmony Island herb patch are disease-free. (Falador Park's tree patch
     * after the Falador elite diary: checked in [Farming], it needs the diary.)
     */
    val diseaseFreePatches = setOf("herb_troll_stronghold", "herb_harmony")

    /**
     * Wiki "Farming", "Disease-free patches": "With the elite tier of the Falador Diary complete,
     * the tree patch in Falador Park will no longer become diseased."
     */
    const val FALADOR_PARK_TREE = "tree_falador"
}
