@file:OptIn(InternalApi::class)

package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.rsmod.annotations.InternalApi
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.config.refs.objs
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossSpecAttacks
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.player.vars.varMoveSpeed
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.muspah.PhantomMuspahScript
import org.rsmod.content.bosses.muspah.PhantomMuspahScript.State
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.movement.MoveSpeed
import org.rsmod.map.CoordGrid
import org.rsmod.api.script.onEvent
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Phantom Muspah (specs/phantom_muspah.toml, muspah/PhantomMuspah.kt) in his lair, spawned by the arena (on_entry),
 * with the real combat scripts. Wiki "Phantom Muspah/Strategies":
 * - Forms: a switch after 100 damage in Ranged and 80 in Melee, and after the first switch only with four hits too;
 *   hits of 0 and thralls' hits don't count. Each switch puts a spike under the player.
 * - The final stand below 127: the shield skip (0 before the shield: 1 hitpoint, no shield) and its failure (more damage
 *   while at 0); the shield (75, -2 a attack of his, Smite a quarter of the hit, his Soul Split); his defence 200 at the
 *   shield, never under 125.
 * - Spikes: never under him or beside the player (the player keeps a way out), all gone at his reset and at his death,
 *   no tile left blocked; a spike between him and the player stops the shockwave.
 * - Corruption: 3, 6 and 9 prayer, 10 ticks apart. The clouds end in the north-east and go with the fight.
 * - The static lair: a second player gets "Phantom Muspah is already out."
 */
@Execution(ExecutionMode.SAME_THREAD)
class PhantomMuspahFightTest {
    class Deps
    @Inject
    constructor(val npcs: NpcList, val collision: CollisionFlagMap, val events: EventBus, val locs: LocRepository, val attacks: BossSpecAttacks, val hitModifier: NpcHitModifier)

