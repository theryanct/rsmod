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
import org.rsmod.api.combat.manager.PlayerAccuracyOverrides
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.setActiveMoveSpeed
import org.rsmod.api.player.vars.varMoveSpeed
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.moons.BlueMoon
import org.rsmod.content.bosses.moons.LunarChestScript
import org.rsmod.content.bosses.moons.Moon
import org.rsmod.content.bosses.moons.MoonsOfPerilScript
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.BossHitLandsEvent
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecAttacks
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.movement.MoveSpeed
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Blue Moon (specs/blue_moon.toml, moons/MoonsOfPeril.kt, moons/BlueMoon.kt) in her chamber, spawned by the arena
 * (on_entry), with the real combat scripts. Wiki "Moons of Peril/Strategies", "Blue Moon":
 * - Her three hits reach only a player on Eyatlalli's glyph (lands_if): off it nothing of hers lands, on it they do.
 * - Off the glyph the cold hurts 1, doubling to 16 a tick, with a stack of the curse each tick; on it, nothing.
 * - The glyph moves clockwise after two of her attacks; after six, her special.
 * - The curse: 3 and 9 stacks are told; at 18 the player's attack stops and the 18 go.
 * - Weapon Freeze: the weapon goes to the pack and can't be worn until the glyph's block breaks; no weapon: 3-15.
 * - Frost Storm: both braziers go out; she heals 10 a brazier out, five times.
 * - Her kill: subdued (the chest's mark), every curse gone, the player in the next camp; a player dying with her too.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BlueMoonFightTest {
    class Deps
    @Inject
    constructor(
        val npcs: NpcList,
        val collision: CollisionFlagMap,
        val clock: MapClock,
        val varbits: VarBitTypeList,
        val attacks: BossSpecAttacks,
        val locTypes: LocTypeList,
        val ai: AiPlayerInteractions,
    )

    @Test
    fun GameTestState.`her hits reach a player on the glyph and nothing of hers lands off it`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            val off = takenOverAttacks(deps, boss, fight, onGlyph = false)
            check(off.attacks >= MEASURED_ATTACKS) { "she made ${off.attacks} attacks off the glyph" }
            check(off.damage == 0) { "her hits landed off the glyph: ${off.damage} over ${off.attacks} attacks" }
            val on = takenOverAttacks(deps, boss, fight, onGlyph = true)
            check(on.attacks >= MEASURED_ATTACKS) { "she made ${on.attacks} attacks on the glyph" }
            check(on.damage > 0) { "nothing of hers landed on the glyph over ${on.attacks} attacks" }
        }

    /** She never leaves her spawn (the glyph's tiles are fixed from it), even fighting a player who stands under her. */
    @Test
    fun GameTestState.`she stays on her spawn with the player under her`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val spawn = boss.coords
            check(spawn == Moon.Blue.southWest) { "she spawned at $spawn, not ${Moon.Blue.southWest}" }
            boss.opPlayer2(player, deps.ai)
            player.placeAt(spawn.translate(SIZE / 2, SIZE / 2))
            repeat(UNDER_TICKS) {
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
                check(boss.coords == spawn) { "she moved to ${boss.coords} from $spawn, the player under her at ${player.coords}" }
            }
        }

    /**
     * Both specials: not one attack of hers while it lasts, nor its hold set by the test (her script holds her), while
     * the player really attacks her (her retaliation waits for its end). In the Weapon Freeze the player also punches
     * the glyph's block for real: a block never fights back either.
     */
    @Test
    fun GameTestState.`she makes no attack during either special, attacked for real, nor do her ice blocks`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, AttackRecorder::class) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            player.placeAt(script().glyph(fight))
            boss.opPlayer2(player, deps.ai)
            for (stat in listOf(stats.attack, stats.strength)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            // Her accuracy roll isn't the test: every swing of the player's on her lands (its damage still rolls).
            PlayerAccuracyOverrides.registerSureHit(SURE_HIT) { _, npc -> npc === boss }
            for (full in listOf(true, false)) {
                fight.fullMoonNext = full
                script().special(fight)
                val chains = fight.allAttacks
                attacks.clear()
                boss.hitpoints = boss.baseHitpointsLvl
                val block = script().iceBlocks(fight).second
                var ticks = 0
                var punched = false
                // Any drop in her hitpoints on any tick: the storm heals her 20 every 6 ticks, capped at base.
                var hit = false
                // The player's swings: each one moves their attack delay on.
                val swings = LinkedHashSet<Int>()
                while (fight.special && ticks < SPECIAL_WAIT) {
                    // Her first, by op 2 (a real attack), until a hit of the player's lands on her; in the freeze, then
                    // the glyph's block.
                    if (ticks % CLICK_TICKS == 0) {
                        if (block != null && hit && ticks >= BLOCK_AFTER_TICKS && block.isSlotAssigned) {
                            player.opNpc2(block)
                            punched = true
                        } else if (!hit || block == null) {
                            player.opNpc2(boss)
                        }
                    }
                    ticks++
                    player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                    val before = boss.hitpoints
                    advance(ticks = 1)
                    swings += player.actionDelay
                    if (boss.hitpoints < before) hit = true
                }
                check(!fight.special) { "her special (full $full) didn't end in $SPECIAL_WAIT ticks" }
                check(hit) {
                    "the player's attacks never hit her in her special (full $full): attack delays $swings, player at " +
                        "${player.coords} interaction ${player.interaction}, her south-west ${boss.coords}, hp ${boss.hitpoints}"
                }
                if (full) check(punched) { "the glyph's block was never attacked" }
                check(attacks.isEmpty()) { "an attack during her special (full $full): ${attacks.map { it.npc.type.internalName }}" }
                check(fight.allAttacks == chains) { "a chain of hers during her special (full $full)" }
            }
            PlayerAccuracyOverrides.registerSureHit(SURE_HIT) { _, _ -> false }
            // And she attacks again after it.
            val chains = fight.allAttacks
            var ticks = 0
            while (fight.allAttacks == chains && ticks++ < MEASURE_TICKS) {
                player.placeAt(script().glyph(fight))
                fight.movedAt = deps.clock.cycle
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
            }
            check(fight.allAttacks > chains) { "no chain of hers in $MEASURE_TICKS ticks after her specials" }
        }

    /** Every plain attack of hers or her ice blocks' (NvPCombat's NpcAttackHitEvent): her chain is a spec special, not one. */
    class AttackRecorder : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<NpcAttackHitEvent> { if (npc.type.internalName?.startsWith(MOON_NPCS) == true) attacks += this }
        }
    }

    @Test
    fun GameTestState.`off the glyph the cold doubles to 16 a tick and curses, on it nothing`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            boss.actionDelay = Int.MAX_VALUE
            player.placeAt(script().glyph(fight))
            fight.movedAt = deps.clock.cycle - MoonsOfPerilScript.GRACE_TICKS
            advance(ticks = 3)
            check(player.hitpoints == PLAYER_HP) { "hurt on the glyph: ${player.hitpoints}" }
            player.placeAt(offGlyph(deps, fight))
            val hits = ArrayList<Int>()
            repeat(BURNS.size + 2) {
                val before = player.hitpoints
                advance(ticks = 1)
                hits += before - player.hitpoints
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            }
            // Each burn is a hit queued for the next tick: the first tick off the glyph may show nothing yet.
            val seen = hits.dropWhile { it == 0 }.take(BURNS.size)
            check(seen == BURNS) { "burns $hits, want $BURNS" }
            val curse = checkNotNull(fight.fighters[player]).curse
            // A stack a tick, less 2 every 5 ticks.
            check(curse >= hits.size - 2 * (hits.size / MoonsOfPerilScript.CURSE_DECAY_TICKS + 1)) { "curse $curse after ${hits.size} ticks off the glyph" }
        }

    @Test
    fun GameTestState.`the glyph moves clockwise after two attacks and her special comes after six`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            boss.actionDelay = Int.MAX_VALUE
            val start = fight.focus
            repeat(2) { attack(boss) }
            check(fight.focus == (start + 1) % MoonsOfPerilScript.SIGILS) { "after two attacks the glyph is at ${fight.focus}, from $start" }
            repeat(3) { attack(boss) }
            check(!fight.special) { "a special after five attacks" }
            attack(boss)
            check(fight.special) { "no special after six attacks" }
        }

    @Test
    fun GameTestState.`her curse is told at 3 and 9 and at 18 stops the attack and goes`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            boss.actionDelay = Int.MAX_VALUE
            val script = script()
            script.curse(fight, player, 3)
            assertMessageSent(BlueMoon.COLD_MESSAGE)
            script.curse(fight, player, 6)
            assertMessageSent(BlueMoon.JOINTS_MESSAGE)
            player.opNpc2(boss)
            script.curse(fight, player, 9)
            assertMessageSent(BlueMoon.LOCK_MESSAGE)
            check(script.fighter(fight, player).curse == 0) { "curse ${script.fighter(fight, player).curse} after the lock" }
            check(player.interaction == null) { "the attack went on: ${player.interaction}" }
        }

    @Test
    fun GameTestState.`weapon freeze takes the weapon until the glyph's block breaks`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            boss.actionDelay = Int.MAX_VALUE
            val script = script()
            val sword = objTypes.values.first { it.internalName == "bronze_sword" }
            player.worn[Wearpos.RightHand.slot] = InvObj(sword)
            fight.fullMoonNext = true
            script.special(fight)
            check(player.worn[Wearpos.RightHand.slot] == null) { "the weapon stayed worn" }
            check(player.inv.count(sword) == 1) { "the weapon isn't in the pack" }
            // Worn again before the block breaks: back to the pack.
            takeFromPack(sword)
            player.worn[Wearpos.RightHand.slot] = InvObj(sword)
            advance(ticks = 1)
            check(player.worn[Wearpos.RightHand.slot] == null) { "worn again before the block broke" }
            val (blocks, theirs) = script.iceBlocks(fight)
            check(blocks.size == 3) { "blocks: $blocks" }
            val block = checkNotNull(theirs) { "no block on the glyph" }
            // A punch on another block counts nothing.
            blocks.first { it !== block }.queueHit(player, 1, HitType.Melee, 1)
            advance(ticks = 2)
            check(script.freezeOf(fight, player)?.first == 0) { "a punch on another block counted: ${script.freezeOf(fight, player)}" }
            repeat(BLOCK_PUNCHES) {
                block.queueHit(player, 1, HitType.Melee, 1)
                advance(ticks = 2)
            }
            check(script.freezeOf(fight, player)?.second == true) { "the block didn't break: ${script.freezeOf(fight, player)}" }
            takeFromPack(sword)
            player.worn[Wearpos.RightHand.slot] = InvObj(sword)
            advance(ticks = 1)
            check(player.worn[Wearpos.RightHand.slot] != null) { "the weapon came off after the block broke" }
        }

    @Test
    fun GameTestState.`weapon freeze without a weapon hurts 3 to 15`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            boss.actionDelay = Int.MAX_VALUE
            player.worn[Wearpos.RightHand.slot] = null
            fight.fullMoonNext = true
            script().special(fight)
            assertMessageSent(BlueMoon.NO_WEAPON_MESSAGE)
            advance(ticks = 2)
            val taken = PLAYER_HP - player.hitpoints
            check(taken in BlueMoon.NO_WEAPON_MIN..BlueMoon.NO_WEAPON_MAX) { "took $taken" }
        }

    @Test
    fun GameTestState.`frost storm puts out both braziers and she heals 10 a brazier out, five times`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            boss.actionDelay = Int.MAX_VALUE
            val script = script()
            boss.hitpoints = boss.baseHitpointsLvl - HURT
            val before = boss.hitpoints
            fight.fullMoonNext = false
            script.special(fight)
            check(player.vars[varbit(deps, "pmoon_boss_blue_brazier_lit_left")] == 1) { "the left brazier still burns" }
            check(player.vars[varbit(deps, "pmoon_boss_blue_brazier_lit_right")] == 1) { "the right brazier still burns" }
            var waited = 0
            while (fight.special && waited++ < STORM_WAIT) {
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
            }
            check(!fight.special) { "her storm never ended" }
            val healed = boss.hitpoints - before
            check(healed == BlueMoon.HEALS * 2 * BlueMoon.HEAL_PER_BRAZIER) { "healed $healed" }
            check(player.vars[varbit(deps, "pmoon_boss_blue_brazier_lit_left")] == 0) { "the left brazier stayed out after her storm" }
        }

    @Test
    fun GameTestState.`her kill subdues her, clears the curse and leads to the next camp`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            boss.actionDelay = Int.MAX_VALUE
            script().curse(fight, player, 5)
            player.placeAt(script().glyph(fight))
            kill(boss)
            check(player.vars[varbit(deps, "pmoon_boss_blue_dead")] == 1) { "she isn't subdued" }
            check(script().fightOf(boss) == null) { "her fight goes on" }
            advance(ticks = MoonsOfPerilScript.LEAVE_TICKS + 2)
            check(player.coords == MoonsOfPerilScript.ANCIENT_PRISON_CAMP) { "the player is at ${player.coords}" }
        }

    @Test
    fun GameTestState.`a player who dies as she dies has subdued her`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            boss.actionDelay = Int.MAX_VALUE
            player.setCurrentLevel(stats.hitpoints, 1)
            boss.hitpoints = 1
            boss.heroPoints(player, 1)
            boss.queueHit(player, 1, HitType.Magic, 1)
            player.queueHit(boss, 1, HitType.Typeless, 1)
            advance(ticks = DEATH_TICKS)
            check(player.vars[varbit(deps, "pmoon_boss_blue_dead")] == 1) { "a joint death didn't subdue her" }
        }

    /**
     * The ice blocks never die: every hit on them is zeroed (their death_anim, their rig's shatter, never plays here).
     * Every way a player damages them here is a queued hit of these four types: melee, ranged and magic attacks, their
     * specials, a thrall's hit (typeless) and a cannon's (ranged) go through the same npc hit modifier, so a big hit of
     * each type stands for them all. They go when the freeze ends.
     */
    @Test
    fun GameTestState.`the ice blocks take no damage from any hit and go when the freeze ends`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            val blocks = freeze(fight)
            val full = blocks.map { it.hitpoints }
            for (type in listOf(HitType.Melee, HitType.Ranged, HitType.Magic, HitType.Typeless)) {
                for (block in blocks) block.queueHit(player, 1, type, BIG_HIT)
                advance(ticks = 2)
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            }
            check(blocks.all { it.isSlotAssigned }) { "a block died" }
            check(blocks.map { it.hitpoints } == full) { "a block lost hitpoints: ${blocks.map { it.hitpoints }}, full $full" }
            var waited = 0
            while (fight.special && waited++ < FREEZE_WAIT) {
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
            }
            check(!fight.special) { "her freeze never ended" }
            check(blocks.none { it.isSlotAssigned }) { "a block stayed after the freeze" }
        }

    @Test
    fun GameTestState.`the ice blocks go when the player leaves mid-freeze`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val blocks = freeze(fight(enter(deps)))
            player.teleport(OUTSIDE)
            advance(ticks = RESET_TICKS)
            check(blocks.none { it.isSlotAssigned }) { "a block stayed after the player left" }
        }

    @Test
    fun GameTestState.`the ice blocks go when the player dies mid-freeze`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val blocks = freeze(fight(boss))
            player.setCurrentLevel(stats.hitpoints, 1)
            player.queueHit(boss, 1, HitType.Typeless, 1)
            advance(ticks = RESET_TICKS)
            check(blocks.none { it.isSlotAssigned }) { "a block stayed after the player died" }
        }

    @Test
    fun GameTestState.`the ice blocks go when the player logs out mid-freeze`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val blocks = freeze(fight(enter(deps)))
            relog()
            advance(ticks = RESET_TICKS)
            check(blocks.none { it.isSlotAssigned }) { "a block stayed after the player logged out" }
        }

    @Test
    fun GameTestState.`a storm's walk gives back the player's own run setting, off or on`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            boss.actionDelay = Int.MAX_VALUE
            for (before in listOf(MoveSpeed.Walk, MoveSpeed.Run)) {
                player.setActiveMoveSpeed(before)
                fight.fullMoonNext = false
                script().special(fight)
                var waited = 0
                while (script().storms(fight).isEmpty() && waited++ < STORM_WAIT) advance(ticks = 1)
                val storm = checkNotNull(script().storms(fight).firstOrNull()) { "no storm came" }
                player.placeAt(storm.coords)
                advance(ticks = 1)
                check(player.varMoveSpeed == MoveSpeed.Walk) { "the storm's hit didn't make the player walk" }
                player.placeAt(script().glyph(fight))
                advance(ticks = BlueMoon.FORCED_WALK_TICKS + 2)
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                check(player.varMoveSpeed == before) { "run setting ${player.varMoveSpeed} after the storm's walk, before $before" }
                // The storm's end, for the next round.
                waited = 0
                while (fight.special && waited++ < STORM_WAIT) {
                    player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                    advance(ticks = 1)
                }
            }
        }

    @Test
    fun GameTestState.`a relog during a storm's walk keeps the player's run setting`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            boss.actionDelay = Int.MAX_VALUE
            player.setActiveMoveSpeed(MoveSpeed.Run)
            fight.fullMoonNext = false
            script().special(fight)
            var waited = 0
            while (script().storms(fight).isEmpty() && waited++ < STORM_WAIT) advance(ticks = 1)
            val storm = checkNotNull(script().storms(fight).firstOrNull()) { "no storm came" }
            player.placeAt(storm.coords)
            advance(ticks = 1)
            check(player.varMoveSpeed == MoveSpeed.Walk) { "the storm's hit didn't make the player walk" }
            relog()
            check(player.varMoveSpeed == MoveSpeed.Run) { "run setting ${player.varMoveSpeed} after a relog mid-walk, before Run" }
        }

    /**
     * With no room in the pack for the weapon (the Wiki says nothing of a full pack): it stays worn, never dropped or
     * lost, and the player's hits on the glyph's block count as punches.
     */
    @Test
    fun GameTestState.`weapon freeze with a full pack keeps the weapon worn and its hits break the block`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            boss.actionDelay = Int.MAX_VALUE
            val sword = objTypes.values.first { it.internalName == "bronze_sword" }
            val filler = objTypes.values.first { it.internalName == "bones" }
            player.worn[Wearpos.RightHand.slot] = InvObj(sword)
            for (i in 0 until player.inv.size) player.inv[i] = InvObj(filler)
            fight.fullMoonNext = true
            script().special(fight)
            assertMessageSent(BlueMoon.FULL_PACK_MESSAGE)
            check(player.worn[Wearpos.RightHand.slot]?.id == sword.id) { "the weapon left the hand with a full pack" }
            check(player.inv.count(filler) == player.inv.size) { "the pack changed" }
            val block = checkNotNull(script().iceBlocks(fight).second) { "no block on the glyph" }
            repeat(BLOCK_PUNCHES) {
                block.queueHit(player, 1, HitType.Melee, 1)
                advance(ticks = 2)
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            }
            check(script().freezeOf(fight, player)?.second == true) { "the kept weapon's hits didn't break the block: ${script().freezeOf(fight, player)}" }
            check(player.worn[Wearpos.RightHand.slot]?.id == sword.id) { "the weapon left the hand" }
        }

    @Test
    fun GameTestState.`flat armour -5 makes a player's real melee hit on her 5 higher`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            boss.actionDelay = Int.MAX_VALUE
            val before = boss.hitpoints
            boss.queueHit(player, 1, HitType.Melee, MELEE_HIT)
            advance(ticks = 2)
            check(before - boss.hitpoints == MELEE_HIT + 5) { "a $MELEE_HIT melee hit took ${before - boss.hitpoints}" }
        }

    @Test
    fun `a chain's miss makes every hit after it miss, unrolled`() {
        var rolled = 0
        fun stack(chain: Boolean, rolls: List<Boolean>): List<Boolean> {
            var missed = false
            return rolls.map { roll ->
                BossAttackRules.chainLands(chain, missed) { rolled++; roll }.also { if (!it) missed = true }
            }
        }
        check(stack(chain = true, listOf(true, false, true)) == listOf(true, false, false)) { "chain: a hit after a miss landed" }
        check(rolled == 2) { "a hit after the miss was rolled: $rolled rolls" }
        check(stack(chain = false, listOf(true, false, true)) == listOf(true, false, true)) { "without chain each hit rolls by itself" }
    }

    @Test
    fun GameTestState.`lands_if is refused for a quest boss, whose hooks nothing answers`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val listed = BossSpecLoader.load(BlueMoon.KEY)
            deps.attacks.check(listed)
            val refused = runCatching { deps.attacks.check(listed.copy(questBoss = true)) }.exceptionOrNull()
            check(refused is BossSpecException && "lands_if is for a listed boss" in refused.message!!) { "$refused" }
        }

    @Test
    fun GameTestState.`her subdued mark survives a relog and the chest pays it once`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = enter(deps)
            boss.actionDelay = Int.MAX_VALUE
            player.placeAt(script().glyph(fight(boss)))
            kill(boss)
            val subdued = varbit(deps, "pmoon_boss_blue_dead")
            check(player.vars[subdued] == 1) { "she isn't subdued" }
            advance(ticks = MoonsOfPerilScript.LEAVE_TICKS + 2)
            relog()
            check(player.vars[subdued] == 1) { "her subdued mark didn't survive the relog" }
            // The chest opens once each Moon has a kill (LunarChestScript): the log's counts aren't this test's.
            for (moon in Moon.entries) player.collectionLog.kills.putIfAbsent(moon.kcName, 1)
            claim(deps)
            check(player.vars[subdued] == 0) { "the claim left her mark" }
            val paid = player.inv.occupiedSpace()
            check(paid > 0) { "the claim paid nothing" }
            check(claim(deps, until = LunarChestScript.EMPTY_MESSAGE)) { "no empty-chest message on the second claim" }
            check(player.inv.occupiedSpace() == paid) { "a second claim paid again" }
        }

    class ChestDeps @Inject constructor(val chest: LunarChestScript)

    @Test
    fun GameTestState.`the chest's unique is a piece of her set not had yet, and without one one standard roll`() =
        runInjectedGameTest(ChestDeps::class, FightModule, *SCRIPTS) { deps ->
            val had = listOf("frostmoon_spear", "frost_moon_helm", "frost_moon_chestplate")
            for (name in had) player.collectionLog.obtained[objTypes.values.first { it.internalName == name }.id] = 1
            val missing = objTypes.values.first { it.internalName == "frost_moon_tassets" }
            // The 1/56 hits, then the piece among those not had (one left).
            random.next = 0
            random.next = 0
            val unique = deps.chest.roll(player, listOf(Moon.Blue))
            check(unique.map { it.first.id to it.second } == listOf(missing.id to 1)) { "paid ${unique.map { it.first.internalName to it.second }}" }
            // No unique: one standard roll for one Moon.
            random.next = 1
            val standard = deps.chest.roll(player, listOf(Moon.Blue))
            check(standard.size == LunarChestScript.STANDARD_ROLLS.getValue(1)) { "paid ${standard.map { it.first.internalName to it.second }}" }
        }

    /* Helpers */

    private class Taken(val damage: Int, val attacks: Int)

    /**
     * What she lands on the player over [MEASURED_ATTACKS] of her attacks, on or off the glyph as it moves; the glyph's
     * own cold is kept out (its grace kept running) and the player kept alive.
     */
    private fun GameTestScope.takenOverAttacks(deps: Deps, boss: Npc, fight: MoonsOfPerilScript.Fight, onGlyph: Boolean): Taken {
        val script = script()
        // Her special comes after six attacks: each measure starts from none.
        fight.attacks = 0
        val start = fight.allAttacks
        var damage = 0
        var ticks = 0
        boss.actionDelay = 0
        // She attacks the player (a 0 hit on her started no fight: run 51862753600).
        boss.opPlayer2(player, deps.ai)
        while (ticks++ < MEASURE_TICKS && fight.allAttacks - start < MEASURED_ATTACKS) {
            player.placeAt(if (onGlyph) script.glyph(fight) else offGlyph(deps, fight))
            fight.movedAt = deps.clock.cycle
            val before = player.hitpoints
            advance(ticks = 1)
            damage += (before - player.hitpoints).coerceAtLeast(0)
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        }
        // Her last hit may land after the attack is counted.
        repeat(LAND_TICKS) {
            player.placeAt(if (onGlyph) script.glyph(fight) else offGlyph(deps, fight))
            fight.movedAt = deps.clock.cycle
            val before = player.hitpoints
            advance(ticks = 1)
            damage += (before - player.hitpoints).coerceAtLeast(0)
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        }
        boss.actionDelay = Int.MAX_VALUE
        return Taken(damage, fight.allAttacks - start)
    }

    /** Her Weapon Freeze now: its three blocks. */
    private fun GameTestScope.freeze(fight: MoonsOfPerilScript.Fight): List<Npc> {
        fight.npc.actionDelay = Int.MAX_VALUE
        fight.fullMoonNext = true
        script().special(fight)
        val blocks = script().iceBlocks(fight).first
        check(blocks.size == 3) { "blocks: $blocks" }
        return blocks
    }

    /** One of her attacks' last hit landing, as the engine tells her script. */
    private fun GameTestScope.attack(boss: Npc) {
        val event = BossHitLandsEvent(boss, player, MoonsOfPerilScript.GLYPH_HOOK, 2, false)
        eventBus.publish(event)
        check(event.answered) { "nobody answered her landing" }
    }

    private fun GameTestScope.takeFromPack(obj: UnpackedObjType) {
        for (i in 0 until player.inv.size) if (player.inv[i]?.id == obj.id) player.inv[i] = null
    }

    /**
     * The Lunar Chest's Claim, from beside it (its op as the chest's loc type has it). Each tick clears the messages
     * before it runs: [until] is looked for after every tick of the claim; true once seen.
     */
    private fun GameTestScope.claim(deps: Deps, until: String? = null): Boolean {
        val type = deps.locTypes.values.first { it.internalName == CHEST }
        // The test world loads no map locs (other chest tests place theirs): the chest goes on its tile once.
        val bound =
            findLocs(CHEST_AT).firstOrNull { it.coords == CHEST_AT && it.id == type.id }?.let { BoundLocInfo(it, type) }
                ?: run {
                    allocZoneCollision(CHEST_AT)
                    placeMapLoc(CHEST_AT, type)
                }
        player.placeAt(CHEST_NEAR)
        advance(ticks = 1)
        when (type.op.indexOfFirst { it.equals("Claim", ignoreCase = true) } + 1) {
            1 -> player.opLoc1(bound)
            2 -> player.opLoc2(bound)
            3 -> player.opLoc3(bound)
            else -> error("$CHEST has no Claim: ${type.op.toList()}")
        }
        var seen = false
        repeat(CLAIM_TICKS) {
            advance(ticks = 1)
            if (until != null && !seen) seen = runCatching { assertMessageSent(until) }.isSuccess
        }
        return seen
    }

    /** Her kill by the player: hero points first, as NpcDeath credits (NpcKilledEvent) only a player with some. */
    private fun GameTestScope.kill(boss: Npc) {
        boss.hitpoints = 1
        boss.heroPoints(player, 1)
        boss.queueHit(player, 1, HitType.Magic, 1)
        advance(ticks = DEATH_TICKS)
    }

    private fun script(): MoonsOfPerilScript = checkNotNull(MoonsOfPerilScript.live) { "the Moons' script isn't running" }

    private fun fight(boss: Npc): MoonsOfPerilScript.Fight = checkNotNull(script().fightOf(boss)) { "no fight" }

    private fun varbit(deps: Deps, name: String) = deps.varbits.values.first { it.internalName == name }

    private fun GameTestScope.enter(deps: Deps): Npc {
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        advance(ticks = CLOCK_WARMUP)
        BossArenas.enter(player, Moon.Blue.key)
        val boss =
            checkNotNull(deps.npcs.firstOrNull { it.type.internalName == MAIN && it.isSlotAssigned && it.hitpoints > 0 }) {
                "no Blue Moon spawned"
            }
        boss.infoProtocol = ObservedNpcInfo
        boss.regenClock = Int.MAX_VALUE
        checkNotNull(script().fightOf(boss)) { "her arena's spawn started no fight" }
        player.placeAt(script().glyph(fight(boss)))
        return boss
    }

    /** A walkable tile of her chamber off the glyph, near it (in her reach). */
    private fun offGlyph(deps: Deps, fight: MoonsOfPerilScript.Fight): CoordGrid {
        val glyph = script().glyph(fight)
        val sw = Moon.Blue.southWest
        return checkNotNull(
            (-OFF_SLACK..OFF_SLACK).flatMap { dx -> (-OFF_SLACK..OFF_SLACK).map { dz -> glyph.translate(dx, dz) } }
                .filter { !script().onGlyph(fight, it) }
                .filter { it.x !in sw.x until sw.x + SIZE || it.z !in sw.z until sw.z + SIZE }
                .filter { deps.collision[it.x, it.z, it.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK) == 0 }
                .minByOrNull { it.chebyshevDistance(glyph) }
        ) { "no floor tile off the glyph near $glyph" }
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
        const val MAIN = "pmoon_boss_blue_moon"
        const val SIZE = 5
        const val PLAYER_HP = 99
        const val CLOCK_WARMUP = 10
        const val MEASURED_ATTACKS = 4
        /** Four attacks 6 ticks apart, and her first. */
        const val MEASURE_TICKS = 40
        const val OFF_SLACK = 3
        const val LAND_TICKS = 2
        /** specs/blue_moon.toml [estimates] block_punches. */
        const val BLOCK_PUNCHES = 3
        const val HURT = 200
        /** specs/blue_moon.toml [estimates] storm_ticks, and room. */
        const val STORM_WAIT = 40
        /** Her death seq npc_djinn_01_ending (6 ticks), the hit's tick and room. */
        const val DEATH_TICKS = 10
        /** Either special's length and its end, with room (specs/blue_moon.toml freeze_ticks, storm_ticks 30). */
        const val SPECIAL_WAIT = 60
        /** The Moons' own npcs (her, her ice blocks): their internal names' start. */
        const val MOON_NPCS = "pmoon_"
        /** The player clicks again every few ticks; in the freeze, the block from this tick on. */
        const val CLICK_TICKS = 3
        const val BLOCK_AFTER_TICKS = 12
        val attacks = mutableListOf<NpcAttackHitEvent>()
        const val BIG_HIT = 99
        /** specs/blue_moon.toml [estimates] freeze_ticks, and room. */
        const val FREEZE_WAIT = 40
        /** The arena's inside check (4 ticks) and the reset, with room. */
        const val RESET_TICKS = 8
        /** The Neypotzli antechamber, outside her chamber. */
        val OUTSIDE = CoordGrid(1440, 9653, 0)
        const val MELEE_HIT = 10
        const val CHEST = "chest_sun01_default01"
        /** The Lunar Chest's own (south-west) tile (loc 51346, 3x3), and one beside it, south of it. */
        val CHEST_AT = CoordGrid(1512, 9579, 0)
        val CHEST_NEAR = CoordGrid(1512, 9578, 0)
        /** Ticks to watch her with the player under her: her chase and step-away, with room. */
        const val UNDER_TICKS = 12
        const val SURE_HIT = "BlueMoonFightTest"
        const val CLAIM_TICKS = 6
        val BURNS = listOf(1, 2, 4, 8, 16, 16)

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
                LunarChestScript::class,
                BossSpecEngineScript::class,
                BossArenaScript::class,
                BossMovesScript::class,
                MoonsOfPerilScript::class,
            )
    }
}
