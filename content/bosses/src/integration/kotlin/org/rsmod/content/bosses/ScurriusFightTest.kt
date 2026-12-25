package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.death.NpcDeathTicks
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.scurrius.ScurriusScript
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.seq.SeqTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Scurrius (specs/scurrius.toml, scurrius/Scurrius.kt) with the real combat scripts and the boss engine, in his lair's
 * coordinates on an empty test map. His hooks reach his script as BossHookEvents: at 80% he goes to a Food Pile and
 * eats (no tail, heals on every second bite); below 30% he goes to the centre; his rats come six a wave, at most twelve
 * waves, die to any hit, and hit through Protect from Melee at a quarter.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ScurriusFightTest {
    class Deps
    @Inject
    constructor(val ai: AiPlayerInteractions, val npcs: NpcList, collision: CollisionFlagMap, val seqs: SeqTypeList) {
        // The failure messages read the test world's collision (GameTestScope keeps its own private).
        init {
            probeCollision = collision
            probeNpcs = npcs
        }
    }

    @Test
    fun GameTestState.`at 80 percent he goes to a food pile, eats without his tail and heals`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            boss.hitpoints = EATING_HP
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ BossAttackLimits.of(boss) == ScurriusScript.EATING }, timeoutTicks = 10) {
                "he never started eating; ${state(boss)}"
            }
            var lowest = boss.hitpoints
            var healedAt: CoordGrid? = null
            repeat(EAT_TICKS) {
                holdPlayer()
                advance(ticks = 1)
                if (boss.hitpoints > lowest && healedAt == null) healedAt = boss.coords
                lowest = minOf(lowest, boss.hitpoints)
                val limit = BossAttackLimits.of(boss)
                check(limit == null || "tail" !in limit) { "his tail while he eats: $limit" }
            }
            val at = checkNotNull(healedAt) { "he never healed at the pile; ${state(boss)}" }
            val pile = ScurriusScript.PILES.minBy { maxOf(kotlin.math.abs(it.x - at.x), kotlin.math.abs(it.z - at.z)) }
            check(maxOf(kotlin.math.abs(pile.x - at.x), kotlin.math.abs(pile.z - at.z)) <= 3) { "he healed at $at, not beside a pile" }
            check(BossAttackLimits.of(boss) == null) { "still limited after ten bites: ${BossAttackLimits.of(boss)}" }
        }

    @Test
    fun GameTestState.`below 30 percent he stops eating and goes to the centre`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            boss.hitpoints = EATING_HP
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ BossAttackLimits.of(boss) != null }, timeoutTicks = 10) { "he never started eating; ${state(boss)}" }
            boss.hitpoints = CENTRE_HP
            advanceUntil({ BossAttackLimits.of(boss) == null }, timeoutTicks = 10) { "still eating below 30%; ${state(boss)}" }
            advanceUntil({ boss.coords == ScurriusScript.CENTRE }, timeoutTicks = 20) { "never at the centre; ${state(boss)}" }
        }

    /**
     * Below 30% he walks to the centre without fighting. When something stands where his 3x3 would go (here a 2x2
     * blocking loc), he can't get there: he used to stand where he stopped with no target and never attacked again. Now
     * a walk that makes no progress ends where he is, and he fights the player again.
     */
    @Test
    fun GameTestState.`below 30 percent with the centre blocked he stops where he is and fights again`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            val block = findLocTypes { it.internalName == BLOCKER }.first()
            // On the centre's south-west tiles, clear of his spawn's 3x3, with the player north of him: the block stands
            // in neither his tiles nor his line of sight (6ec588417's block under him cut both, so he never attacked).
            // Taken away at the end: the test world is shared with the next test, which walks him to the centre.
            player.placeAt(CENTRE_BLOCKED_SPOT)
            val placed = placeMapLoc(ScurriusScript.CENTRE, block)
            try {
                stuckAtCentre(deps, boss)
            } finally {
                locDel(placed)
            }
        }

    /**
     * At 80% he walks to the nearest Food Pile (east of his spawn). With a wall across the lair between them he can't get
     * there: his walk used to end where he stopped, then his meal sent him walking again, for good, so he never attacked
     * (a player could hold him there). Now a meal he can't walk to is given up and he fights.
     */
    @Test
    fun GameTestState.`at 80 percent with the food pile walled off he gives up the meal and fights`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            val block = findLocTypes { it.internalName == BLOCKER }.first()
            // Taken away at the end: the test world is shared with the next test.
            val wall = (9856..9878 step 2).map { z -> placeMapLoc(CoordGrid(WALL_X, z, 0), block) }
            try {
                boss.hitpoints = EATING_HP
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ BossAttackLimits.of(boss) == ScurriusScript.EATING }, timeoutTicks = 10) {
                    "he never started eating; ${state(boss)}"
                }
                var fighting = 0
                advanceUntil({
                    holdPlayer()
                    fighting = if (BossAttackLimits.of(boss) == null && boss.interaction != null) fighting + 1 else 0
                    fighting >= STILL_FIGHTING
                }, timeoutTicks = STUCK_WAIT) { "still on his way to the walled-off pile; ${state(boss)}" }
                check(boss.coords.x < WALL_X) { "he got past the wall: ${state(boss)}" }
            } finally {
                wall.forEach { locDel(it) }
            }
        }

    /** Eating, then below 30%: he leaves for the (blocked) centre and must fight again. */
    private fun GameTestScope.stuckAtCentre(deps: Deps, boss: Npc) {
        boss.hitpoints = EATING_HP
        boss.opPlayer2(player, deps.ai)
        advanceUntil({ BossAttackLimits.of(boss) != null }, timeoutTicks = 10) { "he never started eating; ${state(boss)}" }
        boss.hitpoints = CENTRE_HP
        advanceUntil({ BossAttackLimits.of(boss) == null && boss.interaction == null }, timeoutTicks = 10) {
            "he never left for the centre; ${state(boss)}"
        }
        advanceUntil({
            holdPlayer()
            boss.interaction != null
        }, timeoutTicks = STUCK_WAIT) { "still walking to the blocked centre; ${state(boss)}" }
        check(boss.coords != ScurriusScript.CENTRE) { "he got to the blocked centre: ${state(boss)}" }
    }

    @Test
    fun GameTestState.`his rats come six a wave, at most twelve waves`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            boss.hitpoints = EATING_HP
            BossSpecEngine.alwaysTrigger = true
            BossSpecEngine.forceSpecial = "rats"
            try {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ rats(deps).size >= ScurriusScript.RATS_PER_WAVE }, timeoutTicks = 20) { "no rats; ${state(boss)}" }
                check(rats(deps).size == ScurriusScript.RATS_PER_WAVE) { "first wave: ${rats(deps).size} rats" }
                val all = ScurriusScript.RATS_PER_WAVE * ScurriusScript.WAVES
                // Twelve waves at his speed (4 ticks), then as long again: never a thirteenth.
                repeat(WAVE_TICKS) {
                    holdPlayer()
                    boss.hitpoints = EATING_HP
                    advance(ticks = 1)
                }
                check(rats(deps).size == all) { "${rats(deps).size} rats, not twelve waves of six; ${state(boss)}" }
            } finally {
                BossSpecEngine.alwaysTrigger = false
                BossSpecEngine.forceSpecial = null
            }
        }

    /**
     * His own death seq is a keyframe seq with no frame delays: it used to read 0 ticks, so NpcDeath refused it and
     * he never died. Its keyframe range (0..150 client cycles, 3 s) is now its length: 5 ticks, no `death_ticks`. He
     * dies, his kill (and drops) come once, 5 ticks after his death begins.
     */
    @Test
    fun GameTestState.`he dies on his own death seq, drops once, after five ticks`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, KillCounterScript::class) { deps ->
            KillCounterScript.kills.clear()
            val boss = setUp()
            check(NpcDeathTicks.of(boss) == null) { "his death_ticks: ${NpcDeathTicks.of(boss)}" }
            val own = deps.seqs.types.getValue(RAT_BOSS_DEATH).tickDuration
            check(own == DEATH_TICKS) { "his death seq is $own ticks, its keyframe range gives $DEATH_TICKS" }
            val took = killTicks(boss)
            check(took in DEATH_TICKS..DEATH_TICKS + 2) { "his death took $took ticks, his seq $DEATH_TICKS" }
            advance(ticks = 15)
            val his = KillCounterScript.kills.filter { it.first == ScurriusScript.MAIN }
            check(his.size == 1) { "${his.size} kills: ${KillCounterScript.kills}" }
        }

    /**
     * Absent = unchanged: only the npcs of the specs that set `[npc] death_ticks` have a row, and npcs without one die
     * on their seq's own length: a giant rat (its own death 4935) and a man (the default death anim).
     */
    @Test
    fun GameTestState.`npcs whose spec has no death_ticks die on their own seq length`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, KillCounterScript::class) { deps ->
            KillCounterScript.kills.clear()
            setUp()
            val asked =
                BossSpecLoader.loadAll().filter { it.npc.deathTicks != null }.flatMap { listOf(it.npc.main) + it.npc.variants }.toSet()
            check(NpcDeathTicks.names() == asked) { "death_ticks rows ${NpcDeathTicks.names()}, specs ask for $asked" }
            for (name in listOf(ScurriusScript.RAT, "man")) {
                val npc = spawnNpc(player.coords.translate(-1, 0), npcTypes.values.first { it.internalName == name })
                npc.infoProtocol = ObservedNpcInfo
                check(NpcDeathTicks.of(npc) == null) { "$name has death_ticks ${NpcDeathTicks.of(npc)}, its spec asks none" }
                val took = killTicks(npc)
                if (name == ScurriusScript.RAT) {
                    val own = deps.seqs.types.getValue(GIANT_RAT_DEATH).tickDuration
                    check(took in own..own + 2) { "$name's death took $took ticks, its seq $own" }
                }
                check(KillCounterScript.kills.count { it.first == name } == 1) { "$name kills: ${KillCounterScript.kills}" }
            }
        }

    /** Ticks from his last hit to his kill (NpcKilledEvent comes as the drops spawn, after the death seq). */
    private fun GameTestScope.killTicks(npc: Npc): Int {
        npc.hitpoints = 1
        player.setBaseLevel(stats.attack, 99)
        player.setCurrentLevel(stats.attack, 99)
        player.opNpc2(npc)
        advanceUntil({ npc.hitpoints <= 0 }, timeoutTicks = 60) { "${npc.type.internalName} never took the last hit; hp ${npc.hitpoints}" }
        val diedAt = player.currentMapClock
        val name = npc.type.internalName
        advanceUntil({ KillCounterScript.kills.any { it.first == name } }, timeoutTicks = 20) { "no kill of $name within 20 ticks" }
        return KillCounterScript.kills.first { it.first == name }.second - diedAt
    }

    /** Records kills (npc name, map clock): NpcKilledEvent comes as the drops spawn. */
    class KillCounterScript : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<NpcKilledEvent> { kills += (npc.type.internalName ?: "?") to npc.currentMapClock }
        }

        companion object {
            val kills = ArrayList<Pair<String, Int>>()
        }
    }

    @Test
    fun GameTestState.`a rat dies to any hit`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            setUp()
            val rat = spawnNpc(player.coords.translate(-1, 0), npcTypes.values.first { it.internalName == ScurriusScript.RAT })
            rat.infoProtocol = ObservedNpcInfo
            player.opNpc2(rat)
            advanceUntil({ rat.hitpoints <= 0 || !rat.isSlotAssigned }, timeoutTicks = 20) { "the rat lived: hp ${rat.hitpoints}" }
        }

    /**
     * A rat reaches and hits the player (without the prayer, in 40 ticks); through Protect from Melee no hit is more
     * than a quarter of its max (4: 1). The cut itself, by the numbers: a quarter, rounded down.
     */
    @Test
    fun GameTestState.`a rat hits through Protect from Melee at a quarter`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            check(ScurriusScript.ratDamage(4, praying = true) == 1 && ScurriusScript.ratDamage(3, praying = true) == 0) { "a quarter, rounded down" }
            check(ScurriusScript.ratDamage(4, praying = false) == 4) { "unprayed: as rolled" }
            setUp()
            val rat = spawnNpc(player.coords.translate(-1, 0), npcTypes.values.first { it.internalName == ScurriusScript.RAT })
            rat.infoProtocol = ObservedNpcInfo
            rat.opPlayer2(player, deps.ai)
            var taken = 0
            repeat(RAT_TICKS) {
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
                taken += PLAYER_HP - player.hitpoints
            }
            check(taken > 0) { "the rat never hit an unpraying player in $RAT_TICKS ticks: rat at ${rat.coords}, interaction=${rat.interaction} ${moves(rat)}" }
            VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, 1)
            repeat(RAT_TICKS) {
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
                val hit = PLAYER_HP - player.hitpoints
                check(hit <= 1) { "a rat hit $hit through Protect from Melee" }
            }
        }

    private fun rats(deps: Deps): List<Npc> = deps.npcs.filter { it.type.internalName == ScurriusScript.RAT && it.hitpoints > 0 }

    private fun GameTestScope.holdPlayer() {
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
    }

    /*
     * Every option on his lair's locs has a handler (op coverage). Solo only: the public room's way in leads to the
     * same lair; Peek tells who is in it; Quick-escape leaves as Cross does.
     */

    @Test
    fun GameTestState.`the public way in leads to his lair, peek counts the players, and quick-escape leaves`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
            val bars = findLocTypes { it.internalName == "rat_boss_entrance" }.first()
            val sewage = findLocTypes { it.internalName == "rat_boss_exit" }.first()
            // As the real map has them: 2x2 centrepieces, the bars facing north, the sewage south.
            val barsLoc = placeMapLoc(BARS, bars, LocShape.CentrepieceStraight, LocAngle.North)
            val sewageLoc = placeMapLoc(SEWAGE, sewage, LocShape.CentrepieceStraight, LocAngle.South)
            player.placeAt(BARS.translate(-1, 0))
            advance(ticks = 10)
            opLabel(barsLoc, bars.op.toList(), "Peek (normal)")
            assertTrue(saysWithin(BossArenas.peekMessage(0), OP_TICKS)) { "no peek line: at ${player.coords}; ${waited.joinToString(" | ")}" }
            opLabel(barsLoc, bars.op.toList(), "Climb-through (normal)")
            advanceUntil({ player.coords.x >= LAIR_WEST }, timeoutTicks = OP_TICKS) { "the public way in didn't lead in: at ${player.coords}" }
            opLabel(sewageLoc, sewage.op.toList(), "Quick-escape")
            advanceUntil({ player.coords.x < BARS.x }, timeoutTicks = OP_TICKS) { "Quick-escape didn't leave: at ${player.coords}" }
        }

    /**
     * Wiki "Food Pile": eaten every ten minutes it restores all Hitpoints, only out of combat. The ten minutes hold
     * after leaving and coming back.
     */
    @Test
    fun GameTestState.`a food pile heals to full once every ten minutes and not in combat`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { _ ->
            for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
            val type = findLocTypes { it.internalName == "rat_boss_food_pile" }.first()
            val pile = placeMapLoc(PILE, type, LocShape.CentrepieceStraight, LocAngle.North)
            player.placeAt(PILE.translate(-1, 0))
            player.setBaseLevel(stats.hitpoints, PLAYER_HP)
            player.setCurrentLevel(stats.hitpoints, HURT_HP)
            advance(ticks = 20)
            VarPlayerIntMapSetter.set(player, varps.lastcombat, mapClock.cycle)
            player.opLoc1(pile)
            advance(ticks = OP_TICKS)
            assertTrue(player.hitpoints == HURT_HP) { "ate in combat: hp ${player.hitpoints}" }
            advance(ticks = 20)
            player.opLoc1(pile)
            advanceUntil({ player.hitpoints == PLAYER_HP }, timeoutTicks = OP_TICKS) { "the pile didn't heal: hp ${player.hitpoints}" }
            // Out of the lair and back: still too soon.
            player.placeAt(BARS.translate(-1, 0))
            advance(ticks = 2)
            player.placeAt(PILE.translate(-1, 0))
            player.setCurrentLevel(stats.hitpoints, HURT_HP)
            player.opLoc1(pile)
            advance(ticks = OP_TICKS)
            assertTrue(player.hitpoints == HURT_HP) { "ate again within ten minutes: hp ${player.hitpoints}" }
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

    /** Each tick's messages while waiting for a line (for the failure message). */
    private val waited = ArrayList<String>()

    /** True if [message] is sent within [ticks] (advance() clears the captured messages each tick). */
    private fun GameTestScope.saysWithin(message: String, ticks: Int): Boolean {
        waited.clear()
        repeat(ticks) { t ->
            advance(ticks = 1)
            val sent = runCatching { assertMessageSent(message) }
            if (sent.isSuccess) return true
            waited += "t$t: ${sent.exceptionOrNull()?.message?.substringAfter("(messages=")} interaction=${player.interaction}"
        }
        return false
    }

    private fun GameTestScope.setUp(): Npc {
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        // An earlier test's player, boss and rats leave their tiles blocked in the shared zones, with nobody there.
        checkNotNull(probeCollision).clearEntityBlocks(LAIR_SW, LAIR_NE)
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        advance(ticks = 10)
        val boss = spawnNpc(SPAWN, npcTypes.values.first { it.internalName == ScurriusScript.MAIN })
        boss.infoProtocol = ObservedNpcInfo
        // As if his lair's entry spawned him (spawn_mode on_entry).
        BossArenas.adopt(boss)
        lairAtStart = grid(boss.coords, boss.visType.size)
        return boss
    }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}; scurrius hp=${boss.hitpoints} at ${boss.coords} " +
            "limit=${BossAttackLimits.of(boss)} interaction=${boss.interaction} ${moves(boss)} gridAtStart=$lairAtStart"

    /** Why an npc may not walk: its move restriction (no strategy: every route dropped), speed and route. */
    private fun GameTestScope.moves(npc: Npc): String {
        val c = npc.coords
        val size = npc.visType.size
        // Collision flags (hex) of his own footprint and the column east of it, then the tile west of it (a step's
        // way blocked shows here).
        val own = (0 until size).joinToString(",") { dx -> (0 until size).joinToString("/") { dz -> flags(c.translate(dx, dz)) } }
        val east = (0 until size).joinToString("/") { dz -> flags(c.translate(size, dz)) }
        val west = (0 until size).joinToString("/") { dz -> flags(c.translate(-1, dz)) }
        return "moveRestrict=${npc.moveRestrict} speed=${npc.moveSpeed}/${npc.defaultMoveSpeed} route=${npc.routeDestination.toList()} " +
            "mode=${npc.mode} size=$size flags own=[$own] east=[$east] west=[$west] player=${flags(player.coords)} " +
            "near=${near(npc)} grid(N=npc-block P=player-block W=walk-block, north row first, x ${c.x - 3}..${c.x + size + 2})=${grid(c, size)}"
    }

    private fun near(npc: Npc): String =
        probeNpcs?.filter { it.coords.level == npc.coords.level && it.coords.chebyshevDistance(npc.coords) <= 10 }
            ?.joinToString(",") { "${it.type.internalName}@${it.coords.x},${it.coords.z}/s${it.visType.size}/${it.isSlotAssigned}" } ?: "?"

    private fun grid(c: CoordGrid, size: Int): String {
        val map = probeCollision ?: return "?"
        return (c.z + size + 1 downTo c.z - 2).joinToString("|") { z ->
            (c.x - 3..c.x + size + 2).joinToString("") { x ->
                val f = map[x, z, c.level]
                when {
                    (f and 0x80000) != 0 -> "N"
                    (f and 0x100) != 0 || (f and 0x200000) != 0 -> "W"
                    (f and 0x100000) != 0 -> "P"
                    else -> "."
                }
            }
        }
    }

    private fun GameTestScope.flags(at: CoordGrid): String =
        probeCollision?.let { Integer.toHexString(it[at.x, at.z, at.level]) } ?: "?"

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
        /** His spawn (Wiki pin) and a player tile in the lair, east of the way in. */
        val SPAWN = CoordGrid(3299, 9867)
        /** His lair (specs/scurrius.toml arena.area). */
        val LAIR_SW = CoordGrid(3288, 9857)
        val LAIR_NE = CoordGrid(3309, 9878)
        val SPOT = CoordGrid(3294, 9867)
        const val PLAYER_HP = 99
        /** His death seq's keyframe range, 0..150 client cycles of 20 ms: 3 s, 5 ticks. */
        const val DEATH_TICKS = 5
        /** npc_rat_boss_death_01, his npcs.toml death_anim (a keyframe seq). */
        const val RAT_BOSS_DEATH = 10705
        /** giant_rat_update_death, the rat's npcs.toml death_anim. */
        const val GIANT_RAT_DEATH = 4935
        /** 78% of 500: phase two. */
        const val EATING_HP = 390
        /** 25% of 500: phase three. */
        const val CENTRE_HP = 125
        /** A 2x2 loc that blocks walking (the cache's Hydra vat; any solid loc would do). */
        const val BLOCKER = "karuulm_hydra_room_floor_vial_large_red"
        /** His walk from the pile to where the block stops him, and the ticks without progress after it. */
        const val STUCK_WAIT = 30
        /** A wall of 2x2 blockers across the whole lair (floor z 9858-9877), between his spawn and the east pile. */
        const val WALL_X = 3303
        /** North of his spawn, in his lair: the centre's block isn't between him and the player. */
        val CENTRE_BLOCKED_SPOT = CoordGrid(3300, 9874)
        /** Ticks in a row he must be fighting (no meal limit, a target) to count as having given up the meal. */
        const val STILL_FIGHTING = 5
        /** To a pile and ten bites, 3 ticks apart, with room to walk. */
        const val EAT_TICKS = 60
        const val RAT_TICKS = 40
        /** The broken bars and the sewage water (2x2, real map), a Food Pile, and the lair's west wall. */
        val BARS = CoordGrid(3282, 9867)
        val SEWAGE = CoordGrid(3288, 9867)
        val PILE = CoordGrid(3307, 9867)
        const val LAIR_WEST = 3288
        const val OP_TICKS = 8
        const val HURT_HP = 40
        /** Twelve waves 4 ticks apart, twice over. */
        const val WAVE_TICKS = 2 * 12 * 4 + 20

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
                ScurriusScript::class,
            )
    }
}

/** The test world's collision, for [ScurriusFightTest]'s failure messages (set by its Deps). */
private var probeCollision: CollisionFlagMap? = null
private var probeNpcs: NpcList? = null

/** The grid around him as he was placed (cleared), for the failure messages. */
private var lairAtStart: String = "?"

/**
 * Frees every allocated tile from [sw] to [ne] (one level) of the npc and player blocks: tests share a map zone's
 * collision, so the tiles an earlier test's player, boss or summoned npcs ended on stay blocked with nobody there, and a
 * boss that walks into them never gets any further (RfdFinaleSteps.emptyArena, ShutInLandingsTest.clearGround). It sits
 * in a test class's file: a bosses test may share it, and it is no harness code (tools/ci/short_release.py rule 2).
 */
internal fun CollisionFlagMap.clearEntityBlocks(sw: CoordGrid, ne: CoordGrid) {
    for (x in sw.x..ne.x) {
        for (z in sw.z..ne.z) {
            if (!isZoneAllocated(x, z, sw.level)) continue
            remove(x, z, sw.level, CollisionFlag.BLOCK_NPCS or CollisionFlag.BLOCK_PLAYERS)
        }
    }
}
