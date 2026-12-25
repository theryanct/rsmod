package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * The way from the Salt Mine under Weiss to Duke Sucellus's gates and back (generic-locs loc_transports_hand.tsv, the
 * Ghorrock block; bosses specs/duke_sucellus.toml), and the Phantom Muspah's lair crevices. Every move is a real click
 * or a strict walk, on the real map with every live script, so each row is the one TransportFallback loaded, used from
 * the tile the game's reach takes, landing where the row says:
 * - the Salt Mine's cave (its Enter form, placed by specs/duke_sucellus.toml stand_ins) to the dungeon, and the
 *   dungeon's exit crevice back;
 * - the metal gate on the way to the door room, opened by DoorFallback from each side (it has no row);
 * - the Heavy Door's Enter (its Enter form, a stand-in too) to the asylum stairs, which walk to his gates, and the
 *   stairs' Climb back to the door;
 * - the south-west crevice into the lair and the lair's crevice back.
 * Neither quest (Secrets of the North, Desert Treasure II) is built: the stand-ins show both Enter forms to every
 * player with no quest varbit set, and the strict tests click those placed forms by name. The last test is the
 * must-fail: without the stand-ins the multilocs show no Enter at quest varbit 0.
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class DukeSucellusRouteTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - from the salt mine through the metal gate and the heavy door to his gates`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(SALT_MINE_LAND, teleport = true)
                locOp(SALT_CAVE_ENTER, "Enter", near = SALT_CAVE_AT, radius = 0)
                expectNear(DUNGEON_LAND, radius = 0, walkable = true)
                locOp(GATE, "Open", near = GATE_AT, radius = 0)
                server("the metal gate stands open") { checkNotNull(world).checkGateOpen() }
                standInsAt(HEAVY_DOOR_AT)
                locOp(HEAVY_DOOR_ENTER, "Enter", near = HEAVY_DOOR_AT, radius = 0)
                expectNear(ASYLUM_LAND, radius = 0, walkable = true)
                standAt(GATES_FRONT)
            }
        ) {
            world = this
        }
        assertAllScripts()
    }

    @Test
    fun GameTestState.`strict - from his gates back through the metal gate to the salt mine`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(GATES_FRONT, teleport = true)
                locOp(STAIRS, "Climb", near = STAIRS_AT, radius = 0)
                expectNear(DOOR_LAND, radius = 0, walkable = true)
                locOp(GATE, "Open", near = GATE_AT, radius = 0)
                server("the metal gate stands open") { checkNotNull(world).checkGateOpen() }
                locOp(DUNGEON_EXIT, "Enter", near = DUNGEON_EXIT_AT, radius = 0)
                expectNear(SALT_MINE_LAND, radius = 0, walkable = true)
            }
        ) {
            world = this
        }
        assertAllScripts()
    }

    /**
     * The real map's gates (dt2_ghorrock_gate_boss, the cache's, not a placed copy): Open from the corridor leads in to
     * the spec's entry land, a melee fight from beside him (3039,6451) lands blows without the player moving, and Open
     * from inside leads out to the spec's exit land. Hitpoints are held at 99 in place of food; combat stats 99.
     */
    @Test
    fun GameTestState.`strict - his gates on the real map lead in, a melee fight from beside him, and back out`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(GATES_FRONT, teleport = true)
                server("combat stats 99") { player ->
                    for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.hitpoints)) {
                        player.statMap.setBaseLevel(stat, 99.toByte())
                        player.statMap.setCurrentLevel(stat, 99.toByte())
                    }
                    // A slash weapon (his def_slash is 45), as DukeSucellusKillTest fights him.
                    with(checkNotNull(world)) {
                        // Above his max hit for the walk to him, as DukeSucellusGatesTest holds it.
                        player.setCurrentLevel(stats.hitpoints, HELD_HP)
                        player.worn[Wearpos.RightHand.slot] = InvObj(objTypes.values.first { it.internalName == "abyssal_whip" })
                    }
                }
                locOp(BOSS_GATES, "Open", near = BOSS_GATES_AT, radius = 0)
                expectNear(ARENA_LAND, radius = 0, walkable = true)
                standAt(BESIDE_HIM)
                // The arena's own Duke (spawn_mode on_entry), not a staged copy: he has no world spawn, so an npcOp
                // without `at` would stage a new one beside the player (review B1).
                expectNpc(DUKE, near = DUKE_SPAWN, radius = 0)
                server("the player's melee blows land on the arena's one Duke from beside him, without moving") { player ->
                    val scope = checkNotNull(world)
                    val dukes = scope.npcRepo.findAll(ZoneKey.from(DUKE_SPAWN), 3).filter { it.type.internalName == DUKE }.toList()
                    check(dukes.size == 1 && dukes[0].coords == DUKE_SPAWN) {
                        "want one Duke at $DUKE_SPAWN, found ${dukes.map { it.coords }}"
                    }
                    val duke = dukes[0]
                    check(duke.hitpoints == duke.baseHitpointsLvl) { "he is hurt before the fight: hp ${duke.hitpoints}" }
                    // The click here, not as an npcOp step: that step ticks until the interaction ends, i.e. until
                    // the player dies, before any hold (review B2). Held above his max hit, as DukeSucellusGatesTest.
                    with(scope) {
                        player.setCurrentLevel(stats.hitpoints, HELD_HP)
                        player.opNpc2(duke)
                    }
                    var t = 0
                    while (duke.hitpoints >= duke.baseHitpointsLvl && t++ < FIGHT_TICKS) {
                        with(scope) { player.setCurrentLevel(stats.hitpoints, HELD_HP) }
                        scope.advance()
                    }
                    check(duke.hitpoints < duke.baseHitpointsLvl) {
                        "no blow of the player's hurt him in $FIGHT_TICKS ticks; he is at ${duke.coords} hp ${duke.hitpoints}, the player at ${player.coords}"
                    }
                    check(player.coords == BESIDE_HIM) { "the player moved to fight him: at ${player.coords}" }
                }
                locOp(BOSS_GATES, "Open", near = BOSS_GATES_AT, radius = 0)
                expectNear(GATES_FRONT, radius = 0, walkable = true)
            }
        ) {
            world = this
        }
        assertAllScripts()
    }

    @Test
    fun GameTestState.`strict - the south-west crevice leads into the phantom muspah's lair and back`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                standAt(DUNGEON_LAND, teleport = true)
                locOp(LAIR_ENTRY, "Enter", near = LAIR_ENTRY_AT, radius = 0)
                expectNear(LAIR_LAND, radius = 0, walkable = true)
                locOp(LAIR_EXIT, "Enter", near = LAIR_EXIT_AT, radius = 0)
                expectNear(LAIR_ENTRY_LAND, radius = 0, walkable = true)
            }
        )
        assertAllScripts()
    }

    /**
     * Without the stand-ins (the multilocs themselves, both quest varbits 0) the Salt Mine's cave is a wall and the
     * Heavy Door its noop form, so neither offers its row's Enter; past the gate value each shows its Enter form.
     */
    @Test
    fun GameTestState.`without the stand-ins the salt mine cave and the heavy door offer no enter`() =
        runInjectedGameTest(PlaythroughDeps::class) { deps ->
            for ((name, row, varbit, open) in
                listOf(
                    Gate(SALT_CAVE, SALT_CAVE_ENTER, SOTN, SOTN_OPEN),
                    Gate(HEAVY_DOOR, HEAVY_DOOR_ENTER, DT2_GHORROCK, 1),
                )) {
                val loc = place(name)
                val rowId = locId(row)
                val type = deps.varBitTypes.types.getValue(PlaythroughNames.varbit(varbit))
                assertNull(shownEdgeSlot(locTypes, deps.locInteractions, player, loc, rowId) { it == "Enter" }, "$name offers Enter at $varbit 0")
                VarPlayerIntMapSetter.set(player, type, open)
                assertEquals(1, shownEdgeSlot(locTypes, deps.locInteractions, player, loc, rowId) { it == "Enter" }, "$name at $varbit $open")
                VarPlayerIntMapSetter.set(player, type, open - 1)
                if (open > 1) assertNull(shownEdgeSlot(locTypes, deps.locInteractions, player, loc, rowId) { it == "Enter" }, "$name at $varbit ${open - 1}")
                VarPlayerIntMapSetter.set(player, type, 0)
            }
        }

    /**
     * The test world copies the real map zone by zone as the player comes near, and the stand-ins (the spec's,
     * quest_stand_ins.tsv) are placed at startup and on each login, where their loc is (live: the whole map at startup).
     * So the zones around [at] are copied and the player logs in again, as the live server has them from the start.
     */
    private fun PlaythroughBuilder.standInsAt(at: CoordGrid) {
        preloadZone(at, radius = 2)
        relog()
    }

    private data class Gate(val loc: String, val row: String, val varbit: String, val open: Int)

    /** The metal gate's closed leaf is gone from its tile and its open leaf stands next to it. */
    private fun GameTestScope.checkGateOpen() {
        val near = (-1..1).flatMap { dx -> (-1..1).map { dz -> GATE_AT.translate(dx, dz) } }
        val names = near.flatMap { tile -> findLocs(tile).filter { it.coords == tile }.map { "${locTypes[it].internalName}@${tile.x},${tile.z}" }.toList() }
        check("$GATE@${GATE_AT.x},${GATE_AT.z}" !in names && names.any { it.startsWith("ghorrock_metal_gate_open@") }) {
            "the metal gate at $GATE_AT is not open; locs there: $names"
        }
    }

    private fun assertAllScripts() {
        assertTrue(PlaythroughMode.strictScope.startsWith("all "), "strict scope: ${PlaythroughMode.strictScope}")
    }

    private fun GameTestScope.place(name: String): BoundLocInfo {
        val tile = CoordGrid(0, 50, 50, 10, 10)
        allocZoneCollision(tile)
        return placeMapLoc(tile, findLocTypes { it.internalName == name }.first())
    }

    private fun GameTestScope.locId(name: String): Int = findLocTypes { it.internalName == name }.first().id

    private companion object {
        const val SOTN = "sotn"
        /** The cave's multiloc lists 53 wall forms (sotn 0-52); 53 on shows its default, the Enter form. */
        const val SOTN_OPEN = 53
        const val DT2_GHORROCK = "dt2_ghorrock"

        const val SALT_CAVE = "my2arm_mine_wall_cave_exit_02"
        const val SALT_CAVE_ENTER = "my2arm_mine_wall_cave_exit_02_vis"
        const val GATE = "ghorrock_metal_gate_closed"
        const val HEAVY_DOOR = "dt2_ghorrock_entry"
        const val HEAVY_DOOR_ENTER = "dt2_ghorrock_entry_op"
        const val STAIRS = "dt2_ghorrock_asylum_exit"
        const val DUNGEON_EXIT = "ghorrock_dungeon_exit"
        const val LAIR_ENTRY = "ghorrock_dungeon_cave_entry"
        const val LAIR_EXIT = "ghorrock_dungeon_cave_exit"

        // The cache map's locs (loc_transports_hand.tsv) and the rows' landings.
        val SALT_CAVE_AT = CoordGrid(2845, 10332, 0)
        val SALT_MINE_LAND = CoordGrid(2846, 10333, 0)
        val DUNGEON_EXIT_AT = CoordGrid(2901, 10338, 0)
        val DUNGEON_LAND = CoordGrid(2902, 10337, 0)
        val GATE_AT = CoordGrid(2927, 10341, 0)
        val HEAVY_DOOR_AT = CoordGrid(2926, 10354, 0)
        val DOOR_LAND = CoordGrid(2927, 10353, 0)
        val STAIRS_AT = CoordGrid(3038, 6415, 0)
        val ASYLUM_LAND = CoordGrid(3039, 6418, 0)
        val LAIR_ENTRY_AT = CoordGrid(2908, 10316, 0)
        val LAIR_ENTRY_LAND = CoordGrid(2909, 10317, 0)
        val LAIR_EXIT_AT = CoordGrid(2860, 4258, 0)
        val LAIR_LAND = CoordGrid(2858, 4259, 0)
        /** specs/duke_sucellus.toml: his gates' exit land (also safe_logout), south of his gates at 3039,6433. */
        val GATES_FRONT = CoordGrid(3039, 6431, 0)
        /** specs/duke_sucellus.toml [arena]: entry = Open on his gates, landing at 3039,6435; he spawns at 3036,6452. */
        const val BOSS_GATES = "dt2_ghorrock_gate_boss"
        const val DUKE = "duke_sucellus_awake"
        val BOSS_GATES_AT = CoordGrid(3039, 6433, 0)
        val ARENA_LAND = CoordGrid(3039, 6435, 0)
        /** specs/duke_sucellus.toml [arena] spawn: where the arena puts its one Duke as the player enters. */
        val DUKE_SPAWN = CoordGrid(3036, 6452, 0)
        /** The tile beside him the boss tests fight from (DukeSucellusGatesTest BESIDE). */
        val BESIDE_HIM = CoordGrid(3039, 6451, 0)
        const val FIGHT_TICKS = 60
        /** The player's hitpoints, held above his max hit (DukeSucellusGatesTest HELD_HP). */
        const val HELD_HP = 250
    }
}
