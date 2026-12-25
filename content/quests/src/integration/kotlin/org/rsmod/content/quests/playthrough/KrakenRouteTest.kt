@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import it.unimi.dsi.fastutil.shorts.ShortArrayList
import jakarta.inject.Inject
import java.io.File
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varps
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.kraken.KrakenScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The way to the Kraken on the real map with every live script (bosses specs/kraken.toml [arena], kraken/Kraken.kt's
 * cave handlers): from the Piscatoris Hunter area on foot to Kraken Cove's cave (found by its loc near the Wiki's
 * spot), through the cove to his room's crevice, whose Enter lands in his room, and the arena spawns him (on_entry)
 * with his four tentacles. Earth Wave by hand, from where the player walks to (the spell's range): each small
 * whirlpool raises its tentacle, then the large one raises him, and he is killed by spells as a player kills him
 * ([RealFight]: sharks below half health, nothing refilled but the runes); the kill counts. His room is multi-combat
 * ([KrakenMultiway], from multiway.json). The crevice's Use leads back to
 * the cove, and the cave's exit, beside where its entrance landed, back to the surface. Prints KRAKEN-CAVE: the caves'
 * tiles and landings as found on the map.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class KrakenRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - by the cove's cave and his crevice, his tentacles and him raised by spells, and back out`() {
        PlaythroughMode.strict = true
        val earthWave = cacheTypes.components.values.first { it.internalName == EARTH_WAVE }
        var world: GameTestScope? = null
        var caveIn = "?"
        var caveOut = "?"
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, KrakenMultiwayScript::class) {
                // A good way off on the surface, so the walk proves the cave joins the rest of the map.
                standAt(SURFACE_START, teleport = true)
                server("magic 99, slayer 87, hitpoints 99, Earth Wave's runes, sharks, Auto Retaliate off") { player ->
                    with(checkNotNull(world)) {
                        val shark = objTypes.values.first { it.internalName == FOOD }
                        for (slot in FOOD_SLOTS) player.inv[slot] = InvObj(shark, 1)
                        for (stat in listOf(stats.magic, stats.hitpoints)) {
                            player.setBaseLevel(stat, 99)
                            player.setCurrentLevel(stat, 99)
                        }
                        // Wiki: Slayer 87 to hurt him or his tentacles.
                        player.setBaseLevel(stats.slayer, SLAYER_LEVEL)
                        player.setCurrentLevel(stats.slayer, SLAYER_LEVEL)
                        player.setVarp(varps.option_nodef, 1)
                        for ((slot, rune) in listOf("earthrune", "airrune", "bloodrune").withIndex()) {
                            player.inv[slot] = InvObj(objTypes.values.first { it.internalName == rune }, RUNES)
                        }
                    }
                }
                // The cove's cave, found by its loc near the Wiki's spot (2278,3611), walked to and entered.
                locOp(CAVE, "Enter", near = CAVE_AT, radius = CAVE_RADIUS)
                expectNear(COVE_IN, radius = 0, walkable = true)
                server("where the cave entrance stands and where it landed") { player ->
                    caveIn = "${checkNotNull(world).locNear(CAVE, CAVE_AT)} landed ${player.coords}"
                }
                // Through the cove on foot to his room's crevice.
                locOp(ENTRANCE, "Enter", near = ENTRANCE_AT, radius = 1)
                expectNear(ROOM_LAND, radius = 0, walkable = true)
                server("each tentacle, then he, rises to a spell; then he is killed by spells, eating sharks") { player ->
                    val scope = checkNotNull(world)
                    val near = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).toList()
                    val krakens = near.filter { it.type.internalName == KRAKEN }
                    check(krakens.size == 1 && krakens[0].coords == SPAWN) { "want one Kraken at $SPAWN, found ${krakens.map { it.coords }}" }
                    val kraken = krakens[0]
                    val tentacles = near.filter { it.type.internalName == TENTACLE && it.hitpoints > 0 }
                    check(tentacles.size == 4) { "want 4 tentacles, found ${tentacles.map { it.coords }}" }
                    // The live data: multiway.json's Kraken box holds him, his tentacles and where the player stands.
                    val outside = (tentacles + kraken).filter { npc -> !KrakenMultiway.covers(npc.coords, npc.size) }
                    check(outside.isEmpty()) { "outside multiway.json's Kraken area ${KrakenMultiway.box}: ${outside.map { it.coords }}" }
                    check(KrakenMultiway.covers(player.coords, 1)) { "the player at ${player.coords} is outside ${KrakenMultiway.box}" }
                    var ticks = 0
                    var casts = 0
                    var lowest = player.hitpoints
                    fun castUntil(target: Npc, what: String, done: () -> Boolean) {
                        var t = 0
                        while (!done() && t++ < CAST_TICKS) {
                            with(scope) {
                                if (player.interaction == null) {
                                    casts++
                                    player.castOnNpc(target, earthWave)
                                }
                            }
                            scope.advance()
                            ticks++
                            lowest = minOf(lowest, player.hitpoints)
                            check(player.hitpoints > 0) { "the player died: $what" }
                        }
                        check(done()) {
                            "$what: not in $CAST_TICKS ticks; ${target.type.internalName} at ${target.coords} shown " +
                                "${target.transmog?.internalName}; the player at ${player.coords}, interaction ${player.interaction}"
                        }
                    }
                    for (tentacle in tentacles) castUntil(tentacle, "tentacle at ${tentacle.coords} rose") { tentacle.transmog == null }
                    castUntil(kraken, "he rose") { kraken.transmog == null }
                    val raised = ticks
                    // The kill as a player fights it (RealFight): Earth Wave clicked again whenever it stops, a shark
                    // below half health, nothing refilled but the runes.
                    val fight = RealFight(scope, food = FOOD, attack = { npc -> with(scope) { player.castOnNpc(npc, earthWave) } }, unarmed = true)
                    val kills = player.collectionLog.kills[KrakenScript.KEY] ?: 0
                    fight.fight(kraken, maxTicks = KILL_TICKS)
                    var waited = 0
                    while (player.collectionLog.kills[KrakenScript.KEY] != kills + 1 && waited++ < DEATH_TICKS) scope.advance()
                    check(player.collectionLog.kills[KrakenScript.KEY] == kills + 1) { "his kill didn't count: ${player.collectionLog.kills[KrakenScript.KEY]}" }
                    val result = fight.result
                    println(
                        "KRAKEN-ROUTE-FIGHT raised in $raised ticks ($casts casts, lowest ${minOf(lowest, result.lowest)}); kill: $result; " +
                            "the player at ${player.coords}"
                    )
                }
                locOp(EXIT, "Use", near = EXIT_AT, radius = 1)
                expectNear(COVE_LAND, radius = 0, walkable = true)
                // Back on foot to the cave's exit, which stands beside where the entrance landed.
                locOp(CAVE_EXIT, "Leave", near = COVE_IN, radius = CAVE_RADIUS)
                expectNear(SURFACE_LAND, radius = 0, walkable = true)
                server("where the cave exit stands and where it landed") { player ->
                    caveOut = "${checkNotNull(world).locNear(CAVE_EXIT, COVE_IN)} landed ${player.coords}"
                }
            }
        ) {
            world = this
        }
        println("KRAKEN-CAVE in=$caveIn out=$caveOut")
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /** The tile of the nearest [name] loc within [CAVE_RADIUS] of [at] in the world's locs, or "not found". */
    private fun GameTestScope.locNear(name: String, at: CoordGrid): String {
        for (r in 0..CAVE_RADIUS) for (dx in -r..r) for (dz in -r..r) {
            val tile = at.translate(dx, dz)
            if (findLocs(tile).any { locTypes[it].internalName == name }) return "$name at $tile"
        }
        return "$name not found within $CAVE_RADIUS of $at"
    }

    private companion object {
        /** The cove's cave (Wiki "Kraken Cove": south-west of the Piscatoris Fishing Colony, 2278,3611). */
        const val CAVE = "slayer_cave_kraken_maincave_entrance"
        const val CAVE_EXIT = "slayer_cave_kraken_maincave_exit"
        val CAVE_AT = CoordGrid(2278, 3611, 0)
        const val CAVE_RADIUS = 4
        /** kraken/Kraken.kt COVE_IN and COVE_OUT: where the entrance and exit land. */
        val COVE_IN = CoordGrid(2276, 9988, 0)
        val SURFACE_LAND = CoordGrid(2278, 3610, 0)
        /**
         * The Piscatoris Hunter area, the middle of the Wiki's map of it (x 2329, y 3585), where fairy ring AKQ leads
         * (Wiki "Eagles' Peak", "Copper longtail"): about 50 tiles from the cave, walked on foot.
         */
        val SURFACE_START = CoordGrid(2329, 3585, 0)
        const val ENTRANCE = "slayer_cave_kraken_boss_entrance"
        const val EXIT = "slayer_cave_kraken_boss_exit"
        const val KRAKEN = "slayer_kraken_boss"
        const val TENTACLE = "slayer_kraken_boss_tentacle"
        const val EARTH_WAVE = "magic_spellbook:earth_wave"
        /** specs/kraken.toml [arena]: the crevice (2280,10017, its tile's south edge) and the room's exit (2280,10021). */
        val ENTRANCE_AT = CoordGrid(2280, 10017, 0)
        val EXIT_AT = CoordGrid(2280, 10021, 0)
        /** specs/kraken.toml [arena]: entry land, exit land (in the cove), his spawn. */
        val ROOM_LAND = CoordGrid(2280, 10022, 0)
        val COVE_LAND = CoordGrid(2280, 10016, 0)
        val SPAWN = CoordGrid(2278, 10034, 0)
        const val SLAYER_LEVEL = 87
        const val RUNES = 500
        /** A cast every 5 ticks, the walk to range and the projectile: one target well within this. */
        const val CAST_TICKS = 40
        /** His 255 health at Earth Wave's pace (about 14 a cast every 5 ticks), with room to spare. */
        const val KILL_TICKS = 400
        /** His death sequence and the kill's count (NpcDeath, then the collection log). */
        const val DEATH_TICKS = 10
        /** Estimate (unsourced): a normal trip's food, sharks in the 17 slots after the runes. */
        const val FOOD = "shark"
        val FOOD_SLOTS = 3..19
    }
}

