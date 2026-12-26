package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.formulas.MaxHitFormulae
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.obj.plugin.ObjTakePlugin
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.leviathan.LeviathanScript
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.BossHitOnHimEvent
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.map.collision.get
import org.rsmod.game.obj.Obj
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * The Leviathan (specs/leviathan.toml, leviathan/Leviathan.kt) in its arena, spawned by the arena (on_entry), with the
 * real combat scripts, on the test world's open floor (the real map's walls: content/quests LeviathanRouteTest).
 * Wiki "The Leviathan", "The Leviathan/Strategies":
 * - Its first volley: 3-tick shots of magic and ranged that the right prayers block fully; then a roar, the next stage.
 * - The bite beside the pool is no shot of the volley.
 * - A permanent boulder on a player's tile shoves them off it first; none on the landing by the handholds.
 * - A shadow spell stuns it for 15 ticks, its damage capped at 10; its wound (the far side) takes ranged at 65% of the
 *   max or more and magic doubled, then a special at once, the volleys set back to the 2nd stage; 25% of its health
 *   dealt by a stun sets them back too. Damage in a special is 33% lower.
 * - Lightning Barrage and Smoke Blast: their messages, their hits, their boulders, their ends.
 * - Its enrage at 180: the pathfinder in the north-west corner (the next clockwise with debris there), walking
 *   clockwise; ranged in its aura at 20% of the max or more.
 * - Every boulder (and its collision) and the pathfinder go on its death, the player's death, logout, a teleport out
 *   and the climb out; a second player who climbs in joins the fight under way, and one leaving while another stays
 *   keeps it. Poison and recoil on its wound side don't end the stun. Its kill drops loot the player picks up.
 * - Melee does nothing to it.
 */
@Execution(ExecutionMode.SAME_THREAD)
class LeviathanFightTest {
    class Deps
    @Inject
    constructor(
        val npcs: NpcList,
        val collision: CollisionFlagMap,
        val maxHits: MaxHitFormulae,
        val npcHit: NpcHitModifier,
        val objRepo: ObjRepository,
    )

    @Test
    fun GameTestState.`its first volley is magic and ranged that the right prayers block fully`() =
        fightTest { deps ->
            val fight = fight(enter(deps))
            check(fight.stage == 0 && fight.shotsLeft == script().shots(0)) { "stage ${fight.stage}, ${fight.shotsLeft} shots" }
            VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            // Its last shot roars in the same tick, and the roar's chip and debris land while that orb flies: hold the
            // roar off (shots left kept high) to see every orb of the stage land on its own.
            fight.shotsLeft = HELD_SHOTS
            val seen = ArrayList<HitType>()
            var ticks = 0
            while (seen.size < script().shots(0) || ticks < LAST_LANDS) {
                if (fight.orbs > seen.size) {
                    seen += checkNotNull(fight.lastOrb)
                    if (seen.size == script().shots(0)) ticks = 0
                }
                check(player.hitpoints == PLAYER_HP) { "an orb got through both prayers: hp ${player.hitpoints}, orbs $seen" }
                check(fight.stage == 0) { "it roared with the roar held off: orbs $seen" }
                check(++ticks <= VOLLEY_TICKS) { "${seen.size} orbs in $VOLLEY_TICKS ticks: $seen" }
                advance(ticks = 1)
            }
            println("LEVIATHAN: first volley's orbs $seen, hp ${player.hitpoints}")
            check(seen.all { it == HitType.Magic || it == HitType.Ranged }) { "an orb of neither magic nor ranged: $seen" }
        }

    @Test
    fun GameTestState.`its orbs hit a player without prayers`() =
        fightTest { deps ->
            val fight = fight(enter(deps))
            var hurt = false
            fun watch() {
                if (player.hitpoints < PLAYER_HP) hurt = true
                topUp()
            }
            advanceUntil({ watch(); fight.shotsLeft <= 1 }, timeoutTicks = VOLLEY_TICKS) { "the volley stopped at ${fight.shotsLeft} shots" }
            repeat(FLIGHT_ROOM) {
                advance(ticks = 1)
                watch()
            }
            check(hurt) { "no orb hit over ${script().shots(0) - 1} shots" }
        }

