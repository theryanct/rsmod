@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.annotations.InternalApi
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.galvek.GalvekScript
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossSpecEngine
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
 * Galvek in the Pool of Dreams' dream on the real map, every live script (bosses specs/galvek.toml, galvek/Galvek.kt).
 * Wiki "Pool of Dreams": "Clicking the Reminisce option on the pool allows the player to challenge Galvek again after
 * completion of the Dragon Slayer II quest, where dying is considered a safe death. Dying here will restore the player's
 * stats"; Wiki "Galvek": "the player will be returned outside the pool regardless of victory or death".
 * - The pool: closed, with its line, before the quest is complete (ds2 below 215); open after it.
 * - The tsunami's gap, the worst case: from every deck tile, for every gap the wave may leave, the gap's column is
 *   reached at a run before the wave rises (its windup), and in it a tile two off along the column is free for a bomb.
 * - The bomb: stood on, it kills (a direct hit "will instantly kill the player"): a safe death, back by the pool with
 *   what they carried and their stats restored.
 * - The fight: a real kill through his four phases by a player who acts (Wiki "Galvek"): in phase 1 they keep to the
 *   line in front of him between the traps, and every bomb is left two tiles behind along it or across; the wave's gap
 *   is run into as it rises; the earth rock's tile is stepped off. Normal gear for the quest (VorkathStrictRouteTest's
 *   kit, the same quest's dragon, with its dragonfire ward and super antifire), food counted; prints WON-FIGHT per phase.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class GalvekFightTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
        BossSpecEngine.forceSpecial = null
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
                with(VorkathStrictRouteTest.KIT) { pack() }
                give(VorkathStrictRouteTest.ANTIFIRE, ANTIFIRES)
                setVarp("com_mode", VorkathStrictRouteTest.RAPID)
                server("the boss as the Wiki has him, no prayer flicked for the player") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                standAt(BY_POOL, teleport = true)
                heldOp(VorkathStrictRouteTest.ANTIFIRE, "Drink")
                locOp(POOL_LOC, "Reminisce", near = POOL_AT, radius = 1)
                expectNear(LANDING, radius = 1, walkable = true)
                server("Galvek fought through his four phases as a player fights him") { player ->
                    val scope = checkNotNull(world)
                    val npc = galvek(scope)
                    val script = checkNotNull(GalvekScript.live) { "his script isn't running" }
                    val act = Act(scope, npc, script, deck)
                    val fight =
                        RealFight(
                            scope,
                            food = VorkathStrictRouteTest.KIT.gear.food,
                            react = act::react,
                            eatBelow = EAT_BELOW,
                            prayFor = { act.prayer() },
                        ) { "GALVEK ${act.story()}" }
                    act.antifire = {
                        val dose = (1..4).map { "${it}dose4antidragon" }.firstOrNull(fight::holds)
                        if (dose != null) fight.held(dose, "Drink")
                        dose != null
                    }
                    act.onPhase = { from, ticks ->
                        won += "phase ${from + 1} in $ticks ticks; ${fight.result}"
                        println("WON-FIGHT galvek phase ${from + 1}: $ticks ticks; ${fight.result}; ${act.story()}")
                    }
                    BossSpecEngine.fired.clear()
                    val kills = player.collectionLog.kills[GalvekScript.KEY] ?: 0
                    try {
                        fight.fight(npc, "protect_from_magic", maxTicks = MAX_TICKS)
                    } finally {
                        println("GALVEK-FIGHT ${fight.result}; ${act.story()}")
                    }
                    println("WON-FIGHT galvek phase 4: ${fight.result}; ${act.story()}")
                    val seen = BossSpecEngine.fired.filter { it.startsWith("${GalvekScript.KEY}:") }.map { it.substringAfter(':') }.toSet()
                    println("GALVEK-SPECIALS seen $seen")
                    var waited = 0
                    while (player.collectionLog.kills[GalvekScript.KEY] != kills + 1 && waited++ < DEATH_TICKS) scope.advance()
                    check(player.collectionLog.kills[GalvekScript.KEY] == kills + 1) { "his kill didn't count" }
                    check(act.phasesSeen == listOf(0, 1, 2, 3)) { "phases seen ${act.phasesSeen}; ${act.story()}" }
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
    private class Act(private val scope: GameTestScope, private val boss: Npc, private val script: GalvekScript, private val deck: Set<CoordGrid>) {
        var antifire: () -> Boolean = { false }
        var onPhase: (Int, Int) -> Unit = { _, _ -> }
        val phasesSeen = ArrayList<Int>()
        private var ticks = 0
        private var phaseSince = 0
        private var bombsSeen = 0
        private var bombSteps = 0
        private var waveRuns = 0
        private var rockSteps = 0
        private var lineSteps = 0
        private var stepTo: CoordGrid? = null
        private var stepTicks = 0
        private var drunk = 0

        private val his: GalvekScript.Fight?
            get() = script.fightOf(boss)

        fun story(): String {
            val f = his
            return "phase ${f?.phase}; bombs ${f?.bombsFired} (steps $bombSteps), traps set ${f?.trapsSet} gone off ${f?.trapsGoneOff}, " +
                "waves run $waveRuns, rocks stepped $rockSteps (binds ${f?.binds}), to the line $lineSteps, antifire again $drunk; " +
                "he at ${boss.coords} with ${boss.hitpoints}; player at ${scope.player.coords} with ${scope.player.hitpoints}"
        }

        /** Wiki: phase 1 "Pray Magic"; then his ranged (more common in phase 3) with his magic: Protect from Missiles. */
        fun prayer(): String = if ((his?.phase ?: 0) == 0) "protect_from_magic" else "protect_from_missiles"

        fun react(npc: Npc): Boolean {
            val f = his ?: return false
            val p = scope.player
            ticks++
            if (phasesSeen.lastOrNull() != f.phase) {
                if (phasesSeen.isNotEmpty()) onPhase(phasesSeen.last(), ticks - phaseSince)
                phasesSeen += f.phase
                phaseSince = ticks
                // Traps go off as he leaves phase 1: none may be left for the waves.
                if (f.phase > 0) check(f.traps.isEmpty()) { "traps left in phase ${f.phase + 1}: ${f.traps.map { it.centre }}" }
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

    private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private companion object {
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
        const val ANTIFIRES = 2
        /** VorkathStrictRouteTest's: an anglerfish heals 20 or more; his plain hits reach 28. */
        const val EAT_BELOW = 65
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
