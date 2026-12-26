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

    @AfterEach
    fun reset() {
        DragonSlayerII.Ds2Release.open = false
        PlaythroughMode.reset()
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
     * wreck, each ship's dragon and leaders), one row each, and their tiles, the wreck's and the grand ship's deck are
     * loaded and walkable on the server's collision. A red names only the tile.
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
        for (tile in QUEST_SPAWNS.map { it.second } + listOf(Ds2VoyageHooks.WRECK, Ds2Battle.GRAND_SHIP_DECK)) {
            assertTrue(real.isZoneAllocated(tile.x, tile.z, tile.level)) { "no map at $tile" }
            assertTrue(real[tile.x, tile.z, tile.level] and BLOCKED == 0) { "$tile not ok" }
        }
    }

    /**
     * Part II's whole route, every crossing clicked through the real op path on the server's collision: from the wreck
     * to Varrock's grand ship's rope, the engine walking the player to each obstacle from where the last one landed.
     * Each landing is checked (the four read from the map by hand also walkable on the real map), each crossing that may
     * be taken back is taken back and again, and each gate refuses until the player has that ship's kill (stages set by
     * hand: the kills have their own test). The third ship left gives 184, the rope 185.
     */
    @Test
    fun GameTestState.`dragon slayer ii part ii's route from the wreck to the grand ship (kills set by hand)`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *BATTLE_SCRIPTS) {
                onTheWreck()
                for (step in Ds2Battle.ROUTE) {
                    val gate = Ds2Battle.GATE_STEPS.indexOf(step.index)
                    if (gate >= 0) {
                        // Refused one stage short, then crossed with it.
                        val need = GATE_NEEDS[gate]
                        setVarbit("ds2", need - 1)
                        crossing(step)
                        expectMessage(GATE_REFUSALS[gate])
                        expectState(need - 1)
                        setVarbit("ds2", need)
                    }
                    cross(step)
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
     * The ships: each leader tells the player which dragon to fight before its kill and where to go after; the dragon's
     * kill goes to the player who fought it, at the stage before it only. Escape from a leader mid-fight puts the player
     * at Torfinn's dock, the dragon no longer after them, the stage kept; Torfinn takes them back to the wreck.
     */
    @Test
    fun GameTestState.`dragon slayer ii part ii's dragons give their kills and the leaders talk and escape`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        var bystander: Player? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *BATTLE_SCRIPTS) {
                combat = true
                onTheWreck()
                setCombatStats(CombatStats.END_GAME)
                for (item in GEAR) {
                    give(item)
                    wear(item)
                }
                give(FOOD, FOOD_COUNT)
                for ((i, ship) in Ds2Battle.SHIPS.withIndex()) {
                    val dragon = DRAGONS[i]
                    val deck = ship.leaders.first().second
                    setVarbit("ds2", ship.kill - 1)
                    standAt(deck.translate(0, -1), teleport = true)
                    for ((n, leader) in ship.leaders.withIndex()) {
                        worldNpc(LEADERS[i][n], leader.second)
                        talk(LEADERS[i][n], at = leader.second)
                        expectHeard(LINES_BEFORE[i][n])
                    }
                    worldNpc(dragon, ship.dragonAt)
                    if (i == 0) {
                        // A second player on the deck at the same stage who never hits the dragon: no kill for them.
                        server("a bystander on the first deck") { _ ->
                            val other = checkNotNull(world).registerPlayer(deck.translate(1, -1), uuid = Ds2VoyagePlaythroughTest.OTHER_UUID)
                            other.setQuestState(DRAGON_SLAYER_II, ship.kill - 1)
                            bystander = other
                        }
                    }
                    fightToDeath(dragon, CombatStats.END_GAME, at = ship.dragonAt, spawned = true, food = FOOD)
                    expectState(ship.kill)
                    expectMessage(ship.killed)
                    if (i == 0) {
                        server("the bystander got nothing") { _ ->
                            val stage = checkNotNull(bystander).questState(DRAGON_SLAYER_II)
                            check(stage == ship.kill - 1) { "a player who never hit the dragon got its kill: $stage" }
                        }
                    }
                    for ((n, leader) in ship.leaders.withIndex()) {
                        talk(LEADERS[i][n], at = leader.second)
                        expectHeard(LINES_AFTER[i][n])
                    }
                }
                // A kill at the wrong stage gives nothing: the red dragon again at 183.
                val red = Ds2Battle.SHIPS[0]
                standAt(red.leaders.first().second.translate(0, -1), teleport = true)
                worldNpc(DRAGONS[0], red.dragonAt)
                fightToDeath(DRAGONS[0], CombatStats.END_GAME, at = red.dragonAt, spawned = true, food = FOOD)
                expectState(Ds2Battle.BRUTAL_KILLED)
                // Escape mid-fight on the iron dragon's ship, at 181.
                val iron = Ds2Battle.SHIPS[1]
                setVarbit("ds2", Ds2Battle.RED_KILLED)
                standAt(iron.leaders.first().second.translate(0, -1), teleport = true)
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
                setVarbit("ds2", Ds2Voyage.GRAND_SHIP)
                toTorfinn()
                expectNear(Ds2Battle.GRAND_SHIP_DECK, radius = 0)
                expectState(Ds2Voyage.GRAND_SHIP)
            }
        )
    }

    /** [step]'s op from [from] (where the last crossing landed), the engine walking the player to it. */
    private fun PlaythroughBuilder.crossing(step: Ds2Battle.Step, from: CoordGrid = step.from) {
        val loc = if (step.kind != Ds2Battle.Kind.Ladder) step.loc else if (step.op == "Climb-up") MAP_LADDER_UP else MAP_LADDER_DOWN
        locOp(loc, step.op, near = step.at, radius = 0, from = from)
    }

    /** [step] crossed: the player on its landing (one read from the map by hand: walkable on the real map too). */
    private fun PlaythroughBuilder.cross(step: Ds2Battle.Step) {
        crossing(step)
        expectNear(step.land, radius = 0, walkable = step.land in Ds2Battle.HAND_LANDINGS)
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
        // The wreck is the checkpoint of 180-184: a login in the battle's squares puts the player there.
        expectLoginRelocation(SQUARES_X, SQUARES_Z, Ds2VoyageHooks.WRECK, "the wreck is the battle's checkpoint (Ds2Battle)")
        standAt(Ds2VoyageHooks.WRECK, teleport = true)
        expectNear(Ds2VoyageHooks.WRECK, radius = 0, walkable = true)
    }

    companion object {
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
                listOf("Well fought! Now on to the next ship, to the north-east.", "Ha! The way is clear. Make for the ship to the north-east!"),
                listOf("Excellent work. The next ship lies to the north-east; hurry.", "Good work! Keep heading north-east to the next ship."),
                listOf("Thank you. Varrock's grand ship is to the west; make your way there.", "Splendid! Now make for Varrock's grand ship, to the west."),
            )
        val GATE_NEEDS = listOf(Ds2Battle.RED_KILLED, Ds2Battle.IRON_KILLED, Ds2Battle.BRUTAL_KILLED, Ds2Battle.AT_GRAND_SHIP)
        val GATE_REFUSALS = listOf(Ds2Battle.NEED_RED, Ds2Battle.NEED_IRON, Ds2Battle.NEED_BRUTAL, Ds2Battle.NEED_BRUTAL)
        /** The route's landing past the first ship's mast (the bowsprit's far end), on the way to the second. */
        const val BETWEEN_SHIPS = 23
        /** End-game melee with a dragonfire ward (the protection the fire tiles allow for). */
        val GEAR = listOf("dragon_scimitar", "dragonfire_ward")
        const val FOOD = "anglerfish"
        const val FOOD_COUNT = 20
        /** Every spawn row the battle's squares hold: the quest's own. */
        val QUEST_SPAWNS: List<Pair<String, CoordGrid>> by lazy {
            listOf(BRUNDT to Ds2VoyageHooks.WRECK_BRUNDT) +
                Ds2Battle.SHIPS.withIndex().flatMap { (i, ship) ->
                    listOf(DRAGONS[i] to ship.dragonAt) + ship.leaders.mapIndexed { n, (_, at) -> LEADERS[i][n] to at }
                }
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
