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
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.combat.commons.types.RangedAttackType
import org.rsmod.api.combat.manager.PlayerAttackManager
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.freeze.stun
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.poison.cureVenom
import org.rsmod.api.player.poison.isVenomed
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.araxxor.AraxxorBrood
import org.rsmod.content.bosses.araxxor.AraxxorScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.varp.VarpTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Araxxor (specs/araxxor.toml) with the real combat scripts, the boss engine and the toolkit's moves, in his chamber's
 * coordinates on an empty test map: his Acid Drip leaves an acid pool under the player; Slayer 92 wounds him and 91
 * doesn't (Wiki: "requiring level 92 Slayer ... to kill"); the boss tunnel refuses a player without Priest in Peril
 * (Morytania) and lets one with it in; the chamber's tunnel leads out.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AraxxorFightTest {
    class Deps
    @Inject
    constructor(
        val ai: AiPlayerInteractions,
        val varpTypes: VarpTypeList,
        val index: AreaIndex,
        val npcs: NpcList,
        val collision: CollisionFlagMap,
        val attacks: PlayerAttackManager,
    )

    @Test
    fun GameTestState.`his acid drip leaves an acid pool under the player`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            BossSpecEngine.alwaysTrigger = true
            BossSpecEngine.forceSpecial = "acid_drip"
            BossSpecEngine.fired.clear()
            try {
                boss.opPlayer2(player, deps.ai)
                heldUntil({ "araxxor:acid_drip" in BossSpecEngine.fired }, timeoutTicks = 20) {
                    "no acid drip; ${state(boss)}"
                }
            } finally {
                BossSpecEngine.alwaysTrigger = false
                BossSpecEngine.forceSpecial = null
            }
            heldUntil({ poolAt(SPOT) }, timeoutTicks = POOL_TICKS) {
                "no acid pool under the player; ${state(boss)}"
            }
        }

    /**
     * The Acid Drip goes from wherever the player stands: from a tile diagonal to him and from 4 tiles off (a melee
     * style would have kept it to the tiles cardinally next to him; the Wiki names no such limit).
     */
    @Test
    fun GameTestState.`his acid drip reaches a player diagonal to him and one far off`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            for (at in listOf(DIAGONAL, SPOT.translate(-4, 0))) {
                player.placeAt(at)
                BossSpecEngine.alwaysTrigger = true
                BossSpecEngine.forceSpecial = "acid_drip"
                BossSpecEngine.fired.clear()
                try {
                    boss.opPlayer2(player, deps.ai)
                    heldUntil({ "araxxor:acid_drip" in BossSpecEngine.fired }, timeoutTicks = ATTACK_TICKS * 2) {
                        player.placeAt(at)
                        "no acid drip at $at; ${state(boss)}"
                    }
                } finally {
                    BossSpecEngine.alwaysTrigger = false
                    BossSpecEngine.forceSpecial = null
                }
                // Where he stood as it fired: he may have walked up, so the gap is checked then, not from the start.
                val (dx, dz) = gap(boss, player.coords)
                if (at == DIAGONAL) check(dx == 1 && dz == 1) { "the drip fired with the player $dx,$dz off him, not diagonal" }
                else check(maxOf(dx, dz) >= FAR_GAP) { "the drip fired with the player $dx,$dz off him, not $FAR_GAP or more" }
                heldUntil({ poolAt(at) }, timeoutTicks = POOL_TICKS) {
                    "no acid pool under the player at $at; ${state(boss)}"
                }
            }
        }

    /** An acidic araxyte's death leaves acid pools round where it died (13 within 3 tiles). */
    @Test
    fun GameTestState.`an acidic araxyte's death leaves acid pools round it`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            boss.opPlayer2(player, deps.ai)
            heldUntil({ AraxxorBrood.standardAttacks(boss) >= 1 }, timeoutTicks = ATTACK_TICKS) { "no attack; ${state(boss)}" }
            // The red egg destroyed: the green one, an acidic araxyte, hatches on his 3rd standard attack.
            AraxxorBrood.eggs(boss)[0].queueHit(player, 1, HitType.Typeless, AraxxorScript.EGG_HP)
            heldUntil({ AraxxorBrood.araxytes(boss).isNotEmpty() }, timeoutTicks = ATTACK_TICKS * 3) { "no hatch; ${state(boss)}" }
            val acidic = AraxxorBrood.araxytes(boss).single()
            check(acidic.type.internalName == AraxxorScript.ACIDIC) { "hatched ${acidic.type.internalName}, not the acidic" }
            // Stunned so it can't step before the hit lands: the pools are counted round this tile. Not in its hatch tick,
            // where the stun did nothing and it stepped off (CI 51763508758).
            advance(ticks = 1)
            check(acidic.stun(DEATH_TICKS)) { "the acidic araxyte couldn't be stunned" }
            val at = acidic.coords
            credit(acidic)
            acidic.queueHit(player, 1, HitType.Typeless, AraxxorScript.ARAXYTE_HP)
            val s = AraxxorScript.ACID_SPREAD
            val square = (-s..s).flatMap { dx -> (-s..s).map { dz -> at.translate(dx, dz) } }
            fun pools(): Int = square.count { poolAt(it) }
            // 13, or every floor tile of the square if it has fewer (by a wall a pool never forms off the floor).
            val floor = square.count { deps.collision[it.x, it.z, it.level] and AraxxorScript.BLOCKED == 0 }
            val owed = minOf(AraxxorScript.ACID_POOLS, floor)
            check(owed > 0) { "no floor round $at" }
            heldUntil({ pools() >= owed }, timeoutTicks = DEATH_TICKS) {
                "${pools()} acid pools round $at, not $owed ($floor floor tiles); ${state(boss)}"
            }
            check(acidic.coords == at) { "the acidic araxyte stepped from $at to ${acidic.coords} before it died" }
        }

    @Test
    fun GameTestState.`nine eggs come with him, red green white clockwise from the south-east`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            boss.opPlayer2(player, deps.ai)
            heldUntil({ AraxxorBrood.standardAttacks(boss) >= 1 }, timeoutTicks = ATTACK_TICKS) { "no attack; ${state(boss)}" }
            val eggs = AraxxorBrood.eggs(boss)
            val names = eggs.map { it.type.internalName }
            val order = listOf("araxxor_minion_egg_explode", "araxxor_minion_egg_venom", "araxxor_minion_egg_mirrorback")
            check(names == List(9) { order[it % 3] }) { "eggs: $names" }
            check(eggs.map { it.coords } == AraxxorScript.EGG_OFFSETS.map { (dx, dz) -> AraxxorScript.EGG_CENTRE.translate(dx, dz) }) {
                "egg tiles: ${eggs.map { it.coords }}"
            }
            check(eggs.all { it.hitpoints == AraxxorScript.EGG_HP }) { "egg hitpoints: ${eggs.map { it.hitpoints }}" }
            check(AraxxorBrood.araxytes(boss).isEmpty()) { "araxytes before any hatched: ${AraxxorBrood.araxytes(boss)}" }
        }

    /**
     * The eggs' tick table: the first hatches on his 3rd standard attack (its damage carried over), the next on his 9th;
     * an egg the player destroyed is skipped. Eggs never fight back.
     */
    @Test
    fun GameTestState.`eggs hatch on his 3rd and 9th standard attacks, damage carried over, a destroyed egg skipped`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            boss.opPlayer2(player, deps.ai)
            heldUntil({ AraxxorBrood.standardAttacks(boss) >= 1 }, timeoutTicks = ATTACK_TICKS) { "no attack; ${state(boss)}" }
            val (red, green, white) = AraxxorBrood.eggs(boss).take(3)
            red.hitpoints = AraxxorScript.EGG_HP - EGG_DAMAGE
            green.queueHit(player, 1, HitType.Typeless, AraxxorScript.EGG_HP)
            // Its hitpoints the tick before it hatches: an egg regenerates as any npc does.
            var eggHp = red.hitpoints
            heldUntil({
                if (red.isSlotAssigned) eggHp = red.hitpoints
                AraxxorBrood.araxytes(boss).isNotEmpty()
            }, timeoutTicks = ATTACK_TICKS * 3) { "no hatch; ${state(boss)}" }
            check(AraxxorBrood.standardAttacks(boss) == 3) { "the first hatched on standard attack ${AraxxorBrood.standardAttacks(boss)}" }
            val first = AraxxorBrood.araxytes(boss).single()
            check(first.type.internalName == "araxxor_minion_explode") { "the south-east egg hatched ${first.type.internalName}" }
            // The egg's damage carried over (a regeneration on the hatch tick itself may give one back).
            val owed = AraxxorScript.EGG_HP - eggHp
            val carried = AraxxorScript.ARAXYTE_HP - first.hitpoints
            check(owed > 0 && carried in (owed - 1)..owed) { "its hitpoints: ${first.hitpoints}, the egg had $eggHp of ${AraxxorScript.EGG_HP}" }
            check(!green.isSlotAssigned) { "the destroyed egg is still there" }
            heldUntil({ AraxxorBrood.araxytes(boss).any { it.type.internalName == "araxxor_minion_mirrorback" } }, timeoutTicks = ATTACK_TICKS * 8) {
                "no mirrorback; ${state(boss)}"
            }
            check(AraxxorBrood.standardAttacks(boss) == 9) { "the second hatched on standard attack ${AraxxorBrood.standardAttacks(boss)}" }
            check(!white.isSlotAssigned) { "the white egg is still there after hatching" }
            check(AraxxorBrood.eggs(boss).size == 6) { "eggs left: ${AraxxorBrood.eggs(boss).size}" }
        }

    @Test
    fun GameTestState.`nothing he summoned is left after his death`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            boss.opPlayer2(player, deps.ai)
            heldUntil({ AraxxorBrood.araxytes(boss).isNotEmpty() }, timeoutTicks = ATTACK_TICKS * 3) { "no hatch; ${state(boss)}" }
            val summoned = AraxxorBrood.summoned(boss)
            check(summoned.size == 9) { "summoned before his death: ${summoned.size}" }
            boss.hitpoints = 1
            credit(boss)
            boss.queueHit(player, 1, HitType.Typeless, 1)
            heldUntil({ summoned.none { it.isSlotAssigned } }, timeoutTicks = DEATH_TICKS) {
                "still out after his death: ${summoned.filter { it.isSlotAssigned }.map { it.type.internalName }}; ${state(boss)}"
            }
            check(AraxxorBrood.summoned(boss).isEmpty()) { "the fight still lists ${AraxxorBrood.summoned(boss)}" }
        }

    @Test
    fun GameTestState.`below 25 percent he enrages and cleaves`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            val type = boss.type
            BossSpecEngine.fired.clear()
            boss.hitpoints = boss.baseHitpointsLvl * 24 / 100
            boss.opPlayer2(player, deps.ai)
            heldUntil({ "araxxor:cleave" in BossSpecEngine.fired }, timeoutTicks = ATTACK_TICKS * 2) { "no cleave; ${state(boss)}" }
            check(boss.baseDefenceLvl == type.defence + 35) { "defence ${boss.baseDefenceLvl}, his type's ${type.defence}" }
            check(boss.baseMagicLvl == type.magic + 28) { "magic ${boss.baseMagicLvl}, his type's ${type.magic}" }
            check(boss.baseRangedLvl == type.ranged + 31) { "ranged ${boss.baseRangedLvl}, his type's ${type.ranged}" }
            check("Skree!" in ObservedNpcInfo.said) { "he never said Skree!: ${ObservedNpcInfo.said}" }
        }

    /**
     * The cleave: a 1x3 line across his target (west of him: the tiles north and south too) for 0-38, and its pools.
     * Two more players stand on the line's side tiles, one with Protect from Melee: over [CLEAVES] cleaves the one
     * without takes real damage, and the prayer cuts it (66%) but lets some through. Both stand on the same pools, so the difference is the
     * cleave's. The eggs go first, so no araxyte joins in.
     */
    @Test
    fun GameTestState.`the cleave hits a 1x3 line across the player for up to 38 and leaves pools on it`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            BossSpecEngine.fired.clear()
            boss.hitpoints = boss.baseHitpointsLvl * 24 / 100
            val north = sidePlayer(SPOT.translate(0, 1))
            val south = sidePlayer(SPOT.translate(0, -1))
            VarPlayerIntMapSetter.set(south, varbits.protect_from_melee, 1)
            // No venom on the side tiles: its hits would pass for a cleave's below.
            for (side in listOf(north, south)) side.cureVenom(CLEAVE_TICKS * 2)
            boss.opPlayer2(player, deps.ai)
            heldUntil({ "araxxor:cleave" in BossSpecEngine.fired }, timeoutTicks = ATTACK_TICKS * 2) { "no cleave; ${state(boss)}" }
            for (egg in AraxxorBrood.eggs(boss)) egg.queueHit(player, 1, HitType.Typeless, AraxxorScript.EGG_HP)
            val line = listOf(SPOT.translate(0, -1), SPOT, SPOT.translate(0, 1))
            var bare = 0
            var prayed = 0
            var biggest = 0
            // Ticks the prayed side took more than a pool can deal (one pool a tile): only a cleave does that.
            var prayedCleaves = 0
            fun tick() {
                holdPlayer()
                advance(ticks = 1)
                val n = 99 - north.hitpoints
                val s = 99 - south.hitpoints
                bare += n
                prayed += s
                biggest = maxOf(biggest, n)
                if (s > POOL_MAX) prayedCleaves++
                for (side in listOf(north, south)) side.setCurrentLevel(stats.hitpoints, 99)
            }
            var ticks = 0
            while (BossSpecEngine.fired.count { it == "araxxor:cleave" } < CLEAVES + 1 && ticks < CLEAVE_TICKS) {
                tick()
                ticks++
            }
            repeat(AraxxorScript.CLEAVE_LAND_TICKS + 1) { tick() }
            check(AraxxorBrood.araxytes(boss).isEmpty()) { "an araxyte joined in: ${AraxxorBrood.araxytes(boss)}" }
            check(biggest <= AraxxorScript.CLEAVE_MAX + POOL_MAX) { "one tick took $biggest on the side tile" }
            check(bare - prayed >= CLEAVES * 4) { "over $CLEAVES cleaves: $bare on the side tile, $prayed with Protect from Melee" }
            // The prayer cuts the cleave, it doesn't stop it: a prayed cleave of 7+ (a roll of 21+ of 38, 18 in 39)
            // shows over the pool's 6. Missed by all 12: (21/39)^12, about 1 in 1700.
            check(prayedCleaves >= 1) { "the cleave never got through Protect from Melee in $CLEAVES cleaves ($prayed in all, pools included)" }
            val pooled = line.filter { t -> poolAt(t) }
            check(pooled == line) { "pools on the line: $pooled of $line; ${state(boss)}" }
        }

    /** Enraged he attacks every 4 ticks, not 6 (Wiki: "his attack speed increases from 6 ticks to 4 ticks"). */
    @Test
    fun GameTestState.`enraged he cleaves every 4 ticks`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            BossSpecEngine.fired.clear()
            boss.hitpoints = boss.baseHitpointsLvl * 24 / 100
            boss.opPlayer2(player, deps.ai)
            val at = ArrayList<Pair<String, Int>>()
            var seen = 0
            var ticks = 0
            while (at.size < 5 && ticks < ATTACK_TICKS * 6) {
                holdPlayer()
                advance(ticks = 1)
                ticks++
                val fired = BossSpecEngine.fired.filter { it.startsWith("araxxor:") }
                for (name in fired.drop(seen)) at += name to mapClock.cycle
                seen = fired.size
            }
            val gaps = at.zipWithNext().filter { (a, b) -> a.first == "araxxor:cleave" && b.first == "araxxor:cleave" }.map { (a, b) -> b.second - a.second }
            check(gaps.size >= 2 && gaps.all { it == ENRAGED_SPEED }) { "cleave to cleave: $gaps ticks; fired at $at" }
        }

    /** A mirrorback out takes 20% of a player's hit on him (Wiki), and that player gets half of it back. */
    @Test
    fun GameTestState.`a mirrorback takes a fifth of the player's hit on him`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            boss.opPlayer2(player, deps.ai)
            heldUntil({ AraxxorBrood.standardAttacks(boss) >= 1 }, timeoutTicks = ATTACK_TICKS) { "no attack; ${state(boss)}" }
            // The green (2nd) egg destroyed: the white one, a mirrorback, hatches on his 9th standard attack.
            val green = AraxxorBrood.eggs(boss)[1]
            green.queueHit(player, 1, HitType.Typeless, AraxxorScript.EGG_HP)
            heldUntil({ mirrorback(boss) != null }, timeoutTicks = ATTACK_TICKS * 10) { "no mirrorback; ${state(boss)}" }
            val mirrorback = checkNotNull(mirrorback(boss))
            holdPlayer()
            // The hit from a second player he isn't fighting: the recoil (half of what the mirrorback took) is all
            // they lose.
            val attacker = sidePlayer(SPOT.translate(-3, 0))
            val bossBefore = boss.hitpoints
            val mirrorBefore = mirrorback.hitpoints
            boss.queueHit(attacker, 1, HitType.Typeless, PLAYER_HIT)
            advance(ticks = 3)
            val redirected = PLAYER_HIT * AraxxorScript.REDIRECT_PERCENT / 100
            val recoil = redirected * AraxxorScript.RECOIL_PERCENT / 100
            check(mirrorBefore - mirrorback.hitpoints == redirected) { "the mirrorback took ${mirrorBefore - mirrorback.hitpoints}, not $redirected" }
            check(bossBefore - boss.hitpoints == PLAYER_HIT - redirected) { "he took ${bossBefore - boss.hitpoints}, not ${PLAYER_HIT - redirected}" }
            check(99 - attacker.hitpoints == recoil) { "the attacker lost ${99 - attacker.hitpoints}, not the recoil $recoil" }
        }

    /**
     * Strategies: "Attacking the spider directly with a melee weapon will result in the player taking 50% of the damage
     * they deal to it as recoil": a killing blow deals what hitpoints it had left, so its recoil is half of those, not half
     * of the whole roll.
     */
    @Test
    fun GameTestState.`a melee blow that kills a mirrorback recoils half of what it had left`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            boss.opPlayer2(player, deps.ai)
            heldUntil({ AraxxorBrood.standardAttacks(boss) >= 1 }, timeoutTicks = ATTACK_TICKS) { "no attack; ${state(boss)}" }
            val green = AraxxorBrood.eggs(boss)[1]
            green.queueHit(player, 1, HitType.Typeless, AraxxorScript.EGG_HP)
            heldUntil({ mirrorback(boss) != null }, timeoutTicks = ATTACK_TICKS * 10) { "no mirrorback; ${state(boss)}" }
            val mirrorback = checkNotNull(mirrorback(boss))
            holdPlayer()
            val attacker = sidePlayer(mirrorback.coords.translate(-1, 0))
            val left = mirrorback.hitpoints
            mirrorback.queueHit(attacker, 1, HitType.Melee, left + OVERKILL)
            advance(ticks = 3)
            check(mirrorback.hitpoints <= 0 || !mirrorback.isSlotAssigned) { "the mirrorback lived: ${mirrorback.hitpoints}" }
            val recoil = left * AraxxorScript.RECOIL_PERCENT / 100
            check(99 - attacker.hitpoints == recoil) {
                "the attacker lost ${99 - attacker.hitpoints}, not half of the $left it had left ($recoil); attacker at ${attacker.coords}, mirrorback at ${mirrorback.coords}"
            }
        }

    /** The first araxyte, a ruptura, walks up and explodes: gone from the fight, and its blast hurts him and a player beside it. */
    @Test
    fun GameTestState.`the ruptura explodes beside the player and hurts him too`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            val full = boss.hitpoints
            boss.opPlayer2(player, deps.ai)
            heldUntil({ AraxxorBrood.araxytes(boss).isNotEmpty() }, timeoutTicks = ATTACK_TICKS * 3) { "no hatch; ${state(boss)}" }
            val ruptura = AraxxorBrood.araxytes(boss).single()
            check(ruptura.type.internalName == AraxxorScript.RUPTURA) { "the first hatched ${ruptura.type.internalName}" }
            // A second player beside his target: the blast reaches them (3 tiles), and he never attacks them.
            val beside = sidePlayer(SPOT.translate(-1, 0))
            heldUntil({ !ruptura.isSlotAssigned }, timeoutTicks = RUPTURA_TICKS) {
                "the ruptura didn't explode; ruptura at ${ruptura.coords} interaction=${ruptura.interaction}; ${state(boss)}"
            }
            check(AraxxorBrood.araxytes(boss).isEmpty()) { "still in the fight: ${AraxxorBrood.araxytes(boss)}" }
            // The player never attacked: all he lost is the blast's.
            advance(ticks = 2)
            check(boss.hitpoints < full) { "the blast didn't hurt him: ${boss.hitpoints} of $full" }
            check(beside.hitpoints < 99) { "the blast didn't hurt the player beside: ${beside.hitpoints}" }
        }

    /** The player dies with an araxyte out: the arena resets (on_death), nothing he summoned is left. */
    @Test
    fun GameTestState.`a player's death with an araxyte out leaves nothing he summoned`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class, PlayerDeathScript::class) { deps ->
            val boss = enterArena(deps)
            boss.opPlayer2(player, deps.ai)
            heldUntil({ AraxxorBrood.araxytes(boss).isNotEmpty() }, timeoutTicks = ATTACK_TICKS * 3) { "no hatch; ${state(boss)}" }
            val summoned = AraxxorBrood.summoned(boss)
            player.queueHit(delay = 1, type = HitType.Typeless, damage = PLAYER_HP * 4)
            advanceUntil({ summoned.none { it.isSlotAssigned } }, timeoutTicks = DEATH_TICKS * 2) {
                "still out after the player's death: ${summoned.filter { it.isSlotAssigned }.map { it.type.internalName }}; at ${player.coords}"
            }
        }

    /** The player logs out with an araxyte out: the arena resets (on_logout), nothing he summoned is left. */
    @Test
    fun GameTestState.`a logout with an araxyte out leaves nothing he summoned`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            val boss = setUp(deps)
            boss.opPlayer2(player, deps.ai)
            heldUntil({ AraxxorBrood.araxytes(boss).isNotEmpty() }, timeoutTicks = ATTACK_TICKS * 3) { "no hatch; ${state(boss)}" }
            val summoned = AraxxorBrood.summoned(boss)
            relog()
            advance(ticks = 2)
            val left = summoned.filter { it.isSlotAssigned }.map { it.type.internalName }
            check(left.isEmpty()) { "still out after a logout: $left; at ${player.coords}" }
        }

    /**
     * A second kill: after his death the arena brings him back (respawn_ticks, the player still inside: the same npc, respawned) with nine
     * eggs again, and his count starts over.
     */
    @Test
    fun GameTestState.`a second araxxor after a kill has nine fresh eggs and hatches on his 3rd attack again`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            val first = enterArena(deps)
            first.opPlayer2(player, deps.ai)
            heldUntil({ AraxxorBrood.araxytes(first).isNotEmpty() }, timeoutTicks = ATTACK_TICKS * 3) { "no hatch; ${state(first)}" }
            val summoned = AraxxorBrood.summoned(first)
            first.hitpoints = 1
            credit(first)
            first.queueHit(player, 1, HitType.Typeless, 1)
            // His kill clears what he summoned (NpcKilledEvent, after his death): he may already be back (the same npc).
            heldUntil({ summoned.none { it.isSlotAssigned } }, timeoutTicks = DEATH_TICKS) {
                "the first fight is still out; ${state(first)}"
            }
            var second: Npc? = null
            heldUntil({ second = arenaBoss(deps, except = null); second != null }, timeoutTicks = RESPAWN_TICKS) {
                "the arena brought no second Araxxor; at ${player.coords}"
            }
            val next = checkNotNull(second)
            next.infoProtocol = ObservedNpcInfo
            next.opPlayer2(player, deps.ai)
            heldUntil({ AraxxorBrood.standardAttacks(next) >= 1 }, timeoutTicks = ATTACK_TICKS) { "no attack; ${state(next)}" }
            check(AraxxorBrood.eggs(next).size == 9) { "eggs of the second: ${AraxxorBrood.eggs(next).size}" }
            heldUntil({ AraxxorBrood.araxytes(next).isNotEmpty() }, timeoutTicks = ATTACK_TICKS * 3) { "no hatch; ${state(next)}" }
            check(AraxxorBrood.standardAttacks(next) == 3) { "the second hatched on standard attack ${AraxxorBrood.standardAttacks(next)}" }
        }

    @Test
    fun GameTestState.`his ranged drains 9 percent Defence and his magic 9 percent Prayer`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            player.setBaseLevel(stats.defence, 99)
            player.setCurrentLevel(stats.defence, 99)
            player.placeAt(SPOT.translate(-4, 0))
            boss.opPlayer2(player, deps.ai)
            heldUntil({ player.stat(stats.defence) < 99 && player.stat(stats.prayer) < 99 }, timeoutTicks = DRAIN_TICKS) {
                "defence ${player.stat(stats.defence)} prayer ${player.stat(stats.prayer)}; ${state(boss)}"
            }
            // 9% of 99, rounded down: 8 a hit.
            check((99 - player.stat(stats.defence)) % 8 == 0) { "defence ${player.stat(stats.defence)}" }
            check((99 - player.stat(stats.prayer)) % 8 == 0) { "prayer ${player.stat(stats.prayer)}" }
        }

    @Test
    fun GameTestState.`his hits can venom`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            BossSpecEngine.alwaysTrigger = true
            try {
                boss.opPlayer2(player, deps.ai)
                heldUntil({ player.isVenomed }, timeoutTicks = ATTACK_TICKS * 6) { "not venomed; ${state(boss)}" }
            } finally {
                BossSpecEngine.alwaysTrigger = false
            }
        }

    @Test
    fun GameTestState.`Slayer 92 wounds him and 91 doesn't`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val boss = setUp(deps)
            for (stat in listOf(stats.attack, stats.strength)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            player.setBaseLevel(stats.slayer, SLAYER_LEVEL - 1)
            player.setCurrentLevel(stats.slayer, SLAYER_LEVEL - 1)
            player.opNpc2(boss)
            // slayer_req 92 on his npc type (cache enricher npcs.toml); checked as the first swing is due.
            // advance() clears the captured messages before each tick: gather them tick by tick.
            val full = boss.baseHitpointsLvl
            var told = false
            repeat(SLAYER_TICKS) {
                holdPlayer()
                advance(ticks = 1)
                if (!told) told = runCatching { assertMessageSent(SLAYER_MESSAGE) }.isSuccess
            }
            check(boss.hitpoints == full) { "Slayer 91 wounded him; ${state(boss)}" }
            check(told) { "no Slayer message at 91 in $SLAYER_TICKS ticks; ${state(boss)}" }
            player.setBaseLevel(stats.slayer, SLAYER_LEVEL)
            player.setCurrentLevel(stats.slayer, SLAYER_LEVEL)
            player.opNpc2(boss)
            var ticks = 0
            while (boss.hitpoints == full && ticks < KILL_TICKS) {
                holdPlayer()
                advance(ticks = 1)
                ticks++
            }
            check(boss.hitpoints < full) { "Slayer 92 never wounded him in $KILL_TICKS ticks; ${state(boss)}" }
        }

    /** The boss tunnel (its stand-in, placed on login) refuses a player without Priest in Peril; with it, in; out by the chamber's tunnel. */
    @Test
    fun GameTestState.`the boss tunnel needs priest in peril, and the chamber's tunnel leads out`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            allocArena()
            for (at in listOf(BOSS_TUNNEL, CHAMBER_TUNNEL)) allocZoneCollision(at)
            placeMapLoc(BOSS_TUNNEL, locType("araxxor_boss_tunnel_multi"), LocShape.CentrepieceStraight, LocAngle.West)
            placeMapLoc(CHAMBER_TUNNEL, locType("araxxor_cave_outer_tunnel_multi_4"), LocShape.CentrepieceStraight, LocAngle.West)
            val priest = deps.varpTypes.values.first { it.internalName == "priestperil" }
            VarPlayerIntMapSetter.set(player, priest, PRIEST_IN_PERIL_DONE - 1)
            player.placeAt(EXIT_LAND)
            relog()
            advance(ticks = 2)
            val tunnel = placed(BOSS_TUNNEL, "araxxor_boss_tunnel_op")
            val out = placed(CHAMBER_TUNNEL, "araxxor_cave_outer_tunnel_op_4")
            advance(ticks = 8)
            player.opLoc1(tunnel)
            var refused = false
            repeat(OP_TICKS) {
                advance(ticks = 1)
                if (!refused) refused = runCatching { assertMessageSent(REFUSAL) }.isSuccess
            }
            check(!inside()) { "in without Priest in Peril: at ${player.coords}" }
            check(refused) { "no \"$REFUSAL\" without Priest in Peril" }
            VarPlayerIntMapSetter.set(player, priest, PRIEST_IN_PERIL_DONE)
            player.opLoc1(tunnel)
            advanceUntil({ inside() }, timeoutTicks = OP_TICKS) { "Squeeze-through didn't lead in with Priest in Peril: at ${player.coords}" }
            player.opLoc1(out)
            advanceUntil({ player.coords.x in 3657..3659 && player.coords.z in 9813..9815 }, timeoutTicks = OP_TICKS) {
                "the chamber's tunnel didn't lead out: at ${player.coords}"
            }
        }

    @Test
    fun GameTestState.`a crush or heavy ranged attack on a hatched araxyte always deals the player's max hit`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            prepare(deps)
            // Attack 1: his normal roll misses often, so a miss turned into a max hit shows.
            player.setBaseLevel(stats.attack, 1)
            player.setCurrentLevel(stats.attack, 1)
            player.setBaseLevel(stats.ranged, 1)
            player.setCurrentLevel(stats.ranged, 1)
            player.setBaseLevel(stats.strength, 99)
            player.setCurrentLevel(stats.strength, 99)
            for (name in listOf(AraxxorScript.ACIDIC, AraxxorScript.MIRRORBACK, AraxxorScript.RUPTURA)) {
                val araxyte = spawnNpc(SPOT.translate(-3, 0), npcTypes.values.first { it.internalName == name })
                val melee = meleeRolls(deps, araxyte, MeleeAttackType.Crush)
                val max = deps.attacks.calculateMeleeMaxHit(player, araxyte, MeleeAttackType.Crush, null, 1.0)
                check(max > 1 && melee.all { it == max }) { "$name, crush (no gear: crush ties highest): max $max, rolled ${melee.toSet()}" }
                val ranged = rangedRolls(deps, araxyte, RangedAttackType.Heavy)
                val rangedMax = deps.attacks.calculateRangedMaxHit(player, araxyte, RangedAttackType.Heavy, null, 1.0, 0)
                check(ranged.all { it == rangedMax }) { "$name, heavy ranged: max $rangedMax, rolled ${ranged.toSet()}" }
                // Not crush, not heavy: the normal rolls, misses among them.
                val stab = meleeRolls(deps, araxyte, MeleeAttackType.Stab)
                check(0 in stab) { "$name, stab: never missed at Attack 1 in ${ROLLS} rolls: ${stab.toSet()}" }
                val standard = rangedRolls(deps, araxyte, RangedAttackType.Standard)
                check(0 in standard) { "$name, standard ranged: never missed in ${ROLLS} rolls: ${standard.toSet()}" }
                npcRepo.del(araxyte, Int.MAX_VALUE)
            }
        }

    @Test
    fun GameTestState.`the max hit needs crush as the highest attack bonus, except with the noxious halberd`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            prepare(deps)
            player.setBaseLevel(stats.attack, 1)
            player.setCurrentLevel(stats.attack, 1)
            player.setBaseLevel(stats.strength, 99)
            player.setCurrentLevel(stats.strength, 99)
            val ruptura = spawnNpc(SPOT.translate(-3, 0), npcTypes.values.first { it.internalName == AraxxorScript.RUPTURA })
            // A dragon dagger: stab and slash above crush, so a crush attack with it rolls as normal.
            player.worn[Wearpos.RightHand.slot] = InvObj(objTypes.values.first { it.internalName == "dragon_dagger" })
            val dagger = meleeRolls(deps, ruptura, MeleeAttackType.Crush)
            check(0 in dagger) { "crush below stab and slash: never missed: ${dagger.toSet()}" }
            // The noxious halberd: every melee attack, its stab included.
            val halberd = objTypes.values.firstOrNull { it.internalName == AraxxorScript.NOXIOUS_HALBERD }
            checkNotNull(halberd) { "no ${AraxxorScript.NOXIOUS_HALBERD} in the obj types" }
            player.worn[Wearpos.RightHand.slot] = InvObj(halberd)
            val max = deps.attacks.calculateMeleeMaxHit(player, ruptura, MeleeAttackType.Stab, null, 1.0)
            val stab = meleeRolls(deps, ruptura, MeleeAttackType.Stab)
            check(stab.all { it == max }) { "noxious halberd, stab: max $max, rolled ${stab.toSet()}" }
        }

    @Test
    fun GameTestState.`eggs and Araxxor himself are never max hit`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            prepare(deps)
            player.setBaseLevel(stats.attack, 1)
            player.setCurrentLevel(stats.attack, 1)
            player.setBaseLevel(stats.strength, 99)
            player.setCurrentLevel(stats.strength, 99)
            val egg = spawnNpc(SPOT.translate(-3, 0), npcTypes.values.first { it.internalName == "araxxor_minion_egg_explode" })
            val onEgg = meleeRolls(deps, egg, MeleeAttackType.Crush)
            check(0 in onEgg) { "an egg, crush: never missed: ${onEgg.toSet()}" }
            val boss = spawnBoss()
            val onHim = meleeRolls(deps, boss, MeleeAttackType.Crush)
            check(0 in onHim) { "Araxxor, crush: never missed: ${onHim.toSet()}" }
        }

    /** [ROLLS] melee attacks of [type] as PlayerAttackManager.rollMeleeDamage rolls them: 0 for a miss. */
    private fun GameTestScope.meleeRolls(deps: Deps, target: Npc, type: MeleeAttackType): List<Int> =
        with(deps.attacks) {
            (1..ROLLS).map {
                val hit = rollMeleeAccuracy(player, target, type, null, type, 1.0)
                if (hit) rollMeleeMaxHit(player, target, type, null, 1.0) else 0
            }
        }

    /** [ROLLS] ranged attacks of [type] as PlayerAttackManager.rollRangedDamage rolls them: 0 for a miss. */
    private fun GameTestScope.rangedRolls(deps: Deps, target: Npc, type: RangedAttackType): List<Int> =
        with(deps.attacks) {
            (1..ROLLS).map {
                val hit = rollRangedAccuracy(player, target, type, null, type, 1.0)
                if (hit) rollRangedMaxHit(player, target, type, null, 1.0, 0) else 0
            }
        }

    private fun GameTestScope.inside(): Boolean = player.coords.x in 3615..3647 && player.coords.z in 9795..9832

    private fun GameTestScope.locType(name: String) = findLocTypes { it.internalName == name }.first()

    private fun GameTestScope.placed(at: CoordGrid, name: String): BoundLocInfo {
        val type = locType(name)
        val loc = findLocs(at).firstOrNull { it.id == type.id }
        check(loc != null) { "no $name at $at after a login: ${findLocs(at).map { it.id }.toList()}" }
        return BoundLocInfo(loc, type)
    }

    private fun GameTestScope.pool() = locType("araxxor_acidpool")

    /** An acid pool on [tile] itself (findLocs gives the tile's whole zone). */
    private fun GameTestScope.poolAt(tile: CoordGrid): Boolean = findLocs(tile).any { it.id == pool().id && it.coords == tile }

    private fun mirrorback(boss: Npc): Npc? = AraxxorBrood.araxytes(boss).firstOrNull { it.type.internalName == AraxxorScript.MIRRORBACK }

    private fun GameTestScope.holdPlayer() {
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
    }

    /** [advanceUntil], the player healed every tick of the wait (not only once it has failed). */
    private fun GameTestScope.heldUntil(predicate: () -> Boolean, timeoutTicks: Int, message: () -> String) =
        advanceUntil({ holdPlayer(); predicate() }, timeoutTicks, message)

    /** Credits [player] with the kill of [npc], as their own attacks would (a test's queueHit credits nobody). */
    private fun GameTestScope.credit(npc: Npc) {
        npc.heroPoints(player, npc.hitpoints.coerceAtLeast(1))
    }

    private fun GameTestScope.allocArena() {
        for (dx in -24..32 step 8) for (dz in -24..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
    }

    private fun GameTestScope.setUp(deps: Deps): Npc {
        prepare(deps)
        return spawnBoss()
    }

    /** As a real player goes in: the arena's entry spawns him (on_entry) and starts its inside timer (its resets). */
    private fun GameTestScope.enterArena(deps: Deps): Npc {
        prepare(deps)
        BossArenas.enter(player, AraxxorScript.KEY)
        val boss = checkNotNull(arenaBoss(deps, except = null)) { "the entry spawned no Araxxor" }
        boss.infoProtocol = ObservedNpcInfo
        return boss
    }

    private fun arenaBoss(deps: Deps, except: Npc?): Npc? =
        deps.npcs.firstOrNull { it.type.internalName == MAIN && it !== except && it.isSlotAssigned && it.hitpoints > 0 }

    /** Another player at [at], with 99 Hitpoints; he never fights them. */
    private fun GameTestScope.sidePlayer(at: CoordGrid): Player {
        val other = registerPlayer(coords = at)
        other.setBaseLevel(stats.hitpoints, 99)
        other.setCurrentLevel(stats.hitpoints, 99)
        return other
    }

    /** How far [at] is from [boss]'s footprint along x and z (1, 1: diagonal to a corner; 0 on an axis it overlaps). */
    private fun gap(boss: Npc, at: CoordGrid): Pair<Int, Int> {
        val x = boss.coords.x
        val z = boss.coords.z
        val far = boss.size - 1
        return maxOf(x - at.x, at.x - (x + far), 0) to maxOf(z - at.z, at.z - (z + far), 0)
    }

    private fun GameTestScope.prepare(deps: Deps) {
        ObservedNpcInfo.said.clear()
        allocArena()
        // The live map marks his chamber multi-combat (multiway.json "Araxxor"); the test map has no areas. Without it
        // NvPCombatScript drops him off his target once an araxyte attacks too.
        val zones = HashSet<ZoneKey>()
        for (x in LAIR_X step 8) for (z in LAIR_Z step 8) zones += ZoneKey.from(CoordGrid(x, z, SPAWN.level))
        for (x in listOf(LAIR_X.last)) for (z in listOf(LAIR_Z.last)) zones += ZoneKey.from(CoordGrid(x, z, SPAWN.level))
        for (zone in zones) deps.index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
        player.placeAt(SPOT)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        advance(ticks = 10)
    }

    /** Araxxor at his spawn, as if the tunnel spawned him (spawn_mode on_entry). */
    private fun GameTestScope.spawnBoss(): Npc {
        val boss = spawnNpc(SPAWN, npcTypes.values.first { it.internalName == MAIN })
        boss.infoProtocol = ObservedNpcInfo
        BossArenas.adopt(boss)
        return boss
    }

    private fun GameTestScope.state(boss: Npc): String =
        "player hp=${player.hitpoints} at ${player.coords}; araxxor hp=${boss.hitpoints} at ${boss.coords} " +
            "interaction=${boss.interaction} fired=${BossSpecEngine.fired} " +
            "pools within 8: ${(-8..8).flatMap { dx -> (-8..8).map { dz -> player.coords.translate(dx, dz) } }.filter { t -> poolAt(t) }}"

    /** Every npc it is set on: active, and what they say overhead (Npc.say, never a chat message). */
    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        val said = ArrayList<String>()

        override fun isActive(): Boolean = true

        override fun setSay(text: String) {
            said += text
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
        const val MAIN = "araxxor"
        /** His spawn (spec arena.spawn; 7x7, so 3630-3636 by 9813-9819) and the player's tile just west of him. */
        val SPAWN = CoordGrid(3630, 9813)
        val SPOT = CoordGrid(3629, 9813)
        /** specs/araxxor.toml: the boss tunnel, the chamber's tunnel (both 3x4 at angle 0) and the exit land. */
        val BOSS_TUNNEL = CoordGrid(3655, 9814)
        val CHAMBER_TUNNEL = CoordGrid(3648, 9814)
        val EXIT_LAND = CoordGrid(3658, 9814)
        /** priestperil: 60 is the quest done (quest journal). */
        const val PRIEST_IN_PERIL_DONE = 60
        const val REFUSAL = "You aren't ready to face Araxxor yet."
        const val PLAYER_HP = 99
        const val SLAYER_LEVEL = 92
        const val SLAYER_TICKS = 20
        const val SLAYER_MESSAGE = "You need a higher Slayer level to know how to wound this monster."
        const val KILL_TICKS = 60
        /** The pool forms 1 tick after the drip (spec), with room. */
        const val POOL_TICKS = 6
        const val OP_TICKS = 10
        /** One attack of his (speed 6), with room for the walk in. */
        const val ATTACK_TICKS = 12
        const val EGG_DAMAGE = 10
        const val DEATH_TICKS = 15
        const val DRAIN_TICKS = 150
        /** specs/araxxor.toml: the enrage phase's speed and the cleave's. */
        const val ENRAGED_SPEED = 4
        const val PLAYER_HIT = 50
        /** A killing blow's roll beyond the hitpoints left. */
        const val OVERKILL = 20
        /** From its egg (south-east, about 14 tiles off) to the player and its blast, with room. */
        const val RUPTURA_TICKS = 40
        /** A tile diagonal to his south-west corner. */
        val DIAGONAL = CoordGrid(3629, 9812)
        /** multiway.json's "Araxxor" area: his chamber's floor. */
        val LAIR_X = 3619..3647
        val LAIR_Z = 9801..9828
        /** Cleaves counted for the side tiles, and the most ticks they may take (every 4 ticks, picked by weight). */
        /** The far drip's least gap to him (his footprint), well past a melee reach. */
        const val FAR_GAP = 4
        const val CLEAVES = 12
        const val CLEAVE_TICKS = 400
        /** An acid pool's damage a tick, at most (specs/araxxor.toml). */
        const val POOL_MAX = 6
        /** His respawn_ticks (15), with room. */
        const val RESPAWN_TICKS = 30
        /** Attacks rolled per case: at Attack 1, a normal roll misses at least once in these. */
        const val ROLLS = 200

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
                AraxxorScript::class,
            )
    }
}