/**
 * multiway.json's "Kraken" area (the cache enricher's, which the live boot marks multiway: Wiki "Multicombat area", "Inner
 * Kraken Cove"), read from the file itself. The test map loads no map areas, so [KrakenMultiwayScript] marks it.
 */
internal object KrakenMultiway {
    private const val FILE = "api/cache-enricher/src/main/resources/org/rsmod/api/cache/enricher/map/area/multiway.json"

    /** Its x and z, from the polygon's corners (it must be one box). */
    val box: Pair<IntRange, IntRange> by lazy {
        val cwd = File(System.getProperty("user.dir")).absoluteFile
        val root = generateSequence(cwd) { it.parentFile }.firstOrNull { File(it, FILE).isFile } ?: error("no $FILE above $cwd")
        val text = File(root, FILE).readText()
        val start = text.indexOf("\"name\" : \"Kraken\"")
        check(start >= 0) { "no Kraken area in $FILE" }
        val end = text.indexOf("\"name\" :", start + 1).let { if (it < 0) text.length else it }
        val corners =
            Regex("\"x\"\\s*:\\s*(\\d+),\\s*\"z\"\\s*:\\s*(\\d+)").findAll(text.substring(start, end))
                .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
                .toList()
        val xs = corners.map { it.first }.toSet()
        val zs = corners.map { it.second }.toSet()
        check(corners.size == 4 && xs.size == 2 && zs.size == 2) { "the Kraken area isn't one box: $corners" }
        xs.min()..xs.max() to zs.min()..zs.max()
    }

