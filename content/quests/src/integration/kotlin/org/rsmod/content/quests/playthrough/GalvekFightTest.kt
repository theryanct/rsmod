@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varns
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.events.NpcHitEvents
import org.rsmod.api.npc.queueDeath
import org.rsmod.api.npc.vars.typePlayerUidVarn
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.galvek.GalvekScript
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.dragonslayer2.Ds2Battle
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.game.entity.util.CombatListener
import org.rsmod.game.hit.Hit
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.slf4j.Logger
import org.slf4j.LoggerFactory

/**
 * Galvek in the Pool of Dreams' dream on the real map, every live script (bosses specs/galvek.toml, galvek/Galvek.kt).
 * Wiki "Pool of Dreams": "Clicking the Reminisce option on the pool allows the player to challenge Galvek again after
 * completion of the Dragon Slayer II quest, where dying is considered a safe death. Dying here will restore the player's
 * stats"; Wiki "Galvek": "the player will be returned outside the pool regardless of victory or death".
 * - The pool: closed, with its line, before the quest is complete (ds2 below 215); open after it.
 * - The tsunami's gap, the worst case: from every deck tile, for every gap the wave may leave, the gap's column is
 *   reached at a run before the wave rises (its windup), and in it a tile two off along the column is free for a bomb.
 * - The bomb: stood on, it kills (a direct hit "will instantly kill the player"): a safe death, back by the pool with
 *   what they carried and their stats restored.
 * - Phase 4, the worst case on the real map: wherever the player stands, the rock is left by one step, and a bomb on
 *   that tile is left two off without stepping onto a rock thrown just before, inside the bomb's flight.
 * - A wave still running as he enters phase 4 hits nobody (Dragon Slayer II's changes: "Fixed an issue where Galvek's
 *   waves were killing safe players as he changed phases").
 * - The fight: a real kill through his four phases by a player who acts (Wiki "Galvek"): in phase 1 they keep to the
 *   line in front of him between the traps, where the traps going off at his phase change hit nobody; every bomb is left
 *   two tiles off; the wave's gap is run into as it rises; the earth rock's tile is stepped off. The quest's level
 *   with the Wiki's Part V supplies ([PART_V]), nothing refilled, Auto Retaliate off; prints WON-FIGHT per phase.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class GalvekFightTest {
    @BeforeEach
    fun watch() {
        check(ScriptErrors.install()) { "script errors can't be noticed" }
    }

    /** Any script error in a test of his makes it red (an npc's error is recovered from quietly: a phase can die so). */
    @AfterEach
    fun reset() {
        val errors = ScriptErrors.take()
        PlaythroughMode.reset()
        BossSpecEngine.forceSpecial = null
        check(errors.isEmpty()) { "script errors in the test: $errors" }
    }

    /**
     * His four places, each reached as his phase moves him there (not a spawn), with no script error; the tiles of the
     * zones his script made for them are all blocked, and a player walking at them stays on the deck.
     */
    @Test
    fun GameTestState.`each phase moves him to his place and nobody steps onto the tiles made for it`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                into()
                server("his four places by his phases") { player ->
                    val scope = checkNotNull(world)
                    val npc = galvek(scope)
                    val script = checkNotNull(GalvekScript.live) { "his script isn't running" }
                    val f = checkNotNull(script.fightOf(npc)) { "no fight of his" }
                    with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                    val places = BossSpecLoader.load(GalvekScript.KEY).phases.map { p -> (p["at"] as List<*>).map { (it as Number).toInt() }.let { (x, z, l) -> CoordGrid(x, z, l) } }
                    check(npc.coords == places[0]) { "at the start he is at ${npc.coords}, not ${places[0]}" }
                    for ((phase, percent) in listOf(1 to WIND_PERCENT, 2 to WATER_PERCENT, 3 to EARTH_PERCENT)) {
                        npc.hitpoints = npc.baseHitpointsLvl * percent / 100
                        with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                        with(scope) { clickAttack(npc) }
                        var t = 0
                        while ((f.phase != phase || npc.coords != places[phase]) && t++ < WAIT_TICKS) scope.advance()
                        println("GALVEK-PLACE phase ${phase + 1}: he at ${npc.coords.x},${npc.coords.z}, asked ${places[phase].x},${places[phase].z}")
                        check(f.phase == phase && npc.coords == places[phase]) { "phase ${phase + 1}: phase ${f.phase + 1}, he at ${npc.coords}, not ${places[phase]}" }
                        check(ScriptErrors.seen().isEmpty()) { "script errors by phase ${phase + 1}: ${ScriptErrors.seen()}" }
                    }
                    val made = script.madeZones.toList()
                    check(made.isNotEmpty()) { "no zone made: the west place's zone is loaded after all, or the fix didn't run" }
                    fun tilesOf(zone: CoordGrid) = (0 until ZONE).flatMap { dx -> (0 until ZONE).map { dz -> zone.translate(dx, dz) } }
                    val tiles = made.flatMap(::tilesOf)
                    // The test world's own map (his script's), not the booted server's.
                    val open = tiles.filter { script.flagsAt(it) and CollisionFlag.BLOCK_WALK == 0 }
                    println("GALVEK-PLACES made ${made.map { "${it.x},${it.z}" }}: ${tiles.size} tiles, open ${open.size}")
                    check(open.isEmpty()) { "tiles of the zones made for him that can be walked: $open" }
                    // A player walking at each made zone from the deck's nearest edge stays on the deck.
                    for (zone in made) {
                        val west = zone.x < GalvekScript.DECK_X.first
                        val nearest = tilesOf(zone).filter { it.z in DECK_Z_IN }.sortedBy { if (west) -it.x else it.x }.take(PROBED)
                        check(nearest.isNotEmpty()) { "zone ${zone.x},${zone.z} has no tile beside the deck to walk at" }
                        for (tile in nearest) {
                            walkTo(scope, player, if (west) BY_WEST_EDGE else BY_EAST_EDGE)
                            with(scope) { player.moveGameClick(tile) }
                            scope.advance(ticks = PROBE_TICKS)
                            println("GALVEK-PROBE at ${tile.x},${tile.z}: the player at ${player.coords.x},${player.coords.z}")
                            check(player.coords.x in GalvekScript.DECK_X) { "walking at ${tile.x},${tile.z} the player came to ${player.coords}" }
                        }
                    }
                }
            }
        ) {
            world = this
        }
    }

    @Test
    fun GameTestState.`the pool refuses before the quest is complete and lets the player in after it`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                setVarbit(QUEST, COMPLETE - 1)
                standAt(BY_POOL, teleport = true)
                locOp(POOL_LOC, "Reminisce", near = POOL_AT, radius = 1)
                expectMessage(REFUSED)
                expectNear(POOL_AT, radius = 3)
                setVarbit(QUEST, COMPLETE)
                locOp(POOL_LOC, "Reminisce", near = POOL_AT, radius = 1)
                expectNear(LANDING, radius = 1, walkable = true)
            }
        )
    }

    /** The worst case of every wave: each deck tile against each gap, at a run (2 tiles a tick) inside the windup. */
    @Test
    fun GameTestState.`from every deck tile every gap of the wave is reached before it rises`() {
        val flags = checkNotNull(realCollision()) { "no real collision loaded" }
        val spec = BossSpecLoader.load(GalvekScript.KEY)
        val waves = spec.specials.filter { it.name.startsWith("tsunami") }
        check(waves.size == 2) { "his two waves: ${waves.map { it.name }}" }
        val windup = waves.map { (it.params["windup_ticks"] as Number).toInt() }.distinct().single()
        val deck = fill(flags, LANDING)
        val columns = GalvekScript.DECK_X
        var worst = 0
        var worstAt = "?"
        val bad = ArrayList<String>()
        for (gap in columns) {
            val lane = deck.filter { it.x == gap }
            if (lane.isEmpty()) {
                bad += "gap $gap: no deck tile in it"
                continue
            }
            // A bomb in the gap: two off along the column, still in it.
            val noRoom = lane.filter { t -> lane.none { it.chebyshevDistance(t) >= 2 && it.x == gap } }
            if (noRoom.isNotEmpty()) bad += "gap $gap: no tile two off for a bomb from ${noRoom.take(3)}"
            for (from in deck) {
                val steps = distances(flags, from).filterKeys { it.x == gap && it in deck }.values.minOrNull()
                if (steps == null) {
                    bad += "gap $gap unreachable from $from"
                    continue
                }
                val ticks = (steps + 1) / 2
                if (ticks > worst) {
                    worst = ticks
                    worstAt = "$from to column $gap ($steps steps)"
                }
                if (ticks >= windup) bad += "gap $gap from $from: $ticks ticks at a run, windup $windup"
            }
        }
        println("GALVEK-TSUNAMI deck ${deck.size} tiles, gaps ${columns.first}..${columns.last}, windup $windup, worst $worst ticks: $worstAt")
        assertTrue(bad.isEmpty()) { "${bad.size} cases without a way out, e.g. ${bad.take(5)}" }
    }

    /**
     * Phase 4 on the real map: from every deck tile beside him the rock (thrown at that tile) is left by one step; a bomb
     * thrown there then is left for a tile two off within its flight at a run, without stepping on the rock's tile; and
     * the same for a rock thrown at any tile next to it just before.
     */
    @Test
    fun GameTestState.`in phase 4 the rock is left by one step and a bomb after it never boxes the player in`() {
        val flags = checkNotNull(realCollision()) { "no real collision loaded" }
        val deck = fill(flags, LANDING).filterNot(::underMiddle).toSet()
        val reach = 2 * GalvekScript.BOMB_TICKS
        val bad = ArrayList<String>()
        for (t in deck) {
            if (CARDINALS.none { (dx, dz) -> t.translate(dx, dz) in deck }) bad += "$t: no step off the rock"
            val rocks = listOf(t) + CARDINALS.map { (dx, dz) -> t.translate(dx, dz) }.filter { it in deck }
            for (rock in rocks) {
                val steps = distances(flags, t).filterKeys { it in deck && it != rock }
                val out = steps.filter { (u, n) -> n <= reach && u.chebyshevDistance(t) >= 2 && u.chebyshevDistance(rock) >= 1 }
                if (out.isEmpty()) bad += "$t: bomb here with a rock on $rock has no tile two off in $reach steps"
            }
        }
        println("GALVEK-ROCK deck beside him ${deck.size} tiles, bomb flight ${GalvekScript.BOMB_TICKS} ticks, ${bad.size} without a way out")
        assertTrue(bad.isEmpty()) { "${bad.size} cases, e.g. ${bad.take(5)}" }
    }

    /**
     * His waves running as he enters phase 4: the player stands in a wave's column at the deck's far end; his health is
     * brought under 25% as the wave rises, his next attack takes him into phase 4, and no wave hits anyone after it.
     */
    @Test
    fun GameTestState.`a wave still running as he enters phase 4 hits nobody`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        val deck = fill(checkNotNull(realCollision()) { "no real collision loaded" }, LANDING)
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                setVarbit(QUEST, COMPLETE)
                setVarp("option_nodef", 1)
                with(KIT) { pack() }
                server("the boss as the Wiki has him") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                standAt(BY_POOL, teleport = true)
                locOp(POOL_LOC, "Reminisce", near = POOL_AT, radius = 1)
                expectNear(LANDING, radius = 1, walkable = true)
                server("a wave up as he leaves phase 3") { player ->
                    val scope = checkNotNull(world)
                    val npc = galvek(scope)
                    val script = checkNotNull(GalvekScript.live) { "his script isn't running" }
                    npc.hitpoints = npc.baseHitpointsLvl * WATER_PERCENT / 100
                    // Their health held each tick: he attacks them throughout, and a death would end the dream.
                    with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                    BossSpecEngine.forceSpecial = "tsunami_south"
                    with(scope) { clickAttack(npc) }
                    var t = 0
                    while (waves(scope).isEmpty() && t++ < WAIT_TICKS) held(scope, player, 1)
                    val up = waves(scope)
                    check(up.isNotEmpty()) { "no wave in $WAIT_TICKS ticks; phase ${script.fightOf(npc)?.phase}" }
                    // Harmless in phase 4 (the bind does no damage): no bomb, so only a wave could hit them.
                    BossSpecEngine.forceSpecial = "earth"
                    val column = up.map { it.coords.x }.first { x -> CoordGrid(x, FAR_Z, 2) in deck }
                    with(scope) { player.moveGameClick(CoordGrid(column, FAR_Z, 2)) }
                    npc.hitpoints = npc.baseHitpointsLvl * EARTH_PERCENT / 100
                    t = 0
                    while (script.fightOf(npc)?.phase != EARTH && t++ < WAIT_TICKS) held(scope, player, 1)
                    check(script.fightOf(npc)?.phase == EARTH) { "he never entered phase 4: ${script.fightOf(npc)?.phase}" }
                    var worst = 0
                    repeat(WAVE_TICKS) {
                        // Held before each tick, so the tick's drop is all its hits.
                        with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                        scope.advance()
                        worst = maxOf(worst, HELD_HP - player.hitpoints)
                    }
                    BossSpecEngine.forceSpecial = null
                    println("GALVEK-WAVE-PHASE column $column, waves ${up.size}, left after phase 4 ${waves(scope).size}, largest drop $worst, player at ${player.coords}")
                    check(waves(scope).isEmpty()) { "waves still out in phase 4: ${waves(scope).map { it.coords }}" }
                    check(worst < WAVE_MIN) { "a hit of $worst after he entered phase 4" }
                }
            }
        ) {
            world = this
        }
    }

    /*
     * His mechanics one by one, each in the dream on the real map with every live script, by a player at the quest's
     * level (the [KIT], Auto Retaliate off) who acts by real clicks. The special asked for is forced (BossSpecEngine's
     * forceSpecial) so each comes at once; his health is set into the phase it belongs to.
     */

    /**
     * Phase 1's traps: a player standing by one as it appears walks out before it can go off (its warning); stepping
     * back beside it sets it off, and its blast hits them once.
     */
    @Test
    fun GameTestState.`a trap gives a warning to walk out and goes off on a player who steps beside it`() =
        dream("his traps, by one of them") { scope, player, npc, script ->
            walkTo(scope, player, BY_TRAP)
            with(scope) { clickAttack(npc) }
            val f = forced(scope, npc, script, "traps") { it.trapsSet > 0 }
            check(player.coords.chebyshevDistance(NEAR_TRAP) <= 1) { "not by the trap as it appeared: at ${player.coords}" }
            with(scope) { player.moveGameClick(OFF_TRAP) }
            scope.advance(ticks = TRAP_OUT_TICKS)
            check(f.trapHits == 0 && f.traps.any { it.centre == NEAR_TRAP }) {
                "the trap by them went off before they could walk out: hits ${f.trapHits}, traps ${f.traps.map { it.centre }}; at ${player.coords}"
            }
            val before = player.hitpoints
            with(scope) { player.moveGameClick(BESIDE_TRAP) }
            var t = 0
            while (f.trapHits == 0 && t++ < WAIT_TICKS) scope.advance()
            println("GALVEK-TRAP walked out at ${player.coords}; stepped back: hits ${f.trapHits}, gone off ${f.trapsGoneOff}, ${before - player.hitpoints} lost")
            check(f.trapHits == 1) { "stepping beside it: ${f.trapHits} trap hits" }
            check(f.traps.none { it.centre == NEAR_TRAP }) { "the trap beside them is still there" }
        }

    /** Phase 2's gust: on landing the five combat stats drop by 2 and run energy by 40%. */
    @Test
    fun GameTestState.`his gust drains the combat stats by 2 and run energy by 40 percent`() =
        dream("his gust in phase 2") { scope, player, npc, script ->
            npc.hitpoints = npc.baseHitpointsLvl * WIND_PERCENT / 100
            walkTo(scope, player, BY_WEST)
            player.runEnergy = FULL_RUN
            with(scope) { clickAttack(npc) }
            val f = forced(scope, npc, script, "wind") { it.gusts.isNotEmpty() }
            val levels = DRAINED.associateWith { player.stat(it) }
            val run = player.runEnergy
            var t = 0
            while (f.gusts.isNotEmpty() && t++ < WAIT_TICKS) scope.advance()
            val now = DRAINED.associateWith { player.stat(it) }
            println("GALVEK-WIND levels ${levels.values} to ${now.values}, run $run to ${player.runEnergy}")
            for (stat in DRAINED) check(now[stat] == maxOf(0, levels.getValue(stat) - 2)) { "$stat: ${levels[stat]} to ${now[stat]}" }
            val expected = run - run * 40 / 100
            check(player.runEnergy in expected..expected + RUN_REGEN) { "run energy $run to ${player.runEnergy}, not $expected" }
        }

    /** Phase 4's rock on a player who stands: bound, and his next attack is a dragonfire. */
    @Test
    fun GameTestState.`bound by his rock the player gets his dragonfire next`() =
        dream("his rock on a player who stays") { scope, player, npc, script ->
            npc.hitpoints = npc.baseHitpointsLvl * EARTH_PERCENT / 100
            walkTo(scope, player, BY_MIDDLE)
            with(scope) { clickAttack(npc) }
            val f = forced(scope, npc, script, "earth") { it.binds > 0 }
            val seen = BossSpecEngine.fired.size
            var t = 0
            while (BossSpecEngine.fired.drop(seen).none { it.startsWith("${GalvekScript.KEY}:") } && t++ < WAIT_TICKS) scope.advance()
            val next = BossSpecEngine.fired.drop(seen).firstOrNull { it.startsWith("${GalvekScript.KEY}:") }
            println("GALVEK-BIND binds ${f.binds}, his next $next")
            check(next?.substringAfter(':') in GalvekScript.FIRES) { "after the bind he used $next" }
        }

    /** Out of melee he pulls the player in front of him: at the bow, the deck tile below his middle. */
    @Test
    fun GameTestState.`his pull brings a player from afar in front of him`() =
        dream("his pull from afar") { scope, player, npc, script ->
            val front = checkNotNull(script.frontTile(npc)) { "no tile in front of him" }
            check(front == BOW_FRONT) { "in front of him at the bow: $front, not $BOW_FRONT" }
            with(scope) { clickAttack(npc) }
            forced(scope, npc, script, "pull") { player.coords == front }
            println("GALVEK-PULL to ${player.coords}")
        }

    /** Phase 3's wave over a player who stays in its column: one hit, 70 to 120. */
    @Test
    fun GameTestState.`his wave hits a player in its column once for 70 to 120`() =
        dream("his wave over a player in its column") { scope, player, npc, script ->
            npc.hitpoints = npc.baseHitpointsLvl * WATER_PERCENT / 100
            with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
            with(scope) { clickAttack(npc) }
            forced(scope, npc, script, "tsunami_south") { waves(scope).isNotEmpty() }
            // The deck's south row is walkable across (GalvekArenaTest: x 1626-1636 at z 5711).
            val column = waves(scope).first().coords.x
            with(scope) { player.moveGameClick(CoordGrid(column, FAR_Z, 2)) }
            // Each hit by its source: the wave's (a wave on the player's tile or the one before it as it was queued)
            // apart from the bomb's and his attacks' in the same ticks; none may pass the Wiki's figure for it.
            val f = checkNotNull(script.fightOf(npc)) { "no fight of his" }
            // The ticks his bombs land on, noted before each tick (a landed bomb leaves his fight's list).
            val bombTicks = HashSet<Int>()
            val previous = CombatHooks.listener
            val heard =
                HitsOn(previous, player, npc, { scope.mapClock.cycle }, { scope.mapClock.cycle in bombTicks }) {
                    waves(scope).any { it.coords.x == player.coords.x && abs(it.coords.z - player.coords.z) <= 1 }
                }
            CombatHooks.listener = heard
            try {
                repeat(WAVE_TICKS) {
                    bombTicks += f.bombs.map { it.first }
                    // Held each tick: his hits, the wave's and a bomb's add up past any health, and a death ends it.
                    with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                    scope.advance()
                }
            } finally {
                CombatHooks.listener = previous
            }
            val wave = heard.hits.filter { it.source == WAVE }
            println("GALVEK-WAVE-HIT column $column, the wave's ${wave.map { it.damage }}; all hits ${heard.hits}")
            check(wave.size == 1 && wave[0].damage in WAVE_MIN..WAVE_MAX) { "the wave's hits: $wave; all hits ${heard.hits}" }
            // The Wiki's figure for each: his plain hits 28, a bomb 115 on its tile and 57 beside it, his dragonfire 18 (the kit wears the anti-dragon shield: Dragonfire/Galvek).
            val wrong =
                heard.hits.filter {
                    when (it.source) {
                        PLAIN -> it.damage > PLAIN_MAX
                        BOMB -> it.damage != BOMB_ON_MAX && it.damage != BOMB_BESIDE_MIN
                        FIRE -> it.damage > SHIELDED_FIRE_MAX
                        WAVE -> false
                        // A typeless hit with no source of his: none in this phase.
                        else -> true
                    }
                }
            check(wrong.isEmpty()) { "hits off the Wiki's: $wrong; all hits ${heard.hits}" }
        }

    /** His death with a bomb and a wave out: neither hits anyone after it, and the fight is over. */
    @Test
    fun GameTestState.`at his death a bomb and a wave in flight hit nobody`() =
        dream("his death with a bomb and a wave out") { scope, player, npc, script ->
            npc.hitpoints = npc.baseHitpointsLvl * WATER_PERCENT / 100
            with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
            with(scope) { clickAttack(npc) }
            forced(scope, npc, script, "tsunami_south") { waves(scope).isNotEmpty() }
            val f = forced(scope, npc, script, "bomb") { it.bombs.isNotEmpty() }
            val bomb = f.bombs.last().second
            // His death as a killing hit starts it (the engine's own death queue).
            npc.hitpoints = 0
            npc.queueDeath()
            var worst = 0
            var hp = player.hitpoints
            repeat(WAVE_TICKS) {
                scope.advance()
                worst = maxOf(worst, hp - player.hitpoints)
                hp = player.hitpoints
            }
            println("GALVEK-DEATH bomb at $bomb, player at ${player.coords}; waves left ${waves(scope).size}; largest drop $worst")
            check(script.fightOf(npc) == null) { "his fight goes on after his death" }
            check(waves(scope).isEmpty()) { "waves still out after his death" }
            check(worst < BOMB_BESIDE_MIN) { "a hit of $worst after his death" }
        }

    /** Leaving by a relog mid-fight: back by the pool, and the pool's next dream is a fresh fight. */
    @Test
    fun GameTestState.`a relog mid-fight leaves the dream and the next dream is a fresh fight`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                // By design (specs/galvek.toml safe_logout): a logout in the dream ends it by the pool.
                expectLoginRelocation(GalvekScript.DECK_X, GalvekScript.DECK_Z, SAFE_LOGOUT, "a logout in the dream ends it by the pool", level = DECK_LEVEL)
                into()
                server("a fight under way") { player ->
                    val scope = checkNotNull(world)
                    val npc = galvek(scope)
                    with(scope) { clickAttack(npc) }
                    // Their health held: he attacks them throughout, and a death would end the dream before the relog.
                    held(scope, player, FIGHT_TICKS)
                    npc.hitpoints = npc.baseHitpointsLvl * WIND_PERCENT / 100
                    // Stops attacking (a walk), as a player does before logging out.
                    walkTo(scope, player, LANDING)
                }
                relog()
                expectNear(SAFE_LOGOUT, radius = 1, walkable = true)
                locOp(POOL_LOC, "Reminisce", near = POOL_AT, radius = 1)
                expectNear(LANDING, radius = 1, walkable = true)
                server("a fresh fight") { _ ->
                    val scope = checkNotNull(world)
                    val npc = galvek(scope)
                    val f = checkNotNull(GalvekScript.live?.fightOf(npc)) { "no fight of his" }
                    println("GALVEK-RELOG again: ${npc.hitpoints} of ${npc.baseHitpointsLvl}, phase ${f.phase}, shown ${npc.transmog?.internalName}")
                    check(npc.hitpoints == npc.baseHitpointsLvl && f.phase == 0 && npc.transmog == null) {
                        "not a fresh fight: ${npc.hitpoints}, phase ${f.phase}, shown ${npc.transmog?.internalName}"
                    }
                }
            }
        ) {
            world = this
        }
    }

    /** One fight at a time: a second player at the pool while he is out is refused, and the fight goes on. */
    @Test
    fun GameTestState.`a second player at the pool is refused while he is out`() {
        val quest = cacheTypes.varbits.values.first { it.internalName == QUEST }
        dream("a second player at the pool") { scope, player, npc, script ->
            val other = scope.registerPlayer(BY_POOL, uuid = OTHER_UUID)
            VarPlayerIntMapSetter.set(other, quest, COMPLETE)
            val pool = checkNotNull(scope.findLocs(POOL_AT).firstOrNull { it.coords == POOL_AT && scope.locTypes[it].internalName == POOL_LOC }) { "no pool" }
            val type = scope.locTypes[pool]
            val op = type.op.indexOfFirst { it.equals("Reminisce", ignoreCase = true) }
            val bound = BoundLocInfo(pool, type)
            with(scope) {
                when (op) {
                    0 -> other.opLoc1(bound)
                    1 -> other.opLoc2(bound)
                    2 -> other.opLoc3(bound)
                    3 -> other.opLoc4(bound)
                    4 -> other.opLoc5(bound)
                    else -> error("no Reminisce on the pool: ${type.op.toList()}")
                }
            }
            // The first player's health held: he attacks them while the second is at the pool.
            held(scope, player, WAIT_TICKS)
            println("GALVEK-SECOND at ${other.coords}; first player at ${player.coords}, in the dream ${script.inDream(player)}")
            check(!script.inDream(other) && other.coords.level == 0) { "the second player got in: ${other.coords}" }
            check(script.fightOf(npc) != null && script.inDream(player)) { "the first player's fight ended" }
        }
    }

    /**
     * The deck is Dragon Slayer II's battle's too (185-199): a player on it at the quest's stage is no part of the dream
     * (specs/galvek.toml `refuse.outside`, Galvek.kt). Through one dream fight: he never takes them on; their Attack on
     * him, from beside him, is refused with its line; their spell on him with no target queues a 0, and the dreamer's
     * Attack the tick after lands (no "Someone else is fighting that."); one while he fights the dreamer is refused; his bomb on their tile, his traps beside them (and going off at his phase change) and his wave
     * over them hit them never, and they set off no trap; their relog puts them at Torfinn's dock (the deck is the dream's for now); the dreamer's leaving ends
     * his fight with them still there, and the pool lets the dreamer in again (not "already out").
     */
    @Test
    fun GameTestState.`a quester on the deck is no part of the dream and keeps out of his fight`() {
        val quest = cacheTypes.varbits.values.first { it.internalName == QUEST }
        val windStrike = cacheTypes.components.values.first { it.internalName == WIND_STRIKE }
        dream("a quester on the deck through a dream fight") { scope, player, npc, script ->
            var quester = scope.registerPlayer(QUESTER_AT, uuid = OTHER_UUID)
            // A real base: a held 250 over a base of 1 is a headbar fill past 255.
            with(scope) { quester.setBaseLevel(stats.hitpoints, QUESTER_BASE_HP) }
            VarPlayerIntMapSetter.set(quester, quest, QUESTER_STAGE)
            check(!script.inDream(quester) && script.inDream(player)) { "in the dream: quester ${script.inDream(quester)}, dreamer ${script.inDream(player)}" }
            val onQuester = ArrayList<Int>()
            // After their relog (at Torfinn's dock: Ds2Finale.battleRefused) only his hits count; any other is told by
            // name, and none is expected.
            var relogged = false
            var him = npc
            val othersOnQuester = ArrayList<String>()
            val onHim = ArrayList<Int>()
            val fromDreamer = ArrayList<Int>()
            var takenOn = 0
            fun watch() {
                if ((npc.interaction as? InteractionPlayer)?.target === quester) takenOn++
            }
            fun tick(n: Int = 1) =
                repeat(n) {
                    with(scope) {
                        player.setCurrentLevel(stats.hitpoints, HELD_HP)
                        quester.setCurrentLevel(stats.hitpoints, HELD_HP)
                    }
                    scope.advance()
                    watch()
                }
            val previous = CombatHooks.listener
            CombatHooks.listener =
                Heard(previous) { target, hit ->
                    if (target === quester) {
                        val fromHim = hit.isFromNpc && hit.hitmark.npcSlot == him.slotId
                        if (!relogged || fromHim) {
                            onQuester += hit.damage
                        } else {
                            val slot = if (hit.isFromNpc) hit.hitmark.npcSlot else -1
                            val from = Ds2Battle.live?.grandShipDragons()?.firstOrNull { it.slotId == slot }?.type?.internalName
                            othersOnQuester += "${from ?: if (hit.isFromNpc) "npc slot $slot" else "no npc"} ${hit.damage}"
                        }
                    }
                    if (target === npc && hit.isFromPlayer) {
                        val from = hit.resolvePlayerSource(scope.players)
                        if (from === quester) onHim += hit.damage
                        if (from === player) fromDreamer += hit.damage
                    }
                }
            var t: Int
            try {
                // Their Attack on him from beside him: refused with its line, no hit queued. One click; each tick's
                // messages are read in that tick (the scope clears them as the next tick starts).
                with(scope) { quester.placeAt(BOW_FRONT) }
                fun told(line: String, who: Player) = runCatching { scope.assertMessagesSent(line, player = who) }.isSuccess
                with(scope) { quester.opNpc2(npc) }
                t = 0
                var refused = false
                while (!refused && t++ < SPEED * 2) {
                    tick()
                    refused = told(GalvekScript.OUTSIDE_LINE, quester)
                    println(
                        "GALVEK-QUESTER Attack tick $t: answered $refused; quester at ${quester.coords} delayed " +
                            "${quester.isDelayed}; he at ${npc.coords} delayed ${npc.isDelayed} targetable ${npc.isTargetable}"
                    )
                }
                check(refused) { "the quester's Attack beside him wasn't refused in ${SPEED * 2} ticks" }
                check(onHim.isEmpty()) { "the quester's Attack queued hits on him: $onHim" }
                // Their spell on him while he has no target (the dreamer within reach of him, not hunted), with every
                // roll pinned to 1: it hits for 1 unless his hit hook takes it. It lands 0, he is the dreamer's again
                // at once (the hook's claim, before his own tick), and the dreamer's Attack lands inside the 8 ticks
                // the hit would otherwise have kept them off him for ("Someone else is fighting that.").
                quester.inv[0] = InvObj(scope.objTypes.values.first { it.internalName == "airrune" }, RUNES)
                quester.inv[1] = InvObj(scope.objTypes.values.first { it.internalName == "mindrune" }, RUNES)
                with(scope) { quester.setCurrentLevel(stats.magic, MAX_LEVEL) }
                player.setFeature(Feature.MonsterAggression, false)
                with(scope) { player.placeAt(DREAMER_NEAR) }
                npc.resetMode()
                // Past any lock his own fight left, so the cast isn't refused for that.
                tick(CLAIM_LOCK_TICKS + 1)
                check(npc.interaction == null) { "he still has a target: ${npc.interaction}" }
                var lastAttacker: PlayerUid? = null
                try {
                    repeat(ROLL_PINS) { scope.random.next = HIT_ROLL }
                    with(scope) { quester.castOnNpc(npc, windStrike) }
                    t = 0
                    while (onHim.isEmpty() && t++ < SPEED * 2) {
                        scope.advance()
                        watch()
                    }
                    lastAttacker = npc.lastAttacker
                } finally {
                    scope.random.clearQueued()
                }
                println("GALVEK-QUESTER the quester's spell, him with no target: hits on him $onHim in $t ticks; his last attacker the dreamer ${lastAttacker == player.uid}")
                check(onHim == listOf(0)) { "the quester's pinned spell on him with no target: hits $onHim" }
                check(lastAttacker == player.uid) { "his last attacker after the quester's hit: $lastAttacker, not the dreamer" }
                with(scope) { clickAttack(npc) }
                t = 0
                var shut = false
                while (fromDreamer.isEmpty() && t++ < CLAIM_LOCK_TICKS) {
                    tick()
                    shut = shut || told(SOMEONE_ELSE, player)
                }
                println("GALVEK-QUESTER the dreamer's Attack the tick after: hits $fromDreamer in $t ticks, refused $shut")
                check(!shut) { "the dreamer was told \"$SOMEONE_ELSE\" after the quester's spell" }
                check(fromDreamer.isNotEmpty()) { "the dreamer's Attack after the spell landed nothing in $CLAIM_LOCK_TICKS ticks" }
                player.setFeature(Feature.MonsterAggression, true)
                // Their spell on him while he fights the dreamer: refused with the game's line, nothing queued.
                val before = onHim.size
                with(scope) { quester.castOnNpc(npc, windStrike) }
                t = 0
                refused = false
                while (!refused && t++ < SPEED * 2) {
                    tick()
                    refused = told(SOMEONE_ELSE, quester)
                }
                println("GALVEK-QUESTER the quester's spell, him fighting the dreamer: refused $refused, hits on him ${onHim.drop(before)}")
                check(refused) { "the quester's spell on him in his fight wasn't refused in ${SPEED * 2} ticks" }
                check(onHim.size == before) { "the quester's spell on him in his fight queued ${onHim.drop(before)}" }
                // His bomb at the dreamer, the quester on its tile as it lands.
                val f = forced(scope, npc, script, "bomb") { it.bombs.isNotEmpty() }
                val at = f.bombs.last().second
                with(scope) { quester.placeAt(at) }
                t = 0
                while (f.bombs.isNotEmpty() && t++ < WAIT_TICKS) tick()
                tick(2)
                println("GALVEK-QUESTER bomb at ${at.x},${at.z}, quester at ${quester.coords.x},${quester.coords.z}: hits on them $onQuester")
                // His traps, the dreamer at the landing, far from every one; the quester steps beside one once armed.
                walkTo(scope, player, LANDING)
                with(scope) { quester.placeAt(QUESTER_AT) }
                forced(scope, npc, script, "traps") { it.trapsSet > 0 }
                tick(GalvekScript.TRAP_WARN_TICKS + 1)
                val goneOff = f.trapsGoneOff
                with(scope) { quester.placeAt(BESIDE_TRAP) }
                tick(TRAP_OUT_TICKS)
                println("GALVEK-QUESTER beside the trap at ${quester.coords.x},${quester.coords.z}: gone off ${f.trapsGoneOff - goneOff}, hits on them $onQuester")
                check(f.trapsGoneOff == goneOff) { "the quester set off ${f.trapsGoneOff - goneOff} traps" }
                // Phase 3 (his traps go off as phase 1 ends, the quester still beside one), then his wave over them.
                npc.hitpoints = npc.baseHitpointsLvl * WATER_PERCENT / 100
                forced(scope, npc, script, "tsunami_south") { waves(scope).isNotEmpty() }
                val column = waves(scope).first().coords.x
                with(scope) { quester.placeAt(CoordGrid(column, FAR_Z, DECK_LEVEL)) }
                tick(WAVE_TICKS)
                println("GALVEK-QUESTER the wave's column $column, phase ${f.phase + 1}: hits on them $onQuester, taken on $takenOn")
                // Their relog on the deck while he is out: at Torfinn's dock (Ds2Finale.battleRefused), not in the
                // dream and with no grand ship fight of their own started.
                check(onQuester.isEmpty()) { "hits on the quester before their relog: $onQuester" }
                relogged = true
                quester = scope.relog(quester)
                println("GALVEK-QUESTER relogged at ${quester.coords}, base hitpoints ${quester.baseHitpointsLvl}")
                // Its base again, whatever the save kept: the held hitpoints go on over it.
                with(scope) { quester.setBaseLevel(stats.hitpoints, QUESTER_BASE_HP) }
                check(quester.coords == Ds2Ungael.RELLEKKA) { "the quester's relog took them to ${quester.coords}" }
                check(!script.inDream(quester)) { "the quester is in the dream after their relog" }
                // The dreamer leaves (a relog: by the pool); his fight ends with the quester still on the deck.
                val back = scope.relog(player)
                tick(2)
                println("GALVEK-QUESTER dreamer out at ${back.coords}; he out ${npc.isSlotAssigned}, quester at ${quester.coords}")
                check(!npc.isSlotAssigned && script.fightOf(npc) == null) { "his fight goes on with only the quester on the deck" }
                check(back.coords.level == 0 && quester.coords == Ds2Ungael.RELLEKKA) { "dreamer at ${back.coords}, quester at ${quester.coords}" }
                // The pool opens again.
                val pool = checkNotNull(scope.findLocs(POOL_AT).firstOrNull { it.coords == POOL_AT && scope.locTypes[it].internalName == POOL_LOC }) { "no pool" }
                val type = scope.locTypes[pool]
                val bound = BoundLocInfo(pool, type)
                with(scope) {
                    when (type.op.indexOfFirst { it.equals("Reminisce", ignoreCase = true) }) {
                        0 -> back.opLoc1(bound)
                        1 -> back.opLoc2(bound)
                        2 -> back.opLoc3(bound)
                        3 -> back.opLoc4(bound)
                        4 -> back.opLoc5(bound)
                        else -> error("no Reminisce on the pool: ${type.op.toList()}")
                    }
                }
                t = 0
                while (back.coords.level != DECK_LEVEL && t++ < WAIT_TICKS) scope.advance()
                val again = galvek(scope)
                him = again
                println("GALVEK-QUESTER the dreamer in again at ${back.coords}; his fight ${script.fightOf(again) != null}")
                println("GALVEK-QUESTER after the relog, hits on the quester not his: $othersOnQuester")
                check(back.coords.chebyshevDistance(LANDING) <= 1 && script.fightOf(again) != null) { "the pool didn't let the dreamer in again: at ${back.coords}" }
            } finally {
                CombatHooks.listener = previous
                // A grand ship fight of theirs, had one started, ends here.
                Ds2Battle.live?.endFight(quester)
            }
            check(onQuester.isEmpty()) { "hits on the quester: $onQuester" }
            // At the dock after the relog: nothing hits them there.
            check(othersOnQuester.isEmpty()) { "hits on the quester after their relog: $othersOnQuester" }
            check(onHim.all { it == 0 }) { "the quester's hits on him: $onHim" }
            check(takenOn == 0) { "he took the quester on for $takenOn ticks" }
        }
    }

    /**
     * "Immune to reflect damage": the player's vengeance (on, as the spell leaves it) rebounds his hit and lands nothing on
     * him; their Ancient godsword's Blood Sacrifice, typeless too, lands its 25.
     */
    @Test
    fun GameTestState.`a vengeance lands nothing on him and a blood sacrifice lands`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                setVarbit(QUEST, COMPLETE)
                setVarp("option_nodef", 1)
                setCombatStats(CombatStats.MEDIUM)
                setLevel("attack", AGS_ATTACK)
                give(AGS)
                wear(AGS)
                server("the boss as the Wiki has him") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                standAt(BY_POOL, teleport = true)
                locOp(POOL_LOC, "Reminisce", near = POOL_AT, radius = 1)
                expectNear(LANDING, radius = 1, walkable = true)
                // The Lunar spell's own effect: its flag on (the cast needs the Lunar spellbook, not this test's).
                setVarbit(VENGEANCE, 1)
                server("his hit rebounds by vengeance; then a Blood Sacrifice") { player ->
                    val scope = checkNotNull(world)
                    val npc = galvek(scope)
                    // Phase 2, on the west side: the melee walk meets no fire trap (they go off as phase 1 ends).
                    npc.hitpoints = npc.baseHitpointsLvl * WIND_PERCENT / 100
                    with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                    val typeless = ArrayList<Pair<Boolean, Int>>()
                    scope.eventBus.subscribeUnbound(NpcHitEvents.AnyImpact::class.java) {
                        if (this.npc === npc && hit.type == HitType.Typeless && hit.isFromPlayer) typeless += hit.isSecondaryObj(objs.spell_vengeance) to hit.damage
                    }
                    with(scope) { clickAttack(npc) }
                    var t = 0
                    while (typeless.none { it.first } && t++ < WAIT_TICKS) scope.advance()
                    println("GALVEK-VENGEANCE typeless hits on him (vengeance, damage): $typeless")
                    check(typeless.any { it.first }) { "no vengeance rebounded in $WAIT_TICKS ticks" }
                    check(typeless.filter { it.first }.all { it.second == 0 }) { "a vengeance landed on him: $typeless" }
                    typeless.clear()
                    // The special can miss: again, with full energy, until one lands (a limit of tries).
                    val saAttack = cacheTypes.varps.values.first { it.internalName == "sa_attack" }
                    val saEnergy = cacheTypes.varps.values.first { it.internalName == "sa_energy" }
                    var tries = 0
                    while (typeless.none { !it.first && it.second > 0 } && tries++ < SACRIFICE_TRIES) {
                        VarPlayerIntMapSetter.set(player, saEnergy, FULL_SPECIAL)
                        VarPlayerIntMapSetter.set(player, saAttack, 1)
                        with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                        with(scope) { clickAttack(npc) }
                        t = 0
                        while (player.vars[saAttack] != 0 && t++ < WAIT_TICKS) scope.advance()
                        // The sacrifice lands nine ticks after the special (BloodSacrificeSpecialAttack).
                        t = 0
                        while (typeless.none { !it.first && it.second > 0 } && t++ < SACRIFICE_TICKS) scope.advance()
                    }
                    println("GALVEK-SACRIFICE in $tries tries, typeless hits on him (vengeance, damage): $typeless")
                    check(typeless.any { !it.first && it.second > 0 }) { "no Blood Sacrifice landed on him in $SACRIFICE_TRIES tries: $typeless" }
                }
            }
        ) {
            world = this
        }
    }

    /**
     * Dragon Slayer II: "it is best to immediately teleport out". A tablet broken with a wave on its way: out of the
     * dream, the deck empty, the fight reset, and no hit follows them.
     */
    @Test
    fun GameTestState.`a teleport out leaves an empty deck and no hit follows`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                into()
                give(TABLET)
                // No relog by the runner between the wave and the tablet: its own relog would end the fight first.
                timedRun("a wave on its way, then the tablet at once") {
                    server("a wave on its way") { _ ->
                        val scope = checkNotNull(world)
                        val npc = galvek(scope)
                        val script = checkNotNull(GalvekScript.live) { "his script isn't running" }
                        npc.hitpoints = npc.baseHitpointsLvl * WATER_PERCENT / 100
                        with(scope) { clickAttack(npc) }
                        forced(scope, npc, script, "tsunami_south") { waves(scope).isNotEmpty() }
                    }
                    heldOp(TABLET, "Break")
                    server("out, and nothing follows") { player ->
                        val scope = checkNotNull(world)
                        val script = checkNotNull(GalvekScript.live) { "his script isn't running" }
                        var t = 0
                        while ((player.coords.level != 0 || player.isDelayed) && t++ < TABLET_TICKS) scope.advance()
                        check(player.coords.level == 0 && !script.inDream(player)) { "still at ${player.coords} after the tablet" }
                        var hp = player.hitpoints
                        var worst = 0
                        repeat(WAVE_TICKS) {
                            scope.advance()
                            worst = maxOf(worst, hp - player.hitpoints)
                            hp = player.hitpoints
                        }
                        val left = scope.npcRepo.findAll(ZoneKey.from(DECK_MIDDLE), 3).filter { it.isSlotAssigned && it.type.internalName in DREAM_NPCS }.toList()
                        println("GALVEK-TELEPORT out at ${player.coords}; largest drop $worst; on the deck ${left.map { it.type.internalName }}")
                        check(worst == 0) { "a hit of $worst followed them" }
                        check(left.none { it.type.internalName == TSUNAMI }) { "waves still on the deck: ${left.size}" }
                        check(left.none { script.fightOf(it) != null }) { "his fight goes on with nobody on the deck" }
                    }
                }
            }
        ) {
            world = this
        }
    }

    /** His bomb lands 57 on a player beside its tile (Dragon Slayer II: 115 on it, 57 beside it; no roll). */
    @Test
    fun GameTestState.`his bomb lands 57 on a player beside its tile`() =
        dream("his bomb beside the player") { scope, player, npc, script ->
            with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
            val typeless = ArrayList<Int>()
            heard(player, npc, typeless) {
                with(scope) { clickAttack(npc) }
                val f = forced(scope, npc, script, "bomb") { it.bombs.isNotEmpty() }
                val at = f.bombs.last().second
                // One step off it, inside the deck (GalvekArenaTest: all of x 1626-1636, z 5711-5732 is walkable).
                val beside = CARDINALS.map { (dx, dz) -> at.translate(dx, dz) }.first { it.x in DECK_X_IN && it.z in DECK_Z_IN }
                player.clearInteraction()
                with(scope) { player.moveGameClick(beside) }
                var t = 0
                while (f.bombs.isNotEmpty() && t++ < WAIT_TICKS) scope.advance()
                scope.advance(ticks = 2)
                println("GALVEK-BOMB-BESIDE bomb at ${at.x},${at.z}, player at ${player.coords.x},${player.coords.z}; typeless hits $typeless")
                check(player.coords.chebyshevDistance(at) == 1) { "not beside the bomb as it landed: ${player.coords}, bomb $at" }
            }
            check(typeless == listOf(GalvekScript.BOMB_BESIDE)) { "beside the bomb: typeless hits $typeless, not [${GalvekScript.BOMB_BESIDE}]" }
        }

    /** While his wave runs: no second wave and no pull (it could take a player out of the gap), each forced in vain. */
    @Test
    fun GameTestState.`while a wave runs he sends no second wave and no pull`() =
        dream("a wave, then a pull and a second wave forced") { scope, player, npc, script ->
            npc.hitpoints = npc.baseHitpointsLvl * WATER_PERCENT / 100
            with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
            with(scope) { clickAttack(npc) }
            forced(scope, npc, script, "tsunami_south") { waves(scope).isNotEmpty() }
            // His timer names the limit on the tick after the waves appear: no attack of his can fall on that tick.
            check(npc.actionDelay > scope.mapClock.cycle + 1) { "an attack of his could fall before the limit: action delay ${npc.actionDelay}, now ${scope.mapClock.cycle}" }
            scope.advance()
            val seen = BossSpecEngine.fired.size
            var ticks = 0
            for (special in listOf("pull", "tsunami_north", "tsunami_south")) {
                BossSpecEngine.forceSpecial = special
                var t = 0
                while (waves(scope).isNotEmpty() && t++ < SPEED * 2) {
                    val limit = BossAttackLimits.of(npc)
                    check(limit != null && limit.none { it == "pull" || it in GalvekScript.WAVES }) { "while a wave runs his attacks may be $limit" }
                    scope.advance()
                    ticks++
                }
            }
            BossSpecEngine.forceSpecial = null
            val during = BossSpecEngine.fired.drop(seen).filter { it.startsWith("${GalvekScript.KEY}:") }
            println("GALVEK-WAVE-ONLY $ticks ticks of the wave, his specials meanwhile $during; waves left ${waves(scope).size}")
            check(ticks > 0) { "the wave was gone at once" }
            check(during.none { it.substringAfter(':') == "pull" || it.substringAfter(':') in GalvekScript.WAVES }) { "during the wave he used $during" }
        }

    /**
     * His dragonfire from the bow at the landing's rows (z 5711 and 5712, 22 and 21 from his edge): it lands, with no
     * script error. Its flight there is past an anim's longest delay (254), which threw before and ended his attack.
     */
    @Test
    fun GameTestState.`his dragonfire from the bow reaches the landing`() =
        dream("his dragonfire at the landing") { scope, player, npc, script ->
            for (z in LANDING_Z) {
                with(scope) {
                    player.clearInteraction()
                    player.placeAt(CoordGrid(LANDING_X, z, DECK_LEVEL))
                }
                val typeless = ArrayList<Int>()
                val seen = BossSpecEngine.fired.size
                heard(player, npc, typeless) {
                    BossSpecEngine.forceSpecial = "dragonfire"
                    var t = 0
                    while (BossSpecEngine.fired.drop(seen).none { it == "${GalvekScript.KEY}:dragonfire" } && t++ < WAIT_TICKS) {
                        with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                        scope.advance()
                    }
                    BossSpecEngine.forceSpecial = null
                    // Its flight from 21-22 tiles, with room.
                    repeat(SPEED * 2) {
                        with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                        scope.advance()
                    }
                }
                val errors = ScriptErrors.seen()
                println("GALVEK-FIRE-LANDING at $LANDING_X,$z: phase ${script.fightOf(npc)?.phase}, typeless hits $typeless; script errors ${errors.size}")
                check(BossSpecEngine.fired.drop(seen).any { it == "${GalvekScript.KEY}:dragonfire" }) { "no dragonfire at $LANDING_X,$z in $WAIT_TICKS ticks" }
                check(errors.isEmpty()) { "his dragonfire at $LANDING_X,$z: $errors" }
                check(typeless.isNotEmpty()) { "his dragonfire at $LANDING_X,$z queued no hit" }
            }
        }

    /** Traps not yet armed (their warning still running) as he leaves phase 1 go without a blast: a player by one loses nothing to it. */
    @Test
    fun GameTestState.`traps not yet armed as phase 1 ends go without a blast`() =
        dream("his traps, then phase 2 at once") { scope, player, npc, script ->
            walkTo(scope, player, BY_TRAP)
            with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
            // Each hit by its source (his dragonfire is typeless too, and comes in these ticks): a trap's blast would
            // be none of his attacks'.
            val bombTicks = HashSet<Int>()
            val previous = CombatHooks.listener
            val heard = HitsOn(previous, player, npc, { scope.mapClock.cycle }, { scope.mapClock.cycle in bombTicks }) { false }
            CombatHooks.listener = heard
            try {
                with(scope) { clickAttack(npc) }
                val f = forced(scope, npc, script, "traps") { it.trapsSet > 0 }
                check(player.coords.chebyshevDistance(NEAR_TRAP) <= 1) { "not by the trap as it appeared: at ${player.coords}" }
                val armedAt = f.traps.minOf { it.armedAt }
                npc.hitpoints = npc.baseHitpointsLvl * WIND_PERCENT / 100
                var t = 0
                while (f.phase == 0 && t++ < WAIT_TICKS) {
                    bombTicks += f.bombs.map { it.first }
                    scope.advance()
                }
                val changedAt = scope.mapClock.cycle
                println("GALVEK-TRAP-UNARMED phase ${f.phase + 1} at tick $changedAt, first trap armed at $armedAt; gone off ${f.trapsGoneOff}, hits ${f.trapHits}, left ${f.traps.size}")
                check(changedAt < armedAt) { "the phase change came at $changedAt, after the traps armed at $armedAt: not the case this tests" }
                check(f.traps.isEmpty()) { "traps left in phase 2: ${f.traps.map { it.centre }}" }
                check(f.trapsGoneOff == 0 && f.trapHits == 0) { "unarmed traps went off: ${f.trapsGoneOff}, hits ${f.trapHits}" }
                repeat(TRAP_OUT_TICKS) {
                    bombTicks += f.bombs.map { it.first }
                    scope.advance()
                }
            } finally {
                CombatHooks.listener = previous
            }
            val other = heard.hits.filter { it.source == OTHER }
            println("GALVEK-TRAP-UNARMED hits ${heard.hits}")
            check(other.isEmpty()) { "typeless hits on the player by none of his attacks (the unarmed traps): $other; all hits ${heard.hits}" }
        }

    /** After each phase move he attacks again by himself: the player stands, Auto Retaliate off, and never hits him. */
    @Test
    fun GameTestState.`after a phase move he attacks a player who never hits him`() =
        dream("phase moves with the player idle") { scope, player, npc, script ->
            with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
            val f = checkNotNull(script.fightOf(npc)) { "no fight of his" }
            val theirs = ArrayList<Int>()
            // His attack: his attack delay set anew for a whole attack (one per attack, whatever it does).
            fun waitAttack(): Int {
                val before = npc.actionDelay
                val from = scope.mapClock.cycle
                fun struck() = npc.actionDelay != before && npc.actionDelay - npc.currentMapClock >= SPEED - 1
                var t = 0
                while (!struck() && t++ < WAIT_TICKS) held(scope, player, 1)
                return if (struck()) scope.mapClock.cycle - from else -1
            }
            heardOnHim(npc, theirs) {
                // From the start, before any move: on the landing, 22 from his edge.
                with(scope) { player.placeAt(CoordGrid(LANDING_X, FAR_Z, DECK_LEVEL)) }
                val first = waitAttack()
                println("GALVEK-IDLE phase 1: his first attack after $first ticks, the player at ${player.coords.x},${player.coords.z}")
                check(first in 0..WAIT_TICKS) { "he never attacked the idle player on the landing in $WAIT_TICKS ticks" }
                for ((percent, phase) in listOf(WIND_PERCENT to 1, WATER_PERCENT to 2, EARTH_PERCENT to 3)) {
                    npc.hitpoints = npc.baseHitpointsLvl * percent / 100
                    var t = 0
                    while (f.phase != phase && t++ < WAIT_TICKS) held(scope, player, 1)
                    check(f.phase == phase) { "phase ${phase + 1} never began at $percent%: phase ${f.phase + 1}" }
                    val after = waitAttack()
                    println("GALVEK-IDLE phase ${phase + 1}: his first attack $after ticks after the move; the player's hits on him ${theirs.size}")
                    check(after in 0..SPEED + 1) { "phase ${phase + 1}: his first attack $after ticks after the move (-1: none in $WAIT_TICKS)" }
                    if (phase == 1) {
                        // On the west side his target lost: he takes the player on again, no hit of theirs needed.
                        npc.clearInteraction()
                        val again = waitAttack()
                        println("GALVEK-IDLE phase 2: target lost, his next attack after $again ticks")
                        check(again in 0..SPEED * 2) { "phase 2: target lost, his next attack $again ticks after (-1: none in $WAIT_TICKS)" }
                    }
                }
            }
            check(theirs.isEmpty()) { "the player hit him: $theirs" }
        }

    /**
     * No safe spot (the Wiki names none): from every deck tile where the player's crossbow hits him, in every phase, he
     * attacks within his speed and a tick of the player's first hit. Tiles the crossbow can't hit him from are counted.
     */
    @Test
    fun GameTestState.`from every tile the crossbow hits him from he attacks within his speed`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        val deck = fill(checkNotNull(realCollision()) { "no real collision loaded" }, LANDING)
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                into()
                server("every deck tile, every phase") { player ->
                    val scope = checkNotNull(world)
                    val npc = galvek(scope)
                    val script = checkNotNull(GalvekScript.live) { "his script isn't running" }
                    val f = checkNotNull(script.fightOf(npc)) { "no fight of his" }
                    var his = -1
                    var theirs = -1
                    scope.eventBus.subscribeUnbound(NpcAttackHitEvent::class.java) { if (this.npc === npc) his = scope.mapClock.cycle }
                    val silent = ArrayList<String>()
                    var unhit = 0
                    var checked = 0
                    val checkedBy = IntArray(PHASES)
                    val landingBy = IntArray(PHASES)
                    val landing = deck.count { it.z in LANDING_Z }
                    heardOnHim(npc, ArrayList()) {
                        val previous = CombatHooks.listener
                        CombatHooks.listener = Heard(previous) { target, hit -> if (target === npc && hit.isFromPlayer && theirs < 0) theirs = scope.mapClock.cycle }
                        try {
                            for ((phase, percent) in listOf(0 to FULL_PERCENT, 1 to WIND_PERCENT, 2 to WATER_PERCENT, 3 to EARTH_PERCENT)) {
                                npc.hitpoints = npc.baseHitpointsLvl * percent / 100
                                // Bolts for every tile of the phase: the kit's 100 ran out in phase 1 before.
                                player.worn[Wearpos.Quiver.slot] = InvObj(scope.objTypes.values.first { it.internalName == GEAR.ammo }, TILE_BOLTS)
                                with(scope) { player.placeAt(BOW_FRONT) }
                                with(scope) { clickAttack(npc) }
                                var t = 0
                                while (f.phase != phase && t++ < WAIT_TICKS) scope.advance()
                                check(f.phase == phase) { "phase ${phase + 1} never began: phase ${f.phase + 1}" }
                                for (tile in deck.sortedWith(compareBy({ it.z }, { it.x }))) {
                                    if (tile.x in npc.coords.x until npc.coords.x + npc.size && tile.z in npc.coords.z until npc.coords.z + npc.size) continue
                                    npc.hitpoints = npc.baseHitpointsLvl * percent / 100
                                    with(scope) {
                                        player.setCurrentLevel(stats.hitpoints, HELD_HP)
                                        player.clearInteraction()
                                        player.placeAt(tile)
                                    }
                                    scope.advance()
                                    // The landing's rows: past the crossbow's reach in phases 1-3 (placed there by hand,
                                    // not attacking, the player is still attacked within his speed: his reach is 22); in
                                    // phase 4, from the middle (z 5718, 6-7 tiles off), the crossbow's tiles as any other.
                                    if (tile.z in LANDING_Z && phase != MIDDLE_PHASE) {
                                        val before = npc.actionDelay
                                        fun struck() = npc.actionDelay != before && npc.actionDelay - npc.currentMapClock >= SPEED - 1
                                        t = 0
                                        while (!struck() && t++ < SPEED + 1) scope.advance()
                                        landingBy[phase]++
                                        if (!struck()) silent += "phase ${phase + 1} on the landing at ${tile.x},${tile.z} (he at ${npc.coords.x},${npc.coords.z})"
                                        continue
                                    }
                                    // Stood there, not walking: the crossbow hits from here or the tile doesn't count.
                                    theirs = -1
                                    his = -1
                                    val seen = BossSpecEngine.fired.size
                                    with(scope) { clickAttack(npc) }
                                    t = 0
                                    while (theirs < 0 && player.coords == tile && t++ < SPEED * 2) scope.advance()
                                    if (theirs < 0 || player.coords != tile) {
                                        unhit++
                                        continue
                                    }
                                    checked++
                                    checkedBy[phase]++
                                    if (tile.z in LANDING_Z) landingBy[phase]++
                                    t = 0
                                    fun attacked() = his >= theirs || BossSpecEngine.fired.drop(seen).any { it.startsWith("${GalvekScript.KEY}:") }
                                    while (!attacked() && t++ < SPEED + 1) scope.advance()
                                    if (!attacked()) {
                                        silent += "phase ${phase + 1} at ${tile.x},${tile.z} (he at ${npc.coords.x},${npc.coords.z}, distance ${player.coords.chebyshevDistance(npc.coords)}, " +
                                            "his interaction ${npc.interaction?.javaClass?.simpleName}, mode ${npc.mode}, delayed ${npc.isDelayed}, action delay ${npc.actionDelay - npc.currentMapClock})"
                                    }
                                }
                            }
                        } finally {
                            CombatHooks.listener = previous
                        }
                    }
                    println("GALVEK-EVERY-TILE checked $checked tiles over 4 phases, $unhit the crossbow didn't hit him from; silent ${silent.size}: ${silent.take(SILENT_SHOWN)}")
                    println("GALVEK-EVERY-TILE checked by phase ${checkedBy.toList()}, the landing's $landing tiles by phase ${landingBy.toList()}")
                    check(checkedBy.all { it >= MIN_TILES }) { "a phase with under $MIN_TILES tiles checked: ${checkedBy.toList()}" }
                    check(landing > 0 && landingBy.all { it == landing }) { "the landing's $landing tiles by phase: ${landingBy.toList()}" }
                    check(silent.isEmpty()) { "he didn't attack within ${SPEED + 1} ticks from ${silent.size} tiles: ${silent.take(SILENT_SHOWN)}" }
                }
            }
        ) {
            world = this
        }
    }

    /** Typeless hits his fight queues on [player] while [block] runs (his bomb, his traps), by [CombatHooks.listener]. */
    private fun heard(player: Player, npc: Npc, into: MutableList<Int>, block: () -> Unit) {
        val previous = CombatHooks.listener
        CombatHooks.listener = Heard(previous) { target, hit -> if (target === player && hit.type == HitType.Typeless && !hit.isFromPlayer) into += hit.damage }
        try {
            block()
        } finally {
            CombatHooks.listener = previous
        }
    }

    /** The player's hits queued on [npc] while [block] runs. */
    private fun heardOnHim(npc: Npc, into: MutableList<Int>, block: () -> Unit) {
        val previous = CombatHooks.listener
        CombatHooks.listener = Heard(previous) { target, hit -> if (target === npc && hit.isFromPlayer) into += hit.damage }
        try {
            block()
        } finally {
            CombatHooks.listener = previous
        }
    }

    /** Passes everything on to [next]; each queued hit to [hit] too. */
    private class Heard(private val next: CombatListener?, private val hit: (PathingEntity, Hit) -> Unit) : CombatListener {
        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            next?.hitQueued(target, hit, delay)
            this.hit(target, hit)
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {
            next?.accuracy(source, target, style, success)
        }

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {
            next?.maxHit(source, target, style, max)
        }

        override fun attackDelay(player: Player, cycles: Int) {
            next?.attackDelay(player, cycles)
        }

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
            next?.special(source, name, trigger)
        }
    }

    /**
     * Passes everything on to [next]; records each hit queued on [player]: its tick, type, damage, delay, his last
     * special then, and its source by the tick. A typeless hit is his dragonfire's if he breathed one that tick (its
     * one hit, with a flight), else a bomb's if a bomb landed that tick ([bombNow]; it queues its hit as it lands),
     * else the wave's if a wave stood on the player's tile or the one before it in its column ([waveOn]: the sweep
     * queues its hit as it steps over the player), else none of these ([OTHER]).
     */
    private class HitsOn(
        private val next: CombatListener?,
        private val player: Player,
        private val boss: Npc,
        private val now: () -> Int,
        private val bombNow: () -> Boolean,
        private val waveOn: () -> Boolean,
    ) : CombatListener {
        class Queued(val tick: Int, val type: HitType, val damage: Int, val delay: Int, val special: String?, val source: String) {
            override fun toString(): String = "t$tick $type $damage in ${delay}t ($source; last special $special)"
        }

        val hits = ArrayList<Queued>()
        private var lastSpecial: String? = null

        /** The tick a dragonfire of his was heard whose hit is not yet queued (each breath queues one, with a flight). */
        private var fireOwedAt = -1

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            next?.hitQueued(target, hit, delay)
            if (target !== player || hit.isFromPlayer) return
            val source =
                when {
                    hit.type != HitType.Typeless -> PLAIN
                    fireOwedAt == now() && delay > 0 -> FIRE.also { fireOwedAt = -1 }
                    bombNow() -> BOMB
                    waveOn() -> WAVE
                    else -> OTHER
                }
            hits += Queued(now(), hit.type, hit.damage, delay, lastSpecial, source)
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {
            next?.accuracy(source, target, style, success)
        }

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {
            next?.maxHit(source, target, style, max)
        }

        override fun attackDelay(player: Player, cycles: Int) {
            next?.attackDelay(player, cycles)
        }

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
            next?.special(source, name, trigger)
            if (source !== boss) return
            lastSpecial = name
            if (name.substringAfter(':') in GalvekScript.FIRES) fireOwedAt = now()
        }
    }

    /** In the dream ([into]), then [block] on him and his script. */
    private fun GameTestState.dream(desc: String, block: (GameTestScope, Player, Npc, GalvekScript) -> Unit) {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                into()
                server(desc) { player ->
                    val scope = checkNotNull(world)
                    val npc = galvek(scope)
                    val script = checkNotNull(GalvekScript.live) { "his script isn't running" }
                    // He attacks from the first tick, so the player starts with more health than any one of his hits.
                    // This sets it once: every wait in which he can attack must set it again on each tick ([held],
                    // [walkTo] or by hand), or his hits add up and a death ends a test meant for something else.
                    with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                    try {
                        block(scope, player, npc, script)
                    } finally {
                        BossSpecEngine.forceSpecial = null
                    }
                }
            }
        ) {
            world = this
        }
    }

    /** The quest done, the kit on, Auto Retaliate off, the Wiki's boss; Reminisce at the pool. */
    private fun PlaythroughBuilder.into() {
        setVarbit(QUEST, COMPLETE)
        setVarp("option_nodef", 1)
        with(KIT) { pack() }
        setVarp("com_mode", RAPID)
        server("the boss as the Wiki has him") { player ->
            player.setBossDifficulty(BossDifficulty.Normal)
            player.setBossAutoPrayer(false)
        }
        standAt(BY_POOL, teleport = true)
        locOp(POOL_LOC, "Reminisce", near = POOL_AT, radius = 1)
        expectNear(LANDING, radius = 1, walkable = true)
    }

    /** [special] forced until [done] says it came; his fight. */
    private fun forced(scope: GameTestScope, npc: Npc, script: GalvekScript, special: String, done: (GalvekScript.Fight) -> Boolean): GalvekScript.Fight {
        BossSpecEngine.forceSpecial = special
        var t = 0
        while (script.fightOf(npc)?.let(done) != true && t++ < WAIT_TICKS) scope.advance()
        BossSpecEngine.forceSpecial = null
        val f = checkNotNull(script.fightOf(npc)) { "no fight of his" }
        check(done(f)) { "no $special in $WAIT_TICKS ticks: phase ${f.phase}, he at ${npc.coords} with ${npc.hitpoints}" }
        return f
    }

    /**
     * [to] by a click and a walk; [hold]: their health held at [HELD_HP] each tick (he attacks a player who stands).
     * A walk that stops short (his pull moves the player, ending it) is clicked again, at most [WALK_CLICKS] times.
     */
    private fun walkTo(scope: GameTestScope, player: Player, to: CoordGrid, hold: Boolean = true) {
        var clicks = 0
        var t = 0
        var last: CoordGrid? = null
        while (player.coords != to && t < WAIT_TICKS * WALK_CLICKS) {
            // Stopped: no route left and no step since the last tick (the first click, or a walk cut short).
            if (clicks == 0 || (player.routeDestination.isEmpty() && player.coords == last)) {
                check(clicks < WALK_CLICKS) { "never reached $to after $clicks clicks: at ${player.coords}" }
                with(scope) { player.moveGameClick(to) }
                clicks++
            }
            last = player.coords
            if (hold) with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
            scope.advance()
            t++
        }
        check(player.coords == to) { "never reached $to in $t ticks, $clicks clicks: at ${player.coords}" }
    }

    /** [ticks] ticks with [player]'s health held at [HELD_HP] each tick: no death of theirs ends what is under test. */
    private fun held(scope: GameTestScope, player: Player, ticks: Int) {
        repeat(ticks) {
            with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
            scope.advance()
        }
    }

    @Test
    fun GameTestState.`stood on his bomb the player dies a safe death and is back by the pool`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                setVarbit(QUEST, COMPLETE)
                give(KEPT, 1)
                server("the boss as the Wiki has him") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                standAt(BY_POOL, teleport = true)
                locOp(POOL_LOC, "Reminisce", near = POOL_AT, radius = 1)
                expectNear(LANDING, radius = 1, walkable = true)
                server("his bomb, stood on") { player ->
                    val scope = checkNotNull(world)
                    val npc = galvek(scope)
                    val script = checkNotNull(GalvekScript.live) { "his script isn't running" }
                    val base = player.baseHitpointsLvl
                    BossSpecEngine.forceSpecial = "bomb"
                    with(scope) { clickAttack(npc) }
                    var t = 0
                    while ((script.fightOf(npc)?.bombsFired ?: 0) == 0 && t++ < WAIT_TICKS) scope.advance()
                    BossSpecEngine.forceSpecial = null
                    check((script.fightOf(npc)?.bombsFired ?: 0) > 0) { "no bomb in $WAIT_TICKS ticks" }
                    // The player walks onto the tile it was fired at (the Attack walk took them on past it).
                    val at = checkNotNull(script.fightOf(npc)?.bombs?.lastOrNull()?.second) { "the bomb has no tile" }
                    with(scope) { player.moveGameClick(at) }
                    var hp = player.hitpoints
                    t = 0
                    while (script.inDream(player) && t++ < DEATH_TICKS) {
                        hp = minOf(hp, player.hitpoints)
                        scope.advance()
                    }
                    println("GALVEK-BOMB stood on at $at: lowest $hp of $base, then at ${player.coords} with ${player.hitpoints}")
                    check(hp <= 0) { "the bomb stood on left ${player.hitpoints} of $base" }
                    check(player.coords.chebyshevDistance(GalvekScript.POOL) <= POOL_RADIUS) { "not back by the pool: ${player.coords}" }
                    check(player.hitpoints == base) { "stats not restored: ${player.hitpoints} of $base" }
                }
                expectCarrying(KEPT)
            }
        ) {
            world = this
        }
    }

    @Test
    fun GameTestState.`a real kill through his four phases by a player who acts`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        val won = ArrayList<String>()
        val deck = fill(checkNotNull(realCollision()) { "no real collision loaded" }, LANDING)
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                setVarbit(QUEST, COMPLETE)
                setVarp("option_nodef", 1)
                packPartV()
                setVarp("com_mode", RAPID)
                server("the boss as the Wiki has him, no prayer flicked for the player") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                standAt(BY_POOL, teleport = true)
                heldOp(EXTENDED_ANTIFIRE, "Drink")
                heldOp(RANGING_POTION, "Drink")
                locOp(POOL_LOC, "Reminisce", near = POOL_AT, radius = 1)
                expectNear(LANDING, radius = 1, walkable = true)
                server("Galvek fought through his four phases as a player fights him") { player ->
                    val scope = checkNotNull(world)
                    val npc = galvek(scope)
                    val script = checkNotNull(GalvekScript.live) { "his script isn't running" }
                    // Cleared before the Act reads its size: cleared after, it counted none of his specials (silences).
                    BossSpecEngine.fired.clear()
                    val act = Act(scope, npc, script, deck)
                    val fight = partVFight(scope, act)
                    act.onPhase = { from, ticks ->
                        won += "phase ${from + 1} in $ticks ticks; ${fight.result}"
                        println("WON-FIGHT galvek phase ${from + 1}: $ticks ticks; ${fight.result}; ${act.story()}")
                    }
                    val kills = player.collectionLog.kills[GalvekScript.KEY] ?: 0
                    val previous = CombatHooks.listener
                    CombatHooks.listener = act.listen(previous)
                    try {
                        fight.fight(npc, "protect_from_magic", maxTicks = MAX_TICKS)
                    } finally {
                        CombatHooks.listener = previous
                        println("GALVEK-FIGHT ${fight.result}; brews ${fight.brewed}, super restores ${fight.restored}; ${act.story()}")
                        println("GALVEK-HITS every hit of $BIG_HIT or more: ${act.allBigHits()}")
                        println("GALVEK-SILENCES ${act.allSilences().size}: ${act.allSilences()}")
                    }
                    println("WON-FIGHT galvek phase 4: ${fight.result}; ${act.story()}")
                    val seen = BossSpecEngine.fired.filter { it.startsWith("${GalvekScript.KEY}:") }.map { it.substringAfter(':') }.toSet()
                    println("GALVEK-SPECIALS seen $seen")
                    var waited = 0
                    while (player.collectionLog.kills[GalvekScript.KEY] != kills + 1 && waited++ < DEATH_TICKS) scope.advance()
                    check(player.collectionLog.kills[GalvekScript.KEY] == kills + 1) { "his kill didn't count" }
                    check(act.phasesSeen == listOf(0, 1, 2, 3)) { "phases seen ${act.phasesSeen}; ${act.story()}" }
                    check(act.trapHits() == 0) { "a trap's blast hit the player; ${act.story()}" }
                    println("GALVEK-AFTER-CHANGE first and second attack after each phase change: ${act.afterChange}")
                    check(act.afterChange.size == 3) { "attacks after 3 phase changes: ${act.afterChange}" }
                    waited = 0
                    while (script.inDream(player) && waited++ < DEATH_TICKS) scope.advance()
                    check(player.coords.chebyshevDistance(GalvekScript.POOL) <= POOL_RADIUS) { "after the kill not back by the pool: ${player.coords}" }
                }
            }
        ) {
            world = this
        }
        println("GALVEK-WON ${won.joinToString(" | ")}")
    }

    /**
     * What a player who knows him does besides attacking (Wiki "Galvek"), by real clicks; what he does is read from his
     * fight only to see what a player sees (a trap, a bomb's tile, a wave, a rock in the air).
     */
    internal class Act(private val scope: GameTestScope, private val boss: Npc, private val script: GalvekScript, private val deck: Set<CoordGrid>) {
        var antifire: () -> Boolean = { false }
        var onPhase: (Int, Int) -> Unit = { _, _ -> }
        val phasesSeen = ArrayList<Int>()
        private var ticks = 0
        private var phaseSince = 0
        private var bombsSeen = 0
        private var bombSteps = 0
        /** The bombs falling at the last tick, and the player's tile then: his tick lands them before the player moves. */
        private var falling: List<Pair<Int, CoordGrid>> = emptyList()
        private var lastTile: CoordGrid? = null
        private var waveRuns = 0
        private var rockSteps = 0
        private var lineSteps = 0
        private var stepTo: CoordGrid? = null
        private var stepTicks = 0
        private var drunk = 0
        /** Each hit of 20 or more queued on the player: when, what, where, and what was out. */
        private val bigHits = ArrayList<String>()
        /** His last special and his last plain attack's style (the listener). */
        private var lastSpecial: String? = null
        private var lastStyle: String? = null
        /** His silences of [SILENCE_TICKS] ticks or more, with the state of both. */
        private val silences = ArrayList<String>()

        fun allSilences(): List<String> = silences

        /** The tick his hitpoints first went below each threshold. */
        private val crossed = LinkedHashMap<Int, Int>()
        /** By phase (his fight's): the tick it began, his attacks in it, the player's hits on him and their damage. */
        private val phaseStart = LinkedHashMap<Int, Int>()
        private val hisAttacks = HashMap<Int, Int>()
        private val playerHits = HashMap<Int, Int>()
        private val playerDamage = HashMap<Int, Int>()

        /** Installed over the fight ([CombatHooks.listener], passing all on): his hits on the player, the player's on him. */
        fun listen(next: CombatListener?): CombatListener =
            object : CombatListener {
                override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
                    next?.hitQueued(target, hit, delay)
                    val f = his ?: return
                    val p = scope.player
                    if (target === boss && hit.isFromPlayer) {
                        playerHits.merge(f.phase, 1, Int::plus)
                        playerDamage.merge(f.phase, hit.damage, Int::plus)
                    }
                    if (target === p && hit.damage >= BIG_HIT) {
                        val what = if (hit.type == HitType.Typeless) lastSpecial else "${lastStyle ?: "?"} (last special $lastSpecial)"
                        val wavesNow = waves(scope).map { "${it.coords.x},${it.coords.z}" }
                        bigHits += "t$ticks ${hit.damage} ${hit.type} $what in ${delay}t; at ${p.coords.x},${p.coords.z} (${p.hitpoints} hp) " +
                            "phase ${f.phase + 1}; waves $wavesNow bombs ${f.bombs.map { "${it.second.x},${it.second.z}" }}"
                    }
                }

                override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) {
                    next?.accuracy(source, target, style, success)
                }

                override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {
                    next?.maxHit(source, target, style, max)
                    if (source === boss) lastStyle = "$style max $max"
                }

                override fun attackDelay(player: Player, cycles: Int) {
                    next?.attackDelay(player, cycles)
                }

                override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) {
                    next?.special(source, name, trigger)
                    if (source === boss) lastSpecial = name
                }
            }

        fun allBigHits(): List<String> = bigHits

        /** Per phase: when it began against when his hitpoints crossed its threshold, his attacks, the player's hits. */
        fun phases(): String =
            phaseStart.entries.joinToString(" | ") { (phase, at) ->
                val below = GalvekFightTest.THRESHOLDS.getOrNull(phase - 1)
                "phase ${phase + 1} from t$at" + (below?.let { " (below $it% at t${crossed[it]})" } ?: "") +
                    ": his attacks ${hisAttacks[phase] ?: 0}, the player's hits ${playerHits[phase] ?: 0} for ${playerDamage[phase] ?: 0}"
            }
        /**
         * Ticks of his attacks: one each time his attack delay is set anew for a whole attack (his speed from now), so one
         * attack is one, whatever it does (his dragonfire both fires its special and rolls a hit: counted by those, it was
         * two, a tick apart).
         */
        private val attacks = ArrayList<Int>()
        private var lastDelay = boss.actionDelay
        private var changedAt = -1
        /** After each phase change, the ticks to his first and second attack. */
        val afterChange = ArrayList<Pair<Int, Int>>()

        private val his: GalvekScript.Fight?
            get() = script.fightOf(boss)

        fun trapHits(): Int = lastTrapHits

        private var lastTrapHits = 0

        fun story(): String {
            val f = his
            return "phase ${f?.phase}; bombs ${f?.bombsFired} (steps $bombSteps), traps set ${f?.trapsSet} gone off ${f?.trapsGoneOff} hit ${f?.trapHits}, " +
                "waves run $waveRuns, rocks stepped $rockSteps (binds ${f?.binds}), to the line $lineSteps, antifire again $drunk; " +
                "he at ${boss.coords} with ${boss.hitpoints}; player at ${scope.player.coords} with ${scope.player.hitpoints}; " +
                "phases ${phases()}; big hits ${bigHits.takeLast(BIG_HITS_SHOWN)}"
        }

        /** Wiki: phase 1 "Pray Magic"; then his ranged (more common in phase 3) with his magic: Protect from Missiles. */
        fun prayer(): String = if ((his?.phase ?: 0) == 0) "protect_from_magic" else "protect_from_missiles"

        fun react(npc: Npc): Boolean {
            val f = his ?: return false
            val p = scope.player
            ticks++
            lastTrapHits = f.trapHits
            // A bomb that landed since the last tick: the player was off its tile as it landed (his tick, before theirs).
            for ((_, at) in falling.filter { it !in f.bombs }) {
                check(lastTile != at) { "a bomb landed on the player at $at; ${story()}" }
            }
            falling = f.bombs.toList()
            lastTile = p.coords
            val percent = boss.hitpoints * 100 / boss.baseHitpointsLvl.coerceAtLeast(1)
            // A long silence of his: what both stood where, his interaction and delays, once per silence.
            val lastAttack = attacks.lastOrNull() ?: 0
            if (ticks - lastAttack == SILENCE_TICKS) {
                silences += "t$ticks silent since t$lastAttack: player at ${p.coords.x},${p.coords.z} (interaction ${p.interaction?.javaClass?.simpleName}), " +
                    "he at ${boss.coords.x},${boss.coords.z} size ${boss.size}, distance ${p.coords.chebyshevDistance(boss.coords)}, " +
                    "his interaction ${boss.interaction?.javaClass?.simpleName}, mode ${boss.mode}, delayed ${boss.isDelayed}, " +
                    "action delay ${boss.actionDelay - boss.currentMapClock}, limit ${BossAttackLimits.of(boss)}, phase ${f.phase + 1}, $percent%"
            }
            for (below in GalvekFightTest.THRESHOLDS) if (percent < below && below !in crossed) crossed[below] = ticks
            if (boss.actionDelay != lastDelay) {
                lastDelay = boss.actionDelay
                if (boss.actionDelay - boss.currentMapClock >= SPEED - 1) {
                    attacks += ticks
                    hisAttacks.merge(f.phase, 1, Int::plus)
                }
            }
            if (changedAt >= 0) {
                val next = attacks.filter { it >= changedAt }.distinct()
                if (next.size >= 2) {
                    afterChange += (next[0] - changedAt) to (next[1] - next[0])
                    check(next[0] - changedAt <= SPEED + 1 && next[1] - next[0] <= SPEED + 1) {
                        "after phase ${f.phase + 1} began his attacks came ${next[0] - changedAt} and ${next[1] - next[0]} ticks apart; ${story()}"
                    }
                    changedAt = -1
                }
            }
            if (phasesSeen.lastOrNull() != f.phase) {
                if (phasesSeen.isNotEmpty()) onPhase(phasesSeen.last(), ticks - phaseSince)
                phasesSeen += f.phase
                phaseStart[f.phase] = ticks
                phaseSince = ticks
                if (phasesSeen.size > 1) changedAt = ticks
                // Traps go off as he leaves phase 1: none may be left for the waves.
                if (f.phase > 0) check(f.traps.isEmpty()) { "traps left in phase ${f.phase + 1}: ${f.traps.map { it.centre }}" }
                if (f.phase > 0 && phasesSeen.size == 2) check(p.coords.x in LINE_X) { "his traps went off with the player off the line at ${p.coords}" }
                check(f.trapHits == 0) { "a trap's blast hit the player; ${story()}" }
            }
            if (ticks % ANTIFIRE_AGAIN == 0) {
                if (antifire()) drunk++
                return true
            }
            // The wave: its gap's column at once, the nearest tile of it.
            val waves = scope.npcRepo.findAll(ZoneKey.from(DECK_MIDDLE), 3).filter { it.type.internalName == TSUNAMI && it.isSlotAssigned }.toList()
            if (waves.isNotEmpty()) {
                val taken = waves.map { it.coords.x }.toSet()
                val gap = GalvekScript.DECK_X.firstOrNull { it !in taken }
                if (gap != null && p.coords.x != gap) {
                    val to = deck.filter { it.x == gap && safe(it, f) }.minByOrNull { it.chebyshevDistance(p.coords) }
                    if (to != null && walk(to)) waveRuns++
                    return true
                }
            }
            // A bomb: two tiles off where it lands, on a safe tile (in the wave's gap while a wave runs).
            if (f.bombsFired > bombsSeen) {
                bombsSeen = f.bombsFired
                val at = f.bombs.lastOrNull()?.second ?: p.coords
                val gapX = if (waves.isNotEmpty()) p.coords.x else null
                val out = deck.filter { it.chebyshevDistance(at) >= 2 && safe(it, f) && (gapX == null || it.x == gapX) }.minByOrNull { it.chebyshevDistance(p.coords) }
                if (out != null && walk(out)) {
                    bombSteps++
                    return true
                }
            }
            // The earth rock: off its tile, one square.
            val rock = f.rocks.firstOrNull { it.second == p.coords }
            if (rock != null) {
                val out = CARDINALS.map { (dx, dz) -> p.coords.translate(dx, dz) }.firstOrNull { it in deck && safe(it, f) && !underHim(it) }
                if (out != null && walk(out)) {
                    rockSteps++
                    return true
                }
            }
            // From the wave's warning until it has passed: in the gap, and no Attack click unless he is in the crossbow's
            // reach from there (a click from further walks the player out of the gap).
            if (waves.isNotEmpty() && !inReach(p.coords)) {
                pending()
                return true
            }
            // Phase 1: on the line in front of him between the traps (Wiki), before a trap is ever set.
            if (f.phase == 0 && p.coords.x !in LINE_X) {
                val to = deck.filter { it.x in LINE_X && safe(it, f) }.minByOrNull { it.chebyshevDistance(p.coords) }
                if (to != null && walk(to)) {
                    lineSteps++
                    return true
                }
            }
            if (pending()) return true
            return false
        }

        /** Not within a tile of a live trap (or of where one will lie in phase 1), not under him, not where a bomb lands. */
        private fun safe(t: CoordGrid, f: GalvekScript.Fight): Boolean {
            if (underHim(t)) return false
            val traps = if (f.phase == 0) GalvekScript.TRAP_TILES else f.traps.map { it.centre }
            if (traps.any { it.chebyshevDistance(t) <= 1 }) return false
            return f.bombs.none { it.second.chebyshevDistance(t) <= 1 }
        }

        /** The crossbow reaches him from [t]: its distance to the nearest tile of his footprint. */
        private fun inReach(t: CoordGrid): Boolean {
            val dx = maxOf(boss.coords.x - t.x, 0, t.x - (boss.coords.x + boss.size - 1))
            val dz = maxOf(boss.coords.z - t.z, 0, t.z - (boss.coords.z + boss.size - 1))
            return maxOf(dx, dz) <= CROSSBOW_REACH
        }

        private fun underHim(t: CoordGrid): Boolean =
            t.x in boss.coords.x until boss.coords.x + boss.size && t.z in boss.coords.z until boss.coords.z + boss.size

        private fun pending(): Boolean {
            val going = stepTo ?: return false
            if (scope.player.coords != going && ++stepTicks <= STEP_TICKS) return true
            stepTo = null
            return false
        }

        private fun walk(to: CoordGrid): Boolean {
            val p = scope.player
            if (p.coords == to) return false
            with(scope) { p.moveGameClick(to) }
            stepTo = to
            stepTicks = 0
            return true
        }
    }

    /** His last attacker as the game keeps it (the varn single combat and lastAttackingPlayerUid read). */
    private val Npc.lastAttacker: PlayerUid? by typePlayerUidVarn(varns.aggressive_player)

    private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    internal companion object {
        /**
         * Dragon Slayer II's level (its requirements: 75 Magic, 50 Hitpoints; the medium set's 70s): Wiki "Galvek"
         * "Pray Magic" then "Pray Ranged"; the quick guide: an anti-dragon shield and an antifire both. A rune crossbow,
         * black d'hide, the anti-dragon shield and a plain antifire (a super antifire needs 92 Herblore): his fires to 3.
         * Sharks; food and potions an estimate of a trip.
         */
        val GEAR =
            CombatGear(
                "the quest's level, ranged, crossbow and anti-dragon shield",
                CombatStats.MEDIUM,
                weapon = "xbows_crossbow_runite",
                ammo = "xbows_crossbow_bolts_runite",
                armour = listOf("coif", "black_dragonhide_body", "black_dragonhide_chaps", "black_dragon_vambraces", "leather_boots", "amulet_of_glory", "antidragonbreathshield"),
                food = "shark",
            )
        val KIT =
            FightKit(
                GEAR,
                "Wiki, Galvek and Dragon Slayer II: anti-dragon shield and antifire, Protect from Magic then Missiles, the quest's levels (supplies an estimate)",
                // 28 slots: the set's 3 sharks and these 18, 4 prayer potions, 2 antifires, 1 left.
                food = 18,
                pray = "protect_from_magic",
                restores = 4,
            )
        /**
         * The Wiki's Part V list for his fight (Dragon_Slayer_II.wiki, Part V): [GEAR] (the quest's levels, a rune
         * crossbow, the anti-dragon shield), a prayer potion, an extended antifire, a ranging potion, "the remaining slots
         * ... Saradomin brews and super restores in a ratio of 3 brews to 1 super restore". 28 slots: the set's 3 sharks, 2
         * prayer potions, 1 extended antifire, 1 ranging potion, [BREWS] brews and [SUPER_RESTORES] super restores. Left
         * out: ruby and diamond bolts (e) (their effects came with rsmod-backlog#1453, after this kit; taking them in is
         * a baseline change of its own), the
         * stamina potion and the emergency teleport (the fight is fought to its end).
         */
        val PART_V =
            FightKit(
                GEAR,
                "Wiki, Dragon Slayer II Part V: prayer, extended antifire and ranging potions, brews and super restores 3 to 1",
                food = 0,
                pray = "protect_from_magic",
                restores = 2,
            )
        const val EXTENDED_ANTIFIRE = "4dose2antidragon"
        /** Ranging potion(4): +4 and 10% Ranged (HerbloreData's Drink). */
        const val RANGING_POTION = "4doserangerspotion"
        const val BREWS = 16
        const val SUPER_RESTORES = 5

        /** [PART_V] worn and packed. */
        fun PlaythroughBuilder.packPartV() {
            with(PART_V) { pack() }
            give(EXTENDED_ANTIFIRE)
            give(RANGING_POTION)
            give("4dose${Brews().brew}", BREWS)
            give("4dose${Brews().restore}", SUPER_RESTORES)
        }

        /** His fight with [PART_V] as [act] plays it: brews where food would be eaten, the extended antifire again. */
        fun partVFight(scope: GameTestScope, act: Act): RealFight {
            val fight =
                RealFight(
                    scope,
                    food = PART_V.gear.food,
                    react = act::react,
                    eatBelow = EAT_BELOW,
                    prayFor = { act.prayer() },
                    brews = Brews(),
                ) { "GALVEK ${act.story()}" }
            act.antifire = {
                val dose = (1..4).map { "${it}dose2antidragon" }.firstOrNull(fight::holds)
                if (dose != null) fight.held(dose, "Drink")
                dose != null
            }
            return fight
        }

        /** com_mode's value for a crossbow's second stance (Rapid). */
        const val RAPID = 1
        const val QUEST = "ds2"
        /** DragonSlayerII.COMPLETE. */
        const val COMPLETE = GalvekScript.QUEST_COMPLETE
        /** specs/galvek.toml [arena] refuse's line. */
        const val REFUSED = "You can't remember anything to reminisce about yet."
        const val POOL_LOC = "ds2_guild_dream_pool"
        val POOL_AT = CoordGrid(2466, 2846, 0)
        val BY_POOL = GalvekScript.POOL
        /** specs/galvek.toml [arena] entry's land (GalvekArenaTest's landing). */
        val LANDING = CoordGrid(1635, 5711, 2)
        val DECK_MIDDLE = CoordGrid(1631, 5721, 2)
        /** The Wiki's "north-south line in front of him between the east and west traps": clear of every trap's 3x3. */
        val LINE_X = 1630..1632
        const val TSUNAMI = "galvek_tsunami"
        const val GALVEK = "galvek_fire"
        /** Something carried in: still carried after the safe death. */
        const val KEPT = "coins"
        /** Our estimate: a shark heals 20; his plain hits reach 28, two in a row before the next bite leave them up. */
        const val EAT_BELOW = 45
        /** In phase 3 (his health under 50%), then in phase 4 (under 25%). */
        const val WATER_PERCENT = 45
        /** In phase 2 (under 75%). */
        const val WIND_PERCENT = 70
        const val EARTH_PERCENT = 20
        const val EARTH = 3
        /** The wave's far end from the bow: the deck's south row. */
        const val FAR_Z = 5711
        /** The wave's windup and its 23 steps, with room. */
        const val WAVE_TICKS = 40
        /** Mod Ash: the tsunami hits 70-120. */
        const val WAVE_MIN = 70
        /** Health held above any one of his hits (a wave up to 120), so a hit is seen, not a death. */
        const val HELD_HP = 250
        const val WAVE_MAX = 120
        /** Infobox: his ranged, magic and slash hit 28 at most. */
        const val PLAIN_MAX = 28
        /** Dragon Slayer II: the bomb's fixed 115 on its tile. */
        const val BOMB_ON_MAX = 115
        /** Wiki "Dragonfire/Galvek": his fire on a player with an anti-dragon shield, at most 18 (no antifire). */
        const val SHIELDED_FIRE_MAX = 18
        /** A hit's source in the wave test. */
        const val PLAIN = "his plain attack"
        const val BOMB = "a bomb"
        const val WAVE = "the wave"
        const val FIRE = "his dragonfire"
        const val OTHER = "none of his own"
        /** walkTo's clicks at most: one, and again each time a walk stops short (a pull, or a delay after it). */
        const val WALK_CLICKS = 8
        /** A bomb beside a player hits 57 (Dragon Slayer II): anything that high after his death is a bomb's or a wave's. */
        const val BOMB_BESIDE_MIN = 57
        /** By the trap at [NEAR_TRAP] (within one tile of it), on the line beside it, and back beside it. */
        val NEAR_TRAP = CoordGrid(1634, 5725, 2)
        val BY_TRAP = CoordGrid(1634, 5726, 2)
        val OFF_TRAP = CoordGrid(1631, 5726, 2)
        val BESIDE_TRAP = CoordGrid(1633, 5726, 2)
        /** A warning's ticks and a walk of three tiles, with room. */
        const val TRAP_OUT_TICKS = 6
        /** Beside him on the west side (phase 2) and in the middle (phase 4). */
        val BY_WEST = CoordGrid(1627, 5723, 2)
        val BY_MIDDLE = CoordGrid(1631, 5716, 2)
        /** In front of him at the bow: below the middle of his south row (1628-1634, 5733). */
        val BOW_FRONT = CoordGrid(1631, 5732, 2)
        val DRAINED = listOf(stats.attack, stats.strength, stats.defence, stats.ranged, stats.magic)
        const val FULL_RUN = 10000
        /** A few ticks of run energy coming back while the gust flies. */
        const val RUN_REGEN = 100
        /** Fighting a while before the relog. */
        const val FIGHT_TICKS = 20
        /** specs/galvek.toml [arena] safe_logout. */
        val SAFE_LOGOUT = CoordGrid(2465, 2846, 0)
        const val OTHER_UUID = 777L
        /** A deck tile by the landing; Dragon Slayer II's grand ship stage (185, its battle on this deck). */
        val QUESTER_AT = CoordGrid(1631, 5713, 2)
        const val QUESTER_STAGE = 185
        const val QUESTER_BASE_HP = 99
        const val WIND_STRIKE = "magic_spellbook:wind_strike"
        /** The game's single-combat refusal (PvNCombatScript), for a hit on him it no longer counts. */
        const val SOMEONE_ELSE = "Someone else is fighting that."
        /** How long an npc's last hit keeps others off it in single combat (the engine's active-combat delay). */
        const val CLAIM_LOCK_TICKS = 8
        /** Every roll of the quester's cast pinned to this: the accuracy roll under any chance, 1 damage. */
        const val HIT_ROLL = 1
        const val ROLL_PINS = 32
        const val MAX_LEVEL = 99
        /** The dreamer within 7 tiles of him in phase 1, on the line between his traps: an Attack is at once. */
        val DREAMER_NEAR = CoordGrid(1631, 5727, 2)
        const val RUNES = 100
        /** A hit on the player this big goes into the fight's story, the last few of them. */
        const val BIG_HIT = 20
        const val BIG_HITS_SHOWN = 8
        const val FULL_PERCENT = 100
        /** Tiles on the deck's west and east edges (GalvekArenaTest), and the tiles off them a player is sent at, a few ticks each. */
        val BY_WEST_EDGE = CoordGrid(1626, 5727, 2)
        val BY_EAST_EDGE = CoordGrid(1636, 5727, 2)
        const val PROBED = 6
        /** A zone's side, in tiles. */
        const val ZONE = 8
        const val DECK_LEVEL = 2
        const val PHASES = 4
        /** Our estimate: the rune crossbow's reach, Rapid (Wiki: attack range 7). */
        const val CROSSBOW_REACH = 7
        /** The landing's rows, the deck's south end (z 5711-5712: 22 and 21 from his edge at the bow). */
        val LANDING_Z = 5711..5712
        /** A landing tile's column: 1635,5711 is 22 from his south edge at the bow. */
        const val LANDING_X = 1635
        /** Phase 4 (index 3): he stands in the middle, the landing in the crossbow's reach. */
        const val MIDDLE_PHASE = 3
        /** Tiles the crossbow hits him from, at least, in each phase (our floor, under the 75 to 173 a run counted). */
        const val MIN_TILES = 60
        /** Bolts in the quiver for each phase of the every-tile test. */
        const val TILE_BOLTS = 1000
        /** Blood Sacrifice: tries until one lands (it can miss), full energy each, and the ticks to its 25 (nine). */
        const val SACRIFICE_TRIES = 6
        const val FULL_SPECIAL = 1000
        const val SACRIFICE_TICKS = 12
        const val PROBE_TICKS = 4
        /** Twice his speed without an attack of his: a silence worth logging. */
        const val SILENCE_TICKS = 12
        const val SILENT_SHOWN = 12
        /** The deck's inner tiles (a tile in from each edge of GalvekArenaTest's box). */
        val DECK_X_IN = 1627..1635
        val DECK_Z_IN = 5712..5731
        /** His phase thresholds (the spec's below_hp_percent). */
        val THRESHOLDS = listOf(75, 50, 25)
        /** The Lunar spell's flag (LunarExtraSpellsScript). */
        const val VENGEANCE = "vengeance_rebound"
        /** Blood Sacrifice: the Ancient godsword, 75 Attack to wield. */
        const val AGS = "ancient_godsword"
        const val AGS_ATTACK = 75
        const val TABLET = "poh_tablet_varrockteleport"
        /** A tablet's delay and more. */
        const val TABLET_TICKS = 10
        val DREAM_NPCS = setOf("galvek_fire", "galvek_wind", "galvek_water", "galvek_earth", TSUNAMI)
        /** His attack speed (infobox: 6), and a tick for the move: his first attack after a phase change by then. */
        const val SPEED = 6
        /** His middle place (phase 4, specs/galvek.toml), 7x7. */
        val MIDDLE = CoordGrid(1628, 5718, 2)
        const val SIZE = 7
        const val ANTIFIRE_AGAIN = 500
        const val STEP_TICKS = 10
        const val WAIT_TICKS = 40
        const val DEATH_TICKS = 30
        const val POOL_RADIUS = 3
        const val SPAWN_TICKS = 10
        /** 1200 health at a crossbow's pace through his specials, with room. */
        const val MAX_TICKS = 3000
        val CARDINALS = listOf(0 to 1, 0 to -1, 1 to 0, -1 to 0)
        const val MAX_FILL = 2000
        const val FILL_RADIUS = 40

        fun underMiddle(t: CoordGrid): Boolean = t.x in MIDDLE.x until MIDDLE.x + SIZE && t.z in MIDDLE.z until MIDDLE.z + SIZE

        fun waves(scope: GameTestScope): List<Npc> =
            scope.npcRepo.findAll(ZoneKey.from(DECK_MIDDLE), 3).filter { it.type.internalName == TSUNAMI && it.isSlotAssigned }.toList()

        /** Galvek at the bow once the dream has spawned him, shown. */
        fun galvek(scope: GameTestScope): Npc {
            var found: Npc? = null
            for (t in 1..SPAWN_TICKS) {
                found = scope.npcRepo.findAll(ZoneKey.from(DECK_MIDDLE), 3).firstOrNull { it.type.internalName == GALVEK && it.isSlotAssigned }
                if (found != null) break
                scope.advance()
            }
            val npc = checkNotNull(found) { "he never came on the deck" }
            npc.infoProtocol = ShownNpcInfo
            return npc
        }

        /** The tiles walkable from [from] (cardinal steps, the engine's step rules). */
        fun fill(flags: CollisionFlagMap, from: CoordGrid): Set<CoordGrid> = distances(flags, from).keys

        /** Steps from [from] to each tile walkable from it. */
        fun distances(flags: CollisionFlagMap, from: CoordGrid): Map<CoordGrid, Int> {
            val steps = StepValidator(flags)
            val seen = hashMapOf(from to 0)
            val queue = ArrayDeque(listOf(from))
            while (queue.isNotEmpty() && seen.size < MAX_FILL) {
                val at = queue.removeFirst()
                for ((dx, dz) in CARDINALS) {
                    val next = at.translate(dx, dz)
                    if (next in seen || next.chebyshevDistance(from) > FILL_RADIUS) continue
                    if (!flags.isZoneAllocated(next.x, next.z, next.level) || !steps.canTravel(at.level, at.x, at.z, dx, dz)) continue
                    seen[next] = seen.getValue(at) + 1
                    queue += next
                }
            }
            return seen
        }
    }
}

