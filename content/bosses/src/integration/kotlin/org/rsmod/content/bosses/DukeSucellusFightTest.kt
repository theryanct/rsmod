package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.outgoing.interfaces.IfSetText
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecEffect
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.toolkit.bossHiddenFrom
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.interf.InterfaceTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Duke Sucellus (specs/duke_sucellus.toml) with the real combat scripts, the boss engine and the toolkit's moves, in
 * the asylum's coordinates on an empty test map (the pillar test reads the real map): beside him his icicles, and his
 * slam after them only, never after his magic, never a slam after a slam; the gaze and flare count his icicles and
 * nothing else; below 25% he attacks every 4 ticks, above it every 5, never both; the gaze misses behind a pillar and
 * hits in the open; the gas forms on the vent nearest the player and drains prayer, a second one below 50%. His gates
 * lead in and out.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DukeSucellusFightTest {
    class Deps
    @Inject
    constructor(val ai: AiPlayerInteractions, val moves: BossMovesScript, val interfaces: InterfaceTypeList, collision: CollisionFlagMap) {
        init {
            dukeCollision = collision
        }
    }

    /**
     * Beside him at full hitpoints: the attacks in order, with the slam left out, are five icicles, the gaze, three
     * icicles, the flare (Wiki: the gaze every fifth standard attack, the flare three after the first gaze). Every slam
     * comes straight after icicles (never after a gaze, a flare or a slam): it neither follows nor counts as an attack.
     */
    @Test
    fun GameTestState.`beside him the slam follows each of his icicles, and only they count for the gaze and flare`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(BESIDE)
            BossSpecEngine.fired.clear()
            boss.opPlayer2(player, deps.ai)
            // Held on his beside tile at HELD_HP each tick (his slams would kill an unprayed player before the flare).
            advanceUntil({ holdPlayer(BESIDE); FLARE in BossSpecEngine.fired }, timeoutTicks = FIRST_FLARE_TICKS) {
                "no gas flare; ${state(boss)}"
            }
            val fired = BossSpecEngine.fired.filter { it.startsWith("$KEY:") }
            for ((i, name) in fired.withIndex()) {
                if (name != SLAM) continue
                check(i > 0 && fired[i - 1] == ICICLES) { "a slam not straight after icicles at $i: $fired" }
            }
            check(fired.count { it == SLAM } == fired.count { it == ICICLES }) { "not one slam per icicles beside him: $fired" }
            val attacks = fired.filter { it != SLAM }
            val first = listOf(ICICLES, ICICLES, ICICLES, ICICLES, ICICLES, GAZE, ICICLES, ICICLES, ICICLES, FLARE)
            check(attacks.take(first.size) == first) { "his first attacks (slams left out) $attacks, the Wiki's $first" }
        }

    /** Out of his reach he casts magic: no slam after it. */
    @Test
    fun GameTestState.`out of his reach his magic is never followed by a slam`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(FAR)
            BossSpecEngine.fired.clear()
            boss.opPlayer2(player, deps.ai)
            var hurt = 0
            var most = 0
            repeat(FOUR_ATTACKS) {
                holdPlayer(FAR)
                advance(ticks = 1)
                if (player.hitpoints < HELD_HP) hurt++
                most = maxOf(most, HELD_HP - player.hitpoints)
            }
            check(hurt > 0) { "his magic never hit from $FAR; ${state(boss)}" }
            check(most <= MAGIC_MAX) { "his magic took $most in a tick from $FAR, over its $MAGIC_MAX; ${state(boss)}" }
            check(SLAM !in BossSpecEngine.fired && ICICLES !in BossSpecEngine.fired) { "icicles or a slam out of his reach: ${BossSpecEngine.fired}" }
        }

    /**
     * Above 25% his icicles come every 5 ticks, below it every 4 (Wiki: "one tick faster ... 4 tick cycle"), never the
     * other's: the two icicle rows never both apply. Healed back above 25% he is on 5 again.
     */
    @Test
    fun GameTestState.`his icicles come every 5 ticks above 25 percent and every 4 below, never both`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(BESIDE)
            boss.opPlayer2(player, deps.ai)
            val above = icicleGaps(boss, hp = boss.baseHitpointsLvl * 9 / 10)
            check(above.isNotEmpty() && above.all { it == 5 }) { "above 25%: gaps between icicles $above, not all 5; ${state(boss)}" }
            val below = icicleGaps(boss, hp = boss.baseHitpointsLvl / 5)
            check(below.isNotEmpty() && below.all { it == 4 }) { "below 25%: gaps between icicles $below, not all 4; ${state(boss)}" }
            val healed = icicleGaps(boss, hp = boss.baseHitpointsLvl * 9 / 10)
            check(healed.isNotEmpty() && healed.all { it == 5 }) { "healed above 25%: gaps $healed, not all 5; ${state(boss)}" }
        }

    /**
     * Protect from Melee: the icicles leave 5 at most (Wiki: 11, or 5 with it), the slam 42 (56, or 42), each told
     * apart by its own tick after the icicles' attack (the icicles land first, the slam 2 later). The ticks a gaze
     * lands (typeless 101) and the gas's ticks (his flare's gas forms on the vent under this tile) are left out.
     */
    @Test
    fun GameTestState.`protect from melee leaves at most 5 of his icicles and 42 of his slam`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(BESIDE)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 1)
            val (icicles, slam) = meleeMaxima(deps, boss)
            check(icicles in 1..ICICLES_PRAYED) { "most his icicles took through Protect from Melee: $icicles; ${state(boss)}" }
            check(slam in 1..SLAM_PRAYED) { "most his slam took through Protect from Melee: $slam; ${state(boss)}" }
        }

    /** Without the prayer the same count sees icicles above 5 (up to 11): the check above can fail. */
    @Test
    fun GameTestState.`without protect from melee his icicles go above 5`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(BESIDE)
            val (icicles, slam) = meleeMaxima(deps, boss)
            check(icicles in ICICLES_PRAYED + 1..ICICLES_MAX) { "most his icicles took without the prayer: $icicles; ${state(boss)}" }
            check(slam in 1..SLAM_MAX) { "most his slam took without the prayer: $slam; ${state(boss)}" }
        }

    /** The gas on the vent nearest the player, draining prayer each tick on it (the vents' middles, spec). */
    @Test
    fun GameTestState.`his gas forms on the vent nearest the player and drains prayer`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(VENT)
            check(gasDrains(deps, boss, VENT)) { "no prayer drained on the nearest vent $VENT; ${state(boss)}" }
        }

    /** Above 50% one flare: no gas on the next nearest vent. */
    @Test
    fun GameTestState.`above half his flare leaves no gas on the next nearest vent`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(VENT)
            check(!gasDrains(deps, boss, NEXT_VENT)) { "gas on the next nearest vent $NEXT_VENT above half; ${state(boss)}" }
        }

    /** Below 50% (Wiki: 242) two flares: gas on the next nearest vent too. */
    @Test
    fun GameTestState.`below half a second gas forms on the next nearest vent`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(VENT)
            boss.hitpoints = boss.baseHitpointsLvl * 2 / 5
            check(gasDrains(deps, boss, NEXT_VENT)) { "no second gas on $NEXT_VENT below half; ${state(boss)}" }
        }

    /**
     * The gaze behind a pillar (a 3x1 pillar loc between him and the player on the test map, as the asylum's): the
     * Wiki's message and no hit above his magic's 48; in the open no such message.
     */
    @Test
    fun GameTestState.`his gaze misses behind a pillar and not in the open`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(HIDDEN)
            val pillar = findLocTypes { it.internalName == "ghorrock_stone01_pillar06" }.first()
            placeMapLoc(PILLAR, pillar, LocShape.CentrepieceStraight, LocAngle.West)
            val hidden = gaze(deps, boss, start = VISIBLE, at = HIDDEN)
            check(hidden.first && hidden.second <= MAGIC_MAX) { "behind the pillar at $HIDDEN: avoided=${hidden.first}, most lost ${hidden.second}; ${state(boss)}" }
        }

    /** In the open (the same pillar placed) the gaze is not avoided: no such message. */
    @Test
    fun GameTestState.`in the open his gaze is not avoided`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(VISIBLE)
            val pillar = findLocTypes { it.internalName == "ghorrock_stone01_pillar06" }.first()
            placeMapLoc(PILLAR, pillar, LocShape.CentrepieceStraight, LocAngle.West)
            val open = gaze(deps, boss, start = VISIBLE, at = VISIBLE)
            check(!open.first) { "'$AVOIDED' in the open at $VISIBLE; ${state(boss)}" }
        }

    /**
     * The gaze's timing (Wiki: "not standing directly behind a pillar 5 ticks (3 seconds) after the attack is
     * initiated"): his attack's tick is 0; behind the pillar as tick 5 begins, it misses; there only from tick 6, it
     * lands, on tick 5.
     */
    @Test
    fun GameTestState.`behind the pillar by his gaze's fifth tick it misses, a tick later it lands on the fifth`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(VISIBLE)
            val pillar = findLocTypes { it.internalName == "ghorrock_stone01_pillar06" }.first()
            placeMapLoc(PILLAR, pillar, LocShape.CentrepieceStraight, LocAngle.West)
            val (avoided, gazeAt) = timedGaze(deps, boss, hideFrom = 5)
            check(avoided && gazeAt == null) { "hidden from tick 5: avoided=$avoided, gaze hit on tick $gazeAt; ${state(boss)}" }
        }

    /** One tick too late (behind the pillar only from tick 6): the gaze lands, on tick 5. */
    @Test
    fun GameTestState.`behind the pillar a tick after his gaze's fifth tick it lands`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(VISIBLE)
            val pillar = findLocTypes { it.internalName == "ghorrock_stone01_pillar06" }.first()
            placeMapLoc(PILLAR, pillar, LocShape.CentrepieceStraight, LocAngle.West)
            val (avoided, gazeAt) = timedGaze(deps, boss, hideFrom = 6)
            check(!avoided && gazeAt == GAZE_TICK) { "hidden from tick 6: avoided=$avoided, gaze hit on tick $gazeAt (not $GAZE_TICK); ${state(boss)}" }
        }

    /**
     * The real asylum: from his spawn he can't see the tiles south of the 6444 pillars, nor those directly behind the
     * pillars on either side of him (diagonal to his corners), and sees the middle.
     */
    @Test
    fun GameTestState.`on the real map the asylum's pillars hide the player from his gaze`() =
        runAdvancedGameTest { advanced ->
            val lines = RayCastValidator(advanced.readOnly.collision)
            for (tile in listOf(HIDDEN, HIDDEN_EAST, BEHIND_WEST, BEHIND_EAST)) check(bossHiddenFrom(lines, SPAWN, SIZE, tile)) { "he sees $tile behind a pillar" }
            check(!bossHiddenFrom(lines, SPAWN, SIZE, VISIBLE)) { "he can't see $VISIBLE in the open" }
        }

    /**
     * after_style that could never work is refused: without on_attack_percent, a style that isn't one, a style he has
     * no attack of. A special's as_attack hits count as his attack of their style (his icicles).
     */
    @Test
    fun `after_style that could never work is refused`() {
        fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("after_style", text)).joinToString("; ")
        check(problems(AFTER_STYLE).isEmpty()) { "the good spec: ${problems(AFTER_STYLE)}" }
        val bad =
            listOf(
                "trigger after_style needs on_attack_percent" to AFTER_STYLE.replace("on_attack_percent = 100, ", ""),
                "after_style is melee, ranged or magic" to AFTER_STYLE.replace("after_style = \"melee\"", "after_style = \"crush\""),
                "after_style ranged, but he has no ranged attack" to AFTER_STYLE.replace("after_style = \"melee\"", "after_style = \"ranged\""),
                "after_style melee, but he has no melee attack" to AFTER_STYLE.replace("as_attack = true", "as_attack = false"),
            )
        for ((expected, text) in bad) check(expected in problems(text)) { "$expected: ${problems(text)}" }
    }

    /** lasting_pool's keys that could never work are refused (the spec's gas is the good one). */
    @Test
    fun GameTestState.`lasting_pool keys that could never work are refused`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val good = mapOf<String, Any?>(
                "at_nearest" to listOf(listOf(3036, 6442), listOf(3039, 6442)), "nearest" to 2, "spread" to 1, "delay_ticks" to 2,
                "ticks" to 10, "damage" to listOf(0, 12), "prayer_drain" to 4, "spotanim" to "spotanim_duke_vent_01_spawn_01",
                "end_spotanim" to "spotanim_duke_vent_01_despawn_01", "below_hp_percent" to 50,
            )
            fun problems(params: Map<String, Any?>): String = deps.moves.moveProblems(SpecEffect("lasting_pool", params)).joinToString("; ")
            check(problems(good).isEmpty()) { "the good gas: ${problems(good)}" }
            val bad =
                listOf(
                    "loc" to good + ("loc" to "ghorrock_stone01_pillar06"),
                    "end_spotanim" to good - "spotanim",
                    "nearest" to good + ("nearest" to 3),
                    "nearest" to good - "at_nearest" - "spread",
                    "spread" to good - "at_nearest" - "nearest",
                    "prayer_drain" to good + ("prayer_drain" to 0),
                    "below_hp_percent" to good + ("below_hp_percent" to 100),
                    "at_nearest" to good + ("at_nearest" to listOf(3036, 6442)),
                )
            for ((key, params) in bad) check(key in problems(params)) { "$key not refused: ${problems(params)}" }
        }

    /** His gates (dt2_ghorrock_gate_boss) lead in, and from inside out (via_entry). */
    @Test
    fun GameTestState.`his gates lead in and out`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            allocArena()
            val type = findLocTypes { it.internalName == "dt2_ghorrock_gate_boss" }.first()
            // The cache's: a straight wall on the south edge of its tile (dt2_ghorrock_gate_boss 49138, shape 0 rot 3).
            val gates = placeMapLoc(GATES, type, LocShape.WallStraight, LocAngle.South)
            player.placeAt(GATES.translate(0, -1))
            advance(ticks = 10)
            opLabel(gates, type.op.toList(), "Open")
            advanceUntil({ player.coords == ENTRY_LAND }, timeoutTicks = OP_TICKS) { "Open didn't lead in: at ${player.coords}" }
            player.placeAt(GATES.translate(0, 1))
            advance(ticks = 2)
            opLabel(gates, type.op.toList(), "Open")
            advanceUntil({ player.coords == EXIT_LAND }, timeoutTicks = OP_TICKS) { "Open from inside didn't lead out: at ${player.coords}" }
        }

    /**
     * His tablet's children, each clicked as a player clicks it (an op on the placed loc, through its option's label):
     * the Read form (47563, his stand-in's) shows his kill count; the Awakened form (47564) shows it on Read and 0 on
     * Read (Awakened) (Awakened is not built). His spec's notices bind them, through the template's BossArenaScript (no
     * boss script of his own): without his notice on that child the click opens nothing and the test fails.
     */
    @Test
    fun GameTestState.`his tablet's read shows his kill count`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            val texts = readTablet(deps, "duke_sucellus_scoreboard_op", "Read")
            check("3" in texts) { "Read didn't show his kill count 3: $texts" }
        }

    @Test
    fun GameTestState.`his awakened tablet's read awakened shows 0`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            val texts = readTablet(deps, "duke_sucellus_scoreboard_op_awakened", "Read (Awakened)")
            check("0" in texts && "3" !in texts) { "Read (Awakened) didn't show 0: $texts" }
        }

    @Test
    fun GameTestState.`his awakened tablet's read shows his kill count`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            val texts = readTablet(deps, "duke_sucellus_scoreboard_op_awakened", "Read")
            check("3" in texts) { "Read didn't show his kill count 3: $texts" }
        }

    /**
     * His tablet's child [name] placed at his tablet's tile, 3 kills kept: ops [label] on it; his scoreboard opens
     * within [OP_TICKS]; the texts sent meanwhile.
     */
    private fun GameTestScope.readTablet(deps: Deps, name: String, label: String): List<String> {
        allocArena()
        allocZoneCollision(TABLET)
        val board = deps.interfaces.values.first { it.internalName == "duke_sucellus_scoreboard" }
        val type = findLocTypes { it.internalName == name }.first()
        player.collectionLog.kills[KC_KEY] = 3
        player.placeAt(TABLET.translate(0, -1))
        advance(ticks = 10)
        val tablet = placeMapLoc(TABLET, type, LocShape.CentrepieceStraight, LocAngle.West)
        advance(ticks = 1)
        val ops = type.op.toList()
        client.clearOutgoing()
        opLabel(tablet, ops, label)
        val texts = ArrayList<String>()
        for (t in 0 until OP_TICKS) {
            advance(ticks = 1)
            texts += client.mapOf<IfSetText, String> { it.text }
            if (player.ui.containsModal(board)) break
        }
        check(player.ui.containsModal(board)) { "$label opened no scoreboard: modals=${player.ui.modals.values.toList()} at ${player.coords}" }
        return texts
    }

    /** The ticks between his icicles over [ICICLE_WATCH] ticks at [hp] (held there), only between icicles in a row. */
    private fun GameTestScope.icicleGaps(boss: Npc, hp: Int): List<Int> {
        val ticks = ArrayList<Pair<Int, String>>()
        BossSpecEngine.fired.clear()
        for (t in 0 until ICICLE_WATCH) {
            boss.hitpoints = hp
            holdPlayer(BESIDE)
            val before = BossSpecEngine.fired.size
            advance(ticks = 1)
            for (name in BossSpecEngine.fired.drop(before)) if (name != SLAM) ticks += t to name
        }
        return ticks.zipWithNext().filter { (a, b) -> a.second == ICICLES && b.second == ICICLES }.map { (a, b) -> b.first - a.first }
    }

    /**
     * Forces a gas flare as his first attack with the player on [VENT] (so the vents' order from there is the test's),
     * then holds the player on [at]: whether their prayer drains within [GAS_TICKS]. A fresh boss each time: no flare
     * of his own comes in those ticks (his first is after 8 attacks).
     */
    private fun GameTestScope.gasDrains(deps: Deps, boss: Npc, at: CoordGrid): Boolean {
        BossSpecEngine.alwaysTrigger = true
        BossSpecEngine.forceSpecial = "gas_flare"
        BossSpecEngine.fired.clear()
        try {
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ FLARE in BossSpecEngine.fired }, timeoutTicks = 20) {
                holdPlayer(VENT)
                "no gas flare; ${state(boss)}"
            }
        } finally {
            BossSpecEngine.alwaysTrigger = false
            BossSpecEngine.forceSpecial = null
        }
        var drained = false
        repeat(GAS_TICKS) {
            holdPlayer(at)
            player.setCurrentLevel(stats.prayer, 99)
            advance(ticks = 1)
            if (player.prayerLvl < 99) drained = true
        }
        return drained
    }

    /**
     * Forces a gaze with the player held on [start] (in his sight, out of his reach: no icicles), then on [at] until
     * it lands, as a player who runs behind a pillar when he turns it (he never moves: StationaryNpcs): whether the
     * Wiki's "avoid" message came, and the most lost in a tick (his magic is 48 at most, the gaze 101).
     */
    private fun GameTestScope.gaze(deps: Deps, boss: Npc, start: CoordGrid, at: CoordGrid): Pair<Boolean, Int> {
        BossSpecEngine.alwaysTrigger = true
        BossSpecEngine.forceSpecial = "freezing_gaze"
        BossSpecEngine.fired.clear()
        try {
            holdPlayer(start)
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ GAZE in BossSpecEngine.fired }, timeoutTicks = 20) {
                holdPlayer(start)
                "no gaze; ${state(boss)}"
            }
        } finally {
            BossSpecEngine.alwaysTrigger = false
            BossSpecEngine.forceSpecial = null
        }
        var avoided = false
        var most = 0
        repeat(GAZE_TICKS) {
            holdPlayer(at)
            advance(ticks = 1)
            if (runCatching { assertMessageSent(AVOIDED) }.isSuccess) avoided = true
            most = maxOf(most, HELD_HP - player.hitpoints)
        }
        return avoided to most
    }
    /**
     * Forces a gaze with the player in the open at [VISIBLE] (out of his reach), then behind the pillar at [HIDDEN] as
     * tick [hideFrom] begins (his attack's tick is 0): whether the Wiki's "avoid" message came, and the tick his gaze
     * (his only typeless hit here: no flare is forced) landed on, or null.
     */
    private fun GameTestScope.timedGaze(deps: Deps, boss: Npc, hideFrom: Int): Pair<Boolean, Int?> {
        BossSpecEngine.alwaysTrigger = true
        BossSpecEngine.forceSpecial = "freezing_gaze"
        BossSpecEngine.fired.clear()
        try {
            holdPlayer(VISIBLE)
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ holdPlayer(VISIBLE); GAZE in BossSpecEngine.fired }, timeoutTicks = 20) { "no gaze; ${state(boss)}" }
        } finally {
            BossSpecEngine.alwaysTrigger = false
            BossSpecEngine.forceSpecial = null
        }
        // Ticks counted as they are advanced (his attack's is 0), not read off a clock: the map clock moves on only after
        // a tick's world, npc and player phases (GameCycle), so inside a tick it still reads the tick before.
        var now = 0
        var landed: Int? = null
        val me = player
        PlayerHitModifiers.register { target ->
            if (target === me && isFromNpc && type == HitType.Typeless && landed == null) landed = now
        }
        var avoided = false
        for (tick in 1..GAZE_TICKS) {
            holdPlayer(if (tick >= hideFrom) HIDDEN else VISIBLE)
            now = tick
            advance(ticks = 1)
            if (runCatching { assertMessageSent(AVOIDED) }.isSuccess) avoided = true
        }
        return avoided to landed
    }

    /**
     * Beside him for [MELEE_TICKS]: the most lost on each tick after an icicles attack (0 = its own tick), with the gaze's
     * and gas's ticks left out. The first tick that ever loses is the icicles', the next the slam's -> (icicles, slam).
     */
    private fun GameTestScope.meleeMaxima(deps: Deps, boss: Npc): Pair<Int, Int> {
        BossSpecEngine.fired.clear()
        boss.opPlayer2(player, deps.ai)
        val lost = IntArray(MELEE_TICKS)
        val icicleTicks = ArrayList<Int>()
        var gazeAt = -GAZE_TICKS
        var flareAt = -GAS_LASTS
        for (t in 0 until MELEE_TICKS) {
            holdPlayer(BESIDE)
            player.setCurrentLevel(stats.prayer, 99)
            val before = BossSpecEngine.fired.size
            advance(ticks = 1)
            val now = BossSpecEngine.fired.drop(before)
            if (GAZE in now) gazeAt = t
            if (FLARE in now) flareAt = t
            if (ICICLES in now) icicleTicks += t
            lost[t] = if (t - gazeAt > GAZE_TICKS && t - flareAt > GAS_LASTS) HELD_HP - player.hitpoints else -1
        }
        val byOffset = IntArray(ICICLE_GAP_MIN)
        for (at in icicleTicks) {
            for (d in byOffset.indices) {
                val l = lost.getOrNull(at + d) ?: continue
                if (l > byOffset[d]) byOffset[d] = l
            }
        }
        val hit = byOffset.indices.filter { byOffset[it] > 0 }
        check(hit.size == 2) { "ticks after his icicles that lost hitpoints: ${byOffset.toList()} (want the icicles' and the slam's); ${state(boss)}" }
        return byOffset[hit[0]] to byOffset[hit[1]]
    }

    /** On [at] with [HELD_HP] (above any one tick of his: 101 + 12 + 56). */
    private fun GameTestScope.holdPlayer(at: CoordGrid) {
        if (player.coords != at) player.placeAt(at)
        player.setCurrentLevel(stats.hitpoints, HELD_HP)
    }

    private fun GameTestScope.allocArena() {
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
    }

    private fun GameTestScope.setUp(at: CoordGrid): Npc {
        allocArena()
        player.placeAt(at)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.hitpoints, HELD_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        advance(ticks = 10)
        val boss = spawnNpc(SPAWN, npcTypes.values.first { it.internalName == MAIN })
        boss.infoProtocol = ObservedNpcInfo
        // As if his gates spawned him (spawn_mode on_entry).
        BossArenas.adopt(boss)
        return boss
    }

    private fun GameTestScope.opLabel(loc: BoundLocInfo, ops: List<String?>, label: String) {
        when (ops.indexOfFirst { it.equals(label, ignoreCase = true) } + 1) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            5 -> player.opLoc5(loc)
            else -> error("no '$label' in $ops")
        }
    }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} prayer=${player.prayerLvl} at ${player.coords}; duke hp=${boss.hitpoints} at ${boss.coords} fired=${BossSpecEngine.fired.takeLast(30)}" +
            " mode=${boss.mode} interaction=${boss.interaction} actionDelay=${boss.actionDelay} clock=${boss.currentMapClock}" +
            " reach=${NpcAttackChoosers.meleeReach(boss, player)} move=${boss.moveRestrict}" +
            " flags(player)=${dukeCollision?.let { Integer.toHexString(it[player.coords.x, player.coords.z, player.coords.level]) }}"

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }

    private companion object {
        const val MAIN = "duke_sucellus_awake"
        const val KEY = "duke_sucellus"
        const val ICICLES = "$KEY:icicles"
        const val SLAM = "$KEY:slam"
        const val GAZE = "$KEY:freezing_gaze"
        const val FLARE = "$KEY:gas_flare"
        const val AVOIDED = "<col=229628>You manage to avoid Duke Sucellus' gaze.</col>"
        /** His spawn (spec arena.spawn; 7x7, 3036-3042 x 6452-6458) and his size. */
        val SPAWN = CoordGrid(3036, 6452)
        const val SIZE = 7
        /**
         * Beside him: south of his middle, the only open side (east and west of his alcove the cache has ice walls and
         * blockrange walls: CI 51268238830, 3043,6455 read WALL_WEST|LOC and his fight ended on the first tick). It is
         * on the 3039,6450 vent's gas. Out of his reach: the asylum's middle.
         */
        val BESIDE = CoordGrid(3039, 6451)
        val FAR = CoordGrid(3039, 6444)
        /** The gaze: south of the west 6444 pillar (3033-3035), its east twin's, and the open middle. */
        val PILLAR = CoordGrid(3033, 6444)
        val HIDDEN = CoordGrid(3034, 6443)
        val HIDDEN_EAST = CoordGrid(3044, 6443)
        /** Directly behind the pillars on either side of him (3033-3035 and 3043-3045, z 6452), in his south row. */
        val BEHIND_WEST = CoordGrid(3035, 6451)
        val BEHIND_EAST = CoordGrid(3043, 6451)
        val VISIBLE = CoordGrid(3039, 6443)
        /** The south-west vent's middle (spec at_nearest), and the next nearest to it (3 east). */
        val VENT = CoordGrid(3036, 6442)
        val NEXT_VENT = CoordGrid(3039, 6442)
        /** His gates (real map), their entry and exit lands (spec). */
        val GATES = CoordGrid(3039, 6433)
        val ENTRY_LAND = CoordGrid(3039, 6435)
        val EXIT_LAND = CoordGrid(3039, 6431)
        const val HELD_HP = 250
        const val MAGIC_MAX = 48
        const val SLAM_PRAYED = 42
        const val SLAM_MAX = 56
        const val ICICLES_PRAYED = 5
        const val ICICLES_MAX = 11
        /** His icicles come every 5 ticks above 25% (the ticks after one counted up to the next). */
        const val ICICLE_GAP_MIN = 5
        /** Beside him long enough for over a dozen icicles outside the gaze's and gas's ticks. */
        const val MELEE_TICKS = 120
        /** Five icicles, the gaze (6), three icicles and the flare at 5 ticks each, with room. */
        const val FIRST_FLARE_TICKS = 70
        const val FOUR_ATTACKS = 22
        const val ICICLE_WATCH = 40
        /** The gas forms 2 ticks after the flare (spec), with room; it lasts 10. */
        const val GAS_TICKS = 6
        /** The gaze lands 5 ticks after (spec), with room. */
        const val GAZE_TICKS = 7
        /** The tick his gaze is judged and lands on, his attack's tick being 0 (Wiki: 5 ticks after it is initiated). */
        const val GAZE_TICK = 5
        /** A flare's gas: it forms 2 ticks after and lasts 10 (spec), with room. */
        const val GAS_LASTS = 13
        const val OP_TICKS = 10
        /** His tablet (spec stand_ins: duke_sucellus_scoreboard at 3041,6430) and his kill count's key (spec kc_key). */
        val TABLET = CoordGrid(3041, 6430)
        const val KC_KEY = "duke sucellus"
        /** A boss with only an icicles-like as_attack melee special and magic, and a slam after melee. */
        val AFTER_STYLE: String =
            listOf(
                "key = \"after\"\nindex = 98\ndisplay = \"After\"\nkc_key = \"after\"\nwiki_page = \"After\"\nhooks = [\"spec_attacks\"]\n",
                "[npc]\nmain = \"duke_sucellus_awake\"\n[stats.normal]\nhitpoints = 485\n",
                "[[attacks]]\nname = \"magic\"\nstyle = \"magic\"\nmax_hit = 48\nrange = 10\nspeed = 5\n",
                "[[attacks]]\nname = \"icicles\"\nstyle = \"magic\"\nmax_hit = 0\nrange = 1\nspeed = 5\nspecial = \"icicles\"\n",
                "[[specials]]\nname = \"icicles\"\ntrigger = { passive = true }\nimmediate = true\n",
                "[[specials.effects]]\neffect = \"hits\"\n",
                "params = { as_attack = true, hits = [{ style = \"melee_crush\", max_hit = 11, delay = 1 }] }\n",
                "[[specials]]\nname = \"slam\"\ntrigger = { on_attack_percent = 100, after_style = \"melee\" }\n",
                "[[specials.effects]]\neffect = \"scatter_strikes\"\n",
                "params = { count = [1, 1], radius = 0, land_ticks = 2, damage = [0, 56], style = \"melee\" }\n",
            ).joinToString("")

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.$name").kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("PvNCombatScript"),
                script("NvPCombatScript"),
                script("NpcRetaliateScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                PrayerTabScript::class,
                BossToolkitScript::class,
                BossSpecEngineScript::class,
                BossMovesScript::class,
            )
    }
}

/** The test world's collision (set by [DukeSucellusFightTest.Deps]). */
private var dukeCollision: CollisionFlagMap? = null
