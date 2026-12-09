package org.rsmod.content.quests.worldcheck

import java.io.File
import kotlin.math.abs
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.playthrough.PlaythroughNames
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Every fishing spot spawn (npc types named "Fishing spot" / "Rod Fishing spot", in any `*.toml`
 * spawn file under `content/`) must stand on a tile a player can't walk on (water), checked against
 * the booted server's real map collision. Spots on walkable land are listed in the failure.
 */
class FishingSpotTilesTest {
    @Test
    fun GameTestState.`fishing spots spawn on water`() = runAdvancedGameTest { advanced ->
        val collision = advanced.readOnly.collision
        val spotNames = setOf("fishing spot", "rod fishing spot")
        val spawns = spawnFiles().flatMap(::parseSpawns)
        var checked = 0
        val onLand = mutableListOf<String>()
        for ((file, npc, coords) in spawns) {
            if (npc in exempt || exempt.any { it.endsWith("*") && npc.startsWith(it.dropLast(1)) }) continue
            val id = PlaythroughNames.npcOrNull(npc) ?: continue
            val type = cacheTypes.npcs[id] ?: continue
            if (type.name.lowercase() !in spotNames) continue
            val (level, x, z) = absolute(coords) ?: continue
            checked++
            val flags = collision[x, z, level]
            if (flags and (CollisionFlag.BLOCK_WALK or CollisionFlag.LOC) == 0) {
                onLand += "$npc at $coords ($x, $z, $level) in ${file.name}"
            }
        }
        println("FISHING SPOT TILES: checked $checked spawns, ${onLand.size} on walkable tiles")
        onLand.forEach { println("FISHING SPOT ON LAND: $it") }
        assertTrue(checked > 0) { "No fishing spot spawns found." }
        assertTrue(onLand.isEmpty()) { "Fishing spots on walkable tiles:\n" + onLand.joinToString("\n") }
    }

    /**
     * Ryan (Musa Point offered only Cage/Harpoon): every fishing location has each spot kind the
     * Wiki lists there. For each [wikiLocations] row, at least one spawn of one of the kind's npc
     * types must stand within [WIKI_PIN_RADIUS] tiles of one of its Wiki pins. Spots relocate, and
     * Wiki pins are the tiles a spot can occupy, not a concurrent count, so counts are not checked.
     *
     * Not covered (not generic npc spots, or not spawnable here): lantern and minnow spots,
     * river spots (scenery locs), instanced Iorwerth Camp, Hemenster (Fishing Contest), Enchanted
     * Valley (instance), Tutorial Island, the F2P-world-only Wilderness east coast cage spots
     * (members worlds have the dark crab spots there), and Sailing boat spots.
     */
    @Test
    fun `every fishing location has its wiki spot kinds`() {
        val spawns =
            spawnFiles().flatMap(::parseSpawns).mapNotNull { spawn -> absolute(spawn.coords)?.let { spawn.npc to it } }
        val missing = mutableListOf<String>()
        for (location in wikiLocations) {
            assertTrue(location.pins.isNotEmpty() && location.pins.size % 2 == 0) { "Bad pins for ${location.name}" }
            val pins = location.pins.toList().chunked(2)
            val found =
                spawns.any { (npc, tile) ->
                    val (level, x, z) = tile
                    npc in location.kind.types &&
                        level == location.level &&
                        pins.any { (px, pz) -> abs(x - px) <= WIKI_PIN_RADIUS && abs(z - pz) <= WIKI_PIN_RADIUS }
                }
            if (!found) missing += "${location.name}: no ${location.kind} spot near Wiki pins ${location.pins.toList()}"
        }
        println("FISHING SPOT KINDS: checked ${wikiLocations.size} Wiki locations, ${missing.size} missing")
        missing.forEach { println("FISHING SPOT KIND MISSING: $it") }
        assertTrue(missing.isEmpty()) { "Fishing locations missing a Wiki spot kind:\n" + missing.joinToString("\n") }
    }

