package org.rsmod.content.quests.playthrough

import java.io.File
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Battle
import org.rsmod.content.quests.dragonslayer2.Ds2Forge
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.content.quests.dragonslayer2.Ds2Voyage
import org.rsmod.content.quests.dragonslayer2.Ds2VoyageHooks
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.flag.CollisionFlag

/**
 * Dragon Slayer II's wreck and the battle past it (180 on), strict (every live script), on the real map: the way back
 * to land (Brundt's Escape on the wreck) and the squares the battle uses, static and used by nothing else.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2WreckPlaythroughTest {
    @BeforeEach
    fun openRelease() {
        DragonSlayerII.Ds2Release.open = true
    }

    /** The release flag as this test found it (read before @BeforeEach): put back afterwards, on or off. */
    private val releaseFound = DragonSlayerII.Ds2Release.open

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = releaseFound
        PlaythroughMode.reset()
        StrictProblems.uninstall()
    }

    /**
     * Brundt's Escape on the wreck: "No" and a confirmation closed early leave the player on the wreck; "Yes" puts
     * them at Torfinn's dock with the stage kept, and Torfinn takes them back to the wreck. A relog on the wreck keeps
     * Brundt there.
     */
    @Test
    fun GameTestState.`dragon slayer ii brundt's escape takes the player from the wreck to rellekka (stage set by hand)`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *Ds2VoyagePlaythroughTest.VOYAGE_SCRIPTS) {
                onTheWreck()
                // His real world spawn (the quests' npcs.toml): staged, as playthroughs load no world spawns.
                worldNpc(BRUNDT, Ds2VoyageHooks.WRECK_BRUNDT)
                expectNpc(BRUNDT, near = Ds2VoyageHooks.WRECK_BRUNDT, radius = 1)
                npcOp(BRUNDT, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_NO), at = Ds2VoyageHooks.WRECK_BRUNDT)
                expectNear(Ds2VoyageHooks.WRECK, radius = NEAR_BRUNDT)
                expectState(Ds2Voyage.WRECKED)
                npcOp(BRUNDT, "Escape", at = Ds2VoyageHooks.WRECK_BRUNDT, closeAt = CloseAt.AfterPages(0))
                expectNear(Ds2VoyageHooks.WRECK, radius = NEAR_BRUNDT)
                expectState(Ds2Voyage.WRECKED)
                relogHere()
                expectNpc(BRUNDT, near = Ds2VoyageHooks.WRECK_BRUNDT, radius = 1)
                npcOp(BRUNDT, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = Ds2VoyageHooks.WRECK_BRUNDT)
                expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                expectState(Ds2Voyage.WRECKED)
                standAt(DragonSlayerIIPlaythroughTest.TORFINN.translate(0, -1), teleport = true)
                talk(Ds2VoyagePlaythroughTest.TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("Yes please."))
                expectNear(Ds2VoyageHooks.WRECK, radius = 0)
                expectState(Ds2Voyage.WRECKED)
            }
        )
    }

    /**
     * The battle's squares (the wrecks, Varrock's grand ship and Galvek's, x 1600-1727, z 5632-5759) are the map's own
     * and used by nothing else: no spawn file of any module puts an npc in them but the quest's own (Brundt on the
     * wreck, each ship's dragon and leaders), one row each, and their tiles, the wreck's, the grand ship's deck and every
     * landing of the route are loaded and walkable on the server's collision (the way on from each is the played route
     * test's). Each crossing's [[interact]] reaches as far as the take-off area Ds2Battle checks. A red names only the tile.
     */
    @Test
    fun GameTestState.`dragon slayer ii the battle's squares are static and used by nothing else`() = runAdvancedGameTest { advanced ->
        val real = advanced.readOnly.collision
        val content = File(repoRoot, "content")
        val spawns =
            content.walkTopDown()
                .filter { it.isFile && it.extension == "toml" && "${File.separator}src${File.separator}main${File.separator}" in it.path }
                .flatMap { file -> spawnsIn(file).map { it to file.name } }
                .toList()
        check(spawns.isNotEmpty()) { "no spawn files read under $content" }
        val inside = spawns.filter { (s, _) -> s.second.x in SQUARES_X && s.second.z in SQUARES_Z }.map { it.first }
        assertEquals(QUEST_SPAWNS.sortedBy { it.toString() }, inside.sortedBy { it.toString() }) { "spawns in the battle's squares" }
        val landings = Ds2Battle.ROUTE.map { it.land }
        for (tile in QUEST_SPAWNS.map { it.second } + listOf(Ds2VoyageHooks.WRECK, Ds2Battle.GRAND_SHIP_DECK) + landings) {
            assertTrue(real.isZoneAllocated(tile.x, tile.z, tile.level)) { "no map at $tile" }
            assertTrue(real[tile.x, tile.z, tile.level] and BLOCKED == 0) { "$tile not ok" }
        }
        val crossings = QuestSpecs.load(DRAGON_SLAYER_II_SPEC).interacts.filter { i -> i.rules.any { CROSS_HOOK in it.then } }
        val routeLocs = Ds2Battle.ROUTE.filter { it.kind != Ds2Battle.Kind.Ladder }.map { it.loc }.toSet()
        assertEquals(routeLocs, crossings.mapNotNull { it.loc }.toSet(), "the route's obstacles and the spec's crossings")
        for (i in crossings) assertEquals(Ds2Battle.TAKE_OFF, i.ap, "${i.loc}'s op reach")
    }

    /**
     * Part II played for real from 180 to 185, no stage set: every crossing clicked through the real op path on the
     * server's collision, the engine walking the player to each obstacle from where the last one landed, each ship's
     * dragon breathing on its fire tile on the way, each gate off a deck refusing until that ship's dragon is fought to
     * death on its deck (end-game melee with a dragonfire shield), and each crossing that may be taken back taken back
     * and again. The third ship left gives 184, the rope 185.
     */
    @Test
    fun GameTestState.`dragon slayer ii part ii played from the wreck to the grand ship, kills and all`() {
        PlaythroughMode.strict = true
        listenForScriptErrors()
        var burns = 0
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *BATTLE_SCRIPTS) {
                combat = true
                kitFirst()
                onTheWreck()
                armUp()
                for (step in Ds2Battle.ROUTE) {
                    val fire = Ds2Battle.FIRE_STEPS.indexOf(step.index)
                    // The ship's dragon on its deck (its real world spawn) before its fire tile.
                    if (fire >= 0) {
                        worldNpc(DRAGONS[fire], Ds2Battle.SHIPS[fire].dragonAt)
                        server("the fire's messages so far") { _ -> burns = burnMessages() }
                    }
                    val gate = Ds2Battle.GATE_STEPS.indexOf(step.index)
                    if (gate in Ds2Battle.SHIPS.indices) {
                        val ship = Ds2Battle.SHIPS[gate]
                        crossing(step)
                        expectMessage(GATE_REFUSALS[gate])
                        expectState(ship.kill - 1)
                        fightToDeath(DRAGONS[gate], CombatStats.END_GAME, at = ship.dragonAt, spawned = true, food = FOOD)
                        expectState(ship.kill)
                        expectMessage(ship.killed)
                    }
                    cross(step)
                    if (fire >= 0) {
                        server("the ship's dragon breathed on its fire tile") { player ->
                            check(burnMessages() > burns) { "no dragonfire on fire tile ${step.index} at ${player.coords}" }
                            burns = burnMessages()
                        }
                    }
                    if (step.index in Ds2Battle.FIRE_AFTER) {
                        server("no second fire on the same stretch") { player ->
                            check(burnMessages() == burns) { "the stretch burnt twice, again at ${player.coords}" }
                        }
                    }
                    if (step.kind != Ds2Battle.Kind.Stone && step.kind != Ds2Battle.Kind.Ladder && Ds2Battle.mayGoBack(step)) {
                        crossing(step, from = step.land)
                        expectNear(step.from, radius = 0)
                        cross(step)
                    }
                }
                expectState(Ds2Voyage.GRAND_SHIP)
                expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0, walkable = true)
            }
        )
    }

    /**
     * The second ship's fire stretch: a player who jumps from the landing before its fire tile straight past it is
     * breathed on where they land instead, once.
     */
    @Test
    fun GameTestState.`dragon slayer ii part ii's fire burns a player who jumps past its fire tile`() {
        PlaythroughMode.strict = true
        listenForScriptErrors()
        var burns = 0
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *BATTLE_SCRIPTS) {
                combat = true
                kitFirst()
                onTheWreck()
                armUp()
                setVarbit("ds2", Ds2Battle.RED_KILLED)
                val (past, skipped) = Ds2Battle.FIRE_AFTER.entries.single()
                val before = Ds2Battle.ROUTE[skipped - 1].land
                val ship = Ds2Battle.SHIPS[Ds2Battle.FIRE_STEPS.indexOf(skipped)]
                standAt(before, teleport = true)
                worldNpc(DRAGONS[Ds2Battle.SHIPS.indexOf(ship)], ship.dragonAt)
                server("the fire's messages so far") { _ -> burns = burnMessages() }
                crossing(Ds2Battle.ROUTE[past], from = before)
                expectNear(Ds2Battle.ROUTE[past].land, radius = 0, walkable = true)
                server("breathed on past its fire tile") { player ->
                    check(burnMessages() == burns + 1) { "${burnMessages() - burns} fires at ${player.coords}, not 1" }
                }
            }
        )
    }

    /**
     * The ships, each reached from its deck's landing on foot: each leader tells the player which dragon to fight before
     * its kill and where to go after; the dragon's kill goes to every player at the stage before it who damaged it and is
     * within the spec's share range on its level (the first ship: one helper who did and gets it, one who did from beyond
     * the range and one from the level below, who don't, and a bystander who never hit it), at that stage only. Escape from
     * a leader mid-fight puts the player at Torfinn's dock, the dragon no longer after them, the stage kept; Torfinn takes
     * them back to the wreck.
     */
    @Test
    fun GameTestState.`dragon slayer ii part ii's dragons give their kills and the leaders talk and escape`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        val others = HashMap<String, Player>()
        listenForScriptErrors()
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *BATTLE_SCRIPTS) {
                combat = true
                kitFirst()
                onTheWreck()
                armUp()
                for ((i, ship) in Ds2Battle.SHIPS.withIndex()) {
                    val dragon = DRAGONS[i]
                    setVarbit("ds2", ship.kill - 1)
                    // On the deck where the crossing onto it lands; the leaders are walked to from there.
                    standAt(Ds2Battle.ROUTE[DECK_STEPS[i]].land, teleport = true)
                    for ((n, leader) in ship.leaders.withIndex()) {
                        worldNpc(LEADERS[i][n], leader.second)
                        talk(LEADERS[i][n], at = leader.second)
                        expectHeard(LINES_BEFORE[i][n])
                    }
                    worldNpc(dragon, ship.dragonAt)
                    if (i == 0) {
                        server("other players at the same stage around the first dragon") { _ ->
                            val scope = checkNotNull(world)
                            val npc = checkNotNull(checkNotNull(Ds2Battle.live).dragonOn(ship)) { "no red dragon on its deck" }
                            for ((name, at) in sharePlaces(ship)) {
                                val other = scope.registerPlayer(at, uuid = SHARE_UUIDS.getValue(name))
                                other.setQuestState(DRAGON_SLAYER_II, ship.kill - 1)
                                // What the combat code records for a hit that lands on it (PlayerAttackManager).
                                if (name != BYSTANDER) npc.heroPoints(other, HELPER_DAMAGE)
                                others[name] = other
                            }
                        }
                    }
                    fightToDeath(dragon, CombatStats.END_GAME, at = ship.dragonAt, spawned = true, food = FOOD)
                    expectState(ship.kill)
                    expectMessage(ship.killed)
                    if (i == 0) {
                        server("the kill went to the helper only") { _ ->
                            for ((name, at) in sharePlaces(ship)) {
                                val other = others.getValue(name)
                                check(other.coords == at) { "$name moved to ${other.coords}" }
                                val want = if (name == HELPER) ship.kill else ship.kill - 1
                                val stage = other.questState(DRAGON_SLAYER_II)
                                check(stage == want) { "$name at ${other.coords}: stage $stage, not $want" }
                            }
                        }
                    }
                    for ((n, leader) in ship.leaders.withIndex()) {
                        talk(LEADERS[i][n], at = leader.second)
                        expectHeard(LINES_AFTER[i][n])
                    }
                }
                // A kill at the wrong stage gives nothing: the red dragon again at 183.
                val red = Ds2Battle.SHIPS[0]
                standAt(Ds2Battle.ROUTE[DECK_STEPS[0]].land, teleport = true)
                worldNpc(DRAGONS[0], red.dragonAt)
                fightToDeath(DRAGONS[0], CombatStats.END_GAME, at = red.dragonAt, spawned = true, food = FOOD)
                expectState(Ds2Battle.BRUTAL_KILLED)
                // Escape mid-fight on the iron dragon's ship, at 181.
                val iron = Ds2Battle.SHIPS[1]
                setVarbit("ds2", Ds2Battle.RED_KILLED)
                standAt(Ds2Battle.ROUTE[DECK_STEPS[1]].land, teleport = true)
                worldNpc(DRAGONS[1], iron.dragonAt)
                fightUntil(DRAGONS[1], "the iron dragon fights back", CombatStats.END_GAME, at = iron.dragonAt, spawned = true, food = FOOD) { player, npc ->
                    (npc.interaction as? InteractionPlayer)?.target === player
                }
                npcOp(LEADERS[1][1], "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = iron.leaders[1].second)
                expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                expectState(Ds2Battle.RED_KILLED)
                server("no dragon after the player") { player ->
                    val after = checkNotNull(Ds2Battle.live).chasing(player)
                    check(after.isEmpty()) { "still after the player: $after" }
                }
                toTorfinn()
                expectNear(Ds2VoyageHooks.WRECK, radius = 0)
            }
        ) {
            world = this
        }
    }

    /**
     * The checkpoints (Wiki: dying, teleporting or logging out costs the current part only): between the first two
     * ships at 181 a relog puts the player on the wreck, the kill kept; so do a death and a teleport, through Torfinn.
     * At 185 Torfinn takes them to Varrock's grand ship.
     */
    @Test
    fun GameTestState.`dragon slayer ii part ii's checkpoints after a relog, a death and a teleport`() {
        PlaythroughMode.strict = true
        listenForScriptErrors()
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *BATTLE_SCRIPTS) {
                onTheWreck()
                setVarbit("ds2", Ds2Battle.RED_KILLED)
                val between = Ds2Battle.ROUTE[BETWEEN_SHIPS].land
                standAt(between, teleport = true)
                relog()
                expectNear(Ds2VoyageHooks.WRECK, radius = 0)
                expectState(Ds2Battle.RED_KILLED)
                standAt(between, teleport = true)
                server("a hit nobody survives") { player -> player.queueHit(1, HitType.Typeless, Ds2VoyagePlaythroughTest.FATAL) }
                idle(Ds2VoyagePlaythroughTest.DEATH_TICKS)
                server("respawned off the battle") { player -> check(!Ds2Battle.inSquares(player.coords)) { "respawned at ${player.coords}" } }
                expectState(Ds2Battle.RED_KILLED)
                toTorfinn()
                expectNear(Ds2VoyageHooks.WRECK, radius = 0)
                standAt(between, teleport = true)
                toTorfinn()
                expectNear(Ds2VoyageHooks.WRECK, radius = 0)
                expectState(Ds2Battle.RED_KILLED)
                // The grand ship's rope holds at 183 too (crossing the third ship's gate gives 184).
                val rope = Ds2Battle.ROUTE[Ds2Battle.GATE_STEPS.last()]
                setVarbit("ds2", Ds2Battle.BRUTAL_KILLED)
                standAt(rope.from, teleport = true)
                crossing(rope)
                expectMessage(GATE_REFUSALS.last())
                expectState(Ds2Battle.BRUTAL_KILLED)
                setVarbit("ds2", Ds2Voyage.GRAND_SHIP)
                toTorfinn()
                expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
                expectState(Ds2Voyage.GRAND_SHIP)
                // The grand ship's deck has its own way out: Sir Tiffy's Escape, the stage kept, Torfinn back to the deck.
                worldNpc(GRAND_SHIP_LEADER_NPC, Ds2Battle.GRAND_SHIP_LEADER)
                talk(GRAND_SHIP_LEADER_NPC, at = Ds2Battle.GRAND_SHIP_LEADER)
                expectHeard(GRAND_SHIP_LINE)
                npcOp(GRAND_SHIP_LEADER_NPC, "Escape", options = listOf(Ds2VoyageHooks.ESCAPE_YES), at = Ds2Battle.GRAND_SHIP_LEADER)
                expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                expectState(Ds2Voyage.GRAND_SHIP)
                toTorfinn()
                expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
                // The stern behind the deck is no destination: an old save there at 185 logs in on the deck.
                standAt(STERN, teleport = true)
                relog()
                expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0, walkable = true)
                expectState(Ds2Voyage.GRAND_SHIP)
                // The login started the fight again: its dragons stand on the deck (the runner's mid-relog check
                // runs after this, not after the fatal hit, which a logout before it lands would undo).
                server("the fight back after the relog: Part III's four on the deck") { player ->
                    val dragons = checkNotNull(Ds2Battle.live).grandShipDragons()
                    check(dragons.size == GRAND_SHIP_FIGHT) { "on the deck after the relog: ${dragons.map { it.type.internalName }}" }
                }
                // A death on the deck: off the battle, the stage kept, Torfinn back to the deck.
                server("a hit nobody survives") { player -> player.queueHit(1, HitType.Typeless, Ds2VoyagePlaythroughTest.FATAL) }
                idle(Ds2VoyagePlaythroughTest.DEATH_TICKS)
                server("respawned off the battle") { player -> check(!Ds2Battle.inSquares(player.coords)) { "respawned at ${player.coords}" } }
                expectState(Ds2Voyage.GRAND_SHIP)
                toTorfinn()
                expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
            }
        )
    }

    /**
     * The kit's one collection-log item (the infernal cape, untradeable) before the first server step: the strict warm-up
     * relog logs it there (CollectionLogScript's login sync of owned untradeables), so a later relog finds the counts up
     * already. [armUp] gives it again, worn; this one stays in the pack.
     */
    private fun PlaythroughBuilder.kitFirst() {
        give(KIT_CLOG_ITEM)
    }

    /** A script error logged anywhere in the playthrough fails its step (the game logs it and goes on). */
    private fun listenForScriptErrors() {
        check(StrictProblems.install()) { "script errors can't be noticed" }
    }

    /** The dragonfire messages the playthrough has seen ("resist some of" / "horribly burnt by" the dragon fire). */
    private fun burnMessages(): Int = PlaythroughMode.messageCounts.filterKeys { BURNT in it }.values.sum()

    /** [GEAR] put on piece by piece, and [FOOD_COUNT] of [FOOD] in all. */
    private fun PlaythroughBuilder.armUp() {
        putOn(GEAR)
        give(FOOD, FOOD_COUNT - CombatGear.FOOD)
    }

    /**
     * Where the other players stand around [ship]'s dragon: the helper and the bystander on its deck, one on its level
     * just beyond the share range and one on the level below the deck, right under the helper.
     */
    private fun sharePlaces(ship: Ds2Battle.Ship): List<Pair<String, CoordGrid>> {
        val deck = ship.leaders.first().second.translate(1, -1)
        return listOf(
            HELPER to deck,
            BYSTANDER to deck.translate(1, 0),
            // South of it: the player comes from the leaders' side (north), so a dragon that steps toward them in the
            // fight only gets farther from this one.
            FAR to ship.dragonAt.translate(0, -(QuestSpecs.SHARE_RANGE + 1)),
            BELOW to CoordGrid(deck.x, deck.z, deck.level - 1),
        )
    }

    private fun PlaythroughBuilder.toTorfinn() {
        standAt(DragonSlayerIIPlaythroughTest.TORFINN.translate(0, -1), teleport = true)
        talk(Ds2VoyagePlaythroughTest.TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("Yes please."))
    }

    /** (npc, tile) of each `[[spawn]]` row of a spawn file (npc then coords 'level_mx_mz_lx_lz'). */
    private fun spawnsIn(file: File): List<Pair<String, CoordGrid>> {
        val out = ArrayList<Pair<String, CoordGrid>>()
        var npc: String? = null
        for (line in file.readLines()) {
            NPC.find(line)?.let { npc = it.groupValues[1] }
            val c = COORDS.find(line) ?: continue
            val name = npc ?: continue
            val (level, mx, mz, lx, lz) = c.destructured
            out += name to CoordGrid(mx.toInt() * 64 + lx.toInt(), mz.toInt() * 64 + lz.toInt(), level.toInt())
            npc = null
        }
        return out
    }

    private fun PlaythroughBuilder.onTheWreck() {
        with(DragonSlayerIIPlaythroughTest) { requirements() }
        setVarbit("ds2", Ds2Voyage.WRECKED)
        setVarbit("ds2_frem", Ds2Forge.DOOR_OPENED)
        // The battle's checkpoints: a login in its squares puts the player on the wreck at 180-184, the grand ship's
        // deck from 185.
        expectLoginRelocation(SQUARES_X, SQUARES_Z, Ds2VoyageHooks.WRECK, "the wreck is the battle's checkpoint (Ds2Battle)")
        expectLoginRelocation(SQUARES_X, SQUARES_Z, Ds2Battle.GRAND_SHIP_DECK, "from 185 the grand ship's deck is (Ds2Battle)")
        standAt(Ds2VoyageHooks.WRECK, teleport = true)
        expectNear(Ds2VoyageHooks.WRECK, radius = 0, walkable = true)
    }

    companion object {
        /** [step]'s op from [from] (where the last crossing landed), the engine walking the player to it. */
        internal fun PlaythroughBuilder.crossing(step: Ds2Battle.Step, from: CoordGrid = step.from) {
            val loc = if (step.kind != Ds2Battle.Kind.Ladder) step.loc else if (step.op == "Climb-up") MAP_LADDER_UP else MAP_LADDER_DOWN
            locOp(loc, step.op, near = step.at, radius = 0, from = from)
        }

        /** [step] crossed: the player on its landing, walkable on the real map. */
        internal fun PlaythroughBuilder.cross(step: Ds2Battle.Step) {
            crossing(step)
            expectNear(step.land, radius = 0, walkable = true)
        }

        const val BRUNDT = "ds2_fleet_brundt"
        /** Part II runs on the quest's spec (Ds2Battle is its hooks): the voyage's scripts. */
        val BATTLE_SCRIPTS = Ds2VoyagePlaythroughTest.VOYAGE_SCRIPTS
        /** The map's ship ladders on the route (Ds2Battle.MAP_LADDER steps). */
        const val MAP_LADDER_UP = "ship_ladder"
        const val MAP_LADDER_DOWN = "shipladder_top_angled"
        val DRAGONS = listOf("ds2_red_dragon", "ds2_iron_dragon", "ds2_brut_green_dragon")
        val LEADERS =
            listOf(
                listOf("ds2_battle_wom", "ds2_battle_brundt"),
                listOf("ds2_battle_achietties", "ds2_battle_jardric"),
                listOf("ds2_battle_oneiromancer", "ds2_battle_sir_tiffy_cashien"),
            )
        /** The spec's authored lines (not Wiki), before each ship's kill and after it. */
        val LINES_BEFORE =
            listOf(
                listOf("Don't just stand there! That red dragon won't slay itself.", "The red beast has us pinned down. Cut it down and we press on!"),
                listOf("Our blades barely scratch this iron dragon. Bring it down!", "That iron dragon's hide is as tough as a hull. Go for it!"),
                listOf("This brutal green dragon is strong in magic. Slay it and we can go on.", "What ho! That brutal green dragon needs seeing to, old bean."),
            )
        val LINES_AFTER =
            listOf(
                // Brundt's wraps in the chatbox after "north-" (read back as "north- east"): the part before the wrap.
                listOf("Well fought! Now on to the next ship, to the north-east.", "Ha! The way is clear. Make for the ship to the north"),
                listOf("Excellent work. The next ship lies to the north-east; hurry.", "Good work! Keep heading north-east to the next ship."),
                listOf("Thank you. Varrock's grand ship is to the west; make your way there.", "Splendid! Now make for Varrock's grand ship, to the west."),
            )
        val GATE_NEEDS = listOf(Ds2Battle.RED_KILLED, Ds2Battle.IRON_KILLED, Ds2Battle.BRUTAL_KILLED, Ds2Battle.AT_GRAND_SHIP)
        val GATE_REFUSALS = listOf(Ds2Battle.NEED_RED, Ds2Battle.NEED_IRON, Ds2Battle.NEED_BRUTAL, Ds2Battle.NEED_BRUTAL)
        /** The route's landing past the first ship's mast (the bowsprit's far end), on the way to the second. */
        const val BETWEEN_SHIPS = 23
        /** End-game melee with a dragonfire shield in the defender's place (the protection the fire tiles allow for). */
        val GEAR =
            CombatGear(
                "end game melee, dragonfire shield",
                CombatStats.END_GAME,
                weapon = CombatGear.END_GAME_MELEE.weapon,
                armour = CombatGear.END_GAME_MELEE.armour.map { if (it == "infernal_defender") "dragonfire_shield" else it },
                food = CombatGear.END_GAME_MELEE.food,
            )
        val FOOD = GEAR.food
        const val FOOD_COUNT = 20
        /** [GEAR]'s piece the collection log counts at login ([kitFirst]). */
        const val KIT_CLOG_ITEM = "infernal_cape"
        /** The end of both dragonfire messages (Dragonfire's rollBreath). */
        const val BURNT = "the dragon fire!"
        /** The leader on Varrock's grand ship's deck and his line there (the spec's, authored). */
        /** Part III's four on the grand ship's deck (the spec's grand_ship_four round). */
        const val GRAND_SHIP_FIGHT = 4
        const val GRAND_SHIP_LEADER_NPC = "ds2_battle_sir_tiffy_cashien"
        /** The grand ship's stern, behind the deck with no way onto it (where the rope landed before). */
        val STERN = CoordGrid(1636, 5706, 2)
        const val GRAND_SHIP_LINE = "Steady now! The dragons are coming for Varrock's ship. Escape if you must."
        /** The route steps that land on each ship's deck (the climbs up their hulls). */
        val DECK_STEPS = listOf(12, 37, 49)
        /** The other players around the first dragon ([sharePlaces]). */
        const val HELPER = "the helper"
        const val BYSTANDER = "the bystander"
        const val FAR = "the one beyond the share range"
        const val BELOW = "the one on the level below"
        val SHARE_UUIDS = mapOf(HELPER to 778L, BYSTANDER to 779L, FAR to 780L, BELOW to 781L)
        const val HELPER_DAMAGE = 10
        const val DRAGON_SLAYER_II_SPEC = "dragon_slayer_ii"
        const val CROSS_HOOK = "hook:battle_cross"
        /** Every spawn row the battle's squares hold: the quest's own. */
        val QUEST_SPAWNS: List<Pair<String, CoordGrid>> by lazy {
            listOf(BRUNDT to Ds2VoyageHooks.WRECK_BRUNDT) +
                Ds2Battle.SHIPS.withIndex().flatMap { (i, ship) ->
                    listOf(DRAGONS[i] to ship.dragonAt) + ship.leaders.mapIndexed { n, (_, at) -> LEADERS[i][n] to at }
                } +
                listOf(GRAND_SHIP_LEADER_NPC to Ds2Battle.GRAND_SHIP_LEADER)
        }
        /** The player walks up to Brundt for his op, so stays this close to the wreck's tile. */
        const val NEAR_BRUNDT = 4
        val SQUARES_X = 1600..1727
        val SQUARES_Z = 5632..5759
        const val BLOCKED = CollisionFlag.LOC or CollisionFlag.BLOCK_WALK
        const val QUEST_RES = "content/quests/src/main/resources/org/rsmod/content/quests"
        val NPC = Regex("""^npc\s*=\s*'([^']+)'""")
        val COORDS = Regex("""^coords\s*=\s*'(\d+)_(\d+)_(\d+)_(\d+)_(\d+)'""")

        /** The checkout root (the test's working dir is the module dir or the root). */
        val repoRoot: File =
            generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                .firstOrNull { File(it, QUEST_RES).isDirectory }
                ?: error("No $QUEST_RES above ${System.getProperty("user.dir")}")
    }
}
