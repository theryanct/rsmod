package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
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
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.hydra.AlchemicalHydraScript
import org.rsmod.content.bosses.hydra.HydraDropsScript
import org.rsmod.content.bosses.hydra.HydraSpecials
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.bosses.toolkit.BossAttackLimits
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.PrayerRepository
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerDrainScript
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Alchemical Hydra (specs/alchemical_hydra.toml, hydra/) with the real combat scripts and the boss engine, on an
 * empty test map at his chamber's coordinates (Wiki "Alchemical Hydra", "Alchemical Hydra/Strategies"):
 * - shielded (75% less) until the vent that beats his form sprays him; another vent empowers him instead;
 * - at 75% a head falls: the transition, then the electric form, shielded again;
 * - a solo kill through all four forms (only the enraged one dies), counted in the collection log;
 * - poison: pools on and around the player that hurt while stood on; lightning: currents that bind, gone on a phase
 *   change; fire: the bind, the walls and the tracking fire, then his attacks again;
 * - the ring pieces come eye, fang, heart, and the count is saved over a logout.
 */
@Execution(ExecutionMode.SAME_THREAD)
class AlchemicalHydraFightTest {
    /**
     * Each test's hydra, with the repository that added him. The test worlds share one collision map, but each test has
     * its own npc list: a hydra left there kept his 6x6 npc block, and the next test's hydra (spawned beside it) could
     * never step (CI 51270513458: 0x80000 on his tiles before he spawned; his real-gear kill never moved). He leaves the
     * way the game's npcs do, through the repository's del, which takes his block with him.
     */
    private val spawned = ArrayList<Pair<NpcRepository, Npc>>()

    @AfterEach
    fun removeHydras() {
        for ((repo, npc) in spawned) {
            // His fire special's blockers sit in the shared collision map: they go before he does.
            AlchemicalHydraScript.live?.specials()?.end(npc)
            if (npc.isSlotAssigned) repo.del(npc, Int.MAX_VALUE)
        }
        spawned.clear()
    }

    class Deps
    @Inject
    constructor(
        val ai: AiPlayerInteractions,
        val modifier: NpcHitModifier,
        val prayers: PrayerRepository,
        val locs: LocRepository,
        val npcs: NpcList,
        val collision: CollisionFlagMap,
    )

