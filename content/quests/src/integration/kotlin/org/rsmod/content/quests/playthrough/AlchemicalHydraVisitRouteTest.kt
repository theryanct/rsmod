package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.hydra.AlchemicalHydraScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * The Alchemical Hydra's visit on the real map with every live script, as a player makes it (bosses
 * specs/alchemical_hydra.toml [arena]; generic-locs KaruulmElevator; agility.tsv's Karuulm Rocks): the elevator on the
 * summit of Mount Karuulm down to the Tasakaal's chamber, its north Rocks, the walk through the hydras' cave, the Rocks
 * up to his room, the Alchemical door into his chamber; there the arena's own Hydra at his spawn (spawn_mode on_entry:
 * no staged copy, no empty map) takes the player's blows and hits back; then out through the door, down the Rocks, over
 * the chamber's Rocks and up by the cave exit. Boots of stone worn (the dungeon's heat), Slayer 95 (his npcs.toml
 * slayer_req). Every move is a real click or a strict walk. Each loc is clicked from the tile HydraRouteTest's real-map
 * route ends on (its green run's trace, 51272624866), so the side of every crossing is a traced one, not a guess.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class AlchemicalHydraVisitRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - down the elevator, over the rocks, through his door, a fight with the real hydra, and back up`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(SUMMIT, teleport = true)
                server("combat stats 99, Slayer 95, a whip, boots of stone, hitpoints 99") { player ->
                    for (stat in listOf(stats.attack, stats.strength, stats.defence)) {
                        player.statMap.setBaseLevel(stat, 99.toByte())
                        player.statMap.setCurrentLevel(stat, 99.toByte())
                    }
                    player.statMap.setBaseLevel(stats.slayer, SLAYER.toByte())
                    player.statMap.setCurrentLevel(stats.slayer, SLAYER.toByte())
                    with(checkNotNull(world)) {
                        player.setBaseLevel(stats.hitpoints, HELD_HP)
                        player.setCurrentLevel(stats.hitpoints, HELD_HP)
                        player.worn[Wearpos.RightHand.slot] = InvObj(objTypes.values.first { it.internalName == WHIP })
                        // The dungeon burns 4 a tick without them (KaruulmHeat).
                        player.worn[Wearpos.Feet.slot] = InvObj(objTypes.values.first { it.internalName == BOOTS })
                    }
                }
                // Down: the elevator, the chamber's north Rocks, the cave, the Rocks up, the door.
                locOp(ELEVATOR, "Activate", near = SUMMIT, radius = 0)
                expectNear(ELEVATOR_LAND, radius = 0, walkable = true)
                locOp(STEPOVER, "Climb", near = STEPOVER_AT, radius = 0, from = STEPOVER_SOUTH_REACH)
                expectNear(ROCKS_NORTH, radius = 0, walkable = true)
                locOp(CLIMB, "Climb", near = CLIMB_AT, radius = 0, from = CLIMB_BOTTOM)
                expectNear(CLIMB_TOP, radius = 0, walkable = true)
                locOp(DOOR, "Open", near = DOOR_AT, radius = 0, from = DOOR_OUTSIDE_REACH)
                expectNear(DOOR_INSIDE, radius = 0, walkable = true)
                expectNpc(HYDRA, near = SPAWN, radius = 0)
                server("the player's blows land on the one Hydra at his spawn, and his land on the player") { player ->
                    val scope = checkNotNull(world)
                    val hydras = scope.npcRepo.findAll(ZoneKey.from(SPAWN), 3).filter { it.type.internalName == HYDRA }.toList()
                    check(hydras.size == 1 && hydras[0].coords == SPAWN) { "want one hydra at $SPAWN, found ${hydras.map { it.coords }}" }
                    val hydra = hydras[0]
                    val start = hydra.hitpoints
                    with(scope) {
                        player.setCurrentLevel(stats.hitpoints, HELD_HP)
                        player.opNpc2(hydra)
                    }
                    var t = 0
                    var resends = 0
                    var hitBack = false
                    while ((hydra.hitpoints >= start || !hitBack) && t++ < FIGHT_TICKS) {
                        with(scope) {
                            player.setCurrentLevel(stats.hitpoints, HELD_HP)
                            if (player.interaction == null) {
                                resends++
                                player.opNpc2(hydra)
                            }
                        }
                        scope.advance()
                        hitBack = hitBack || player.hitpoints < HELD_HP
                    }
                    println("HYDRA-ROUTE-FIGHT $t ticks, hydra ${hydra.visType.internalName} hp $start -> ${hydra.hitpoints}, hit back $hitBack, attack sent again $resends times")
                    check(hydra.hitpoints < start) {
                        "no blow of the player's hurt him in $FIGHT_TICKS ticks; he is at ${hydra.coords} hp ${hydra.hitpoints}, " +
                            "the player at ${player.coords} hp ${player.hitpoints}, interaction ${player.interaction}, attack sent again $resends times"
                    }
                    check(hitBack) { "he never hit the player in $FIGHT_TICKS ticks; he is at ${hydra.coords}, the player at ${player.coords}" }
                    check(resends <= MAX_RESENDS) { "the attack was sent again $resends times (at most $MAX_RESENDS)" }
                    with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                }
                server("on the real map, from every chamber tile a player can stand on, he has a spot he can hit them from") { _ ->
                    val script = checkNotNull(AlchemicalHydraScript.live) { "Hydra script not booted" }
                    // From his spawn: every spot counted is one his 6x6 can walk to on the real map.
                    val sweep = script.sweep(SPAWN, DOOR_INSIDE)
                    val report = "HYDRA-CHAMBER-REACH reached=${sweep.reached} outside=${sweep.outside.size} ${sweep.outside} dead=${sweep.dead} " +
                        "notFromSpawn=${sweep.notFromSpawn} probeTileReached=${DEAD_PAIR_PLAYER !in sweep.outside}"
                    println(report)
                    check(sweep.reached >= MIN_STANDABLE) { "only ${sweep.reached} chamber tiles reached from the door (at least $MIN_STANDABLE): $report" }
                    check(DEAD_PAIR_PLAYER in sweep.outside) { "the probe's tile $DEAD_PAIR_PLAYER is reached from his door: $report" }
                    check(sweep.dead.isEmpty()) { "chamber tiles a player reaches that he can hit from no spot he can walk to: $report" }
                }
                // Out: the door from his side, the Rocks down, the chamber's Rocks, the cave exit.
                locOp(DOOR, "Open", near = DOOR_AT, radius = 0, from = DOOR_INSIDE)
                expectNear(DOOR_OUTSIDE, radius = 0, walkable = true)
                locOp(CLIMB, "Climb", near = CLIMB_AT, radius = 0, from = CLIMB_TOP_REACH)
                expectNear(CLIMB_BOTTOM, radius = 0, walkable = true)
                locOp(STEPOVER, "Climb", near = STEPOVER_AT, radius = 0, from = ROCKS_NORTH)
                expectNear(ROCKS_SOUTH, radius = 0, walkable = true)
                locOp(CAVE_EXIT, "Exit", near = CAVE_EXIT_AT, radius = 0, from = ELEVATOR_LAND)
                expectNear(SUMMIT, radius = 0, walkable = true)
            }
        ) {
            world = this
        }
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    private companion object {
        const val ELEVATOR = "brimstone_elevator_central_tile"
        const val CAVE_EXIT = "brimstone_dungeon_exit"
        const val STEPOVER = "karuulm_safe_stepover"
        const val CLIMB = "karuulm_hydra_room_entrance_climb"
        const val DOOR = "karuulm_hydra_room_door"
        const val HYDRA = "hydraboss"
        const val WHIP = "abyssal_whip"
        const val BOOTS = "boots_of_stone"
        const val SLAYER = 95

        /** KaruulmElevator: the summit platform (the elevator's centre tile) and the chamber landing. */
        val SUMMIT = CoordGrid(1311, 3807, 0)
        val ELEVATOR_LAND = CoordGrid(1311, 10188, 0)
        val CAVE_EXIT_AT = CoordGrid(1311, 10185, 0)

        /** The chamber's north Rocks (34544) and agility.tsv's sides. */
        val STEPOVER_AT = CoordGrid(1311, 10215, 0)
        val ROCKS_SOUTH = CoordGrid(1311, 10214, 0)
        val ROCKS_NORTH = CoordGrid(1311, 10216, 0)

        /** The Rocks up to his room (34548) and agility.tsv's sides. */
        val CLIMB_AT = CoordGrid(1351, 10251, 0)
        val CLIMB_BOTTOM = CoordGrid(1351, 10250, 0)
        val CLIMB_TOP = CoordGrid(1351, 10252, 0)

        /** The Alchemical door's half (34553, walls on the east edge of x 1355) and the spec's entry and exit landings. */
        val DOOR_AT = CoordGrid(1355, 10259, 0)
        val DOOR_INSIDE = CoordGrid(1356, 10259, 0)
        val DOOR_OUTSIDE = CoordGrid(1354, 10259, 0)

        /**
         * Where HydraRouteTest's real-map routes end (51272624866): the elevator landing's route reaches the north
         * Rocks from 1312,10214; the climb's top reaches the door from 1355,10258; the door's outside landing reaches
         * the climb from 1352,10252. The door's inside landing and the other landings reach their loc where they stand.
         */
        val STEPOVER_SOUTH_REACH = CoordGrid(1312, 10214, 0)
        val DOOR_OUTSIDE_REACH = CoordGrid(1355, 10258, 0)
        val CLIMB_TOP_REACH = CoordGrid(1352, 10252, 0)

        /** specs/alchemical_hydra.toml [arena] spawn: the Wiki's pin, his south-west tile. */
        val SPAWN = CoordGrid(1364, 10265, 0)
        /** The fight test's probe pair (51752126889), shown on the real map: his south-west tile and the player's. */
        val DEAD_PAIR_HYDRA = CoordGrid(1362, 10272, 0)
        val DEAD_PAIR_PLAYER = CoordGrid(1361, 10279, 0)
        /** The chamber box (24 x 29 = 696 tiles) less its walls and vents: well over half stands open. */
        const val MIN_STANDABLE = 300
        const val FIGHT_TICKS = 80
        const val MAX_RESENDS = 3
        /** Base and current, held each tick: above any one of his hits (his empowered magic, 17 x 2 heads). */
        const val HELD_HP = 99
    }
}