    /** Every tile of a [size]-wide entity at [at] is inside it. */
    fun covers(at: CoordGrid, size: Int): Boolean =
        at.x >= box.first.first && at.x + size - 1 <= box.first.last && at.z >= box.second.first && at.z + size - 1 <= box.second.last

    fun zones(): Set<ZoneKey> = box.first.flatMap { x -> box.second.map { z -> ZoneKey.from(CoordGrid(x, z)) } }.toSet()
}

/**
 * Marks [KrakenMultiway]'s zones multiway in the test world's area index, as the live boot does from the cache. A zone
 * that holds exactly multiway already is left as it is, as the index takes each key once; anything else there fails
 * with what it found. Which world holds what: a world made by GameTestScope (the strict test's) binds a fresh, empty
 * index, so every zone is registered here; the shared base test world has the cache's areas, so its zones are kept.
 */
class KrakenMultiwayScript @Inject constructor(private val index: AreaIndex) : PluginScript() {
    override fun ScriptContext.startup() {
        val found = ShortArrayList()
        for (zone in KrakenMultiway.zones()) {
            found.clear()
            index.putAreas(zone.toCoords(), found)
            if (found.size == 1 && found.getShort(0).toInt() == areas.multiway.id) continue
            check(found.isEmpty()) { "zone $zone already has areas $found" }
            index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
        }
    }
}
