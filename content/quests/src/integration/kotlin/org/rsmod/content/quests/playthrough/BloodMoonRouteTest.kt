@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.moons.BloodMoon
import org.rsmod.content.bosses.moons.LunarChestScript
import org.rsmod.content.bosses.moons.Moon
import org.rsmod.content.bosses.moons.MoonsOfPerilScript
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Blood Moon on the real map with every live script (bosses specs/blood_moon.toml, moons/MoonsOfPeril.kt,
 * moons/BloodMoon.kt and the Lunar Chest): from the Neypotzli antechamber by the blood statue's Use into her chamber,
 * where the arena spawns her (on_entry) with her numbers as the spec has them, and out by the stairs' Quick-escape, and
 * in and out again by their Escape. In again, she is killed as a player kills her ([RealFight]: Attack clicked, food
 * eaten, nothing refilled), standing on Eyatlalli's glyph as it moves, stepping off the falling blood in her Blood Rain
 * and, in her Blood Jaguar, keeping to the glyph's outer tiles while the pools are up and stepping in as the jaguars
 * strike. Her kill counts and the player stands in the next camp (the Earthbound Cavern: the Blue Moon isn't
 * subdued). The Lunar Chest stays shut while the other Moons have no kill, then its Claim pays her once. Prints
 * BLOOD-MOON-ROUTE-FIGHT with the kill's ticks and food.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class BloodMoonRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    /**
     * Her spec's arena box (specs/blood_moon.toml [[1373,9612],[1407,9652]]) on the real map: every tile walkable from
     * her entry landing is inside it (her chamber is closed, the stairs' tile 1406,9632 in it), and nothing
     * walkable from the antechamber reaches into it. On the real map: 355 tiles, x 1381-1406, z 9621-9643.
     */
    @Test
    fun GameTestState.`her chamber is closed and inside her spec's arena box`() {
        val flags = checkNotNull(realCollision()) { "no real collision loaded" }
        val spec = BossSpecLoader.load(BloodMoon.KEY)
        val sw = checkNotNull(spec.arena.southWest)
        val ne = checkNotNull(spec.arena.northEast)
        fun inBox(c: CoordGrid) = c.x in sw.x..ne.x && c.z in sw.z..ne.z
        val chamber = fill(flags, CHAMBER_LAND)
        val xs = chamber.map { it.x }
        val zs = chamber.map { it.z }
        println("BLOOD-MOON-ROUTE-CHAMBER ${chamber.size} tiles, x ${xs.min()}..${xs.max()}, z ${zs.min()}..${zs.max()}")
        assertTrue(chamber.size < MAX_FILL) { "${chamber.size} tiles walkable from her landing: her chamber is open" }
        val outside = chamber.filterNot(::inBox)
        assertTrue(outside.isEmpty()) { "${outside.size} chamber tiles outside her box: ${outside.take(10)}" }
        assertTrue(STAIRS_AT in chamber) { "the stairs' tile $STAIRS_AT isn't walkable from her landing" }
        assertTrue(FIGHT_FLOOR in chamber) { "BloodMoonFightTest's floor tile $FIGHT_FLOOR isn't walkable from her landing" }
        val antechamber = fill(flags, ANTECHAMBER)
        assertTrue(CHAMBER_LAND !in antechamber) { "her chamber is walkable from the antechamber without the statue" }
        val reaching = antechamber.filter(::inBox)
        assertTrue(reaching.isEmpty()) { "${reaching.size} tiles in her box walkable from the antechamber: ${reaching.take(10)}" }
    }

    /** The tiles walkable from [from] (cardinal steps, the engine's step rules), within [FILL_RADIUS] of it. */
    private fun fill(flags: CollisionFlagMap, from: CoordGrid): Set<CoordGrid> {
        val steps = StepValidator(flags)
        val seen = hashSetOf(from)
        val queue = ArrayDeque(listOf(from))
        while (queue.isNotEmpty() && seen.size < MAX_FILL) {
            val at = queue.removeFirst()
            for ((dx, dz) in CARDINALS) {
                val next = at.translate(dx, dz)
                if (next in seen || next.chebyshevDistance(from) > FILL_RADIUS) continue
                if (!flags.isZoneAllocated(next.x, next.z, next.level) || !steps.canTravel(at.level, at.x, at.z, dx, dz)) continue
                seen += next
                queue += next
            }
        }
        return seen
    }

    @Test
    fun GameTestState.`strict - into her chamber and out, a real kill through both specials, and the Lunar Chest`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        var fought = "?"
        var packed = 0
        val subdued = cacheTypes.varbits.types.values.first { it.internalName == SUBDUED }
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, ChildInjectorProbe::class) {
                setVarp("option_nodef", 1)
                with(KIT) { pack() }
                server("the boss as the Wiki has her, no prayer flicked for the player") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                // Her glyph burns from entry: each way out starts from full health (the fight's own food stays for it).
                fun stairs(way: String) {
                    server("alive in her chamber before the stairs' $way") { player ->
                        println("BLOOD-MOON-ROUTE-STAIRS $way hp ${player.hitpoints} at ${player.coords}")
                        check(player.hitpoints > 0) { "dead before the stairs' $way" }
                        check(MoonsOfPerilScript.live?.fightOf(player) != null) { "not in her chamber at ${player.coords}" }
                    }
                    locOp(STAIRS, way, near = STAIRS_AT, radius = 2)
                    expectNear(ESCAPE_LAND, radius = 0, walkable = true)
                    server("health back after the stairs' $way") { player ->
                        with(checkNotNull(world)) { player.setCurrentLevel(stats.hitpoints, player.baseHitpointsLvl) }
                    }
                }
                fun enter() {
                    standAt(ANTECHAMBER, teleport = true)
                    locOp(STATUE, "Use", near = STATUE_AT, radius = 0)
                    expectNear(CHAMBER_LAND, radius = 0, walkable = true)
                }
                enter()
                stairs("Quick-escape")
                // The stairs' other option, Escape (loc_transports_hand.tsv), leads to the same landing.
                enter()
                stairs("Escape")
                enter()
                server("she is killed as a player kills her, her kill counts and the player stands in the next camp") { player ->
                    val scope = checkNotNull(world)
                    var boss: Npc? = null
                    for (t in 1..SPAWN_TICKS) {
                        boss = scope.npcRepo.findAll(ZoneKey.from(Moon.Blood.southWest), 2).firstOrNull { it.type.internalName == MAIN && it.hitpoints > 0 }
                        if (boss != null) break
                        scope.advance()
                    }
                    val npc = checkNotNull(boss) { "she never came at ${Moon.Blood.southWest}" }
                    npc.infoProtocol = ShownNpcInfo
                    assertEquals(Moon.Blood.southWest, npc.coords, "her spawn")
                    // Her numbers as the spec has them (specs/blood_moon.toml [stats.normal]).
                    assertEquals(HITPOINTS, npc.hitpoints, "her hitpoints before the fight")
                    assertEquals(DEFENCE, npc.defenceLvl, "her defence before the fight")
                    val script = checkNotNull(MoonsOfPerilScript.live) { "the Moons' script isn't running" }
                    val kills = player.collectionLog.kills[KC_KEY] ?: 0
                    val moves = Moves(scope, script, npc)
                    val fight = RealFight(scope, food = KIT.gear.food, react = moves::react, eatBelow = EAT_BELOW)
                    try {
                        fight.fight(npc, KIT.pray, maxTicks = MAX_TICKS)
                    } finally {
                        println("BLOOD-MOON-ROUTE-SUPPLIES ${fight.result}; food left ${player.inv.count(fight.obj(KIT.gear.food))}; " +
                            "glyph steps ${moves.steps}, rain steps ${moves.rainSteps}, jaguar steps in ${moves.stepsIn}; " +
                            "chains ${moves.chains}, specials ${moves.specials} (rain ${moves.rains}, jaguar ${moves.jaguars}); " +
                            "pool sets ${moves.poolSets}, jaguar attacks ${moves.cleaves}; hp ${player.hitpoints}; her south-west ${npc.coords}")
                    }
                    assertEquals(Moon.Blood.southWest, npc.coords, "her south-west at the fight's end")
                    var waited = 0
                    while (player.collectionLog.kills[KC_KEY] != kills + 1 && waited++ < DEATH_TICKS) scope.advance()
                    check(player.collectionLog.kills[KC_KEY] == kills + 1) { "her kill didn't count: ${player.collectionLog.kills}" }
                    check(player.vars[subdued] == 1) { "she isn't subdued" }
                    waited = 0
                    while (player.coords != MoonsOfPerilScript.EARTHBOUND_CAMP && waited++ < CAMP_TICKS) scope.advance()
                    check(player.coords == MoonsOfPerilScript.EARTHBOUND_CAMP) { "after her kill the player is at ${player.coords}" }
                    // Her specials come after every six of her chains (moons/MoonsOfPeril.kt): each one her chains started came,
                    // both kinds came (her health is held up until they have: [Moves.floor]), and each was answered.
                    val after = MoonsOfPerilScript.SPECIAL_AFTER
                    check(moves.chains >= after) { "only ${moves.chains} chains of hers in the kill: she never fought" }
                    check(moves.specials >= moves.chains / after - 1) { "${moves.specials} specials seen after ${moves.chains} chains" }
                    check(moves.rains >= 1) { "no Blood Rain in the kill" }
                    check(moves.jaguars >= 1) { "no Blood Jaguar in the kill" }
                    check(moves.rainSteps > 0) { "the player never stepped off the falling blood" }
                    check(moves.stepsIn > 0) { "the player never stepped in from a jaguar's strike" }
                    check(moves.cleaves > 0) { "no jaguar attacked in her Blood Jaguar" }
                    fought = "${fight.result}; $KIT"
                    println("BLOOD-MOON-ROUTE-FIGHT $fought")
                }
                standAt(SHRINE_LAND, teleport = true)
                server("the pack has room for the chest: the food left goes") { player ->
                    val scope = checkNotNull(world)
                    for (i in player.inv.indices) if (player.inv[i]?.let { scope.objTypes[it].internalName } == KIT.gear.food) player.inv[i] = null
                    packed = player.inv.indices.count { player.inv[it] != null }
                }
                // Wiki "Lunar Chest": "all Moons must be defeated once in order to unlock the chest for the first time".
                locOp(CHEST, "Claim", near = CHEST_AT, radius = 0)
                expectMessage(LunarChestScript.LOCKED_MESSAGE)
                server("the shut chest kept her mark and paid nothing; the other Moons' kills come from their own routes") { player ->
                    check(player.vars[subdued] == 1) { "the shut chest cleared her mark" }
                    check(player.inv.indices.count { player.inv[it] != null } == packed) { "the shut chest paid something" }
                    for (other in listOf(Moon.Blue, Moon.Eclipse)) player.collectionLog.kills.putIfAbsent(other.kcName, 1)
                }
                locOp(CHEST, "Claim", near = CHEST_AT, radius = 0)
                server("the Lunar Chest paid her once and cleared her mark") { player ->
                    val scope = checkNotNull(world)
                    check(player.vars[subdued] == 0) { "her mark stayed after the claim" }
                    val paid = player.inv.indices.mapNotNull { player.inv[it] }
                    check(paid.size > packed) { "the chest paid nothing" }
                    println("BLOOD-MOON-ROUTE-CHEST ${paid.map { "${scope.objTypes[it].internalName} x${it.count}" }}")
                }
            }
        ) {
            world = this
        }
        println("BLOOD-MOON-ROUTE $fought")
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /**
     * What a player does of their own against her (Wiki "Moons of Peril/Strategies", Blood Moon), by real clicks:
     * - outside her specials, stand on the glyph's tile beside her;
     * - in Blood Rain, step off any tile where blood falls or lies;
     * - in Blood Jaguar, keep to the glyph's outer tile while the pools are up and step to its inner tile as the jaguars
     *   strike (a click two ticks ahead: the step is walked the tick after the click, and her special reads the tile
     *   the tick after that).
     * True holds up the Attack click on her this tick (in a special: always, so no Attack click turns the player away).
     */
    internal class Moves(
        private val scope: GameTestScope,
        private val script: MoonsOfPerilScript,
        private val boss: Npc,
        /** The test's own hold on her health ([floor]); off in the whole-quest playthrough, which kills her plainly. */
        private val hold: Boolean = true,
    ) {
        var steps = 0
            private set
        var rainSteps = 0
            private set
        var stepsIn = 0
            private set
        var specials = 0
            private set
        var rains = 0
            private set
        var jaguars = 0
            private set
        var chains = 0
            private set
        var poolSets = 0
            private set
        var cleaves = 0
            private set
        /** How often [floor] lifted her health: the whole-quest playthrough checks it stays 0. */
        var floored = 0
            private set
        private var inSpecial = false

        /**
         * The test's own hold on the kill: until both her specials have begun, her health never stays below [FLOOR] (a
         * quick kill could end before her second), so the kill always goes through both. Nothing else of hers is changed.
         */
        private fun floor() {
            if (!hold || (rains > 0 && jaguars > 0)) return
            if (boss.hitpoints in 1 until FLOOR) {
                boss.hitpoints = FLOOR
                floored++
            }
        }

        fun react(npc: Npc): Boolean {
            val fight = script.fightOf(boss) ?: return false
            val p = scope.player
            chains = fight.allAttacks
            val jaguarCounts = script.jaguarCounts(fight, p)
            if (fight.special && !inSpecial) {
                specials++
                if (jaguarCounts != null) jaguars++ else rains++
            }
            inSpecial = fight.special
            floor()
            if (jaguarCounts != null) {
                poolSets = maxOf(poolSets, jaguarCounts.first)
                cleaves = maxOf(cleaves, jaguarCounts.second)
                val sigil = script.glyph(fight)
                val ahead = (script.bloodAge(fight) ?: 0) + 2
                val strike = script.jaguarCleaves(ahead)
                val tile = if (strike) BloodMoon.innerTile(Moon.Blood, sigil) else BloodMoon.outerTile(Moon.Blood, sigil)
                if (p.coords != tile) {
                    with(scope) { p.moveGameClick(tile) }
                    if (strike) stepsIn++
                }
                return true
            }
            if (fight.special) {
                val pools = script.bloodPools(fight)
                if (p.coords in pools) {
                    val clear = clearOf(pools)
                    if (clear != null) {
                        with(scope) { p.moveGameClick(clear) }
                        rainSteps++
                    }
                }
                return true
            }
            val tile = attackTile(fight) ?: return false
            if (p.coords == tile) return false
            with(scope) { p.moveGameClick(tile) }
            steps++
            return true
        }

        /** The nearest tile off [pools] within [CLEAR_RADIUS] of her 5x5 (the floor around her, as the glyph's). */
        private fun clearOf(pools: Set<CoordGrid>): CoordGrid? {
            val p = scope.player.coords
            val her = boss.coords
            for (r in 1..CLEAR_RADIUS) {
                for (dx in -r..r) for (dz in -r..r) {
                    val t = p.translate(dx, dz)
                    if (t in pools) continue
                    val out = maxOf(maxOf(0, her.x - t.x, t.x - (her.x + SIZE - 1)), maxOf(0, her.z - t.z, t.z - (her.z + SIZE - 1)))
                    if (out !in 1..CLEAR_RADIUS) continue
                    return t
                }
            }
            return null
        }

        /** The glyph's tile beside her 5x5 (not diagonal), nearest the player. */
        private fun attackTile(fight: MoonsOfPerilScript.Fight): CoordGrid? {
            val sw = script.glyph(fight)
            val her = boss.coords
            val tiles =
                (0 until MoonsOfPerilScript.GLYPH_SIZE).flatMap { dx -> (0 until MoonsOfPerilScript.GLYPH_SIZE).map { dz -> sw.translate(dx, dz) } }
                    .filter { t ->
                        val x = t.x - her.x
                        val z = t.z - her.z
                        (x in 0 until SIZE && (z == -1 || z == SIZE)) || (z in 0 until SIZE && (x == -1 || x == SIZE))
                    }
            return tiles.minByOrNull { it.chebyshevDistance(scope.player.coords) }
        }
    }

    private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    internal companion object {
        /**
         * Wiki "Moons of Peril/Strategies": melee on the glyph, defence against her healing hits; the end game melee set is
         * 99s (its rapier stabs; her slash defence of 0 would suit a slash weapon better). Food: an estimate of a trip. No
         * prayer: her hits are typeless.
         */
        val KIT =
            FightKit(CombatGear.END_GAME_MELEE, "Wiki, Moons of Peril/Strategies: melee on the glyph (food an estimate)", food = 20)

        /** Our estimate of how a player eats here: above her three hits (32 at most), her sap (15) and a pool, with room. */
        const val EAT_BELOW = 60

        const val MAIN = "pmoon_boss_blood_moon"
        const val SIZE = 5
        const val HITPOINTS = 500
        const val DEFENCE = 60
        /** Her kill count's key: the collection log counts her under her child's name ("Blood Moon"), lower case. */
        const val KC_KEY = "blood moon"
        const val SUBDUED = "pmoon_boss_blood_dead"

        const val STATUE = "pmoon_entry_statue_blood"
        const val STAIRS = "pmoon_boss_exit_stairs"
        const val CHEST = "chest_sun01_default01"
        /** The antechamber's landing from the Neypotzli passage (NeypotzliPassagesTest's Blood pair). */
        val ANTECHAMBER = CoordGrid(1418, 9632, 0)
        /** The blood statue (pmoon_entry_statue_blood, 51372): the map read's loc at 1410,9631. */
        val STATUE_AT = CoordGrid(1410, 9631, 0)
        /** specs/blood_moon.toml entry land. */
        val CHAMBER_LAND = CoordGrid(1390, 9628, 0)
        /** The tile before the stairs (loc 53003 at 1407,9631-9633; transport rows at 1406) and their Quick-escape's landing. */
        val STAIRS_AT = CoordGrid(1406, 9632, 0)
        /** BloodMoonFightTest's floor tile off the glyph (its FLOOR): walkable and reached from her landing. */
        val FIGHT_FLOOR = CoordGrid(1400, 9632, 0)
        val ESCAPE_LAND = CoordGrid(1441, 9637, 1)
        /** The Ancient Shrine's landing from the Ancient Prison's passage (loc_transports.tsv 51375) and its chest. */
        val SHRINE_LAND = CoordGrid(1513, 9563, 0)
        val CHEST_AT = CoordGrid(1512, 9579, 0)

        /** Her health held up to until both her specials have begun ([Moves.floor]): above a few hits of the player's. */
        const val FLOOR = 100
        const val CLEAR_RADIUS = 4
        val CARDINALS = listOf(0 to 1, 0 to -1, 1 to 0, -1 to 0)
        /** The fills' reach: past her box (35x41) from either start. */
        const val FILL_RADIUS = 48
        const val MAX_FILL = 4000
        const val SPAWN_TICKS = 10
        /** Her 500 hitpoints, her heals, her specials: with room. */
        const val MAX_TICKS = 5000
        const val DEATH_TICKS = 30
        const val CAMP_TICKS = 15
    }
}
