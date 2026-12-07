package org.rsmod.content.skills.agility

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.player.events.interact.LocContentEvents
import org.rsmod.api.player.events.interact.LocDefaultEvents
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.player.events.interact.LocUnimplementedEvents
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.events.EventBus
import org.rsmod.events.SuspendEvent
import org.rsmod.game.loc.LocEntity
import org.rsmod.game.loc.LocZoneKey
import org.rsmod.game.map.LocZoneStorage
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.map.CoordGrid

/**
 * Class-wide shortcut check (Ryan's Draynor underwall tunnel did nothing): every loc spawned in the
 * booted server's map with a shortcut op ("Climb-into", "Squeeze-past", "Jump", "Balance", ...) that
 * the cache marks as an Agility shortcut (the minimap shortcut icon) or whose name says so
 * (`*_sc_*`, `*shortcut*`, `*diary*`, ...) must have a loc op script bound, asked of the live event
 * bus the way the interaction code asks it (type, content group, default, unimplemented, or an op
 * interceptor such as the door / ladder fallbacks). Unbound ones print as
 * `UNBOUND SHORTCUT <name> <id> op<n> '<text>' at x,z,level shape/angle/size` (real map coords:
 * the local xteas are empty, so positions only come from the booted server).
 */
class ShortcutBindingsTest {
    @Test
    fun GameTestState.`every map shortcut loc op is bound`() = runAdvancedGameTest { advanced ->
        val locTypes = cacheTypes.locs
        val storage = advanced.readOnly.locRegistry.zoneStorage()
        val bus = eventBus
        val shortcutIcons = shortcutIcons(locTypes)
        println("SHORTCUT ICONS: $shortcutIcons")

        val tsvNames = tsvShortcutLocs()
        val unbound = LinkedHashMap<String, MutableList<String>>()
        var checked = 0
        val allowed = sortedSetOf<String>()
        forEachLoc(storage) { entity, coords ->
            val base = locTypes.getOrDefault(entity.id, null) ?: return@forEachLoc
            val where =
                "${coords.x},${coords.z},${coords.level} shape=${entity.shape} angle=${entity.angle} " +
                    "size=${base.width}x${base.length}"
            val baseName = base.internalName ?: ""
            if (baseName in tsvNames || "diary" in baseName) {
                println("SHORTCUT LOC $baseName ${base.id} '${base.name}' at $where icon=${base.mapIcon}")
            }
            for (type in variants(locTypes, base)) {
                if (!isShortcut(type, shortcutIcons) && !isShortcut(base, shortcutIcons)) continue
                for (op in 1..5) {
                    val text = type.op.getOrNull(op - 1)?.trim() ?: continue
                    if (text.lowercase() !in VERBS) continue
                    checked++
                    if (bus.handled(type, op) || (type !== base && bus.handled(base, op))) continue
                    if (OpInterceptors.auditLoc(type, entity.shape, coords, op) != null) continue
                    val name = type.internalName ?: "loc_${type.id}"
                    if (allowlisted(name) != null) {
                        allowed += name
                        continue
                    }
                    val key = "$name ${type.id} op$op '$text'"
                    unbound.getOrPut(key) { mutableListOf() } += "$where icon=${type.mapIcon} '${type.name}'"
                }
            }
        }
        println(
            "SHORTCUT BINDINGS: checked $checked shortcut ops, ${unbound.size} unbound loc ops, " +
                "${allowed.size} allowlisted"
        )
        for (name in allowed) println("ALLOWLISTED SHORTCUT $name: ${allowlisted(name)}")
        for ((key, spots) in unbound) {
            for (spot in spots) println("UNBOUND SHORTCUT $key at $spot")
        }
        assertTrue(checked > 0) { "No shortcut locs found in the map." }
        assertTrue(unbound.isEmpty()) {
            "Unbound shortcut loc ops (add an agility.tsv row or allowlist a verified non-shortcut):\n" +
                unbound.keys.joinToString("\n")
        }
    }

