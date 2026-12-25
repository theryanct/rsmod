@file:OptIn(InternalApi::class)

package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.huntmodes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.hit.modifier.PlayerHitModifiers
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.corp.CorporealBeastScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossSoloScaleScript
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcHuntRules
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Corporeal Beast (specs/corporeal_beast.toml, corp/CorporealBeast.kt) with the real combat scripts and the boss
 * engine, in his room's coordinates on an empty test map:
 * - [stats.solo]: he spawns with 600 of the Wiki's 2,000 hitpoints, and his empty-room heals are halved.
 * - His draining spell lowers Magic or Prayer and heals him; his splitting spell hits the player standing on its tile.
 * - One player kills him: the Strategies' budget melee kit (a Zamorakian spear on stab, the corpbane rule's weapon, not
 *   best in slot), sharks and prayer potions, Protect from Magic on, no god mode. The kill's ticks and the food it took
 *   are printed as CORP-SOLO-KILL. Its flat map has no walls, and the potion's boost is held (it doesn't wear off).
 * - Every hit of his is a quarter of the Wiki's and capped at the player's hitpoints only after that: a player on 5
 *   hitpoints under him still dies to his stomp.
 * The test map loads no multiway areas: [setUp] marks his room's zones multi-combat as the live map does (multiway.json
 * "Corp cave", x 2960-2999, z 4240-4271), and waits past the fresh clock's 8 ticks of "in combat".
 */
@Execution(ExecutionMode.SAME_THREAD)
class CorporealBeastFightTest {
    class Deps @Inject constructor(val ai: AiPlayerInteractions, val index: AreaIndex, val npcs: NpcList)

