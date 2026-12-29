@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.annotations.InternalApi
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.muspah.PhantomMuspahScript
import org.rsmod.content.bosses.muspah.PhantomMuspahScript.State
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Phantom Muspah on the real map with every live script (bosses specs/phantom_muspah.toml, muspah/PhantomMuspah.kt):
 * from the Ghorrock Dungeon through the south-west crevice into his lair, where the arena spawns him (on_entry) with his
 * numbers as the spec has them. He is killed as a player kills him ([RealFight]: Attack clicked, food and prayer potions,
 * nothing refilled but the arrows), through his forms, specials, shockwave and shield, and his kill counts. Out by the
 * lair's crevice. Prints MUSPAH-ROUTE-FIGHT with the kill's ticks, food, doses and lowest health.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class PhantomMuspahRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - into his lair, a real kill through his shield, and back out`() = lair(SEEDS.first())

    /**
     * The lair step runs on its own seeded streams ([GameTestScope.VariableGameRandom.seeded], [seed]): with the shared
     * ones its rolls followed the tests run before it in the process, and it won or lost by them (r69 full run
     * 52454336640 lost at 147 of 850, main's nightly 52264655374 won with 5 anglerfish left). [SEEDS]: the first is the
     * one kept, not the best (the probe runs' results under all 10: the commit).
     */
    private fun GameTestState.lair(seed: Long) {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        val map = collision
        var fought = "?"
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, ChildInjectorProbe::class) {
                setVarp("option_nodef", 1)
                with(KIT) { pack() }
                server("the boss as the Wiki has him, no prayer flicked for the player") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                standAt(DUNGEON_LAND, teleport = true)
                locOp(LAIR_ENTRY, "Enter", near = LAIR_ENTRY_AT, radius = 0)
                expectNear(LAIR_LAND, radius = 0, walkable = true)
                server("he is killed as a player kills him, and his kill counts") { player ->
                    val scope = checkNotNull(world)
                    scope.random.seeded(seed, seed + TICKER_SEED) {
                        var boss: Npc? = null
                        for (t in 1..SPAWN_TICKS) {
                            boss = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 2).firstOrNull { it.type.internalName == PhantomMuspahScript.MAIN }
                            if (boss != null) break
                            scope.advance()
                        }
                        val npc = checkNotNull(boss) { "he never came at $SPAWN" }
                        // A test world shows no npc to anyone (NoopNpcInfo); live the player in his lair sees him.
                        npc.infoProtocol = ShownNpcInfo
                        assertEquals(SPAWN, npc.coords, "his spawn")
                        // His numbers as the spec has them (specs/phantom_muspah.toml [stats.normal]).
                        assertEquals(HITPOINTS, npc.hitpoints, "his hitpoints before the fight")
                        assertEquals(DEFENCE, npc.defenceLvl, "his defence before the fight")
                        val script = checkNotNull(PhantomMuspahScript.live) { "his script isn't running" }
                        val kills = player.collectionLog.kills[KC_KEY] ?: 0
                        val floorBefore = lairObjs(scope)
                        val probe = Probe(scope, npc, script)
                        val hide = Hide(scope, script, npc, map)
                        val fight =
                            RealFight(
                                scope,
                                food = KIT.gear.food,
                                // While he teleports about in his clouds the player may not reach him.
                                safe = { it.visType.internalName == TELEPORTING },
                                react = hide::react,
                                eatBelow = EAT_BELOW,
                                prayFor = probe::prayer,
                            )
                        val previous = CombatHooks.listener
                        CombatHooks.listener = probe
                        try {
                            fight.fight(npc, KIT.pray, maxTicks = MAX_TICKS)
                        } finally {
                            CombatHooks.listener = previous
                            if (npc.isSlotAssigned && npc.hitpoints > 0) clean(scope, npc, map)
                            println("MUSPAH-ROUTE-SUPPLIES seed $seed: ${fight.result}; food left ${player.inv.count(fight.obj(KIT.gear.food))}; " +
                                "his attacks ${probe.styles}; hid ${hide.hid} times; stepped round spikes ${hide.stepped} times; " +
                                "forms seen ${probe.forms}; hp ${player.hitpoints}")
                        }
                        val foodLeft = player.inv.count(fight.obj(KIT.gear.food))
                        check(foodLeft >= MIN_FOOD_LEFT) { "seed $seed: won with $foodLeft food left (${fight.result})" }
                        var waited = 0
                        while (player.collectionLog.kills[KC_KEY] != kills + 1 && waited++ < DEATH_TICKS) scope.advance()
                        check(player.collectionLog.kills[KC_KEY] == kills + 1) { "his kill didn't count: ${player.collectionLog.kills}" }
                        println("MUSPAH-ROUTE-DEATH his kill counted $waited ticks after the fight's last tick")
                        println("MUSPAH-CLEAN after his death: ${blocked(map, npc.coords)} of his 25 tiles still block npcs")
                        check(script.spikesOf(npc).isEmpty()) { "spikes left after his death: ${script.spikesOf(npc)}" }
                        check(SHIELDED in probe.forms) { "the kill never went through his shield: ${probe.forms}" }
                        // His loot (specs/phantom_muspah.toml [drops] table 12077) on the lair's floor, where the player can
                        // stand: not under a spike (none are left) and inside the lair.
                        val loot = lairObjs(scope) - floorBefore
                        check(loot.isNotEmpty()) { "no loot on the lair's floor after his death" }
                        println("MUSPAH-ROUTE-LOOT $loot")
                        fought = "${fight.result}; $KIT"
                        println("MUSPAH-ROUTE-FIGHT $fought")
                    }
                }
                locOp(LAIR_EXIT, "Enter", near = LAIR_EXIT_AT, radius = 0)
                expectNear(LAIR_ENTRY_LAND, radius = 0, walkable = true)
            }
        ) {
            world = this
        }
        println("MUSPAH-ROUTE $fought")
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /**
     * A fight he survived (the player died, or time ran out): the player is put out of the lair, the arena resets him
     * as it does live when the lair empties, and his 5x5 must no longer block npcs (else the next fight in this test
     * process finds his last tiles blocked: rsmod-backlog#1101, the test map's shared zones).
     */
    private fun clean(scope: GameTestScope, npc: Npc, map: CollisionFlagMap) {
        val at = npc.coords
        with(scope) { player.teleport(DUNGEON_LAND) }
        var waited = 0
        while (npc.isSlotAssigned && waited++ < CLEAN_TICKS) scope.advance()
        val left = blocked(map, at)
        println("MUSPAH-CLEAN he survived at $at: gone ${!npc.isSlotAssigned} after $waited ticks, $left of his 25 tiles still block npcs")
        check(!npc.isSlotAssigned && left == 0) { "his lair isn't clean after the reset: gone ${!npc.isSlotAssigned}, $left tiles blocked" }
    }

    private fun blocked(map: CollisionFlagMap, at: CoordGrid): Int =
        (0 until 5).sumOf { dx -> (0 until 5).count { dz -> map[at.x + dx, at.z + dz, at.level] and CollisionFlag.BLOCK_NPCS != 0 } }

    /**
     * Wiki "Phantom Muspah/Strategies": below 127 "players must hide behind a spike to avoid" his shockwave. Once he is in
     * his windup, the player walks to the nearest tile with a spike on the line from his centre; with none near, stays.
     * Out of his reach otherwise, they step round his spikes to a tile in reach ([stepRound]) instead of walking into them.
     */
    private class Hide(
        private val scope: GameTestScope,
        private val script: PhantomMuspahScript,
        private val boss: Npc,
        private val collision: CollisionFlagMap,
    ) {
        private var going: CoordGrid? = null
        private var ticks = 0
        var hid = 0
            private set

        var stepped = 0
            private set

        fun react(npc: Npc): Boolean {
            val fight = script.fightOf(boss) ?: return false
            if (fight.state != State.Windup) {
                going = null
                return stepRound()
            }
            return hide(fight)
        }

        /**
         * Out of his reach while spikes stand in the lair: a player doesn't walk into them (each one a tick ends on knocks
         * them back and heals him), they step round them, one tile a click, on the shortest way without a spike to a tile
         * he is in reach from. In reach, or no way round: nothing (Attack as before).
         */
        private fun stepRound(): Boolean {
            val spikes = script.spikesOf(boss)
            if (spikes.isEmpty()) return false
            val p = scope.player
            if (inReach(p.coords)) return false
            val next = firstStep(p.coords, spikes) ?: return false
            if (stepped++ % STEP_LOG_EVERY == 0) println("MUSPAH-STEP ${scope.mapClock.cycle}: from ${p.coords} to $next round ${spikes.size} spikes")
            with(scope) { p.moveGameClick(next) }
            return true
        }

        /** The first tile of the shortest way from [from] to a tile in reach, over walkable lair floor without a spike. */
        private fun firstStep(from: CoordGrid, spikes: Set<CoordGrid>): CoordGrid? {
            val came = HashMap<CoordGrid, CoordGrid>()
            val queue = ArrayDeque<CoordGrid>()
            queue += from
            came[from] = from
            while (queue.isNotEmpty()) {
                val at = queue.removeFirst()
                if (at != from && inReach(at)) {
                    var step = at
                    while (came.getValue(step) != from) step = came.getValue(step)
                    return step
                }
                for (dx in -1..1) for (dz in -1..1) {
                    if (dx == 0 && dz == 0) continue
                    val to = at.translate(dx, dz)
                    if (to in came || !open(to, spikes)) continue
                    // A diagonal step needs both sides open, as the route finder has it.
                    if (dx != 0 && dz != 0 && (!open(at.translate(dx, 0), spikes) || !open(at.translate(0, dz), spikes))) continue
                    came[to] = at
                    queue += to
                }
            }
            return null
        }

        private fun open(c: CoordGrid, spikes: Set<CoordGrid>): Boolean =
            inLair(c) && !under(c) && c !in spikes && collision.isZoneAllocated(c.x, c.z, c.level) &&
                (collision[c.x, c.z, c.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0

        /** Within his reach and the bow's: [REACH] tiles from his 5x5. */
        private fun inReach(c: CoordGrid): Boolean {
            val dx = maxOf(boss.coords.x - c.x, 0, c.x - (boss.coords.x + PhantomMuspahScript.SIZE - 1))
            val dz = maxOf(boss.coords.z - c.z, 0, c.z - (boss.coords.z + PhantomMuspahScript.SIZE - 1))
            return maxOf(dx, dz) <= REACH
        }

        private fun hide(fight: PhantomMuspahScript.Fight): Boolean {
            val p = scope.player
            val centre = boss.coords.translate(PhantomMuspahScript.SIZE / 2, PhantomMuspahScript.SIZE / 2)
            if (script.blocked(fight, centre, p.coords)) return false
            going?.let { to ->
                if (p.coords != to && ++ticks <= WALK_TICKS) return true
                going = null
                return false
            }
            val spikes = script.spikesOf(boss)
            val to =
                (-HIDE_TILES..HIDE_TILES).flatMap { dx -> (-HIDE_TILES..HIDE_TILES).map { dz -> p.coords.translate(dx, dz) } }
                    .filter { it !in spikes && inLair(it) && !under(it) && script.blocked(fight, centre, it) }
                    .minByOrNull { it.chebyshevDistance(p.coords) } ?: return false
            println("MUSPAH-HIDE ${scope.mapClock.cycle}: from ${p.coords} to $to behind a spike")
            with(scope) { p.moveGameClick(to) }
            going = to
            ticks = 0
            hid++
            return true
        }

        private fun inLair(c: CoordGrid): Boolean = c.x in LAIR_SW.x..LAIR_NE.x && c.z in LAIR_SW.z..LAIR_NE.z

        private fun under(c: CoordGrid): Boolean =
            c.x in boss.coords.x until boss.coords.x + PhantomMuspahScript.SIZE &&
                c.z in boss.coords.z until boss.coords.z + PhantomMuspahScript.SIZE
    }

    /**
     * Wiki "Phantom Muspah/Strategies": his ranged is "calculated on attack start, therefore Protect from Missiles should
     * remain active by default"; for his orb "it is imperative to swap to Protect from Magic immediately upon seeing this
     * animation" (judged as it lands). So: Missiles, Magic from the orb's start until it has landed, then Missiles again
     * before his next shot; in his melee form, which walks up and hits in reach, Protect from Melee. Counts his attacks by
     * style and the forms seen; prints each attack he starts with the prayer chosen and the prayer points (MUSPAH-ATK).
     */
    private class Probe(
        private val scope: GameTestScope,
        private val boss: Npc,
        private val script: PhantomMuspahScript,
    ) : CombatListener {
        /** His orb started and its hit not queued yet; then the cycle it lands. */
        private var orbPending = false
        private var orbLandsAt = -1
        val styles = sortedMapOf<String, Int>()
        val forms = linkedSetOf<String>()

        fun prayer(npc: Npc): String {
            val form = npc.visType.internalName.orEmpty()
            forms += form
            return when {
                form == MELEE_FORM -> MELEE_PRAYER
                orbPending || scope.mapClock.cycle <= orbLandsAt -> MAGIC_PRAYER
                else -> MISSILES_PRAYER
            }
        }

        private fun started(name: String) {
            val p = scope.player
            println("MUSPAH-ATK ${scope.mapClock.cycle}: $name, prayer chosen ${prayer(boss)}, points ${p.stat(stats.prayer)}, hp ${p.hitpoints}")
        }

        /**
         * Every hit queued on the player, with where they stand, whether a spike stands there or beside, and his form: a
         * trace for a fight that goes wrong (MUSPAH-HIT).
         */
        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            val p = scope.player
            if (target !== p) return
            if (orbPending && hit.type == HitType.Magic) {
                orbPending = false
                orbLandsAt = scope.mapClock.cycle + delay
            }
            val spikes = script.spikesOf(boss)
            val near = spikes.count { it.chebyshevDistance(p.coords) <= 1 }
            println("MUSPAH-HIT ${scope.mapClock.cycle}: ${hit.type} ${hit.damage} at ${p.coords} (spikes within 1: $near) " +
                "his form ${boss.visType.internalName} at ${boss.coords}")
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {}

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {
            if (source !== boss || target !== scope.player) return
            styles.merge(style, 1, Int::plus)
            started(style)
        }

        override fun attackDelay(player: Player, cycles: Int) {}

        /** His orb and his shielded shot are specials (specs/phantom_muspah.toml): no maxHit is told for them. */
        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
            if (source !== boss) return
            when (name) {
                "${PhantomMuspahScript.KEY}:magic_orb" -> orbPending = true
                "${PhantomMuspahScript.KEY}:shielded_shot" -> {}
                else -> return
            }
            styles.merge(name.substringAfter(':'), 1, Int::plus)
            started(name.substringAfter(':'))
        }
    }

    /** Every obj on his lair's floor, as (tile, obj type) pairs. */
    private fun lairObjs(scope: GameTestScope): Set<Pair<CoordGrid, Int>> {
        val out = HashSet<Pair<CoordGrid, Int>>()
        for (x in LAIR_SW.x..LAIR_NE.x) for (z in LAIR_SW.z..LAIR_NE.z) {
            val tile = CoordGrid(x, z, 0)
            for (obj in scope.objRepo.findAll(tile)) out += tile to obj.type
        }
        return out
    }

    private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private companion object {
        /**
         * Wiki "Phantom Muspah/Strategies": ranged is the style to use (the twisted bow among its gear); the end game set is
         * 99s. Food and doses: the Strategies page's "Ranged" inventory (wiki-cache 12-29), 13 food (anglerfish, one of the
         * page's four choices: putOn's 3 and 10 more) and 4 prayer potions. Its divine ranging potion, stamina and surge
         * potions, ring of shadows and house tablet are not packed: this fight drinks no boost and teleports nowhere.
         */
        val KIT =
            FightKit(
                CombatGear.END_GAME_RANGED,
                "Wiki, Phantom Muspah/Strategies: ranged with Protect from Missiles, the Ranged inventory's 13 food, 4 prayer potions",
                food = 10,
                pray = MISSILES_PRAYER,
                restores = 4,
            )

        /** The lair step's seeds (step stream; the ticker stream is seed + [TICKER_SEED]). The first is the test's. */
        val SEEDS = listOf(20261229L, 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L)
        const val TICKER_SEED = 500_000L

        /** A win with food left: a kill that only just made it would turn red on another seed. */
        const val MIN_FOOD_LEFT = 1

        /** Ticks the lair gets to reset him once the player is out (BossArena's empty-arena reset). */
        const val CLEAN_TICKS = 200
        const val MISSILES_PRAYER = "protect_from_missiles"
        const val MAGIC_PRAYER = "protect_from_magic"
        const val MELEE_PRAYER = "protect_from_melee"
        const val MELEE_FORM = "muspah_melee"

        /**
         * Our estimate of how a player eats here: above his shockwave (up to 80, Strategies) with room for his next
         * attack, an anglerfish once it wastes little of its 22.
         */
        const val EAT_BELOW = 90

        const val TELEPORTING = "muspah_teleport"
        const val SHIELDED = "muspah_soulsplit"
        const val HITPOINTS = 850
        const val DEFENCE = 200

        /** DukeSucellusRouteTest's Ghorrock Dungeon tiles: the crevice into the lair, its landing, the way back. */
        const val LAIR_ENTRY = "ghorrock_dungeon_cave_entry"
        const val LAIR_EXIT = "ghorrock_dungeon_cave_exit"
        val DUNGEON_LAND = CoordGrid(2902, 10337, 0)
        val LAIR_ENTRY_AT = CoordGrid(2908, 10316, 0)
        val LAIR_ENTRY_LAND = CoordGrid(2909, 10317, 0)
        val LAIR_EXIT_AT = CoordGrid(2860, 4258, 0)
        /** specs/phantom_muspah.toml [arena]: the entry's land, his spawn and the floor's corners. */
        val LAIR_LAND = CoordGrid(2858, 4259, 0)
        val SPAWN = CoordGrid(2845, 4256, 0)
        val LAIR_SW = CoordGrid(2836, 4248, 0)
        val LAIR_NE = CoordGrid(2858, 4267, 0)

        /**
         * His kill count's key: the collection log counts a kill under the npc's name in lower case (CollectionLogScript,
         * NpcKilledEvent; his BossDef kcName), not his spec's key "phantom_muspah" (run 51849223069: the kill was there,
         * read under the wrong key).
         */
        const val KC_KEY = "phantom muspah"
        const val HIDE_TILES = 4
        /** His ranged reach (the spec's range 10) and the twisted bow's. */
        const val REACH = 10
        const val STEP_LOG_EVERY = 5
        const val WALK_TICKS = 4
        const val SPAWN_TICKS = 10
        /** His 850 hitpoints, the shield's 75 points at 2 an attack (5 ticks), the clouds: with room. */
        const val MAX_TICKS = 4000
        const val DEATH_TICKS = 30
    }
}
