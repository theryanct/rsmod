package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.commons.npc.queueCombatRetaliate
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.categories
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.freeze.freeze
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.freeze.freeze
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.poison.cureVenom
import org.rsmod.api.player.poison.isVenomed
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.vorkath.VorkathFight
import org.rsmod.content.bosses.vorkath.VorkathScript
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
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.category.isType
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Vorkath (specs/vorkath.toml, hook vorkath): he sleeps until a player who has finished Dragon Slayer
 * II pokes him, wakes as the full-health awake form, and sleeps again (full health) when he dies.
 * The real Crumble Undead cast is in VorkathCrumbleCastTest.
 */
@Execution(ExecutionMode.SAME_THREAD)
class VorkathFightTest {
    class Deps
    @Inject
    constructor(
        val varbits: VarBitTypeList,
        val hits: NpcHitModifier,
        val locs: LocRepository,
        val collision: CollisionFlagMap,
    )

    @Test
    fun GameTestState.`a player who has not finished the dragon slayer quest cannot wake him`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val boss = setUp()
            poke(boss)
            advance(ticks = 6)
            assertTrue(boss.visType.internalName == SLEEPING) { "woke without DS2: ${boss.visType.internalName}" }
            // Asleep he is not aggressive, even to a player right next to him.
            advance(ticks = 20)
            assertTrue(player.hitpoints == PLAYER_HP) { "he attacked in his sleep; ${state(boss)}" }
        }

    @Test
    fun GameTestState.`poking him after the dragon slayer quest wakes him at full health`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            finishDs2(deps)
            poke(boss)
            advanceUntil({ boss.visType.internalName == AWAKE }, timeoutTicks = 20) { "he never woke; ${state(boss)}" }
            assertTrue(boss.hitpoints == boss.baseHitpointsLvl) { "hp ${boss.hitpoints}/${boss.baseHitpointsLvl}" }
        }

    @Test
    fun GameTestState.`awake he fights with his wiki levels and bonuses`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            // Combat reads the visible form's params and the npc's copied levels.
            val type = boss.visType
            val actual =
                mapOf(
                    "size" to type.size,
                    "attack" to boss.baseAttackLvl,
                    "strength" to boss.baseStrengthLvl,
                    "defence" to boss.baseDefenceLvl,
                    "magic" to boss.baseMagicLvl,
                    "ranged" to boss.baseRangedLvl,
                    "hitpoints" to boss.baseHitpointsLvl,
                    "speed" to type.param(params.attackrate),
                    "attack bonus" to type.param(params.attack_melee),
                    "magic attack" to type.param(params.attack_magic),
                    "ranged attack" to type.param(params.attack_ranged),
                    "stab defence" to type.param(params.defence_stab),
                    "slash defence" to type.param(params.defence_slash),
                    "crush defence" to type.param(params.defence_crush),
                    "magic defence" to type.param(params.defence_magic),
                    "light defence" to type.param(params.defence_light),
                    "standard defence" to type.param(params.defence_standard),
                    "heavy defence" to type.param(params.defence_heavy),
                    "weakness percent" to type.param(params.elemental_weakness_percent),
                    "weakness type" to type.paramOrNull(params.elemental_weakness_type),
                )
            val wiki =
                mapOf(
                    "size" to 7,
                    "attack" to 560,
                    "strength" to 308,
                    "defence" to 214,
                    "magic" to 150,
                    "ranged" to 308,
                    "hitpoints" to 750,
                    "speed" to 5,
                    "attack bonus" to 16,
                    "magic attack" to 150,
                    "ranged attack" to 78,
                    "stab defence" to 26,
                    "slash defence" to 108,
                    "crush defence" to 108,
                    "magic defence" to 240,
                    "light defence" to 26,
                    "standard defence" to 26,
                    "heavy defence" to 26,
                    "weakness percent" to 40,
                    "weakness type" to constants.elemental_weakness_fire,
                )
            assertTrue(actual == wiki) { "differs from the Wiki: ${actual.filter { (k, v) -> wiki[k] != v }}" }
            assertTrue(type.paramOrNull(params.npc_attack_type).isType(categories.attacktype_slash)) { "his melee is not slash" }
        }

    @Test
    fun GameTestState.`he sleeps again at once when he dies and can be woken again`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            finishDs2(deps)
            poke(boss)
            advanceUntil({ boss.visType.internalName == AWAKE }, timeoutTicks = 20) { "he never woke; ${state(boss)}" }
            // A permanent spawn, as the map's: a test spawn is deleted on death instead.
            boss.respawns = true
            val seqs = ArrayList<Int>()
            boss.infoProtocol = SeqNpcInfo(seqs)
            boss.heroPoints(player, boss.baseHitpointsLvl)
            boss.queueHit(player, 1, HitType.Typeless, boss.baseHitpointsLvl)
            advanceUntil({ boss.visType.internalName == SLEEPING }, timeoutTicks = 40) { "he never slept again; ${state(boss)}" }
            // The death anim is read from the spawn type (the sleeping form), not from the awake one.
            assertTrue(DEATH_SEQ in seqs && HUMAN_DEATH_SEQ !in seqs) { "he died with the wrong anim; played $seqs" }
            advance(ticks = 2)
            assertTrue(boss.isSlotAssigned && boss.isVisible) { "he is gone from the world after his death; ${state(boss)}" }
            assertTrue(boss.hitpoints == boss.baseHitpointsLvl) { "asleep at ${boss.hitpoints}/${boss.baseHitpointsLvl} hp" }
            poke(boss)
            advanceUntil({ boss.visType.internalName == AWAKE }, timeoutTicks = 20) { "he could not be woken again; ${state(boss)}" }
            assertTrue(boss.hitpoints == boss.baseHitpointsLvl) { "hp ${boss.hitpoints}/${boss.baseHitpointsLvl}" }
        }

    @Test
    fun GameTestState.`no dragonfire comes between his sixth attack and the special`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            var breaths = 0
            // A breath is 1 in 3 per attack: 15 specials without one by luck is under 0.3%.
            repeat(DUE_ROUNDS) { round ->
                waitFor({ VorkathFight.phase(boss) == "none" }, SPECIAL_TICKS * 2) { "round $round: the last special never ended; ${state(boss)}" }
                VorkathFight.arm(boss, acid = true)
                repeat(SPECIAL_TICKS) {
                    if (VorkathFight.phase(boss) != "none") return@repeat
                    player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                    advance(ticks = 1)
                    if (runCatching { assertMessageSent(BURNT) }.isSuccess || runCatching { assertMessageSent(RESISTED) }.isSuccess) breaths++
                }
                assertTrue(VorkathFight.phase(boss) == "acid") { "round $round: no special; ${state(boss)}" }
            }
            assertTrue(breaths == 0) { "$breaths dragonfires while a special was due; ${state(boss)}" }
        }

    @Test
    fun GameTestState.`he makes six standard attacks, then a special, and the specials alternate`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp()
            finishDs2(deps)
            val seqs = ArrayList<Int>()
            boss.infoProtocol = SeqNpcInfo(seqs) // before the Poke: he may attack on the tick he wakes
            poke(boss)
            advanceUntil({ boss.visType.internalName == AWAKE }, timeoutTicks = 20) { "he never woke; ${state(boss)}" }
            val specials = ArrayList<String>()
            val attacks = ArrayList<Int>()
            repeat(CYCLES) {
                // Nothing is armed: he reaches each special by his own count.
                var left = CYCLE_TICKS
                while (VorkathFight.phase(boss) == "none" && left-- > 0) cycleTick()
                specials += VorkathFight.phase(boss)
                attacks += seqs.count { it in ATTACK_SEQS }
                left = CYCLE_TICKS
                while (VorkathFight.phase(boss) != "none" && left-- > 0) {
                    seqs.clear()
                    cycleTick()
                }
            }
            assertTrue(attacks.all { it == 6 }) { "standard attacks before each special: $attacks ($specials); ${state(boss)}" }
            assertTrue(specials.toSet() == setOf("zombie", "acid") && specials.zipWithNext().all { (a, b) -> a != b }) {
                "the specials do not alternate: $specials; ${state(boss)}"
            }
        }

    @Test
    fun GameTestState.`the zombified spawn makes him immune until it dies`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            VorkathFight.arm(boss, acid = false)
            waitFor({ VorkathFight.spawn(boss) != null }, SPECIAL_TICKS) { "no zombie phase; ${state(boss)}" }
            val spawn = VorkathFight.spawn(boss) ?: error("no spawn; ${state(boss)}")
            val hp = boss.hitpoints
            val blocked = boss.queueHit(player, 1, HitType.Melee, HIT, deps.hits)
            assertTrue(blocked.damage == 0) { "a $HIT hit through the spawn's immunity dealt ${blocked.damage}" }
            settle(3)
            assertTrue(boss.hitpoints == hp) { "hit through the spawn's immunity ($hp -> ${boss.hitpoints})" }
            spawn.queueHit(player, 1, HitType.Melee, spawn.hitpoints)
            waitFor({ VorkathFight.phase(boss) == "none" }, SPECIAL_TICKS) { "the phase never ended; ${state(boss)}" }
            val after = boss.hitpoints
            boss.queueHit(player, 1, HitType.Melee, HIT)
            settle(3)
            assertTrue(boss.hitpoints == after - HIT) { "no damage after the spawn died ($after -> ${boss.hitpoints})" }
        }

    @Test
    fun GameTestState.`left alone the spawn walks to the frozen player and explodes for 60`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            // The spawn lands on a random tile ten away, so several rounds.
            val rounds = List(SPAWN_ROUNDS) { spawnRound(boss, hurt = 0) }
            assertTrue(rounds.all { it.damage == 60 && it.ticks <= ARRIVAL_TICKS }) {
                "not 60 damage within $ARRIVAL_TICKS ticks every time: $rounds; ${state(boss)}"
            }
            assertTrue(rounds.all { it.landed == 10 }) { "not ten tiles from the player (Wiki): $rounds" }
            assertTrue(!player.isFrozen()) { "still frozen after the explosion; ${state(boss)}" }
            val hit = boss.queueHit(player, 1, HitType.Melee, HIT, deps.hits)
            assertTrue(hit.damage == HIT) { "still immune after the explosion: a $HIT hit dealt ${hit.damage}; ${state(boss)}" }
        }

    @Test
    fun GameTestState.`a hurt spawn keeps coming and explodes for less`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            // Half of its 38 health gone: half of the 60.
            val rounds = List(SPAWN_ROUNDS) { spawnRound(boss, hurt = 19) }
            assertTrue(rounds.all { it.damage == 30 && it.ticks <= ARRIVAL_TICKS }) {
                "not 30 damage within $ARRIVAL_TICKS ticks every time: $rounds; ${state(boss)}"
            }
        }

    @Test
    fun GameTestState.`the spawn never lands where a wall keeps it from the player`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            // A wall like the crater's rim, six tiles east, with open ground behind it.
            val wall = (-WALL_HALF..WALL_HALF).map { player.coords.translate(WALL_AT, it) }
            for (c in wall) deps.collision.add(c.x, c.z, c.level, CollisionFlag.BLOCK_WALK)
            val rounds =
                try {
                    List(SPAWN_ROUNDS * 2) { spawnRound(boss, hurt = 0) }
                } finally {
                    // Test worlds share one collision map.
                    for (c in wall) deps.collision[c.x, c.z, c.level] = deps.collision[c.x, c.z, c.level] and CollisionFlag.BLOCK_WALK.inv()
                }
            assertTrue(rounds.all { it.damage == 60 && it.ticks <= ARRIVAL_TICKS }) {
                "a spawn never arrived: ${rounds.filter { it.damage != 60 || it.ticks > ARRIVAL_TICKS }}; ${state(boss)}"
            }
        }

    @Test
    fun GameTestState.`auto-retaliate does not pull the player back to him while the spawn walks`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, script("PlayerRetaliateScript")) { deps ->
            val boss = quietZombiePhase(wake(deps))
            player.clearPendingAction()
            repeat(QUIET_TICKS) { tick ->
                cycleTick()
                assertTrue(player.interaction == null) { "tick $tick: turned back to ${player.interaction}; ${state(boss)}" }
            }
        }

    @Test
    fun GameTestState.`an interface opened while the spawn walks stays open`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, script("PlayerRetaliateScript")) { deps ->
            val boss = quietZombiePhase(wake(deps))
            player.ifOpenMain(interfaces.bank_main)
            repeat(QUIET_TICKS) { tick ->
                cycleTick()
                assertTrue(player.ui.containsModal(interfaces.bank_main)) { "tick $tick: closed; ${state(boss)}" }
            }
        }

    @Test
    fun GameTestState.`the spawn cannot be frozen and drops nothing`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            VorkathFight.arm(boss, acid = false)
            waitFor({ VorkathFight.spawn(boss) != null }, SPECIAL_TICKS) { "no zombie phase; ${state(boss)}" }
            val spawn = VorkathFight.spawn(boss) ?: error("no spawn; ${state(boss)}")
            assertTrue(!spawn.freeze(FREEZE_TICKS)) { "the spawn was frozen" }
            val at = spawn.coords
            spawn.heroPoints(player, spawn.baseHitpointsLvl)
            spawn.queueHit(player, 1, HitType.Melee, spawn.hitpoints)
            waitFor({ VorkathFight.phase(boss) == "none" }, SPECIAL_TICKS) { "the phase never ended; ${state(boss)}" }
            settle(LOOT_TICKS)
            val loot = lootAround(at)
            assertTrue(loot.isEmpty()) { "the spawn dropped $loot" }
        }

    @Test
    fun GameTestState.`his standard attacks keep the wiki max hits and he bites only next to him`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            val seen = HashMap<String, MutableSet<Int>>()
            val before = CombatHooks.listener
            CombatHooks.listener = MaxHits(boss, seen)
            try {
                repeat(STYLE_TICKS) { cycleTick() }
                val near = seen.mapValues { it.value.toSet() }
                assertTrue(near == mapOf("melee" to setOf(32), "magic" to setOf(30), "ranged" to setOf(32))) { "next to him: $near; ${state(boss)}" }
                player.placeAt(SPOT.translate(POOL_FAR, 0))
                player.freeze(STYLE_TICKS * 2)
                cycleTick()
                seen.clear()
                repeat(STYLE_TICKS) { cycleTick() }
                assertTrue(seen.keys == setOf("magic", "ranged")) { "from afar: $seen; ${state(boss)}" }
            } finally {
                CombatHooks.listener = before
            }
        }

    @Test
    fun GameTestState.`standing in the acid heals him by up to 10 a tick`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            boss.hitpoints = boss.baseHitpointsLvl / 2
            VorkathFight.arm(boss, acid = true)
            waitFor({ VorkathFight.phase(boss) == "acid" }, SPECIAL_TICKS) { "no acid phase; ${state(boss)}" }
            val heals = ArrayList<Int>()
            while (VorkathFight.phase(boss) == "acid" && heals.size < CYCLE_TICKS) {
                val hp = boss.hitpoints
                cycleTick()
                heals += boss.hitpoints - hp
            }
            assertTrue(heals.all { it in 0..ACID_MAX } && heals.sum() > 0) { "healed $heals; ${state(boss)}" }
        }

    @Test
    fun GameTestState.`protection prayers do not stop the bomb or the rapid fireballs`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            val bomb = bombDamage(boss, shift = 0, prayers = true)
            assertTrue(bomb in BOMB_MIN..BOMB_MAX) { "the bomb dealt $bomb through protection; ${state(boss)}" }
            boss.actionDelay = 0
            VorkathFight.arm(boss, acid = true)
            waitFor({ VorkathFight.phase(boss) == "acid" }, SPECIAL_TICKS) { "no acid phase; ${state(boss)}" }
            var biggest = 0
            repeat(RAPID_WATCH) {
                protect()
                cycleTick()
                biggest = maxOf(biggest, BOMB_HP - player.hitpoints)
            }
            assertTrue(biggest in RAPID_MIN..RAPID_MAX + ACID_MAX) { "biggest fireball through protection $biggest; ${state(boss)}" }
        }

    @Test
    fun GameTestState.`his venom works through full dragonfire protection`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            val antifire = deps.varbits.values.first { it.internalName == "super_antifire_potion" }
            repeat(BREATH_TICKS) {
                if (player.isVenomed) return@repeat
                protect()
                VarPlayerIntMapSetter.set(player, antifire, 1)
                cycleTick()
            }
            assertTrue(player.isVenomed) { "never envenomed in $BREATH_TICKS ticks; ${state(boss)}" }
        }

    @Test
    fun GameTestState.`the first special is sometimes the spawn and sometimes the acid`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            boss.respawns = true
            val first = ArrayList<String>()
            repeat(WAKES) {
                var left = CYCLE_TICKS
                while (VorkathFight.phase(boss) == "none" && left-- > 0) cycleTick()
                first += VorkathFight.phase(boss)
                boss.heroPoints(player, boss.baseHitpointsLvl)
                boss.queueHit(player, 1, HitType.Typeless, boss.baseHitpointsLvl)
                waitFor({ boss.visType.internalName == SLEEPING }, SPECIAL_TICKS) { "he never slept again; ${state(boss)}" }
                settle(3)
                poke(boss)
                waitFor({ boss.visType.internalName == AWAKE }, SPECIAL_TICKS) { "he never woke; ${state(boss)}" }
            }
            assertTrue(first.toSet() == setOf("zombie", "acid")) { "first specials: $first" }
        }

    @Test
    fun GameTestState.`a special ends cleanly when the player gets away`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            val home = player.coords
            val away = home.translate(AWAY, 0)
            allocZoneCollision(away)
            for (acid in listOf(false, true)) {
                VorkathFight.arm(boss, acid)
                waitFor({ VorkathFight.phase(boss) != "none" }, SPECIAL_TICKS) { "no special; ${state(boss)}" }
                settle(2)
                val spawn = VorkathFight.spawn(boss)
                val pools = VorkathFight.acidTiles(boss)
                assertTrue((spawn != null) != acid && pools.isNotEmpty() == acid) { "precondition: acid=$acid, spawn=$spawn, ${pools.size} pools" }
                player.placeAt(away)
                settle(3)
                assertTrue(VorkathFight.phase(boss) == "none") { "acid=$acid: the special went on; ${state(boss)}" }
                assertTrue(!player.isFrozen()) { "acid=$acid: still frozen; ${state(boss)}" }
                assertTrue(spawn?.isSlotAssigned != true) { "the spawn is still there" }
                assertTrue(pools.none { c -> deps.locs.findAll(c).any { it.id == ACID_LOC } }) { "acid pools are still there" }
                player.placeAt(home)
                player.opNpc2(boss)
                settle(3)
            }
        }

    @Test
    fun GameTestState.`he goes back to sleep at full health when the player leaves the crater`() =
        runInjectedGameTest(Deps::class, FightModule, BossArenaScript::class, *SCRIPTS) { deps ->
            val boss = setUp(CRATER.translate(9, 0), CRATER)
            finishDs2(deps)
            poke(boss)
            advanceUntil({ boss.visType.internalName == AWAKE }, timeoutTicks = 20) { "he never woke; ${state(boss)}" }
            boss.hitpoints = boss.baseHitpointsLvl / 2
            val forms = ArrayList<String>()
            boss.infoProtocol =
                object : NpcInfoProtocol by ObservedNpcInfo {
                    override fun setTransmog(type: Int) {
                        forms += "to $type by ${Throwable().stackTrace.drop(1).take(8).map { it.className.substringAfterLast('.') + "." + it.methodName }}"
                    }

                    override fun resetTransmog(originalType: Int) {
                        forms += "back to $originalType"
                    }
                }
            val arenas = Class.forName("org.rsmod.content.bosses.toolkit.BossArenas")
            val hooks = arenas.getDeclaredField("resetHooks").also { it.isAccessible = true }
            fun hookCounts() = (hooks.get(null) as Map<*, *>).mapValues { (it.value as List<*>).size }
            val specs = arenas.getDeclaredField("specs").also { it.isAccessible = true }
            forms += "hooks ${hookCounts()}, ${(specs.get(null) as List<*>).size} arenas"
            player.placeAt(SPOT)
            val trace = List(LEAVE_TICKS) {
                settle(1)
                "${boss.visType.internalName} ${boss.hitpoints}/${boss.baseHitpointsLvl} ${VorkathFight.phase(boss)} player=${player.coords} doing=${player.interaction?.javaClass?.simpleName} hooks=${hookCounts()["vorkath"]} forms=$forms"
            }
            assertTrue(boss.visType.internalName == SLEEPING) { "still awake after the player left: $trace; ${state(boss)}" }
            assertTrue(boss.hitpoints == boss.baseHitpointsLvl) { "asleep at ${boss.hitpoints}/${boss.baseHitpointsLvl} hp" }
        }

    @Test
    fun GameTestState.`a kill drops two superior dragon bones and two blue dragonhides`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            boss.respawns = true
            val at = boss.coords
            boss.heroPoints(player, boss.baseHitpointsLvl)
            boss.queueHit(player, 1, HitType.Typeless, boss.baseHitpointsLvl)
            waitFor({ boss.visType.internalName == SLEEPING }, SPECIAL_TICKS) { "he never slept again; ${state(boss)}" }
            settle(LOOT_TICKS)
            val loot = lootAround(at)
            assertTrue(loot["dragon_bones_superior"] == 2) { "no two superior dragon bones in $loot" }
            assertTrue((loot["dragonhide_blue"] ?: 0) >= 2) { "no two blue dragonhides in $loot" } // the main table has more
        }

    @Test
    fun GameTestState.`his freeze ends when he dies during the zombie phase`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            boss.respawns = true
            VorkathFight.arm(boss, acid = false)
            waitFor({ VorkathFight.spawn(boss) != null }, SPECIAL_TICKS) { "no zombie phase; ${state(boss)}" }
            assertTrue(player.isFrozen()) { "precondition: not frozen; ${state(boss)}" }
            val spawn = VorkathFight.spawn(boss)
            boss.heroPoints(player, boss.baseHitpointsLvl)
            boss.queueHit(player, 1, HitType.Typeless, boss.hitpoints)
            waitFor({ boss.visType.internalName == SLEEPING }, SPECIAL_TICKS) { "he never slept again; ${state(boss)}" }
            settle(3)
            assertTrue(!player.isFrozen()) { "still frozen after his death; ${state(boss)}" }
            assertTrue(spawn?.isSlotAssigned != true) { "his spawn outlived him" }
        }

    @Test
    fun GameTestState.`the acid phase throws pools onto his target and halves the damage he takes`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            // The hit's own damage (the returned Hit), not an hp delta: acid underfoot heals him.
            val control = boss.queueHit(player, 1, HitType.Melee, BIG_HIT, deps.hits)
            assertTrue(control.damage == BIG_HIT) { "a $BIG_HIT hit outside a phase dealt ${control.damage}" }
            settle(3)
            // Four tiles east, frozen there: outside the pools' random area (8 from his centre) yet
            // inside his attack range of 10, so a pool here is the "on the target" rule.
            player.placeAt(SPOT.translate(POOL_FAR, 0)) // absolute: he has already walked the player toward the boss (run 49291114625: x 6401, not 6404)
            player.freeze(FREEZE_TICKS)
            VorkathFight.arm(boss, acid = true)
            waitFor({ VorkathFight.acidTiles(boss).isNotEmpty() }, SPECIAL_TICKS) { "no acid pools; ${state(boss)}" }
            val pools = VorkathFight.acidTiles(boss)
            val centre = boss.coords.translate(boss.type.size / 2, boss.type.size / 2)
            assertTrue(player.coords.chebyshevDistance(centre) > POOL_AREA) {
                "precondition: the player at ${player.coords} is inside the pool area (centre $centre, radius $POOL_AREA); pools ${pools.sortedBy { it.x * 100000 + it.z }}"
            }
            assertTrue(pools.size > 1) { "pools: ${pools.size}" }
            assertTrue(player.coords in pools) { "no pool on the player's tile ${player.coords}" }
            // The pool's loc lists no shapes: the client draws such a loc only as a centrepiece.
            val drawn = pools.filter { c -> deps.locs.findAll(c).any { it.id == ACID_LOC && it.shape == LocShape.CentrepieceStraight } }
            assertTrue(drawn.size == pools.size) { "only ${drawn.size} of ${pools.size} pools have a drawable loc" }
            val hit = boss.queueHit(player, 1, HitType.Melee, BIG_HIT, deps.hits)
            assertTrue(hit.damage == BIG_HIT / 2) { "a $BIG_HIT hit in the acid phase dealt ${hit.damage}, not ${BIG_HIT / 2}" }
            waitFor({ VorkathFight.phase(boss) == "none" }, SPECIAL_TICKS) { "the acid phase never ended; ${state(boss)}" }
            val left = pools.count { c -> deps.locs.findAll(c).any { it.id == ACID_LOC } }
            assertTrue(left == 0) { "$left harmless pools still lie there after the phase" }
        }

    @Test
    fun GameTestState.`the acid phase fires rapid fireballs at the player's tile`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            VorkathFight.arm(boss, acid = true)
            waitFor({ VorkathFight.phase(boss) == "acid" }, SPECIAL_TICKS) { "no acid phase; ${state(boss)}" }
            var biggest = 0
            repeat(RAPID_WATCH) {
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                val before = player.hitpoints
                advance(ticks = 1)
                biggest = maxOf(biggest, before - player.hitpoints)
            }
            // Wiki: 25-41 per fireball (acid underfoot adds up to 10 on top).
            assertTrue(biggest >= RAPID_MIN) { "biggest one-tick drop $biggest; ${state(boss)}" }
            assertTrue(biggest <= RAPID_MAX + ACID_MAX) { "one-tick drop $biggest is over 41 + 10; ${state(boss)}" }
        }

    @Test
    fun GameTestState.`rapid fireballs miss a player who keeps moving`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            VorkathFight.arm(boss, acid = true)
            waitFor({ VorkathFight.phase(boss) == "acid" }, SPECIAL_TICKS) { "no acid phase; ${state(boss)}" }
            var biggest = 0
            repeat(RAPID_WATCH) { i ->
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                // Alternate between two tiles outside the pool area: each fireball aims where he stood.
                player.placeAt(SPOT.translate(POOL_FAR + 1 + i % 2, 0))
                val before = player.hitpoints
                advance(ticks = 1)
                biggest = maxOf(biggest, before - player.hitpoints)
            }
            assertTrue(biggest < RAPID_MIN) { "a fireball hit a moving player for $biggest; ${state(boss)}" }
        }

    @Test
    fun GameTestState.`the bomb hits the tile he aimed at for 80 to 120`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            val dealt = bombDamage(boss, shift = 0)
            assertTrue(dealt in BOMB_MIN..BOMB_MAX) { "the bomb dealt $dealt on its own tile, not $BOMB_MIN-$BOMB_MAX; ${state(boss)}" }
        }

    @Test
    fun GameTestState.`the bomb deals half one tile away, where he aimed and not where the player went`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            val dealt = bombDamage(boss, shift = 1)
            assertTrue(dealt in BOMB_MIN / 2..BOMB_MAX / 2) { "the bomb dealt $dealt one tile away, not ${BOMB_MIN / 2}-${BOMB_MAX / 2}; ${state(boss)}" }
        }

    @Test
    fun GameTestState.`his dragonfire burns a player who loses the accuracy roll`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            // An unprotected level-1-defence player loses nearly every roll against his 308 magic, so
            // the "horribly burnt" column (up to 80) must far outnumber the "resist" column (up to 50).
            var burnt = 0
            var resisted = 0
            repeat(BREATH_TICKS) {
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
                if (runCatching { assertMessageSent(BURNT) }.isSuccess) burnt++
                if (runCatching { assertMessageSent(RESISTED) }.isSuccess) resisted++
            }
            assertTrue(burnt >= MIN_BREATHS) { "only $burnt burnt breaths (and $resisted resisted) in $BREATH_TICKS ticks; ${state(boss)}" }
            assertTrue(burnt > resisted * 3) { "burnt $burnt, resisted $resisted: the accuracy roll is read backwards; ${state(boss)}" }
        }

    @Test
    fun GameTestState.`one of his dragonfires envenoms`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            waitFor({ player.isVenomed }, BREATH_TICKS) { "never envenomed in $BREATH_TICKS ticks; ${state(boss)}" }
        }

    @Test
    fun GameTestState.`one of his dragonfires disables prayers`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = wake(deps)
            var disabled = false
            repeat(BREATH_TICKS) {
                if (disabled) return@repeat
                VarPlayerIntMapSetter.set(player, varbits.enabled_prayers, 1)
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
                if (player.vars[varbits.enabled_prayers] == 0) disabled = true
            }
            assertTrue(disabled) { "prayers never disabled in $BREATH_TICKS ticks; ${state(boss)}" }
        }

    /**
     * Fires one bomb at the player's tile, moves the player [shift] tiles east before it lands, and
     * returns the biggest one-tick drop while it lands. His other attacks are held off.
     */
    private fun GameTestScope.bombDamage(boss: Npc, shift: Int, prayers: Boolean = false): Int {
        // Boosted above his base level (base caps at 99): a full bomb would kill a 99-hp player.
        VorkathFight.armBomb(boss)
        repeat(BREATH_TICKS) {
            if (VorkathFight.bombs(boss) > 0) return@repeat
            player.setCurrentLevel(stats.hitpoints, BOMB_HP)
            advance(ticks = 1)
        }
        check(VorkathFight.bombs(boss) > 0) { "he never fired the bomb; ${state(boss)}" }
        boss.actionDelay = mapClock.cycle + BOMB_QUIET
        player.placeAt(player.coords.translate(shift, 0))
        var biggest = 0
        repeat(BOMB_WATCH) {
            if (prayers) protect()
            player.setCurrentLevel(stats.hitpoints, BOMB_HP)
            advance(ticks = 1)
            biggest = maxOf(biggest, BOMB_HP - player.hitpoints)
        }
        return biggest
    }

    /** A woken Vorkath fighting the player, who is topped up. */
    private fun GameTestScope.wake(deps: Deps): Npc {
        val boss = setUp()
        finishDs2(deps)
        poke(boss)
        advanceUntil({ boss.visType.internalName == AWAKE }, timeoutTicks = 20) { "he never woke; ${state(boss)}" }
        return boss
    }

    /** Both protection prayers that could cover his fires, on for this tick. */
    private fun GameTestScope.protect() {
        VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
        VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
    }

    /** A zombie phase whose spawn is held where it landed, once his earlier hits have all landed. */
    private fun GameTestScope.quietZombiePhase(boss: Npc): Npc {
        VorkathFight.arm(boss, acid = false)
        waitFor({ VorkathFight.spawn(boss) != null }, SPECIAL_TICKS) { "no zombie phase; ${state(boss)}" }
        val spawn = VorkathFight.spawn(boss) ?: error("no spawn; ${state(boss)}")
        spawn.resetMode()
        settle(SETTLE_TICKS)
        player.cureVenom()
        assertTrue(VorkathFight.phase(boss) == "zombie") { "precondition: the phase is over; ${state(boss)}" }
        return boss
    }

    /** Objs on the ground around [at], by name (notes count as the item). */
    private fun GameTestScope.lootAround(at: CoordGrid): Map<String, Int> {
        val loot = HashMap<String, Int>()
        for (dx in -LOOT_REACH..LOOT_REACH) for (dz in -LOOT_REACH..LOOT_REACH) {
            for (obj in objRepo.findAll(at.translate(dx, dz))) {
                val name = objTypes[obj].internalName?.removePrefix("cert_") ?: continue
                loot.merge(name, obj.count, Int::plus)
            }
        }
        return loot
    }

    /** His max hits by style, as each attack rolls them. */
    private class MaxHits(private val boss: Npc, private val seen: MutableMap<String, MutableSet<Int>>) : CombatListener {
        override fun maxHit(source: PathingEntity, target: PathingEntity, style: String, max: Int) {
            if (source === boss) seen.getOrPut(style) { HashSet() } += max
        }

        override fun hitQueued(target: PathingEntity, hit: Hit, delay: Int) = Unit

        override fun accuracy(source: PathingEntity, target: PathingEntity, style: String, success: Boolean) = Unit

        override fun attackDelay(player: Player, cycles: Int) = Unit

        override fun special(source: PathingEntity, name: String, trigger: Map<String, Any?>) = Unit
    }

    /**
     * One zombie phase: where the spawn landed (and how far from the player) and ended, how long it
     * took, and the damage as the phase ended (his own earlier hits land well before that).
     */
    private data class SpawnRound(val from: String, val landed: Int, val to: String, val ticks: Int, val damage: Int)

    private fun GameTestScope.spawnRound(boss: Npc, hurt: Int): SpawnRound {
        VorkathFight.arm(boss, acid = false)
        var left = SPECIAL_TICKS
        while (VorkathFight.spawn(boss) == null && left-- > 0) cycleTick()
        val spawn = VorkathFight.spawn(boss) ?: error("no zombie phase; ${state(boss)}")
        spawn.infoProtocol = ObservedNpcInfo
        val from = offset(spawn)
        val landed = spawn.spawnCoords.chebyshevDistance(player.coords)
        if (hurt > 0) {
            // As a player's attack does: the hit, and the spawn's own reaction to it.
            spawn.queueCombatRetaliate(player)
            spawn.queueHit(player, 1, HitType.Melee, hurt)
        }
        var ticks = 0
        var damage = 0
        var to = from
        while (VorkathFight.phase(boss) == "zombie" && ticks < CYCLE_TICKS) {
            // Hold his own next attack off while the spawn is about to explode.
            if (spawn.coords.chebyshevDistance(player.coords) <= 3) boss.actionDelay = mapClock.cycle + 4
            player.cureVenom()
            cycleTick()
            ticks++
            if (spawn.isSlotAssigned) to = offset(spawn)
            damage = BOMB_HP - player.hitpoints
        }
        cycleTick()
        damage = maxOf(damage, BOMB_HP - player.hitpoints)
        return SpawnRound(from, landed, to, ticks, damage)
    }

    private fun GameTestScope.offset(npc: Npc): String = "${npc.coords.x - player.coords.x},${npc.coords.z - player.coords.z}"

    /** One tick with the player above a full bomb's damage. */
    private fun GameTestScope.cycleTick() {
        player.setCurrentLevel(stats.hitpoints, BOMB_HP)
        advance(ticks = 1)
    }

    private fun GameTestScope.settle(ticks: Int) {
        repeat(ticks) {
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            advance(ticks = 1)
        }
    }

    /** Waits up to [ticks] ticks for [done], topping the player up each tick. */
    private fun GameTestScope.waitFor(done: () -> Boolean, ticks: Int, why: () -> String) {
        repeat(ticks) {
            if (done()) return
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            advance(ticks = 1)
        }
        if (!done()) error(why())
    }

    private fun GameTestScope.finishDs2(deps: Deps) {
        val quest = deps.varbits.values.first { it.internalName == "ds2" }
        VarPlayerIntMapSetter.set(player, quest, DS2_COMPLETE)
    }

    /** The sleeping Vorkath's one op, whichever slot the cache puts it in. */
    private fun GameTestScope.poke(boss: Npc) {
        when (boss.type.op.indexOfFirst { !it.isNullOrBlank() } + 1) {
            1 -> player.opNpc1(boss)
            2 -> player.opNpc2(boss)
            3 -> player.opNpc3(boss)
            4 -> player.opNpc4(boss)
            5 -> player.opNpc5(boss)
            else -> error("vorkath_sleeping has no op")
        }
    }

    /** The player at [spot] and him asleep at [bossAt], or just west of the player. */
    private fun GameTestScope.setUp(spot: CoordGrid = SPOT, bossAt: CoordGrid? = null): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(spot.translate(dx, dz))
        player.placeAt(spot)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = 10)
        val type = npcTypes.values.first { it.internalName == SLEEPING }
        val boss = spawnNpc(bossAt ?: player.coords.translate(-type.size - GAP, 0), type)
        boss.infoProtocol = ObservedNpcInfo
        return boss
    }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}; boss ${boss.visType.internalName} hp=${boss.hitpoints} at ${boss.coords}"

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    /** Records every anim he plays. */
    private class SeqNpcInfo(private val seqs: MutableList<Int>) : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true

        override fun setSequence(seq: Int, delay: Int) {
            seqs += seq
        }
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
        val SPOT = CoordGrid(6400, 6400)
        const val SLEEPING = "vorkath_sleeping"
        const val AWAKE = "vorkath"
        const val DS2_COMPLETE = 215

        /** Cache ids: Vorkath's death seq, the default human_death, the acid pool loc. */
        const val DEATH_SEQ = 7949
        const val HUMAN_DEATH_SEQ = 836
        const val ACID_LOC = 32000

        /** His melee, ranged (also breath and bomb) and magic seqs: one per standard attack. */
        val ATTACK_SEQS = setOf(7951, 7952, 7960)
        const val CYCLES = 4
        const val SPAWN_ROUNDS = 8
        const val WALL_AT = 6
        const val WALL_HALF = 20
        const val QUIET_TICKS = 6
        const val SETTLE_TICKS = 5
        const val STYLE_TICKS = 400
        const val WAKES = 10
        const val AWAY = 40
        const val LEAVE_TICKS = 10
        const val LOOT_TICKS = 4
        const val LOOT_REACH = 8
        /** His spawn tile in the real crater (spawns.toml). */
        val CRATER = CoordGrid(2269, 4062)
        /** Ten tiles at one a tick, with some room to walk round him; well before the 80-tick limit. */
        const val ARRIVAL_TICKS = 30
        const val CYCLE_TICKS = 120
        const val PLAYER_HP = 99
        const val GAP = 3
        const val HIT = 20
        const val BIG_HIT = 100
        const val POOL_FAR = 4
        const val POOL_AREA = 8
        const val BOMB_MIN = 80
        const val BOMB_MAX = 120
        const val BOMB_HP = 250
        const val BOMB_QUIET = 100
        const val BOMB_WATCH = 6
        const val MIN_BREATHS = 5
        const val BURNT = "You're horribly burnt by the dragon fire!"
        const val RESISTED = "You manage to resist some of the dragon fire!"
        const val FREEZE_TICKS = 200
        const val SPECIAL_TICKS = 60
        const val DUE_ROUNDS = 15
        const val RAPID_WATCH = 8
        const val RAPID_MIN = 25
        const val RAPID_MAX = 41
        const val ACID_MAX = 10
        const val BREATH_TICKS = 600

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
                VorkathScript::class,
            )
    }
}