    @Test
    fun GameTestState.`ranged form switches at 100 damage, melee at 80 and four hits, zeros and thralls not counted`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            script.force(boss, State.Ranged)
            val fight = checkNotNull(script.fightOf(boss))
            hit(boss, 0)
            check(fight.formHits == 0) { "a 0 counted: ${fight.formHits}" }
            thrallHit(deps, boss, 3)
            check(fight.formDamage == 0) { "a thrall's hit counted: ${fight.formDamage}" }
            hit(boss, 60)
            hit(boss, 39)
            check(fight.state == State.Ranged) { "switched at 99: ${fight.state}" }
            hit(boss, 1)
            check(fight.state == State.Melee) { "no switch at 100: ${fight.state}" }
            check(boss.visType.internalName == "muspah_melee") { "shows ${boss.visType.internalName}" }
            // After the first switch: 80 in three hits is not enough, the fourth hit switches him.
            hit(boss, 40)
            hit(boss, 30)
            hit(boss, 10)
            check(fight.state == State.Melee) { "switched at 80 with three hits: ${fight.state}" }
            hit(boss, 1)
            check(fight.state == State.Ranged) { "no switch at the fourth hit: ${fight.state}" }
        }

    @Test
    fun GameTestState.`a switch puts a spike under the player, who is knocked to a free tile and keeps a way out`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            val stood = player.coords
            script.force(boss, State.Ranged)
            hit(boss, PhantomMuspahScript.RANGED_SWITCH_DAMAGE)
            val spikes = script.spikesOf(boss)
            check(stood in spikes && spikeLoc(deps, stood)) { "no spike where the player stood $stood: $spikes" }
            check(player.coords != stood) { "the player stayed on the spike" }
            repeat(SLAMS) { script.slamNow(boss, PhantomMuspahScript.SLAM_SPIKES) }
            val all = script.spikesOf(boss)
            check(all.none { under(boss, it) }) { "a spike under him: ${all.filter { under(boss, it) }}" }
            val out = AROUND.map { (dx, dz) -> player.coords.translate(dx, dz) }.filter { walkable(deps, it) && !spikeLoc(deps, it) }
            check(out.isNotEmpty()) { "the player at ${player.coords} is boxed in by $all" }
        }

    @Test
    fun GameTestState.`his spikes and clouds go at his reset and leave no tile blocked`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            val freeBefore = script.freeSpikeTiles(checkNotNull(script.fightOf(boss))).take(FREE_SAMPLE)
            repeat(SLAMS) { script.slamNow(boss, PhantomMuspahScript.SLAM_SPIKES) }
            val spikes = script.spikesOf(boss)
            check(spikes.size >= PhantomMuspahScript.SLAM_SPIKES) { "spikes: $spikes" }
            check(spikes.all { spikeLoc(deps, it) }) { "a spike with no loc: ${spikes.filter { !spikeLoc(deps, it) }}" }
            // Wiki trivia: his spikes "allow the player to run through them": they never block walking.
            check(spikes.all { walkable(deps, it) }) { "a spike blocks walking: ${spikes.filter { !walkable(deps, it) }}" }
            script.force(boss, State.Clouds)
            advance(ticks = PhantomMuspahScript.CLOUD_HOP_TICKS * 2 + 1)
            val clouds = script.cloudsOf(boss)
            check(clouds.isNotEmpty()) { "no clouds" }
            player.teleport(OUTSIDE)
            advance(ticks = RESET_TICKS)
            check(!boss.isSlotAssigned) { "he stayed" }
            check(clouds.none { it.isSlotAssigned }) { "a cloud stayed" }
            check(spikes.none { spikeLoc(deps, it) }) { "spikes left after the reset: ${spikes.filter { spikeLoc(deps, it) }}" }
            check(spikes.all { walkable(deps, it) }) { "tiles still blocked: ${spikes.filter { !walkable(deps, it) }}" }
            check(freeBefore.all { walkable(deps, it) }) { "free tiles blocked after the reset" }
        }

    @Test
    fun GameTestState.`his killing blow in the post-shield form clears every spike`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            repeat(2) { script.slamNow(boss, PhantomMuspahScript.SLAM_SPIKES) }
            val spikes = script.spikesOf(boss)
            script.force(boss, State.Final)
            boss.actionDelay = Int.MAX_VALUE
            hit(boss, boss.hitpoints)
            check(boss.hitpoints <= 0) { "he lived: ${boss.hitpoints}" }
            check(spikes.isNotEmpty() && spikes.none { spikeLoc(deps, it) }) { "spikes left at his death: ${spikes.filter { spikeLoc(deps, it) }}" }
        }

    @Test
    fun GameTestState.`below 127 a hit to 0 before the shield skips it, leaving him on 1`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            val fight = checkNotNull(script.fightOf(boss))
            boss.hitpoints = PhantomMuspahScript.FINAL_STAND_HP + 3
            hit(boss, 5)
            check(fight.state == State.Windup) { "no final stand below 127: ${fight.state} hp ${boss.hitpoints}" }
            hit(boss, boss.hitpoints)
            check(boss.isSlotAssigned && boss.hitpoints == 1) { "hp ${boss.hitpoints}: he should wait at 1" }
            advance(ticks = PhantomMuspahScript.VULNERABLE_TICKS + 1)
            check(fight.state == State.Final) { "the skip gave ${fight.state}" }
            check(boss.hitpoints == 1) { "after the skip hp ${boss.hitpoints}" }
            check(boss.visType.internalName == "muspah_final") { "shows ${boss.visType.internalName}" }
        }

    @Test
    fun GameTestState.`more damage while at 0 fails the skip and his shield goes up`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            val fight = checkNotNull(script.fightOf(boss))
            boss.hitpoints = PhantomMuspahScript.FINAL_STAND_HP - 1
            hit(boss, 1)
            check(fight.state == State.Windup) { "no final stand: ${fight.state}" }
            hit(boss, boss.hitpoints)
            hit(boss, 1)
            // Read as it goes up: his first shielded attack comes the tick after (shieldUp) and drains 2.
            advanceUntil({ fight.state != State.Windup }, timeoutTicks = PhantomMuspahScript.VULNERABLE_TICKS + 1) { "still winding up" }
            check(fight.state == State.Shielded) { "after a failed skip: ${fight.state}" }
            check(fight.shield == PhantomMuspahScript.SHIELD) { "shield ${fight.shield}" }
            check(boss.defenceLvl == PhantomMuspahScript.SHIELD_DEFENCE) { "defence ${boss.defenceLvl}" }
        }

    @Test
    fun GameTestState.`his shield takes no damage, Smite drains a quarter, each attack of his 2 and heals him half`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            script.force(boss, State.Shielded)
            boss.actionDelay = Int.MAX_VALUE
            val fight = checkNotNull(script.fightOf(boss))
            // Below his maximum, so his Soul Split heal shows (it stops at his base hitpoints).
            boss.hitpoints = HURT_HP
            val hp = boss.hitpoints
            hit(boss, 40)
            check(boss.hitpoints == hp && fight.shield == PhantomMuspahScript.SHIELD) { "hp ${boss.hitpoints} shield ${fight.shield}" }
            VarPlayerIntMapSetter.set(player, varbits.smite, 1)
            hit(boss, 40)
            check(boss.hitpoints == hp) { "hurt through the shield: ${boss.hitpoints}" }
            check(fight.shield == PhantomMuspahScript.SHIELD - 10) { "Smite on 40: shield ${fight.shield}" }
            VarPlayerIntMapSetter.set(player, varbits.smite, 0)
            deps.events.publish(NpcAttackHitEvent(boss, player, HitType.Ranged, 23))
            check(fight.shield == PhantomMuspahScript.SHIELD - 10 - PhantomMuspahScript.SHIELD_DRAIN) { "after his attack: ${fight.shield}" }
            check(boss.hitpoints == hp + 11) { "Soul Split on 23: hp ${boss.hitpoints} from $hp" }
            script.drainShield(boss, fight.shield)
            check(fight.state == State.Final) { "the shield ran out: ${fight.state}" }
            boss.defenceLvl = 60
            advance(ticks = 2)
            check(boss.defenceLvl == PhantomMuspahScript.DEFENCE_FLOOR) { "defence ${boss.defenceLvl}" }
        }

    @Test
    fun GameTestState.`a player standing on a spike is knocked off it, hurt, and he heals`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            repeat(2) { script.slamNow(boss, PhantomMuspahScript.SLAM_SPIKES) }
            val spike = script.spikesOf(boss).first()
            boss.hitpoints = HURT_HP
            player.placeAt(spike)
            advance(ticks = 3)
            check(player.coords != spike) { "the player stayed on the spike at $spike" }
            check(player.hitpoints <= PLAYER_HP - PhantomMuspahScript.SPIKE_MIN) { "not hurt: ${player.hitpoints}" }
            check(boss.hitpoints > HURT_HP) { "he didn't heal: ${boss.hitpoints}" }
            check(spikeLoc(deps, spike)) { "the spike went" }
        }

    @Test
    fun GameTestState.`Protect from Magic put on after his orb is thrown blocks it, and it still corrupts`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            val spec = BossSpecLoader.load(PhantomMuspahScript.KEY)
            val attack = spec.attacks.single { it.name == "magic" }
            val orb = spec.specials.single { it.name == "magic_orb" }
            player.setBaseLevel(stats.prayer, 99)
            var thrown = 0
            while (script.corruptionOf(boss, player).isEmpty() && thrown++ < THROWS) {
                player.setCurrentLevel(stats.prayer, 99)
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 0)
                deps.attacks.runHits(boss, player, attack, orb)
                // The prayer goes on the tick after the throw, before the orb lands.
                advance(ticks = 1)
                VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
                advance(ticks = ORB_LANDS)
                check(player.hitpoints == PLAYER_HP) { "throw $thrown: the orb hit ${PLAYER_HP - player.hitpoints} through the prayer" }
            }
            check(script.corruptionOf(boss, player).isNotEmpty()) { "no orb landed in $THROWS throws" }
        }

    @Test
    fun GameTestState.`Soul Split heals from the damage dealt, so none through Protect from Missiles`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            script.force(boss, State.Shielded)
            boss.actionDelay = Int.MAX_VALUE
            val fight = checkNotNull(script.fightOf(boss))
            val spec = BossSpecLoader.load(PhantomMuspahScript.KEY)
            val attack = spec.attacks.single { it.name == "shielded_ranged" }
            val shot = spec.specials.single { it.name == "shielded_shot" }
            boss.hitpoints = HURT_HP
            player.setBaseLevel(stats.prayer, 99)
            player.setCurrentLevel(stats.prayer, 99)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            repeat(SHOTS) {
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                deps.attacks.runHits(boss, player, attack, shot)
                advance(ticks = ORB_LANDS + 1)
            }
            check(fight.shield == PhantomMuspahScript.SHIELD - SHOTS * PhantomMuspahScript.SHIELD_DRAIN) { "his shots weren't told: shield ${fight.shield}" }
            check(boss.hitpoints == HURT_HP) { "Soul Split healed through the prayer: ${boss.hitpoints} from $HURT_HP" }
        }

    @Test
    fun GameTestState.`his magic corrupts 3, 6 and 9 prayer ten ticks apart`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            val spec = BossSpecLoader.load(PhantomMuspahScript.KEY)
            val attack = spec.attacks.single { it.name == "magic" }
            val orb = spec.specials.single { it.name == "magic_orb" }
            player.setBaseLevel(stats.prayer, 99)
            // His real orb, from the world queue where it lands: thrown until one is accurate.
            var thrown = 0
            while (script.corruptionOf(boss, player).isEmpty() && thrown++ < THROWS) {
                player.setCurrentLevel(stats.prayer, 99)
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                deps.attacks.runHits(boss, player, attack, orb)
                var waited = 0
                while (script.corruptionOf(boss, player).isEmpty() && waited++ < ORB_LANDS) advance(ticks = 1)
            }
            check(script.corruptionOf(boss, player).isNotEmpty()) { "no orb landed in $THROWS throws" }
            // The tick it landed on is behind; each drain is due CORRUPTION_TICKS after the one before, the first after the landing.
            player.setCurrentLevel(stats.prayer, 99)
            val drops = ArrayList<Pair<Int, Int>>()
            var last = 99
            for (tick in 1..PhantomMuspahScript.CORRUPTION_TICKS * 3 + 2) {
                advance(ticks = 1)
                val now = player.stat(stats.prayer)
                if (now != last) drops += tick to last - now
                last = now
            }
            val due = PhantomMuspahScript.CORRUPTION.indices.map { (it + 1) * PhantomMuspahScript.CORRUPTION_TICKS }
            check(drops == due.zip(PhantomMuspahScript.CORRUPTION)) { "drains (tick after the landing to amount) $drops, not ${due.zip(PhantomMuspahScript.CORRUPTION)}" }
        }

    @Test
    fun GameTestState.`a spike between him and the player stops the shockwave`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            val fight = checkNotNull(script.fightOf(boss))
            val centre = boss.coords.translate(2, 2)
            val far = centre.translate(0, -8)
            check(!script.blocked(fight, centre, far)) { "blocked with no spike" }
            val between = centre.translate(0, -4)
            check(walkable(deps, between)) { "$between isn't floor" }
            script.spikeAt(boss, between)
            check(script.blocked(fight, centre, far)) { "a spike on $between didn't block" }
            check(!script.blocked(fight, centre, centre.translate(-6, -6))) { "blocked off the spike's line" }
        }

    /**
     * Wiki: his spikes "allow the player to run through them" (trivia), and "Standing on a spike will knock the player back
     * to a clear tile" (Strategies). Running over a spike's tile in one tick, without ending the tick on it, does nothing.
     */
    @Test
    fun GameTestState.`running across a spike without stopping on it does nothing`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            val (from, spike, to) = row(deps, boss)
            player.placeAt(from)
            player.varMoveSpeed = MoveSpeed.Run
            script.spikeAt(boss, spike)
            player.moveGameClick(to)
            advance(ticks = SPIKE_WATCH_TICKS)
            check(player.coords == to) { "ran from $from over the spike on $spike to ${player.coords}, not $to" }
            check(player.hitpoints == PLAYER_HP) { "running over the spike hurt: ${player.hitpoints} of $PLAYER_HP" }
        }

    /**
     * Ending a tick on a spike: hit once and knocked to a clear tile beside it, where nothing hits again (one hit is at
     * most [PhantomMuspahScript.SPIKE_MAX], two at least twice [PhantomMuspahScript.SPIKE_MIN]).
     */
    @Test
    fun GameTestState.`stopping on a spike hits once and knocks the player off, not again where they land`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            val (from, spike, _) = row(deps, boss)
            player.placeAt(from)
            player.varMoveSpeed = MoveSpeed.Walk
            script.spikeAt(boss, spike)
            player.moveGameClick(spike)
            advance(ticks = SPIKE_WATCH_TICKS)
            val lost = PLAYER_HP - player.hitpoints
            check(player.coords != spike && player.coords !in script.spikesOf(boss)) { "still on a spike: ${player.coords}" }
            check(player.coords.chebyshevDistance(spike) == 1) { "knocked to ${player.coords}, not beside $spike" }
            check(lost in PhantomMuspahScript.SPIKE_MIN..PhantomMuspahScript.SPIKE_MAX) {
                "lost $lost: want one spike hit (${PhantomMuspahScript.SPIKE_MIN}-${PhantomMuspahScript.SPIKE_MAX})"
            }
        }

    @Test
    fun GameTestState.`the clouds end with him in the north-east and his form back`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            script.force(boss, State.Ranged)
            val fight = checkNotNull(script.fightOf(boss))
            script.force(boss, State.Clouds)
            check(boss.visType.internalName == "muspah_teleport") { "shows ${boss.visType.internalName}" }
            hit(boss, 50)
            check(fight.formDamage == 0) { "damage while teleporting counted: ${fight.formDamage}" }
            advanceUntil({ fight.state != State.Clouds }, timeoutTicks = CLOUD_TICKS) { "the clouds never ended" }
            check(fight.state == State.Ranged) { "back as ${fight.state}" }
            check(boss.coords.x >= SPAWN.x && boss.coords.z >= SPAWN.z) { "ended at ${boss.coords}, not north-east of $SPAWN" }
        }

    /**
     * Wiki "Phantom Muspah": in Lightning Clouds he "will rapidly teleport around the arena, leaving behind lightning
     * clouds" (the Teleporting form's only max hit is the cloud's, 20): no attack of his own. A player attacking him
     * for real (op 2) through the clouds gets none back until they end; his hold isn't the test's.
     */
    @Test
    fun GameTestState.`attacked for real in his clouds he makes no attack until they end`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, AttackRecorder::class) { deps ->
            val boss = enter(deps)
            val script = live()
            script.force(boss, State.Ranged)
            val fight = checkNotNull(script.fightOf(boss))
            boss.actionDelay = 0
            for (stat in listOf(stats.attack, stats.strength)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            script.force(boss, State.Clouds)
            attacks.clear()
            val start = boss.hitpoints
            var ticks = 0
            while (fight.state == State.Clouds && ticks < CLOUD_TICKS) {
                if (ticks % CLICK_TICKS == 0) player.opNpc2(boss)
                ticks++
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
            }
            check(fight.state != State.Clouds) { "the clouds never ended" }
            check(attacks.isEmpty()) { "he attacked in his clouds: ${attacks.size}" }
            check(boss.hitpoints < start) { "the player's attacks never hit him in the clouds" }
            // Once they end he fights again: held only for the clouds.
            var after = 0
            while (attacks.isEmpty() && after < AFTER_CLOUD_TICKS) {
                if (after % CLICK_TICKS == 0) player.opNpc2(boss)
                after++
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
            }
            check(attacks.isNotEmpty()) { "no attack of his in $AFTER_CLOUD_TICKS ticks after the clouds (state ${fight.state})" }
        }

    /** Every attack of his (NvPCombat's NpcAttackHitEvent). */
    class AttackRecorder : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<NpcAttackHitEvent> { if (npc.type.internalName == PhantomMuspahScript.MAIN) attacks += this }
        }
    }

    @Test
    fun GameTestState.`the homing spikes harden after 34 ticks`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            val fight = checkNotNull(script.fightOf(boss))
            repeat(3) { script.slamNow(boss, PhantomMuspahScript.SLAM_SPIKES) }
            player.teleport(walkableNear(deps, FAR_STAND))
            script.homingNow(boss)
            check(fight.homing.size in 1..PhantomMuspahScript.HOMING_MAX) { "homing ${fight.homing.size}" }
            repeat(PhantomMuspahScript.HOMING_TICKS + 2) {
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
            }
            check(fight.homing.isEmpty()) { "still homing after 34 ticks: ${fight.homing.map { it.at }}" }
        }

    @Test
    fun GameTestState.`a second player at the crevice while he is out is refused`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            enter(deps)
            val second = registerPlayer(OUTSIDE)
            BossArenas.enter(second, PhantomMuspahScript.KEY)
            val bosses = deps.npcs.filter { it.type.internalName == PhantomMuspahScript.MAIN && it.isSlotAssigned }
            check(bosses.size == 1) { "Muspahs: ${bosses.size}" }
        }

    /* Helpers */

    private fun live(): PhantomMuspahScript = checkNotNull(PhantomMuspahScript.live) { "his script isn't running" }

    private fun GameTestScope.enter(deps: Deps): Npc {
        for (dx in -24..24 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        allocZoneCollision(OUTSIDE)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = CLOCK_WARMUP)
        val stand = walkableNear(deps, STAND)
        player.placeAt(stand)
        BossArenas.enter(player, PhantomMuspahScript.KEY)
        player.placeAt(stand)
        val boss =
            checkNotNull(deps.npcs.firstOrNull { it.type.internalName == PhantomMuspahScript.MAIN && it.isSlotAssigned && it.hitpoints > 0 }) {
                "no Muspah spawned"
            }
        boss.infoProtocol = ObservedNpcInfo
        boss.actionDelay = Int.MAX_VALUE
        // No natural regen: a new npc's regenClock is 0, so he would heal 1 at once (NpcRegenProcessor).
        boss.regenClock = Int.MAX_VALUE
        checkNotNull(live().fightOf(boss)) { "his arena's spawn started no fight" }
        return boss
    }

    private fun GameTestScope.hit(boss: Npc, damage: Int) {
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        boss.queueHit(player, 1, HitType.Magic, damage)
        advance(ticks = 2)
        boss.actionDelay = maxOf(boss.actionDelay, boss.currentMapClock + 100)
    }

    /** A thrall's hit as ThrallScript queues it: the player's, typeless, its resurrect spell as the secondary obj. */
    private fun GameTestScope.thrallHit(deps: Deps, boss: Npc, damage: Int) {
        boss.queueHit(player, 1, HitType.Typeless, damage, deps.hitModifier, sourceSecondary = objs.spell_resurrect_greater_ghost)
        advance(ticks = 2)
    }

    private fun under(boss: Npc, at: CoordGrid): Boolean =
        at.x in boss.coords.x until boss.coords.x + PhantomMuspahScript.SIZE &&
            at.z in boss.coords.z until boss.coords.z + PhantomMuspahScript.SIZE

    /** A spike of his (standing or homing) stands on [at]: the loc itself, not his script's list. */
    private fun GameTestScope.spikeLoc(deps: Deps, at: CoordGrid): Boolean {
        val ids = locTypes.values.filter { it.internalName == "muspah_spike" || it.internalName == "muspah_spike_follow" }.map { it.id }.toSet()
        return deps.locs.findAll(at).any { it.id in ids }
    }

    /** Three walkable floor tiles in a row going east near [STAND], none under him: a start, a spike's tile, the far side. */
    private fun row(deps: Deps, boss: Npc): Triple<CoordGrid, CoordGrid, CoordGrid> {
        val starts =
            (-AIM_SLACK..AIM_SLACK).flatMap { dx -> (-AIM_SLACK..AIM_SLACK).map { dz -> STAND.translate(dx, dz) } }
                .filter { a -> (0..2).all { i -> a.translateX(i).let { walkable(deps, it) && !under(boss, it) } } }
        val a = checkNotNull(starts.minByOrNull { it.chebyshevDistance(STAND) }) { "no three floor tiles in a row near $STAND" }
        return Triple(a, a.translateX(1), a.translateX(2))
    }

    private fun walkable(deps: Deps, at: CoordGrid): Boolean =
        deps.collision[at.x, at.z, at.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK) == 0

    /** The walkable tile of the real map nearest [aim], off his 5x5. */
    private fun walkableNear(deps: Deps, aim: CoordGrid): CoordGrid {
        val candidates =
            (-AIM_SLACK..AIM_SLACK).flatMap { dx -> (-AIM_SLACK..AIM_SLACK).map { dz -> aim.translate(dx, dz) } }
                .filter { it.x !in SPAWN.x until SPAWN.x + 5 || it.z !in SPAWN.z until SPAWN.z + 5 }
                .filter { walkable(deps, it) }
        return checkNotNull(candidates.minByOrNull { maxOf(kotlin.math.abs(it.x - aim.x), kotlin.math.abs(it.z - aim.z)) }) {
            "no walkable tile within $AIM_SLACK of $aim"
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
        /** specs/phantom_muspah.toml: his spawn (his 5x5's south-west tile, 2845-2849 x 4256-4260). */
        val SPAWN = CoordGrid(2845, 4256)
        /** South of him in the lair (the nearest walkable tile is taken). */
        val STAND = CoordGrid(2847, 4251)
        /** The lair's far west, away from his slams near the player. */
        val FAR_STAND = CoordGrid(2838, 4258)
        /** specs/phantom_muspah.toml exit land: the Ghorrock Dungeon. */
        val OUTSIDE = CoordGrid(2909, 10317)
        val AROUND = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, 1 to -1, -1 to 1, -1 to -1)
        val attacks = mutableListOf<NpcAttackHitEvent>()
        /** The player's Attack click again every few ticks (he hops). */
        const val CLICK_TICKS = 3
        /** The ticks after his clouds in which an attack of his must come (estimate: a few of his attack cycles). */
        const val AFTER_CLOUD_TICKS = 30
        const val AIM_SLACK = 3
        /** The click's walk, the spike's check at the next tick's start, its hit a tick later, and room after. */
        const val SPIKE_WATCH_TICKS = 6
        const val PLAYER_HP = 99
        const val CLOCK_WARMUP = 10
        const val SLAMS = 8
        const val HURT_HP = 100
        /** Throws until one orb passes his accuracy roll; and his shielded shots, each told as an attack. */
        const val THROWS = 30
        const val SHOTS = 8
        /** Past his projectile's flight from the player's tile (a few tiles off). */
        const val ORB_LANDS = 5
        const val FREE_SAMPLE = 40
        /** The arena's inside check (4 ticks) and the reset, with room. */
        const val RESET_TICKS = 8
        const val CLOUD_TICKS = PhantomMuspahScript.CLOUD_HOPS * PhantomMuspahScript.CLOUD_HOP_TICKS + 6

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
                BossMovesScript::class,
                PhantomMuspahScript::class,
            )
    }
}