    /**
     * Wider sweep (2026-11-29: the strict runner reported the Giants' Plateau rocks unclimbable):
     * every spawned loc with a crossing-type op (Climb*, Jump*, Squeeze*, Crawl*, Cross, Balance*,
     * Swing*, Shimmy, Vault, Leap, Hop, Walk-across ...), whatever its name or minimap icon, must be
     * bound (as above) or allowlisted by name prefix with the reason ([WIDE_ALLOWLIST]). Ladders,
     * stairs, doors and gates are left to the op interceptors. Prints
     * `UNBOUND CROSSING <name> <id> op<n> '<text>' at ...` and a per-prefix count.
     */
    @Test
    fun GameTestState.`every map loc with a crossing op is bound`() = runAdvancedGameTest { advanced ->
        val locTypes = cacheTypes.locs
        val storage = advanced.readOnly.locRegistry.zoneStorage()
        val bus = eventBus
        val unbound = LinkedHashMap<String, MutableList<String>>()
        val allowed = sortedSetOf<String>()
        var checked = 0
        forEachLoc(storage) { entity, coords ->
            val base = locTypes.getOrDefault(entity.id, null) ?: return@forEachLoc
            val where = "${coords.x},${coords.z},${coords.level} shape=${entity.shape} angle=${entity.angle}"
            for (type in variants(locTypes, base)) {
                val name = type.internalName ?: "loc_${type.id}"
                if (WIDE_EXCLUDED.containsMatchIn(name) || WIDE_EXCLUDED.containsMatchIn(type.name.lowercase())) continue
                for (op in 1..5) {
                    val text = type.op.getOrNull(op - 1)?.trim()?.lowercase() ?: continue
                    if (!isCrossingVerb(text)) continue
                    checked++
                    if (bus.handled(type, op) || (type !== base && bus.handled(base, op))) continue
                    if (OpInterceptors.auditLoc(type, entity.shape, coords, op) != null) continue
                    if (allowlisted(name) != null || wideAllowlisted(name) != null) {
                        allowed += name
                        continue
                    }
                    unbound.getOrPut("$name ${type.id} op$op '$text'") { mutableListOf() } += "$where '${type.name}'"
                }
            }
        }
        println("CROSSING BINDINGS: checked $checked crossing ops, ${unbound.size} unbound, ${allowed.size} allowlisted")
        val prefixes = unbound.keys.groupingBy { it.substringBefore(' ').split('_').take(2).joinToString("_") }.eachCount()
        for ((prefix, count) in prefixes.entries.sortedByDescending { it.value }) println("UNBOUND CROSSING PREFIX $prefix $count")
        for ((key, spots) in unbound) println("UNBOUND CROSSING $key at ${spots.first()} (${spots.size} spawns)")
        assertTrue(checked > 0) { "No crossing locs found in the map." }
        assertTrue(unbound.isEmpty()) {
            "Unbound crossing loc ops (bind, add an agility.tsv row, or allowlist with the reason):\n" +
                unbound.keys.joinToString("\n")
        }
    }

    private fun isCrossingVerb(text: String): Boolean =
        text in WIDE_VERBS || WIDE_VERB_PREFIXES.any { text.startsWith(it) }

    /** Map element ids the cache puts on the agility.tsv shortcut locs (the shortcut minimap icons). */
    private fun shortcutIcons(locTypes: LocTypeList): Set<Int> {
        val names = tsvShortcutLocs()
        val icons = HashMap<Int, Int>()
        for (type in locTypes.values) {
            if (type.internalName in names && type.mapIcon > 0) {
                icons[type.mapIcon] = (icons[type.mapIcon] ?: 0) + 1
            }
        }
        return icons.keys
    }