/**
 * SCRIPT_ERROR lines (NpcScriptErrors, PlayerScriptErrors) logged while installed: a logback appender on ROOT. The
 * playthrough runner's own list is cleared each step; this one is kept for the whole test.
 */
internal object ScriptErrors {
    private val lines: MutableList<String> = CopyOnWriteArrayList()
    private var appender: AppenderBase<ILoggingEvent>? = null

    fun install(): Boolean {
        lines.clear()
        if (appender != null) return true
        return runCatching {
            val ctx = LoggerFactory.getILoggerFactory() as LoggerContext
            val app =
                object : AppenderBase<ILoggingEvent>() {
                    override fun append(event: ILoggingEvent) {
                        val text = event.formattedMessage ?: return
                        if (text.startsWith("SCRIPT_ERROR")) lines += text.lineSequence().first()
                    }
                }
            app.context = ctx
            app.name = "galvek-script-errors"
            app.start()
            ctx.getLogger(Logger.ROOT_LOGGER_NAME).addAppender(app)
            appender = app
            true
        }.getOrDefault(false)
    }

    fun seen(): List<String> = lines.toList()

    /** The lines so far; the appender comes off. */
    fun take(): List<String> {
        val out = lines.toList()
        lines.clear()
        val app = appender ?: return out
        runCatching { (LoggerFactory.getILoggerFactory() as LoggerContext).getLogger(Logger.ROOT_LOGGER_NAME).detachAppender(app) }
        app.stop()
        appender = null
        return out
    }
}