    // Cache map spawns that sit on walkable collision by design: Lake Molch aerial spots
    // (the bird fishes, the lake surface is flat collision) and the lava/cave fish spots
    // (lava and cave pools are not collision-blocked in the cache). First run: ci 46226148882.
    private val exempt = setOf("fishing_spot_aerial*", "0_42_138_lavafish", "0_45_90_cavefish")

    private data class Spawn(val file: File, val npc: String, val coords: String)

    private fun spawnFiles(): List<File> {
        var dir: File? = File(".").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
        val root = checkNotNull(dir) { "Repo root not found from ${File(".").absolutePath}" }
        return File(root, "content")
            .walkTopDown()
            .filter { it.isFile && it.extension == "toml" && "${File.separator}build${File.separator}" !in it.path }
            .toList()
    }

    private fun parseSpawns(file: File): List<Spawn> {
        val out = mutableListOf<Spawn>()
        var npc: String? = null
        for (raw in file.readLines()) {
            val line = raw.trim()
            when {
                line.startsWith("[") -> npc = null
                line.startsWith("npc") && "=" in line -> npc = line.substringAfter("=").trim().trim('\'', '"')
                line.startsWith("coords") && "=" in line && npc != null ->
                    out += Spawn(file, npc, line.substringAfter("=").trim().trim('\'', '"'))
            }
        }
        return out
    }

    /** "level_mx_mz_lx_lz" -> (level, absolute x, absolute z). */
    private fun absolute(coords: String): Triple<Int, Int, Int>? {
        val parts = coords.split('_').mapNotNull(String::toIntOrNull)
        if (parts.size != 5) return null
        val (level, mx, mz, lx, lz) = parts
        return Triple(level, mx * 64 + lx, mz * 64 + lz)
    }