    /** Loc names of the agility.tsv shortcut rows (read here: AgilityData is internal to main). */
    private fun tsvShortcutLocs(): Set<String> {
        val stream = checkNotNull(Agility::class.java.getResourceAsStream("agility.tsv"))
        return stream.bufferedReader().useLines { lines ->
            lines
                .filter { it.startsWith("shortcut	") }
                .flatMap { it.split('	')[1].split(',') }
                .toSet()
        }
    }

    private fun isShortcut(type: UnpackedLocType, icons: Set<Int>): Boolean {
        if (type.mapIcon > 0 && type.mapIcon in icons) return true
        val name = type.internalName ?: return false
        if (EXCLUDED_NAME.containsMatchIn(name) || EXCLUDED_NAME.containsMatchIn(type.name.lowercase())) {
            return false
        }
        return SHORTCUT_NAME.containsMatchIn(name)
    }

    private fun LocRegistry.zoneStorage(): LocZoneStorage {
        val field = LocRegistry::class.java.getDeclaredField("locZones")
        field.isAccessible = true
        return field.get(this) as LocZoneStorage
    }

    private inline fun forEachLoc(storage: LocZoneStorage, action: (LocEntity, CoordGrid) -> Unit) {
        for (map in listOf(storage.mapLocs, storage.spawnedLocs)) {
            map.forEachZone { zone, zoneLocs ->
                val iter = zoneLocs.byte2IntEntrySet().iterator()
                while (iter.hasNext()) {
                    val entry = iter.next()
                    val key = LocZoneKey(entry.byteKey)
                    val coords = CoordGrid(zone.x * 8 + key.x, zone.z * 8 + key.z, zone.level)
                    action(LocEntity(entry.intValue), coords)
                }
            }
        }
    }

    private fun variants(locTypes: LocTypeList, type: UnpackedLocType): List<UnpackedLocType> {
        if (type.multiLoc.isEmpty() && type.multiLocDefault <= 0) return listOf(type)
        val ids = type.multiLoc.map { it.toInt() and 0xFFFF } + type.multiLocDefault
        return listOf(type) + ids.distinct().mapNotNull { locTypes.getOrDefault(it, null) }
    }

    private fun EventBus.has(type: Class<out SuspendEvent<*>>, key: Int): Boolean =
        @Suppress("UNCHECKED_CAST") contains(type as Class<SuspendEvent<*>>, key)

    private fun EventBus.handled(type: UnpackedLocType, op: Int): Boolean {
        val i = op - 1
        return has(LOC_OP[i], type.id) ||
            has(LOC_AP[i], type.id) ||
            has(LOC_CONTENT_OP[i], type.contentGroup) ||
            has(LOC_CONTENT_AP[i], type.contentGroup) ||
            has(LOC_UNIMPLEMENTED[i], type.id) ||
            has(LOC_DEFAULT_OP[i], -1) ||
            has(LOC_DEFAULT_AP[i], -1)
    }