    @Test
    fun GameTestState.`he spawns with 30 percent of the wiki's hitpoints, scaled for one player`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps, LOBBY)
            check(boss.baseHitpointsLvl == SOLO_HP && boss.hitpoints == SOLO_HP) {
                "hitpoints ${boss.hitpoints}/${boss.baseHitpointsLvl}, expected $SOLO_HP (30% of ${boss.type.hitpoints})"
            }
        }

    @Test
    fun GameTestState.`with nobody in his room he heals half of 75, then half of 85`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps, LOBBY)
            boss.hitpoints = HURT_HP
            // His timer started at spawn: wait for the next 7th tick, then measure two in a row.
            advanceUntil({ boss.hitpoints >= HURT_HP + 37 }, timeoutTicks = TIMER + 1) { "no empty-room heal: ${state(boss)}" }
            val first = boss.hitpoints - HURT_HP
            advance(ticks = TIMER)
            val second = boss.hitpoints - HURT_HP - first
            // The engine's own regeneration may add a hitpoint in a window.
            check(first in 37..38 && second in 42..43) { "heals $first then $second, expected 37 (75 / 2) then 42 (85 / 2)" }
        }

    @Test
    fun GameTestState.`his draining spell lowers magic or prayer and heals him`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps, AWAY)
            boss.hitpoints = HURT_HP
            BossSpecEngine.forceSpecial = "drain"
            BossSpecEngine.fired.clear()
            try {
                boss.opPlayer2(player, deps.ai)
                // A drain that lands lowers a stat and heals him in the same tick: half of what it took (after his
                // 25%), by heal_percent; at 2 or more taken that is at least 1. Read tick by tick, so the engine's
                // own regeneration in another tick doesn't count.
                var healedWithDrain = false
                var ticks = 0
                while (!healedWithDrain && ticks++ < DRAIN_TICKS) {
                    val levels = player.magicLvl + player.prayerLvl
                    val hp = boss.hitpoints
                    player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                    advance(ticks = 1)
                    healedWithDrain = player.magicLvl + player.prayerLvl < levels && boss.hitpoints > hp
                }
                check(healedWithDrain) { "no drain with a heal in $DRAIN_TICKS ticks; fired=${BossSpecEngine.fired}; ${state(boss)}" }
            } finally {
                BossSpecEngine.forceSpecial = null
            }
        }

    @Test
    fun GameTestState.`his splitting spell hits the player standing on its tile`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps, AWAY)
            BossSpecEngine.forceSpecial = "split"
            BossSpecEngine.fired.clear()
            try {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ "corporeal_beast:split" in BossSpecEngine.fired }, timeoutTicks = 20) { "no split; ${state(boss)}" }
                advanceUntil({ player.hitpoints < PLAYER_HP }, timeoutTicks = 60) {
                    player.placeAt(AWAY)
                    "the split never hit; fired=${BossSpecEngine.fired}; ${state(boss)}"
                }
            } finally {
                BossSpecEngine.forceSpecial = null
            }
        }

    /**
     * "It will fully heal after three minutes if no one has attacked it" (Strategies): with the player in his room (so no
     * empty-room heal), not hitting him, he is still hurt at 290 ticks and full by 300 and a few.
     */
    @Test
    fun GameTestState.`three minutes after his last hit he heals to full`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps, AWAY)
            boss.hitpoints = HURT_HP
            repeat(FULL_HEAL_TICKS - 10) {
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
            }
            check(boss.hitpoints < boss.baseHitpointsLvl) { "full before three minutes; ${state(boss)}" }
            var ticks = 0
            while (boss.hitpoints < boss.baseHitpointsLvl && ticks < 20) {
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
                ticks++
            }
            check(boss.hitpoints == boss.baseHitpointsLvl) { "not full 3 minutes after his last hit; ${state(boss)}" }
        }

    /**
     * The dark energy core (Wiki "Dark energy core"): below half his hitpoints his attack brings it. Its first jump
     * lands [CorporealBeastScript.flightTicks] after it (his clock: the new core has had no tick of its own), it is
     * shown a tick after landing, and only then does it steal life: never while it is hidden.
     */
    @Test
    fun GameTestState.`the core lands after its flight, is shown, and only then steals life`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps, AWAY)
            boss.hitpoints = CORE_HP
            val corp = checkNotNull(CorporealBeastScript.live)
            CorporealBeastScript.alwaysCore = true
            try {
                boss.opPlayer2(player, deps.ai)
                advanceUntil({ corp.coreOf(boss) != null }, timeoutTicks = 40) {
                    player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                    "no core below half; ${state(boss)}"
                }
                val core = checkNotNull(corp.coreOf(boss))
                val jumpedAt = boss.currentMapClock
                val flight = CorporealBeastScript.flightTicks(CorporealBeastScript.centreOf(boss.coords), player.coords)
                check(!core.isVisible) { "the core is in sight at its jump; ${state(boss)}" }
                var landedAt = -1
                var shownAt = -1
                var stoleAt = -1
                repeat(flight + LEECH_WAIT) {
                    if (stoleAt >= 0) return@repeat
                    // Keep the player in place and alive: the core lands on their tile.
                    player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                    advance(ticks = 1)
                    val now = boss.currentMapClock
                    if (landedAt < 0 && !corp.coreJumping(boss)) landedAt = now
                    if (shownAt < 0 && core.isVisible) shownAt = now
                    val stole = runCatching { assertMessageSent(LEECH_MESSAGE) }.isSuccess
                    check(!stole || core.isVisible) { "the core stole life while hidden at ${now - jumpedAt} ticks; ${state(boss)}" }
                    if (stole) stoleAt = now
                }
                check(landedAt == jumpedAt + flight) {
                    "jumped at $jumpedAt with a $flight-tick flight, landed at $landedAt; ${state(boss)}"
                }
                check(shownAt == landedAt + 1) { "landed at $landedAt, shown at $shownAt" }
                check(stoleAt > shownAt) { "shown at $shownAt, stole life at $stoleAt; core at ${core.coords}" }
            } finally {
                CorporealBeastScript.alwaysCore = false
            }
        }

    /**
     * The core has no attack of its own (Wiki "Dark energy core": attack style None; its damage is the leech). The
     * world's aggressive_npcs.tsv gives it a melee hunt (WikiAggression, not loaded here: the test sets that rule): it
     * still never hunts the player beside it. Observed like him (a Noop info protocol is skipped by the hunt).
     */
    @Test
    fun GameTestState.`the core never hunts, even with the world's melee hunt rule`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val coreType = npcTypes.values.first { it.internalName == CORE }.id
            NpcHuntRules.setHunt(coreType, huntmodes.constant_melee.id, CORE_HUNT_RANGE)
            try {
                watchCore(deps, attack = false)
            } finally {
                NpcHuntRules.clearHunt(coreType)
            }
        }

    /** Hit by the player, the core never fights back (its retaliation queue does nothing). */
    @Test
    fun GameTestState.`the core never fights back when hit`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps -> watchCore(deps, attack = true) }

    /**
     * A landed, shown core beside the player, watched [CORE_WATCH_TICKS] ticks: it never takes a player mode and deals
     * no melee hit. With [attack] the player attacks it, and their hits must land.
     */
    private fun GameTestScope.watchCore(deps: Deps, attack: Boolean) {
        val boss = setUp(deps, AWAY)
        boss.hitpoints = CORE_HP
        val corp = checkNotNull(CorporealBeastScript.live)
        for (stat in listOf(stats.attack, stats.strength)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        val hits = PlayerHitModifiers.snapshot()
        var meleeFromCore = 0
        CorporealBeastScript.alwaysCore = true
        try {
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ corp.coreOf(boss) != null }, timeoutTicks = 40) {
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                "no core below half; ${state(boss)}"
            }
            val core = checkNotNull(corp.coreOf(boss))
            core.infoProtocol = ObservedNpcInfo
            PlayerHitModifiers.register {
                if (isFromNpc && sourceSlot == core.slotId && type == HitType.Melee) meleeFromCore++
            }
            advanceUntil({ !corp.coreJumping(boss) && core.isVisible }, timeoutTicks = 12) {
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                "the core never landed in sight"
            }
            val full = core.hitpoints
            var hurt = false
            repeat(CORE_WATCH_TICKS) { t ->
                if (!core.isSlotAssigned || core.hitpoints <= 0) return@repeat
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                if (attack && t % REENGAGE == 0) player.opNpc2(core)
                advance(ticks = 1)
                hurt = hurt || core.hitpoints < full
                check(core.mode !in PLAYER_MODES) { "the core took ${core.mode} at t$t; ${state(boss)}" }
            }
            check(meleeFromCore == 0) { "the core dealt $meleeFromCore melee hit(s)" }
            if (attack) check(hurt) { "no hit of the player's landed on the core in $CORE_WATCH_TICKS ticks" }
        } finally {
            CorporealBeastScript.alwaysCore = false
            PlayerHitModifiers.restore(hits)
        }
    }

    /**
     * His share of a hit is taken of the whole hit and capped at the player's hitpoints after: his stomp (30-51,
     * through any prayer) is 7-12 after his 25%, so a player under him on [LOW_HP] dies at the next timer. Capped first,
     * it would be 5 x 25% = 1.
     */
    @Test
    fun GameTestState.`a player low on hitpoints under him dies to his stomp`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps, SPAWN)
            player.setCurrentLevel(stats.hitpoints, LOW_HP)
            advanceUntil({ player.hitpoints == 0 }, timeoutTicks = TIMER + 2) {
                "a player on $LOW_HP hitpoints lived through his stomp; ${state(boss)}"
            }
        }

    @Test
    fun GameTestState.`one player in ordinary good gear kills him with food and prayer`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps, BESIDE)
            val corp = checkNotNull(CorporealBeastScript.live)
            // 99s, a super combat potion's boost (5 + 15%: Wiki "Super combat potion").
            for (stat in listOf(stats.attack, stats.strength, stats.defence)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, BOOSTED)
            }
            player.setBaseLevel(stats.prayer, PRAYER)
            player.setCurrentLevel(stats.prayer, PRAYER)
            // The Strategies' budget melee kit: Zamorakian spear (two-handed: no shield), Bandos chestplate and tassets,
            // Neitiznot helm, fury, fire cape, Barrows gloves, dragon boots.
            player.worn[Wearpos.Hat.slot] = InvObj(obj("fris_kingly_helm"))
            player.worn[Wearpos.Front.slot] = InvObj(obj("enchanted_onyx_amulet"))
            player.worn[Wearpos.Back.slot] = InvObj(obj("tzhaar_cape_fire"))
            player.worn[Wearpos.Torso.slot] = InvObj(obj("bandos_chestplate"))
            player.worn[Wearpos.Legs.slot] = InvObj(obj("bandos_skirt"))
            player.worn[Wearpos.RightHand.slot] = InvObj(obj("zamorak_spear"))
            player.worn[Wearpos.Hands.slot] = InvObj(obj("hundred_gauntlets_level_10"))
            player.worn[Wearpos.Feet.slot] = InvObj(obj("dragon_boots"))
            var sharks = SHARKS
            var doses = DOSES
            var drainCounter = 0
            var ticks = 0
            var lowest = PLAYER_HP
            var coreSeen = false
            while (boss.isSlotAssigned && boss.hitpoints > 0) {
                check(ticks < KILL_TIMEOUT && player.hitpoints > 0) {
                    "no solo kill: ${if (player.hitpoints <= 0) "the player died" else "timed out"} after $ticks ticks, " +
                        "sharks ${SHARKS - sharks}/$SHARKS, prayer doses ${DOSES - doses}/$DOSES; ${state(boss)}"
                }
                // Protect from Magic (the Strategies: "always"): drain 12 against resistance 60 + 2 x prayer bonus (11:
                // helm 3, fury 5, cape 2, chestplate 1): Wiki "Prayer".
                if (player.prayerLvl > 0) {
                    VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
                    drainCounter += PROTECT_DRAIN
                    if (drainCounter >= RESISTANCE) {
                        drainCounter -= RESISTANCE
                        player.setCurrentLevel(stats.prayer, player.prayerLvl - 1)
                    }
                } else {
                    VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 0)
                }
                val now = boss.currentMapClock
                // A shark heals 20 and holds the next attack 3 ticks (Wiki "Shark", "Food"); a prayer potion dose
                // restores 7 + a quarter of the Prayer level (Wiki "Prayer potion").
                if (player.hitpoints <= EAT_AT && sharks > 0) {
                    sharks--
                    player.setCurrentLevel(stats.hitpoints, minOf(PLAYER_HP, player.hitpoints + SHARK_HEALS))
                    player.actionDelay = maxOf(player.actionDelay, now + EAT_DELAY)
                } else if (player.prayerLvl <= DRINK_AT && doses > 0) {
                    doses--
                    player.setCurrentLevel(stats.prayer, minOf(PRAYER, player.prayerLvl + 7 + PRAYER / 4))
                    player.actionDelay = maxOf(player.actionDelay, now + EAT_DELAY)
                }
                // The Strategies: kill the core first (it leeches for him); then back to him.
                val core = corp.coreOf(boss)
                if (core != null && !corp.coreJumping(boss)) {
                    if (ticks % REENGAGE == 0) player.opNpc2(core)
                } else if (ticks % REENGAGE == 0) {
                    player.opNpc2(boss)
                }
                advance(ticks = 1)
                ticks++
                lowest = minOf(lowest, player.hitpoints)
                val cores = cores(deps)
                check(cores <= 1) { "$cores cores in the world at tick $ticks; ${state(boss)}" }
                if (cores == 1) coreSeen = true
            }
            // Killed, not gone some other way (a despawn also ends the loop).
            check(boss.hitpoints <= 0) { "the loop ended with him alive; ${state(boss)}" }
            // His death takes his core with it (NpcKilledEvent), once his death is played out.
            advanceUntil({ cores(deps) == 0 }, timeoutTicks = DEATH_TICKS) {
                "${cores(deps)} core(s) left in the world after his death; ${state(boss)}"
            }
            // The kill's record ([stats.solo] is set by it): read from the run's output.
            println(
                "CORP-SOLO-KILL $ticks ticks, sharks ${SHARKS - sharks}/$SHARKS, prayer doses ${DOSES - doses}/$DOSES, " +
                    "lowest hp $lowest, magic ${player.magicLvl}/99, core seen $coreSeen"
            )
        }

    private fun GameTestScope.obj(name: String) = objTypes.values.first { it.internalName == name }

    /** Dark cores in the world (any, hidden or shown). */
    private fun cores(deps: Deps): Int = deps.npcs.count { it.type.internalName == CORE }

    private fun GameTestScope.setUp(deps: Deps, at: CoordGrid): Npc {
        for (dx in -40..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        // The live map marks the lair multi-combat (multiway.json "Corp cave"); the test map has no areas.
        val zones = HashSet<ZoneKey>()
        for (x in LAIR_X step 8) for (z in LAIR_Z step 8) zones += ZoneKey.from(CoordGrid(x, z, SPAWN.level))
        for (zone in zones) deps.index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
        player.placeAt(at)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        player.setBaseLevel(stats.magic, 99)
        player.setCurrentLevel(stats.magic, 99)
        // Past the fresh clock's 8 ticks in which the player counts as in combat (isInPvpCombat), as the other boss
        // fight tests wait.
        advance(ticks = CLOCK_WARMUP)
        val boss = spawnNpc(SPAWN, npcTypes.values.first { it.internalName == CorporealBeastScript.BEAST })
        boss.infoProtocol = ObservedNpcInfo
        advance(ticks = 1)
        return boss
    }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} prayer=${player.prayerLvl} magic=${player.magicLvl} at ${player.coords}; " +
            "corp hp=${boss.hitpoints}/${boss.baseHitpointsLvl} at ${boss.coords} interaction=${boss.interaction}"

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
        /** His spawn (Wiki LocLine, the public copy), level 2; the lobby west of the passage; tiles in his room. */
        val SPAWN = CoordGrid(2993, 4254, 2)
        val LOBBY = CoordGrid(2966, 4254, 2)
        val AWAY = CoordGrid(2984, 4256, 2)
        val BESIDE = CoordGrid(2992, 4256, 2)
        const val SOLO_HP = 600
        const val HURT_HP = 500
        /** Below half of [SOLO_HP]: his attacks can bring the core. */
        const val CORE_HP = 250
        /** CorporealBeastScript.FULL_HEAL_TICKS: three minutes. */
        const val FULL_HEAL_TICKS = 300
        const val LEECH_MESSAGE = "The dark core creature steals some life from you for its master."
        /** In his room, far from him and the player's spot (the core jumps when nobody is beside it). */
        const val TIMER = 7
        const val PLAYER_HP = 99
        const val PRAYER = 70
        const val SHARKS = 20
        const val DOSES = 16
        const val SHARK_HEALS = 20
        const val EAT_AT = 50
        const val DRINK_AT = 20
        const val EAT_DELAY = 3
        const val PROTECT_DRAIN = 12
        const val RESISTANCE = 82
        /** 99 + 5 + 15% of 99 (Wiki "Super combat potion"). */
        const val BOOSTED = 118
        const val REENGAGE = 4
        /** The hunt range the test gives the core's melee hunt rule (it lands on the player: any range finds them). */
        const val CORE_HUNT_RANGE = 5
        /** Ticks the landed core is watched (several of its 2-tick leeches, and the player's attacks on it). */
        const val CORE_WATCH_TICKS = 24
        const val CORE = "dark_core"
        /** His death played out and his NpcKilledEvent (which removes his core) well within this. */
        const val DEATH_TICKS = 20
        /** Ticks past the flight to see the core shown and its first leech (a tick, then its 2-tick wait, and one). */
        const val LEECH_WAIT = 5
        /** The modes of an npc that is fighting, following or running from a player. */
        val PLAYER_MODES: Set<NpcMode> =
            NpcMode.entries.filter { it.name.startsWith("OpPlayer") || it.name.startsWith("ApPlayer") }.toSet() +
                setOf(NpcMode.PlayerFollow, NpcMode.PlayerEscape)
        const val KILL_TIMEOUT = 6000
        /** Past isInPvpCombat's 8 ticks from clock 0 (OborFightTest and KrakenFightTest wait 10 the same way). */
        const val CLOCK_WARMUP = 10
        /** As the drain case waited before (80): every attack of his a drain (forceSpecial). */
        const val DRAIN_TICKS = 80
        /** multiway.json's "Corp cave" polygon, x 2960-2999 and z 4240-4271. */
        val LAIR_X = 2960..2999
        val LAIR_Z = 4240..4271
        /** A player this low still dies to his stomp: 30 x 25% = 7 at least, capped at the hitpoints only after. */
        const val LOW_HP = 5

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
                BossArenaScript::class,
                BossSoloScaleScript::class,
                CorporealBeastScript::class,
            )
    }
}
