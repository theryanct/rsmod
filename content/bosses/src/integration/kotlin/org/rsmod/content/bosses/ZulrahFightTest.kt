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
import org.rsmod.api.combat.NpcAttackChoosers
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.combat.commons.npc.lastAttackingPlayerUid
import org.rsmod.api.combat.commons.npc.queueCombatRetaliate
import org.rsmod.api.combat.commons.styles.RangedAttackStyle
import org.rsmod.api.combat.commons.types.RangedAttackType
import org.rsmod.api.combat.formulas.accuracy.magic.PvNMagicAccuracy
import org.rsmod.api.combat.formulas.accuracy.ranged.PvNRangedAccuracy
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.areas
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.clearInteractionRoute
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.interact.NpcApRanges
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.poison.cureVenom
import org.rsmod.api.player.poison.isVenomed
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossHookEvent
import org.rsmod.content.bosses.toolkit.BossMovesScript
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.bosses.zulrah.ZulrahScript
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.area.AreaIndex
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.queue.WorldQueueList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Zulrah (specs/zulrah.toml, zulrah/Zulrah.kt) in her shrine, spawned by the arena (on_entry), with the real combat
 * scripts, on the test world's open floor (the boat from Zul-Andra and the real map: content/quests
 * ZulrahStrictRouteTest and ZulAndraPlaythroughTest). Wiki "Zulrah", "Zulrah/Strategies":
 * - Her rotations as the Wiki lists them, every attack they name one of her spec's.
 * - zulrah_step: one step an attack, so a whole rotation goes through every phase once, in order, back to green in the
 *   middle; no attack while nobody is in her reach, and the step waits with her. One tick source: nothing is left on the
 *   world queue once her fight is over.
 * - Her tail: the 3x3 round the player's tile as she swings, all 9 tiles, one hit at most; fixed there, so a player who
 *   walks two tiles out takes no hit and no stun; one who stays is hit and held by its stun.
 * - Under water: no attack, no hit taken, no kill, and a player attacking her starts no new attack; a hit in flight as
 *   she dives registers after she surfaces. Her hits above 50 are 45-50.
 * - Her snakelings' Wiki stats the cache leaves out.
 * - Her kill in each form: one kill, one drop, and green again on the next trip.
 * - Snakelings: from her orbs, gone after 40 seconds, with her death, a teleport out and a logout.
 * - Her defences: each form's own, read from the form she shows.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ZulrahFightTest {
    class Deps
    @Inject
    constructor(
        val npcs: NpcList,
        val npcHit: NpcHitModifier,
        val objRepo: ObjRepository,
        val worldQueues: WorldQueueList,
        val moves: BossMovesScript,
        val magic: PvNMagicAccuracy,
        val ranged: PvNRangedAccuracy,
        val ai: AiPlayerInteractions,
        val npcRepo: NpcRepository,
        val index: AreaIndex,
    )

    /** The world whose area index has the shrine marked multi (the index takes each zone once; a test may enter twice). */
    private var marked: AreaIndex? = null

    /* Her rotations (no game world) */

    @Test
    fun `every attack her rotations name is one of her spec's, and each rotation is the wiki's`() {
        val spec = BossSpecLoader.load(ZulrahScript.KEY)
        val names = spec.attacks.map { it.name }.toSet()
        val phases = listOf(ZulrahScript.OPENING, ZulrahScript.CLOSING) + ZulrahScript.ROTATIONS.flatten()
        for (phase in phases) for (step in phase.steps) {
            check(step.isNotEmpty() && names.containsAll(step)) { "a step names $step; her spec has $names" }
        }
        // Wiki "Zulrah/Strategies", Rotations: phases 2 on, to the closing green middle phase.
        check(ZulrahScript.ROTATIONS.map { it.size } == listOf(9, 9, 10, 11)) { "phases ${ZulrahScript.ROTATIONS.map { it.size }}" }
        val forms = ZulrahScript.ROTATIONS.map { r -> r.joinToString(" ") { "${it.form.name[0]}${it.spot.name[0]}" } }
        check(forms == WIKI_ROTATIONS) { "rotations $forms, the Wiki's $WIKI_ROTATIONS" }
        check(ZulrahScript.OPENING.steps.size == 4 && ZulrahScript.CLOSING.steps.size == 9) { "the opening and closing phases" }
        // Her tanzanite form: magic and ranged both, at random ("uses magic much more frequently").
        val tanzanite = spec.attacks.filter { it.whenForm == "snakeboss_boss_magic" }.associate { it.name to it.weight }
        check(tanzanite.keys == setOf("tanzanite_magic", "tanzanite_ranged") && tanzanite.getValue("tanzanite_magic") > tanzanite.getValue("tanzanite_ranged")) {
            "tanzanite attacks $tanzanite"
        }
    }

    /**
     * Wiki "Multicombat area": Zulrah's shrine. Every spot she surfaces at is inside multiway.json's "Zulrah" box (her
     * south-west tile, which the multi check reads): out of it, a snakeling attacking the player locks her out of her
     * fight. The South spot was outside it (z 3061 against the box's 3064) until the box went south to the shrine's edge.
     */
    @Test
    fun `every spot she surfaces at is multi-combat in multiway json`() {
        val outside = ZulrahScript.Spot.entries.filter { !ShrineMultiway.contains(it.grid) }
        check(outside.isEmpty()) { "spots outside multiway.json's Zulrah area ${ShrineMultiway.box}: ${outside.map { "$it ${it.grid}" }}" }
    }

    /**
     * The tile these tests stand the player on is off every cloud her spec can throw. (A free island tile in every phase
     * is checked on the real map, with its water: content/quests ZulAndraPlaythroughTest.)
     */
    @Test
    fun `the tests' safe tile is off every cloud`() {
        val spec = BossSpecLoader.load(ZulrahScript.KEY)
        val clouds = HashSet<CoordGrid>()
        for (special in spec.specials) for (effect in special.effects) {
            if (effect.effect != "lasting_pool") continue
            val spread = (effect.params["spread"] as Number).toInt()
            for (row in effect.params["at_nearest"] as List<*>) {
                val (x, z) = (row as List<*>).map { (it as Number).toInt() }
                for (dx in -spread..spread) for (dz in -spread..spread) clouds += CoordGrid(x + dx, z + dz, 0)
            }
        }
        check(clouds.isNotEmpty()) { "no cloud tiles read" }
        check(SAFE !in clouds && DODGE !in clouds) { "the tests' safe tile $SAFE or dodge tile $DODGE is in a cloud" }
    }

    /* Her fight */

    /**
     * Her type reach is the same on every form (the Hydra's forms had 1: CI 51250724987), npc_attacks.tsv's for her
     * serpentine form; in her fight her own reach is held for her ([NpcApRanges]), and let go at its end.
     */
    @Test
    fun GameTestState.`every form has her reach`() =
        fightTest { deps ->
            val reach = FORMS.map { name -> npcTypes.values.first { it.internalName == name }.attackRange }
            check(reach.all { it == ZulrahScript.TYPE_REACH }) { "attack ranges $reach of $FORMS, not ${ZulrahScript.TYPE_REACH}" }
            val boss = enter(deps)
            check(NpcApRanges[boss] == ZulrahScript.REACH) { "in her fight her reach is ${NpcApRanges[boss]}, not ${ZulrahScript.REACH}" }
            script().end(fight(boss))
            check(NpcApRanges[boss] == null) { "after her fight her reach is still held: ${NpcApRanges[boss]}" }
        }

    /**
     * The hit chance reads the form she shows: magic on her tanzanite form far below her green one (defence magic 300
     * against -45), ranged on her magma form far below green (300 against 50).
     */
    @Test
    fun GameTestState.`her hit chance changes with her form`() =
        fightTest { deps ->
            val boss = enter(deps)
            for (stat in listOf(stats.magic, stats.ranged)) {
                player.setBaseLevel(stat, 99)
                player.setCurrentLevel(stat, 99)
            }
            fun magic() = deps.magic.getSpellHitChance(player, boss, objs.spell_fire_wave, Spellbook.Standard, false)
            fun ranged() =
                deps.ranged.getHitChance(player, boss, RangedAttackType.Standard, RangedAttackStyle.Accurate, RangedAttackType.Standard, 1.0)
            val greenMagic = magic()
            val greenRanged = ranged()
            boss.transmog(npcTypes.values.first { it.internalName == TANZANITE }, Int.MAX_VALUE)
            val blueMagic = magic()
            boss.transmog(npcTypes.values.first { it.internalName == MAGMA }, Int.MAX_VALUE)
            val redRanged = ranged()
            boss.resetTransmog()
            println("ZULRAH hit chance: magic green $greenMagic tanzanite $blueMagic; ranged green $greenRanged magma $redRanged")
            check(blueMagic * 2 < greenMagic) { "magic on tanzanite $blueMagic, on green $greenMagic" }
            check(redRanged * 2 < greenRanged) { "ranged on magma $redRanged, on green $greenRanged" }
        }

    /**
     * A whole rotation (the first): every phase once, in order, each with all its attacks and no more (one zulrah_step
     * an attack), then green in the middle again. Her ranged and magic hits envenom through prayer. Her fight's end
     * leaves nothing on the world queue: no part of it re-queues itself.
     */
    @Test
    fun GameTestState.`a whole rotation goes through every phase once with one step an attack`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            pray()
            val expected = listOf(ZulrahScript.OPENING) + ZulrahScript.ROTATIONS[0] + ZulrahScript.CLOSING
            var lastAttacks = 0
            var maxQueued = 0
            var venomed = false
            val spent = ArrayList<String>()
            val trace = ArrayDeque<String>()
            var ticks = 0
            while (fight.forms.size <= expected.size && ticks < CYCLE_TICKS) {
                val phase = fight.phase
                val before = fight.stepIndex
                tick()
                trace.addLast(traceLine(boss, fight, ticks + 1))
                if (trace.size > TRACE_TICKS) trace.removeFirst()
                if (player.isVenomed) {
                    venomed = true
                    player.cureVenom()
                }
                ticks++
                maxQueued = maxOf(maxQueued, queued(deps))
                val made = fight.attacks - lastAttacks
                check(made in 0..1) { "$made attacks in one tick (t$ticks)" }
                if (made == 1 && fight.phase === phase) check(fight.stepIndex == before + 1) { "an attack moved her step from $before to ${fight.stepIndex}" }
                lastAttacks = fight.attacks
                if (fight.phase !== phase) spent += "${phase.form}/${phase.spot}:$before of ${phase.steps.size}"
            }
            check(fight.forms.size > expected.size) {
                "after $ticks ticks she surfaced ${fight.forms.size} times: ${fight.forms}; spent $spent; her last ${trace.size} ticks:\n" +
                    trace.joinToString("\n")
            }
            val surfaced = fight.forms.take(expected.size)
            check(surfaced == expected.map { it.form }) { "forms $surfaced, the rotation's ${expected.map { it.form }}" }
            check(spent.take(expected.size).withIndex().all { (i, s) -> s.endsWith(":${expected[i].steps.size} of ${expected[i].steps.size}") }) {
                "a phase left before its attacks were done, or after more: $spent"
            }
            check(fight.attacks >= expected.sumOf { it.steps.size }) { "${fight.attacks} attacks over ${expected.sumOf { it.steps.size }} steps" }
            check(venomed) { "her shots never envenomed the player through prayer" }
            println("ZULRAH rotation 1: $ticks ticks, ${fight.attacks} attacks, world queue at most $maxQueued")
            // Her fight ended as the arena ends it: the player leaves and its reset takes her fight (a bare end() left her
            // alive with her target, free to make one more barrage).
            player.teleport(SAFE_LOGOUT)
            advanceUntil({ fight.over }, timeoutTicks = RESET_TICKS) { "the arena's reset didn't end her fight after the player left" }
            advance(ticks = QUEUE_DRAIN)
            check(queued(deps) == 0) { "${queued(deps)} entries left on the world queue after her fight ended" }
        }

    /**
     * Straight into rotation 1's Jad phase (Green at West) by her own surfacing: her fight's state set as if the phase
     * before it had just ended under water (no switch in her script). Two of its attacks follow, one step each. With the
     * whole rotation's test this tells a stall in the phase itself from one in the way she gets there.
     */
    @Test
    fun GameTestState.`straight into the jad phase at west she makes its attacks`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            pray()
            val jad = ZulrahScript.ROTATIONS[0][JAD_PHASE]
            check(jad.form == ZulrahScript.Form.Green && jad.spot == ZulrahScript.Spot.West) { "rotation 1's phase $JAD_PHASE is ${jad.form}/${jad.spot}" }
            // Her fight under way first (her opening's first barrage): she has the player as her target.
            advanceUntil({ topUp(); fight.attacks >= 1 && fight.target === player }, timeoutTicks = FIRST_ATTACK) { "no first attack: ${state(boss)}" }
            fight.rotation = 0
            fight.phaseIndex = JAD_PHASE - 1
            fight.spent = false
            fight.diving = true
            fight.surfaceAt = 0
            val trace = ArrayDeque<String>()
            var ticks = 0
            while (!(fight.phase === jad && fight.stepIndex >= 2) && ticks++ < JAD_WAIT) {
                tick()
                if (player.isVenomed) player.cureVenom()
                trace.addLast(traceLine(boss, fight, ticks))
                if (trace.size > TRACE_TICKS) trace.removeFirst()
            }
            check(fight.phase === jad && boss.coords == ZulrahScript.Spot.West.grid) { "she didn't surface into the Jad phase at West: ${state(boss)}" }
            check(fight.stepIndex >= 2) { "in the Jad phase at West ${fight.stepIndex} attacks in $JAD_WAIT ticks; her last ${trace.size} ticks:\n" + trace.joinToString("\n") }
        }

    /** Nobody in reach of her attack: no attack, so no step; back in reach, the same step comes next. */
    @Test
    fun GameTestState.`with nobody to attack her step waits and the same attack comes next`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            pray()
            advanceUntil({ topUp(); fight.attacks >= 1 }, timeoutTicks = FIRST_ATTACK) { "no first attack" }
            val step = fight.stepIndex
            val attacks = fight.attacks
            val named = BossAttackLimits.of(boss)
            // Nobody for her: her mode and her interaction both gone (noneMode alone kept the interaction, and one more
            // attack went out), she doesn't hunt the player, and the player isn't attacking her (nothing to retaliate to).
            player.setFeature(Feature.MonsterAggression, false)
            player.clearInteraction()
            repeat(WAIT_TICKS) {
                boss.noneMode()
                boss.clearInteractionRoute()
                tick()
            }
            player.setFeature(Feature.MonsterAggression, true)
            check(fight.attacks == attacks && fight.stepIndex == step) { "with no target: ${fight.attacks - attacks} attacks, step $step -> ${fight.stepIndex}" }
            check(BossAttackLimits.of(boss) == named) { "her next attack changed from $named to ${BossAttackLimits.of(boss)} while she waited" }
            boss.opPlayer2(player, deps.ai)
            advanceUntil({ topUp(); fight.attacks > attacks }, timeoutTicks = FIRST_ATTACK) { "she never attacked again" }
            check(fight.stepIndex == step + 1) { "after the wait her step went $step -> ${fight.stepIndex}" }
        }

    /**
     * Her tail: the 3x3 round the player's tile as she swings, all 9 tiles. The toolkit's scatter_strikes leaves out
     * tiles nobody can stand on (swamp, her body) and keeps the player's own, so all 9 only where the whole 3x3 is
     * island: [SAFE] is such a tile on the real map. Her red phase opens with two tails, 6 ticks
     * apart (her speed), each landing 5 ticks after she swings. As the first swings the player walks (a real click) two
     * tiles out: no hit, no stun, and its 3x3 stays where they stood. Through the second they stay: one hit of 20-30
     * and its stun, which holds them where they are (a click to walk on doesn't move them).
     */
    @Test
    fun GameTestState.`her tail misses a player who walks two tiles out and stuns one who stays`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            pray()
            // Her red phase's first tail swung (its step made): the opening's barrages before it don't count.
            advanceUntil({ topUp(); firstTailSwung(boss, fight) }, timeoutTicks = TAIL_WAIT) { "no tail: ${state(boss)}" }
            // The first: walked out of.
            val stood = player.coords
            check(stood == SAFE) { "the player wasn't on $SAFE as she swung: $stood" }
            val square = buildSet { for (dx in -1..1) for (dz in -1..1) add(stood.translate(dx, dz)) }
            check(deps.moves.lastStrikes(boss) == square) { "the tail's tiles ${deps.moves.lastStrikes(boss)}, not the 3x3 round $stood" }
            val stuns = BossSpecEngine.strikeStuns
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            player.moveGameClick(DODGE)
            val first = fight.attacks
            var lost = 0
            var ticks = 0
            while (fight.attacks == first && ticks++ < TWO_TAILS) {
                val hp = player.hitpoints
                advance(ticks = 1)
                lost += hp - player.hitpoints
            }
            check(fight.attacks > first) { "no second tail in $TWO_TAILS ticks: ${state(boss)}" }
            check(player.coords == DODGE) { "the walk out ended at ${player.coords}, not $DODGE" }
            check(lost == 0 && BossSpecEngine.strikeStuns == stuns && !player.isFrozen()) {
                "walked two tiles out of the first tail: lost $lost, ${BossSpecEngine.strikeStuns - stuns} stuns"
            }
            check(deps.moves.lastStrikes(boss).all { it.chebyshevDistance(DODGE) <= 1 }) { "the second tail's 3x3 ${deps.moves.lastStrikes(boss)} isn't round $DODGE" }
            // The second: stayed in. Its hit is queued with its stun and lands the tick after.
            player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
            ticks = 0
            while (BossSpecEngine.strikeStuns == stuns && ticks++ < TAIL_LANDS) advance(ticks = 1)
            advance(ticks = 1)
            val took = PLAYER_HP - player.hitpoints
            check(BossSpecEngine.strikeStuns == stuns + 1 && player.isFrozen()) { "the second tail: ${BossSpecEngine.strikeStuns - stuns} stuns, held=${player.isFrozen()}" }
            check(took in TAIL_MIN..TAIL_MAX) { "the second tail took $took, not $TAIL_MIN-$TAIL_MAX" }
            // Held: a click to walk on goes nowhere while the stun lasts.
            player.moveGameClick(SAFE)
            advance(ticks = 2)
            check(player.coords == DODGE) { "stunned, the player walked to ${player.coords}" }
        }

    /**
     * A tail she swung lands though she is killed meanwhile ("Zulrah's existing attacks will cause damage even after it
     * is killed"): a real kill as it swings, and its hit of 20-30 and its stun come together. If she is gone from the
     * world before it lands, its hit can't be dealt: then its stun doesn't come either (both or neither).
     */
    @Test
    fun GameTestState.`her tail lands with its stun though she is killed, and neither once she is gone`() =
        fightTest { deps ->
            for (gone in listOf(false, true)) {
                val boss = enter(deps)
                val fight = fight(boss)
                pray()
                advanceUntil({ topUp(); firstTailSwung(boss, fight) }, timeoutTicks = TAIL_WAIT) {
                    "gone=$gone: no tail: ${state(boss)}"
                }
                check(player.coords == SAFE) { "gone=$gone: the player wasn't on $SAFE as she swung: ${player.coords}" }
                val stuns = BossSpecEngine.strikeStuns
                player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
                // Killed as it swings: her last hit point, by a real hit.
                boss.hitpoints = 1
                hit(deps, boss, HitType.Magic, 1, delay = 1)
                advance(ticks = 2)
                check(boss.hitpoints == 0) { "gone=$gone: she wasn't killed: ${state(boss)}" }
                if (gone && boss.isSlotAssigned) deps.npcRepo.del(boss, Int.MAX_VALUE)
                var ticks = 0
                while (ticks++ < TAIL_LANDS) advance(ticks = 1)
                val took = PLAYER_HP - player.hitpoints
                val stunned = BossSpecEngine.strikeStuns > stuns
                if (gone) {
                    check(took == 0 && !stunned) { "her tail landed though she was gone: took $took, stunned=$stunned" }
                } else {
                    check(took in TAIL_MIN..TAIL_MAX && stunned) { "her tail after her kill: took $took, stunned=$stunned, in the world=${boss.isSlotAssigned}" }
                }
                player.teleport(SAFE_LOGOUT)
                // The arena keeps a dying boss through his death (up to 30 ticks) before its reset takes him: until then
                // an entry finds her still there (live she would rise again by her respawn). The next round enters once
                // she is gone.
                advanceUntil({ deps.npcs.none { it.type.internalName == MAIN && it.isSlotAssigned } }, timeoutTicks = ARENA_DEATH_WAIT) {
                    "gone=$gone: she was still in the world ${ARENA_DEATH_WAIT} ticks after the player left"
                }
            }
        }

    /**
     * Under water nobody can target her (as at a burrow): a player already attacking her starts no attack while she is
     * down, so nothing new is held for her surfacing.
     */
    @Test
    fun GameTestState.`a player attacking her starts no new attack while she is under water`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            pray()
            // A bow (Wiki: only halberds reach her in melee): each attack the player makes uses one arrow, hit or miss.
            player.setBaseLevel(stats.ranged, 99)
            player.setCurrentLevel(stats.ranged, 99)
            player.worn[Wearpos.RightHand.slot] = InvObj(objTypes.values.first { it.internalName == "magic_shortbow" })
            player.worn[Wearpos.Quiver.slot] = InvObj(objTypes.values.first { it.internalName == "rune_arrow" }, ARROWS)
            player.opNpc2(boss)
            advanceUntil({ topUp(); fight.diving }, timeoutTicks = DIVE_WAIT) { "she never dove: ${state(boss)}" }
            check(arrowsLeft() < ARROWS) { "the player never attacked her before her dive: no attack to go on with" }
            check(boss.untargetableUntil == fight.surfaceAt) { "under water she can be targeted until ${boss.untargetableUntil}, she surfaces at ${fight.surfaceAt}" }
            val deferred = fight.deferred.size
            val arrows = arrowsLeft()
            while (fight.diving) {
                check(fight.deferred.size == deferred && arrowsLeft() == arrows) {
                    "the player attacked her under water: ${fight.deferred.size - deferred} new hits, ${arrows - arrowsLeft()} arrows"
                }
                tick()
            }
            check(boss.untargetableUntil == -1) { "surfaced, she still can't be targeted (until ${boss.untargetableUntil})" }
        }

    /** Wiki "Snakeling": the melee one's +120 stab bonus and both kinds' -40 ranged defences, which the cache leaves out. */
    @Test
    fun GameTestState.`her snakelings have the wiki stats the cache leaves out`() =
        fightTest { _ ->
            for (name in ZulrahScript.SNAKELINGS) {
                val type = npcTypes.values.first { it.internalName == name }
                val ranged = listOf(params.defence_light, params.defence_standard, params.defence_heavy).map { type.param(it) }
                check(ranged.all { it == -40 }) { "$name: ranged defences $ranged, not -40" }
                val stab = type.param(params.attack_stab)
                val want = if (name == "snakeboss_minion_melee") 120 else 0
                check(stab == want) { "$name: stab bonus $stab, not $want" }
            }
        }

    /** Under water: her attacks stop, her ops are gone, a hit on her does nothing and can't kill her until she surfaces. */
    @Test
    fun GameTestState.`under water she neither attacks nor takes a hit nor dies`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            pray()
            advanceUntil({ topUp(); fight.diving }, timeoutTicks = DIVE_WAIT) { "she never dove: ${state(boss)}" }
            val attacks = fight.attacks
            val full = boss.hitpoints
            hit(deps, boss, HitType.Ranged, BIG_HIT)
            // Only while she is under: on her surfacing tick she is up, the hit she took under may already be dealt and
            // she may attack (no retaliation's delay holds her: none is made under water).
            var underAttacks = attacks
            advanceUntil({
                topUp()
                if (fight.diving) {
                    check(boss.hitpoints == full && boss.isSlotAssigned) { "a hit landed under water" }
                    underAttacks = fight.attacks
                }
                !fight.diving
            }, timeoutTicks = ZulrahScript.DIVE_TICKS + 2) {
                "she never surfaced"
            }
            check(underAttacks == attacks) { "she attacked under water: ${underAttacks - attacks}" }
            // The hit she took under: dealt now, and capped as any other.
            advanceUntil({ topUp(); boss.hitpoints < full }, timeoutTicks = 4) { "the hit taken under water never came: ${state(boss)}" }
            check(full - boss.hitpoints in ZulrahScript.CAP_MIN..ZulrahScript.DAMAGE_CAP) { "the hit of $BIG_HIT taken under water dealt ${full - boss.hitpoints}" }
            // Under again, at 1: a hit can't kill her.
            advanceUntil({ topUp(); fight.diving }, timeoutTicks = CYCLE_TICKS) { "she never dove again" }
            boss.hitpoints = 1
            hit(deps, boss, HitType.Ranged, BIG_HIT)
            while (fight.diving) {
                check(boss.hitpoints == 1 && boss.isSlotAssigned && boss.hitpoints > 0) { "she died under water" }
                tick()
            }
        }

    /** "If struck with a hit just as it dives, the hit will register on Zulrah shortly after it resurfaces". */
    @Test
    fun GameTestState.`a hit in flight as she dives lands after she surfaces`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            pray()
            advanceUntil({ topUp(); fight.spent && !fight.diving }, timeoutTicks = DIVE_WAIT) { "her phase never ended: ${state(boss)}" }
            val full = boss.hitpoints
            // In flight: thrown now, landing after she has gone under.
            hit(deps, boss, HitType.Ranged, SMALL_HIT, delay = IN_FLIGHT)
            advanceUntil({ topUp(); fight.diving }, timeoutTicks = DIVE_WAIT) { "she never dove" }
            while (fight.diving) {
                check(boss.hitpoints == full) { "the hit in flight landed under water: ${full - boss.hitpoints}" }
                tick()
            }
            advanceUntil({ topUp(); boss.hitpoints < full }, timeoutTicks = 4) { "the hit in flight never landed after she surfaced" }
            check(full - boss.hitpoints == SMALL_HIT) { "it took ${full - boss.hitpoints}, not $SMALL_HIT" }
        }

    /** "Damage at Zulrah is capped at 50, with any hits greater than this amount dealing 45-50 damage instead". */
    @Test
    fun GameTestState.`a hit above 50 deals 45 to 50`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            check(!fight.diving) { "she starts under water" }
            repeat(CAP_TRIES) {
                val before = boss.hitpoints
                hit(deps, boss, HitType.Magic, BIG_HIT, delay = 1)
                advance(ticks = 1)
                val took = before - boss.hitpoints
                check(took in ZulrahScript.CAP_MIN..ZulrahScript.DAMAGE_CAP) { "a hit of $BIG_HIT took $took" }
                boss.hitpoints = boss.baseHitpointsLvl
            }
            val before = boss.hitpoints
            hit(deps, boss, HitType.Magic, SMALL_HIT, delay = 1)
            advance(ticks = 1)
            check(before - boss.hitpoints == SMALL_HIT) { "a hit of $SMALL_HIT took ${before - boss.hitpoints}" }
        }

    /** Killed in each of her forms: one kill each, her drop, and green in the middle on the next trip in. */
    @Test
    fun GameTestState.`her kill in each form is one kill and one drop, and she is green again next trip`() =
        fightTest(CollectionLogScript::class) { deps ->
            var kills = 0
            var scalesBefore = 0
            for (form in FORMS) {
                val boss = enter(deps)
                check(boss.visType.internalName == MAIN && boss.hitpoints == boss.baseHitpointsLvl) { "trip ${kills + 1}: she came as ${boss.visType.internalName} with ${boss.hitpoints}" }
                if (form != MAIN) boss.transmog(npcTypes.values.first { it.internalName == form }, Int.MAX_VALUE)
                pray()
                boss.hitpoints = 1
                boss.heroPoints(player, 1)
                hit(deps, boss, HitType.Magic, 1, delay = 1)
                advanceUntil({ topUp(); player.collectionLog.kills["zulrah"] == kills + 1 }, timeoutTicks = DEATH_TICKS) { "no kill as $form: ${state(boss)}" }
                kills++
                advance(ticks = 2)
                check(player.collectionLog.kills["zulrah"] == kills) { "as $form: ${player.collectionLog.kills["zulrah"]} kills" }
                val scales = scales(deps)
                check(scales > scalesBefore) { "as $form: no scales dropped ($scales by the player, $scalesBefore before)" }
                scalesBefore = scales
                check(scrollNear(player.coords)) { "as $form: no Zul-andra teleport scroll by the player" }
                player.teleport(SAFE_LOGOUT)
                advance(ticks = RESET_TICKS)
            }
        }

    /** Snakelings come from her orbs, onto the island, and go after 40 seconds. */
    @Test
    fun GameTestState.`a snakeling comes from her orb and goes after 40 seconds`() =
        fightTest { deps ->
            // Auto Retaliate off: the player's fists would kill it (1 hitpoint) long before its 40 seconds.
            player.setVarp(varps.option_nodef, 1)
            val boss = enter(deps)
            val fight = fight(boss)
            val snakeling = orb(boss)
            check(snakeling.type.internalName in ZulrahScript.SNAKELINGS) { "a ${snakeling.type.internalName} from her orb" }
            val tile = snakeling.coords
            check(tile.x in ZulrahScript.ISLAND_SW.x..ZulrahScript.ISLAND_NE.x && tile.z in ZulrahScript.ISLAND_SW.z..ZulrahScript.ISLAND_NE.z) { "a snakeling off the island at $tile" }
            // It lives its 40 seconds (orb() saw it at most a tick after it came), not only gone by then.
            var lived = 0
            advanceUntil({ topUp(); if (snakeling.isSlotAssigned) lived++; !snakeling.isSlotAssigned }, timeoutTicks = ZulrahScript.SNAKELING_TICKS + 2) { "the snakeling outlived 40 seconds" }
            check(lived >= ZulrahScript.SNAKELING_TICKS - 2) { "the snakeling went after $lived ticks, not its ${ZulrahScript.SNAKELING_TICKS} (40 seconds)" }
            check(fight.snakelings.none { it === snakeling } || !snakeling.isSlotAssigned) { "the snakeling was kept" }
        }

    /**
     * Her snakelings go with her death, a teleport out and a logout; a hit one of them had already thrown lands as
     * any thrown hit does, and nothing of it stays (no snakeling, no queue on it).
     */
    @Test
    fun GameTestState.`her snakelings go with her death, a teleport out and a logout`() =
        fightTest(CollectionLogScript::class) { deps ->
            for (way in listOf("death", "teleport", "logout")) {
                val boss = enter(deps)
                val fight = fight(boss)
                val snakeling = orb(boss)
                // A hit it threw just before it went.
                player.queueHit(snakeling, 2, HitType.Melee, 1)
                when (way) {
                    "death" -> {
                        boss.hitpoints = 1
                        boss.heroPoints(player, 1)
                        hit(deps, boss, HitType.Magic, 1, delay = 1)
                    }
                    "teleport" -> player.teleport(SAFE_LOGOUT)
                    "logout" -> relog()
                }
                advance(ticks = RESET_TICKS)
                topUp()
                check(!snakeling.isSlotAssigned && snakeling.queueList.isEmpty) { "after her $way the snakeling stayed" }
                check(fight.over && fight.snakelings.isEmpty()) { "after her $way her fight is still on" }
                check(deps.npcs.none { it.isSlotAssigned && it.type.internalName in ZulrahScript.SNAKELINGS }) { "after her $way a snakeling is in the world" }
                if (way == "logout") check(player.coords == SAFE_LOGOUT) { "after a relog the player is at ${player.coords}" }
                player.teleport(SAFE_LOGOUT)
                advance(ticks = RESET_TICKS)
            }
        }

    /**
     * As she dives her attack on the player ends: no attack of hers from her dive to her surfacing, in each of her three
     * forms (her opening's green, rotation 1's red and blue, then green again). Before, with nothing named for her the
     * combat script made a plain attack in its place: two on every dive (the route's red "melee" hits).
     */
    @Test
    fun GameTestState.`under water she makes no attack in any of her forms`() =
        fightTest(HerAttacks::class) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            pray()
            HerAttacks.seen.clear()
            val dived = LinkedHashSet<ZulrahScript.Form>()
            val quiet = ArrayList<String>()
            var ticks = 0
            while (fight.forms.size < DIVES_SEEN + 1 && ticks++ < DIVES_WAIT) {
                if (fight.diving) dived += fight.phase.form
                // A tick that starts with her phase spent (her last shot made, before her dive) or with her under, and
                // ends so too (not her surfacing, when she may attack at once): no attack of hers in it.
                val wasQuiet = fight.spent || fight.diving
                val form = fight.phase.form
                val before = HerAttacks.seen.size
                tick()
                if (player.isVenomed) player.cureVenom()
                val made = HerAttacks.seen.size - before
                if (wasQuiet && (fight.spent || fight.diving) && made > 0) {
                    quiet += "tick $ticks as $form (diving=${fight.diving}): ${HerAttacks.seen.takeLast(made)}"
                }
            }
            check(dived == ZulrahScript.Form.entries.toSet()) { "she dived as $dived in $ticks ticks: ${state(boss)}" }
            check(quiet.isEmpty()) { "${quiet.size} ticks with an attack of hers once her phase was spent or she was under: $quiet" }
        }

    /**
     * Up again, her first attack waits [ZulrahScript.SURFACE_TICKS] (an estimate: her attack speed), in each of her three
     * forms, so a player sees her new form before it comes. Before, she attacked on the tick she surfaced.
     */
    @Test
    fun GameTestState.`up again her first attack waits in every form`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            pray()
            val surfaced = LinkedHashSet<ZulrahScript.Form>()
            val early = ArrayList<String>()
            var ticks = 0
            while (surfaced != ZulrahScript.Form.entries.toSet() && ticks++ < DIVES_WAIT) {
                val wasDiving = fight.diving
                val before = fight.attacks
                topUp()
                tick()
                if (player.isVenomed) player.cureVenom()
                if (!wasDiving || fight.diving) continue
                // Her surfacing tick: no attack in it nor before the wait is over.
                val form = fight.phase.form
                surfaced += form
                val attacks = before
                for (wait in 1 until ZulrahScript.SURFACE_TICKS) {
                    tick()
                    ticks++
                }
                if (fight.attacks != attacks || fight.stepIndex != 0) early += "as $form at tick $ticks: ${fight.attacks - attacks} attacks"
            }
            check(surfaced == ZulrahScript.Form.entries.toSet()) { "she surfaced as $surfaced in $ticks ticks: ${state(boss)}" }
            check(early.isEmpty()) { "her first attack came before ${ZulrahScript.SURFACE_TICKS} ticks: $early" }
        }

    /**
     * A player's shot in flight as she dives: as it lands it queues her retaliation (the player attack's
     * `com_retaliate_player`). Under water she makes none: one queued before her dive goes with it, one queued while she
     * is under does nothing; the shot's hit is held and lands once she is up. Without both, the default retaliation
     * gives her back an attack on the player while she is under, and the combat script makes a plain one.
     */
    @Test
    fun GameTestState.`a shot landing as she dives brings no retaliation under water`() =
        fightTest(HerAttacks::class) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            pray()
            advanceUntil({ topUp(); fight.spent && !fight.diving }, timeoutTicks = DIVE_WAIT) { "her opening was never spent: ${state(boss)}" }
            // In flight now, landing after her dive (she sinks once her last attack's 3 ticks are past).
            boss.queueCombatRetaliate(player, IN_FLIGHT)
            boss.queueHit(player, IN_FLIGHT, HitType.Ranged, SMALL_HIT)
            advanceUntil({ topUp(); fight.diving }, timeoutTicks = WAIT_TICKS) { "she never dived: ${state(boss)}" }
            val hp = boss.hitpoints
            // Another lands while she is under.
            boss.queueCombatRetaliate(player, 1)
            check(boss.lastAttackingPlayerUid == player.uid) { "no retaliation aimed at the player" }
            HerAttacks.seen.clear()
            var ticks = 0
            while (fight.diving && ticks++ < DIVE_WAIT) {
                tick()
                check(HerAttacks.seen.none { it.diving }) { "an attack of hers under water: ${HerAttacks.seen}" }
            }
            check(!fight.diving) { "she never surfaced: ${state(boss)}" }
            check(boss.hitpoints == hp || boss.hitpoints == hp - SMALL_HIT) { "her health changed under water: $hp -> ${boss.hitpoints}" }
            advanceUntil({ topUp(); boss.hitpoints == hp - SMALL_HIT }, timeoutTicks = WAIT_TICKS) { "the held hit never landed after she surfaced: $hp -> ${boss.hitpoints}" }
        }

    /**
     * A player in her shrine behind a pillar, out of her sight, through a whole phase (rotation 1's blue in the middle,
     * four attacks): no attack of hers reaches them, each is spent at her pace, and she dives on time. Derived, not
     * quoted: the Wiki calls such tiles safespots and advises hiding through a phase, which works only if it runs on.
     */
    @Test
    fun GameTestState.`behind a pillar her phase runs on and she dives on time`() =
        fightTest(HerAttacks::class) { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            pray()
            val blue = ZulrahScript.ROTATIONS[0][1]
            check(blue.form == ZulrahScript.Form.Blue && blue.spot == ZulrahScript.Spot.Middle) { "rotation 1's phase 1 is ${blue.form}/${blue.spot}" }
            advanceUntil({ topUp(); fight.attacks >= 1 && fight.target === player }, timeoutTicks = FIRST_ATTACK) { "no first attack: ${state(boss)}" }
            // Straight into her blue middle phase, by her own surfacing (as the Jad case), the player behind the pillar.
            player.teleport(HIDDEN_FROM_MIDDLE)
            fight.rotation = 0
            fight.phaseIndex = 0
            fight.spent = false
            fight.diving = true
            fight.surfaceAt = 0
            advanceUntil({ topUp(); fight.phase === blue && !fight.diving }, timeoutTicks = WAIT_TICKS) { "she didn't surface as blue: ${state(boss)}" }
            check(!script().sees(boss, HIDDEN_FROM_MIDDLE)) { "she can see $HIDDEN_FROM_MIDDLE from ${boss.coords}" }
            HerAttacks.seen.clear()
            val spentBefore = fight.unseenSpent
            var ticks = 0
            while (!fight.diving && ticks++ < HIDDEN_PHASE_TICKS) {
                tick()
                if (player.isVenomed) player.cureVenom()
            }
            check(player.coords == HIDDEN_FROM_MIDDLE) { "the player was moved off the pillar's tile: ${player.coords}" }
            check(fight.diving) { "behind the pillar she never dived in $HIDDEN_PHASE_TICKS ticks: ${state(boss)}" }
            check(fight.unseenSpent - spentBefore == blue.steps.size) { "${fight.unseenSpent - spentBefore} attacks spent unseen of ${blue.steps.size}" }
            check(HerAttacks.seen.isEmpty()) { "${HerAttacks.seen.size} attacks of hers reached the player behind the pillar: ${HerAttacks.seen}" }
        }

    /**
     * Behind a pillar her barrages and orbs are still made: they land on the island, not on the player (rotation 1's
     * green in the south: three barrages, four orbs). None of the phase is spent unseen, her clouds form, her orbs bring
     * snakelings, and she dives on time.
     */
    @Test
    fun GameTestState.`behind a pillar her clouds and orbs still come`() =
        fightTest { deps ->
            val boss = enter(deps)
            val fight = fight(boss)
            pray()
            val green = ZulrahScript.ROTATIONS[0][CLOUD_ORB_PHASE]
            check(green.form == ZulrahScript.Form.Green && green.spot == ZulrahScript.Spot.South) { "rotation 1's phase $CLOUD_ORB_PHASE is ${green.form}/${green.spot}" }
            advanceUntil({ topUp(); fight.attacks >= 1 && fight.target === player }, timeoutTicks = FIRST_ATTACK) { "no first attack: ${state(boss)}" }
            player.teleport(HIDDEN_FROM_SOUTH)
            fight.rotation = 0
            fight.phaseIndex = CLOUD_ORB_PHASE - 1
            fight.spent = false
            fight.diving = true
            fight.surfaceAt = 0
            advanceUntil({ topUp(); fight.phase === green && !fight.diving }, timeoutTicks = WAIT_TICKS) { "she didn't surface as green in the south: ${state(boss)}" }
            check(!script().sees(boss, HIDDEN_FROM_SOUTH)) { "she can see $HIDDEN_FROM_SOUTH from ${boss.coords}" }
            val attacksBefore = fight.attacks
            val spentBefore = fight.unseenSpent
            // Her clouds are lasting pools (BossMoves): those that form now, not her opening's still lingering.
            val oldPools = deps.moves.poolTiles(boss)
            val newPools = HashSet<CoordGrid>()
            var snakelings = 0
            var ticks = 0
            while (!fight.diving && ticks++ < HIDDEN_PHASE_TICKS * 2) {
                tick()
                if (player.isVenomed) player.cureVenom()
                snakelings = maxOf(snakelings, fight.snakelings.size)
                newPools += deps.moves.poolTiles(boss) - oldPools
            }
            check(fight.diving) { "behind the pillar she never dived: ${state(boss)}" }
            check(fight.attacks - attacksBefore == green.steps.size) { "${fight.attacks - attacksBefore} of the phase's ${green.steps.size} steps made" }
            check(fight.unseenSpent == spentBefore) { "${fight.unseenSpent - spentBefore} of her barrages or orbs were spent unseen" }
            check(newPools.isNotEmpty()) { "no cloud formed while the player hid" }
            advanceUntil({ topUp(); fight.snakelings.isNotEmpty() || snakelings > 0 }, timeoutTicks = WAIT_TICKS + ZulrahScript.ORB_LAND_TICKS) { "no snakeling from her orbs" }
        }

    /** Every attack of hers (NvPCombat's NpcAttackHitEvent), with whether she was under as she made it. */
    class HerAttacks : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<NpcAttackHitEvent> {
                if (npc.type.internalName != MAIN) return@onEvent
                seen += Seen(npc.visType.internalName.orEmpty(), type, ZulrahScript.live?.fightOf(npc)?.diving == true)
            }
        }

        data class Seen(val form: String, val type: HitType, val diving: Boolean)

        companion object {
            val seen: MutableList<Seen> = java.util.Collections.synchronizedList(ArrayList())
        }
    }

    /* Helpers */

    /** Every test: her fight ends once it is over, pass or fail (the arena's zones are shared between tests). */
    private fun GameTestState.fightTest(vararg extra: KClass<out PluginScript>, body: GameTestScope.(Deps) -> Unit) =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, *extra) { deps ->
            ZulrahScript.forceRotation = 0
            try {
                body(deps)
            } finally {
                ZulrahScript.forceRotation = null
                val live = ZulrahScript.live
                if (live != null) for (npc in deps.npcs.filter { it.type.internalName == MAIN }) live.fightOf(npc)?.let { live.end(it) }
            }
        }

    private fun script(): ZulrahScript = checkNotNull(ZulrahScript.live) { "Zulrah's script isn't running" }

    private fun fight(boss: Npc): ZulrahScript.Fight = checkNotNull(script().fightOf(boss)) { "no fight" }

    /** In by the arena (on_entry spawns her), then on [SAFE]: off every cloud and from under her. */
    private fun GameTestScope.enter(deps: Deps): Npc {
        for (x in ZONES_X) for (z in ZONES_Z) allocZoneCollision(CoordGrid(x, z, 0))
        allocZoneCollision(SAFE_LOGOUT)
        // The live map marks her shrine multi-combat (multiway.json "Zulrah"); the test map has no areas. Without it
        // NvPCombatScript drops her off her target once a snakeling attacks too. Read from the file, so a spot of hers
        // outside the file's box fails here as it would live.
        if (marked !== deps.index) {
            for (zone in ShrineMultiway.zones()) deps.index.registerAll(zone, listOf(areas.multiway.id.toShort()).iterator())
            marked = deps.index
        }
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        advance(ticks = CLOCK_WARMUP)
        player.placeAt(SAFE_LOGOUT)
        BossArenas.enter(player, ZulrahScript.KEY)
        player.placeAt(SAFE)
        val boss =
            checkNotNull(deps.npcs.firstOrNull { it.type.internalName == MAIN && it.isSlotAssigned && it.hitpoints > 0 }) { "no Zulrah spawned" }
        boss.infoProtocol = ObservedNpcInfo
        boss.regenClock = Int.MAX_VALUE
        check(boss.coords == ZulrahScript.Spot.Middle.grid) { "she spawned at ${boss.coords}" }
        val fight = checkNotNull(script().fightOf(boss)) { "her arena's spawn started no fight" }
        check(fight.phase === ZulrahScript.OPENING && fight.forms == listOf(ZulrahScript.Form.Green)) { "she didn't open green in the middle" }
        return boss
    }

    /** Her white orb, by her own hook: the snakeling it brings. */
    private fun GameTestScope.orb(boss: Npc): Npc {
        val fight = fight(boss)
        val event = BossHookEvent(boss, player, ZulrahScript.ORB_HOOK)
        eventBus.publish(event)
        check(event.answered) { "her script didn't answer ${ZulrahScript.ORB_HOOK}" }
        advanceUntil({ topUp(); fight.snakelings.isNotEmpty() }, timeoutTicks = ZulrahScript.ORB_LAND_TICKS + 2) { "no snakeling from her orb" }
        return fight.snakelings.single()
    }

    /**
     * Her red phase's first tail has swung: its step made (zulrah_step runs after its scatter_strikes, on the same
     * tick), in her magma form. Not "an attack since entry": the opening's four barrages are attacks too.
     */
    private fun firstTailSwung(boss: Npc, fight: ZulrahScript.Fight): Boolean =
        fight.phase.form == ZulrahScript.Form.Red && fight.stepIndex >= 1 && boss.visType.internalName == MAGMA

    private fun GameTestScope.arrowsLeft(): Int = player.worn[Wearpos.Quiver.slot]?.count ?: 0

    private fun GameTestScope.pray() {
        VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, 1)
        VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, 1)
    }

    private fun GameTestScope.topUp() {
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.prayer, 99)
    }

    /** One tick, the player kept alive. */
    private fun GameTestScope.tick() {
        topUp()
        advance(ticks = 1)
    }

    private fun GameTestScope.hit(deps: Deps, boss: Npc, type: HitType, damage: Int, delay: Int = 1) {
        boss.queueHit(player, delay, type, damage, deps.npcHit)
    }

    private fun queued(deps: Deps): Int = deps.worldQueues.size

    /** Zulrah's scales on the floor round the player (her 100% drop). */
    private fun GameTestScope.scales(deps: Deps): Int {
        var n = 0
        for (dx in -LOOT_RADIUS..LOOT_RADIUS) for (dz in -LOOT_RADIUS..LOOT_RADIUS) {
            // Their count, not the piles: a second kill's scales stack on the first pile.
            n += deps.objRepo.findAll(player.coords.translate(dx, dz)).filter { objTypes[it].internalName == SCALES }.sumOf { it.count }
        }
        return n
    }

    /** A loc on a tile beside [at] or on it: on the test world's open floor, only her Zul-andra teleport scroll. */
    private fun GameTestScope.scrollNear(at: CoordGrid): Boolean {
        for (dx in -1..1) for (dz in -1..1) {
            val t = at.translate(dx, dz)
            if (findLocs(t).any { it.coords == t }) return true
        }
        return false
    }

    private fun GameTestScope.state(boss: Npc): String {
        val fight = script().fightOf(boss)
        return "she is ${boss.visType.internalName} at ${boss.coords} with ${boss.hitpoints}; phase ${fight?.phase?.form}/${fight?.phase?.spot} " +
            "step ${fight?.stepIndex} attacks ${fight?.attacks} diving ${fight?.diving} spent ${fight?.spent} next ${BossAttackLimits.of(boss)}; " +
            "player at ${player.coords} with ${player.hitpoints}"
    }

    /** One tick of her, for a stalled phase's failure message: what her next attack waits for. */
    private fun GameTestScope.traceLine(boss: Npc, fight: ZulrahScript.Fight, tick: Int): String {
        val interaction = boss.interaction
        return "t$tick ${fight.phase.form}/${fight.phase.spot} step ${fight.stepIndex}/${fight.phase.steps.size} spent=${fight.spent} " +
            "diving=${fight.diving} next=${BossAttackLimits.of(boss)} vis=${boss.visType.internalName} at ${boss.coords} " +
            "interaction=${interaction?.javaClass?.simpleName} ap=${interaction?.apRange} held=${NpcApRanges[boss]} " +
            "mode=${boss.mode} delay=${boss.actionDelay - boss.currentMapClock} apart=${NpcAttackChoosers.tilesApart(boss, player)} " +
            "player ${player.coords} hp ${player.hitpoints} snakelings ${fight.snakelings.size}"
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
        const val MAIN = "snakeboss_boss_ranged"
        const val MAGMA = "snakeboss_boss_melee"
        const val TANZANITE = "snakeboss_boss_magic"
        const val SCALES = "snakeboss_scale"
        val FORMS = listOf(MAIN, MAGMA, TANZANITE)
        const val PLAYER_HP = 99
        const val CLOCK_WARMUP = 10
        const val BIG_HIT = 80
        const val ARROWS = 100
        const val SMALL_HIT = 7
        const val CAP_TRIES = 6
        /** A hit thrown as her phase ends, landing once she is under (her dive follows her last attack's 3 ticks). */
        const val IN_FLIGHT = 4
        /** The opening's four barrages (speed 3), her dive and the red tail's stare, with room. */
        const val TAIL_WAIT = 80
        /** From the first tail's swing to the second's (her speed 6), with room. */
        const val TWO_TAILS = 10
        /** From a swing to its landing (land_ticks 5), with room. */
        const val TAIL_LANDS = 8
        const val TAIL_MIN = 20
        const val TAIL_MAX = 30
        const val FIRST_ATTACK = 12
        const val WAIT_TICKS = 12
        /** The opening's four barrages and her dive, with room. */
        const val DIVE_WAIT = 30
        /** A whole rotation: 75 attacks of speed 3 (the tail 6), 11 dives, with room. */
        const val CYCLE_TICKS = 900
        /** Her opening's green, rotation 1's red and blue, and green again: each form dived at least once. */
        const val DIVES_SEEN = 4
        /** The opening (4), red (2 tails of 6), blue (4) and green's 11 attacks, four dives, with room. */
        const val DIVES_WAIT = 250
        /** Four attacks at her speed 3 and her last's 3 ticks before she sinks, with room. */
        const val HIDDEN_PHASE_TICKS = 24
        /** On the island, out of her sight from her middle spot (a pillar between: the real map's line of sight). */
        val HIDDEN_FROM_MIDDLE = CoordGrid(2264, 3070, 0)
        /** On the island, out of her sight from her south spot (the same check). */
        val HIDDEN_FROM_SOUTH = CoordGrid(2272, 3073, 0)
        /** Rotation 1's green in the south of barrages and orbs only: its index in ZulrahScript.ROTATIONS[0]. */
        const val CLOUD_ORB_PHASE = 5
        /** How many of her last ticks a stalled phase's failure message shows. */
        const val TRACE_TICKS = 30
        /** Her rotation 1 Jad phase (Green at West): its index in ZulrahScript.ROTATIONS[0]. */
        const val JAD_PHASE = 7
        /** From her surfacing into the Jad phase to two of its attacks (speed 3), with room. */
        const val JAD_WAIT = 40
        /** The longest delay her moves put on the world queue (the tail's 5), with room. */
        const val QUEUE_DRAIN = 8
        const val DEATH_TICKS = 20
        /** The arena's inside check (4 ticks) and its reset, with room. */
        const val RESET_TICKS = 8
        /** BossArena's wait for a dying on_entry boss (DEATH_WAIT_TICKS 30) and its reset, with room. */
        const val ARENA_DEATH_WAIT = 40
        const val LOOT_RADIUS = 2
        val ZONES_X = listOf(2248, 2256, 2264, 2272, 2280)
        val ZONES_Z = listOf(3048, 3056, 3064, 3072, 3080)
        /** specs/zulrah.toml: the safe logout and the exit's landing, at Zul-Andra. */
        val SAFE_LOGOUT = CoordGrid(2205, 3056, 0)
        /**
         * On the island's west arm (real map: x 2262-2264 at z 3071-3077), its whole 3x3 island too, off every cloud
         * (specs/zulrah.toml at_nearest, spread 1). Not south of her middle spot: row 3071 there is swamp.
         */
        val SAFE = CoordGrid(2263, 3075, 0)
        /** Two tiles north of [SAFE], on the arm: out of a tail's 3x3 round it, off every cloud, not under her. */
        val DODGE = CoordGrid(2263, 3077, 0)

        /** Wiki "Zulrah/Strategies", Rotations: each phase's form (Serpentine, Magma, Tanzanite) and spot. */
        val WIKI_ROTATIONS =
            listOf(
                "RM BM GS RM BW GS BS GW RM",
                "RM BM GW BS RM GE BS GW RM",
                "GE RM BW GS BE GM GW BM GE BM",
                "BE GS BW RM GE GS BW GM BM GE BM",
            )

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
                ZulrahScript::class,
            )
    }
}