    /** Spot kinds: the cache npc types each Wiki "Fishing spot (...)" page lists (rev 243 ids). */
    private enum class Kind(vararg val types: String) {
        // Fishing spot (small net, bait)
        SMALL_NET_BAIT(
            "0_43_51_saltfish", "0_44_52_saltfish", "0_44_53_saltfish", "0_45_49_saltfish", "0_46_49_saltfish",
            "0_47_57_saltfish", "0_48_50_saltfish", "0_51_49_saltfish", "0_50_49_saltfish", "0_39_55_saltfish",
            "0_41_57_saltfish", "0_28_56_saltfish", "0_23_53_saltfish", "0_24_53_saltfish", "0_26_54_saltfish",
            "0_27_59_saltfish", "0_39_44_saltfish", "0_24_51_saltfish", "0_21_46_saltfish", "0_20_46_saltfish",
            "0_20_47_saltfish", "0_47_46_saltfish"
        ),
        // Fishing spot (cage, harpoon)
        CAGE_HARPOON(
            "0_40_53_rarefish", "0_44_53_rarefish", "0_45_49_rarefish", "52_59_rarefish", "0_40_60_rarefish",
            "0_41_57_rarefish", "0_37_59_lobster", "0_28_56_rarefish", "0_23_53_rarefish", "0_26_54_rarefish",
            "0_27_59_rarefish", "0_38_45_rarefish", "0_33_52_rarefish", "0_34_53_rarefish", "0_35_46_rarefish",
            "0_24_46_rarefish", "0_21_44_rarefish", "0_29_46_rarefish", "0_38_42_rarefish", "0_51_37_rarefish",
            "0_49_39_rarefish", "0_24_43_rarefish", "0_32_49_rarefish", "0_33_55_rarefish", "0_40_34_rarefish"
        ),
        // Fishing spot (big net, harpoon)
        BIG_NET_HARPOON(
            "0_40_53_memberfish", "0_44_53_memberfish", "0_33_51_memberfish", "0_41_57_memberfish",
            "0_54_49_memberfish", "0_55_49_memberfish", "0_43_42_memberfish", "0_42_42_memberfish", "0_37_59_tuna",
            "0_28_56_memberfish", "0_23_53_memberfish", "0_26_54_memberfish", "0_18_57_memberfish",
            "0_19_58_memberfish", "0_18_58_memberfish", "0_33_52_memberfish", "0_34_53_memberfish",
            "0_35_44_memberfish", "0_24_46_memberfish", "0_27_46_memberfish", "0_24_51_memberfish",
            "0_19_49_memberfish", "0_38_42_memberfish", "0_47_41_memberfish", "0_49_37_memberfish",
            "0_50_38_memberfish", "0_24_43_memberfish", "0_18_43_memberfish", "0_29_53_memberfish",
            "0_33_55_memberfish", "0_40_34_memberfish"
        ),
        // Rod Fishing spot (lure, bait)
        LURE_BAIT(
            "0_26_57_freshfish", "0_37_53_freshfish", "0_38_49_freshfish", "0_39_53_freshfish", "0_40_52_freshfish",
            "0_41_73_freshfish", "0_42_55_freshfish", "0_44_46_freshfish", "0_44_52_freshfish", "0_48_53_freshfish",
            "0_50_50_freshfish", "0_52_149_freshfish", "0_34_50_freshfish", "0_35_50_freshfish", "0_24_55_freshfish",
            "0_25_55_freshfish", "0_26_56_freshfish", "0_19_57_freshfish", "0_24_49_freshfish", "0_25_50_freshfish",
            "0_19_48_freshfish", "0_20_152_freshfish", "0_19_53_freshfish", "0_20_52_freshfish", "0_21_51_freshfish",
            "0_22_52_freshfish", "0_50_37_freshfish", "0_49_38_freshfish"
        ),
        // Fishing spot (barbarian)
        BARBARIAN(
            "0_39_54_brut_fishing_spot", "0_19_55_brut_fishing_spot"
        ),
        // Fishing spot (swamp)
        SLIMY_EEL(
            "0_54_53_slimey_eel", "0_53_53_slimey_eel", "0_53_51_slimey_eel"
        ),
        // Fishing spot (frog spawn, eels)
        FROG_SPAWN_EELS(
            "0_49_149_cavefish", "0_50_149_cavefish", "0_42_81_cavefish_east", "0_42_81_cavefish_west",
            "0_45_90_cavefish"
        ),
        // Fishing spot (lava eel)
        LAVA_EEL(
            "0_45_152_lavafish", "0_47_59_lavafish", "0_42_138_lavafish", "0_40_134_lavafish"
        ),
        // Fishing spot (sacred eel)
        SACRED_EEL(
            "snakeboss_fishingspot"
        ),
        // Rod Fishing spot (infernal eel)
        INFERNAL_EEL(
            "morulrek_eels_fishingspot"
        ),
        // Rod Fishing spot (anglerfish)
        ANGLERFISH(
            "piscariliusfish"
        ),
        // Fishing spot (dark crab)
        DARK_CRAB(
            "52_59_crabs", "49_61_crabs"
        ),
        // Fishing spot (karambwan)
        KARAMBWAN(
            "0_45_48_karambwan", "general_karambwan", "lubufu_karambwan"
        ),
        // Fishing spot (karambwanji)
        KARAMBWANJI(
            "0_43_47_karambwanji"
        );
    }

    private class WikiLocation(val name: String, val kind: Kind, val level: Int, vararg val pins: Int)

