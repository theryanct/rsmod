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
import org.rsmod.content.bosses.moons.Moon
import org.rsmod.content.bosses.moons.MoonsOfPerilScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * The Eclipse Moon on the real map with every live script (bosses specs/eclipse_moon.toml, moons/MoonsOfPeril.kt,
 * moons/EclipseMoon.kt and the Lunar Chest): from the Neypotzli antechamber by the eclipse statue's Use into her chamber,
 * where the arena spawns her (on_entry) with her numbers as the spec has them, and out by the stairs' Quick-escape, and
 * in and out again by their Escape. In again, she is killed as a player kills her ([RealFight]: Attack clicked, food eaten, nothing refilled), standing on
 * Eyatlalli's glyph as it moves, behind the shield in her Searing Rays and clicking toward each clone in her Clones. Her
 * kill counts, the player stands in the next camp (the Earthbound Cavern: the Blood Moon isn't subdued), and the Lunar
 * Chest's Claim pays her once. Prints ECLIPSE-MOON-ROUTE-FIGHT with the kill's ticks and food.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class EclipseMoonRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - into her chamber and out, a real kill through both specials, and the Lunar Chest`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        var fought = "?"
        val subdued = cacheTypes.varbits.types.values.first { it.internalName == SUBDUED }
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, ChildInjectorProbe::class) {
                setVarp("option_nodef", 1)
                with(KIT) { pack() }
                server("the boss as the Wiki has her, no prayer flicked for the player") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                // Her light burns from entry: each way out starts from full health (the fight's own food stays for it).
                fun stairs(way: String) {
                    server("alive in her chamber before the stairs' $way") { player ->
                        println("ECLIPSE-MOON-ROUTE-STAIRS $way hp ${player.hitpoints} at ${player.coords}")
                        check(player.hitpoints > 0) { "dead before the stairs' $way" }
                        check(MoonsOfPerilScript.live?.fightOf(player) != null) { "not in her chamber at ${player.coords}" }
                    }
                    locOp(STAIRS, way, near = STAIRS_AT, radius = 2)
                    expectNear(ESCAPE_LAND, radius = 0, walkable = true)
                    server("health back after the stairs' $way") { player ->
                        with(checkNotNull(world)) { player.setCurrentLevel(stats.hitpoints, player.baseHitpointsLvl) }
                    }
                }
                standAt(ANTECHAMBER, teleport = true)
                locOp(STATUE, "Use", near = STATUE_AT, radius = 0)
                expectNear(CHAMBER_LAND, radius = 0, walkable = true)
                stairs("Quick-escape")
                // The stairs' other option, Escape (loc_transports_hand.tsv), leads to the same landing.
                standAt(ANTECHAMBER, teleport = true)
                locOp(STATUE, "Use", near = STATUE_AT, radius = 0)
                expectNear(CHAMBER_LAND, radius = 0, walkable = true)
                stairs("Escape")
                standAt(ANTECHAMBER, teleport = true)
                locOp(STATUE, "Use", near = STATUE_AT, radius = 0)
                expectNear(CHAMBER_LAND, radius = 0, walkable = true)
                server("she is killed as a player kills her, her kill counts and the player stands in the next camp") { player ->
                    val scope = checkNotNull(world)
                    var boss: Npc? = null
                    for (t in 1..SPAWN_TICKS) {
                        boss = scope.npcRepo.findAll(ZoneKey.from(Moon.Eclipse.southWest), 2).firstOrNull { it.type.internalName == MAIN && it.hitpoints > 0 }
                        if (boss != null) break
                        scope.advance()
                    }
                    val npc = checkNotNull(boss) { "she never came at ${Moon.Eclipse.southWest}" }
                    npc.infoProtocol = ShownNpcInfo
                    assertEquals(Moon.Eclipse.southWest, npc.coords, "her spawn")
                    // Her numbers as the spec has them (specs/eclipse_moon.toml [stats.normal]).
                    assertEquals(HITPOINTS, npc.hitpoints, "her hitpoints before the fight")
                    assertEquals(DEFENCE, npc.defenceLvl, "her defence before the fight")
                    val script = checkNotNull(MoonsOfPerilScript.live) { "the Moons' script isn't running" }
                    val kills = player.collectionLog.kills[KC_KEY] ?: 0
                    val moves = Moves(scope, script, npc)
                    val fight = RealFight(scope, food = KIT.gear.food, react = moves::react, eatBelow = EAT_BELOW)
                    try {
                        fight.fight(npc, KIT.pray, maxTicks = MAX_TICKS)
                    } finally {
                        println("ECLIPSE-MOON-ROUTE-SUPPLIES ${fight.result}; food left ${player.inv.count(fight.obj(KIT.gear.food))}; " +
                            "glyph steps ${moves.steps}, shield steps ${moves.shieldSteps}, clones faced ${moves.faced}; " +
                            "chains ${moves.chains}, specials ${moves.specials} (rays ${moves.rays}, clones ${moves.clones}); " +
                            "hp ${player.hitpoints}; her south-west ${npc.coords}")
                    }
                    assertEquals(Moon.Eclipse.southWest, npc.coords, "her south-west at the fight's end")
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
                    check(moves.rays >= 1) { "no Searing Rays in the kill" }
                    check(moves.clones >= 1) { "no Clones in the kill" }
                    check(moves.shieldSteps > 0) { "the player never kept behind the shield" }
                    check(moves.faced > 0) { "the player never faced a clone" }
                    fought = "${fight.result}; $KIT"
                    println("ECLIPSE-MOON-ROUTE-FIGHT $fought")
                }
                standAt(SHRINE_LAND, teleport = true)
                server("the pack has room for the chest: the food left goes; the chest is open") { player ->
                    val scope = checkNotNull(world)
                    // The chest opens once each Moon has a kill (LunarChestScript): the other two's come from their
                    // own routes.
                    for (other in listOf(Moon.Blood, Moon.Blue)) player.collectionLog.kills.putIfAbsent(other.kcName, 1)
                    for (i in player.inv.indices) if (player.inv[i]?.let { scope.objTypes[it].internalName } == KIT.gear.food) player.inv[i] = null
                }
                locOp(CHEST, "Claim", near = CHEST_AT, radius = 0)
                server("the Lunar Chest paid her once and cleared her mark") { player ->
                    val scope = checkNotNull(world)
                    check(player.vars[subdued] == 0) { "her mark stayed after the claim" }
                    val paid = player.inv.indices.mapNotNull { player.inv[it] }.filter { scope.objTypes[it].internalName != KIT.gear.food }
                    check(paid.isNotEmpty()) { "the chest paid nothing: ${player.inv.indices.mapNotNull { player.inv[it] }}" }
                    println("ECLIPSE-MOON-ROUTE-CHEST ${paid.map { "${scope.objTypes[it].internalName} x${it.count}" }}")
                }
            }
        ) {
            world = this
        }
        println("ECLIPSE-MOON-ROUTE $fought")
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /**
     * What a player does of their own against her (Wiki "Moons of Peril/Strategies", Eclipse Moon), by real clicks:
     * - outside her specials, stand on the glyph's tile beside her;
     * - in Searing Rays, keep to the tile behind the shield (one further out from her);
     * - in her Clones (bound), click toward each clone as it appears.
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
        var shieldSteps = 0
            private set
        var faced = 0
            private set
        var specials = 0
            private set
        var rays = 0
            private set
        var clones = 0
            private set
        var chains = 0
            private set
        /** How often [floor] lifted her health: the whole-quest playthrough checks it stays 0. */
        var floored = 0
            private set
        private var inSpecial = false
        private val answered = HashSet<Npc>()

        /**
         * The test's own hold on the kill: until both her specials have begun, her health never stays below [FLOOR] (a
         * quick kill could end before her second), so the kill always goes through both. Nothing else of hers is changed.
         */
        private fun floor() {
            if (!hold || (rays > 0 && clones > 0)) return
            if (boss.hitpoints in 1 until FLOOR) {
                boss.hitpoints = FLOOR
                floored++
            }
        }

        fun react(npc: Npc): Boolean {
            val fight = script.fightOf(boss) ?: return false
            val p = scope.player
            chains = fight.allAttacks
            val shield = script.shieldOf(fight)
            val bound = script.clonesOf(fight)
            if (fight.special && !inSpecial) {
                specials++
                if (shield != null) rays++ else clones++
            }
            inSpecial = fight.special
            floor()
            if (shield != null) {
                val behind = outward(shield.coords)
                if (p.coords != behind) {
                    with(scope) { p.moveGameClick(behind) }
                    shieldSteps++
                }
                return true
            }
            if (fight.special) {
                val clone = bound.firstOrNull { it !in answered }
                if (clone != null) {
                    answered += clone
                    with(scope) { p.moveGameClick(clone.coords) }
                    faced++
                }
                return true
            }
            answered.clear()
            val tile = attackTile(fight) ?: return false
            if (p.coords == tile) return false
            with(scope) { p.moveGameClick(tile) }
            steps++
            return true
        }

        /** The tile a step further from her than [tile] (diagonal at a corner). */
        private fun outward(tile: CoordGrid): CoordGrid {
            val sw = boss.coords
            val last = SIZE - 1
            val dx = if (tile.x < sw.x) -1 else if (tile.x > sw.x + last) 1 else 0
            val dz = if (tile.z < sw.z) -1 else if (tile.z > sw.z + last) 1 else 0
            return tile.translate(dx, dz)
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
         * Wiki "Moons of Peril/Strategies": a stab weapon against her 0 stab defence (her armour takes 6 off each hit);
         * the end game melee set is 99s. Food: an estimate of a trip. No prayer: her hits are typeless.
         */
        val KIT =
            FightKit(CombatGear.END_GAME_MELEE, "Wiki, Moons of Peril/Strategies: stab melee on the glyph (food an estimate)", food = 20)

        /** Our estimate of how a player eats here: above her three hits (32 at most), a clone (15) and the rays, with room. */
        const val EAT_BELOW = 60

        const val MAIN = "pmoon_boss_eclipse_moon"
        const val SIZE = 5
        const val HITPOINTS = 500
        const val DEFENCE = 60
        /** Her kill count's key: the collection log counts her under her child's name ("Eclipse Moon"), lower case. */
        const val KC_KEY = "eclipse moon"
        const val SUBDUED = "pmoon_boss_eclipse_dead"

        const val STATUE = "pmoon_entry_statue_eclipse"
        const val STAIRS = "pmoon_boss_exit_stairs"
        const val CHEST = "chest_sun01_default01"
        /** The antechamber's landing from the Neypotzli passage (NeypotzliPassagesTest's Eclipse pair). */
        val ANTECHAMBER = CoordGrid(1461, 9632, 0)
        val STATUE_AT = CoordGrid(1467, 9631, 0)
        /** specs/eclipse_moon.toml entry land. */
        val CHAMBER_LAND = CoordGrid(1486, 9628, 0)
        /** The stairs (loc_transports.tsv 53003 rows, 1474,9631-9633) and their Quick-escape's landing. */
        val STAIRS_AT = CoordGrid(1474, 9632, 0)
        val ESCAPE_LAND = CoordGrid(1441, 9637, 1)
        /** The Ancient Shrine's landing from the Ancient Prison's passage (loc_transports.tsv 51375) and its chest. */
        val SHRINE_LAND = CoordGrid(1513, 9563, 0)
        val CHEST_AT = CoordGrid(1512, 9579, 0)

        /** Her health held up to until both her specials have begun ([Moves.floor]): above a few hits of the player's. */
        const val FLOOR = 100
        const val SPAWN_TICKS = 10
        /** Her 500 hitpoints less 6 a hit, her specials: with room. */
        const val MAX_TICKS = 4000
        const val DEATH_TICKS = 30
        const val CAMP_TICKS = 15
    }
}
