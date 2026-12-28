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
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.fightcaves.FightCaveVarps
import org.rsmod.content.bosses.fightcaves.FightCavesScript
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossSpecAttacks
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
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
import org.rsmod.plugin.scripts.PluginScript

/**
 * TzTok-Jad on his spec (specs/tztok_jad.toml, run by FightCavesScript through QuestBossFight), in real fights on an empty
 * field and in the cave itself, read from the hits he sends. Wiki "TzTok-Jad": the player switches "once the respective
 * warning animation is identified", so his ranged and magic are judged as they land: `delay = 4`, which lands 3 ticks
 * after the anim's tick, before that tick's clicks (unsourced). A prayer clicked 1 or 2 ticks after the anim stops the
 * hit; one 3 ticks after comes too late, and one turned off 2 ticks after lets it through. His max hits are the Wiki's
 * (97 ranged, 95 magic), here in the hit his spec really sends. His range is 15 (npc_hybrid.tsv).
 */
@Execution(ExecutionMode.SAME_THREAD)
class TzTokJadFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions, val attacks: BossSpecAttacks)

    @Test
    fun GameTestState.`a protection prayer on 1 tick after his anim stops his ranged and his magic`() =
        window(on = true, afterAnim = 1, stops = true)

    @Test
    fun GameTestState.`a protection prayer on 2 ticks after his anim stops his ranged and his magic`() =
        window(on = true, afterAnim = 2, stops = true)

    @Test
    fun GameTestState.`a protection prayer on 3 ticks after his anim comes too late`() =
        window(on = true, afterAnim = 3, stops = false)

    @Test
    fun GameTestState.`a protection prayer on at his anim and off 2 ticks after lets the hit through`() =
        window(on = false, afterAnim = 2, stops = false)

    /** The spec's own `hits` (BossSpecAttacks.runHits), many times, without prayer: the hardest is the Wiki's max hit. */
    @Test
    fun GameTestState.`his ranged hits up to 97 and his magic up to 95`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val jad = setUp()
            val spec = BossSpecLoader.load(KEY)
            val hits = Hits(player)
            val previous = CombatHooks.listener
            CombatHooks.listener = hits
            try {
                for ((attackName, max) in listOf("ranged" to RANGED_MAX, "magic" to MAGIC_MAX)) {
                    val attack = spec.attacks.single { it.name == attackName }
                    val special = spec.specials.single { it.name == attack.special }
                    repeat(ROLL_TICKS) {
                        repeat(ROLLS_PER_TICK) { deps.attacks.runHits(jad, player, attack, special) }
                        advance(ticks = 1)
                        refill()
                    }
                    advance(ticks = LANDING_TICKS)
                    val type = if (attackName == "ranged") HitType.Ranged else HitType.Magic
                    val dealt = hits.of(type)
                    check(dealt.size >= ROLL_TICKS * ROLLS_PER_TICK) { "$attackName: ${dealt.size} hits of ${ROLL_TICKS * ROLLS_PER_TICK}" }
                    check(dealt.max() == max) { "$attackName: the hardest of ${dealt.size} hits was ${dealt.max()}, not $max" }
                }
            } finally {
                CombatHooks.listener = previous
            }
        }

    /**
     * In the cave, from wave 63 on (FightCavesScript spawns him and his spec runs him): held where he stands, he attacks a
     * player 11 to 15 tiles off his edge, beyond the old range of 10, and his hits get through (no prayer, defence 1).
     * The cave's own map is loaded, rock included, so the run's rotation is set to put him on the middle point (C) and
     * the player stands east of him on his south row, open floor with a clear line to x 2424 (read from the cache's
     * collision). From the north-west point that line ends in rock at x 2392 (probe run 52245782039).
     */
    @Test
    fun GameTestState.`in the cave he attacks from 11 to 15 tiles away and hits`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            player.setBaseLevel(stats.hitpoints, 99)
            player.setBaseLevel(stats.defence, 1)
            player.setBaseLevel(stats.magic, 1)
            refill()
            enterCave()
            // Wave 63 and rotation 0: his wave's point is CYCLE[(0 + 62) % 15], the middle (FightCavesScript.startWave).
            val kept = player.vars[FightCaveVarps.state] and (WAVE_BITS or ROTATION_BITS).inv()
            player.setVarp(FightCaveVarps.state, kept or JAD_WAVE)
            var jad: Npc? = null
            advanceUntil({ caveJad()?.also { jad = it } != null }, timeoutTicks = 20) { "no Jad in wave $JAD_WAVE" }
            val boss = checkNotNull(jad)
            check(boss.coords == MIDDLE) { "Jad spawned at ${boss.coords}, not the middle point $MIDDLE" }
            boss.frozenUntil = Int.MAX_VALUE
            val size = boss.visType.size
            val at = boss.coords
            val hits = Hits(player)
            val previous = CombatHooks.listener
            CombatHooks.listener = hits
            try {
                for (d in FAR) {
                    player.placeAt(boss.coords.translate(size - 1 + d, 0))
                    val from = hits.all.size
                    var tick = 0
                    while (tick < FAR_ATTACKS * SPEED + LANDING_TICKS) {
                        if (tick % REENGAGE == 0) boss.opPlayer2(player, deps.ai)
                        advance(ticks = 1)
                        tick++
                        refill()
                    }
                    check(boss.coords == at && boss.isSlotAssigned) { "$d tiles: Jad moved to ${boss.coords} or left" }
                    val dealt = hits.all.drop(from).filter { it.type == HitType.Ranged || it.type == HitType.Magic }.map { it.damage }
                    check(dealt.size >= FAR_ATTACKS - 1) { "$d tiles off his edge: ${dealt.size} hits (${hits.all.drop(from).map { it.type }})" }
                    check(dealt.any { it > 0 }) { "$d tiles off his edge: nothing got through ($dealt)" }
                }
            } finally {
                CombatHooks.listener = previous
            }
        }

    /**
     * Each of his ranged and magic, [ATTACKS] times from 6 tiles away: the protection prayers go to the other state at his
     * anim, and to [on] [afterAnim] ticks after it (the tick the attack is seen is 0). [stops]: every hit does 0; else
     * some get through (a player of defence 1).
     */
    private fun GameTestState.window(on: Boolean, afterAnim: Int, stops: Boolean) {
        for (special in listOf("boulder", "fireball")) {
            runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
                val jad = setUp()
                val hits = Hits(player)
                val previous = CombatHooks.listener
                CombatHooks.listener = hits
                BossSpecEngine.forceSpecial = special
                try {
                    pray(!on)
                    var lastDelay = jad.actionDelay
                    var animAt = -1
                    var tick = 0
                    while (tick < ATTACKS * SPEED + SPEED) {
                        if (tick % REENGAGE == 0) jad.opPlayer2(player, deps.ai)
                        advance(ticks = 1)
                        tick++
                        if (jad.actionDelay != lastDelay) {
                            lastDelay = jad.actionDelay
                            animAt = tick
                            pray(!on)
                        }
                        if (animAt >= 0 && tick - animAt == afterAnim) pray(on)
                        refill()
                    }
                    advance(ticks = LANDING_TICKS)
                } finally {
                    BossSpecEngine.forceSpecial = null
                    CombatHooks.listener = previous
                }
                val type = if (special == "boulder") HitType.Ranged else HitType.Magic
                val dealt = hits.of(type)
                val name = "$special, prayers ${if (on) "on" else "off"} $afterAnim after his anim"
                check(dealt.size >= ATTACKS - 1) { "$name: ${dealt.size} hits in ${ATTACKS * SPEED} ticks (${hits.all.map { it.type }})" }
                if (stops) {
                    check(dealt.all { it == 0 }) { "$name: $dealt got through" }
                } else {
                    check(dealt.any { it > 0 }) { "$name: nothing got through ($dealt)" }
                }
            }
        }
    }

    /** The player on an empty field, defence 1, and Jad 6 tiles west of them. */
    private fun GameTestScope.setUp(): Npc {
        for (dx in -32..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        player.placeAt(SPOT)
        player.setBaseLevel(stats.hitpoints, 99)
        player.setBaseLevel(stats.prayer, 99)
        player.setBaseLevel(stats.defence, 1)
        player.setBaseLevel(stats.magic, 1)
        refill()
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == JAD }
        val jad = spawnNpc(player.coords.translate(-type.size - GAP, 0), type)
        jad.infoProtocol = ObservedNpcInfo
        return jad
    }

    /**
     * Through the cave's entrance, as a player goes in (FightCavesTest's way). The cave's own map is loaded, rock
     * included: a test that places the player picks open floor with a clear line (probe run 52245782039).
     */
    private fun GameTestScope.enterCave() {
        for (x in 2360..2440 step 8) for (z in 5048..5128 step 8) allocZoneCollision(CoordGrid(x, z, 0))
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(ENTRANCE.translate(dx, dz))
        val type = findLocTypes { it.internalName == "tzhaar_fightcave_wall_entrance" }.first()
        val loc = placeMapLoc(ENTRANCE, type)
        player.placeAt(ENTRANCE.translate(0, -1))
        when (type.op.indexOfFirst { it.equals("Enter", ignoreCase = true) } + 1) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            else -> player.opLoc5(loc)
        }
        advanceUntil({ FightCavesScript.inCave(player.coords) }, timeoutTicks = 15) { "did not enter: at ${player.coords}" }
    }

    private fun GameTestScope.caveJad(): Npc? {
        for (x in 2368..2431) for (z in 5056..5119) {
            npcRepo.findAll(CoordGrid(x, z, 0)).firstOrNull { it.type.internalName == JAD }?.let { return it }
        }
        return null
    }

    private fun GameTestScope.refill() {
        player.setCurrentLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.prayer, 99)
    }

    private fun GameTestScope.pray(on: Boolean) {
        for (prayer in listOf(varbits.protect_from_missiles, varbits.protect_from_magic)) {
            VarPlayerIntMapSetter.set(player, prayer, if (on) 1 else 0)
        }
    }

    /** Every hit an npc sent at [player], misses (0) included. */
    private class Hits(private val player: Player) : CombatListener {
        val all = ArrayList<Hit>()

        fun of(type: HitType): List<Int> = all.filter { it.type == type }.map { it.damage }

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) {
            if (target !== player || !hit.isFromNpc) return
            all += hit
        }

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit
    }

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
        const val KEY = "tztok_jad"
        const val JAD = "tzhaar_fightcave_swarm_boss"
        const val RANGED_MAX = 97
        const val MAGIC_MAX = 95
        /** His ranged and magic: one every 8 ticks (Wiki). */
        const val SPEED = 8
        const val ATTACKS = 6
        const val GAP = 6
        const val REENGAGE = 20
        const val JAD_WAVE = 63
        /** Past the old range of 10, up to his 15. */
        val FAR = 11..15
        /** Attacks at each distance: 6 all missing is about 1 in 4,000 (ranged hits defence 1 about 3 in 4). */
        const val FAR_ATTACKS = 6
        /** The cave's middle point (FightCavesScript's Spawn.C). */
        val MIDDLE = CoordGrid(2400, 5088, 0)
        /** FightCaveVarps.state: the wave (bits 0-6) and the rotation (bits 7-10), FightCavesScript's masks. */
        const val WAVE_BITS = 0x7f
        const val ROTATION_BITS = 0xf shl 7
        val ENTRANCE = CoordGrid(2437, 5166, 0)
        /** The spec's `delay = 4`: lands 3 ticks after the anim; this waits with room. */
        const val LANDING_TICKS = 6
        /** 2,000 rolls of each: a max that is never rolled is (max / (max + 1))^2000, about 1 in 10^9. */
        const val ROLL_TICKS = 100
        const val ROLLS_PER_TICK = 20
        val SPOT = CoordGrid(6400, 6400)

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
                PlayerDeathScript::class,
                PrayerTabScript::class,
                FightCavesScript::class,
            )
    }
}
