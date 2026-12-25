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
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.mimic.MimicScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The way to The Mimic on the real map with every live script (bosses specs/the_mimic.toml [arena]): from the street
 * outside Watson's house through its front door and up its stairs (strict walks, with their real clicks) to the strange
 * casket on the first floor; its Search lands in his room and brings him up at his spawn (on_entry). He is killed as a
 * player kills him ([RealFight]: the end game melee set, Attack clicked again whenever it stops, food below half
 * health, nothing refilled), his kill counts and his mahogany plank is picked up from the floor; the keyhole's Exit
 * leads back beside the casket, and the walk goes down and out again. Once the room is empty he goes. His room is
 * multi-combat ([MimicMultiway], from multiway.json), so his minions and he can attack the player together.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class MimicRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - up to the casket, in, he is killed and his plank taken, out by the keyhole and back down`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, MimicMultiwayScript::class) {
                standAt(STREET, teleport = true)
                with(KIT) { pack() }
                // Wiki Strategies, melee: "The player should enter the fight fully potted up", with Super strength and
                // Super attack potions; drunk outside the casket, as a player does before the Search (after the pack,
                // which sets the levels).
                for (potion in BOOSTS) {
                    give(potion)
                    heldOp(potion, "Drink")
                }
                server("the boss as the Wiki has him, no prayer flicked") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                locOp(CASKET, "Search", near = CASKET_AT, radius = 0)
                expectNear(ROOM_LAND, radius = 0, walkable = true)
                server("one Mimic at his spawn, killed by the player's blows; his kill counts") { player ->
                    val scope = checkNotNull(world)
                    val found = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).filter { it.type.internalName == MimicScript.MAIN }.toList()
                    check(found.size == 1 && found[0].coords == SPAWN) { "want one Mimic at $SPAWN, found ${found.map { it.coords }}" }
                    val boss = found[0]
                    check(MimicMultiway.covers(player.coords)) { "the player at ${player.coords} is outside ${MimicMultiway.box}" }
                    val kills = player.collectionLog.kills[KC_KEY] ?: 0
                    // Played as the Wiki's strategy says: keep Protect from Melee on, walk off the tiles his sweets are
                    // falling on, and leave his Third Age minions alone (nothing is gained by killing them). His tip: step out
                    // at once from under him. Each is a click on the floor beside him; Attack is clicked again once the walk
                    // ends.
                    var stepsOut = 0
                    var dodged = 0
                    val mimic = checkNotNull(MimicScript.live)
                    val taken = HashMap<String, Int>()
                    val previous = CombatHooks.listener
                    CombatHooks.listener = HitsBySource(player, boss, mimic, taken)
                    val fight =
                        RealFight(
                            scope,
                            food = KIT.gear.food,
                            tick = {
                                val falling = mimic.fallingOf(boss)
                                if (under(boss.coords, player.coords)) {
                                    stepsOut++
                                    with(scope) { player.moveGameClick(besideAvoiding(boss.coords, falling, player.coords)) }
                                } else if (player.coords in falling) {
                                    dodged++
                                    with(scope) { player.moveGameClick(besideAvoiding(boss.coords, falling, player.coords)) }
                                }
                                scope.advance()
                            },
                            // In a failure's message (a red's stdout isn't in the log).
                            story = { "damage taken by source $taken; dodged sweets $dodged times; stepped out $stepsOut times" },
                            // The Wiki's melee setup (Strategies): Protect from Melee until his sweets bring the Third Age
                            // Mage, then Protect from Magic (in run 51824329984 she gave 99 of the damage, the Ranger 29).
                            prayNow = { kept -> if (mimic.minionsOf(boss).any { it.type.internalName == MAGE }) MAGIC_PRAYER else kept },
                        )
                    try {
                        fight.fight(boss, KIT.pray, maxTicks = KILL_TICKS)
                    } finally {
                        CombatHooks.listener = previous
                        println("MIMIC-ROUTE-DAMAGE by source $taken; dodged sweets $dodged times")
                    }
                    var waited = 0
                    while (player.collectionLog.kills[KC_KEY] != kills + 1 && waited++ < DEATH_TICKS) scope.advance()
                    check(player.collectionLog.kills[KC_KEY] == kills + 1) { "his kill didn't count: ${player.collectionLog.kills}" }
                    println("MIMIC-ROUTE-FIGHT ${fight.result}; stepped out from under him $stepsOut times; $KIT")
                }
                // Noted drops are on by default (Feature.NotedDrops): his plank lies noted.
                pickUp(NOTED_PLANK, near = MIDDLE, radius = LOOT_RADIUS, placeIfMissing = false)
                expectCarrying(NOTED_PLANK)
                locOp(KEYHOLE, "Exit", near = KEYHOLE_AT, radius = 1)
                expectNear(OUT_LAND, radius = 0, walkable = true)
                standAt(STREET)
                server("the room empty, he is gone") { _ ->
                    val scope = checkNotNull(world)
                    var waited = 0
                    fun left() = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).filter { it.type.internalName == MimicScript.MAIN }.toList()
                    while (left().isNotEmpty() && waited++ < RESET_TICKS) scope.advance()
                    check(left().isEmpty()) { "he stayed after the room emptied: ${left().map { it.coords }}" }
                }
            }
        ) {
            world = this
        }
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /** [at] is under his 5x5 with its south-west tile [sw]. */
    private fun under(sw: CoordGrid, at: CoordGrid): Boolean =
        at.level == sw.level && at.x in sw.x until sw.x + SIZE && at.z in sw.z until sw.z + SIZE

    /**
     * A floor tile beside one of his sides (not a diagonal: his melee and the player's reach there), not [from], and no
     * sweet falling on it; the nearest to [from] first.
     */
    private fun besideAvoiding(sw: CoordGrid, falling: List<CoordGrid>, from: CoordGrid): CoordGrid {
        val beside =
            (0 until SIZE).flatMap { i -> listOf(sw.translate(i, -1), sw.translate(i, SIZE), sw.translate(-1, i), sw.translate(SIZE, i)) }
        return beside
            .filter { it.x in FLOOR_X && it.z in FLOOR_Z && it != from && it !in falling }
            .minByOrNull { it.chebyshevDistance(from) }
            ?: error("no free tile beside him at $sw (sweets on $falling)")
    }

    /** Every hit queued on [player] in the fight, by its source: his own by type, his minions by their npc. */
    private class HitsBySource(
        private val player: Player,
        private val boss: Npc,
        private val mimic: MimicScript,
        private val taken: MutableMap<String, Int>,
    ) : CombatListener {
        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target !== player || hit.damage <= 0) return
            val source =
                when {
                    !hit.isFromNpc -> "other"
                    hit.hitmark.npcSlot == boss.slotId -> if (hit.type == HitType.Typeless) "mimic sweets/stomp" else "mimic ${hit.type}"
                    else -> mimic.minionsOf(boss).firstOrNull { it.slotId == hit.hitmark.npcSlot }?.type?.internalName ?: "npc ${hit.hitmark.npcSlot}"
                }
            taken.merge(source, hit.damage, Int::plus)
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {}

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {}

        override fun attackDelay(player: Player, cycles: Int) {}

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {}
    }

    private companion object {
        /** His size, and his room's floor (specs/the_mimic.toml [arena]: x 2713-2726, z 4314-4323). */
        const val SIZE = 5
        val FLOOR_X = 2713..2726
        val FLOOR_Z = 4314..4323
        const val CASKET = "trail_mimic_enabler"
        const val KEYHOLE = "mimic_door_light"
        const val NOTED_PLANK = "cert_plank_mahogany"
        /**
         * His kill count's key: his npc name, lowercased (CollectionLogScript; specs/the_mimic.toml kc_key), not the
         * spec's key "the_mimic" (run 51827378873: the kill was there, read under the wrong key).
         */
        const val KC_KEY = "the mimic"
        const val MAGE = "trail_mimic_spawn_mage"
        const val MAGIC_PRAYER = "protect_from_magic"
        /** Super attack and super strength, 4 doses each. */
        val BOOSTS = listOf("4dose2attack", "4dose2strength")
        /** The cache's map: the casket on Watson's first floor, over his front door (1645,3569); the keyhole in the room. */
        val CASKET_AT = CoordGrid(1645, 3569, 1)
        val KEYHOLE_AT = CoordGrid(2719, 4311, 1)
        /** South of Watson's front door (the door at 1645,3569 on level 0), on the grass. */
        val STREET = CoordGrid(1645, 3567, 0)
        /** specs/the_mimic.toml [arena]: entry land, spawn (his south-west tile), exit land. */
        val ROOM_LAND = CoordGrid(2719, 4314, 1)
        val SPAWN = CoordGrid(2718, 4317, 1)
        /** The middle of his 5x5 at his spawn, where his drops are looked for. */
        val MIDDLE = SPAWN.translate(2, 2)
        const val LOOT_RADIUS = 6
        val OUT_LAND = CoordGrid(1645, 3570, 1)
        /** The arena's inside check (every 4 ticks) and its reset, with room. */
        const val RESET_TICKS = 12
        /** His 230 health at the rapier's pace, his minions about, with room to spare. */
        const val KILL_TICKS = 800
        /** His death sequence and the kill's count (NpcDeath, then the collection log). */
        const val DEATH_TICKS = 12
        /**
         * Estimate (unsourced): a normal trip's food, after the end game set's own; 16, so the two potions fit (with 20 the
         * pack was full: run 51825559492) and, with his plank picked up, a slot is left for the way down (with 18 the
         * inventory was full at the walk out, where the route takes a necklace of skills: run 51828484478).
         */
        val KIT =
            FightKit(
                CombatGear.END_GAME_MELEE,
                "Wiki The Mimic/Strategies: a high-levelled player in high-end gear; the end game set; his tip: pray melee",
                food = 16,
                pray = "protect_from_melee",
                restores = 4,
            )
    }
}

/**
 * multiway.json's "The Mimic" area (the cache enricher's, which the live boot marks multiway), read from the file itself.
 * The test map loads no map areas, so [MimicMultiwayScript] marks it.
 */
internal object MimicMultiway {
    private const val FILE = "api/cache-enricher/src/main/resources/org/rsmod/api/cache/enricher/map/area/multiway.json"
    const val LEVEL = 1

    /** Its x and z, from the polygon's corners (it must be one box, on [LEVEL]). */
    val box: Pair<IntRange, IntRange> by lazy {
        val cwd = File(System.getProperty("user.dir")).absoluteFile
        val root = generateSequence(cwd) { it.parentFile }.firstOrNull { File(it, FILE).isFile } ?: error("no $FILE above $cwd")
        val text = File(root, FILE).readText()
        val start = text.indexOf("\"name\" : \"The Mimic\"")
        check(start >= 0) { "no The Mimic area in $FILE" }
        val end = text.indexOf("\"name\" :", start + 1).let { if (it < 0) text.length else it }
        val part = text.substring(start, end)
        check(Regex("\"levels\"\\s*:\\s*\\[\\s*$LEVEL\\s*]").containsMatchIn(part)) { "The Mimic area isn't on level $LEVEL: $part" }
        val corners =
            Regex("\"x\"\\s*:\\s*(\\d+),\\s*\"z\"\\s*:\\s*(\\d+)").findAll(part).map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()
        val xs = corners.map { it.first }.toSet()
        val zs = corners.map { it.second }.toSet()
        check(corners.size == 4 && xs.size == 2 && zs.size == 2) { "The Mimic area isn't one box: $corners" }
        xs.min()..xs.max() to zs.min()..zs.max()
    }

    fun covers(at: CoordGrid): Boolean = at.level == LEVEL && at.x in box.first && at.z in box.second

    fun zones(): Set<ZoneKey> = box.first.flatMap { x -> box.second.map { z -> ZoneKey.from(CoordGrid(x, z, LEVEL)) } }.toSet()
}

/** Marks [MimicMultiway]'s zones multiway in the test world's area index, as KrakenMultiwayScript does for the Kraken. */
class MimicMultiwayScript @Inject constructor(private val index: AreaIndex) : PluginScript() {
    override fun ScriptContext.startup() {
        val found = ShortArrayList()
        for (zone in MimicMultiway.zones()) {
            found.clear()
            index.putAreas(zone.toCoords(), found)
            if (found.size == 1 && found.getShort(0).toInt() == areas.multiway.id) continue
            check(found.isEmpty()) { "zone $zone already has areas $found" }
            index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
        }
    }
}
