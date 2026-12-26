@file:OptIn(InternalApi::class)

package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import java.io.File
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.combat.commons.npc.lastAttackingPlayerUid
import org.rsmod.api.combat.commons.npc.queueCombatRetaliate
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.poison.cureVenom
import org.rsmod.api.player.poison.isVenomed
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.vorkath.VorkathScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Vorkath (specs/vorkath.toml, vorkath/Vorkath.kt) in his crater, spawned by its entry (on_entry), with the real
 * combat scripts. Wiki "Vorkath", "Vorkath/Strategies", "Zombified Spawn":
 * - He lies asleep (Poke only); a poke wakes him and he fights that player.
 * - The crater is multi-combat at every spot of the fight (multiway.json's "Vorkath" box, read from the file).
 * - The bomb: 80-120 on its tile, half one tile away, nothing two away.
 * - The zombified spawn: the player is frozen, the spawn lands ten tiles away, he takes no damage until it dies; then
 *   the freeze ends and he is hurt again. While it runs he makes no attack of his own.
 * - The acid: a pool on the player's tile, his hits taken halved, no attack of his own but the rapid fire.
 * - A player's typeless hit does nothing to him (infobox: thralls and recoil).
 * - Killed, his kill ends the fight and he is back asleep.
 */
@Execution(ExecutionMode.SAME_THREAD)
class VorkathFightTest {
    class Deps
    @Inject
    constructor(
        val npcs: NpcList,
        val index: AreaIndex,
    )

    /**
     * Wiki "Multicombat area" doesn't list his crater; the game lets the player fight his spawn while he has them, so
     * the crater is multi (multiway.json "Vorkath", [CraterMultiway]). Every tile of the crater floor, his body where
     * he lies, the entry's landing and the spawn's landing tiles are inside it.
     */
    @Test
    fun GameTestState.`his crater is multi-combat at every spot of the fight`() =
        fightTest { deps ->
            val boss = enter(deps)
            val outside = ArrayList<String>()
            for (x in FLOOR_X) for (z in FLOOR_Z) if (!CraterMultiway.covers(CoordGrid(x, z, 0), 1)) outside += "floor $x,$z"
            if (!CraterMultiway.covers(boss.coords, boss.visType.size)) outside += "his body at ${boss.coords}"
            if (!CraterMultiway.covers(ENTRY_LAND, 1)) outside += "the entry's landing $ENTRY_LAND"
            check(outside.isEmpty()) { "outside multiway.json's Vorkath area ${CraterMultiway.box}: $outside" }
        }

    /** Asleep on entry he shows his sleeping form and hurts nobody; a poke wakes him and he attacks the poker. */
    @Test
    fun GameTestState.`asleep he waits and a poke wakes him to fight`() =
        fightTest(HisAttacks::class) { deps ->
            val boss = enter(deps)
            check(boss.transmog?.internalName == VorkathScript.SLEEPING) { "he isn't asleep: shown ${boss.transmog?.internalName}" }
            advance(ticks = WAIT_TICKS)
            check(player.hitpoints == PLAYER_HP) { "hurt while he sleeps: hp ${player.hitpoints}" }
            check(HisAttacks.seen.isEmpty()) { "he attacked asleep: ${HisAttacks.seen}" }
            poke(boss)
            check(boss.transmog == null) { "the poke didn't wake him" }
            advanceUntil({ topUp(); HisAttacks.seen.isNotEmpty() }, timeoutTicks = FIRST_ATTACK) { "awake, he never attacked: ${state(boss)}" }
        }

    /** The bomb, by its hook: on its tile 80-120, one tile off half, two off nothing. */
    @Test
    fun GameTestState.`his bomb hits its tile full and one tile off half`() =
        fightTest { deps ->
            val boss = enter(deps)
            poke(boss)
            for ((off, range) in listOf(0 to BOMB_FULL, 1 to BOMB_HALF, 2 to 0..0)) {
                val fight = fight(boss)
                fight.bombs.clear()
                // No attack of his own while the bomb flies (his next is held off), so all the player loses is the bomb's.
                boss.actionDelay = HELD_OFF
                advance(ticks = 1)
                topUp()
                val at = player.coords
                hook(boss, VorkathScript.BOMB_HOOK)
                check(fight.bombs.size == 1) { "no bomb in flight: ${fight.bombs}" }
                if (off > 0) player.placeAt(at.translate(off, 0))
                val before = player.hitpoints
                advance(ticks = VorkathScript.BOMB_TICKS + LANDS)
                check(fight.bombs.isEmpty()) { "the bomb never landed: ${fight.bombs}" }
                val took = before - player.hitpoints
                check(took in range) { "a bomb $off off took $took, not $range" }
                player.placeAt(at)
            }
            boss.actionDelay = 0
        }

    /**
     * The zombified spawn, by its hook: the player is frozen, it lands about ten tiles away, and he takes nothing while
     * it lives; he makes no attack of his own meanwhile. Killed, the freeze ends and he is hurt again.
     */
    @Test
    fun GameTestState.`while his spawn lives he takes nothing and makes no attack`() =
        fightTest(HisAttacks::class) { deps ->
            val boss = enter(deps)
            poke(boss)
            advanceUntil({ topUp(); HisAttacks.seen.isNotEmpty() }, timeoutTicks = FIRST_ATTACK) { "awake, he never attacked: ${state(boss)}" }
            val fight = fight(boss)
            hook(boss, VorkathScript.ZOMBIE_HOOK)
            val spawn = checkNotNull(fight.spawn) { "no spawn: ${state(boss)}" }
            check(fight.phase == VorkathScript.Phase.Zombie) { "phase ${fight.phase}" }
            check(player.isFrozen) { "the player isn't frozen" }
            val apart = spawn.coords.chebyshevDistance(player.coords)
            check(apart in SPAWN_NEAREST..VorkathScript.ZOMBIE_DISTANCE) { "the spawn landed $apart tiles away" }
            HisAttacks.seen.clear()
            val hp = boss.hitpoints
            boss.queueHit(player, 1, HitType.Ranged, SMALL_HIT)
            // The player's hit would have him retaliate: he makes none while the spawn lives.
            boss.queueCombatRetaliate(player, 1)
            check(boss.lastAttackingPlayerUid == player.uid) { "no retaliation aimed at the player" }
            repeat(ZOMBIE_WATCH) {
                topUp()
                advance(ticks = 1)
            }
            check(boss.hitpoints == hp) { "hurt while the spawn lives: $hp -> ${boss.hitpoints}" }
            check(HisAttacks.seen.isEmpty()) { "${HisAttacks.seen.size} attacks of his while the spawn lived: ${HisAttacks.seen}" }
            spawn.queueHit(player, 1, HitType.Ranged, spawn.hitpoints)
            advanceUntil({ topUp(); fight.phase == VorkathScript.Phase.None }, timeoutTicks = WAIT_TICKS) { "the spawn's phase never ended: ${state(boss)}" }
            check(!player.isFrozen) { "still frozen after the spawn died" }
            boss.queueHit(player, 1, HitType.Ranged, SMALL_HIT)
            advanceUntil({ topUp(); boss.hitpoints < hp }, timeoutTicks = WAIT_TICKS) { "not hurt after the spawn died: ${state(boss)}" }
        }

    /** The acid, by its hook: a pool on the player's tile, his hits taken halved, no attack of his own but the fire. */
    @Test
    fun GameTestState.`in the acid phase his hits taken are halved and he makes no other attack`() =
        fightTest(HisAttacks::class) { deps ->
            val boss = enter(deps)
            poke(boss)
            advanceUntil({ topUp(); HisAttacks.seen.isNotEmpty() }, timeoutTicks = FIRST_ATTACK) { "awake, he never attacked: ${state(boss)}" }
            val fight = fight(boss)
            val stood = player.coords
            hook(boss, VorkathScript.ACID_HOOK)
            check(fight.phase == VorkathScript.Phase.Acid) { "phase ${fight.phase}" }
            check(stood in fight.acid) { "no pool on the player's tile $stood: ${fight.acid.size} pools" }
            HisAttacks.seen.clear()
            val hp = boss.hitpoints
            boss.queueHit(player, 1, HitType.Ranged, ACID_HIT)
            boss.queueCombatRetaliate(player, 1)
            check(boss.lastAttackingPlayerUid == player.uid) { "no retaliation aimed at the player" }
            var ticks = 0
            while (fight.phase == VorkathScript.Phase.Acid && ticks++ < VorkathScript.RAPID_TICKS + WAIT_TICKS) {
                topUp()
                if (player.isVenomed) player.cureVenom()
                advance(ticks = 1)
                if (ticks == LANDS) check(hp - boss.hitpoints <= ACID_HIT / 2 + VorkathScript.ACID_MAX * LANDS) { "his hit taken wasn't halved: $hp -> ${boss.hitpoints}" }
            }
            check(fight.phase == VorkathScript.Phase.None) { "the acid phase never ended: ${state(boss)}" }
            check(HisAttacks.seen.isEmpty()) { "${HisAttacks.seen.size} attacks of his in the acid phase: ${HisAttacks.seen}" }
        }

    /** Infobox: immune to thralls and recoil. A player's typeless hit does nothing to him. */
    @Test
    fun GameTestState.`a typeless hit does nothing to him`() =
        fightTest { deps ->
            val boss = enter(deps)
            poke(boss)
            val hp = boss.hitpoints
            boss.queueHit(player, 1, HitType.Typeless, SMALL_HIT)
            repeat(LANDS) {
                topUp()
                advance(ticks = 1)
            }
            check(boss.hitpoints == hp) { "a typeless hit hurt him: $hp -> ${boss.hitpoints}" }
        }

    /** Killed, his fight ends (nothing of it left) and he is back asleep at full health ("It can immediately be reawoken"). */
    @Test
    fun GameTestState.`killed he is back asleep and his fight is over`() =
        fightTest { deps ->
            val boss = enter(deps)
            poke(boss)
            val fight = fight(boss)
            boss.heroPoints(player, KILL_HIT)
            boss.queueHit(player, 1, HitType.Ranged, KILL_HIT)
            advanceUntil({ topUp(); script().fightOf(boss) == null }, timeoutTicks = WAIT_TICKS) { "his fight didn't end at his kill: ${state(boss)}" }
            check(fight.spawn == null && fight.pools.isEmpty()) { "his fight left a spawn or pools" }
            advanceUntil({ topUp(); boss.isVisible && boss.transmog?.internalName == VorkathScript.SLEEPING }, timeoutTicks = DEATH_TICKS) {
                "not back asleep after his death: ${state(boss)}"
            }
            check(boss.hitpoints == boss.baseHitpointsLvl) { "back with ${boss.hitpoints} of ${boss.baseHitpointsLvl}" }
        }

    /* Helpers */

    private fun GameTestState.fightTest(vararg extra: KClass<out PluginScript>, body: GameTestScope.(Deps) -> Unit) =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, *extra) { deps ->
            HisAttacks.seen.clear()
            body(deps)
        }

    /** Over the ice chunks: the arena spawns him asleep (on_entry); the player lands inside. */
    private fun GameTestScope.enter(deps: Deps): Npc {
        for (x in ZONES_X) for (z in ZONES_Z) allocZoneCollision(CoordGrid(x, z, 0))
        // The live map marks the crater multi from multiway.json at boot; the test map has no areas.
        if (marked !== deps.index) {
            for (zone in CraterMultiway.zones()) deps.index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
            marked = deps.index
        }
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        for (stat in listOf(stats.hitpoints, stats.ranged, stats.defence)) {
            player.setBaseLevel(stat, PLAYER_HP)
            player.setCurrentLevel(stat, PLAYER_HP)
        }
        advance(ticks = CLOCK_WARMUP)
        player.placeAt(SAFE_LOGOUT)
        BossArenas.enter(player, VorkathScript.KEY)
        check(player.coords == ENTRY_LAND) { "the entry landed the player on ${player.coords}, not $ENTRY_LAND" }
        val boss = checkNotNull(deps.npcs.firstOrNull { it.type.internalName == VorkathScript.MAIN && it.isSlotAssigned }) { "no Vorkath spawned" }
        boss.infoProtocol = ObservedNpcInfo
        boss.regenClock = Int.MAX_VALUE
        player.placeAt(STAND)
        return boss
    }

    private fun GameTestScope.poke(boss: Npc) {
        player.opNpc1(boss)
        advanceUntil({ topUp(); script().fightOf(boss) != null }, timeoutTicks = WAIT_TICKS) { "the poke didn't wake him: ${state(boss)}" }
    }

    private fun GameTestScope.hook(boss: Npc, name: String) {
        val event = BossHookEvent(boss, player, name)
        eventBus.publish(event)
        check(event.answered) { "his script didn't answer $name" }
    }

    private fun script(): VorkathScript = checkNotNull(VorkathScript.live) { "VorkathScript didn't start" }

    private fun fight(boss: Npc): VorkathScript.Fight = checkNotNull(script().fightOf(boss)) { "no fight of his" }

    private fun GameTestScope.topUp() {
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
    }

    private fun GameTestScope.state(boss: Npc): String {
        val fight = script().fightOf(boss)
        return "he is ${boss.visType.internalName} at ${boss.coords} with ${boss.hitpoints}; phase ${fight?.phase} mode=${boss.mode}; " +
            "player at ${player.coords} with ${player.hitpoints}"
    }

    /** Every attack of his (NvPCombat's NpcAttackHitEvent). */
    class HisAttacks : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<NpcAttackHitEvent> { if (npc.type.internalName == VorkathScript.MAIN) seen += "${type.name} $damage" }
        }

        companion object {
            val seen: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())
        }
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
        /** The world whose area index has the crater marked multi (the index takes each zone once). */
        private var marked: AreaIndex? = null

        const val PLAYER_HP = 99
        const val CLOCK_WARMUP = 10
        const val WAIT_TICKS = 30
        /** His first attack after a poke (speed 5), with room. */
        const val FIRST_ATTACK = 15
        /** A queued hit lands, with room. */
        const val LANDS = 3
        /** His next attack's tick while the bomb test holds him off. */
        const val HELD_OFF = Int.MAX_VALUE / 2
        const val SMALL_HIT = 10
        const val ACID_HIT = 40
        const val KILL_HIT = 1000
        const val DEATH_TICKS = 40
        /** Ticks watched while the spawn walks: well under its walk to the player. */
        const val ZOMBIE_WATCH = 5
        /** The spawn's landing, nearer than ten only where ten has no tile. */
        const val SPAWN_NEAREST = 5
        val BOMB_FULL = VorkathScript.BOMB_MIN..VorkathScript.BOMB_MAX
        val BOMB_HALF = VorkathScript.BOMB_MIN / 2..VorkathScript.BOMB_MAX / 2
        /** specs/vorkath.toml: the crater floor. */
        val FLOOR_X = 2261..2283
        val FLOOR_Z = 4054..4076
        val ZONES_X = listOf(2256, 2264, 2272, 2280)
        val ZONES_Z = listOf(4048, 4056, 4064, 4072)
        /** specs/vorkath.toml: the safe logout and the exit's landing, outside the ice chunks. */
        val SAFE_LOGOUT = CoordGrid(2272, 4052, 0)
        /** specs/vorkath.toml: the entry's landing, inside the chunks. */
        val ENTRY_LAND = CoordGrid(2272, 4054, 0)
        /** South of his 7x7, two tiles off it: in his ranged and magic reach, out of his melee. */
        val STAND = CoordGrid(2272, 4059, 0)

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
                BossToolkitScript::class,
                BossSpecEngineScript::class,
                BossArenaScript::class,
                BossMovesScript::class,
                VorkathScript::class,
            )
    }
}