/**
 * multiway.json's "Zulrah" area (the cache enricher's, which the live boot marks multiway), read from the file itself.
 * The same reader as KrakenFightTest's RoomMultiway (quests' integration tests can't share this module's).
 */
private object ShrineMultiway {
    private const val FILE = "api/cache-enricher/src/main/resources/org/rsmod/api/cache/enricher/map/area/multiway.json"

    /** Its x and z, from the polygon's corners (it must be one box). */
    val box: Pair<IntRange, IntRange> by lazy {
        val cwd = File(System.getProperty("user.dir")).absoluteFile
        val root = generateSequence(cwd) { it.parentFile }.firstOrNull { File(it, FILE).isFile } ?: error("no $FILE above $cwd")
        val text = File(root, FILE).readText()
        val start = text.indexOf("\"name\" : \"Zulrah\"")
        check(start >= 0) { "no Zulrah area in $FILE" }
        val end = text.indexOf("\"name\" :", start + 1).let { if (it < 0) text.length else it }
        val corners =
            Regex("\"x\"\\s*:\\s*(\\d+),\\s*\"z\"\\s*:\\s*(\\d+)").findAll(text.substring(start, end))
                .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
                .toList()
        val xs = corners.map { it.first }.toSet()
        val zs = corners.map { it.second }.toSet()
        check(corners.size == 4 && xs.size == 2 && zs.size == 2) { "the Zulrah area isn't one box: $corners" }
        xs.min()..xs.max() to zs.min()..zs.max()
    }

    /** [at] (an npc's south-west tile, which NvPCombatScript's multi check reads) is inside it. */
    fun contains(at: CoordGrid): Boolean = at.x in box.first && at.z in box.second

    fun zones(): Set<ZoneKey> = box.first.flatMap { x -> box.second.map { z -> ZoneKey.from(CoordGrid(x, z)) } }.toSet()
}