    @Test
    fun GameTestState.`the volley's end roars, drops its boulder off the player and moves to the next stage`() =
        fightTest { deps ->
            val fight = fight(enter(deps))
            val stand = player.coords
            advanceUntil({ topUp(); fight.stage == 1 }, timeoutTicks = VOLLEY_TICKS) { "no roar: stage ${fight.stage}, ${fight.shotsLeft} shots" }
            check(fight.shotsLeft == script().shots(1)) { "stage 2 has ${fight.shotsLeft} shots" }
            advanceUntil({ topUp(); stand in fight.boulders }, timeoutTicks = LAND_ROOM) { "no boulder landed on $stand: ${fight.boulders.keys}" }
            check(player.coords != stand) { "the player was left on the boulder's tile $stand" }
            check(blocked(deps, stand)) { "the boulder at $stand has no collision" }
        }

    @Test
    fun GameTestState.`the bite beside the pool is no shot of the volley`() =
        fightTest { deps ->
            val fight = fight(enter(deps))
            player.placeAt(BESIDE_POOL)
            check(LeviathanScript.nextToPool(BESIDE_POOL)) { "$BESIDE_POOL isn't beside the pool" }
            val shots = fight.shotsLeft
            var bitten = false
            repeat(BITE_TICKS) {
                advance(ticks = 1)
                check(fight.shotsLeft == shots) { "a bite counted as a shot: ${fight.shotsLeft} of $shots" }
                if (player.hitpoints < PLAYER_HP) bitten = true
                topUp()
            }
            check(bitten) { "never bitten in $BITE_TICKS ticks beside the pool" }
        }

    @Test
    fun GameTestState.`a boulder is never placed on the landing by the handholds nor on another`() =
        fightTest { deps ->
            val fight = fight(enter(deps))
            check(!script().place(fight, LeviathanScript.ENTRY_LAND)) { "a boulder went on the landing" }
            check(script().place(fight, FREE)) { "no boulder on $FREE" }
            check(!script().place(fight, FREE)) { "a second boulder on $FREE" }
        }