/**
 * multiway.json's "Vorkath" area (the cache enricher's, which the live boot marks multiway), read from the file itself
 * (as KrakenFightTest's RoomMultiway).
 */
private object CraterMultiway {
    private const val FILE = "api/cache-enricher/src/main/resources/org/rsmod/api/cache/enricher/map/area/multiway.json"

    /** Its x and z, from the polygon's corners (it must be one box). */
    val box: Pair<IntRange, IntRange> by lazy {
        val cwd = File(System.getProperty("user.dir")).absoluteFile
        val root = generateSequence(cwd) { it.parentFile }.firstOrNull { File(it, FILE).isFile } ?: error("no $FILE above $cwd")
        val text = File(root, FILE).readText()
        val start = text.indexOf("\"name\" : \"Vorkath\"")
        check(start >= 0) { "no Vorkath area in $FILE" }
        val end = text.indexOf("\"name\" :", start + 1).let { if (it < 0) text.length else it }
        val corners =
            Regex("\"x\"\\s*:\\s*(\\d+),\\s*\"z\"\\s*:\\s*(\\d+)").findAll(text.substring(start, end))
                .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
                .toList()
        val xs = corners.map { it.first }.toSet()
        val zs = corners.map { it.second }.toSet()
        check(corners.size == 4 && xs.size == 2 && zs.size == 2) { "the Vorkath area isn't one box: $corners" }
        xs.min()..xs.max() to zs.min()..zs.max()
    }

    /** Every tile of a [size]-wide entity at [at] is inside it. */
    fun covers(at: CoordGrid, size: Int): Boolean =
        at.x >= box.first.first && at.x + size - 1 <= box.first.last && at.z >= box.second.first && at.z + size - 1 <= box.second.last

    fun zones(): Set<ZoneKey> = box.first.flatMap { x -> box.second.map { z -> ZoneKey.from(CoordGrid(x, z)) } }.toSet()
}