    private companion object {
        /** Op texts shortcuts use (ladders, stairs and doors are excluded by name below). */
        val VERBS =
            setOf(
                "climb-into", "climb-through", "climb-under", "climb-over", "climb", "climb-up",
                "climb-down", "climb-across", "squeeze-through", "squeeze-past", "squeeze-under",
                "squeeze-into", "crawl-through", "crawl-under", "jump", "jump-over", "jump-across",
                "jump-to", "jump-on", "jump-onto", "jump-from", "jump-in", "cross", "balance",
                "balance-across", "swing-on", "swing-across", "grab", "pass", "pass-through",
                "walk-across", "walk-along", "run-across", "shimmy", "vault", "leap", "enter",
                "use", "climb-on", "step", "step-on", "hop", "teeth-grip", "tightrope",
            )

        val SHORTCUT_NAME =
            Regex("""shortcut|(^|_)sc(_|$|\d)|diary|agility|steppingstone|stepping_stone|climbingrocks|climbing_rocks|handholds|crevice|underwall|under_wall""")

        val EXCLUDED_NAME = Regex("""ladder|stair|door|gate|trapdoor|hatch|portal|rooftops_|agilityarena|agility_pyramid|brimhaven_agility|gnome_|sepulchre|hallowed""")

        /**
         * Loc-name prefixes that match the class but stay unbound, with why: not a Wiki shortcut
         * (agility courses, boss / raid / instance mechanics), a quest or area that isn't built,
         * or a shortcut whose landing tiles can't be derived from the loc alone (first sweep,
         * CI run 46235676347).
         */
        val ALLOWLIST =
            linkedMapOf(
                // Not a Wiki shortcut: agility courses, minigames, boss / raid / instance mechanics.
                "prif_agility_" to "Prifddinas Agility Course (course, not built)",
                "shayzien_agility_up_" to "Shayzien Agility Course advanced tier (not built; the basic tier is agility.tsv course shayzien)",
                "varlamore_wyrm_agility_" to "Colossal Wyrm Agility Course (course, not built)",
                "peng_agility_" to "Penguin agility course (Cold War, not built)",
                "toa_" to "Tombs of Amascut (raid)",
                "league_6_yama_" to "Yama's lair (boss instance)",
                "yama_steppingstone" to "Yama's lair (boss instance)",
                "graveyard_por_" to "instance stepping stones (not a Wiki shortcut)",
                "scar_ventriculus" to "Scar boss arena (instance)",
                "hillgiant_boss_" to "Obor's lair (boss arena, not a Wiki shortcut)",
                "100_ilm_" to "Ape Atoll course area (not a Wiki shortcut)",
                "anglers_retreat_shortcut" to "Sailing island outcrop (not in the Wiki shortcut list)",
                "laguna_aurorae_shortcut" to "Sailing island outcrop (not in the Wiki shortcut list)",
                "morytania_climbingrocks_sc" to "not in the Wiki shortcut list",
                "area_sanguine_outer_crumble" to "Sanguinesti ruins jump 3604,3163 (restored by the LINK_BELOW map fix): not in the Wiki Shortcuts list, no Shortest Path row",
                "tlati_tree_area_shortcut" to "not in the Wiki shortcut list",
                "troll_mountain_shortcut" to "Death Plateau quest rocks (not in the Wiki shortcut list)",
                // Quest or area not built.
                "ds2_corsair_cove_shortcut" to "Corsair Cove rocks (10): single loc, landing tile",
                "ds2_ogre_corsair_dungeon_shortcut" to "Corsair Cove Dungeon pillar (15): landing tile",
                "ds2_" to "Dragon Slayer II (not built)",
                "ungael_" to "Ungael (Dragon Slayer II, not built)",
                "myq5_" to "Meiyerditch Laboratories (A Taste of Hope, not built)",
                "darkm_" to "Darkmeyer (Sins of the Father, not built)",
                "dt2_" to "Desert Treasure II areas (not built)",
                "moki_" to "Ruins of Mokhaiotl (The Final Dawn, not built)",
                "mourning_temple_" to "Temple of Light (Mourning's End Part II, not built)",
                "voros_" to "Vampyrium (The Blood Moon Rises, not built)",
                "vampyrium_" to "Vampyrium (The Blood Moon Rises, not built)",
                "bush_shortcut" to "Vampyrium (The Blood Moon Rises, not built)",
                "stalker_den_" to "Stalker Den (Shadows of Custodia, not built)",
                "tapoyauik_" to "post-quest chain (The Heart of Darkness, not built)",
                "elves_overpass_sc_rocks" to "Arandar rocks (Regicide, not built)",
                "prif_slayer_dungeon_shortcut" to "Iorwerth Dungeon (Song of the Elves, not built)",
                "viyeldi_" to "Viyeldi caves (Legends' Quest, not built)",
                "mos_les_" to "Mos Le'Harmless (Cabin Fever, not built)",
                "garden_trellis_" to "Varrock trellis (Garden of Tranquillity, not built)",
                // Real shortcuts whose landing tiles need in-game confirmation (multi-loc paths,
                // level-change climbs, far-apart tunnel pairs, single locs with no far side).
                "cof_" to "Chasm of Fire gaps / chain: per-platform landing tiles",
                "godwars_climbing_rocks" to "GWD handholds: multi-loc path, per-loc landing tiles",
                "slayertower_" to "Slayer Tower chains / ivy / window: level-change landing tiles",
                "swamp_cave_steppingstone" to "Lumbridge Swamp Caves stones: multi-stone path",
                "cavewall_shortcut_" to "Asgarnian Ice Dungeon tunnels: far-apart pair landing tiles",
                "motherlode_shortcut" to "Motherlode Mine dark tunnels: per-tunnel landing tiles",
                "karuulm_dungeon_shortcut_pipe" to "Karuulm Slayer Dungeon pipe: landing tile",
                "heroes_guild_shortcut" to "Heroes' Guild crevice: far-apart pair landing tiles",
                "wilderness_gwd_" to "Wilderness GWD crevices / jutting wall: landing tiles",
                "wilderness_deep_crevice" to "Deep Wilderness Dungeon crevice: landing tile",
                "wild_cave_agility_jump" to "Revenant Caves pillars: per-pillar landing tiles",
                "grimstone_shortcut" to "Grimstone ledges: landing tiles",
                "fairy_sc_juttingwall" to "Zanaris jutting walls (46 / 66): landing tiles",
                "archeuus_runestone_shortcut_boulder" to "dense essence boulder: single loc",
                "archeuus_runestone_shortcut_grey_shortcut_north" to "dense essence north: single loc",
            )

        val WIDE_VERB_PREFIXES = listOf("climb", "squeeze", "crawl", "jump", "balance", "swing", "shimmy", "vault", "leap")
        val WIDE_VERBS = setOf("cross", "hop", "walk-across", "walk-along", "run-across", "tightrope", "teeth-grip")

        /** Interceptor-owned (ladders, stairs, doors, gates, trapdoors, portals). */
        val WIDE_EXCLUDED = Regex("""ladder|stair|door|gate|trapdoor|hatch|portal""")

        /**
         * Name prefixes outside [ALLOWLIST] that the wide sweep leaves unbound, with why (first wide
         * sweep, CI 46303940822: 223 unbound loc ops). The "not built yet" shortcuts are the backlog.
         */
        val WIDE_ALLOWLIST =
            linkedMapOf(
                // Wiki agility shortcut, not built yet (backlog: needs Wiki level/xp + landing tiles)
                "gnome_stronghold_sc_rock_" to "Wiki agility shortcut, not built yet",
                "taverley_dragon_jump" to "Wiki agility shortcut, not built yet",
                "trollheim_wildy_climb_rocks" to "Wiki agility shortcut, not built yet",
                "yanille_wallclimb" to "Wiki agility shortcut, not built yet",
                "falador_wallclimb" to "Wiki agility shortcut, not built yet",
                "tlati_north_river_log_balance" to "Wiki agility shortcut, not built yet",
                "av_balance_" to "Wiki agility shortcut, not built yet",
                "av_scramble_" to "Wiki agility shortcut, not built yet",
                "av_tunnel_" to "Wiki agility shortcut, not built yet",
                "fossil_shortcut_basecamp_" to "Wiki agility shortcut, not built yet",
                "fossil_flora_swamp_fallen_trunk" to "Wiki agility shortcut, not built yet",
                "zeah_cata_stepstone" to "Wiki agility shortcut, not built yet",
                "champions_guild_stepstone" to "Wiki agility shortcut, not built yet",
                "pollnivneach_scramble_" to "Wiki agility shortcut, not built yet",
                "karuulm_wall_tunnel" to "Wiki agility shortcut, not built yet",
                "karuulm_lava_jump" to "Wiki agility shortcut, not built yet",
                "karuulm_safe_stepover" to "Wiki agility shortcut, not built yet",
                "ectopool_sc_" to "Wiki agility shortcut, not built yet",
                "karam_dungeon_" to "Wiki agility shortcut, not built yet",
                "eaglepeak_vines_patch" to "Wiki agility shortcut, not built yet",
                "wildclimbingrock" to "Wiki agility shortcut, not built yet",
                "climbingcaverocks" to "Wiki agility shortcut, not built yet",
                "caverockpile" to "Wiki agility shortcut, not built yet",
                "obstical_" to "Wiki agility shortcut, not built yet",
                "swamp_bridge1" to "Wiki agility shortcut, not built yet",
                "balancing_ledge3" to "Wiki agility shortcut, not built yet",
                "climbing_tree2" to "Wiki agility shortcut, not built yet",
                "kharid_poshwall_topless" to "Wiki agility shortcut, not built yet",
                "dorgesh_cave_juttingwall" to "Wiki agility shortcut, not built yet",
                "dorgesh_caves_" to "Wiki agility shortcut, not built yet",
                "dorgesh_cablebalance_start" to "Wiki agility shortcut, not built yet",
                "wyrmscraig_cathedral_pew_broken_climb" to "Wiki agility shortcut, not built yet",
                // Agility course or minigame obstacle (course not built / minigame-owned)
                "werewolf_" to "Agility course or minigame obstacle",
                "wilderness_log_balance" to "Agility course or minigame obstacle",
                "castlewars_" to "Agility course or minigame obstacle",
                "pest_lander_gangplank" to "Agility course or minigame obstacle",
                "mm_jumping_square" to "Agility course or minigame obstacle",
                "brew_stepping_log" to "Agility course or minigame obstacle",
                "sinkingbarrel" to "Agility course or minigame obstacle",
                "anchor_middle" to "Agility course or minigame obstacle",
                "monkeybars_end2" to "Agility course or minigame obstacle",
                "xmas20_" to "Agility course or minigame obstacle",
                "raids_" to "Agility course or minigame obstacle",
                "horror_jumping_spot" to "Agility course or minigame obstacle",
                // Boss / raid / dungeon entrance mechanic (not a crossing shortcut; owned by that content)
                "huey_fight_entrance_" to "Boss / raid / dungeon entrance mechanic",
                "karuulm_hydra_room_entrance" to "Boss / raid / dungeon entrance mechanic",
                "inferno_entrance" to "Boss / raid / dungeon entrance mechanic",
                "rat_boss_" to "Boss / raid / dungeon entrance mechanic",
                "wild_vetion_entrance" to "Boss / raid / dungeon entrance mechanic",
                "wild_boss_escape" to "Boss / raid / dungeon entrance mechanic",
                "kalphite_" to "Boss / raid / dungeon entrance mechanic",
                "godwars_" to "Boss / raid / dungeon entrance mechanic",
                "slayer_cave_kraken_hole" to "Boss / raid / dungeon entrance mechanic",
                "sailing_islands_dragon_island_dungeon_" to "Boss / raid / dungeon entrance mechanic",
                "royal_cave_exit_hole" to "Boss / raid / dungeon entrance mechanic",
                "royal_light_exit" to "Boss / raid / dungeon entrance mechanic",
                "sos_" to "Boss / raid / dungeon entrance mechanic",
                "soulbane_" to "Boss / raid / dungeon entrance mechanic",
                "cave_rock02_entrance01_gemstone" to "Boss / raid / dungeon entrance mechanic",
                "dream_cave_wall_entrance" to "Boss / raid / dungeon entrance mechanic",
                "brain_statue_" to "Boss / raid / dungeon entrance mechanic",
                "enakh_secret_boulder" to "Boss / raid / dungeon entrance mechanic",
                "luc2_raid_entry" to "Boss / raid / dungeon entrance mechanic",
                "route_treebase_initial" to "Boss / raid / dungeon entrance mechanic",
                "fossil_volcano_entrance" to "Boss / raid / dungeon entrance mechanic",
                "fossil_mining_start_exit" to "Boss / raid / dungeon entrance mechanic",
                "fossil_zipwire_start" to "Boss / raid / dungeon entrance mechanic",
                "fossil_jumpshroom" to "Boss / raid / dungeon entrance mechanic",
                "archeuus_library_railing_" to "Boss / raid / dungeon entrance mechanic",
                "viking_pike_defence_broken" to "Boss / raid / dungeon entrance mechanic",
                "bridgecollapsed" to "Boss / raid / dungeon entrance mechanic",
                // Quest content not built (quest obstacle)
                "mm2_" to "Quest content not built",
                "luc2_" to "Quest content not built",
                "my2arm_" to "Quest content not built",
                "myq3_" to "Quest content not built",
                "myq4_" to "Quest content not built",
                "regicide_" to "Quest content not built",
                "graveyard_" to "Quest content not built",
                "gy_" to "Quest content not built",
                "grim_" to "Quest content not built",
                "vmq4_" to "Quest content not built",
                "sote_" to "Quest content not built",
                "surok_" to "Quest content not built",
                "quest_lunar_" to "Quest content not built",
                "akd_" to "Quest content not built",
                "upass_" to "Quest content not built",
                "eyeglo_" to "Quest content not built",
                "fenk_" to "Quest content not built",
                "leviathan_" to "Quest content not built",
                "lotr_" to "Quest content not built",
                "fever_" to "Quest content not built",
                "vc_" to "Quest content not built",
                "xbows_" to "Quest content not built",
                "asc_troll_mountain" to "Quest content not built",
            )

        fun wideAllowlisted(name: String): String? =
            WIDE_ALLOWLIST.entries.firstOrNull { name.startsWith(it.key) }?.value

        fun allowlisted(name: String): String? =
            ALLOWLIST.entries.firstOrNull { name.startsWith(it.key) }?.value

        val LOC_OP =
            listOf(
                LocEvents.Op1::class.java,
                LocEvents.Op2::class.java,
                LocEvents.Op3::class.java,
                LocEvents.Op4::class.java,
                LocEvents.Op5::class.java,
            )
        val LOC_AP =
            listOf(
                LocEvents.Ap1::class.java,
                LocEvents.Ap2::class.java,
                LocEvents.Ap3::class.java,
                LocEvents.Ap4::class.java,
                LocEvents.Ap5::class.java,
            )
        val LOC_CONTENT_OP =
            listOf(
                LocContentEvents.Op1::class.java,
                LocContentEvents.Op2::class.java,
                LocContentEvents.Op3::class.java,
                LocContentEvents.Op4::class.java,
                LocContentEvents.Op5::class.java,
            )
        val LOC_CONTENT_AP =
            listOf(
                LocContentEvents.Ap1::class.java,
                LocContentEvents.Ap2::class.java,
                LocContentEvents.Ap3::class.java,
                LocContentEvents.Ap4::class.java,
                LocContentEvents.Ap5::class.java,
            )
        val LOC_UNIMPLEMENTED =
            listOf(
                LocUnimplementedEvents.Op1::class.java,
                LocUnimplementedEvents.Op2::class.java,
                LocUnimplementedEvents.Op3::class.java,
                LocUnimplementedEvents.Op4::class.java,
                LocUnimplementedEvents.Op5::class.java,
            )
        val LOC_DEFAULT_OP =
            listOf(
                LocDefaultEvents.Op1::class.java,
                LocDefaultEvents.Op2::class.java,
                LocDefaultEvents.Op3::class.java,
                LocDefaultEvents.Op4::class.java,
                LocDefaultEvents.Op5::class.java,
            )
        val LOC_DEFAULT_AP =
            listOf(
                LocDefaultEvents.Ap1::class.java,
                LocDefaultEvents.Ap2::class.java,
                LocDefaultEvents.Ap3::class.java,
                LocDefaultEvents.Ap4::class.java,
                LocDefaultEvents.Ap5::class.java,
            )
    }
}