    @Test
    fun GameTestState.`a shadow spell stuns it 15 ticks, capped at 10, and the volley waits`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            val before = boss.hitpoints
            hit(deps, boss, HitType.Magic, BIG_HIT, objs.spell_shadow_rush)
            check(fight.stunnedUntil > 0 && fight.back == LeviathanScript.Side.East) { "not stunned facing west: ${fight.stunnedUntil} ${fight.back}" }
            advance(ticks = 1)
            check(before - boss.hitpoints == LeviathanScript.STUN_CAP) { "the stun's hit took ${before - boss.hitpoints}" }
            val shots = fight.shotsLeft
            hit(deps, boss, HitType.Magic, BIG_HIT)
            advance(ticks = 1)
            check(before - boss.hitpoints == 2 * LeviathanScript.STUN_CAP) { "a hit off its wound while stunned: ${before - boss.hitpoints} in all" }
            advance(ticks = LeviathanScript.STUN_TICKS - 3)
            check(fight.shotsLeft == shots) { "it shot while stunned" }
            advanceUntil({ fight.shotsLeft < shots }, timeoutTicks = LeviathanScript.SPEEDS[0] + 4) { "the volley didn't go on after the stun" }
        }

    @Test
    fun GameTestState.`its wound doubles magic, sets the volleys back and starts a special at 33 percent less`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            fight.stage = 4
            hit(deps, boss, HitType.Magic, 0, objs.spell_shadow_rush)
            advance(ticks = 1)
            player.placeAt(EAST)
            val before = boss.hitpoints
            hit(deps, boss, HitType.Magic, WOUND_HIT)
            advance(ticks = 1)
            check(before - boss.hitpoints == 2 * WOUND_HIT) { "its wound took ${before - boss.hitpoints}, not ${2 * WOUND_HIT}" }
            check(fight.special != null && fight.stunnedUntil < 0) { "no special after the wound" }
            check(fight.stage == 1 && fight.resets == 1) { "volleys at stage ${fight.stage + 1}, resets ${fight.resets}" }
            val inSpecial = boss.hitpoints
            hit(deps, boss, HitType.Magic, SPECIAL_HIT)
            advance(ticks = 1)
            val took = inSpecial - boss.hitpoints
            check(took == SPECIAL_HIT * (100 - LeviathanScript.SPECIAL_REDUCTION) / 100) { "a hit in its special took $took of $SPECIAL_HIT" }
        }

    @Test
    fun GameTestState.`its wound's ranged hits for 65 percent of the max or more`() =
        fightTest { deps ->
            val boss = enter(deps)
            player.setBaseLevel(stats.ranged, 99)
            player.setCurrentLevel(stats.ranged, 99)
            hit(deps, boss, HitType.Magic, 0, objs.spell_shadow_rush)
            advance(ticks = 1)
            player.placeAt(EAST)
            val max = deps.maxHits.getRangedMaxHit(player, boss, null, null, 1.0, 0)
            check(max > 0) { "no ranged max hit" }
            val before = boss.hitpoints
            hit(deps, boss, HitType.Ranged, 0)
            advance(ticks = 1)
            val took = before - boss.hitpoints
            check(took >= (max * LeviathanScript.WOUND_RANGED_MIN + 99) / 100) { "its wound's 0 ranged took $took (max $max)" }
        }

    @Test
    fun GameTestState.`a stun after 25 percent of its health sets the volleys back`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            fight.stage = 3
            fight.dealtSinceReset = boss.baseHitpointsLvl / 4
            hit(deps, boss, HitType.Magic, 0, objs.spell_shadow_rush)
            check(fight.stage == 1 && fight.resets == 1) { "stage ${fight.stage + 1}, resets ${fight.resets}" }
        }

    @Test
    fun GameTestState.`lightning barrage is told, hits the side its cone faces and ends`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            fight.lightningNext = true
            wound(deps, boss)
            awaitMessage(LeviathanScript.LIGHTNING_MESSAGE)
            val before = player.hitpoints
            advanceUntil({ player.hitpoints <= before - LeviathanScript.LIGHTNING_MIN }, timeoutTicks = LIGHTNING_HIT_TICKS) {
                "the barrage never hit the player on its cone's side: hp ${player.hitpoints}"
            }
            advanceUntil({ topUp(); fight.special == null }, timeoutTicks = LIGHTNING_TICKS) { "the barrage never ended" }
        }

    @Test
    fun GameTestState.`smoke blast is told and spits ten boulders, never leaving the player on one`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            fight.lightningNext = false
            wound(deps, boss)
            awaitMessage(LeviathanScript.SMOKE_MESSAGE)
            advanceUntil({
                topUp()
                check(player.coords !in fight.boulders) { "the player stands on a boulder at ${player.coords}" }
                fight.special == null
            }, timeoutTicks = SMOKE_TICKS) { "the blast never ended: ${fight.special?.spits} spits" }
            check(fight.boulders.isNotEmpty()) { "no boulder stayed" }
        }

    @Test
    fun GameTestState.`its enrage at 180 sends the pathfinder from the north-west clockwise`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            boss.hitpoints = LeviathanScript.ENRAGE_AT
            advanceUntil({ fight.pathfinder != null }, timeoutTicks = 4) { "no enrage at ${boss.hitpoints}" }
            val pathfinder = checkNotNull(fight.pathfinder)
            check(pathfinder.spawnCoords == LeviathanScript.CORNERS[0]) { "the pathfinder came at ${pathfinder.spawnCoords}" }
            advance(ticks = WALK_TICKS)
            topUp()
            check(pathfinder.coords.z == LeviathanScript.CORNERS[0].z && pathfinder.coords.x > LeviathanScript.CORNERS[0].x) {
                "it didn't walk east from the north-west: at ${pathfinder.coords}"
            }
            check(script().speed(fight) == LeviathanScript.ENRAGE_SPEED) { "its shots aren't 2 ticks apart" }
        }

    @Test
    fun GameTestState.`with debris in the north-west the pathfinder comes in the north-east`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            check(script().place(fight, LeviathanScript.CORNERS[0].translate(1, 1))) { "no boulder in the north-west" }
            check(script().pathfinderCorner(fight) == LeviathanScript.CORNERS[1]) { "not the north-east: ${script().pathfinderCorner(fight)}" }
        }

    @Test
    fun GameTestState.`ranged in the pathfinder's aura hits for 20 percent of the max or more`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            player.setBaseLevel(stats.ranged, 99)
            player.setCurrentLevel(stats.ranged, 99)
            boss.hitpoints = LeviathanScript.ENRAGE_AT
            advanceUntil({ fight.pathfinder != null }, timeoutTicks = 4) { "no enrage" }
            val pathfinder = checkNotNull(fight.pathfinder)
            player.placeAt(pathfinder.coords.translate(1, LeviathanScript.PATHFINDER_SIZE))
            check(script().inAura(fight, player.coords)) { "${player.coords} isn't in the aura of ${pathfinder.coords}" }
            val max = deps.maxHits.getRangedMaxHit(player, boss, null, null, 1.0, 0)
            val before = boss.hitpoints
            hit(deps, boss, HitType.Ranged, 0)
            advance(ticks = 1)
            check(before - boss.hitpoints >= (max * LeviathanScript.AURA_RANGED_MIN + 99) / 100) { "aura ranged took ${before - boss.hitpoints} (max $max)" }
        }

    @Test
    fun GameTestState.`melee does nothing to it`() =
        fightTest { deps ->
            val boss = enter(deps)
            val before = boss.hitpoints
            hit(deps, boss, HitType.Melee, BIG_HIT)
            advance(ticks = 1)
            check(boss.hitpoints == before) { "melee took ${before - boss.hitpoints}" }
        }

    @Test
    fun GameTestState.`its death clears every boulder and the pathfinder`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = boulders(deps, boss)
            boss.hitpoints = 1
            boss.heroPoints(player, 1)
            hit(deps, boss, HitType.Magic, 1)
            advance(ticks = DEATH_TICKS)
            cleared(deps, fight)
        }

    @Test
    fun GameTestState.`the player's death clears every boulder`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = boulders(deps, boss)
            player.setCurrentLevel(stats.hitpoints, 1)
            player.queueHit(boss, 1, HitType.Typeless, 1)
            advance(ticks = RESET_TICKS + DEATH_TICKS)
            cleared(deps, fight)
        }

    @Test
    fun GameTestState.`logging out clears every boulder and the player comes back outside`() =
        fightTest { deps ->
            val fight = boulders(deps, enter(deps))
            relog()
            advance(ticks = RESET_TICKS)
            cleared(deps, fight)
            check(player.coords == SAFE_LOGOUT) { "after a relog the player is at ${player.coords}" }
        }

    @Test
    fun GameTestState.`a teleport out clears every boulder`() =
        fightTest { deps ->
            val fight = boulders(deps, enter(deps))
            player.teleport(ISLAND)
            advance(ticks = RESET_TICKS)
            cleared(deps, fight)
        }

    @Test
    fun GameTestState.`the climb out by the handholds clears every boulder`() =
        fightTest { deps ->
            val fight = boulders(deps, enter(deps))
            val type = findLocTypes { it.internalName == HANDHOLDS }.first()
            val loc = placeMapLoc(HANDHOLDS_AT, type, LocShape.CentrepieceStraight, LocAngle.West)
            player.placeAt(LeviathanScript.ENTRY_LAND)
            climb(loc)
            advanceUntil({ player.coords == EXIT_LAND }, timeoutTicks = CLIMB_TICKS) { "the handholds didn't lead out: at ${player.coords}" }
            advance(ticks = RESET_TICKS)
            cleared(deps, fight)
        }

    @Test
    fun GameTestState.`a second player who climbs in joins the fight under way`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = boulders(deps, boss)
            val second = registerPlayer(OUTSIDE)
            second.placeAt(SECOND)
            prepare(second)
            BossArenas.enter(second, LeviathanScript.KEY)
            advance(ticks = 2)
            val bosses = deps.npcs.filter { it.type.internalName == MAIN && it.isSlotAssigned && it.hitpoints > 0 }
            check(bosses.size == 1 && bosses.first() === boss) { "Leviathans: ${bosses.size}" }
            check(script().fightOf(boss) === fight && fight.boulders.keys.containsAll(PLACED)) { "the fight was reset by the second player" }
            check(second in script().inside()) { "the second player isn't in the fight" }
        }

    /** Poison, venom and recoil (typeless) on its wound side don't end the stun: only an attack on its back does. */
    @Test
    fun GameTestState.`a typeless hit on its wound side doesn't end the stun`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            hit(deps, boss, HitType.Magic, 0, objs.spell_shadow_rush)
            advance(ticks = 1)
            check(fight.stunnedUntil > 0 && fight.back == LeviathanScript.Side.East) { "not stunned facing west" }
            player.placeAt(EAST)
            val before = boss.hitpoints
            hit(deps, boss, HitType.Typeless, BIG_HIT)
            advance(ticks = 1)
            check(fight.stunnedUntil > 0 && fight.special == null) { "a typeless hit on its wound side ended the stun" }
            check(before - boss.hitpoints == LeviathanScript.STUN_CAP) { "the typeless hit took ${before - boss.hitpoints}, not the cap" }
            hit(deps, boss, HitType.Magic, 1)
            advance(ticks = 1)
            check(fight.special != null && fight.stunnedUntil < 0) { "a magic hit on its back didn't end the stun" }
        }

    /** "After the wound on its back is successfully hit": a magic splash there (a hit of 0) leaves the stun running. */
    @Test
    fun GameTestState.`a magic splash on its wound leaves the stun running`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            hit(deps, boss, HitType.Magic, 0, objs.spell_shadow_rush)
            advance(ticks = 1)
            check(fight.stunnedUntil > 0 && fight.back == LeviathanScript.Side.East) { "not stunned facing west" }
            val until = fight.stunnedUntil
            player.placeAt(EAST)
            hit(deps, boss, HitType.Magic, 0)
            advance(ticks = 1)
            check(fight.stunnedUntil == until && fight.back == LeviathanScript.Side.East) { "a splash on its wound ended the stun" }
            check(fight.special == null) { "a splash on its wound started its special" }
            hit(deps, boss, HitType.Magic, 1)
            advance(ticks = 1)
            check(fight.special != null && fight.stunnedUntil < 0) { "a landed magic hit on its wound didn't end the stun" }
        }

    @Test
    fun GameTestState.`its kill drops loot the player picks up`() =
        fightTest(ObjTakePlugin::class) { deps ->
            val boss = enter(deps)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
            boss.hitpoints = 1
            boss.heroPoints(player, 1)
            hit(deps, boss, HitType.Magic, 1)
            advanceUntil({ topUp(); loot(deps).isNotEmpty() }, timeoutTicks = DEATH_TICKS) { "no loot in the arena after its death" }
            val obj = loot(deps).minBy { it.coords.chebyshevDistance(player.coords) }
            val name = objTypes[obj].internalName
            player.opObj3(obj)
            advanceUntil({ topUp(); player.inv.any { it?.id == obj.type } }, timeoutTicks = TAKE_TICKS) {
                "$name at ${obj.coords} not picked up: the player is at ${player.coords}"
            }
            check(deps.objRepo.findAll(obj.coords).none { it === obj }) { "$name stayed on the floor" }
        }

    @Test
    fun GameTestState.`one player leaving while another stays keeps the fight and its boulders`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = boulders(deps, boss)
            val second = registerPlayer(OUTSIDE)
            second.placeAt(SECOND)
            prepare(second)
            BossArenas.enter(second, LeviathanScript.KEY)
            advance(ticks = 2)
            player.teleport(ISLAND)
            repeat(RESET_TICKS) {
                second.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                advance(ticks = 1)
            }
            check(!fight.over && script().fightOf(boss) === fight && boss.isSlotAssigned) { "the fight ended with a player still inside" }
            check(fight.boulders.keys.containsAll(PLACED)) { "boulders went: ${fight.boulders.keys}" }
            for (tile in PLACED) check(blocked(deps, tile)) { "the boulder on $tile lost its collision" }
            check(fight.pathfinder?.isSlotAssigned == true) { "the pathfinder went" }
            check(player !in script().inside() && second in script().inside()) { "inside: ${script().inside().size}" }
        }

    /* The hit_hook_raises key */

    /** Without the key a hook can only lower a hit (the Eclipse Moon's); with it, it may raise one (its wound). */
    @Test
    fun GameTestState.`only hit_hook_raises lets a hit hook raise a hit`() =
        fightTest { deps ->
            val boss = enter(deps)
            val plain = BossHitOnHimEvent(boss, null, "h", HitType.Magic, 10, null)
            plain.damage = 20
            check(plain.damage == 10) { "a hook without hit_hook_raises raised 10 to ${plain.damage}" }
            val raising = BossHitOnHimEvent(boss, null, "h", HitType.Magic, 10, null, raises = true)
            raising.damage = 20
            check(raising.damage == 20) { "hit_hook_raises didn't raise 10 to 20: ${raising.damage}" }
            raising.damage = -3
            check(raising.damage == 0) { "a raised hit below 0: ${raising.damage}" }
            val spec = BossSpecLoader.load(LeviathanScript.KEY)
            check(spec.npc.hitHookRaises && spec.npc.hitHook == LeviathanScript.HIT_HOOK) { "its spec doesn't raise by its hook" }
        }

    /** hit_hook_raises without a hit_hook is refused; a value that isn't true or false isn't read. */
    @Test
    fun `hit_hook_raises without a hit_hook is refused`() {
        fun problems(text: String): String = BossAttackRules.problems(BossSpecLoader.parseText("raised", text)).joinToString("; ")
        check("hit_hook_raises" !in problems(RAISED)) { "the good spec: ${problems(RAISED)}" }
        val alone = RAISED.replace("hit_hook = \"h\"\n", "")
        check("hit_hook_raises is for a hit_hook" in problems(alone)) { "hit_hook_raises alone: ${problems(alone)}" }
        val notBool = runCatching { BossSpecLoader.parseText("raised", RAISED.replace("hit_hook_raises = true", "hit_hook_raises = 1")) }
        check(notBool.exceptionOrNull() is BossSpecException) { "a hit_hook_raises of 1 was read: $notBool" }
    }

    /* Helpers */

    /**
     * Every test of the class: its fight ends and its boulders go once the test is over, pass or fail. The arena's
     * collision zones are shared between tests (GameTestScope copies the game's zone arrays), so a boulder one test
     * left blocked the next test's tile (CI 51897530051).
     */
    private fun GameTestState.fightTest(vararg extra: KClass<out PluginScript>, body: GameTestScope.(Deps) -> Unit) =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, *extra) { deps ->
            try {
                body(deps)
            } finally {
                endFights(deps)
            }
        }

    private fun endFights(deps: Deps) {
        val live = LeviathanScript.live ?: return
        for (npc in deps.npcs.filter { it.type.internalName == MAIN }) live.fightOf(npc)?.let { live.end(it) }
    }

    private fun script(): LeviathanScript = checkNotNull(LeviathanScript.live) { "the Leviathan's script isn't running" }

    private fun fight(boss: Npc): LeviathanScript.Fight = checkNotNull(script().fightOf(boss)) { "no fight" }

    private fun GameTestScope.prepare(who: Player) {
        who.setBossDifficulty(BossDifficulty.Normal)
        who.setBossAutoPrayer(false)
        who.setBaseLevel(stats.hitpoints, PLAYER_HP)
        who.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        who.setBaseLevel(stats.prayer, 99)
        who.setCurrentLevel(stats.prayer, 99)
    }

    /** In by the arena (on_entry spawns it), on the west side of the pool, off its edge. */
    private fun GameTestScope.enter(deps: Deps): Npc {
        for (x in ARENA_ZONES_X) for (z in ARENA_ZONES_Z) allocZoneCollision(CoordGrid(x, z, 0))
        prepare(player)
        advance(ticks = CLOCK_WARMUP)
        player.placeAt(WEST)
        BossArenas.enter(player, LeviathanScript.KEY)
        val boss =
            checkNotNull(deps.npcs.firstOrNull { it.type.internalName == MAIN && it.isSlotAssigned && it.hitpoints > 0 }) {
                "no Leviathan spawned"
            }
        boss.infoProtocol = ObservedNpcInfo
        boss.regenClock = Int.MAX_VALUE
        check(boss.coords == SPAWN) { "it spawned at ${boss.coords}" }
        checkNotNull(script().fightOf(boss)) { "its arena's spawn started no fight" }
        return boss
    }

    /** A boulder's collision: a placed loc sets LOC (BLOCK_WALK is the floor's own). */
    private fun blocked(deps: Deps, tile: CoordGrid): Boolean =
        deps.collision[tile] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK) != 0

    /** Every obj on the arena's floor. */
    private fun loot(deps: Deps): List<Obj> {
        val out = ArrayList<Obj>()
        val sw = LeviathanScript.ARENA_SW
        val ne = LeviathanScript.ARENA_NE
        for (x in sw.x..ne.x) for (z in sw.z..ne.z) out += deps.objRepo.findAll(CoordGrid(x, z, sw.level))
        return out
    }

    private fun GameTestScope.topUp() {
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
    }

    /** A player's hit on it, as their attack queues it (its script meets it as it is queued). */
    private fun GameTestScope.hit(deps: Deps, boss: Npc, type: HitType, damage: Int, spell: ObjType? = null) {
        boss.queueHit(player, 1, type, damage, deps.npcHit, sourceSecondary = spell)
    }

    /** Stunned from the west, hit on its wound from the east. */
    private fun GameTestScope.wound(deps: Deps, boss: Npc) {
        hit(deps, boss, HitType.Magic, 0, objs.spell_shadow_rush)
        advance(ticks = 1)
        player.placeAt(EAST)
        hit(deps, boss, HitType.Magic, 1)
    }

    private fun GameTestScope.awaitMessage(text: String) {
        advanceUntil({ topUp(); runCatching { assertMessageSent(text) }.isSuccess }, timeoutTicks = MESSAGE_TICKS) { "no '$text'" }
    }

    /** Boulders placed on [PLACED] and its enrage's pathfinder: what every way out must clear. */
    private fun GameTestScope.boulders(deps: Deps, boss: Npc): LeviathanScript.Fight {
        val fight = fight(boss)
        for (tile in PLACED) check(script().place(fight, tile)) { "no boulder on $tile" }
        for (tile in PLACED) check(blocked(deps, tile)) { "the boulder on $tile has no collision" }
        boss.hitpoints = LeviathanScript.ENRAGE_AT
        advanceUntil({ fight.pathfinder != null }, timeoutTicks = 4) { "no enrage" }
        topUp()
        return fight
    }

    private fun GameTestScope.cleared(deps: Deps, fight: LeviathanScript.Fight) {
        check(fight.over) { "the fight is still on" }
        check(fight.boulders.isEmpty()) { "boulders stayed: ${fight.boulders.keys}" }
        for (tile in PLACED) {
            check(!blocked(deps, tile)) { "$tile is still blocked" }
            check(findLocs(tile).none { it.coords == tile }) { "a loc stayed on $tile" }
        }
        check(deps.npcs.none { it.type.internalName == PATHFINDER && it.isSlotAssigned }) { "the pathfinder stayed" }
    }

    private fun GameTestScope.climb(loc: BoundLocInfo) {
        val ops = findLocTypes { it.internalName == HANDHOLDS }.first().op.toList()
        when (ops.indexOfFirst { it.equals("Climb", ignoreCase = true) } + 1) {
            1 -> player.opLoc1(loc)
            else -> error("no Climb first: $ops")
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
        const val MAIN = "leviathan"
        const val PATHFINDER = "leviathan_buff_npc"
        const val HANDHOLDS = "leviathan_wall_climb_quest"
        const val PLAYER_HP = 99
        const val CLOCK_WARMUP = 10
        const val BIG_HIT = 50
        const val WOUND_HIT = 7
        const val SPECIAL_HIT = 30
        /** specs/leviathan.toml: first_shot_ticks 5, six 3-tick shots, the roar, and room. */
        const val VOLLEY_TICKS = 40
        /** Shots left while a test holds its roar off. */
        const val HELD_SHOTS = 100
        /** The last orb's flight after it is shot (flight_ticks 3), and room. */
        const val LAST_LANDS = 5
        /** An orb's flight (flight_ticks 3) and room. */
        const val FLIGHT_ROOM = 5
        /** debris_land_ticks 3, and room. */
        const val LAND_ROOM = 6
        const val BITE_TICKS = 12
        const val MESSAGE_TICKS = 4
        const val LIGHTNING_HIT_TICKS = 8
        /** 35 bursts 2 ticks apart, and room. */
        const val LIGHTNING_TICKS = 80
        /** Ten spits, the blast 5 after, and room. */
        const val SMOKE_TICKS = 30
        const val WALK_TICKS = 4
        /** The arena's inside check (4 ticks) and the reset, with room. */
        const val RESET_TICKS = 8
        /** Its death seq and the hit's tick, with room; the player's death and respawn. */
        const val DEATH_TICKS = 20
        const val CLIMB_TICKS = 8
        /** A walk across the arena to the loot, and the take. */
        const val TAKE_TICKS = 20
        val ARENA_ZONES_X = listOf(2064, 2072, 2080, 2088)
        val ARENA_ZONES_Z = listOf(6360, 6368, 6376)
        /** specs/leviathan.toml: its spawn, the island side of the handholds (exit land, safe logout). */
        val SPAWN = CoordGrid(2078, 6369, 0)
        val EXIT_LAND = CoordGrid(2069, 6368, 0)
        val SAFE_LOGOUT = EXIT_LAND
        val HANDHOLDS_AT = CoordGrid(2070, 6368, 0)
        val ISLAND = CoordGrid(2066, 6370, 0)
        /** West and east of the pool, off its edge; one beside it on the west. */
        val WEST = CoordGrid(2073, 6372, 0)
        val EAST = CoordGrid(2089, 6372, 0)
        val BESIDE_POOL = CoordGrid(2076, 6372, 0)
        val FREE = CoordGrid(2073, 6380, 0)
        val SECOND = CoordGrid(2073, 6366, 0)
        /** Outside the arena: a player logging in inside goes to its safe_logout (BossArena). */
        val OUTSIDE = EXIT_LAND
        val PLACED = listOf(CoordGrid(2080, 6381, 0), CoordGrid(2088, 6364, 0), CoordGrid(2072, 6375, 0))

        /** A spec with a raising hit_hook and nothing else for hits on him. */
        val RAISED: String =
            "key = \"raised\"\ndisplay = \"Raised\"\nindex = 97\nkc_key = \"keys\"\nwiki_page = \"Keys\"\n" +
                "hooks = [\"spec_attacks\", \"h\"]\n[npc]\nmain = \"chaos_fanatic\"\nhit_hook = \"h\"\nhit_hook_raises = true\n" +
                "[stats.normal]\nhitpoints = 485\n" +
                "[[attacks]]\nname = \"magic\"\nstyle = \"magic\"\nmax_hit = 48\nrange = 10\nspeed = 5\n"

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
                LeviathanScript::class,
            )
    }
}
