@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.AfterEach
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
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.isInPvnCombat
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossRealm
import org.rsmod.content.bosses.toolkit.BossSanity
import org.rsmod.content.bosses.whisperer.WhispererScript
import org.rsmod.content.bosses.whisperer.WhispererSpecials
import org.rsmod.content.generic.locs.transports.LassarRockRope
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
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Whisperer on the real map with every live script (bosses specs/whisperer.toml, whisperer/Whisperer.kt and
 * WhispererSpecials.kt), as a player fights her, Wiki "The Whisperer/Strategies" (wiki-cache 12-29):
 * - The way in: the sinkhole's rope by the Ruins of Camdozaal down into the Lassar Undercity, and a walk to her cathedral.
 * - A real fight ([RealFight]: Attack clicked, food and prayer potions; [Bot] for the rest, by real clicks):
 *   - prayers switched by the volley's projectiles as she shoots them (her ranged and magic anims, as the client shows
 *     them) for the tick each one lands;
 *   - a knight's move off every set of tentacles; never beside her;
 *   - Corrupted Seeds: into the Shadow Realm to see which seeds are the light ones, back out, then every light seed
 *     stepped on in the real world without a dark one;
 *   - Screech: into the Shadow Realm to read the pillars' health, back out before the fragment locks, then behind a
 *     20, the 40 and the 60 pillar in turn;
 *   - Soul Siphon: into the Shadow Realm, the souls killed by sets (the yellow Vita first), then out;
 *   - after each special: 10 tiles or more from her before her bind lands, then kept out of her reach until it is over;
 *   - her enrage in the Shadow Realm, to her death.
 * - Her kill counts, her loot falls on the real floor, and the way back up the rope.
 * Prints WHISPERER-ROUTE-FIGHT with the kill's ticks, food, doses, lowest health and each special's outcome.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class WhispererRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    /** The way in alone: the rope down, the walk to her cathedral, the figure there (a red walk never hides the fight). */
    @Test
    fun GameTestState.`strict - down the rope and through the undercity to her cathedral`() = cathedral(SEEDS.first(), Part.WayIn)

    /** The fight alone, from where the way in ends, in the same kit: her kill, her loot, and the way back up. */
    @Test
    fun GameTestState.`strict - from her cathedral, a real kill through her specials and enrage, and back up`() =
        cathedral(SEEDS.first(), Part.Fight)

    /**
     * Our own pillar layout (WhispererSpecials.PILLAR_PAIRS) on the real map: in every draw a player who hides right
     * reaches the 40's square from a 20's beside it, and the 60's from the 40's, running, within a screech's gap with 2
     * ticks to spare: no draw deals a screech nobody can avoid (52489789956: the 40 and the 60 13 tiles apart).
     */
    @Test
    fun GameTestState.`strict - every draw of her screech pillars leaves a hide a running player makes in time`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        val map = collision
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, ChildInjectorProbe::class) {
                standAt(START, teleport = true)
                server("every pair of the 40 and the 60 walked, square to square") { _ ->
                    val scope = checkNotNull(world)
                    val size = scope.npcTypes.values.first { it.internalName == PILLAR }.size
                    val routes = RouteFinding(map)
                    val bad = ArrayList<String>()
                    for (pair in WhispererSpecials.PILLAR_PAIRS) {
                        val hps = WhispererSpecials.pillarHitpoints(pair)
                        check(hps.count { it == 40 } == 1 && hps.count { it == 60 } == 1) { "draw $pair: $hps" }
                        val forty = WhispererSpecials.PILLAR_TILES[pair.first]
                        val sixty = WhispererSpecials.PILLAR_TILES[pair.second]
                        val last = squareSteps(map, routes, behind(forty, size), behind(sixty, size))
                        val first =
                            WhispererSpecials.PILLAR_TILES.indices.filter { it != pair.first && it != pair.second }
                                .minOf { squareSteps(map, routes, behind(WhispererSpecials.PILLAR_TILES[it], size), behind(forty, size)) }
                        println("WHISP-PILLAR-DRAW 40 at $forty, 60 at $sixty: a 20's to the 40's $first tiles, the 40's to the 60's $last")
                        if (first > HIDE_STEPS || last > HIDE_STEPS) bad += "40 $forty, 60 $sixty: $first, $last"
                    }
                    check(bad.isEmpty()) { "draws a running player can't hide through in ${HIDE_STEPS} tiles: $bad" }
                }
            }
        ) {
            world = this
        }
    }

    /** Which part of the route a test plays: the way in, the fight from the cathedral on, or the whole of it. */
    private enum class Part {
        WayIn,
        Fight,
        Whole,
    }

    /**
     * The fight runs on its own seeded streams ([GameTestScope.VariableGameRandom.seeded], [seed]), as Phantom Muspah's
     * route test: its rolls never follow the tests run before it. [SEEDS]: the first is the one kept.
     */
    private fun GameTestState.cathedral(seed: Long, part: Part) {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        val map = collision
        var fought = "?"
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class, ChildInjectorProbe::class) {
                setVarp("option_nodef", 1)
                setVarp("option_run", 1)
                with(KIT) { pack() }
                give(FRAGMENT)
                server("the boss as the Wiki has her, no prayer flicked for the player") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                if (part != Part.Fight) {
                    standAt(ROCK_STAND, teleport = true)
                    locOp(LassarRockRope.NAME, "Climb-rope", near = ROCK, radius = 1)
                    expectNear(UNDER, radius = 0, walkable = true)
                    // Every leg walked by the strict walk, none across z 6400: its heuristic folds z >= 6400 onto the
                    // surface, and the undercity's way to her lobby crosses that line three times (rsmod-backlog#1704;
                    // without these legs it searched the whole undercity and took a ladder up, 52485299690). The tiles
                    // are the plain route's (LassarUndercityRouteTest, 52486736277).
                    for (leg in WAY_DOWN) standAt(leg)
                    standAt(LOBBY)
                    standAt(START)
                } else {
                    // Where the way in ends (Part.WayIn's last step), in the same kit.
                    standAt(START, teleport = true)
                }
                // The figure's real world spawn (npcs_members_infobox.toml), staged as every route test's world npcs.
                worldNpc(FIGURE, FIGURE_AT)
                expectNpc(FIGURE, near = FIGURE_AT, radius = 1)
                if (part != Part.WayIn) {
                    server("she is killed as a player kills her, and her kill counts") { player ->
                        val scope = checkNotNull(world)
                        scope.random.seeded(seed, seed + TICKER_SEED) {
                            fought = fight(scope, player, map, seed)
                        }
                    }
                    standAt(LOBBY)
                    for (leg in WAY_DOWN.reversed()) standAt(leg)
                    standAt(UNDER)
                    locOp(ROPE_UP, "Climb-up", near = ROPE, radius = 1)
                    expectNear(ROCK_STAND, radius = 0, walkable = true)
                }
            }
        ) {
            world = this
        }
        println("WHISPERER-ROUTE $fought")
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    /** "The 2x2 square directly behind a pillar" (WhispererSpecials.covers): the two rows north of its [size]. */
    private fun behind(tile: CoordGrid, size: Int): List<CoordGrid> =
        (0..1).flatMap { dx -> (0..1).map { dz -> CoordGrid(tile.x + dx, tile.z + size + dz, tile.level) } }

    /**
     * The tiles a player runs from the worst tile of [from] to the nearest of [to] (the route finder's walk on the real
     * map: its waypoints' lengths); a square with no walkable tile counts [UNREACHABLE].
     */
    private fun squareSteps(map: CollisionFlagMap, routes: RouteFinding, from: List<CoordGrid>, to: List<CoordGrid>): Int {
        fun open(c: CoordGrid) = map.isZoneAllocated(c.x, c.z, c.level) && (map[c.x, c.z, c.level] and CollisionFlag.BLOCK_WALK) == 0
        val starts = from.filter(::open)
        val goals = to.filter(::open)
        if (starts.isEmpty() || goals.isEmpty()) return UNREACHABLE
        return starts.maxOf { a ->
            goals.minOf { b ->
                if (a == b) {
                    0
                } else {
                    val route = routes.findRoute(level = a.level, srcX = a.x, srcZ = a.z, destX = b.x, destZ = b.z, moveNear = false, maxWaypoints = 64)
                    if (!route.success) {
                        UNREACHABLE
                    } else {
                        var at = a
                        var n = 0
                        for (w in route.waypoints) {
                            n += maxOf(kotlin.math.abs(w.x - at.x), kotlin.math.abs(w.z - at.z))
                            at = CoordGrid(w.x, w.z, a.level)
                        }
                        n
                    }
                }
            }
        }
    }

    private fun fight(scope: GameTestScope, player: Player, map: CollisionFlagMap, seed: Long): String {
        val script = checkNotNull(WhispererScript.live) { "her script isn't running" }
        val figure = figureNear(scope) ?: error("no Odd Figure at $FIGURE_AT")
        val kills = player.collectionLog.kills[KC_KEY] ?: 0
        // Disturb (the figure's op 1): it knocks the player back, and she emerges.
        with(scope) { player.opNpc1(figure) }
        var boss: Npc? = null
        for (t in 1..EMERGE_TICKS) {
            scope.advance()
            boss = scope.npcRepo.findAll(ZoneKey.from(FIGURE_AT), 2).firstOrNull { it.type.internalName == WhispererScript.MAIN && it.isSlotAssigned }
            if (boss != null && script.fight(boss) != null) break
        }
        val npc = checkNotNull(boss) { "she never emerged at $FIGURE_AT" }
        val bot = Bot(scope, script, npc, map)
        npc.infoProtocol = bot.seen
        check(npc.hitpoints == HITPOINTS) { "her hitpoints before the fight: ${npc.hitpoints}" }
        val floorBefore = floorObjs(scope)
        val fight =
            RealFight(
                scope,
                food = KIT.gear.food,
                react = bot::react,
                eatBelow = EAT_BELOW,
                prayFor = bot::prayer,
            )
        bot.held = fight::held
        val previous = CombatHooks.listener
        CombatHooks.listener = bot
        try {
            fight.fight(npc, KIT.pray, maxTicks = MAX_TICKS, over = { bot.enraged && it.hitpoints <= 0 })
        } finally {
            CombatHooks.listener = previous
            println("WHISPERER-ROUTE-SUPPLIES seed $seed: ${fight.result}; food left ${player.inv.count(fight.obj(KIT.gear.food))}; " +
                "specials ${bot.log}; tentacles dodged ${bot.dodged}, hit ${bot.tentacleHits}; sanity ${BossSanity.of(player)}; hp ${player.hitpoints}")
        }
        val foodLeft = player.inv.count(fight.obj(KIT.gear.food))
        check(foodLeft >= MIN_FOOD_LEFT) { "seed $seed: won with $foodLeft food left (${fight.result})" }
        var waited = 0
        while (player.collectionLog.kills[KC_KEY] != kills + 1 && waited++ < DEATH_TICKS) scope.advance()
        check(player.collectionLog.kills[KC_KEY] == kills + 1) { "her kill didn't count: ${player.collectionLog.kills}" }
        check(!BossRealm.inTwinOfSpec(SPEC, player.coords)) { "left in the Shadow Realm after her death: ${player.coords}" }
        check(bot.log.size == WhispererSpecials.THRESHOLDS.size) { "the kill didn't go through her three specials: ${bot.log}" }
        // Her loot (drop table 12204) on the real cathedral's floor, never in the Shadow Realm.
        val loot = floorObjs(scope) - floorBefore
        check(loot.isNotEmpty()) { "no loot on her floor after her death" }
        println("WHISPERER-ROUTE-LOOT $loot")
        return "${fight.result}; specials ${bot.log}; $KIT"
    }

    private fun figureNear(scope: GameTestScope): Npc? {
        for (t in 0..FIGURE_TICKS) {
            scope.npcRepo.findAll(ZoneKey.from(FIGURE_AT), 2).firstOrNull { it.type.internalName == FIGURE && it.isSlotAssigned }?.let { return it }
            scope.advance()
        }
        return null
    }

    /**
     * What a player does in her fight beside RealFight's Attack, eating and drinking (Wiki "The Whisperer/Strategies"),
     * each by a click: [react] each tick, true when it holds up the Attack click; [prayer] the protection prayer for the
     * coming tick. Reads her fight only as a player sees it: her anims (her volley's styles), the tentacles where they
     * rise, the Shadow Realm's seeds, pillars and souls once the player has looked there.
     */
    private class Bot(
        private val scope: GameTestScope,
        private val script: WhispererScript,
        private val boss: Npc,
        private val collision: CollisionFlagMap,
    ) : CombatListener {
        private val player
            get() = scope.player

        private val now
            get() = scope.mapClock.cycle

        /** Her anims as the client gets them: a shot's style, due on the player the tick its hit is queued. */
        val seen = Seen()
        /** Each special as it went (kind and outcome). */
        val log = ArrayList<String>()
        var enraged = false
            private set
        var dodged = 0
            private set
        var tentacleHits = 0
            private set

        private var run: WhispererSpecials.Run? = null
        private var looked = false
        private var crossedBack = false
        private var screechesSeen = 0
        private var bindUntil = -1
        private var stepped = 0
        private var lastDodgeAim: CoordGrid? = null
        private val routes = RouteFinding(collision)

        inner class Seen : NpcInfoProtocol by NoopNpcInfo {
            /** Tick -> style of a shot whose hit is queued then. */
            val due = sortedMapOf<Int, HitType>()

            override fun isActive(): Boolean = true

            override fun setSequence(seq: Int, delay: Int) {
                val style =
                    when (seq) {
                        RANGED_SEQ -> HitType.Ranged
                        MAGIC_SEQ -> HitType.Magic
                        else -> return
                    }
                // Her shot's hit is queued FLIGHT_TICKS - 1 after she shoots (Whisperer.kt shot).
                due[now + WhispererScript.FLIGHT_TICKS - 1] = style
            }
        }

        /** For the coming tick: the style of the next shot still to land. */
        fun prayer(npc: Npc): String {
            seen.due.headMap(now + 1).clear()
            return when (seen.due.values.firstOrNull()) {
                HitType.Magic -> MAGIC_PRAYER
                HitType.Ranged -> MISSILES_PRAYER
                else -> lastPrayer
            }.also { lastPrayer = it }
        }

        private var lastPrayer = MISSILES_PRAYER

        fun react(npc: Npc): Boolean {
            // Every game message the player gets (a refusal names why a click did nothing); the client keeps one tick's.
            for (m in scope.client.filterIsInstance<MessageGame>()) println("WHISP-MSG $now: ${m.message}")
            val fight = script.fight(boss) ?: return false
            if (fight.enraged && !enraged) {
                enraged = true
                println("WHISP-ENRAGE $now: in the twin ${twin()}, hp ${player.hitpoints}, sanity ${BossSanity.of(player)}, prayer ${player.stat(stats.prayer)}")
            }
            val special = fight.special
            if (special !== run) {
                run?.let { ended(it, fight) }
                run = special
                looked = false
                crossedBack = false
                screechesSeen = 0
                special?.let { println("WHISP-SPECIAL $now: ${it.kind} begins, her hp ${boss.hitpoints}, player at ${player.coords}") }
            }
            if (special != null) return special(fight, special)
            if (holdFar()) return true
            if (now < bindUntil) return keepAway(BIND_KEEP)
            if (dodge(fight)) return true
            return keepAway(MELEE_KEEP)
        }

        private fun ended(old: WhispererSpecials.Run, fight: WhispererScript.Fight) {
            log += "${old.kind}: hp ${player.hitpoints}, sanity ${BossSanity.of(player)}"
            println("WHISP-SPECIAL $now: ${old.kind} over, player hp ${player.hitpoints}, sanity ${BossSanity.of(player)}")
            // Her bind comes next ("usually"): 10 tiles or more from where she casts it.
            bindUntil = now + WhispererSpecials.BIND_LAND_TICKS + WhispererSpecials.BIND_TICKS + BIND_ROOM
            if (twin()) cross()
            far(fight)
        }

        private fun special(fight: WhispererScript.Fight, special: WhispererSpecials.Run): Boolean =
            when (special) {
                is WhispererSpecials.SeedRun -> seeds(special)
                is WhispererSpecials.ScreechRun -> screech(special)
                is WhispererSpecials.SoulRun -> souls(special)
                else -> false
            }

        /* Corrupted Seeds */

        private fun seeds(run: WhispererSpecials.SeedRun): Boolean {
            if (!looked) return look()
            if (twin()) {
                if (!crossedBack) {
                    crossedBack = true
                    cross()
                }
                return true
            }
            if (run.safe.isEmpty()) return true
            val danger = run.danger.keys
            val path = pathTo(player.coords, run.safe.keys, danger) ?: return true
            val next = if (path.size >= 2 && straight(player.coords, path[0], path[1])) path[1] else path[0]
            if (stepped++ % LOG_EVERY == 0) println("WHISP-SEED $now: ${run.safe.size} light seeds left, from ${player.coords} to $next")
            with(scope) { player.moveGameClick(next) }
            return true
        }

        /* Screech */

        private var shelters: List<WhispererSpecials.Pillar> = emptyList()

        private fun screech(run: WhispererSpecials.ScreechRun): Boolean {
            if (!looked) return look()
            if (twin()) {
                if (!crossedBack) {
                    crossedBack = true
                    // The Wiki's order: any 20, the 40 (near the 60), the 60.
                    val sixty = run.pillars.first { it.hp == 60 }
                    val forty = run.pillars.first { it.hp == 40 }
                    val twenty = run.pillars.filter { it.hp == 20 }.minBy { it.tile.chebyshevDistance(forty.tile) }
                    shelters = listOf(twenty, forty, sixty)
                    println("WHISP-PILLARS $now: ${run.pillars.map { "${it.tile}=${it.hp}" }}; behind ${shelters.map { it.tile }}")
                    cross()
                }
                return true
            }
            val done = WhispererSpecials.SCREECH_COUNT - run.screechesLeft
            if (done >= shelters.size) return true
            val pillar = shelters[done]
            val behind = (0..1).flatMap { dx -> (0..1).map { dz -> CoordGrid(pillar.tile.x + dx, pillar.tile.z + pillar.real.size + dz, pillar.tile.level) } }
            if (player.coords in behind) return true
            val to = behind.filter(::open).minByOrNull { it.chebyshevDistance(player.coords) } ?: return true
            println("WHISP-SCREECH $now: shelter ${done + 1} (${pillar.hp}) at ${pillar.tile}, player at ${player.coords}, ${to.chebyshevDistance(player.coords)} tiles to $to; next screech at ${run.nextScreechAt}")
            with(scope) { player.moveGameClick(to) }
            return true
        }

        /* Soul Siphon */

        private fun souls(run: WhispererSpecials.SoulRun): Boolean {
            if (!twin()) {
                if (!looked) {
                    looked = true
                    cross()
                }
                return true
            }
            // Sets in the Wiki's order: Vita (yellow) first, then Sanitas, Oratio, Mors.
            val order = listOf(WhispererSpecials.Phrase.Vita, WhispererSpecials.Phrase.Sanitas, WhispererSpecials.Phrase.Oratio, WhispererSpecials.Phrase.Mors)
            val target =
                order.asSequence()
                    .map { p -> run.souls.filter { it.phrase == p && !it.dead && it.shadow.isSlotAssigned && it.shadow.hitpoints > 0 } }
                    .firstOrNull { it.isNotEmpty() }
                    ?.minBy { it.shadow.coords.chebyshevDistance(player.coords) } ?: return true
            val on = (player.interaction as? org.rsmod.game.interact.InteractionNpc)?.target
            println(
                "WHISP-SOUL $now: ${target.phrase} at ${target.shadow.coords} hp ${target.shadow.hitpoints}; " +
                    "attacking ${if (on === target.shadow) "it" else on?.type?.internalName ?: "nothing"}; player at ${player.coords}; " +
                    "dead ${run.souls.count { it.dead }} of ${run.souls.size}; in combat ${player.isInPvnCombat()}"
            )
            if (on !== target.shadow) {
                val c = target.shadow.coords
                val route = routes.findRoute(level = c.level, srcX = player.coords.x, srcZ = player.coords.z, destX = c.x, destZ = c.z, moveNear = true)
                println("WHISP-SOUL-CLICK $now: route to ${c}: success ${route.success}, alternative ${route.alternative}, ${route.waypoints.map { "${it.x},${it.z}" }}")
                with(scope) { clickAttack(target.shadow) }
            }
            return true
        }

        /** Into the Shadow Realm to look (the fragment's Activate). */
        private fun look(): Boolean {
            if (twin()) {
                looked = true
                return true
            }
            cross()
            return true
        }

        /** RealFight's inventory click ([RealFight.held]), set once the fight is built. */
        lateinit var held: (String, String) -> Unit

        private fun cross() {
            if (player.inv.none { it?.id == PlaythroughNames.obj(FRAGMENT_ACTIVE) }) {
                println("WHISP-CROSS $now: no active fragment in the pack")
                return
            }
            println("WHISP-CROSS $now: from ${player.coords} (twin ${twin()})")
            held(FRAGMENT_ACTIVE, "Activate")
        }

        /* Moving */

        /** 10 tiles or more from her (her bind's reach), on her floor, the nearest such tile. */
        private fun far(fight: WhispererScript.Fight) {
            if (fromHer(player.coords) >= BIND_FAR) return
            val to = floor().filter { fromHer(it) >= BIND_FAR }.minByOrNull { it.chebyshevDistance(player.coords) } ?: return
            println("WHISP-FAR $now: from ${player.coords} to $to (she is at ${boss.coords})")
            farTo = to
            with(scope) { player.moveGameClick(to) }
        }

        /** Where [far] sends the player: held (no Attack click) until they stand there or her bind is over. */
        private var farTo: CoordGrid? = null

        /**
         * True while the far walk is on: its tile is clicked again whenever the player stands still short of it, so the
         * fight's own Attack click doesn't take it over (52489789956: the player stood 10 ticks and took her melee).
         */
        private fun holdFar(): Boolean {
            val to = farTo ?: return false
            if (player.coords == to || now >= bindUntil) {
                println("WHISP-FAR-END $now: at ${player.coords} (${if (player.coords == to) "reached" else "bind over"}), ${fromHer(player.coords)} from her")
                farTo = null
                return false
            }
            if (stepped++ % LOG_EVERY == 0) {
                println("WHISP-FAR-WALK $now: at ${player.coords}, frozen ${player.isFrozen()}, she is at ${boss.coords}")
            }
            if (!player.isFrozen()) with(scope) { player.moveGameClick(to) }
            return true
        }

        /** Within [keep] tiles of her: a step to the open tile furthest from her within 3 tiles; true if it moved. */
        private fun keepAway(keep: Int): Boolean {
            if (fromHer(player.coords) > keep) return false
            val to =
                (-3..3).flatMap { dx -> (-3..3).map { dz -> player.coords.translate(dx, dz) } }
                    .filter { open(it) && inFloor(it) }
                    .maxByOrNull { fromHer(it) } ?: return false
            if (fromHer(to) <= fromHer(player.coords)) return false
            with(scope) { player.moveGameClick(to) }
            return true
        }

        /** A knight's move off tentacles rising at the player's tile (the Wiki's L movement). */
        private fun dodge(fight: WhispererScript.Fight): Boolean {
            val here = player.coords
            val rising = fight.tentacles.any { it.aim == here && it.step < WhispererScript.TENTACLE_DISTANCE }
            if (!rising || lastDodgeAim == here) return false
            val to =
                KNIGHT.map { (dx, dz) -> here.translate(dx, dz) }
                    .filter { open(it) && inFloor(it) && fromHer(it) > MELEE_KEEP }
                    .maxByOrNull { fromHer(it).coerceAtMost(REACH) } ?: return false
            lastDodgeAim = here
            dodged++
            with(scope) { player.moveGameClick(to) }
            return true
        }

        /** Chebyshev tiles from her 3x3 (0: under or beside her edge counts 1). */
        private fun fromHer(c: CoordGrid): Int {
            val dx = maxOf(boss.coords.x - c.x, 0, c.x - (boss.coords.x + boss.size - 1))
            val dz = maxOf(boss.coords.z - c.z, 0, c.z - (boss.coords.z + boss.size - 1))
            return maxOf(dx, dz)
        }

        private fun twin(): Boolean = BossRealm.inTwinOfSpec(SPEC, player.coords)

        /** Her floor in the realm the player is in. */
        private fun floor(): List<CoordGrid> {
            val dx = if (twin()) TWIN_DX else 0
            return (FLOOR_SW.x..FLOOR_NE.x).flatMap { x -> (FLOOR_SW.z..FLOOR_NE.z).map { z -> CoordGrid(x + dx, z, 0) } }.filter(::open)
        }

        private fun inFloor(c: CoordGrid): Boolean {
            val x = if (twin()) c.x - TWIN_DX else c.x
            return x in FLOOR_SW.x..FLOOR_NE.x && c.z in FLOOR_SW.z..FLOOR_NE.z
        }

        private fun open(c: CoordGrid): Boolean =
            collision.isZoneAllocated(c.x, c.z, c.level) && (collision[c.x, c.z, c.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0

        /** The shortest way (real realm) from [from] to the nearest of [goals], never on [avoid]: its tiles after [from]. */
        private fun pathTo(from: CoordGrid, goals: Set<CoordGrid>, avoid: Set<CoordGrid>): List<CoordGrid>? {
            val came = HashMap<CoordGrid, CoordGrid>()
            val queue = ArrayDeque<CoordGrid>()
            queue += from
            came[from] = from
            fun ok(c: CoordGrid) = c !in avoid && open(c) && inFloor(c)
            while (queue.isNotEmpty()) {
                val at = queue.removeFirst()
                if (at != from && at in goals) {
                    val out = ArrayList<CoordGrid>()
                    var step = at
                    while (step != from) {
                        out += step
                        step = came.getValue(step)
                    }
                    return out.reversed()
                }
                for (dx in -1..1) for (dz in -1..1) {
                    if (dx == 0 && dz == 0) continue
                    val to = at.translate(dx, dz)
                    if (to in came || !ok(to)) continue
                    if (dx != 0 && dz != 0 && (!ok(at.translate(dx, 0)) || !ok(at.translate(0, dz)))) continue
                    came[to] = at
                    queue += to
                }
            }
            return null
        }

        private fun straight(a: CoordGrid, b: CoordGrid, c: CoordGrid): Boolean = b.x - a.x == c.x - b.x && b.z - a.z == c.z - b.z

        /* What reaches the player (a trace for a fight that goes wrong) */

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target !== player) return
            val p = player
            val prayer = if (p.vars[org.rsmod.api.config.refs.varbits.protect_from_magic] != 0) "magic" else if (p.vars[org.rsmod.api.config.refs.varbits.protect_from_missiles] != 0) "missiles" else "none"
            if (hit.type == HitType.Typeless && hit.damage == WhispererScript.TENTACLE_DAMAGE) tentacleHits++
            println("WHISP-HIT $now: ${hit.type} ${hit.damage} at ${p.coords} praying $prayer; her ${boss.coords} hp ${boss.hitpoints}; sanity ${BossSanity.of(p)}")
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {}

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {}

        override fun attackDelay(player: Player, cycles: Int) {}

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {}
    }

    /** Every obj on her real floor, as (tile, obj type) pairs. */
    private fun floorObjs(scope: GameTestScope): Set<Pair<CoordGrid, Int>> {
        val out = HashSet<Pair<CoordGrid, Int>>()
        for (x in FLOOR_SW.x..FLOOR_NE.x) for (z in FLOOR_SW.z..FLOOR_NE.z) {
            val tile = CoordGrid(x, z, 0)
            for (obj in scope.objRepo.findAll(tile)) out += tile to obj.type
        }
        return out
    }

    private companion object {
        /**
         * Wiki "The Whisperer/Strategies": magic is "the most effective way"; these fights are fought with Attack, which
         * casts nothing (FightKit), so ranged: "Bring a fast ranged weapon for souls phase" and its Lost Souls set are
         * ranged. Food and doses from its inventory: 3 anglerfish and 3 cheap food (anglerfish here too: RealFight eats
         * one kind), 13 prayer potions and the super restore (a fourteenth prayer potion here). Its Zorya's tome, Book of
         * the Dead, saturated heart, rune pouch and rings are not packed: no special attack, thrall, boost or teleport.
         */
        val KIT =
            FightKit(
                CombatGear.END_GAME_RANGED,
                "Wiki, The Whisperer/Strategies: ranged (its Lost Souls weapons), its inventory's 6 food and 14 prayer doses",
                food = 3,
                pray = MISSILES_PRAYER,
                restores = 14,
            )

        /** The fight's seeds (step stream; the ticker stream is seed + [TICKER_SEED]). The first is the test's. */
        val SEEDS = listOf(20261229L, 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L)
        const val TICKER_SEED = 500_000L

        const val MIN_FOOD_LEFT = 1
        const val MISSILES_PRAYER = "protect_from_missiles"
        const val MAGIC_PRAYER = "protect_from_magic"
        /** seq.sym: npc_whisperer_01_attack_ranged_01, npc_whisperer_01_attack_magic_01 (WhispererSeqs). */
        const val RANGED_SEQ = 10235
        const val MAGIC_SEQ = 10241
        val SPEC by lazy { org.rsmod.content.bosses.spec.BossSpecLoader.load(WhispererScript.KEY) }
        const val FRAGMENT = "blackstone_fragment"
        const val FRAGMENT_ACTIVE = "blackstone_fragment_active"
        const val FIGURE = "whisperer_spawn"

        /** Our estimate of how a player eats here: above her screech (45) and a volley's shot (40) together. */
        const val EAT_BELOW = 70

        const val HITPOINTS = 900
        /** Strategies: "stay at least five tiles away from the Whisperer"; the bow's reach. */
        const val MELEE_KEEP = 2
        const val REACH = 9
        /** Strategies: "at least 10 tiles away from where she launches the projectile, they will unbind". */
        const val BIND_FAR = 11
        const val BIND_KEEP = 3
        const val BIND_ROOM = 2
        const val LOG_EVERY = 4

        /** The knight's moves (Strategies: "two tiles forward/backward, then one tile left/right"). */
        val KNIGHT = listOf(2 to 1, 2 to -1, -2 to 1, -2 to -1, 1 to 2, -1 to 2, 1 to -2, -1 to -2)

        /** LassarUndercityRouteTest's tiles: the rock's edge, the rope's landing, the rope, the lobby. */
        val ROCK = CoordGrid(2922, 5827, 0)
        val ROCK_STAND = CoordGrid(2922, 5826, 0)
        val ROPE = CoordGrid(2587, 6436, 0)
        val UNDER = CoordGrid(2587, 6435, 0)
        const val ROPE_UP = "dt2_lassar_exit"
        val LOBBY = CoordGrid(2656, 6390, 0)
        /**
         * The plain route's tiles (LassarUndercityRouteTest, 52486736277), from the rope down to the lobby, each leg on one
         * side of z 6400 or one tile across it (rsmod-backlog#1704: from z < 6400 the strict walk's heuristic pulls south,
         * so a longer leg up across the line fills the undercity and stops, 52489789956; down across it walks). The
         * crossings are the plain route's own diagonals and straights: 2630,6399-2629,6400, 2642,6399-2643,6400 and
         * 2654,6399-2654,6400.
         */
        const val PILLAR = "whisperer_screech_safespot"
        /** A screech's gap (WhispererSpecials.SCREECH_INTERVAL, an estimate) less 2 ticks to react, 2 tiles a tick run. */
        const val HIDE_STEPS = (WhispererSpecials.SCREECH_INTERVAL - 2) * 2
        const val UNREACHABLE = 999

        val WAY_DOWN =
            listOf(
                CoordGrid(2629, 6400, 0), CoordGrid(2630, 6399, 0), CoordGrid(2630, 6398, 0), CoordGrid(2641, 6398, 0),
                CoordGrid(2642, 6399, 0), CoordGrid(2643, 6400, 0), CoordGrid(2654, 6404, 0), CoordGrid(2654, 6400, 0),
                CoordGrid(2654, 6399, 0), CoordGrid(2654, 6394, 0),
            )
        /** specs/whisperer.toml [arena]: the figure's tile, her floor (x 2643-2669, z 6353-6383); a start tile north. */
        val FIGURE_AT = CoordGrid(2656, 6369, 0)
        val START = CoordGrid(2657, 6375, 0)
        val FLOOR_SW = CoordGrid(2643, 6353, 0)
        val FLOOR_NE = CoordGrid(2669, 6383, 0)
        const val TWIN_DX = -256

        /** Her kill count's key: the npc's name in lower case (CollectionLogScript). */
        const val KC_KEY = "the whisperer"
        const val EMERGE_TICKS = 12
        const val FIGURE_TICKS = 5
        /** Her 900 hitpoints and 140 more, three specials and their binds: with room. */
        const val MAX_TICKS = 4000
        const val DEATH_TICKS = 30
    }
}