    /** Wiki LocLine pins per location and spot kind ([WikiLocation.pins] = x, z pairs). */
    private val wikiLocations =
        listOf(
            WikiLocation("Al Kharid", Kind.SMALL_NET_BAIT, 0, 3267, 3148, 3275, 3140),
            WikiLocation("Draynor Village", Kind.SMALL_NET_BAIT, 0, 3086, 3227, 3085, 3230),
            WikiLocation(
                "Lumbridge Swamp", Kind.SMALL_NET_BAIT, 0, 3246, 3155, 3240, 3147, 3240, 3146, 3244, 3150, 3245, 3152,
            ),
            WikiLocation("Musa Point", Kind.SMALL_NET_BAIT, 0, 2924, 3181, 2926, 3180, 2923, 3179),
            WikiLocation("West of Port Sarim", Kind.SMALL_NET_BAIT, 0, 2996, 3158, 2986, 3176),
            WikiLocation("Wilderness Bandit Camp", Kind.SMALL_NET_BAIT, 0, 3050, 3704),
            WikiLocation("West of Land's End", Kind.SMALL_NET_BAIT, 0, 1485, 3431, 1485, 3432, 1494, 3443),
            WikiLocation("Port Piscarilius", Kind.SMALL_NET_BAIT, 0, 1761, 3796, 1764, 3796, 1765, 3796),
            WikiLocation("Barbarian Outpost", Kind.SMALL_NET_BAIT, 0, 2498, 3547, 2511, 3562, 2516, 3575),
            WikiLocation("Catherby", Kind.SMALL_NET_BAIT, 0, 2838, 3431, 2836, 3431),
            WikiLocation("Entrana", Kind.SMALL_NET_BAIT, 0, 2875, 3342, 2876, 3331, 2877, 3331, 2877, 3342),
            WikiLocation("Southern Feldip Hills", Kind.SMALL_NET_BAIT, 0, 2515, 2838, 2509, 2838),
            WikiLocation("Fishing Platform", Kind.SMALL_NET_BAIT, 0, 2790, 3273, 2789, 3273, 2794, 3283, 2795, 3279),
            WikiLocation(
                "Hosidius", Kind.SMALL_NET_BAIT, 0, 1827, 3605, 1819, 3603, 1828, 3614, 1840, 3595, 1674, 3469,
                1675, 3469,
            ),
            WikiLocation("East of Land's End", Kind.SMALL_NET_BAIT, 0, 1536, 3414, 1542, 3417),
            WikiLocation("Rellekka", Kind.SMALL_NET_BAIT, 0, 2633, 3687, 2633, 3690, 2633, 3693),
            WikiLocation("Isle of Souls", Kind.SMALL_NET_BAIT, 0, 2161, 2782, 2162, 2782, 2164, 2782, 2166, 2781),
            WikiLocation("East of Stonecutter Outpost", Kind.SMALL_NET_BAIT, 0, 1776, 2984, 1774, 2989),
            WikiLocation("Shipwreck Cove", Kind.SMALL_NET_BAIT, 0, 1565, 3327, 1570, 3325),
            WikiLocation("Aldarin", Kind.SMALL_NET_BAIT, 0, 1313, 2962, 1313, 2959, 1375, 2986, 1382, 2987),
            WikiLocation("Kastori", Kind.SMALL_NET_BAIT, 0, 1324, 3011, 1336, 3010, 1341, 3009),
            WikiLocation("The Pandemonium", Kind.SMALL_NET_BAIT, 0, 3033, 2999, 3032, 2995, 3032, 2994),
            WikiLocation("Musa Point", Kind.CAGE_HARPOON, 0, 2923, 3180, 2925, 3181, 2926, 3179),
            WikiLocation("Corsair Cove Resource Area", Kind.CAGE_HARPOON, 0, 2453, 2891, 2456, 2893, 2458, 2890),
            WikiLocation("Gwenith", Kind.CAGE_HARPOON, 0, 2233, 3424, 2234, 3441, 2225, 3428, 2228, 3429),
            WikiLocation("West of Land's End", Kind.CAGE_HARPOON, 0, 1493, 3442),
            WikiLocation("Port Piscarilius", Kind.CAGE_HARPOON, 0, 1747, 3802, 1748, 3802),
            WikiLocation("Prifddinas Coast", Kind.CAGE_HARPOON, 0, 2163, 3365, 2165, 3374),
            WikiLocation(
                "Fishing Guild", Kind.CAGE_HARPOON, 0, 2599, 3419, 2602, 3426, 2603, 3419, 2604, 3417, 2604, 3426,
                2606, 3416, 2607, 3410, 2608, 3416, 2612, 3411, 2612, 3414, 2612, 3415,
            ),
            WikiLocation("Hosidius", Kind.CAGE_HARPOON, 0, 1841, 3627, 1842, 3619, 1668, 3475, 1672, 3469),
            WikiLocation("Jatizso", Kind.CAGE_HARPOON, 0, 2401, 3781, 2414, 3780, 2414, 3783, 2419, 3789, 2424, 3782),
            WikiLocation("Miscellania", Kind.CAGE_HARPOON, 0, 2572, 3860, 2577, 3854, 2582, 3851),
            WikiLocation("Rellekka", Kind.CAGE_HARPOON, 0, 2639, 3694, 2642, 3693, 2642, 3696, 2642, 3699),
            WikiLocation("Catherby", Kind.CAGE_HARPOON, 0, 2844, 3429, 2853, 3423),
            WikiLocation(
                "South of Ruins of Unkah", Kind.CAGE_HARPOON, 0, 3142, 2802, 3140, 2796, 3140, 2795, 3140, 2797,
                3142, 2805, 3142, 2806,
            ),
            WikiLocation("Isle of Souls", Kind.CAGE_HARPOON, 0, 2278, 2976, 2286, 2974),
            WikiLocation("Mistrock", Kind.CAGE_HARPOON, 0, 1370, 2843, 1378, 2841),
            WikiLocation("East of Sunset Coast", Kind.CAGE_HARPOON, 0, 1577, 2962, 1587, 2956, 1585, 2951),
            WikiLocation(
                "North of Shimmering Atoll", Kind.CAGE_HARPOON, 0, 1542, 2814, 1548, 2813, 1550, 2813, 1551, 2813,
                1549, 2807, 1551, 2807, 1557, 2805,
            ),
            WikiLocation(
                "Lledrith Island", Kind.CAGE_HARPOON, 0, 2075, 3185, 2075, 3187, 2075, 3188, 2081, 3195, 2084, 3196,
                2089, 3196, 2090, 3196,
            ),
            WikiLocation(
                "Drumstick Isle", Kind.CAGE_HARPOON, 0, 2131, 3542, 2139, 3536, 2140, 3536, 2135, 3537, 2130, 3546,
            ),
            WikiLocation(
                "Anglers' Retreat", Kind.CAGE_HARPOON, 0, 2464, 2712, 2464, 2713, 2465, 2701, 2465, 2702, 2465, 2703,
            ),
            WikiLocation("Vatrachos Island", Kind.CAGE_HARPOON, 0, 1893, 2970, 1897, 2971, 1901, 2976, 1901, 2977),
            WikiLocation(
                "East of The Great Conch", Kind.CAGE_HARPOON, 0, 3265, 2427, 3268, 2423, 3267, 2420, 3267, 2418,
                3268, 2415, 3269, 2412, 3270, 2410, 3270, 2408,
            ),
            WikiLocation(
                "North of The Great Conch", Kind.CAGE_HARPOON, 0, 3153, 2538, 3156, 2537, 3159, 2538, 3161, 2538,
                3163, 2539, 3167, 2540, 3170, 2541, 3172, 2542,
            ),
            WikiLocation("Wyrmscraig", Kind.CAGE_HARPOON, 0, 2573, 2219, 2577, 2219),
            WikiLocation("Gwenith", Kind.BIG_NET_HARPOON, 0, 2226, 3430, 2234, 3442, 2235, 3433, 2228, 3428),
            WikiLocation("West of Land's End", Kind.BIG_NET_HARPOON, 0, 1485, 3433),
            WikiLocation(
                "Prifddinas Coast", Kind.BIG_NET_HARPOON, 0, 2166, 3347, 2165, 3373, 2165, 3286, 2165, 3266, 2165, 3268,
            ),
            WikiLocation("Ape Atoll", Kind.BIG_NET_HARPOON, 0, 2780, 2741, 2694, 2706),
            WikiLocation(
                "Burgh de Rott", Kind.BIG_NET_HARPOON, 0, 3471, 3199, 3472, 3196, 3474, 3193, 3476, 3191, 3479, 3189,
                3482, 3186, 3484, 3185, 3486, 3184, 3489, 3184, 3490, 3183, 3492, 3181, 3494, 3178, 3527, 3169,
                3529, 3165, 3530, 3165, 3531, 3169, 3534, 3175, 3536, 3177, 3538, 3179, 3540, 3178, 3543, 3180,
            ),
            WikiLocation("Catherby", Kind.BIG_NET_HARPOON, 0, 2846, 3429, 2855, 3423, 2859, 3426),
            WikiLocation(
                "Around the Farming Guild", Kind.BIG_NET_HARPOON, 0, 1209, 3688, 1210, 3685, 1221, 3714, 1199, 3737,
                1209, 3753,
            ),
            WikiLocation(
                "Fishing Guild", Kind.BIG_NET_HARPOON, 0, 2601, 3422, 2602, 3412, 2602, 3415, 2605, 3420, 2605, 3424,
                2605, 3425,
            ),
            WikiLocation("Hosidius", Kind.BIG_NET_HARPOON, 0, 1829, 3610, 1830, 3618, 1676, 3489, 1678, 3492),
            WikiLocation(
                "Jatizso", Kind.BIG_NET_HARPOON, 0, 2403, 3778, 2409, 3780, 2409, 3783, 2419, 3783, 2422, 3789,
            ),
            WikiLocation("Rellekka", Kind.BIG_NET_HARPOON, 0, 2642, 3708, 2645, 3708, 2648, 3708, 2648, 3711),
            WikiLocation("Isle of Souls", Kind.BIG_NET_HARPOON, 0, 2280, 2837, 2288, 2847),
            WikiLocation("East of Stonecutter Outpost", Kind.BIG_NET_HARPOON, 0, 1771, 2966, 1773, 2974),
            WikiLocation("East of Sunset Coast", Kind.BIG_NET_HARPOON, 0, 1571, 2958, 1575, 2953, 1567, 2950),
            WikiLocation("Shipwreck Cove", Kind.BIG_NET_HARPOON, 0, 1594, 3296, 1588, 3300),
            WikiLocation("Tal Teklan", Kind.BIG_NET_HARPOON, 0, 1219, 3149, 1219, 3147),
            WikiLocation("Dognose Island", Kind.BIG_NET_HARPOON, 0, 3051, 2632, 3053, 2632, 3057, 2633),
            WikiLocation(
                "Drumstick Isle", Kind.BIG_NET_HARPOON, 0, 2159, 3540, 2159, 3538, 2158, 3546, 2158, 3547, 2159, 3541,
            ),
            WikiLocation("Laguna Aurorae", Kind.BIG_NET_HARPOON, 0, 1200, 2792, 1201, 2792, 1202, 2792, 1203, 2792),
            WikiLocation(
                "Anglers' Retreat", Kind.BIG_NET_HARPOON, 0, 2472, 2694, 2474, 2695, 2475, 2695, 2476, 2695, 2477, 2695,
            ),
            WikiLocation("Chinchompa Island", Kind.BIG_NET_HARPOON, 0, 1888, 3440, 1889, 3437, 1891, 3434, 1891, 3433),
            WikiLocation(
                "East of Shimmering Atoll", Kind.BIG_NET_HARPOON, 0, 1595, 2787, 1595, 2785, 1594, 2781, 1594, 2780,
                1587, 2777, 1587, 2776, 1587, 2774,
            ),
            WikiLocation(
                "The Great Conch", Kind.BIG_NET_HARPOON, 0, 3258, 2497, 3258, 2495, 3258, 2492, 3259, 2488, 3259, 2485,
                3260, 2481, 3260, 2479, 3260, 2476,
            ),
            WikiLocation(
                "The Summer Shore", Kind.BIG_NET_HARPOON, 0, 3198, 2373, 3191, 2376, 3187, 2378, 3180, 2381,
                3175, 2383, 3166, 2387, 3162, 2387,
            ),
            WikiLocation("Wyrmscraig", Kind.BIG_NET_HARPOON, 0, 2572, 2219, 2576, 2219),
            WikiLocation("Lumbridge in the river Lum", Kind.LURE_BAIT, 0, 3238, 3252, 3239, 3241),
            WikiLocation("Barbarian Village", Kind.LURE_BAIT, 0, 3104, 3424, 3110, 3434),
            WikiLocation(
                "South of Baxtorian Falls", Kind.LURE_BAIT, 0, 2508, 3421, 2527, 3412, 2530, 3412, 2533, 3410,
                2534, 3403, 2537, 3406,
            ),
            WikiLocation(
                "East of Iorwerth Camp", Kind.LURE_BAIT, 0, 2264, 3258, 2267, 3253, 2274, 3248, 2275, 3240, 2282, 3248,
            ),
            WikiLocation("Entrana", Kind.LURE_BAIT, 0, 2840, 3356, 2842, 3359, 2845, 3356, 2849, 3361),
            WikiLocation("South-east of the Farming Guild", Kind.LURE_BAIT, 0, 1271, 3707, 1273, 3707),
            WikiLocation("Fisher Realm", Kind.LURE_BAIT, 0, 2668, 4710, 2673, 4708, 2679, 4702),
            WikiLocation("Hosidius", Kind.LURE_BAIT, 0, 1714, 3607, 1715, 3612),
            WikiLocation("Iorwerth Camp", Kind.LURE_BAIT, 0, 2210, 3237, 2213, 3232, 2215, 3248, 2225, 3243),
            WikiLocation("North of Ardougne", Kind.LURE_BAIT, 0, 2561, 3374, 2566, 3370),
            WikiLocation("North of Seers' Village", Kind.LURE_BAIT, 0, 2714, 3532, 2714, 3533, 2716, 3530, 2718, 3529),
            WikiLocation("Observatory", Kind.LURE_BAIT, 0, 2461, 3150, 2462, 3145, 2465, 3156, 2468, 3157, 2474, 3153),
            WikiLocation("Port Piscarilius", Kind.LURE_BAIT, 0, 1720, 3683, 1721, 3686, 1724, 3685),
            WikiLocation("Shayzien", Kind.LURE_BAIT, 0, 1581, 3563, 1584, 3566, 1586, 3566),
            WikiLocation("Shilo Village (location)", Kind.LURE_BAIT, 0, 2855, 2974, 2855, 2977, 2856, 2974),
            WikiLocation(
                "South-western Tree Gnome Stronghold", Kind.LURE_BAIT, 0, 2382, 3414, 2383, 3418, 2385, 3410,
                2385, 3423, 2389, 3423, 2390, 3407, 2391, 3421,
            ),
            WikiLocation(
                "Varlamore in the river Ortus", Kind.LURE_BAIT, 0, 1553, 3188, 1550, 3186, 1625, 3237, 1623, 3233,
            ),
            WikiLocation(
                "Water Ravine Dungeon", Kind.LURE_BAIT, 0, 3350, 9567, 3354, 9566, 3356, 9566, 3360, 9567, 3362, 9588,
                3371, 9576, 3371, 9578,
            ),
            WikiLocation("South of Watson's house", Kind.LURE_BAIT, 0, 1644, 3558, 1650, 3558),
            WikiLocation("Stalker Den", Kind.LURE_BAIT, 0, 1323, 9782, 1317, 9785),
            WikiLocation("Custodia Pass", Kind.LURE_BAIT, 0, 1293, 3382, 1288, 3382),
            WikiLocation("Tlati Rainforest", Kind.LURE_BAIT, 0, 1263, 3131, 1266, 3132),
            WikiLocation("Nemus Retreat", Kind.LURE_BAIT, 0, 1394, 3313, 1394, 3310, 1397, 3305),
            WikiLocation(
                "The Great Conch", Kind.LURE_BAIT, 0, 3191, 2432, 3191, 2435, 3195, 2436, 3198, 2438, 3203, 2434,
                3206, 2431, 3211, 2426, 3213, 2422,
            ),
            WikiLocation(
                "Barbarian Outpost", Kind.BARBARIAN, 0, 2504, 3497, 2520, 3518, 2506, 3493, 2500, 3506, 2500, 3512,
            ),
            WikiLocation(
                "Mount Quidamortem", Kind.BARBARIAN, 0, 1266, 3541, 1272, 3546, 1272, 3547, 1261, 3542, 1253, 3542,
            ),
            WikiLocation(
                "North of the Abandoned Mine", Kind.SLIMY_EEL, 0, 3437, 3272, 3439, 3276, 3443, 3272, 3445, 3274,
                3440, 3271, 3440, 3280,
            ),
            WikiLocation(
                "Eastern Morytania", Kind.SLIMY_EEL, 0, 3490, 3444, 3481, 3437, 3482, 3430, 3479, 3434, 3483, 3449,
            ),
            WikiLocation(
                "Western Morytania", Kind.SLIMY_EEL, 0, 3431, 3415, 3425, 3410, 3434, 3417, 3425, 3407, 3424, 3409,
                3440, 3410,
            ),
            WikiLocation("Dorgesh-Kaan South Dungeon", Kind.FROG_SPAWN_EELS, 0, 2746, 5230, 2694, 5226),
            WikiLocation("Lumbridge Swamp Caves", Kind.FROG_SPAWN_EELS, 0, 3245, 9570, 3154, 9544),
            WikiLocation("Ruins of Camdozaal", Kind.FROG_SPAWN_EELS, 0, 2925, 5810),
            WikiLocation("Lava Maze", Kind.LAVA_EEL, 0, 3070, 3839),
            WikiLocation("Taverley Dungeon", Kind.LAVA_EEL, 0, 2889, 9766, 2890, 9766, 2891, 9766),
            WikiLocation("Charred Dungeon", Kind.LAVA_EEL, 0, 2724, 8845),
            WikiLocation("Wyrmscraig Cavern", Kind.LAVA_EEL, 0, 2611, 8598),
            WikiLocation("Zul-Andra", Kind.SACRED_EEL, 0, 2182, 3067, 2199, 3066),
            WikiLocation(
                "Mor Ul Rek", Kind.INFERNAL_EEL, 0, 2446, 5104, 2477, 5078, 2479, 5078, 2536, 5086, 2541, 5088,
            ),
            WikiLocation("Port Piscarilius", Kind.ANGLERFISH, 0, 1826, 3770, 1827, 3770, 1833, 3769),
            WikiLocation("Wilderness East Coast", Kind.DARK_CRAB, 0, 3349, 3793, 3350, 3817),
            WikiLocation("Wilderness Resource Area", Kind.DARK_CRAB, 0, 3181, 3926, 3183, 3926, 3185, 3926, 3187, 3927),
            WikiLocation("North-eastern Karamja", Kind.KARAMBWAN, 0, 2899, 3119, 2912, 3119, 2768, 3165, 2928, 3112),
            WikiLocation(
                "Holy Lake south of Tai Bwo Wannai Village", Kind.KARAMBWANJI, 0, 2791, 3019, 2801, 3010, 2807, 3021,
            ),
        )

    private companion object {
        // Authored (not Wiki): pin tolerance; spots relocate up to 5 tiles from their spawn.
        const val WIKI_PIN_RADIUS = 10
    }
}
