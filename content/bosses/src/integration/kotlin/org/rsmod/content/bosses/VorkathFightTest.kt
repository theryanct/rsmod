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
import org.rsmod.api.combat.DragonfireAttack
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.commons.npc.lastAttackingPlayerUid
import org.rsmod.api.combat.commons.npc.queueCombatRetaliate
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.KillCounts
import org.rsmod.api.death.NpcDropsEvent
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.player.events.CollectionLogObtained
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.poison.cureVenom
import org.rsmod.api.player.poison.isVenomed
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.events.SpellHitEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecAttacks
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.vorkath.VorkathHeadScript
import org.rsmod.content.bosses.vorkath.VorkathQuestWakeEvent
import org.rsmod.content.bosses.vorkath.VorkathScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.map.collision.toggleLoc
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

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
 * Every player here has completed Dragon Slayer II ([completed], ds2 215), as a real Vorkath fighter has: once its release
 * is open the quest (content/quests Ds2Ungael, booted in every module's tests) refuses the chunks and the poke to anyone
 * else (that refusal: Ds2UngaelGateTest, Ds2VorkathBossGateTest, Ds2QuestVorkathTest).
 */
@Execution(ExecutionMode.SAME_THREAD)
class VorkathFightTest {
    class Deps
    @Inject
    constructor(
        val npcs: NpcList,
        val index: AreaIndex,
        val dragonfire: DragonfireAttack,
        val hitModifier: NpcHitModifier,
        val collision: CollisionFlagMap,
        val objRepo: ObjRepository,
        val attacks: BossSpecAttacks,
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

    /**
     * Wiki: he "can't use melee unless the player is standing next to it, including diagonally across" (his spec's
     * `melee_diagonal`): each corner tile beside him is in his melee reach, as a side tile is; two tiles off is not.
     */
    @Test
    fun GameTestState.`a player diagonally beside him is in his melee reach`() =
        fightTest { deps ->
            val boss = enter(deps)
            val size = boss.visType.size
            val beside = listOf(boss.coords.translate(-1, 0), boss.coords.translate(-1, -1), boss.coords.translate(size, size))
            for (at in beside) {
                player.placeAt(at)
                check(NpcAttackChoosers.meleeReach(boss, player)) { "at $at, beside him, out of his melee reach" }
            }
            player.placeAt(boss.coords.translate(-2, -2))
            check(!NpcAttackChoosers.meleeReach(boss, player)) { "two tiles off diagonally, in his melee reach" }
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
            check(player.isFrozen()) { "the player isn't frozen" }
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
            check(!player.isFrozen()) { "still frozen after the spawn died" }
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
                // Judged only on ticks that end still in the acid: his timer runs before his mode, so on the tick the
                // phase ends he may attack again at once, which is after it.
                if (fight.phase == VorkathScript.Phase.Acid) {
                    check(HisAttacks.seen.isEmpty()) { "${HisAttacks.seen.size} attacks of his in the acid phase, tick $ticks: ${HisAttacks.seen}" }
                }
            }
            check(fight.phase == VorkathScript.Phase.None) { "the acid phase never ended: ${state(boss)}" }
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

    /**
     * Wiki: "After every six standard attacks, Vorkath will use one of two specials. He alternates between the
     * specials". His fight as it comes (the spawn killed when it lands, venom cured, health topped up): six attacks of
     * his (the bomb and his fires count), then the zombified spawn or the acid, then six, then the other.
     */
    @Test
    fun GameTestState.`six attacks to a special, the spawn and the acid by turns`() =
        fightTest(HisAttacks::class) { deps ->
            val boss = enter(deps)
            poke(boss)
            val fight = fight(boss)
            advanceUntil({
                // Above his bomb's 120 and a hit with it: the player stands where he aims (his count is the point).
                player.setCurrentLevel(stats.hitpoints, CYCLE_HP)
                if (player.isVenomed) player.cureVenom()
                fight.spawn?.let { if (it.isSlotAssigned && it.hitpoints > 0) it.queueHit(player, 1, HitType.Ranged, it.hitpoints) }
                HisAttacks.order.count { it != ATTACK } >= SPECIALS_SEEN
            }, timeoutTicks = CYCLE_TICKS) { "his specials didn't come: ${HisAttacks.order.joinToString("")}; ${state(boss)}" }
            val order = HisAttacks.order.joinToString("")
            val specials = order.filter { it != ATTACK }
            check(specials.zipWithNext().all { (a, b) -> a != b }) { "his specials didn't alternate: $order" }
            // Each special's six: from the poke to the first, and between each two.
            val runs = order.split(ZOMBIE, ACID).dropLast(1)
            check(runs.all { it.length == ATTACKS_TO_SPECIAL }) { "not six attacks to each special: $order" }
        }

    /**
     * Wiki "Dragonfire": "The max hit is reduced by 5 for the green and purple dragonfire attacks". With the ancient
     * wyvern shield and a super antifire his orange fire hits up to 5 ("Dragonfire/Vorkath"), so the green and purple
     * ones hit nothing. The green one "Inflicts venom if not immune"; the purple one "Deactivates all prayers upon
     * impact": still on as it flies, off once it lands.
     */
    @Test
    fun GameTestState.`his green and purple fires hit 5 less, the green envenoms, the purple turns prayers off as it lands`() =
        fightTest { deps ->
            val boss = enter(deps)
            poke(boss)
            boss.actionDelay = HELD_OFF
            // Whatever he threw as he woke lands first.
            advance(ticks = LANDS * 2)
            player.worn[Wearpos.LeftHand.slot] = InvObj(objTypes.values.first { it.internalName == WYVERN_SHIELD })
            val superAntifire = cacheTypes.varbits.values.first { it.internalName == SUPER_ANTIFIRE }
            VarPlayerIntMapSetter.set(player, superAntifire, ANTIFIRE_LEFT)
            fun breaths(fire: String): Int {
                var most = 0
                repeat(BREATHS) {
                    topUp()
                    val before = player.hitpoints
                    deps.dragonfire.breathe(boss, player, spot(fire), breath(), FAMILY)
                    advance(ticks = LANDS * 2)
                    most = maxOf(most, before - player.hitpoints)
                    if (player.isVenomed) player.cureVenom()
                }
                return most
            }
            check(breaths(ORANGE) in 1..WYVERN_SUPER_MAX) { "his orange fire, wyvern shield and super antifire: not up to $WYVERN_SUPER_MAX" }
            check(breaths(GREEN) == 0) { "his green fire hit through the 5 less" }
            check(breaths(PURPLE) == 0) { "his purple fire hit through the 5 less" }
            // The green fire's venom (his venom_dragonfire special: the fire, then the hook).
            hook(boss, VorkathScript.VENOM_HOOK)
            check(player.isVenomed) { "his green fire didn't envenom" }
            player.cureVenom()
            // The purple fire: prayers on as it is breathed, off when it lands (points enough that no drain ends them).
            player.setBaseLevel(stats.prayer, PLAYER_HP)
            player.setCurrentLevel(stats.prayer, PLAYER_HP)
            VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
            advance(ticks = LANDS * 2)
            check(player.vars[varbits.protect_from_magic] == 1) { "Protect from Magic went off with no fire" }
            deps.dragonfire.breathe(boss, player, spot(PURPLE), breath(), FAMILY)
            check(player.vars[varbits.protect_from_magic] == 1) { "his purple fire turned prayers off as it was breathed" }
            advance(ticks = LANDS * 2)
            check(player.vars[varbits.protect_from_magic] == 0) { "his purple fire didn't turn prayers off as it landed" }
            boss.actionDelay = 0
        }

    /**
     * The spawn that reaches the player explodes (Zombified Spawn: "dealing damage based on its current Hitpoints; this
     * can deal up to 60"): at full health 60, at half 30. It goes, the freeze ends and he may be hurt again.
     */
    @Test
    fun GameTestState.`his spawn explodes beside the player by its health and the freeze ends`() =
        fightTest { deps ->
            val boss = enter(deps)
            poke(boss)
            for (share in listOf(FULL, HALF)) {
                val fight = fight(boss)
                boss.actionDelay = HELD_OFF
                // Whatever he threw before lands first.
                advance(ticks = LANDS * 2)
                hook(boss, VorkathScript.ZOMBIE_HOOK)
                val spawn = checkNotNull(fight.spawn) { "no spawn" }
                check(player.isFrozen()) { "not frozen by his icy breath" }
                spawn.hitpoints = spawn.baseHitpointsLvl * share / FULL
                val want = VorkathScript.EXPLOSION_MAX * spawn.hitpoints / spawn.baseHitpointsLvl
                topUp()
                val before = player.hitpoints
                spawn.teleport(deps.collision, player.coords.translate(1, 0))
                advanceUntil({ fight.phase == VorkathScript.Phase.None }, timeoutTicks = WAIT_TICKS) { "the spawn never exploded: ${state(boss)}" }
                advance(ticks = LANDS)
                check(before - player.hitpoints == want) { "the spawn at $share% took ${before - player.hitpoints}, not $want" }
                check(!spawn.isSlotAssigned || spawn.hitpoints <= 0) { "the spawn stayed after it exploded" }
                check(!player.isFrozen()) { "still frozen after the spawn exploded" }
            }
            boss.actionDelay = 0
        }

    /**
     * Wiki: the spawn dies to a landed Crumble Undead at once. Its spell's hit (SpellHitEvent first, then the hit, as
     * CrumbleUndeadSpell does) kills it on the first landed cast, whatever the roll; another spell's hit doesn't.
     */
    @Test
    fun GameTestState.`a landed crumble undead kills his spawn at once and another spell does not`() =
        fightTest { deps ->
            val boss = enter(deps)
            poke(boss)
            boss.actionDelay = HELD_OFF
            val fight = fight(boss)
            hook(boss, VorkathScript.ZOMBIE_HOOK)
            val spawn = checkNotNull(fight.spawn) { "no spawn" }
            val full = spawn.hitpoints
            spawn.queueHit(player, 1, HitType.Magic, 1, deps.hitModifier, sourceSecondary = objs.spell_wind_strike)
            advance(ticks = LANDS)
            check(spawn.hitpoints == full - 1) { "another spell's hit of 1: ${spawn.hitpoints} of $full" }
            eventBus.publish(SpellHitEvent(player, spawn, objs.spell_crumble_undead))
            spawn.queueHit(player, 1, HitType.Magic, 1, deps.hitModifier, sourceSecondary = objs.spell_crumble_undead)
            advanceUntil({ fight.phase == VorkathScript.Phase.None }, timeoutTicks = WAIT_TICKS) { "the spawn outlived a landed Crumble Undead: ${spawn.hitpoints}" }
            check(spawn.hitpoints <= 0) { "a landed Crumble Undead of 1 left it ${spawn.hitpoints}" }
            check(!player.isFrozen()) { "still frozen after the spawn died" }
            boss.actionDelay = 0
        }

    /**
     * Wiki: "players will always receive Vorkath's head on their 50th Vorkath kill", and never two on it. His drops
     * come after the kill is counted (NpcKilledEvent, then NpcDropsEvent): at 49 and 51 kills nothing more, at 50 a
     * head under the killer, sent to the collection log; at 50 with a head from his table already, no second one.
     */
    @Test
    fun GameTestState.`his head is certain on the 50th kill and only then`() =
        fightTest(VorkathHeadScript::class, HeadLog::class) { deps ->
            val boss = enter(deps)
            val head = objTypes.values.first { it.internalName == VorkathHeadScript.HEAD }
            val bones = objTypes.values.first { it.internalName == BONES }
            fun heads() = deps.objRepo.findAll(player.coords).count { it.type == head.id }
            for ((kills, given) in listOf(49 to listOf(bones), 50 to listOf(bones), 51 to listOf(bones), 50 to listOf(bones, head))) {
                val before = heads()
                HeadLog.logged.clear()
                player.collectionLog.kills[VorkathHeadScript.KC_NAME] = kills
                eventBus.publish(NpcDropsEvent(boss, player, given.map { it to 1 }))
                val added = heads() - before
                val want = if (kills == VorkathHeadScript.HEAD_KC && head !in given) 1 else 0
                check(added == want) { "kill $kills with ${given.map { it.internalName }}: $added heads under the killer, want $want" }
                check(HeadLog.logged == List(want) { head.id }) { "kill $kills: logged ${HeadLog.logged}" }
            }
        }

    /**
     * Dragon Slayer II's Vorkath (vorkath_quest) is "Vorkath" too, so his kill would count under the boss's name: it
     * stays out of the kill count (the 50th-kill head reads it), while the boss's own kill counts.
     */
    @Test
    fun GameTestState.`the quest's vorkath is not one of his kills`() =
        fightTest(VorkathHeadScript::class) { deps ->
            val boss = enter(deps)
            val questForm = npcTypes.values.first { it.internalName == VorkathHeadScript.QUEST_FORM }
            check(questForm.name == boss.type.name) { "the quest's form is ${questForm.name}, his ${boss.type.name}: no shared count to keep apart" }
            check(!KillCounts.counted(Npc(questForm, STAND))) { "the quest's Vorkath counts as one of his kills" }
            check(KillCounts.counted(boss)) { "his own kill doesn't count" }
        }

    /** A `family` is for an npc not in dragonfire.tsv: his spec on an npc with a row (Elvarg) is refused at load. */
    @Test
    fun GameTestState.`a dragonfire family on an npc already in the table is refused`() =
        fightTest { deps ->
            val spec = BossSpecLoader.load(VorkathScript.KEY)
            deps.attacks.check(spec)
            val onElvarg = spec.copy(npc = spec.npc.copy(main = "elvarg"))
            val refused = runCatching { deps.attacks.check(onElvarg) }.exceptionOrNull()?.message.orEmpty()
            check("elvarg is in dragonfire.tsv: its fire is its row's, not a family" in refused) { "refusal: '$refused'" }
        }

    /** Every collection log entry sent by a script (CollectionLogObtained). */
    class HeadLog : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<CollectionLogObtained> { logged += obj }
        }

        companion object {
            val logged: MutableList<Int> = java.util.Collections.synchronizedList(ArrayList())
        }
    }

    /**
     * Asleep, a player who leaves the crater or logs out there: the crater empties and he goes (on_leave, on_logout),
     * the relog lands them outside the chunks (safe_logout), and the chunks find him asleep again at full health.
     */
    @Test
    fun GameTestState.`leaving or logging out while he sleeps leaves no fight and he is asleep again`() =
        fightTest { deps ->
            enter(deps)
            player.placeAt(SAFE_LOGOUT)
            advanceUntil({ vorkaths(deps).isEmpty() }, timeoutTicks = WAIT_TICKS) { "he stayed after the player left: ${vorkaths(deps).map { it.coords }}" }
            var boss = reenter(deps)
            check(boss.transmog?.internalName == VorkathScript.SLEEPING) { "back in, he isn't asleep" }
            val player = relog()
            check(player.coords == SAFE_LOGOUT) { "the relog landed at ${player.coords}, not outside at $SAFE_LOGOUT" }
            advanceUntil({ vorkaths(deps).isEmpty() }, timeoutTicks = WAIT_TICKS) { "he stayed after the logout" }
            boss = reenter(deps)
            check(boss.transmog?.internalName == VorkathScript.SLEEPING && boss.hitpoints == boss.baseHitpointsLvl) { "back in after the relog: ${state(boss)}" }
            check(vorkaths(deps).size == 1) { "more than one of him: ${vorkaths(deps).map { it.coords }}" }
            check(script().fightOf(boss) == null) { "a fight of his while he sleeps" }
        }

    /**
     * Mid-special: a player who leaves during his acid, or logs out frozen by his spawn, leaves nothing behind (no
     * fight, no pools, no spawn, no freeze after the relog), and the chunks find him asleep again at full health.
     */
    @Test
    fun GameTestState.`leaving mid-acid or logging out mid-freeze leaves no fight and he is asleep again`() =
        fightTest { deps ->
            var boss = enter(deps)
            poke(boss)
            hook(boss, VorkathScript.ACID_HOOK)
            check(fight(boss).phase == VorkathScript.Phase.Acid) { "no acid: ${state(boss)}" }
            player.placeAt(SAFE_LOGOUT)
            advanceUntil({ vorkaths(deps).isEmpty() }, timeoutTicks = WAIT_TICKS) { "he stayed after the player left mid-acid" }
            boss = reenter(deps)
            check(boss.transmog?.internalName == VorkathScript.SLEEPING && boss.hitpoints == boss.baseHitpointsLvl) { "back in after the acid: ${state(boss)}" }
            check(script().fightOf(boss) == null) { "a fight of his after the acid: ${state(boss)}" }
            poke(boss)
            hook(boss, VorkathScript.ZOMBIE_HOOK)
            val spawn = checkNotNull(fight(boss).spawn) { "no spawn: ${state(boss)}" }
            check(player.isFrozen()) { "the player isn't frozen" }
            val back = relog()
            check(back.coords == SAFE_LOGOUT) { "the relog landed at ${back.coords}, not outside at $SAFE_LOGOUT" }
            check(!back.isFrozen()) { "still frozen after the relog" }
            advanceUntil({ vorkaths(deps).isEmpty() && !spawn.isSlotAssigned }, timeoutTicks = WAIT_TICKS) { "he or his spawn stayed after the logout: spawn ${spawn.isSlotAssigned}" }
            boss = reenter(deps)
            check(boss.transmog?.internalName == VorkathScript.SLEEPING && boss.hitpoints == boss.baseHitpointsLvl) { "back in after the freeze: ${state(boss)}" }
            check(script().fightOf(boss) == null) { "a fight of his after the freeze" }
        }

    /**
     * The acid: "a pool will deal up to 10 damage, which Vorkath will leech as health". Stepping from pool to pool
     * (so no fireball lands, each flies at the last tile), each tick on a pool takes up to 10 and he gains the same.
     */
    @Test
    fun GameTestState.`each tick on his acid takes up to 10 and he leeches it`() =
        fightTest { deps ->
            val boss = enter(deps)
            poke(boss)
            val fight = fight(boss)
            boss.actionDelay = HELD_OFF
            // Whatever he threw as he woke lands first: only the pools hurt from here.
            advance(ticks = LANDS * 2)
            boss.actionDelay = 0
            hook(boss, VorkathScript.ACID_HOOK)
            val a = player.coords
            val b = a.translate(1, 0)
            fight.acid += b
            boss.hitpoints = boss.baseHitpointsLvl - LEECH_ROOM
            topUp()
            val hp = player.hitpoints
            val his = boss.hitpoints
            repeat(POOL_TICKS) { i ->
                player.placeAt(if (i % 2 == 0) b else a)
                advance(ticks = 1)
            }
            // Off the acid, still stepping each tick (two clean tiles by turns), while the last hits land.
            val c = (-6..6).flatMap { dx -> (-3..0).map { dz -> a.translate(dx, dz) } }
                .first { it !in fight.acid && it.translate(1, 0) !in fight.acid }
            repeat(LANDS) { i ->
                player.placeAt(if (i % 2 == 0) c else c.translate(1, 0))
                advance(ticks = 1)
            }
            val lost = hp - player.hitpoints
            val gained = boss.hitpoints - his
            check(lost in 1..VorkathScript.ACID_MAX * POOL_TICKS) { "$POOL_TICKS ticks on his pools took $lost" }
            check(gained == lost) { "he leeched $gained of the $lost his pools took" }
        }

    /**
     * Dragon Slayer II's Vorkath (vorkath_quest, specs/vorkath_quest.toml): woken by the quest he fights at once; Wiki
     * "Dragon Slayer II": "6 standard attacks in a row (in a random order) followed by one of his two special attacks. He will
     * then use 6 more standard attacks, then the other special attack". His fight as it comes (the spawn killed when it
     * lands, venom cured, health topped up): six, a special, six, the other.
     */
    @Test
    fun GameTestState.`the quest's vorkath woken fights at once, six attacks to a special and the spawn and the acid by turns`() =
        fightTest(QuestAttacks::class) { deps ->
            val boss = wakeQuest(deps)
            val fight = fight(boss)
            check(fight.quest) { "not a quest fight" }
            var phase = fight.phase
            advanceUntil({
                player.setCurrentLevel(stats.hitpoints, CYCLE_HP)
                if (player.isVenomed) player.cureVenom()
                fight.spawn?.let { if (it.isSlotAssigned && it.hitpoints > 0) it.queueHit(player, 1, HitType.Ranged, it.hitpoints) }
                if (fight.phase != phase) {
                    phase = fight.phase
                    when (phase) {
                        VorkathScript.Phase.Zombie -> QuestAttacks.order += ZOMBIE
                        VorkathScript.Phase.Acid -> QuestAttacks.order += ACID
                        VorkathScript.Phase.None -> Unit
                    }
                }
                QuestAttacks.order.count { it != ATTACK } >= SPECIALS_SEEN
            }, timeoutTicks = CYCLE_TICKS) { "his specials didn't come: ${QuestAttacks.order.joinToString("")}; ${state(boss)}" }
            val order = QuestAttacks.order.joinToString("")
            val specials = order.filter { it != ATTACK }
            check(specials.zipWithNext().all { (a, b) -> a != b }) { "his specials didn't alternate: $order" }
            val runs = order.split(ZOMBIE, ACID).dropLast(1)
            check(runs.all { it.length == VorkathScript.QUEST_ATTACKS }) { "not six attacks to each special: $order" }
        }

    /**
     * Wiki "Dragon Slayer II": his bomb "deals 48-72 damage", "half damage" one tile away; the spawn "up to 30". A bomb on
     * the player's tile, with nothing else of his in flight, takes 48-72; the fight's numbers are the quest's.
     */
    @Test
    fun GameTestState.`the quest's vorkath's bomb takes 48 to 72 and his spawn's blast is at most 30`() =
        fightTest { deps ->
            val boss = wakeQuest(deps)
            val fight = fight(boss)
            check(fight.explosionMax == VorkathScript.QUEST_EXPLOSION_MAX) { "his spawn's blast up to ${fight.explosionMax}" }
            boss.actionDelay = HELD_OFF
            advance(ticks = LANDS * 2)
            topUp()
            val hp = player.hitpoints
            fight.bombs += (boss.currentMapClock + 1) to player.coords
            advance(ticks = LANDS)
            val lost = hp - player.hitpoints
            check(lost in VorkathScript.QUEST_BOMB_MIN..VorkathScript.QUEST_BOMB_MAX) { "his bomb took $lost" }
        }

    /** Out of the crater while he lives, his fight ends and he goes (the quest brings a new one on the way back in). */
    @Test
    fun GameTestState.`the quest's vorkath goes once the player is out of the crater`() =
        fightTest { deps ->
            val boss = wakeQuest(deps)
            player.placeAt(SAFE_LOGOUT)
            advanceUntil({ !boss.isSlotAssigned }, timeoutTicks = WAIT_TICKS) { "he stayed: ${state(boss)}" }
            check(script().fightOf(boss) == null) { "his fight stayed" }
        }

    /**
     * The north ice chunks (specs/vorkath.toml [[arena.ways]], the way to the lab once he is beaten for the quest) are
     * the crater's as the south ones are: over them in, he spawns asleep and the player is on the floor's north edge;
     * over them out mid-fight, the fight ends and he is asleep again at full health; a logout of a player who came in
     * from the north lands outside the south chunks (safe_logout), as for one who came in from the south.
     */
    @Test
    fun GameTestState.`over the north chunks in and out, a fight left there ends and a relog lands outside`() =
        fightTest { deps ->
            prepare(deps)
            withNorthChunks(deps) { chunks ->
                player.placeAt(NORTH_OUT)
                climb(player, chunks, NORTH_LAND)
                var boss = checkNotNull(vorkaths(deps).singleOrNull()) { "in from the north, not one of him: ${vorkaths(deps).map { it.coords }}" }
                boss.infoProtocol = ObservedNpcInfo
                check(boss.transmog?.internalName == VorkathScript.SLEEPING) { "in from the north, he isn't asleep" }
                player.placeAt(STAND)
                poke(boss)
                player.placeAt(NORTH_LAND)
                climb(player, chunks, NORTH_OUT)
                advanceUntil({ vorkaths(deps).isEmpty() }, timeoutTicks = WAIT_TICKS) { "he stayed after the player climbed out north mid-fight" }
                check(script().fightOf(boss) == null) { "a fight of his after the climb out" }
                climb(player, chunks, NORTH_LAND)
                boss = checkNotNull(vorkaths(deps).singleOrNull()) { "back in from the north, not one of him" }
                check(boss.transmog?.internalName == VorkathScript.SLEEPING && boss.hitpoints == boss.baseHitpointsLvl) { "back in from the north: ${state(boss)}" }
                val back = relog()
                check(back.coords == SAFE_LOGOUT) { "a relog of a player in from the north landed at ${back.coords}, not outside at $SAFE_LOGOUT" }
                advanceUntil({ vorkaths(deps).isEmpty() }, timeoutTicks = WAIT_TICKS) { "he stayed after the logout" }
            }
        }

    /** A death in the crater of a player who came in from the north: the crater empties, he goes, no fight is left. */
    @Test
    fun GameTestState.`a death after coming in from the north leaves no fight`() =
        fightTest { deps ->
            prepare(deps)
            withNorthChunks(deps) { chunks ->
                player.placeAt(NORTH_OUT)
                climb(player, chunks, NORTH_LAND)
                val boss = checkNotNull(vorkaths(deps).singleOrNull()) { "in from the north, not one of him" }
                boss.infoProtocol = ObservedNpcInfo
                player.placeAt(STAND)
                poke(boss)
                player.queueHit(delay = 1, type = HitType.Typeless, damage = KILL_HIT)
                advanceUntil({ !BossArenas.inside(VorkathScript.KEY, player.coords) }, timeoutTicks = DEATH_TICKS) { "still in the crater after the death: ${player.coords}" }
                advanceUntil({ vorkaths(deps).isEmpty() }, timeoutTicks = WAIT_TICKS) { "he stayed after the death" }
                check(script().fightOf(boss) == null) { "a fight of his after the death" }
            }
        }

    /**
     * Two players: one fighting him, another at the north chunks. As at the south ones (one of him out at a time, the
     * entry's "already out"), the climb is refused and the player stays on the lab side's tile; the first one's fight
     * goes on, the same Vorkath with his health and fight, and no second of him.
     */
    @Test
    fun GameTestState.`a second player at the north chunks while he fights is refused as at the south`() =
        fightTest { deps ->
            val boss = enter(deps)
            poke(boss)
            boss.hitpoints -= SMALL_HIT
            val hp = boss.hitpoints
            val fight = fight(boss)
            withNorthChunks(deps) { chunks ->
                val other = registerPlayer(coords = NORTH_OUT)
                completed(other)
                other.setBaseLevel(stats.hitpoints, PLAYER_HP)
                other.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                when (locTypes[chunks].op.indexOfFirst { it.equals(CLIMB, ignoreCase = true) } + 1) {
                    1 -> other.opLoc1(chunks)
                    2 -> other.opLoc2(chunks)
                    else -> other.opLoc3(chunks)
                }
                advance(ticks = REFUSED_TICKS)
                topUp()
                check(other.coords.z > NORTH_AT.z) { "the second player got in while he fought: at ${other.coords}" }
                check(vorkaths(deps).singleOrNull() === boss) { "the second player's climb changed him: ${vorkaths(deps).map { it.coords }}" }
                check(script().fightOf(boss) === fight && boss.hitpoints <= hp) { "the first player's fight was reset: ${state(boss)}" }
            }
        }

    /* Helpers */

    /** The crater as [enter] makes it, without the boss: the quest's Vorkath on his spawn, woken for the player. */
    private fun GameTestScope.wakeQuest(deps: Deps): Npc {
        for (x in ZONES_X) for (z in ZONES_Z) allocZoneCollision(CoordGrid(x, z, 0))
        if (marked !== deps.index) {
            for (zone in CraterMultiway.zones()) deps.index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
            marked = deps.index
        }
        for (stat in listOf(stats.hitpoints, stats.ranged, stats.defence)) {
            player.setBaseLevel(stat, PLAYER_HP)
            player.setCurrentLevel(stat, PLAYER_HP)
        }
        advance(ticks = CLOCK_WARMUP)
        player.placeAt(STAND)
        val boss = spawnNpc(SPAWN, npcTypes.values.first { it.internalName == VorkathScript.QUEST_MAIN })
        boss.infoProtocol = ObservedNpcInfo
        boss.regenClock = Int.MAX_VALUE
        eventBus.publish(VorkathQuestWakeEvent(boss, player))
        check(script().fightOf(boss) != null) { "the wake didn't start his fight" }
        return boss
    }

    private fun GameTestState.fightTest(vararg extra: KClass<out PluginScript>, body: GameTestScope.(Deps) -> Unit) =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, *extra) { deps ->
            ds2 = cacheTypes.varbits.values.first { it.internalName == DS2 }
            HisAttacks.seen.clear()
            HisAttacks.order.clear()
            QuestAttacks.order.clear()
            try {
                body(deps)
            } finally {
                // Whatever the test left running: the crater empties, so his fight, spawn and pools end (a failure here
                // must not hide the test's own).
                runCatching {
                    player.placeAt(SAFE_LOGOUT)
                    advance(ticks = LANDS)
                }
            }
        }

    private fun GameTestState.spot(name: String) = cacheTypes.spotanims.values.first { it.internalName == name }

    /** His own breath anim, as his spec's fires name it (he is not in dragonfire.tsv). */
    private fun GameTestState.breath() = cacheTypes.seqs.values.first { it.internalName == BREATH_ANIM }

    private fun vorkaths(deps: Deps): List<Npc> = deps.npcs.filter { it.type.internalName == VorkathScript.MAIN && it.isSlotAssigned }.toList()

    /** In again over the chunks: one of him, asleep. */
    private fun GameTestScope.reenter(deps: Deps): Npc {
        player.placeAt(ENTRY_LAND)
        BossArenas.enter(player, VorkathScript.KEY)
        val boss = checkNotNull(vorkaths(deps).singleOrNull()) { "not one of him: ${vorkaths(deps).map { it.coords }}" }
        boss.infoProtocol = ObservedNpcInfo
        player.placeAt(STAND)
        return boss
    }

    /** Over the ice chunks: the arena spawns him asleep (on_entry); the player lands inside. */
    private fun GameTestScope.enter(deps: Deps): Npc {
        prepare(deps)
        // BossArenas.enter is called once the player is moved in (it never moves them): the chunks' own landing is
        // VorkathStrictRouteTest's.
        player.placeAt(ENTRY_LAND)
        BossArenas.enter(player, VorkathScript.KEY)
        val boss = checkNotNull(deps.npcs.firstOrNull { it.type.internalName == VorkathScript.MAIN && it.isSlotAssigned }) { "no Vorkath spawned" }
        boss.infoProtocol = ObservedNpcInfo
        boss.regenClock = Int.MAX_VALUE
        player.placeAt(STAND)
        return boss
    }

    /** The crater's map and the player's levels, nobody in it yet. */
    private fun GameTestScope.prepare(deps: Deps) {
        for (x in ZONES_X) for (z in ZONES_Z) allocZoneCollision(CoordGrid(x, z, 0))
        // The live map marks the crater multi from multiway.json at boot; the test map has no areas.
        if (marked !== deps.index) {
            for (zone in CraterMultiway.zones()) deps.index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
            marked = deps.index
        }
        completed(player)
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        for (stat in listOf(stats.hitpoints, stats.ranged, stats.defence)) {
            player.setBaseLevel(stat, PLAYER_HP)
            player.setCurrentLevel(stat, PLAYER_HP)
        }
        advance(ticks = CLOCK_WARMUP)
    }

    /**
     * The north ice chunks' Climb-over child (the form the cache shows from ds2_frem 30) where the map has them, run in
     * [body]; its collision is taken off again after (the map is the whole JVM's).
     */
    private fun GameTestScope.withNorthChunks(deps: Deps, body: (BoundLocInfo) -> Unit) {
        val type = findLocTypes { it.internalName == NORTH_CHUNKS }.first()
        val loc = placeMapLoc(NORTH_AT, type)
        try {
            body(loc)
        } finally {
            deps.collision.toggleLoc(
                NORTH_AT, type.width, type.length, LocShape.CentrepieceStraight.id, LocAngle.West.id,
                type.blockWalk, type.blockRange, type.breakRouteFinding, add = false,
            )
        }
    }

    /** [who] climbs over [chunks] and is moved off the side they stood on: [to] it, as near as the climb lands. */
    private fun GameTestScope.climb(who: Player, chunks: BoundLocInfo, to: CoordGrid) {
        when (locTypes[chunks].op.indexOfFirst { it.equals(CLIMB, ignoreCase = true) } + 1) {
            1 -> who.opLoc1(chunks)
            2 -> who.opLoc2(chunks)
            3 -> who.opLoc3(chunks)
            else -> error("no $CLIMB on $NORTH_CHUNKS: ${locTypes[chunks].op.toList()}")
        }
        advanceUntil({ topUp(); who.coords.chebyshev(to) <= 1 && who.coords.z.compareTo(NORTH_AT.z) == to.z.compareTo(NORTH_AT.z) }, timeoutTicks = WAIT_TICKS) {
            "the climb didn't land by $to: at ${who.coords}"
        }
    }

    /** Dragon Slayer II completed: its quest varbit at its last state (DragonSlayerII.COMPLETE, content/quests). */
    private fun completed(who: Player) {
        VarPlayerIntMapSetter.set(who, checkNotNull(ds2) { "fightTest didn't look up $DS2" }, DS2_COMPLETE)
    }

    /** The quest's varbit, looked up by [fightTest]. */
    private var ds2: VarBitType? = null

    private fun CoordGrid.chebyshev(other: CoordGrid): Int = maxOf(kotlin.math.abs(x - other.x), kotlin.math.abs(z - other.z))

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
        player.setCurrentLevel(stats.hitpoints, TOP_UP_HP)
    }

    private fun GameTestScope.state(boss: Npc): String {
        val fight = script().fightOf(boss)
        return "he is ${boss.visType.internalName} at ${boss.coords} with ${boss.hitpoints}; phase ${fight?.phase} mode=${boss.mode}; " +
            "player at ${player.coords} with ${player.hitpoints}"
    }

    /** Every attack of his (NvPCombat's NpcAttackHitEvent), and in [order] his attacks and his two specials as they come. */
    class HisAttacks : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<NpcAttackHitEvent> {
                if (npc.type.internalName != VorkathScript.MAIN) return@onEvent
                seen += "${type.name} $damage"
                order += ATTACK
            }
            onEvent<BossHookEvent> {
                if (npc.type.internalName != VorkathScript.MAIN) return@onEvent
                when (name) {
                    VorkathScript.ZOMBIE_HOOK -> order += ZOMBIE
                    VorkathScript.ACID_HOOK -> order += ACID
                }
            }
        }

        companion object {
            val seen: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())
            val order: MutableList<Char> = java.util.Collections.synchronizedList(ArrayList())
        }
    }

    /** The quest's Vorkath's attacks (NpcAttackHitEvent), as [HisAttacks.order]. */
    class QuestAttacks : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<NpcAttackHitEvent> { if (npc.type.internalName == VorkathScript.QUEST_MAIN) order += ATTACK }
        }

        companion object {
            val order: MutableList<Char> = java.util.Collections.synchronizedList(ArrayList())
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
        /** Health topped up to, boosted over 99: his bomb (80-120) and a hit landing with it can't kill (no regen script runs, so it stays). */
        const val TOP_UP_HP = 250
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
        /** specs/vorkath.toml: between_attacks = [6, 6]. */
        const val ATTACKS_TO_SPECIAL = 6
        const val ATTACK = 'a'
        const val ZOMBIE = 'Z'
        const val ACID = 'C'
        /** Three specials: two of one, one of the other, so the turns show. */
        const val SPECIALS_SEEN = 3
        /** Three of his cycles (six attacks of speed 5, a special) with room. */
        const val CYCLE_TICKS = 400
        const val CYCLE_HP = 250
        /** Wiki "Dragonfire/Vorkath": the ancient wyvern shield with a super antifire, up to 5. */
        const val WYVERN_SUPER_MAX = 5
        const val WYVERN_SHIELD = "wyvern_shield"
        const val SUPER_ANTIFIRE = "super_antifire_potion"
        /** Dragon Slayer II's quest varbit and its completed state (DragonSlayerII.COMPLETE). */
        const val DS2 = "ds2"
        const val DS2_COMPLETE = 215
        /** The super antifire's ticks left (any above 0). */
        const val ANTIFIRE_LEFT = 50
        const val BREATHS = 30
        /** specs/vorkath.toml: his fires' dragonfire `family` (Dragonfire's own row for him, not dragonfire.tsv's). */
        const val FAMILY = "vorkath"
        const val BONES = "dragon_bones_superior"
        const val BREATH_ANIM = "ds2_vorkath_ranged"
        /** specs/vorkath.toml: his orange, green and purple fires' projectiles. */
        const val ORANGE = "dragon_ranged_fire_attack"
        const val GREEN = "dragon_ranged_venom_attack"
        const val PURPLE = "dragon_ranged_corrupting_attack"
        const val FULL = 100
        const val HALF = 50
        /** His health below full, so a leech shows. */
        const val LEECH_ROOM = 200
        const val POOL_TICKS = 8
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
        /** specs/vorkath.toml [[arena.ways]]: the north ice chunks' Climb-over child, where the map has them, and its two landings. */
        const val NORTH_CHUNKS = "ungael_crater_exit_op"
        const val CLIMB = "Climb-over"
        /** A refused climb's walk to the chunks and its line, with room. */
        const val REFUSED_TICKS = 5
        val NORTH_AT = CoordGrid(2272, 4077, 0)
        val NORTH_LAND = CoordGrid(2272, 4076, 0)
        val NORTH_OUT = CoordGrid(2272, 4078, 0)
        /** specs/vorkath.toml: his spawn (the quest's Vorkath's too). */
        val SPAWN = CoordGrid(2269, 4062, 0)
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
