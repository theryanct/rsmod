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
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.hespori.HesporiScript
import org.rsmod.content.bosses.hespori.HesporiVarbits
import org.rsmod.content.bosses.hespori.HesporiVarps
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.game.area.AreaIndex
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The way to Hespori on the real map with every live script (bosses specs/hespori.toml [arena], hespori/Hespori.kt's
 * cave entrance): from outside the Farming Guild's cave entrance (where his arena's exit lands) through its Enter,
 * which lands in his cave ([HesporiScript.CAVE_IN]); the patch shows grown and its Harvest raises him (on_entry) with
 * his four flowers; the cave's Exit leads back out to the tile the walk started from.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class HesporiRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - into his cave, his Harvest raises him and his flowers, and back out`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(OUTSIDE, teleport = true)
                locOp(ENTRANCE, "Enter", near = ENTRANCE_AT, radius = 1)
                expectNear(HesporiScript.CAVE_IN, radius = 0, walkable = true)
                locOp(PATCH, "Harvest", near = PATCH_AT, radius = 0)
                server("one Hespori on the patch and four open flowers") { _ ->
                    val scope = checkNotNull(world)
                    val near = scope.npcRepo.findAll(ZoneKey.from(PATCH_AT), 2).toList()
                    val bosses = near.filter { it.type.internalName == HesporiScript.MAIN && it.hitpoints > 0 }
                    check(bosses.size == 1 && bosses[0].coords == PATCH_AT) { "want one Hespori at $PATCH_AT: ${bosses.map { it.coords }}" }
                    val flowers = near.filter { it.type.internalName == FLOWER && it.hitpoints > 0 }
                    check(flowers.size == 4) { "want 4 open flowers: ${flowers.map { it.coords }}" }
                }
                locOp(EXIT, "Exit", near = EXIT_AT, radius = 1)
                expectNear(OUTSIDE, radius = 0, walkable = true)
            }
        ) {
            world = this
        }
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /**
     * One real kill ([RealFight]): from the guild's courtyard through the west wing (65 Farming, the guild's own one-time
     * rule, kept) to the cave entrance, Harvest, then his flowers and he by clicked attacks, each time they open, eating
     * and praying as a player does; the kill counts, the patch turns dead, and Clear on the real map pays his loot.
     */
    @Test
    fun GameTestState.`strict - through the west wing, a real kill with his flowers, then Clear pays`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            // The cave is multiway (the cache's map areas, which the test map doesn't load): in single combat, his attacks
            // keep the player "already under attack" and every click on a flower that opened again is refused.
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, HesporiMultiwayScript::class) {
                combat = true
                setVarp("option_nodef", 1)
                server("the boss as the Wiki has him, no prayer flicked, and the west wing's 65 Farming") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                    with(checkNotNull(world)) {
                        player.setBaseLevel(stats.farming, FARMING)
                        player.setCurrentLevel(stats.farming, FARMING)
                    }
                }
                with(KIT) { pack() }
                standAt(COURTYARD, teleport = true)
                locOp(ENTRANCE, "Enter", near = ENTRANCE_AT, radius = 1)
                expectNear(HesporiScript.CAVE_IN, radius = 0, walkable = true)
                locOp(PATCH, "Harvest", near = PATCH_AT, radius = 0)
                server("his flowers, then he, by clicked attacks until he dies; the kill counts and the patch turns dead") { player ->
                    val scope = checkNotNull(world)
                    fun near() = scope.npcRepo.findAll(ZoneKey.from(PATCH_AT), 2).toList()
                    fun open() = near().filter { it.type.internalName == FLOWER && it.isSlotAssigned && it.hitpoints > 0 }
                    val boss =
                        checkNotNull(near().firstOrNull { it.type.internalName == HesporiScript.MAIN && it.hitpoints > 0 }) {
                            "no Hespori on the patch"
                        }
                    val kills = player.collectionLog.kills[HesporiScript.KEY] ?: 0
                    // He (not a flower) can't be hurt while a flower is open.
                    val fight = RealFight(scope, food = KIT.gear.food, safe = { it.type.internalName == HesporiScript.MAIN && open().isNotEmpty() })
                    var rounds = 0
                    while (boss.isSlotAssigned && boss.hitpoints > 0) {
                        check(rounds++ < ROUNDS) { "not dead after $ROUNDS rounds: hp ${boss.hitpoints}, ${fight.result}" }
                        // Each flower dies to one hit and never fights back.
                        for (flower in open()) fight.fight(flower, KIT.pray, maxTicks = FLOWER_TICKS, harmless = true)
                        // He, until he dies or his flowers open again.
                        fight.fight(boss, KIT.pray, maxTicks = MAX_TICKS, harmless = true) { it.hitpoints <= 0 || open().isNotEmpty() }
                    }
                    check(fight.result.attacked > 0) { "he never attacked: ${fight.result}" }
                    var waited = 0
                    while (player.collectionLog.kills[HesporiScript.KEY] != kills + 1 && waited++ < DEATH_TICKS) scope.advance()
                    check(player.collectionLog.kills[HesporiScript.KEY] == kills + 1) { "his kill didn't count" }
                    check(player.vars[HesporiVarps.dead] == 1) { "no kill owed: ${player.vars[HesporiVarps.dead]}" }
                    println("HESPORI-REAL-FIGHT ${fight.result}; $KIT")
                }
                locOp(PATCH, "Clear", near = PATCH_AT, radius = 0)
                server("Clear paid: an anima seed, nothing owed, the patch grown again") { player ->
                    val scope = checkNotNull(world)
                    val seeds = player.inv.objs.filterNotNull().count { scope.objTypes[it].internalName in ANIMA }
                    check(seeds > 0) { "no anima seed: ${player.inv.objs.filterNotNull().map { scope.objTypes[it].internalName }}" }
                    check(player.vars[HesporiVarps.dead] == 0) { "still owed after Clear" }
                    check(player.vars[HesporiVarbits.patch] == HesporiScript.PATCH_GROWN) { "patch ${player.vars[HesporiVarbits.patch]}" }
                }
                locOp(EXIT, "Exit", near = EXIT_AT, radius = 1)
                expectNear(OUTSIDE, radius = 0, walkable = true)
            }
        ) {
            world = this
        }
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    private companion object {
        /** FarmingGuildTiersTest: the courtyard, east of the west wing's gate line (x 1244). */
        val COURTYARD = CoordGrid(1247, 3729, 0)
        const val FARMING = 65
        /**
         * Estimate (no Wiki setup quoted): the medium melee set (70s) against his slash defence of 20, Protect from Magic
         * for his 14s, sharks.
         */
        val KIT =
            FightKit(
                CombatGear.MEDIUM_MELEE,
                "estimate: medium melee (70) on his slash defence 20, Protect from Magic for his magic",
                food = 16,
                pray = "protect_from_magic",
                restores = 4,
            )
        val ANIMA = setOf("attas_seed", "iasor_seed", "kronos_seed")
        const val ROUNDS = 6
        const val FLOWER_TICKS = 60
        const val MAX_TICKS = 3000
        /** His death animation and the kill's count (a wait, ended as soon as it counts). */
        const val DEATH_TICKS = 30
        const val ENTRANCE = "kebos_farming_guild_hespori_entrance"
        const val PATCH = "hespori_patch"
        const val EXIT = "hespori_cave_exit"
        const val FLOWER = "hespori_healer_active"
        /** The cache's map: the entrance (1231,3728), the patch (1246,10086, his spawn), the cave's exit (1242,10081). */
        val ENTRANCE_AT = CoordGrid(1231, 3728, 0)
        val PATCH_AT = CoordGrid(1246, 10086, 0)
        val EXIT_AT = CoordGrid(1242, 10081, 0)
        /** specs/hespori.toml exit land and safe_logout: just south of the entrance. */
        val OUTSIDE = CoordGrid(1231, 3727, 0)
    }
}

