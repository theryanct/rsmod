package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.config.refs.varps
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.poison.isPoisonImmune
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.ui.ifOpenOverlay
import org.rsmod.api.registry.zone.ZoneUpdateMap
import org.rsmod.api.registry.zone.ZoneUpdateTransformer
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.galvek.GalvekScript
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.generic.locs.banks.BankBooth
import org.rsmod.content.interfaces.bank.scripts.BankInvScript
import org.rsmod.content.interfaces.bank.scripts.BankOpenScript
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Battle
import org.rsmod.content.quests.dragonslayer2.Ds2Finale
import org.rsmod.content.quests.dragonslayer2.Ds2Forge
import org.rsmod.content.quests.framework.blocks.QuestHazards
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.skills.magic.utility.MagicUtilityScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.entity.util.CombatHooks
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.LineValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Dragon Slayer II's last chapter played for real, strict (every live script), on the real map, no stage set past its
 * start: Part V (200 to the quest's end), Sir Tiffy's start, Galvek fought to his death on his live boss script, the
 * ending by Bob's grave and Alec. A relog inside the fight is a leave (the Wiki: no checkpoint mid-fight), so it is one
 * timed run. The grand ship's chapter before it is Ds2GrandShipWavesPlaythroughTest (the strict report plays one test a
 * class); the companion holds both classes' kits and fights.
 *
 * Same-thread: the quest framework's registries are global.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2GrandShipPlaythroughTest {
    @BeforeEach
    fun openRelease() {
        DragonSlayerII.Ds2Release.open = true
    }

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = false
        PlaythroughMode.reset()
        StrictProblems.uninstall()
    }

    /**
     * 200 to the end: Sir Tiffy's "The Final Fight Begins", Galvek fought to his death through his four phases; 205 by
     * Bob's grave, "End of the Battle" there; Alec hears it all and the quest completes.
     */
    @Test
    fun GameTestState.`dragon slayer ii chapter galvek and the end`() {
        PlaythroughMode.strict = true
        check(StrictProblems.install()) { "script errors can't be noticed" }
        var world: GameTestScope? = null
        val deck = GalvekFightTest.fill(checkNotNull(realCollision()) { "no real collision loaded" }, GalvekFightTest.LANDING)
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2GrandShipTest.SCRIPTS) {
                combat = true
                start(Ds2Finale.READY, galvekKit = true)
                byTorfinn()
                expectState(Ds2Finale.READY)
                heldOp(GalvekFightTest.EXTENDED_ANTIFIRE, "Drink")
                heldOp(GalvekFightTest.RANGING_POTION, "Drink")
                timedRun("Galvek's fight: a relog in it loses it, by design") {
                    worldNpc(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, Ds2Battle.GRAND_SHIP_LEADER)
                    talk(Ds2WreckPlaythroughTest.GRAND_SHIP_LEADER_NPC, at = Ds2Battle.GRAND_SHIP_LEADER)
                    expectState(Ds2Finale.FIGHTING)
                    server("Galvek fought through his four phases as a player fights him") { _ -> fightGalvek(checkNotNull(world), deck) }
                    expectState(Ds2Finale.FINISHING)
                    expectNear(Ds2Finale.GRAVESIDE, radius = 1, walkable = true)
                    // "End of the Battle": Zorgoth, the player, six heroes.
                    pauseButton("chat_left:continue", -1)
                    pauseButton("chat_right:continue", -1)
                    repeat(HEROES) { pauseButton("chat_left:continue", -1) }
                }
                expectState(Ds2Finale.FINISHING)
                standAt(DragonSlayerIIPlaythroughTest.ALEC.translate(0, -1), teleport = true)
                talk("alec_kincade", at = DragonSlayerIIPlaythroughTest.ALEC, options = listOf("Let's talk about my quest."))
                expectHeard("You tell Alec about your quest and all that you discovered.")
                expectComplete()
            }
        ) {
            world = this
        }
    }

    companion object {
        /**
         * Part III's four (two blue, two green) as a player fights them on the single-combat deck: Attack on the dragon that
         * is on them (the game refuses any other: "I'm already under attack."), else the nearest; each to its death, one
         * [RealFight] (food never refilled). Single combat as checked: multiway.json (the cache's areas) has none on the deck,
         * and neither Dragon_Slayer_II.wiki (Part III: "the dragons will shift their aggression towards you") nor
         * Multicombat_area.wiki names it multicombat.
         */
        internal fun fightFour(scope: GameTestScope, flags: CollisionFlagMap) {
            val player = scope.player
            // The kit's levels, as the waves' fight steps set them.
            for ((stat, level) in WAVE_GEAR.stats.levels) {
                with(scope) {
                    player.setBaseLevel(stat, level)
                    player.setCurrentLevel(stat, level)
                }
            }
            // An earlier test's player in this JVM can leave an npc block on the deck (clearDeckLeftovers): off before the fight.
            val npcs = scope.npcRepo.findAll(ZoneKey.from(DECK_MIDDLE), DECK_ZONES).toList()
            println("DS2-TRACE part iii: leftover npc blocks cleared off the deck: ${clearDeckLeftovers(flags, npcs, listOf(player.coords))}")
            var traced = 0
            // Every few ticks one line per dragon fought: his tile, his target, the player's tile, and whether an npc block
            // stands on each tile of the step towards the player (ok / not ok only).
            val trace: (Npc) -> Boolean = { npc ->
                if (traced++ % TRACE_EVERY == 0) println("DS2-TRACE part iii: ${traceLine(scope, flags, npc)}")
                false
            }
            val fight = RealFight(scope, food = WAVE_GEAR.food, react = trace) { "PART-III ${player.coords}" }
            repeat(Ds2GrandShipTest.FOUR.size) {
                val left = deckDragons(scope)
                check(left.isNotEmpty()) { "no dragon left on the deck after ${Ds2GrandShipTest.FOUR.size - it} kill(s)" }
                val on = left.firstOrNull { it.uid.packed == player.vars[varps.aggressive_npc] }
                val target = on ?: left.minBy { it.coords.chebyshevDistance(player.coords) }
                println("DS2-CHAPTER part iii: ${target.type.internalName} at ${target.coords} (${if (on != null) "on the player" else "nearest"})")
                fight.fight(target, maxTicks = DRAGON_TICKS)
            }
            println("DS2-CHAPTER part iii's four: ${fight.result}; ${foodLeft(scope)} ${WAVE_GEAR.food} left")
            // A fight ends as the last one's health reaches 0; its kill (the stage, the black dragon) comes with its death a
            // few ticks on, and a server step doesn't tick by itself.
            var t = 0
            while (player.questState(DRAGON_SLAYER_II) != Ds2Battle.WAVE_ONE && t++ < KILL_TICKS) scope.advance()
        }

        /**
         * A wave (Wiki Part IV: one dragon at a time, each kill sends the next) as a player fights it: Attack on each dragon as
         * it comes, by [RealFight] (food never refilled), and Galvek's fireballs from 190 (dragon_slayer_ii.toml's
         * galvek_fireball: a shadow on the tile for 4 ticks, 115 on it and 57 beside it) stepped off by a move click, two
         * tiles off its tile on the deck, then Attack again ([Fireballs]); between two dragons too. Until the stage is [next].
         */
        internal fun fightWave(
            scope: GameTestScope,
            flags: CollisionFlagMap,
            deck: Set<CoordGrid>,
            vortex: Int,
            reach: Int,
            wave: List<String>,
            next: Int,
            brews: Brews?,
            boost: String?,
            alsoPray: List<String> = emptyList(),
        ) {
            val player = scope.player
            val fireballs = Fireballs(scope, flags, deck, vortex, reach)
            val drinks = WaveDrinks(scope, boost)
            // Each dragon's numbers so far, in the failure message too (a CI log keeps no stdout).
            val perDragon = ArrayList<String>()
            var low = player.hitpoints
            lateinit var fight: RealFight
            fun tick() {
                scope.advance()
                fireballs.sawElectric()
                low = minOf(low, player.hitpoints)
                drinks.tick(fight)
            }
            fun between() {
                fireballs.react(null)
                drinks.between(fight)
                tick()
            }
            fight =
                RealFight(
                    scope,
                    food = WAVE_GEAR.food,
                    tick = ::tick,
                    brews = brews,
                    alsoPray = alsoPray,
                    react = { npc -> fireballs.react(npc) },
                    potions = { drinks.due(fight) },
                ) {
                    "WAVE ${player.coords}; ${fireballs.story()}; ${drinks.story()}; $perDragon"
                }
            for (name in wave) {
                var t = 0
                var dragon = deckDragons(scope).firstOrNull { it.type.internalName == name }
                while (dragon == null && t++ < KILL_TICKS) {
                    between()
                    dragon = deckDragons(scope).firstOrNull { it.type.internalName == name }
                }
                val found = checkNotNull(dragon) { "no $name on the deck in $KILL_TICKS ticks; ${fireballs.story()}" }
                // The fight opens with an Attack click: a fireball still being waited out is waited out first.
                var w = 0
                while (fireballs.react(null) && w++ < KILL_TICKS) {
                    drinks.between(fight)
                    tick()
                }
                check(w <= KILL_TICKS) { "a fireball's wait still going after $KILL_TICKS ticks before $name; ${fireballs.story()}" }
                println("DS2-CHAPTER wave: $name at ${found.coords}")
                low = player.hitpoints
                val lost = fight.fight(found, PRAYERS.getValue(name), maxTicks = DRAGON_TICKS)
                perDragon += "$name: lost $lost, lowest $low, ${foodLeft(scope)} ${WAVE_GEAR.food} left, doses ${drinks.left(fight)}"
                println("DS2-CHAPTER after ${perDragon.last()}")
            }
            var t = 0
            while (player.questState(DRAGON_SLAYER_II) != next && t++ < KILL_TICKS) between()
            // Off the deck right after a fireball lands (the teleport's cast takes ticks, the next one is 10 ticks on): a
            // player waits for one to be thrown and come down, then casts.
            if (next == Ds2Battle.WAVE_TWO) {
                val hazards = checkNotNull(QuestHazards.live) { "no quest hazards running" }
                val thrown = hazards.thrown
                var c = 0
                while ((hazards.thrown == thrown || fireballs.anyFalling()) && c++ < KILL_TICKS) between()
                check(c <= KILL_TICKS) { "no fireball thrown and landed in $KILL_TICKS ticks before the teleport; ${fireballs.story()}" }
            }
            println("DS2-CHAPTER wave ${wave.first()}..: ${fight.result}; ${fireballs.story()}; ${drinks.story()}; ${foodLeft(scope)} ${WAVE_GEAR.food} left")
        }

        private fun foodLeft(scope: GameTestScope): Int =
            with(scope) { player.count(firstObjType { it.internalName == WAVE_GEAR.food }) }

        /**
         * The Wiki's Part IV potions as a player drinks them, by the inventory's Drink clicks: at the wave's start a ranging
         * potion, the extended antifire and the super antipoison (the dragons' fire, the adamant dragon's poison bombs), then
         * the antifire and antipoison again before they wear off (12 and 6 minutes, HerbloreData), one dose at a time, 3 ticks
         * apart (Herblore's nextDrink), and a ranging dose after each super restore. Prayer potions, brews and super restores
         * are [RealFight]'s.
         */
        private class WaveDrinks(private val scope: GameTestScope, private val boost: String?) {
            private var ticks = 0
            private var lastDrink = -DRINK_GAP
            private val due = ArrayDeque(listOfNotNull(boost, ANTIFIRE, ANTIPOISON))
            private val drunk = LinkedHashMap<String, Int>()
            private var refused = 0
            private var restores = 0

            fun story(): String = "potions drunk $drunk, refused $refused"

            /** Doses left of each potion. */
            fun left(fight: RealFight): Map<String, Int> =
                (POTIONS + PRAYER + WAVE_TWO_BREWS.brew + WAVE_TWO_BREWS.restore).associateWith { base -> (1..4).sumOf { n -> scope.player.inv.count(fight.obj("${n}dose$base")) * n } }

            /**
             * The dose handed out last ([due]), with its count and the count of what it leaves (the dose below, or the empty
             * vial) before the click, checked at the next [tick]: drunk only if one went and the other came, so a dose that
             * left the inventory any other way isn't counted as drunk.
             */
            private var pending: Pending? = null

            private class Pending(val dose: String, val count: Int, val leaves: String, val leavesCount: Int)

            private fun count(fight: RealFight, name: String) = scope.player.inv.count(fight.obj(name))

            /** Each tick: the last dose's outcome, and what falls due (the timers, a [boost] dose after a super restore). */
            fun tick(fight: RealFight) {
                ticks++
                val last = pending
                if (last != null) {
                    pending = null
                    if (count(fight, last.dose) < last.count && count(fight, last.leaves) > last.leavesCount) {
                        val base = due.removeFirst()
                        drunk[base] = (drunk[base] ?: 0) + 1
                    } else {
                        refused++
                    }
                }
                // A super restore (the brews' drain back) brings the boosted level to 99 only: a [boost] dose after it.
                if (fight.restored > restores) {
                    restores = fight.restored
                    if (boost != null) due += boost
                }
                if (ticks % ANTIFIRE_AGAIN == 0) due += ANTIFIRE
                if (ticks % ANTIPOISON_AGAIN == 0) due += ANTIPOISON
            }

            /**
             * The dose to drink now, if one is due and carried; [RealFight] clicks it at a tick none of its own doses or
             * bites holds up ([RealFight]'s `potions`), so the 3 ticks between doses are kept in one place.
             */
            fun due(fight: RealFight): String? {
                if (pending != null) return null
                while (true) {
                    val base = due.firstOrNull() ?: return null
                    val dose = (1..4).map { "${it}dose$base" }.firstOrNull(fight::holds)
                    if (dose == null) {
                        due.removeFirst()
                        continue
                    }
                    val n = dose.first().digitToInt()
                    val leaves = if (n > 1) "${n - 1}${dose.drop(1)}" else EMPTY_VIAL
                    pending = Pending(dose, count(fight, dose), leaves, count(fight, leaves))
                    lastDrink = ticks
                    return dose
                }
            }

            /** Between two dragons, with no fight's doses to share the 3 ticks with: the due dose, by the same click. */
            fun between(fight: RealFight) {
                if (ticks - lastDrink < DRINK_GAP) return
                val dose = due(fight) ?: return
                fight.held(dose, "Drink")
            }
        }

        /**
         * Galvek's fireballs as a player meets them (QuestHazards, the spec's galvek_fireball): while one falls within a tile of
         * the player, a move click to the nearest deck tile two off every falling one, and no Attack click until every
         * fireball it stepped from has landed (an Attack sooner walks the player back beside it), unless the dragon is in
         * [reach] from the clear tile the player stands on, in sight, with nothing falling on it or beside it: then the Attack
         * is fired from there, with no step towards him. The check that none landed on the player's tile or beside it (the
         * hazard lands in the world's tick, before the player moves).
         *
         * The rune dragon's electric bolts the same way (Wiki Dragon_Slayer_II.wiki:583/:590, "can be avoided by moving out
         * of the way"; Rune_dragon.wiki:81): the [vortex] spotanim drawn on the middle of its square (BossMoves' lasting_pool,
         * around_player 2: the 5x5 round the tile the player stood on), seen in the map's updates as the client sees it. A
         * player in it clicks to the nearest deck tile out of every live square and two off every falling fireball; the
         * Attack waits the same way. The steps cost the ticks they take: no Attack is clicked on the way.
         */
        private class Fireballs(
            private val scope: GameTestScope,
            flags: CollisionFlagMap,
            private val deck: Set<CoordGrid>,
            private val vortex: Int,
            private val reach: Int,
        ) {
            private val sight = LineValidator(flags)
            private val zones: ZoneUpdateMap = zoneUpdates()
            private var steps = 0
            private var dodged = 0
            private var onTile = 0
            private var beside = 0
            private var stuck = 0
            private var reclicks = 0
            private var resumed = 0
            private var movedAfterResume = 0
            private var zaps = 0
            private var zapSteps = 0
            private var zapTicks = 0
            private var ticks = 0
            private var resumedAt: CoordGrid? = null
            private var stepTo: CoordGrid? = null
            /** The fireballs falling as the player stepped off: no Attack until they are all down. */
            private var waitFor: List<CoordGrid> = emptyList()
            /** The electric squares the player stepped out of: no Attack until they are gone, as for [waitFor]. */
            private var zapFrom: List<CoordGrid> = emptyList()
            private var falling: List<CoordGrid> = emptyList()
            private var lastTile: CoordGrid? = null
            /** Live electric squares: each one's middle tile, and the tick it is gone at. */
            private val electric = LinkedHashMap<CoordGrid, Int>()

            fun story(): String =
                "fireballs thrown ${QuestHazards.live?.thrown}, stepped off $steps, landed clear $dodged, " +
                    "115 on the tile $onTile, 57 beside $beside, no tile $stuck, clicked again $reclicks, " +
                    "attacked from the clear tile $resumed (moved off it after $movedAfterResume); " +
                    "electric squares $zaps, stepped out $zapSteps, ticks in one $zapTicks"

            /** Whether any fireball is falling anywhere on the deck. */
            fun anyFalling(): Boolean = checkNotNull(QuestHazards.live) { "no quest hazards running" }.fallingAt(scope.player).isNotEmpty()

            /**
             * After each tick: the electric squares drawn in it. The test's WorldRepository keeps its map updates (no
             * post-tick sends and clears them, as the live server's does): read, then cleared, so each tick sees its own.
             */
            fun sawElectric() {
                ticks++
                electric.values.removeIf { it <= ticks }
                for (t in deck) {
                    val drawn = ZoneUpdateTransformer.toMapAnimProt(vortex, t, 0, 0)
                    if (zones[ZoneKey.from(t).packed]?.any { it == drawn || it.toString() == drawn.toString() } == true) {
                        electric[t] = ticks + ELECTRIC_TICKS
                        zaps++
                    }
                }
                zones.clear()
                if (zapped(scope.player.coords)) zapTicks++
            }

            private fun zapped(t: CoordGrid): Boolean = electric.keys.any { it.chebyshevDistance(t) <= ELECTRIC_RADIUS }

            /** A tile a step may end on: out of every live electric square, two off every falling fireball. */
            private fun safe(t: CoordGrid, now: List<CoordGrid>): Boolean = now.all { it.chebyshevDistance(t) >= 2 } && !zapped(t)

            /**
             * True while a step or its wait is under way: it holds up the Attack click this tick. [target]: the dragon fought,
             * for the Attack from the clear tile; null between two fights.
             */
            fun react(target: Npc?): Boolean {
                val p = scope.player
                val from = resumedAt
                if (from != null && (waitFor.isNotEmpty() || zapFrom.isNotEmpty()) && p.coords != from) movedAfterResume++
                val now = checkNotNull(QuestHazards.live) { "no quest hazards running" }.fallingAt(p)
                for (at in falling.filter { it !in now }) {
                    when (lastTile?.chebyshevDistance(at)) {
                        0 -> onTile++
                        1 -> beside++
                        else -> dodged++
                    }
                    check(onTile == 0 && beside == 0) { "a fireball landed at $at with the player at $lastTile; ${story()}" }
                }
                falling = now
                lastTile = p.coords
                waitFor = waitFor.filter { it in now }
                zapFrom = zapFrom.filter { it in electric }
                if (waitFor.isEmpty() && zapFrom.isEmpty()) {
                    stepTo = null
                    resumedAt = null
                }
                val going = stepTo
                // Off the way (an Attack click or a hit turned the player, or the walk stopped short): the same tile again.
                if (going != null && p.coords != going && (p.interaction != null || p.routeDestination.isEmpty())) {
                    with(scope) { p.moveGameClick(going) }
                    reclicks++
                }
                val inZap = zapped(p.coords)
                if (now.none { it.chebyshevDistance(p.coords) <= 1 } && !inZap) {
                    if (going == null) return false
                    // On the clear tile, stopped, the dragon in reach and in sight from it: the Attack needs no step.
                    if (target != null && p.coords == going && p.routeDestination.isEmpty() && inReach(p.coords, target)) {
                        if (resumedAt != going) resumed++
                        resumedAt = going
                        return false
                    }
                    return true
                }
                val squares = electric.keys.filter { it.chebyshevDistance(p.coords) <= ELECTRIC_RADIUS }
                // On the way already, to a tile still clear of every falling one and every square: no new click.
                if (going != null && safe(going, now)) {
                    waitFor = now
                    zapFrom = (zapFrom + squares).distinct()
                    return true
                }
                val out = deck.filter { safe(it, now) }.minByOrNull { it.chebyshevDistance(p.coords) }
                if (out == null) {
                    stuck++
                    return false
                }
                if (out != stepTo) {
                    with(scope) { p.moveGameClick(out) }
                    stepTo = out
                    if (inZap) zapSteps++ else steps++
                }
                waitFor = now
                zapFrom = (zapFrom + squares).distinct()
                return true
            }

            /**
             * [npc] within [reach] of [at] (to the nearest tile of his footprint) and in sight from it: an Attack from [at]
             * shoots without a step.
             */
            private fun inReach(at: CoordGrid, npc: Npc): Boolean {
                val size = npc.size
                val dx = maxOf(npc.coords.x - at.x, at.x - (npc.coords.x + size - 1), 0)
                val dz = maxOf(npc.coords.z - at.z, at.z - (npc.coords.z + size - 1), 0)
                // Under him (0) the Attack steps out first.
                if (maxOf(dx, dz) !in 1..reach) return false
                return sight.hasLineOfSight(at.level, at.x, at.z, npc.coords.x, npc.coords.z, destWidth = size, destLength = size)
            }

            /** The map updates of the world's repository (read as Ds2GrandShipTest does). */
            private fun zoneUpdates(): ZoneUpdateMap {
                val hazards = checkNotNull(QuestHazards.live) { "no quest hazards running" }
                val repo = QuestHazards::class.java.getDeclaredField("worldRepo").apply { isAccessible = true }.get(hazards) as WorldRepository
                return WorldRepository::class.java.getDeclaredField("zoneUpdates").apply { isAccessible = true }.get(repo) as ZoneUpdateMap
            }
        }

        /** [npc]'s tile and target, the player's tile, and the npc-block answer for each tile of his step towards them. */
        private fun traceLine(scope: GameTestScope, flags: CollisionFlagMap, npc: Npc): String {
            val player = scope.player
            val c = npc.coords
            val size = npc.size
            val dx = Integer.signum(player.coords.x - player.coords.x.coerceIn(c.x, c.x + size - 1))
            val dz = Integer.signum(player.coords.z - player.coords.z.coerceIn(c.z, c.z + size - 1))
            val ahead =
                (0 until size).flatMap { i -> (0 until size).map { j -> CoordGrid(c.x + dx + i, c.z + dz + j, c.level) } }
                    .filter { t -> t.x !in c.x until c.x + size || t.z !in c.z until c.z + size }
                    .map { t -> "${t.x},${t.z} ${if (flags[t.x, t.z, t.level] and CollisionFlag.BLOCK_NPCS != 0) "not ok" else "ok"}" }
            val target = (npc.interaction as? InteractionPlayer)?.target
            val aim = if (target === player) "player" else if (target != null) "other" else "none"
            return "${npc.type.internalName} at ${c.x},${c.z} target $aim mode ${npc.mode?.javaClass?.simpleName}, player at " +
                "${player.coords.x},${player.coords.z}; step $dx,$dz: ${if (dx == 0 && dz == 0) "beside" else ahead.toString()}"
        }

        /** The grand ship's dragons alive on its deck. */
        private fun deckDragons(scope: GameTestScope): List<Npc> =
            scope.npcRepo.findAll(ZoneKey.from(DECK_MIDDLE), DECK_ZONES).filter {
                it.isSlotAssigned && it.hitpoints > 0 && it.type.internalName in Ds2Battle.GRAND_SHIP_DRAGONS && Ds2Battle.onGrandShip(it.coords)
            }.toList()

        /**
         * His fight as GalvekFightTest's real kill plays it (Wiki "Galvek"): off the bomb's tile, out of the traps, into the
         * wave's gap, the prayers he calls for, antifire again, food; until his kill takes the player to Bob's grave.
         */
        private fun fightGalvek(scope: GameTestScope, deck: Set<CoordGrid>) {
            val npc = GalvekFightTest.galvek(scope)
            val script = checkNotNull(GalvekScript.live) { "his script isn't running" }
            BossSpecEngine.fired.clear()
            val act = GalvekFightTest.Act(scope, npc, script, deck)
            val fight = GalvekFightTest.partVFight(scope, act)
            val previous = CombatHooks.listener
            CombatHooks.listener = act.listen(previous)
            try {
                fight.fight(npc, "protect_from_magic", maxTicks = GalvekFightTest.MAX_TICKS)
            } finally {
                CombatHooks.listener = previous
                println("DS2-CHAPTER galvek ${fight.result}; brews ${fight.brewed}, super restores ${fight.restored}; ${act.story()}")
            }
            check(act.phasesSeen == listOf(0, 1, 2, 3)) { "phases seen ${act.phasesSeen}; ${act.story()}" }
            var t = 0
            while (scope.player.questState(DRAGON_SLAYER_II) != Ds2Finale.FINISHING && t++ < KILL_TICKS) scope.advance()
        }

        /**
         * The quest's requirements, a kit worn and packed, at [stage]; the battle's checkpoint declared; [bank] stocked last.
         * The stocking is a server step, which ends the runner's setup: it comes after the stage is set, so the setup's relog
         * sees the stage as setup and not as a change.
         */
        internal fun PlaythroughBuilder.start(stage: Int, galvekKit: Boolean = false, bank: KitBank? = null) {
            with(DragonSlayerIIPlaythroughTest) { requirements() }
            setVarbit("ds2", stage)
            setVarbit("ds2_frem", Ds2Forge.DOOR_OPENED)
            expectLoginRelocation(Ds2Battle.SQUARES_X, Ds2Battle.SQUARES_Z, Ds2Battle.GRAND_SHIP_DECK, "from 185 the grand ship's deck is the battle's checkpoint (Ds2Battle)")
            if (galvekKit) {
                // GalvekFightTest's real kill's kit, the Wiki's Part V list (GalvekFightTest.PART_V): the quest's levels, a
                // rune crossbow on Rapid, the anti-dragon shield, extended antifire, a ranging potion, brews and super restores
                // 3 to 1. With sharks and plain antifire the kill ran 989 ticks down to 22 health, and the quest's one died at
                // 245 of 1200 left; nothing is refilled in the fight. The boss as the Wiki has him.
                setVarp("option_nodef", 1)
                with(GalvekFightTest) { packPartV() }
                setVarp("com_mode", GalvekFightTest.RAPID)
                server("the boss as the Wiki has him, no prayer flicked for the player") { player ->
                    player.setBossDifficulty(BossDifficulty.Normal)
                    player.setBossAutoPrayer(false)
                }
                return
            }
            // Auto retaliate off, as for Galvek: a dragon's hit from afar would walk the player off a fireball's clear tile.
            setVarp("option_nodef", 1)
            // The insulated boots' own requirement, 37 Slayer (their page isn't in our Wiki cache: putOn's wear check proves
            // it against the cache's statreq). No combat level changes.
            setLevel("slayer", INSULATED_BOOTS_SLAYER)
            putOn(WAVE_GEAR)
            setVarp("com_mode", GalvekFightTest.RAPID)
            // The first wave's 28 slots: the four potions, the Camelot teleport's runes (out to restock, Wiki :528), food.
            for (potion in WAVE_PACK) give(potion)
            give("lawrune")
            give("airrune", CAMELOT_AIR)
            give(WAVE_GEAR.food, WAVE_ONE_FOOD - CombatGear.FOOD)
            if (bank != null) with(bank) { stockBank() }
        }

        /**
         * The checkpoint at 195 as the Wiki has it (:526-528, "It may be helpful to leave to change gear and restock after
         * wave one. If so, you should teleport out"): Camelot's teleport off the deck (it ends the fight, Ds2Battle), a walk to
         * Seers' bank, its booth by the bank's own buttons ([KitBank]: the gear back on, the second wave's potions and food),
         * Torfinn back to the deck. There the second wave starts fresh: no first-wave dragon and nothing falling on the player.
         * The way from Seers' to Torfinn is [byTorfinn]'s, travel not under test here: the whole-quest playthrough makes that
         * trip for real.
         */
        internal fun PlaythroughBuilder.restock(bank: KitBank, world: () -> GameTestScope) {
            ifButton("magic_spellbook:camelot_teleport")
            idle(TELEPORT_TICKS)
            expectNear(CAMELOT_LANDING, radius = 1)
            expectState(Ds2Battle.WAVE_TWO)
            standAt(SEERS_BANK)
            with(bank) {
                visit(
                    SEERS_BOOTH,
                    SEERS_BANK,
                    "the second wave's kit after the first",
                    radius = SEERS_BOOTH_RADIUS,
                    // The teleport's law and air runes are still carried: no cast takes runes while infinite runes are on
                    // (MagicRuneManager.attemptCast, the default). They go in after the stock, in pack order, and stay there.
                    carried = listOf("lawrune" to 1, "airrune" to CAMELOT_AIR),
                    take = WAVE_TWO_WORN.map { it to 1 },
                    toWear = WAVE_TWO_WORN,
                    leave = listOf("lawrune", "airrune"),
                    takeAfter = WAVE_TWO_PACK,
                )
            }
            autocastEarthWave(world)
            byTorfinn()
            expectState(Ds2Battle.WAVE_TWO)
            server("the second wave starts clean: no first-wave dragon, no fireball on or beside the player") { player ->
                val scope = world()
                val dragons = deckDragons(scope).map { it.type.internalName }
                check(dragons.none { it in WAVE_ONE }) { "a first-wave dragon is still on the deck: $dragons" }
                val falling = checkNotNull(QuestHazards.live) { "no quest hazards running" }.fallingAt(player)
                check(falling.none { it.chebyshevDistance(player.coords) <= 1 }) { "a fireball falls by the player on arrival at ${player.coords}: $falling" }
                println(
                    "DS2-CHAPTER back at 195: dragons $dragons, falling $falling, health ${player.hitpoints}, " +
                        "prayer ${player.stat(stats.prayer)}, magic ${player.stat(stats.magic)}, poison immune ${player.isPoisonImmune}",
                )
            }
        }

        /**
         * Earth Wave on autocast, by the combat tab's clicks: "Choose spell" (AutocastPickerScript opens the picker), then the
         * spell's child ([EARTH_WAVE_AUTOCAST]). The live client's gameframe has the combat tab open; the headless player has
         * no gameframe, so it is opened as the runner opens the spellbook for a spell click.
         */
        private fun PlaythroughBuilder.autocastEarthWave(world: () -> GameTestScope) {
            server("the combat tab, as the gameframe has it") { player ->
                if (!player.ui.containsOverlay(interfaces.combat_interface)) {
                    with(world()) { player.ifOpenOverlay(interfaces.combat_interface, components.toplevel_target_side0, eventBus) }
                }
            }
            ifButton("combat_interface:autocast_normal")
            ifButton("autocast:spells", sub = EARTH_WAVE_AUTOCAST)
            server("Earth Wave on autocast") { player ->
                check(player.vars[varbits.autocast_set] == 1 && player.vars[varbits.autocast_spell] == EARTH_WAVE_AUTOCAST) {
                    "autocast ${player.vars[varbits.autocast_set]}, spell ${player.vars[varbits.autocast_spell]}; not Earth Wave ($EARTH_WAVE_AUTOCAST)"
                }
            }
        }

        /** Torfinn at Rellekka's docks: the grand ship's deck. */
        internal fun PlaythroughBuilder.byTorfinn() {
            standAt(DragonSlayerIIPlaythroughTest.TORFINN.translate(0, -1), teleport = true)
            talk(Ds2VoyagePlaythroughTest.TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("Yes please."))
            expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
        }

        val WAVE_ONE = listOf(Ds2GrandShipTest.BLACK, Ds2GrandShipTest.STEEL, Ds2GrandShipTest.BRUTAL_RED)
        val WAVE_TWO = listOf(Ds2GrandShipTest.MITHRIL, Ds2GrandShipTest.ADAMANT, Ds2GrandShipTest.RUNE)
        /** The bank for the restock at 195 and the teleport out to it. */
        val SCRIPTS = Ds2GrandShipTest.SCRIPTS + arrayOf(MagicUtilityScript::class, BankBooth::class, BankOpenScript::class, BankInvScript::class)

        /**
         * The waves' kit (Wiki Part IV, Dragon_Slayer_II.wiki:520: "Ranged or Magic Combat equipment, insulated boots,
         * prayer potions, super antipoison or higher, food"; :588 "full dragonfire protection"): the end game ranged set
         * at today's levels with a rune crossbow on Rapid (GalvekFightTest's, one-handed) and its bolts, a dragonfire
         * shield in the off hand, insulated boots (obj 7159, slayer_boots in this cache: ds2_rune_dragon.toml) for the
         * boots. Food: anglerfish, as before.
         */
        val WAVE_GEAR =
            CombatGear(
                "end game ranged, rune crossbow, dragonfire shield, insulated boots",
                CombatStats.END_GAME,
                weapon = GalvekFightTest.GEAR.weapon,
                ammo = GalvekFightTest.GEAR.ammo,
                armour = CombatGear.END_GAME_RANGED.armour.map { if (it == "pegasian_boots") INSULATED_BOOTS else it } + "dragonfire_shield",
                food = "anglerfish",
            )
        const val INSULATED_BOOTS = "slayer_boots"
        const val INSULATED_BOOTS_SLAYER = 37
        val WORN = WAVE_GEAR.armour + WAVE_GEAR.weapon

        /**
         * The second wave's kit, from the restock at 195: Earth Wave (70 Magic, standard spellbook; 1 blood, 5 air, 7
         * earth), the mithril, adamant and rune dragons' weakness (each Wiki infobox: earth, 50%; npcs.toml), autocast
         * from the combat tab. Each piece drops or is sold here: Ahrim's hood, robetop and robeskirt (Barrows), the smoke
         * battlestaff (the Thermonuclear smoke devil; one-handed, so the dragonfire shield stays, and it gives the air
         * runes: +10% accuracy and damage with the standard spellbook, MagicAccuracyOperations / MagicMaxHitOperations),
         * the occult necklace (smoke devils, drop_tables), the tormented bracelet (zenyte_bracelet_enchanted: a zenyte shard from demonic
         * gorillas, enchanted), the Saradomin cape (Mage Arena; the imbued one is Mage Arena II, not here), the seers ring
         * (drop_tables), the insulated boots (the Slayer shop). Blood runes are sold, earth runes too.
         */
        val WAVE_TWO_GEAR =
            CombatGear(
                "Ahrim's, smoke battlestaff, Earth Wave, dragonfire shield, insulated boots",
                CombatStats.END_GAME,
                weapon = "smoke_battlestaff",
                armour =
                    listOf(
                        "barrows_ahrim_head", "barrows_ahrim_body", "barrows_ahrim_legs", "occult_necklace", "zenyte_bracelet_enchanted",
                        "saradomin_cape", "seer_ring", INSULATED_BOOTS, "dragonfire_shield",
                    ),
                food = WAVE_GEAR.food,
                runes = mapOf("bloodrune" to 1, "earthrune" to 7),
            )
        val WAVE_TWO_WORN = WAVE_TWO_GEAR.armour + WAVE_TWO_GEAR.weapon
        /** Earth Wave's child in the autocast picker: its id in enum autocast_spells (1986: 15 -> obj 3319, 70_earth_wave). */
        const val EARTH_WAVE_AUTOCAST = 15
        /**
         * Runes carried for the second wave: a player's 100 casts. No cast takes runes while infinite runes are on
         * (MagicRuneManager.attemptCast, the default), so the count stays as carried; RealFight's [EndlessSupplies]
         * would put back any a cast did take.
         */
        const val CASTS = 100
        const val MYSTIC_MIGHT = "mystic_might"

        /**
         * Each dragon's protection prayer. The Wiki's table (Dragon_Slayer_II.wiki:540-583): the black dragon "Use
         * Protect from Melee", the brutal red "use Protect from Magic", the mithril "use Protect from Ranged and tank
         * magic hits". The steel dragon fights in melee only (its row: "Melee only"), so Protect from Melee. The adamant
         * and rune dragons' rows name none: their ranged specials hit "through Protect from Missiles"
         * (Adamant_dragon.wiki:78, Rune_dragon.wiki:83). In the second wave's robes (ranged defence 23, magic defence
         * 96) Protect from Missiles, ours: it stops their plain ranged hit (31 the rune dragon's, 20 the adamant's), and
         * the robes take most of the magic one. Protect from Magic would stop only one attack of the rune dragon's too:
         * its electric bolts' damage is the pool's (lasting_pool, through any prayer), not the attack's.
         */
        val PRAYERS =
            mapOf(
                Ds2GrandShipTest.BLACK to "protect_from_melee",
                Ds2GrandShipTest.STEEL to "protect_from_melee",
                Ds2GrandShipTest.BRUTAL_RED to "protect_from_magic",
                Ds2GrandShipTest.MITHRIL to "protect_from_missiles",
                Ds2GrandShipTest.ADAMANT to "protect_from_missiles",
                Ds2GrandShipTest.RUNE to "protect_from_missiles",
            )
        const val RANGING = "rangerspotion"
        /** Extended antifire (HerbloreData: 12 minutes). */
        const val ANTIFIRE = "2antidragon"
        /** Super antipoison (HerbloreData: 600 ticks' immunity). */
        const val ANTIPOISON = "2antipoison"
        const val PRAYER = "prayerrestore"
        val POTIONS = listOf(RANGING, ANTIFIRE, ANTIPOISON)
        /** One 4-dose potion of each, and one prayer potion (99 Prayer, one protection prayer at a time). */
        val WAVE_PACK = (POTIONS + PRAYER).map { "4dose$it" }
        /**
         * The second wave's healing, the longest fights: Saradomin brews and super restores 3 to 1 ([Brews], as
         * GalvekFightTest.PART_V packs them; the Wiki's "food" for Part IV and its own ratio for Part V). A brew's dose
         * heals 15% + 2, 16 at 99 Hitpoints: 64 a slot to an anglerfish's 22. The super restores give prayer back too,
         * so no prayer potion. The brews drain Magic and a super restore brings it back to 99: no boost potion (a magic
         * potion's +4 after each restore was worth under one point in a hundred waves in the simulation).
         */
        internal val WAVE_TWO_BREWS = Brews()
        const val BREW_POTIONS = 14
        const val SUPER_RESTORES = 5
        /** The second wave's potions: the extended antifire and the super antipoison. */
        val WAVE_TWO_POTIONS = listOf(ANTIFIRE, ANTIPOISON)
        /** 28 slots: the extended antifire, the super antipoison, the brews, restores, the blood and earth runes, these. */
        const val WAVE_TWO_FOOD = 5
        val WAVE_TWO_RUNES: List<Pair<String, Int>> = WAVE_TWO_GEAR.runes.map { (rune, n) -> rune to n * CASTS }
        val WAVE_TWO_PACK: List<Pair<String, Int>> =
            WAVE_TWO_POTIONS.map { "4dose$it" to 1 } +
                listOf("4dose${WAVE_TWO_BREWS.brew}" to BREW_POTIONS, "4dose${WAVE_TWO_BREWS.restore}" to SUPER_RESTORES) +
                WAVE_TWO_RUNES +
                listOf(WAVE_GEAR.food to WAVE_TWO_FOOD)
        /** Ticks between two doses (Herblore's DRINK_DELAY). */
        const val DRINK_GAP = 3
        /** The antifire again before its 1,200 ticks run out, the antipoison before its 600. */
        const val ANTIFIRE_AGAIN = 1_100
        const val ANTIPOISON_AGAIN = 550
        /** 28 slots: the 4 potions, the law and air runes, these. */
        const val WAVE_ONE_FOOD = 22
        /** Camelot Teleport: 1 law, 5 air (MagicUtilityScript). */
        const val CAMELOT_AIR = 5
        const val TELEPORT_TICKS = 8
        val CAMELOT_LANDING = CoordGrid(2757, 3479, 0)
        /** KitBankTest's Seers' bank and booth. */
        val SEERS_BANK = CoordGrid(2725, 3492, 0)
        const val SEERS_BOOTH = "kr_bankbooth"
        const val SEERS_BOOTH_RADIUS = 5
        /**
         * The bank, stocked once in the setup: the waves' gear, bolts and runes, each potion at every dose and the empty
         * vial (a wave's leftovers stack onto them), the second wave's food; one of each stays in it.
         */
        val BANK_STOCK: List<Pair<String, Int>> =
            (WORN + WAVE_TWO_WORN).distinct().map { it to 2 } +
                listOf(checkNotNull(WAVE_GEAR.ammo) to CombatGear.AMMO + 1) +
                WAVE_TWO_RUNES.map { (rune, n) -> rune to n + 1 } +
                (POTIONS + PRAYER + WAVE_TWO_BREWS.brew + WAVE_TWO_BREWS.restore).flatMap { base ->
                    (4 downTo 1).map { n -> "${n}dose$base" to if (n == 4) (FOUR_DOSES[base] ?: 1) + 1 else 2 }
                } +
                listOf(EMPTY_VIAL to 2, WAVE_GEAR.food to WAVE_TWO_FOOD + 1)
        /** 4-dose potions the second wave takes, where more than one. */
        val FOUR_DOSES: Map<String, Int> get() = mapOf(WAVE_TWO_BREWS.brew to BREW_POTIONS, WAVE_TWO_BREWS.restore to SUPER_RESTORES)
        /** What a last dose leaves (HerbloreData.VIAL). */
        const val EMPTY_VIAL = "vial_empty"
        /** The crossbow's reach from a clear tile, one short of its 7: room for the dragon's step. */
        const val REACH = 6
        /** Earth Wave's reach the same way: a spell's 10, one short. */
        const val MAGIC_REACH = 9
        /** The rune dragon's electric square (ds2_rune_dragon.toml: lasting_pool, around_player 2, 5 ticks). */
        const val ELECTRIC_SPOTANIM = "rune_dragon_electovortex"
        const val ELECTRIC_RADIUS = 2
        const val ELECTRIC_TICKS = 5
        /** A dragon's fight, the next one's coming included. */
        const val DRAGON_TICKS = 900
        /** Part III's trace: one line per this many ticks of a fight. */
        const val TRACE_EVERY = 4
        /** The deck's middle: every deck tile is within the runner's 12-tile lookup of it (x 1626-1636, z 5711-5732). */
        val DECK_MIDDLE = CoordGrid(1631, 5722, 2)
        /** His death and the kill's move to the grave, with room. */
        const val KILL_TICKS = 30
        /** Zones round [DECK_MIDDLE] that hold the whole deck (x 1626-1636, z 5711-5732). */
        const val DECK_ZONES = 2
        const val HEROES = 6
        /** A fight's last tile on the deck, wherever it ended. */
        const val DECK_RADIUS = 25
    }
}
