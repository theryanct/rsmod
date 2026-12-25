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
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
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
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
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
    class Deps @Inject constructor(val npcs: NpcList, val collision: CollisionFlagMap, val events: EventBus, val hitModifier: NpcHitModifier)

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
            check(stood in spikes) { "no spike where the player stood $stood: $spikes" }
            check(player.coords != stood) { "the player stayed on the spike" }
            repeat(SLAMS) { script.slamNow(boss, PhantomMuspahScript.SLAM_SPIKES) }
            val all = script.spikesOf(boss)
            check(all.none { under(boss, it) }) { "a spike under him: ${all.filter { under(boss, it) }}" }
            val out = AROUND.map { (dx, dz) -> player.coords.translate(dx, dz) }.filter { walkable(deps, it) }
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
            check(spikes.all { !walkable(deps, it) }) { "a spike that blocks nothing: ${spikes.filter { walkable(deps, it) }}" }
            script.force(boss, State.Clouds)
            advance(ticks = PhantomMuspahScript.CLOUD_HOP_TICKS * 2 + 1)
            val clouds = script.cloudsOf(boss)
            check(clouds.isNotEmpty()) { "no clouds" }
            player.teleport(OUTSIDE)
            advance(ticks = RESET_TICKS)
            check(!boss.isSlotAssigned) { "he stayed" }
            check(clouds.none { it.isSlotAssigned }) { "a cloud stayed" }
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
            check(spikes.all { walkable(deps, it) }) { "spikes left at his death: ${spikes.filter { !walkable(deps, it) }}" }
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
            advance(ticks = PhantomMuspahScript.VULNERABLE_TICKS + 1)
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
    fun GameTestState.`his magic corrupts 3, 6 and 9 prayer ten ticks apart`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            player.setBaseLevel(stats.prayer, 99)
            player.setCurrentLevel(stats.prayer, 99)
            deps.events.publish(NpcAttackHitEvent(boss, player, HitType.Magic, 10, accurate = true))
            val drops = ArrayList<Int>()
            var last = 99
            repeat(PhantomMuspahScript.CORRUPTION_TICKS * 3 + 2) {
                advance(ticks = 1)
                val now = player.stat(stats.prayer)
                if (now != last) drops += last - now
                last = now
            }
            check(drops == PhantomMuspahScript.CORRUPTION) { "drains $drops" }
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

    @Test
    fun GameTestState.`the homing spikes harden after 34 ticks`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val script = live()
            val fight = checkNotNull(script.fightOf(boss))
            repeat(3) { script.slamNow(boss, PhantomMuspahScript.SLAM_SPIKES) }
            player.teleport(walkableNear(deps, FAR_STAND))
            script.homingNow(boss)
            check(fight.homing.size in 0..PhantomMuspahScript.HOMING_MAX) { "homing ${fight.homing.size}" }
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
        val spell = objTypes.values.first { it.internalName == "spell_resurrect_greater_ghost" }
        boss.queueHit(player, 1, HitType.Typeless, damage, deps.hitModifier, sourceSecondary = spell)
        advance(ticks = 2)
    }

    private fun under(boss: Npc, at: CoordGrid): Boolean =
        at.x in boss.coords.x until boss.coords.x + PhantomMuspahScript.SIZE &&
            at.z in boss.coords.z until boss.coords.z + PhantomMuspahScript.SIZE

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
        const val AIM_SLACK = 3
        const val PLAYER_HP = 99
        const val CLOCK_WARMUP = 10
        const val SLAMS = 8
        const val HURT_HP = 100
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
