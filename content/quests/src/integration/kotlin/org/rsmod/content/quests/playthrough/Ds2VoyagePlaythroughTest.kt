package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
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
import org.rsmod.content.quests.dragonslayer2.Ds2Forge
import org.rsmod.content.quests.dragonslayer2.Ds2Ungael
import org.rsmod.content.quests.dragonslayer2.Ds2Voyage
import org.rsmod.content.quests.dragonslayer2.Ds2VoyageHooks
import org.rsmod.content.quests.framework.spec.QuestLeaveHooks
import org.rsmod.content.quests.framework.spec.QuestLeaveHooksScript
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.loc.LocShape
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.routefinder.RouteFinding

/**
 * Dragon Slayer II's voyage to Ungael (170 -> 180), strict (every live script), on Brundt's ship where the map has it:
 * one sailing at a time, freed on every way off it. Its own class and sweeps row, apart from DragonSlayerIIPlaythroughTest's
 * chapters, whose helpers and tiles it uses.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class Ds2VoyagePlaythroughTest {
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
    }

    /** The voyage: no, a chat closed early, then the crates, four rounds of damage, the crash; the wreck a checkpoint. */
    @Test
    fun GameTestState.`dragon slayer ii the voyage to ungael (stage set by hand)`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *VOYAGE_SCRIPTS) {
                voyageStart()
                // Saying no, or closing the chat before answering, leaves you on the dock.
                talk(TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("No thank you."))
                expectHeard("Do you want to go to the fleet?")
                expectState(DragonSlayerII.TO_THE_FLEET)
                talkAndClose(TORFINN_NPC, closeAfter = 1, at = DragonSlayerIIPlaythroughTest.TORFINN)
                expectState(DragonSlayerII.TO_THE_FLEET)
                timedRun("a logout at sea puts the player ashore") {
                    board()
                    // Nothing is fixed without its tool.
                    locNearPlayer("ds2_viking_ship_leak", op = "Fill")
                    expectMessage("You need some swamp paste to fill the leak.")
                    takeCrates()
                    // Round 1, by the click and by using the item.
                    locNearPlayer("ds2_viking_ship_leak", op = "Fill")
                    expectMessage("You fill the leak.")
                    locNearPlayer("ds2_viking_ship_fire", use = "ds2_water_container")
                    expectMessage("You douse the fire.")
                    expectCarrying("ds2_water_container")
                    idle(ROUND_TICKS)
                    // Round 2.
                    locNearPlayer("ds2_viking_ship_mast_broken", op = "Repair")
                    expectMessage("You repair the mast.")
                    locNearPlayer("ds2_viking_ship_soldier_hurt", op = "Heal")
                    expectMessage("You heal the warrior.")
                    idle(ROUND_TICKS)
                    // Round 3.
                    restock()
                    locNearPlayer("ds2_viking_ship_leak", use = "ds2_swamppaste")
                    locNearPlayer("ds2_viking_ship_fire", op = "Douse")
                    locNearPlayer("ds2_viking_ship_soldier_hurt_m", use = "ds2_potion")
                    idle(ROUND_TICKS)
                    // Round 4: still at sea until the last one.
                    restock()
                    locNearPlayer("ds2_viking_ship_mast_broken", use = "hammer")
                    locNearPlayer("ds2_viking_ship_fire", op = "Douse")
                    locNearPlayer("ds2_viking_ship_leak", op = "Fill")
                    expectState(Ds2Voyage.VOYAGE)
                    locNearPlayer("ds2_viking_ship_soldier_hurt", op = "Heal")
                    expectHeard("Time to wake up")
                    expectHeard("I'll cover the rear.")
                    expectState(Ds2Voyage.WRECKED)
                    expectNear(Ds2VoyageHooks.WRECK, radius = 0, walkable = true)
                }
                expectShipFree()
                // The wreck is a checkpoint: a logout keeps you there, and Torfinn takes you back to it.
                relogHere()
                expectState(Ds2Voyage.WRECKED)
                expectNear(Ds2VoyageHooks.WRECK, radius = 0)
                standAt(DragonSlayerIIPlaythroughTest.TORFINN.translate(0, -1), teleport = true)
                talk(TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("Yes please."))
                expectNear(Ds2VoyageHooks.WRECK, radius = 0)
                expectState(Ds2Voyage.WRECKED)
            }
        )
    }

    /**
     * The chats closed early: Torfinn's after "Yes please." (still on the dock at 170; asked again he takes you), and
     * the crash's at its first page (already on the wreck at 180, the ship free). A crate's item dropped is taken
     * again, and a full inventory is told so at a crate.
     */
    @Test
    fun GameTestState.`dragon slayer ii the voyage's chats closed early and its crates again (stage set by hand)`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *VOYAGE_SCRIPTS) {
                voyageStart()
                talk(TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("Yes please."), closeAt = CloseAt.AfterPages(0))
                expectState(DragonSlayerII.TO_THE_FLEET)
                expectNear(DragonSlayerIIPlaythroughTest.TORFINN, radius = 2)
                expectShipFree()
                timedRun("the crates again, then the crash's chat closed") {
                    board()
                    takeCrates()
                    // Dropped, it is there to take again; with no room, the crate says so.
                    heldOp("hammer", "Drop")
                    expectNotCarrying("hammer")
                    server("every free slot filled") { player ->
                        val logs = cacheTypes.objs.values.first { it.internalName == "logs" }
                        for (slot in player.inv.indices) if (player.inv[slot] == null) player.inv[slot] = InvObj(logs, 1)
                        check(player.inv.freeSpace() == 0) { "slots still free: ${player.inv.freeSpace()}" }
                    }
                    locNearPlayer("ds2_viking_ship_hammers", op = "Take")
                    expectMessage("You don't have enough inventory space.")
                    expectNotCarrying("hammer")
                    heldOp("logs", "Drop")
                    locNearPlayer("ds2_viking_ship_hammers", op = "Take")
                    expectCarrying("hammer")
                    fourRounds(closeCrash = true)
                    expectState(Ds2Voyage.WRECKED)
                    expectNear(Ds2VoyageHooks.WRECK, radius = 0, walkable = true)
                }
                expectShipFree()
                expectNoLeftovers()
            }
        )
    }

    /** A logout at sea: ashore by Torfinn at 175, the ship free, and the next voyage a whole ship again. */
    @Test
    fun GameTestState.`dragon slayer ii a logout on the voyage starts it over (stage set by hand)`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *VOYAGE_SCRIPTS) {
                voyageStart()
                timedRun("the voyage starts over after a logout") {
                    board()
                    locNearPlayer("ds2_viking_ship_paste", op = "Take")
                    locNearPlayer("ds2_viking_ship_leak", op = "Fill")
                    expectMessage("You fill the leak.")
                    // Not relogHere: that puts the player back aboard afterwards.
                    relog()
                    expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                    expectState(Ds2Voyage.VOYAGE)
                    expectShipFree()
                    // The paste is still carried, so three free spaces are enough now.
                    board()
                    locNearPlayer("ds2_viking_ship_leak", op = "Fill")
                    expectMessage("You fill the leak.")
                }
            }
        )
    }

    /** A death at sea: respawned off the ship, still at 175, the ship free with nothing left of the trip. */
    @Test
    fun GameTestState.`dragon slayer ii a death on the voyage frees the ship (stage set by hand)`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *VOYAGE_SCRIPTS) {
                voyageStart()
                timedRun("a death at sea") {
                    board()
                    server("a hit nobody survives") { player -> player.queueHit(1, HitType.Typeless, FATAL) }
                    idle(DEATH_TICKS)
                    server("respawned off the ship") { player -> check(!Ds2VoyageHooks.onDeck(player.coords)) { "respawned on the deck at ${player.coords}" } }
                    expectState(Ds2Voyage.VOYAGE)
                    expectShipFree()
                    expectNoLeftovers()
                }
            }
        )
    }

    /**
     * The spec's `leave_hooks` is what frees the ship on a logout: with the voyage's hook taken away, a logout at sea
     * leaves it sailing and the player on its deck; put back, the next logout frees it.
     */
    @Test
    fun GameTestState.`dragon slayer ii without its leave hook a logout leaves the ship sailing (stage set by hand)`() {
        PlaythroughMode.strict = true
        var taken: QuestLeaveHooks.Entry? = null
        try {
            runPlaythrough(
                playthrough(DRAGON_SLAYER_II, *VOYAGE_SCRIPTS) {
                    voyageStart()
                    timedRun("a logout at sea with and without the leave hook") {
                        board()
                        server("the voyage's leave hook taken away") { _ ->
                            check(QuestLeaveHooks.registered(DRAGON_SLAYER_II).sorted() == listOf(CHECKPOINT, ENDING, ASHORE)) { "leave hooks ${QuestLeaveHooks.registered(DRAGON_SLAYER_II)}" }
                            taken = checkNotNull(QuestLeaveHooks.remove(DRAGON_SLAYER_II, ASHORE))
                        }
                        relog()
                        server("without it the ship still sails") { player ->
                            val voyage = checkNotNull(Ds2VoyageHooks.live) { "the voyage's hooks aren't bound" }
                            check(voyage.sailingNow && Ds2VoyageHooks.onDeck(player.coords)) { "freed without the leave hook: at ${player.coords}" }
                        }
                        server("the leave hook put back") { _ -> QuestLeaveHooks.register(checkNotNull(taken)) }
                        relog()
                        expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                        expectState(Ds2Voyage.VOYAGE)
                        expectShipFree()
                        expectNoLeftovers()
                    }
                }
            )
        } finally {
            taken?.let { if (ASHORE !in QuestLeaveHooks.registered(DRAGON_SLAYER_II)) QuestLeaveHooks.register(it) }
        }
    }

    /**
     * One sailing at a time: a second player is told it is busy while the first is aboard; once the first has gone by a
     * teleport, the ship is free for the second.
     */
    @Test
    fun GameTestState.`dragon slayer ii a second player is told the fleet is busy (stage set by hand)`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        var second: Player? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *VOYAGE_SCRIPTS) {
                voyageStart()
                timedRun("a second player at the docks") {
                    board()
                    server("a second player at Torfinn while the first sails") { _ ->
                        val other = checkNotNull(world).registerPlayer(DragonSlayerIIPlaythroughTest.TORFINN.translate(1, -1), uuid = OTHER_UUID)
                        second = other
                        val voyage = checkNotNull(Ds2VoyageHooks.live) { "the voyage's script isn't running" }
                        check(voyage.busyFor(other)) { "the second player could board while the first sails" }
                    }
                    // A round's damage under way, then a teleport off the deck: the ship is free at once the next
                    // time anyone asks, with nothing left of the first trip.
                    locNearPlayer("ds2_viking_ship_paste", op = "Take")
                    locNearPlayer("ds2_viking_ship_leak", op = "Fill")
                    standAt(DragonSlayerIIPlaythroughTest.TORFINN.translate(0, -1), teleport = true)
                    server("the first player gone by a teleport") { _ ->
                        val other = checkNotNull(second) { "no second player" }
                        val voyage = checkNotNull(Ds2VoyageHooks.live) { "the voyage's script isn't running" }
                        check(!voyage.busyFor(other)) { "the ship stayed busy after its sailor teleported off" }
                        check(!voyage.sailingNow) { "the ship wasn't freed" }
                    }
                    expectNoLeftovers()
                    // The first player, asking again, has a whole ship.
                    board()
                    locNearPlayer("ds2_viking_ship_leak", op = "Fill")
                    expectMessage("You fill the leak.")
                }
            }
        ) {
            world = this
        }
    }

    /**
     * Nobody holds the ship forever: a sailor idle on the deck for 5 minutes (no crate, no repair) is sent back to
     * Torfinn's dock, still at 175 and told why, once a second player asks; the ship is then the second player's.
     */
    @Test
    fun GameTestState.`dragon slayer ii an idle sailor gives up the ship to a second player (stage set by hand)`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *VOYAGE_SCRIPTS) {
                voyageStart()
                timedRun("an idle sailor and a second player") {
                    board()
                    locNearPlayer("ds2_viking_ship_paste", op = "Take")
                    idle(Ds2VoyageHooks.IDLE_TICKS)
                    server("a second player at Torfinn after 5 idle minutes") { player ->
                        val other = checkNotNull(world).registerPlayer(DragonSlayerIIPlaythroughTest.TORFINN.translate(1, -1), uuid = OTHER_UUID)
                        val voyage = checkNotNull(Ds2VoyageHooks.live) { "the voyage's script isn't running" }
                        check(!voyage.busyFor(other)) { "the ship stayed busy for a sailor idle 5 minutes" }
                        check(!voyage.sailingNow) { "the ship wasn't freed" }
                        check(!Ds2VoyageHooks.onDeck(player.coords)) { "the idle sailor is still on the deck at ${player.coords}" }
                        // Sent within this server step: the next tick's capture would drop it, so read it here.
                        val heard = checkNotNull(world).client.filterIsInstance<MessageGame>().map { it.message }
                        check(Ds2VoyageHooks.IDLE_SENT_ASHORE in heard) { "the idle sailor wasn't told: $heard" }
                    }
                    expectNear(Ds2Ungael.RELLEKKA, radius = 0)
                    expectState(Ds2Voyage.VOYAGE)
                    expectNoLeftovers()
                }
            }
        ) {
            world = this
        }
    }

    /**
     * Taking a crate restarts the idle clock: 400 ticks idle, a crate, 200 more (600 since boarding, 200 since the
     * crate), and a second player asking is still refused; the sailor stays aboard.
     */
    @Test
    fun GameTestState.`dragon slayer ii a crate restarts the idle clock (stage set by hand)`() {
        PlaythroughMode.strict = true
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *VOYAGE_SCRIPTS) {
                voyageStart()
                timedRun("a crate mid-idle and a second player") {
                    board()
                    idle(BEFORE_CRATE_TICKS)
                    locNearPlayer("ds2_viking_ship_paste", op = "Take")
                    expectCarrying("ds2_swamppaste")
                    idle(AFTER_CRATE_TICKS)
                    server("a second player at Torfinn 200 ticks after the crate") { player ->
                        val other = checkNotNull(world).registerPlayer(DragonSlayerIIPlaythroughTest.TORFINN.translate(1, -1), uuid = OTHER_UUID)
                        val voyage = checkNotNull(Ds2VoyageHooks.live) { "the voyage's script isn't running" }
                        check(voyage.busyFor(other)) { "the ship was given away 200 ticks after a crate" }
                        check(voyage.sailingNow) { "the ship was freed 200 ticks after a crate" }
                        check(Ds2VoyageHooks.onDeck(player.coords)) { "the sailor left the deck: ${player.coords}" }
                    }
                    expectState(Ds2Voyage.VOYAGE)
                }
            }
        ) {
            world = this
        }
    }

    /** An idle sailor with nobody waiting keeps the ship: 5 minutes on, it still sails and they are still aboard. */
    @Test
    fun GameTestState.`dragon slayer ii an idle sailor keeps the ship while nobody waits (stage set by hand)`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *VOYAGE_SCRIPTS) {
                voyageStart()
                timedRun("an idle sailor alone") {
                    board()
                    idle(Ds2VoyageHooks.IDLE_TICKS + ROUND_TICKS)
                    server("5 idle minutes and nobody asking") { player ->
                        val voyage = checkNotNull(Ds2VoyageHooks.live) { "the voyage's script isn't running" }
                        check(voyage.sailingNow) { "the ship was freed with nobody waiting" }
                        check(Ds2VoyageHooks.onDeck(player.coords)) { "the sailor left the deck: ${player.coords}" }
                    }
                    expectState(Ds2Voyage.VOYAGE)
                    // Still theirs to finish.
                    locNearPlayer("ds2_viking_ship_paste", op = "Take")
                    locNearPlayer("ds2_viking_ship_leak", op = "Fill")
                    expectMessage("You fill the leak.")
                }
            }
        )
    }

    /** Wiki: "you need 4 free inventory spaces". */
    @Test
    fun GameTestState.`dragon slayer ii no voyage without four free spaces (stage set by hand)`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *VOYAGE_SCRIPTS) {
                voyageStart()
                give("logs", FILL_INV)
                talk(TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("Yes please."))
                expectMessage("You need 4 free inventory spaces to join the fleet.")
                expectState(DragonSlayerII.TO_THE_FLEET)
                expectNear(DragonSlayerIIPlaythroughTest.TORFINN, radius = 2)
                expectShipFree()
            }
        )
    }

    /**
     * The ship is a real place: level 1 of square 26,86 is loaded; the map's crates (the kind without Take), both masts
     * and the three warriors are on their tiles; the tile you board on reaches each of them, and each tile damage is put
     * on, the way the game routes to a loc (its size, shape and angle, no fallback); and the deck doesn't lead off the
     * ship (open air counts as walkable, so a route off it would mean the level is wrong).
     */
    @Test
    fun GameTestState.`dragon slayer ii brundt's ship is on the map where the voyage puts you`() = runAdvancedGameTest { advanced ->
        val real = advanced.readOnly.collision
        val registry = advanced.readOnly.locRegistry
        val board = Ds2VoyageHooks.BOARD_AT
        check(real.isZoneAllocated(board.x, board.z, board.level)) { "no map at $board" }
        val routes = RouteFinding(real)
        fun walksTo(to: CoordGrid): Boolean {
            val route = routes.findRoute(level = board.level, srcX = board.x, srcZ = board.z, destX = to.x, destZ = to.z, moveNear = false)
            return route.success && !route.alternative
        }
        fun mapLoc(name: String, at: CoordGrid): LocInfo? {
            val type = cacheTypes.locs.values.first { it.internalName == name }
            return registry.findType(at, type.id)
        }
        // The map's loc on a tile, or what the voyage puts on an empty one (a 1x1 centrepiece facing east).
        fun reached(at: CoordGrid): Boolean {
            val here = registry.findAll(ZoneKey.from(at)).firstOrNull { it.coords == at && it.layer == CENTREPIECE_LAYER }
            val loc = here?.let { BoundLocInfo(it, checkNotNull(cacheTypes.locs[it.id])) }
            val route =
                routes.findRoute(
                    level = board.level, srcX = board.x, srcZ = board.z, destX = at.x, destZ = at.z,
                    destWidth = loc?.width ?: 1, destLength = loc?.length ?: 1,
                    locAngle = loc?.angleId ?: LocAngle.East.id, locShape = loc?.shapeId ?: LocShape.CentrepieceStraight.id,
                    blockAccessFlags = loc?.forceApproachFlags ?: 0, moveNear = false,
                )
            return route.success && !route.alternative
        }
        val crates = listOf("ds2_viking_ship_hammers_noop", "ds2_viking_ship_water_noop", "ds2_viking_ship_paste_noop", "ds2_viking_ship_potions_noop")
        for ((name, at) in crates.zip(Ds2VoyageHooks.CRATE_AT)) assertTrue(mapLoc(name, at) != null) { "no $name at $at" }
        val tiles = Ds2VoyageHooks.ROUND_TILES
        val parts =
            listOf(
                "ds2_viking_ship_mast" to tiles[1][0],
                "ds2_viking_ship_mast" to tiles[3][0],
                "ds2_viking_ship_soldier" to tiles[1][1],
                "ds2_viking_ship_soldier" to tiles[3][3],
                "ds2_viking_ship_soldier_m" to tiles[2][2],
            )
        for ((name, at) in parts) assertTrue(mapLoc(name, at) != null) { "no $name at $at" }
        for (tile in Ds2VoyageHooks.CRATE_AT + tiles.flatten()) {
            assertTrue(Ds2VoyageHooks.onDeck(tile)) { "$tile is off the ship's box" }
            assertTrue(reached(tile)) { "from $board the loc at $tile is not reached" }
        }
        assertFalse(walksTo(OFF_THE_SHIP)) { "$board leads off the ship to $OFF_THE_SHIP: it isn't on the deck" }
    }

    private fun PlaythroughBuilder.voyageStart() {
        // A logout or a login on the deck puts the player ashore by Torfinn.
        expectLoginRelocation(Ds2VoyageHooks.SHIP_X, Ds2VoyageHooks.SHIP_Z, Ds2Ungael.RELLEKKA, "a logout on Brundt's ship", level = Ds2VoyageHooks.SHIP_LEVEL)
        with(DragonSlayerIIPlaythroughTest) { requirements() }
        setVarbit("ds2", DragonSlayerII.TO_THE_FLEET)
        setVarbit("ds2_frem", Ds2Forge.DOOR_OPENED)
        standAt(DragonSlayerIIPlaythroughTest.TORFINN.translate(0, -1), teleport = true)
    }

    /** Nothing of a trip is left: no crew or dragon, and no damage on the deck. */
    private fun PlaythroughBuilder.expectNoLeftovers() {
        for (npc in VOYAGE_NPCS) expectNpc(npc, near = Ds2VoyageHooks.BOARD_AT, radius = SHIP_RADIUS, present = false)
        server("no damage left on the deck") { player ->
            val voyage = checkNotNull(Ds2VoyageHooks.live) { "the voyage's script isn't running" }
            check(!voyage.damageLeft()) { "damage left on Brundt's ship after the trip ended (player at ${player.coords})" }
        }
    }

    private fun PlaythroughBuilder.expectShipFree() {
        server("the ship is free") { _ ->
            val voyage = checkNotNull(Ds2VoyageHooks.live) { "the voyage's script isn't running" }
            check(!voyage.sailingNow) { "the ship still sails" }
        }
    }

    companion object {
        internal fun PlaythroughBuilder.board() {
            talk(TORFINN_NPC, at = DragonSlayerIIPlaythroughTest.TORFINN, options = listOf("Yes please."))
            expectState(Ds2Voyage.VOYAGE)
            expectNear(Ds2VoyageHooks.BOARD_AT, radius = 0, walkable = true)
        }

        internal fun PlaythroughBuilder.takeCrates() {
            locNearPlayer("ds2_viking_ship_hammers", op = "Take")
            expectCarrying("hammer")
            locNearPlayer("ds2_viking_ship_water", op = "Take")
            expectCarrying("ds2_water_container")
            locNearPlayer("ds2_viking_ship_paste", op = "Take")
            expectCarrying("ds2_swamppaste")
            locNearPlayer("ds2_viking_ship_potions", op = "Take")
            expectCarrying("ds2_potion")
        }

        /** The four rounds, each part put right with the Wiki's item; [closeCrash]: the crash's chat closed at once. */
        internal fun PlaythroughBuilder.fourRounds(closeCrash: Boolean) {
            locNearPlayer("ds2_viking_ship_leak", op = "Fill")
            locNearPlayer("ds2_viking_ship_fire", op = "Douse")
            idle(ROUND_TICKS)
            locNearPlayer("ds2_viking_ship_mast_broken", op = "Repair")
            locNearPlayer("ds2_viking_ship_soldier_hurt", op = "Heal")
            idle(ROUND_TICKS)
            restock()
            locNearPlayer("ds2_viking_ship_leak", op = "Fill")
            locNearPlayer("ds2_viking_ship_fire", op = "Douse")
            locNearPlayer("ds2_viking_ship_soldier_hurt_m", op = "Heal")
            idle(ROUND_TICKS)
            restock()
            locNearPlayer("ds2_viking_ship_mast_broken", op = "Repair")
            locNearPlayer("ds2_viking_ship_fire", op = "Douse")
            locNearPlayer("ds2_viking_ship_leak", op = "Fill")
            val last = Ds2VoyageHooks.ROUND_TILES.last().last()
            if (closeCrash) {
                locOp("ds2_viking_ship_soldier_hurt", "Heal", near = last, radius = 0, expectDialogue = true, closeAt = CloseAt.AfterPages(0))
            } else {
                locOp("ds2_viking_ship_soldier_hurt", "Heal", near = last, radius = 0)
            }
        }

        /** The paste and potions again, before a round that uses them (the crate gives one if they don't stack). */
        internal fun PlaythroughBuilder.restock() {
            locNearPlayer("ds2_viking_ship_paste", op = "Take")
            expectCarrying("ds2_swamppaste")
            locNearPlayer("ds2_viking_ship_potions", op = "Take")
            expectCarrying("ds2_potion")
        }

        val VOYAGE_SCRIPTS = DragonSlayerIIPlaythroughTest.UNGAEL_SCRIPTS + arrayOf(QuestLeaveHooksScript::class)
        /** The spec's leave hook for the voyage. */
        const val ASHORE = "voyage_ashore"
        /** The battle's leave hook (its checkpoints: the wreck at 180-184, the grand ship's deck at 185-199). */
        const val CHECKPOINT = "battle_checkpoint"
        /** Galvek's ending by Bob's grave at 205 (Ds2Finale). */
        const val ENDING = "battle_ending"
        /** Torfinn's form at the docks once Ungael's part is done. */
        const val TORFINN_NPC = "torfinn_collect_rellekka"
        /** A round's gap (2 ticks) and more. */
        const val ROUND_TICKS = 4
        const val BEFORE_CRATE_TICKS = 400
        const val AFTER_CRATE_TICKS = 200
        const val DEATH_TICKS = 12
        const val FATAL = 1000
        const val FILL_INV = 25
        const val SHIP_RADIUS = 16
        val VOYAGE_NPCS =
            listOf("ds2_fleet_brundt", "ds2_fleet_thorvald", "ds2_fleet_koschei", "ds2_green_dragon_flying", "ds2_blue_dragon_flying", "ds2_red_dragon_flying")
        const val OTHER_UUID = 778L
        /** Over the water off the starboard side, on the deck's level. */
        val OFF_THE_SHIP = CoordGrid(1712, 5536, Ds2VoyageHooks.SHIP_LEVEL)
        /** The loc layer of a centrepiece (crates, masts, warriors, damage). */
        const val CENTREPIECE_LAYER = 2
    }
}