/**
 * The cache's multiway area "Hespori" (multiway.json), read from the file itself, its zones marked multiway in the test
 * world's area index as KrakenMultiwayScript does for the Kraken's cove (the test map loads no map areas).
 */
class HesporiMultiwayScript @Inject constructor(private val index: AreaIndex) : PluginScript() {
    override fun ScriptContext.startup() {
        val found = ShortArrayList()
        for (zone in zones()) {
            found.clear()
            index.putAreas(zone.toCoords(), found)
            if (found.size == 1 && found.getShort(0).toInt() == areas.multiway.id) continue
            check(found.isEmpty()) { "zone $zone already has areas $found" }
            index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
        }
    }

    private fun zones(): Set<ZoneKey> {
        val cwd = File(System.getProperty("user.dir")).absoluteFile
        val root = generateSequence(cwd) { it.parentFile }.firstOrNull { File(it, FILE).isFile } ?: error("no $FILE above $cwd")
        val text = File(root, FILE).readText()
        val start = text.indexOf("\"name\" : \"Hespori\"")
        check(start >= 0) { "no Hespori area in $FILE" }
        val end = text.indexOf("\"name\" :", start + 1).let { if (it < 0) text.length else it }
        val corners =
            Regex("\"x\"\\s*:\\s*(\\d+),\\s*\"z\"\\s*:\\s*(\\d+)").findAll(text.substring(start, end))
                .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
                .toList()
        val xs = corners.map { it.first }.toSet()
        val zs = corners.map { it.second }.toSet()
        check(corners.size == 4 && xs.size == 2 && zs.size == 2) { "the Hespori area isn't one box: $corners" }
        return (xs.min()..xs.max()).flatMap { x -> (zs.min()..zs.max()).map { z -> ZoneKey.from(CoordGrid(x, z)) } }.toSet()
    }

    private companion object {
        const val FILE = "api/cache-enricher/src/main/resources/org/rsmod/api/cache/enricher/map/area/multiway.json"
    }
}