    @Test
    fun GameTestState.`shielded until the right vent sprays him and a wrong vent empowers him`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            // His 6x6 over the red vent (1371,10263): the one that beats his serpentine form.
            val hydra = setUp(CoordGrid(1369, 10261, 0))
            val fight = script().startFight(hydra)
            check(fight.shielded) { "not shielded at the start" }
            check(hitFor(deps, hydra, 40) == AlchemicalHydraScript.shieldedDamage(40)) { "shielded hit wasn't cut" }
            script().judgeVentsNow(hydra)
            check(!fight.shielded && !fight.empowered) { "the red vent left him shielded=${fight.shielded} empowered=${fight.empowered}" }
            check(hitFor(deps, hydra, 40) == 40) { "an unshielded hit was cut" }
        }

    @Test
    fun GameTestState.`a wrong vent empowers him and leaves his shield`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            // Over the green vent (1371,10272), the electric form's.
            val hydra = setUp(CoordGrid(1369, 10270, 0))
            val fight = script().startFight(hydra)
            script().judgeVentsNow(hydra)
            check(fight.shielded && fight.empowered) { "green vent: shielded=${fight.shielded} empowered=${fight.empowered}" }
            fight.attacks = 1
            check(AlchemicalHydraScript.next(fight).endsWith("_empowered")) { "next attack ${AlchemicalHydraScript.next(fight)}" }
        }

    @Test
    fun GameTestState.`at 75 percent a head falls and the electric form is shielded again`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val hydra = setUp(SPAWN)
            fightBack(deps, hydra)
            advanceUntil({ script().fightOf(hydra) != null }, timeoutTicks = START_WAIT) { "no fight: ${state(hydra)}" }
            val fight = checkNotNull(script().fightOf(hydra))
            fight.shielded = false
            hydra.hitpoints = hydra.baseHitpointsLvl * 70 / 100
            // advanceUntil's last block is only its timeout message: the per-tick work goes in the condition.
            advanceUntil({
                holdPlayer()
                fight.phase == 1 && !fight.changing
            }, timeoutTicks = CHANGE_WAIT) { "no electric form: ${state(hydra)}" }
            check(hydra.visType.internalName == "hydraboss_4") { "form ${hydra.visType.internalName}" }
            check(fight.shielded) { "the electric form isn't shielded" }
        }

    /**
     * His last change ends with him at 0 hitpoints (a hit landed while his head fell): the enraged form still comes, and
     * he dies. The change used to give up at 0 and leave him as the transition npc, who never dies (review 12-25).
     */
    @Test
    fun GameTestState.`a change to enraged that ends at 0 hitpoints still brings the enraged form, who dies`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class, CollectionLogScript::class) { deps ->
            val hydra = setUp(SPAWN)
            fightBack(deps, hydra)
            advanceUntil({ script().fightOf(hydra) != null }, timeoutTicks = START_WAIT) { "no fight: ${state(hydra)}" }
            val fight = checkNotNull(script().fightOf(hydra))
            fight.phase = AlchemicalHydraScript.ENRAGED - 1
            hydra.hitpoints = hydra.baseHitpointsLvl * 20 / 100
            advanceUntil({
                holdPlayer()
                fight.changing
            }, timeoutTicks = CHANGE_WAIT) { "no change to enraged: ${state(hydra)}" }
            hydra.hitpoints = 0
            advanceUntil({
                holdPlayer()
                !fight.changing
            }, timeoutTicks = CHANGE_WAIT) { "stuck in the change at 0 hitpoints: ${state(hydra)}" }
            check(hydra.visType.internalName == "hydraboss_2") { "form ${hydra.visType.internalName}" }
            check(hydra.hitpoints > 0) { "enraged at ${hydra.hitpoints} hitpoints" }
            var ticks = 0
            while (player.collectionLog.kills["alchemical hydra"] != 1 && ticks < KILL_TICKS) {
                if (ticks % 2 == 0 && hydra.hitpoints > 0) {
                    hydra.heroPoints(player, minOf(BLOW, hydra.hitpoints))
                    hydra.queueHit(player, 1, HitType.Melee, BLOW, deps.modifier)
                }
                holdPlayer()
                advance(ticks = 1)
                ticks++
            }
            check(player.collectionLog.kills["alchemical hydra"] == 1) { "the enraged form never died: ${state(hydra)}" }
        }

    /** Every later form and transition has his first form's reach, range and wander (the electric form's had 1, CI 51250724987). */
    @Test
    fun GameTestState.`every form has his first form's reach`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val first = npcTypes.values.first { it.internalName == AlchemicalHydraScript.MAIN }
            val firstReach = listOf(first.attackRange, first.maxRange, first.wanderRange)
            check(first.attackRange > 1) { "his first form has no ranged reach: $firstReach" }
            for (name in FORMS_AND_TRANSITIONS) {
                val form = npcTypes.values.first { it.internalName == name }
                val reach = listOf(form.attackRange, form.maxRange, form.wanderRange)
                check(reach == firstReach) { "$name attack/max/wander range $reach, his first form's $firstReach" }
            }
        }

    /**
     * A player who fights from the chamber's north-east, 9 tiles from his spawn (the real-gear kill's spot, CI
     * 51250724987): once the first head has fallen, the electric form still attacks them. Before, his forms had the
     * default reach (7 + 1; only his first form has his attack range 10): a hit from there made him flee
     * (playerEscape, as an npc whose attacker is out of its range does) instead of attack, and he never attacked again.
     */
    @Test
    fun GameTestState.`the electric form keeps attacking a player 9 tiles from his spawn`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val hydra = setUp(SPAWN)
            fightBack(deps, hydra)
            advanceUntil({ script().fightOf(hydra) != null }, timeoutTicks = START_WAIT) { "no fight: ${state(hydra)}" }
            val fight = checkNotNull(script().fightOf(hydra))
            fight.shielded = false
            hydra.hitpoints = hydra.baseHitpointsLvl * 70 / 100
            advanceUntil({
                holdPlayer()
                fight.phase == 1 && !fight.changing
            }, timeoutTicks = CHANGE_WAIT) { "no electric form: ${state(hydra)}" }
            // The player shoots him from there with a rune crossbow (real attacks: each hit queues his retaliation).
            player.setBaseLevel(stats.ranged, LEVEL)
            player.setCurrentLevel(stats.ranged, LEVEL)
            wear(Wearpos.RightHand, "xbows_crossbow_runite")
            wear(Wearpos.Quiver, "xbows_crossbow_bolts_runite", BOLTS)
            standAt(FAR_TILE)
            player.opNpc2(hydra)
            val before = fight.attacks
            val seen = linkedSetOf<String>()
            var ticks = 0
            while (fight.attacks == before && ticks < FAR_WAIT) {
                holdPlayer()
                if (player.coords != FAR_TILE) {
                    standAt(FAR_TILE)
                    player.opNpc2(hydra)
                }
                seen += "${hydra.mode}/${hydra.interaction?.javaClass?.simpleName}"
                advance(ticks = 1)
                ticks++
            }
            check(fight.attacks > before) { "no attack in $FAR_WAIT ticks at $FAR_TILE; mode/interaction $seen; ${state(hydra)}" }
        }

    /**
     * Strategies: "the player should stand right next to the red chemical vat ... so that the Hydra is automatically
     * lured to the red chemical pool as soon as it spawns". From beside the vat (the cache map's, south-east corner),
     * shooting him, he walks onto the red vent and its spray takes his shield. Before, he stood at his spawn (his reach
     * 10 covers the whole chamber) and was never sprayed (51261515041: right vent in 0 of 3 phases).
     */
    @Test
    fun GameTestState.`lured from beside the red vat he walks onto the red vent and loses his shield`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val hydra = setUp(SPAWN)
            player.setBaseLevel(stats.ranged, LEVEL)
            player.setCurrentLevel(stats.ranged, LEVEL)
            wear(Wearpos.RightHand, "xbows_crossbow_runite")
            wear(Wearpos.Quiver, "xbows_crossbow_bolts_runite", BOLTS)
            val tile = VAT_TILES[0]
            standAt(tile)
            hydra.opPlayer2(player, deps.ai)
            player.opNpc2(hydra)
            val path = linkedSetOf<CoordGrid>()
            var ticks = 0
            while ((script().fightOf(hydra)?.shielded != false) && ticks < LURE_WAIT) {
                holdPlayer()
                if (player.coords != tile) {
                    standAt(tile)
                    player.opNpc2(hydra)
                }
                path += hydra.coords
                advance(ticks = 1)
                ticks++
            }
            check(script().fightOf(hydra)?.shielded == false) {
                "still shielded after $LURE_WAIT ticks with the player at $tile; his south-west tiles $path; ${state(hydra)}"
            }
            check(AlchemicalHydraScript.under(hydra.coords, AlchemicalHydraScript.VENT_TILES[0])) { "not over the red vent: ${state(hydra)}" }
        }

    @Test
    fun GameTestState.`a solo kill goes through all four forms`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class, CollectionLogScript::class) { deps ->
            val hydra = setUp(SPAWN)
            fightBack(deps, hydra)
            advanceUntil({ script().fightOf(hydra) != null }, timeoutTicks = START_WAIT) { "no fight: ${state(hydra)}" }
            val forms = linkedSetOf<String?>()
            var ticks = 0
            while (player.collectionLog.kills["alchemical hydra"] != 1 && ticks < KILL_TICKS) {
                script().fightOf(hydra)?.shielded = false
                forms += hydra.visType.internalName
                if (ticks % 2 == 0 && hydra.hitpoints > 0) {
                    // A queued hit gives no hero points (only the player's own attacks do): without them his death finds
                    // no hero, so no kill is counted (51247677297).
                    hydra.heroPoints(player, minOf(BLOW, hydra.hitpoints))
                    hydra.queueHit(player, 1, HitType.Melee, BLOW, deps.modifier)
                }
                holdPlayer()
                advance(ticks = 1)
                ticks++
            }
            check(player.collectionLog.kills["alchemical hydra"] == 1) { "no kill in $KILL_TICKS ticks; forms $forms; ${state(hydra)}" }
            for (form in listOf("hydraboss", "hydraboss_4", "hydraboss_3", "hydraboss_2")) {
                check(form in forms) { "never saw $form: $forms" }
            }
        }

    /**
     * A solo kill as a player does it, with ordinary gear for a 95 Slayer task (90s, rune crossbow, black d'hide):
     * the player stands beside the chemical vat behind the vent that beats his form (Strategies: "stand right next to
     * the red chemical vat"), so he walks over it; every phase's right vent must spray him,
     * prays against his next style with clicks on the prayer tab (it drains), steps off pools and fires, and eats at
     * the Wiki's numbers (a shark heals 20; a prayer potion dose 7 + 25%: the test world has no food or potion
     * scripts, rsmod-backlog#1469). His values are the Wiki's: the numbers are printed, not tuned to.
     */
    @Test
    fun GameTestState.`a real-gear solo kill prints its ticks and supplies`() =
        runInjectedGameTest(
            Deps::class, FightModule, *SCRIPTS, BossArenaScript::class, CollectionLogScript::class, PrayerDrainScript::class,
        ) { deps ->
            val hydra = setUp(SPAWN)
            for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.ranged, stats.hitpoints)) {
                player.setBaseLevel(stat, LEVEL)
                player.setCurrentLevel(stat, LEVEL)
            }
            player.setBaseLevel(stats.prayer, PRAYER_LEVEL)
            player.setCurrentLevel(stats.prayer, PRAYER_LEVEL)
            val gear =
                listOf(
                    Wearpos.Hat to "coif",
                    Wearpos.Torso to "black_dragonhide_body",
                    Wearpos.Legs to "black_dragonhide_chaps",
                    Wearpos.Hands to "black_dragon_vambraces",
                    Wearpos.Front to "amulet_of_glory",
                    Wearpos.Feet to "boots_of_stone",
                    Wearpos.RightHand to "xbows_crossbow_runite",
                )
            for ((pos, name) in gear) wear(pos, name)
            wear(Wearpos.Quiver, "xbows_crossbow_bolts_runite", BOLTS)
            var ticks = 0
            var sharks = 0
            var doses = 0
            var sprayed = 0
            var phase = -1
            var drained = 0
            var lastPrayer = player.prayerLvl
            val trace = ArrayList<String>()
            var reclicks = 0
            var lastAttacks = -1
            var quiet = 0
            var longestQuiet = 0
            var lowest = player.hitpoints
            var walking: CoordGrid? = null
            var walkTicks = 0
            var longestWalk = 0
            var atVat = 0
            // Per phase (0..3, 3 = enraged): ticks, sharks, his hitpoints lost, the player's lost, ticks on a pool or fire.
            val pTicks = IntArray(4)
            val pSharks = IntArray(4)
            val pDealt = IntArray(4)
            val pTaken = IntArray(4)
            val pHazard = IntArray(4)
            var lastHydraHp = hydra.hitpoints
            val geysers = ArrayList<String>()
            // The tile the player lures him from this phase (its vat first, a re-lure's tile after); misses in a row; re-lures.
            var lure: CoordGrid? = null
            var misses = 0
            val relures = IntArray(3)
            while (player.collectionLog.kills["alchemical hydra"] != 1 && ticks < REAL_KILL_TICKS) {
                val fight = script().fightOf(hydra)
                val hazards = script().specials().pools(hydra) + script().specials().flames(hydra)
                // Each phase: walk to its vat, so his walk to the player takes him over its vent; still shielded and
                // off it (a dodge, his fire special's push) with nothing burning there: walk back, as a real player re-lures.
                if (fight != null && fight.phase != phase) {
                    phase = fight.phase
                    misses = 0
                    lure = if (phase < AlchemicalHydraScript.ENRAGED) lureTile(phase) else null
                    lure?.let { walking = walkTo(deps, it) }
                } else if (fight != null && fight.shielded && !fight.changing && phase in 0 until AlchemicalHydraScript.ENRAGED &&
                    walking == null && lure != null && player.coords != lure && lure !in hazards && !player.isFrozen()
                ) {
                    walking = walkTo(deps, lure!!)
                }
                if (walking != null) longestWalk = maxOf(longestWalk, ++walkTicks)
                if (walking != null && (player.coords == walking || player.isFrozen())) {
                    walking = null
                    walkTicks = 0
                    player.opNpc2(hydra)
                }
                if (phase in 0 until AlchemicalHydraScript.ENRAGED && player.coords == lureTile(phase)) atVat = atVat or (1 shl phase)
                if (fight != null && !fight.shielded && phase < AlchemicalHydraScript.ENRAGED) sprayed = sprayed or (1 shl phase)
                if (ticks == 0) player.opNpc2(hydra)
                // A player whose attack stopped (no line to him from there) clicks him again, as a real one does.
                else if (walking == null && fight != null && player.interaction == null && !player.isFrozen()) {
                    reclicks++
                    player.opNpc2(hydra)
                }
                // The re-click must not hide a boss that stopped fighting: his own attacks keep coming.
                if (fight == null || fight.changing || script().specials().firing(hydra) || fight.attacks != lastAttacks) {
                    lastAttacks = fight?.attacks ?: lastAttacks
                    quiet = 0
                } else if (++quiet > longestQuiet) longestQuiet = quiet
                clickProtect(deps, fight?.style ?: HitType.Ranged)
                // Off a pool or a fire: one real step to a tile beside it (no wall between), then the attack again.
                if (player.coords in hazards && !player.isFrozen()) {
                    val safe = STEPS.map { (dx, dz) -> player.coords.translate(dx, dz) }
                        .firstOrNull {
                            it !in hazards && AlchemicalHydraScript.inChamber(it) && !AlchemicalHydraScript.under(hydra.coords, it) &&
                                oneStep(deps, player.coords, it)
                        }
                    if (safe != null) walking = walkTo(deps, safe)
                }
                lowest = minOf(lowest, player.hitpoints)
                val at = phase.coerceIn(0, 3)
                pTicks[at]++
                if (player.coords in hazards) pHazard[at]++
                if (player.hitpoints < EAT_BELOW) {
                    sharks++
                    pSharks[at]++
                    player.setCurrentLevel(stats.hitpoints, minOf(LEVEL, player.hitpoints + SHARK_HEALS))
                }
                drained += maxOf(0, lastPrayer - player.prayerLvl)
                if (player.prayerLvl * 3 < PRAYER_LEVEL) {
                    doses++
                    player.setCurrentLevel(stats.prayer, minOf(PRAYER_LEVEL, player.prayerLvl + 7 + PRAYER_LEVEL / 4))
                }
                lastPrayer = player.prayerLvl
                // What he is doing, each time it changes (51247677297: he stopped attacking after his first change).
                val doing =
                    "phase=${fight?.phase} attacks=${fight?.attacks} next=${BossAttackLimits.of(hydra)} " +
                        "target=${hydra.interaction?.javaClass?.simpleName} held=${hydra.actionDelay > hydra.currentMapClock} " +
                        "form=${hydra.visType.internalName} hp=${hydra.hitpoints}"
                if (doing.substringBefore(" hp=") != trace.lastOrNull()?.substringAfter(": ")?.substringBefore(" hp=")) trace += "t$ticks: $doing"
                check(player.hitpoints > 0) { "the player died at tick $ticks ($sharks sharks); ${state(hydra)}" }
                val hpBefore = player.hitpoints
                val shieldedBefore = fight?.shielded
                val sw = hydra.coords
                val stood = player.coords
                advance(ticks = 1)
                ticks++
                // The tick his vents are judged (map clock VENT_EVERY, at VENT_JUDGED): where he and the player stood.
                val clock = Math.floorMod(hydra.currentMapClock, AlchemicalHydraScript.VENT_EVERY)
                if (fight != null && phase in 0 until AlchemicalHydraScript.ENRAGED && clock in AlchemicalHydraScript.VENT_JUDGED..AlchemicalHydraScript.VENT_JUDGED + 1) {
                    val vent = AlchemicalHydraScript.VENT_TILES[phase]
                    val colour = listOf("red", "green", "blue")[phase]
                    val now = script().fightOf(hydra)
                    geysers += "HYDRA-GEYSER t$ticks clock=$clock phase=$phase vent=$colour ${vent.x},${vent.z} sw=${sw.x},${sw.z}->${hydra.coords.x},${hydra.coords.z} " +
                        "under=${AlchemicalHydraScript.under(hydra.coords, vent)} player=${stood.x},${stood.z}->${player.coords.x},${player.coords.z} " +
                        "shielded=$shieldedBefore->${now?.shielded} counted=${shieldedBefore == true && now?.shielded == false}"
                    // A real player sees him stand beside the vent: after two judgements in a row, he lures him again.
                    if (clock == AlchemicalHydraScript.VENT_JUDGED && now != null && now.shielded && !now.changing) {
                        if (!AlchemicalHydraScript.under(hydra.coords, vent)) misses++ else misses = 0
                    }
                    if (misses >= 2 && walking == null && !player.isFrozen()) {
                        check(relures[phase] < RELURES_MAX) {
                            "phase $phase: the right vent not under him after $RELURES_MAX re-lures\n" + geysers.takeLast(TRACE_LINES).joinToString("\n")
                        }
                        val to = checkNotNull(relureTile(deps, hydra.coords, vent, hazards)) {
                            "phase $phase: no tile to lure him onto $vent from ${hydra.coords}\n" + geysers.takeLast(TRACE_LINES).joinToString("\n")
                        }
                        relures[phase]++
                        misses = 0
                        lure = to
                        walking = walkTo(deps, to)
                        geysers += "HYDRA-RELURE t$ticks phase=$phase sw=${hydra.coords.x},${hydra.coords.z} to=${to.x},${to.z}"
                    }
                }
                pTaken[at] += maxOf(0, hpBefore - player.hitpoints)
                if (hydra.isSlotAssigned) {
                    pDealt[at] += maxOf(0, lastHydraHp - hydra.hitpoints)
                    lastHydraHp = hydra.hitpoints
                }
            }
            val potions = (doses + 3) / 4
            val vents = (0 until AlchemicalHydraScript.ENRAGED).count { sprayed and (1 shl it) != 0 }
            println(
                "Hydra real-gear solo kill: $ticks ticks (${ticks * 3 / 5} s), $sharks sharks, $doses prayer doses " +
                    "($potions potions, $drained prayer drained), right vent in $vents of 3 phases; gear ${gear.map { it.second }} + $BOLTS runite bolts, " +
                    "levels $LEVEL, prayer $PRAYER_LEVEL"
            )
            check(player.collectionLog.kills["alchemical hydra"] == 1) {
                "no kill in $REAL_KILL_TICKS ticks ($sharks sharks, $doses doses, vents $vents); ${state(hydra)}\n" +
                    trace.takeLast(TRACE_LINES).joinToString("\n")
            }
            val vats = (0 until AlchemicalHydraScript.ENRAGED).count { atVat and (1 shl it) != 0 }
            geysers.forEach(::println)
            for (ph in 0..3) {
                println(
                    "HYDRA-PHASE $ph ticks=${pTicks[ph]} sharks=${pSharks[ph]} dealt=${pDealt[ph]} taken=${pTaken[ph]} relures=${if (ph < 3) relures[ph] else 0} " +
                        "hazardTicks=${pHazard[ph]} vent=${ph < 3 && sprayed and (1 shl ph) != 0} vat=${ph < 3 && atVat and (1 shl ph) != 0}"
                )
            }
            println(
                "Hydra real-gear: the player clicked him again $reclicks times; his longest stretch without an attack $longestQuiet ticks; " +
                    "lowest hp $lowest; at the vat in $vats of 3 phases, longest walk $longestWalk ticks"
            )
            check(vats == AlchemicalHydraScript.ENRAGED) { "the player stood at the vat in $vats of 3 phases (longest walk $longestWalk ticks)" }
            check(longestQuiet <= PASSIVE_MAX) {
                "he went $longestQuiet ticks without an attack outside a change or a fire special (at most $PASSIVE_MAX; re-clicks $reclicks)"
            }
            check(drained > 0) { "the prayers never drained: not clicked on" }
            check(vents == AlchemicalHydraScript.ENRAGED) { "the right vent sprayed him in $vents of 3 phases ($ticks ticks, $sharks sharks, lowest hp $lowest, longest gap $longestQuiet)" }
        }

    @Test
    fun GameTestState.`poison lands on and around the player and its pool hurts`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val hydra = setUp(SPAWN)
            script().startFight(hydra)
            val spot = CoordGrid(1360, 10258, 0)
            player.placeAt(spot)
            script().specials().run(hydra, player, HydraSpecials.POISON, 0)
            advanceUntil({ spot in script().specials().pools(hydra) }, timeoutTicks = HydraSpecials.POISON_LAND_DELAY + 2) {
                "no pool on the player's tile: ${script().specials().pools(hydra)}"
            }
            check(script().specials().pools(hydra).size in 2..HydraSpecials.BLOBS) { "pools ${script().specials().pools(hydra)}" }
            holdPlayer()
            val before = player.hitpoints
            advance(ticks = 3)
            check(player.hitpoints < before) { "standing on a pool hurt nothing" }
        }

    @Test
    fun GameTestState.`lightning currents bind the player and a phase change ends them`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val hydra = setUp(CoordGrid(1358, 10253, 0))
            script().startFight(hydra)
            player.placeAt(HydraSpecials.LIGHTNING_CENTRE)
            script().specials().run(hydra, player, HydraSpecials.LIGHTNING, 1)
            advanceUntil({ script().specials().currents(hydra) > 0 }, timeoutTicks = HydraSpecials.LIGHTNING_SPREAD_AFTER + 2) { "no currents" }
            var bound = false
            repeat(HydraSpecials.CURRENT_LIFETIME) {
                holdPlayer()
                player.placeAt(HydraSpecials.LIGHTNING_CENTRE)
                advance(ticks = 1)
                bound = bound || player.isFrozen()
            }
            check(bound) { "a current never bound the player" }
            script().specials().run(hydra, player, HydraSpecials.LIGHTNING, 1)
            advanceUntil({ script().specials().currents(hydra) > 0 }, timeoutTicks = HydraSpecials.LIGHTNING_SPREAD_AFTER + 2) { "no currents again" }
            script().specials().phaseChanged(hydra)
            check(script().specials().currents(hydra) == 0) { "currents outlived the phase change" }
        }

    @Test
    fun GameTestState.`the fire special binds, lights its fires and gives his attacks back`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val hydra = setUp(HydraSpecials.CENTRE)
            script().startFight(hydra)
            player.placeAt(HydraSpecials.CENTRE.translate(-3, -3))
            script().specials().run(hydra, player, HydraSpecials.FIRE, 2)
            var bound = false
            var lit = false
            var blocked = 0
            // advanceUntil's last block is only its timeout message: the per-tick checks go in the condition.
            advanceUntil({
                holdPlayer()
                bound = bound || player.isFrozen()
                lit = lit || script().specials().flames(hydra).isNotEmpty()
                blocked = maxOf(blocked, script().specials().blockers(hydra))
                !script().specials().firing(hydra)
            }, timeoutTicks = FIRE_WAIT) { "the special never ended: ${state(hydra)}" }
            check(bound) { "the player was never bound" }
            check(lit) { "no fires" }
            // Released, he may attack at once (then his speed holds the next one); held, he'd wait out the special's long hold.
            check(hydra.actionDelay <= hydra.currentMapClock + ATTACK_SPEED) { "his attacks still held: ${hydra.actionDelay} at ${hydra.currentMapClock}" }
            // Solid while his side fires burn (Wiki Strategies: "For the duration of the side fires, the Hydra also becomes
            // a solid NPC"; the fork: FIRE_TICKS from the breath), so still there at his release, and gone when they end.
            check(blocked == 36) { "blockers over his 6x6: $blocked" }
            check(script().specials().blockers(hydra) == 36) { "blockers gone at his release: ${script().specials().blockers(hydra)}" }
            val under = hydra.coords.translate(2, 2)
            advanceUntil({ script().specials().blockers(hydra) == 0 }, timeoutTicks = HydraSpecials.FIRE_TICKS) {
                "blockers outlived his side fires: ${script().specials().blockers(hydra)}"
            }
            check(!deps.locs.findAll(under).any()) { "a blocker outlived his side fires at $under" }
        }

    @Test
    fun GameTestState.`his fire blockers go on a phase change`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val hydra = setUp(HydraSpecials.CENTRE)
            val under = hydra.coords.translate(2, 2)
            breatheUntilBlocked(hydra)
            // A phase change ends the special and takes them (the fork's phase change; Wiki: "it ends abruptly").
            script().specials().phaseChanged(hydra)
            check(script().specials().blockers(hydra) == 0) { "blockers outlived the phase change" }
            check(!deps.locs.findAll(under).any()) { "a blocker outlived the phase change at $under" }
        }

    @Test
    fun GameTestState.`his fire blockers go when the player leaves mid-fire, so nothing solid waits for the next fight`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class) { deps ->
            // setUp's player; its own Hydra stands outside the chamber, out of this (no fight of his starts).
            setUp(CoordGrid(1311, 10200, 0))
            // The arena's own spawn, as a player gets him (the on_entry path; its reset is what logout and death use too).
            player.placeAt(HydraSpecials.CENTRE.translate(-3, -3))
            BossArenas.enter(player, AlchemicalHydraScript.KEY)
            advance(ticks = 1)
            val hydra = checkNotNull(deps.npcs.firstOrNull { it.type.internalName == AlchemicalHydraScript.MAIN && it.coords == SPAWN }) {
                "no arena Hydra spawned"
            }
            val under = hydra.coords.translate(2, 2)
            breatheUntilBlocked(hydra)
            // Teleported out (on_leave): the arena resets, his fight ends and its blockers go with it.
            player.placeAt(CoordGrid(1311, 10188, 0))
            advanceUntil({ script().specials().blockers(hydra) == 0 }, timeoutTicks = ARENA_CHECK_WAIT) {
                "blockers outlived the arena's reset: ${script().specials().blockers(hydra)}"
            }
            check(!deps.locs.findAll(under).any()) { "a blocker outlived the arena's reset at $under" }
            check(script().fightOf(hydra) == null) { "his fight outlived the arena's reset" }
        }

    @Test
    fun GameTestState.`shielded and without a target he still changes at 825 and fights on (the Wiki's thresholds, 51758130369)`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            // 51758130369: at 0 he lost his target, held at 1, and never changed: his phase was read only on his attacks.
            val hydra = setUp(SPAWN)
            val fight = script().startFight(hydra)
            player.placeAt(HydraSpecials.CENTRE.translate(-3, -3))
            check(fight.shielded && fight.phase == 0) { "not shielded in his first phase: ${state(hydra)}" }
            hydra.noneMode()
            hydra.hitpoints = FIRST_THRESHOLD - 1
            advanceUntil({
                holdPlayer()
                fight.phase == 1 && !fight.changing
            }, timeoutTicks = CHANGE_WAIT) { "no change at ${FIRST_THRESHOLD - 1} hitpoints with no target: ${state(hydra)}" }
            val before = fight.attacks
            var t = 0
            while (fight.attacks == before && t++ < REACH_WAIT) {
                holdPlayer()
                advance(ticks = 1)
            }
            check(fight.attacks > before) { "after his change he never attacked again: ${state(hydra)}" }
        }

    @Test
    fun GameTestState.`the probe's tile 1361,10279 lies behind his north wall, so no player walks there`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            // 51758130369's dump: 1361,10278 has a wall and a projectile wall on its north side, 1361,10279 on its south.
            // The probe's player stood there only because the test's dodge teleported across it.
            setUp(SPAWN)
            val routes = RouteFinding(deps.collision)
            val inside = routes.findRoute(0, DOOR_INSIDE.x, DOOR_INSIDE.z, NORTH_WALL_TILE.x, NORTH_WALL_TILE.z, moveNear = false)
            check(inside.success) { "the tile inside his north wall $NORTH_WALL_TILE is not reached from his door $DOOR_INSIDE" }
            val behind = routes.findRoute(0, DOOR_INSIDE.x, DOOR_INSIDE.z, DEAD_PAIR_PLAYER.x, DEAD_PAIR_PLAYER.z, moveNear = false)
            check(!behind.success) { "the probe's tile $DEAD_PAIR_PLAYER is reached from his door: ${script().flagsBetween(DEAD_PAIR_HYDRA, DEAD_PAIR_PLAYER)}" }
        }

    @Test
    fun GameTestState.`after his fire special he hits a player on 1361,10278 inside his north wall from 1362,10272`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            // The probe's order on a tile a player reaches: his fight, the fire special, its blockers gone, then his 6x6
            // put back on 1362,10272 (he breathes on the centre now) and the player on 1361,10278.
            val hydra = setUp(DEAD_PAIR_HYDRA)
            val fight = script().startFight(hydra)
            player.placeAt(NORTH_WALL_TILE)
            hydra.opPlayer2(player, deps.ai)
            script().specials().run(hydra, player, HydraSpecials.FIRE, 2)
            advanceUntil({
                holdPlayer()
                player.placeAt(NORTH_WALL_TILE)
                !script().specials().firing(hydra) && script().specials().blockers(hydra) == 0
            }, timeoutTicks = FIRE_WAIT + HydraSpecials.FIRE_TICKS) { "the special and its blockers never ended: ${state(hydra)}" }
            hydra.telejump(deps.collision, DEAD_PAIR_HYDRA)
            // The telejump clears his target (the probe's hydra walked back with it): give it back.
            hydra.opPlayer2(player, deps.ai)
            advance(ticks = 1)
            check(hydra.coords == DEAD_PAIR_HYDRA && player.coords == NORTH_WALL_TILE) {
                "the case does not start where it should: he is at ${hydra.coords}, the player at ${player.coords}"
            }
            println("HYDRA-NORTH-WALL start " + script().flagsBetween(hydra.coords, player.coords))
            val before = fight.attacks
            var t = 0
            while (fight.attacks == before && t++ < REACH_WAIT) {
                holdPlayer()
                advance(ticks = 1)
            }
            check(fight.attacks > before) {
                "no attack in $REACH_WAIT ticks on the player at ${player.coords}: ${state(hydra)}; " + script().flagsBetween(hydra.coords, player.coords)
            }
        }

    @Test
    fun GameTestState.`he walks to the centre for his fire special and picks the player up after it`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps -> centreFrom(deps, DEAD_PAIR_HYDRA) }

    @Test
    fun GameTestState.`from more than 7 tiles off he still reaches the centre before he breathes (a step every tick)`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val far = maxOf(kotlin.math.abs(FAR_HYDRA.x - HydraSpecials.CENTRE.x), kotlin.math.abs(FAR_HYDRA.z - HydraSpecials.CENTRE.z))
            check(far > 7) { "the case is not far: $far tiles" }
            centreFrom(deps, FAR_HYDRA)
        }

    /** Off the centre with a live fight of his (the probe: he breathed where he stood, every time). */
    private fun GameTestScope.centreFrom(deps: Deps, start: CoordGrid) {
            val hydra = setUp(start)
            script().startFight(hydra)
            player.placeAt(HydraSpecials.CENTRE.translate(-3, -3))
            hydra.opPlayer2(player, deps.ai)
            advance(ticks = 1)
            script().specials().run(hydra, player, HydraSpecials.FIRE, 2)
            var centred = false
            advanceUntil({
                holdPlayer()
                if (script().specials().blockers(hydra) > 0) centred = centred || hydra.coords == HydraSpecials.CENTRE
                !script().specials().firing(hydra)
            }, timeoutTicks = FIRE_WAIT + FIRE_WALK) { "the special never ended: ${state(hydra)}" }
            check(centred) {
                "he breathed off the centre ${HydraSpecials.CENTRE} (from $start): at ${hydra.coords}; " + script().flagsBetween(hydra.coords, HydraSpecials.CENTRE)
            }
            val target = (hydra.interaction as? org.rsmod.game.interact.InteractionPlayer)?.target
            check(target === player) { "after the special he has no player to fight: ${hydra.interaction}" }
    }

    private fun GameTestScope.breatheUntilBlocked(hydra: Npc) {
        script().startFight(hydra)
        player.placeAt(HydraSpecials.CENTRE.translate(-3, -3))
        script().specials().run(hydra, player, HydraSpecials.FIRE, 2)
        advanceUntil({
            holdPlayer()
            script().specials().blockers(hydra) == 36
        }, timeoutTicks = FIRE_WAIT) { "never blocked: ${state(hydra)}" }
    }

    @Test
    fun GameTestState.`the ring pieces come eye fang heart and the count is saved over a logout`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { _ ->
            val order = (1..4).map { HydraDropsScript.nextPiece(player).internalName }
            check(order == listOf("hydra_eye", "hydra_fang", "hydra_heart", "hydra_eye")) { "pieces $order" }
            val back = relog()
            check(HydraDropsScript.nextPiece(back).internalName == "hydra_fang") { "the count didn't survive the logout" }
        }

    /* Helpers */

    private fun GameTestScope.script(): AlchemicalHydraScript = checkNotNull(AlchemicalHydraScript.live) { "Hydra script not booted" }

    /** A player hit of [damage] (melee), landed: what he took; his hitpoints put back. */
    private fun GameTestScope.hitFor(deps: Deps, hydra: Npc, damage: Int): Int {
        val before = hydra.hitpoints
        hydra.queueHit(player, 1, HitType.Melee, damage, deps.modifier)
        advance(ticks = HIT_TICKS)
        val took = before - hydra.hitpoints
        hydra.hitpoints = hydra.baseHitpointsLvl
        return took
    }

    private fun GameTestScope.fightBack(deps: Deps, hydra: Npc) {
        player.placeAt(hydra.coords.translate(-4, 2))
        hydra.opPlayer2(player, deps.ai)
        player.opNpc2(hydra)
    }

    private fun GameTestScope.wear(pos: Wearpos, name: String, count: Int = 1) {
        player.worn[pos.slot] = InvObj(objTypes.values.first { it.internalName == name }, count)
    }

    private fun GameTestScope.standAt(tile: CoordGrid) {
        player.placeAt(tile)
    }

    /** A real walk to [tile]: the player's own click on it (drops his attack, routes round the walls); returns [tile]. */
    private fun GameTestScope.walkTo(deps: Deps, tile: CoordGrid): CoordGrid {
        val route = RouteFinding(deps.collision).findRoute(player.coords.level, player.coords.x, player.coords.z, tile.x, tile.z, moveNear = false)
        check(route.success) { "no walk from ${player.coords} to $tile" }
        player.moveGameClick(tile)
        return tile
    }

    /**
     * A re-lure's tile, from what a player sees (his 6x6 at [sw], the [vent]): the nearest tile the player can walk to,
     * off [hazards] and out from under him, from which his chase (a step toward it each tick, stopping within
     * [AlchemicalHydraScript.APPROACH] of his 6x6) ends with the vent under him. Null: none in the chamber.
     */
    private fun GameTestScope.relureTile(deps: Deps, sw: CoordGrid, vent: CoordGrid, hazards: Collection<CoordGrid>): CoordGrid? {
        val routes = RouteFinding(deps.collision)
        return (CHAMBER_X).flatMap { x -> CHAMBER_Z.map { z -> CoordGrid(x, z, sw.level) } }
            .filter { AlchemicalHydraScript.inChamber(it) && it !in hazards && !AlchemicalHydraScript.under(sw, it) && it != player.coords }
            .filter { AlchemicalHydraScript.under(chaseEnd(sw, it), vent) }
            .sortedBy { it.chebyshevDistance(player.coords) }
            .firstOrNull { routes.findRoute(sw.level, player.coords.x, player.coords.z, it.x, it.z, moveNear = false).success }
    }

    /** Where his chase of a player standing on [target] stops: a step toward it each tick until within reach. */
    private fun chaseEnd(sw: CoordGrid, target: CoordGrid): CoordGrid {
        var at = sw
        repeat(CHASE_STEPS) {
            val dx = target.x - at.x
            val dz = target.z - at.z
            val gapX = if (dx < 0) -dx else maxOf(0, dx - (HYDRA_SIZE - 1))
            val gapZ = if (dz < 0) -dz else maxOf(0, dz - (HYDRA_SIZE - 1))
            if (maxOf(gapX, gapZ) <= AlchemicalHydraScript.APPROACH) return at
            at = at.translate(if (gapX > AlchemicalHydraScript.APPROACH) Integer.signum(dx) else 0, if (gapZ > AlchemicalHydraScript.APPROACH) Integer.signum(dz) else 0)
        }
        return at
    }

    /** [to] is one step from [from] with nothing between (a route of one tile). */
    private fun oneStep(deps: Deps, from: CoordGrid, to: CoordGrid): Boolean {
        val route = RouteFinding(deps.collision).findRoute(from.level, from.x, from.z, to.x, to.z, moveNear = false)
        return route.success && route.waypoints.size == 1 && maxOf(kotlin.math.abs(to.x - from.x), kotlin.math.abs(to.z - from.z)) == 1
    }

    /** Beside phase [phase]'s chemical vat, behind its vent. */
    private fun lureTile(phase: Int): CoordGrid = VAT_TILES[phase]

    /** Turns on the protection prayer against [style] with a click on its prayer tab button, as a player does. */
    private fun GameTestScope.clickProtect(deps: Deps, style: HitType) {
        val varbit =
            when (style) {
                HitType.Magic -> varbits.protect_from_magic
                else -> varbits.protect_from_missiles
            }
        if (player.vars[varbit] != 0 || player.prayerLvl == 0) return
        val button = deps.prayers.prayerComponents.entries.first { it.value.enabled.internalName == varbit.internalName }.key
        eventBus.publish(IfOverlayButton(player, button, -1, null, IfButtonOp.Op1))
    }

    private fun GameTestScope.holdPlayer() {
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
    }

    private fun GameTestScope.setUp(at: CoordGrid): Npc {
        for (dx in -16..24 step 8) for (dz in -16..24 step 8) allocZoneCollision(SPAWN.translate(dx, dz))
        player.placeAt(CoordGrid(1358, 10258, 0))
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        // His 95 Slayer (npcs.toml slayer_req): below it the player's attacks are refused.
        player.setBaseLevel(stats.slayer, SLAYER_LEVEL)
        player.setCurrentLevel(stats.slayer, SLAYER_LEVEL)
        advance(ticks = 10)
        val left = script().locTilesUnder(HydraSpecials.CENTRE)
        check(left.isEmpty()) { "loc flags under his centre 6x6 before the case starts (an earlier case's blockers?): $left" }
        val hydra = spawnNpc(at, npcTypes.values.first { it.internalName == AlchemicalHydraScript.MAIN })
        spawned += npcRepo to hydra
        hydra.infoProtocol = ObservedNpcInfo
        // spawn_mode on_entry: a boss spawned here is the arena's own only once adopted (else the engine passes him by).
        BossArenas.adopt(hydra)
        advance(ticks = 1)
        return hydra
    }

    private fun GameTestScope.state(hydra: Npc): String {
        val fight = script().fightOf(hydra)
        val him = "hydra ${hydra.visType.internalName} hp=${hydra.hitpoints} at ${hydra.coords}"
        val it = "phase=${fight?.phase} shielded=${fight?.shielded} changing=${fight?.changing} attacks=${fight?.attacks}"
        return "player hp=${player.hitpoints} at ${player.coords}; $him $it fired=${BossSpecEngine.fired.takeLast(5)}"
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
        val SPAWN = CoordGrid(1364, 10265, 0)
        const val PLAYER_HP = 99
        const val SLAYER_LEVEL = 95
        const val HIT_TICKS = 2
        const val START_WAIT = 20
        /** The longest transition (2) and his first attack after (6), with room. */
        const val CHANGE_WAIT = 30
        /** The walk (up to 15), the bind and three breaths (9) and the 7 after. */
        const val FIRE_WAIT = 40
        /** The arena's inside check (every 4 ticks) and its reset, with room. */
        const val ARENA_CHECK_WAIT = 12
        /** The probe's dead pair (51752126889): his south-west tile and the player's. */
        val DEAD_PAIR_HYDRA = CoordGrid(1362, 10272, 0)
        val DEAD_PAIR_PLAYER = CoordGrid(1361, 10279, 0)
        /** Inside his north wall, beside the probe's tile; and the Alchemical door's inside landing. */
        val NORTH_WALL_TILE = CoordGrid(1361, 10278, 0)
        /** Re-lures a phase before the solo kill fails (a boss fault must not hide behind retries). */
        const val RELURES_MAX = 3
        /** His 6x6, and the chamber's box (inChamber is the check; these only list its tiles). */
        const val HYDRA_SIZE = 6
        val CHAMBER_X = 1356..1379
        val CHAMBER_Z = 10251..10279
        const val CHASE_STEPS = 40
        /** The Wiki's first threshold: 75% of 1100. */
        const val FIRST_THRESHOLD = 825
        val DOOR_INSIDE = CoordGrid(1356, 10259, 0)
        /** 9 tiles off the centre (1364,10265), his 6x6 in the chamber's north-east. */
        val FAR_HYDRA = CoordGrid(1373, 10273, 0)
        /** HydraSpecials' FIRE_WALK_MAX: his walk to the centre's limit. */
        const val FIRE_WALK = 15
        /** His longest stretch without an attack in the real-gear kill outside a change or a fire special (speed 6). */
        const val PASSIVE_MAX = 36
        /** Two of his attacks (speed 6), his blind wait and a walk across, with room. */
        const val REACH_WAIT = 30
        /** His attack speed in forms 1-3 (spec speed 6). */
        const val ATTACK_SPEED = 6
        /** 1100 hitpoints at 100 a blow every 2 ticks, four changes and his death between. */
        const val BLOW = 100
        const val KILL_TICKS = 200

        /** 9 tiles north-east of his spawn: inside the chamber, outside the default reach (7 + 1). */
        val FAR_TILE = CoordGrid(1373, 10274, 0)
        const val FAR_WAIT = 20

        /**
         * Beside each phase's chemical vat (the cache map's karuulm_hydra_room_floor_vial_large_*, 2x2): west of the red
         * (1376,10257) and the green (1376,10277), east of the blue (1356,10277); each vat is behind its vent.
         */
        val VAT_TILES = listOf(CoordGrid(1375, 10258, 0), CoordGrid(1375, 10277, 0), CoordGrid(1358, 10277, 0))
        /** His walk there (a few tiles) and a vent's turn (every 8 ticks), with room. */
        const val LURE_WAIT = 40
        val FORMS_AND_TRANSITIONS =
            listOf(
                "hydraboss_4", "hydraboss_3", "hydraboss_2",
                "hydraboss_p1_transition", "hydraboss_p2_transition", "hydraboss_p3_transition",
            )

        const val LEVEL = 90
        const val PRAYER_LEVEL = 70
        const val BOLTS = 2000
        const val EAT_BELOW = 45
        const val SHARK_HEALS = 20
        /** 30 minutes. */
        const val REAL_KILL_TICKS = 3000
        const val TRACE_LINES = 40
        val STEPS = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, -1 to -1, 1 to -1, -1 to 1)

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
                AlchemicalHydraScript::class,
                HydraDropsScript::class,
            )
    }
}
