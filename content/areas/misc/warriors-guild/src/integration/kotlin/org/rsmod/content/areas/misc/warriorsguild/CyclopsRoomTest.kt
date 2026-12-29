package org.rsmod.content.areas.misc.warriorsguild

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.invs
import org.rsmod.api.config.refs.varps
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.player.events.interact.HeldEquipEvents
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.areas.misc.warriorsguild.CyclopsRoom.Room
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.inv.InvTypeList
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid

/**
 * The cyclops rooms' rules (rsmod-backlog#1455 part B), in the real rooms on the real map: the
 * defender order, the tokens, the Attack cape, a relog inside, the basement's dragon defender, melee
 * only, and what is saved. Drop rolls are pinned (`random.next`): 1 is a defender, 2 is none. A kill
 * is published straight to the event bus, so no combat roll comes in between.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CyclopsRoomTest {
    class Deps @Inject constructor(val invTypes: InvTypeList)

    // --- defender order ---

    @Test
    fun GameTestState.`with a bronze defender only iron drops and it stays iron until the next entry`() =
        roomTest { _ ->
            player.inv[1] = InvObj(Defenders.obj(BRONZE))
            enterTop(tokens = 100)
            val cyclops = cyclops(WarriorsGuildNpcs.cyclopes[0], TOP_SPOT)
            assertEquals(listOf(Defenders.obj(IRON).id), kill(cyclops, roll = 1), "with bronze")
            assertEquals(emptyList<Int>(), kill(cyclops, roll = 2), "a missed roll")
            // Iron in the pack now, still the same visit: iron again, never steel.
            player.inv[2] = InvObj(Defenders.obj(IRON))
            assertEquals(listOf(Defenders.obj(IRON).id), kill(cyclops, roll = 1), "with iron, same visit")
            // Out and back in: steel.
            leaveTop()
            enterTop(tokens = 100)
            assertEquals(listOf(Defenders.obj(STEEL).id), kill(cyclops, roll = 1), "after re-entering")
        }

    @Test
    fun GameTestState.`a banked defender counts at the door`() =
        roomTest { deps ->
            val bank = player.invMap.getOrPut(deps.invTypes[invs.bank])
            bank[0] = InvObj(Defenders.obj(MITHRIL))
            enterTop(tokens = 100)
            val cyclops = cyclops(WarriorsGuildNpcs.cyclopes[1], TOP_SPOT)
            assertEquals(listOf(Defenders.obj(ADAMANT).id), kill(cyclops, roll = 1))
            assertEquals(MITHRIL, player.vars[WarriorsGuildVarBits.defenderEarned])
        }

    @Test
    fun GameTestState.`an old dragon defender alone lets the top floor drop rune, never dragon`() =
        roomTest { _ ->
            player.inv[1] = InvObj(Defenders.obj(Defenders.DRAGON))
            enterTop(tokens = 100)
            val cyclops = cyclops(WarriorsGuildNpcs.cyclopes[0], TOP_SPOT)
            assertEquals(listOf(Defenders.obj(Defenders.RUNE).id), kill(cyclops, roll = 1))
            assertEquals(Defenders.DRAGON, player.vars[WarriorsGuildVarBits.defenderEarned])
        }

    @Test
    fun GameTestState.`no defenders at all starts at bronze`() =
        roomTest { _ ->
            enterTop(tokens = 100)
            val cyclops = cyclops(WarriorsGuildNpcs.cyclopes[0], TOP_SPOT)
            assertEquals(listOf(Defenders.obj(BRONZE).id), kill(cyclops, roll = 1))
        }

    @Test
    fun GameTestState.`a defender got inside does not raise the tier through a relog`() =
        roomTest { _ ->
            player.inv[1] = InvObj(Defenders.obj(BRONZE))
            enterTop(tokens = 100)
            player.inv[2] = InvObj(Defenders.obj(IRON))
            relog()
            advance(ticks = 2)
            player.ifClose()
            assertTrue(Room.Top.contains(player.coords)) { "put out with tokens to pay" }
            val cyclops = cyclops(WarriorsGuildNpcs.cyclopes[0], TOP_SPOT)
            assertEquals(listOf(Defenders.obj(IRON).id), kill(cyclops, roll = 1), "the relog raised the tier")
        }

    @Test
    fun GameTestState.`a locked or ornamented defender counts as its metal`() =
        roomTest { _ ->
            player.inv[1] = InvObj(objTypes.values.first { it.internalName == "mithril_parryingdagger_trouver" })
            enterTop(tokens = 100)
            val cyclops = cyclops(WarriorsGuildNpcs.cyclopes[0], TOP_SPOT)
            assertEquals(listOf(Defenders.obj(ADAMANT).id), kill(cyclops, roll = 1))
            assertEquals(Defenders.RUNE, Defenders.tierOf(objTypes.values.first { it.internalName == "rune_parryingdagger_t" }.id))
            assertEquals(Defenders.DRAGON, Defenders.tierOf(objTypes.values.first { it.internalName == "infernal_defender" }.id))
            assertEquals(Defenders.NONE, Defenders.tierOf(objTypes.values.first { it.internalName == "rune_parryingdagger_broken" }.id))
        }

    // --- tokens ---

    @Test
    fun GameTestState.`10 tokens on entry and 10 every minute`() =
        roomTest { _ ->
            enterTop(tokens = 120)
            assertEquals(110, tokens())
            advance(ticks = CyclopsRoom.MINUTE_TICKS)
            assertEquals(100, tokens())
            assertTrue(Room.Top.contains(player.coords))
        }

    @Test
    fun GameTestState.`out of tokens a minute's warning, then out`() =
        roomTest { _ ->
            enterTop(tokens = 100)
            player.inv[0] = InvObj(WarriorsGuildObjs.tokens, 5)
            advance(ticks = CyclopsRoom.MINUTE_TICKS)
            player.ifClose()
            assertTrue(Room.Top.contains(player.coords)) { "moved out with no minute's warning" }
            assertEquals(5, tokens(), "fewer than 10 tokens were taken")
            advance(ticks = CyclopsRoom.MINUTE_TICKS + 2)
            assertEquals(Room.Top.exit, player.coords)
        }

    @Test
    fun GameTestState.`the Attack cape goes in free and stays free`() =
        roomTest { _ ->
            player.worn[Wearpos.Back.slot] = InvObj(WarriorsGuildObjs.freeCapes[0])
            enterTop(tokens = 0)
            advance(ticks = CyclopsRoom.MINUTE_TICKS * 2)
            assertTrue(Room.Top.contains(player.coords))
            assertEquals(0, tokens())
        }

    @Test
    fun GameTestState.`taking the cape off in a fight moves the player out only once out of combat`() =
        roomTest { _ ->
            val cape = WarriorsGuildObjs.freeCapes[0]
            player.worn[Wearpos.Back.slot] = InvObj(cape)
            enterTop(tokens = 0)
            VarPlayerIntMapSetter.set(player, varps.lastcombat, mapClock.cycle)
            player.worn[Wearpos.Back.slot] = null
            eventBus.publish(HeldEquipEvents.WearposChange(player, Wearpos.Back, objTypes[cape]))
            advance(ticks = 2)
            assertTrue(Room.Top.contains(player.coords)) { "moved out mid-fight" }
            advanceUntil({ player.coords == Room.Top.exit }, timeoutTicks = constants.combat_activecombat_delay + 4) {
                "not moved out once out of combat"
            }
        }

    @Test
    fun GameTestState.`the cape back on before the fight ends keeps the player in`() =
        roomTest { _ ->
            val cape = WarriorsGuildObjs.freeCapes[0]
            player.worn[Wearpos.Back.slot] = InvObj(cape)
            enterTop(tokens = 0)
            VarPlayerIntMapSetter.set(player, varps.lastcombat, mapClock.cycle)
            player.worn[Wearpos.Back.slot] = null
            eventBus.publish(HeldEquipEvents.WearposChange(player, Wearpos.Back, objTypes[cape]))
            advance(ticks = 2)
            player.worn[Wearpos.Back.slot] = InvObj(cape)
            eventBus.publish(HeldEquipEvents.WearposChange(player, Wearpos.Back, objTypes[cape]))
            advance(ticks = constants.combat_activecombat_delay + 4)
            assertTrue(Room.Top.contains(player.coords)) { "moved out with the cape back on" }
        }

    @Test
    fun GameTestState.`a login in the basement without Lorelai's unlock puts the player out, no charge`() =
        roomTest { _ ->
            player.inv[0] = InvObj(WarriorsGuildObjs.tokens, 100)
            player.placeAt(BASEMENT_SPOT)
            relog()
            advanceUntil({ player.coords == Room.Basement.exit }, timeoutTicks = 4) { "stayed in without the unlock" }
            assertEquals(100, tokens())
        }

    @Test
    fun GameTestState.`a relog inside pays the minute or puts the player out`() =
        roomTest { _ ->
            enterTop(tokens = 100)
            relog()
            advance(ticks = 2)
            assertTrue(Room.Top.contains(player.coords)) { "put out with tokens to pay" }
            assertEquals(80, tokens(), "the minute wasn't paid at login")
            player.ifClose()
            player.inv[0] = null
            relog()
            advanceUntil({ player.coords == Room.Top.exit }, timeoutTicks = 4) { "stayed in with no tokens" }
        }

    // --- the basement ---

    @Test
    fun GameTestState.`the basement drops dragon only after Lorelai has seen a rune defender`() =
        roomTest { _ ->
            val door = realDoor(BASEMENT_DOOR, WarriorsGuildLocs.basement_door)
            player.inv[0] = InvObj(WarriorsGuildObjs.tokens, 100)
            player.placeAt(BASEMENT_DOOR)
            player.opLoc1(door)
            advance(ticks = 6)
            player.ifClose()
            assertEquals(BASEMENT_DOOR, player.coords, "in without a rune defender")
            player.inv[1] = InvObj(Defenders.obj(Defenders.RUNE))
            player.opLoc1(door)
            advanceUntil({ Room.Basement.contains(player.coords) }, timeoutTicks = 10) { "not let in with rune" }
            player.ifClose()
            assertEquals(1, player.vars[WarriorsGuildVarBits.basementAccess])
            assertEquals(90, tokens())
            val cyclops = cyclops(WarriorsGuildNpcs.basementCyclopes[0], BASEMENT_SPOT)
            assertEquals(listOf(Defenders.obj(Defenders.DRAGON).id), kill(cyclops, roll = 1))
            // 1/100 there: a roll of 2 is none.
            assertEquals(emptyList<Int>(), kill(cyclops, roll = 2))
        }

    // --- nobody is locked in: the real doors, no tokens ---

    @Test
    fun GameTestState.`the top floor door lets a player out with no tokens, and refuses one going in`() =
        roomTest { _ ->
            val door = realDoor(TOP_DOOR, WarriorsGuildLocs.door_l)
            // Inside on the door's own tile, nothing carried.
            player.placeAt(TOP_DOOR)
            player.opLoc1(door)
            advanceUntil({ player.coords == Room.Top.exit }, timeoutTicks = 10) { "locked in at ${player.coords}" }
            // Outside with none: refused, still outside (not let in, not stuck).
            player.ifClose()
            player.opLoc1(door)
            advance(ticks = 6)
            player.ifClose()
            assertEquals(Room.Top.exit, player.coords, "let in with no tokens")
        }

    @Test
    fun GameTestState.`the top floor door lets a player out with no tokens after a logout inside`() =
        roomTest { _ ->
            enterTop(tokens = 100)
            relog()
            advance(ticks = 2)
            player.ifClose()
            assertTrue(Room.Top.contains(player.coords)) { "put out with tokens to pay" }
            player.inv[0] = null
            player.opLoc1(realDoor(TOP_DOOR, WarriorsGuildLocs.door_l))
            advanceUntil({ player.coords == Room.Top.exit }, timeoutTicks = 10) { "locked in at ${player.coords}" }
        }

    @Test
    fun GameTestState.`Lorelai's door lets a player out with no tokens, and refuses one going in`() =
        roomTest { _ ->
            VarPlayerIntMapSetter.set(player, WarriorsGuildVarBits.basementAccess, 1)
            val door = realDoor(BASEMENT_DOOR, WarriorsGuildLocs.basement_door)
            // Inside, east of her door's wall, nothing carried.
            player.placeAt(BASEMENT_DOOR.translateX(1))
            player.opLoc1(door)
            advanceUntil({ player.coords == Room.Basement.exit }, timeoutTicks = 10) { "locked in at ${player.coords}" }
            player.ifClose()
            player.opLoc1(door)
            advance(ticks = 6)
            player.ifClose()
            assertEquals(Room.Basement.exit, player.coords, "let in with no tokens")
        }

    @Test
    fun GameTestState.`Lorelai's door lets a player out with no tokens after a logout inside`() =
        roomTest { _ ->
            VarPlayerIntMapSetter.set(player, WarriorsGuildVarBits.basementAccess, 1)
            val door = realDoor(BASEMENT_DOOR, WarriorsGuildLocs.basement_door)
            player.inv[0] = InvObj(WarriorsGuildObjs.tokens, 100)
            player.placeAt(BASEMENT_DOOR)
            player.opLoc1(door)
            advanceUntil({ Room.Basement.contains(player.coords) }, timeoutTicks = 10) { "not let in" }
            player.ifClose()
            relog()
            advance(ticks = 2)
            player.ifClose()
            assertTrue(Room.Basement.contains(player.coords)) { "put out with tokens to pay" }
            player.inv[0] = null
            player.opLoc1(realDoor(BASEMENT_DOOR, WarriorsGuildLocs.basement_door))
            advanceUntil({ player.coords == Room.Basement.exit }, timeoutTicks = 10) { "locked in at ${player.coords}" }
        }

    // --- melee only ---

    @Test
    fun GameTestState.`ranged and magic hits do nothing to a cyclops, melee does`() =
        roomTest { _ ->
            // In through the real door and paid, as a player who fights there (r3: from outside the room the melee
            // hit didn't land either).
            enterTop(tokens = 100)
            val cyclops = cyclops(WarriorsGuildNpcs.cyclopes[0], TOP_SPOT)
            val hp = cyclops.hitpoints
            cyclops.queueHit(player, 1, HitType.Ranged, 10)
            cyclops.queueHit(player, 1, HitType.Magic, 10)
            advance(ticks = 3)
            assertEquals(hp, cyclops.hitpoints, "a ranged or magic hit landed")
            val afterOthers = cyclops.hitpoints
            cyclops.queueHit(player, 1, HitType.Melee, 10)
            val queued = cyclops.queueList.toString()
            advance(ticks = 3)
            println("Cyclops hits: start $hp, after ranged+magic $afterOthers, after melee ${cyclops.hitpoints}, " +
                "assigned ${cyclops.isSlotAssigned}, at ${cyclops.coords}, player at ${player.coords}, " +
                "queued after the melee hit $queued, now ${cyclops.queueList}, mode ${cyclops.mode}")
            assertEquals(hp - 10, cyclops.hitpoints, "the melee hit didn't land (the check proves nothing)")
        }

    // --- saved ---

    @Test
    fun GameTestState.`basement access and the earned tier survive a relog`() =
        roomTest { _ ->
            player.inv[1] = InvObj(Defenders.obj(STEEL))
            enterTop(tokens = 100)
            leaveTop()
            VarPlayerIntMapSetter.set(player, WarriorsGuildVarBits.basementAccess, 1)
            relog()
            assertEquals(STEEL, player.vars[WarriorsGuildVarBits.defenderEarned])
            assertEquals(1, player.vars[WarriorsGuildVarBits.basementAccess])
        }

    // --- helpers ---

    private fun GameTestScope.enterTop(tokens: Int) {
        if (tokens > 0) player.inv[0] = InvObj(WarriorsGuildObjs.tokens, tokens)
        player.placeAt(Room.Top.exit)
        player.opLoc1(realDoor(TOP_DOOR, WarriorsGuildLocs.door_l))
        advanceUntil({ Room.Top.contains(player.coords) }, timeoutTicks = 10) { "not let in at ${player.coords}" }
        // Kamfreena's words come after the step in; a test doesn't read them.
        player.ifClose()
        advance(ticks = 1)
    }

    private fun GameTestScope.leaveTop() {
        player.opLoc1(realDoor(TOP_DOOR, WarriorsGuildLocs.door_l))
        advanceUntil({ player.coords == Room.Top.exit }, timeoutTicks = 10) { "not let out" }
    }

    /**
     * The door as the cache map places it. A test world has the map's collision but none of its locs
     * (GameTestScope's own LocRegistry), so the door is placed on its tile with the cache's shape and angle
     * (24306 at 2847,3540,2, angle 0 West; 10043 at 2911,9968,0, angle 2 East), once per world.
     */
    private fun GameTestScope.realDoor(coords: CoordGrid, type: LocType): BoundLocInfo {
        findLoc(coords, type)?.let { return BoundLocInfo(it, locTypes[type]) }
        val angle = if (coords == BASEMENT_DOOR) LocAngle.East else LocAngle.West
        return placeMapLoc(coords, type, LocShape.WallStraight, angle)
    }

    /** Observed, so the world processes it (its hits land), as AnimationRoomTest's armour. */
    private fun GameTestScope.cyclops(type: NpcType, at: CoordGrid): Npc =
        spawnNpc(at, npcTypes[type]) { mode = NpcMode.None }.also { it.infoProtocol = ObservedNpcInfo }

    /** Publishes [npc]'s death by [player] with the drop roll pinned to [roll]; the defenders that fell. */
    private fun GameTestScope.kill(npc: Npc, roll: Int): List<Int> {
        val before = defendersAt(npc.coords)
        random.next = roll
        eventBus.publish(NpcKilledEvent(npc, player))
        return defendersAt(npc.coords).drop(before.size)
    }

    private fun GameTestScope.defendersAt(coords: CoordGrid): List<Int> =
        objRepo.findAll(coords).map { it.type }.filter { Defenders.tierOf(it) != Defenders.NONE }.toList()

    private fun GameTestScope.tokens(): Int = player.inv.count(WarriorsGuildObjs.tokens)

    private fun GameTestState.roomTest(body: GameTestScope.(Deps) -> Unit) =
        runInjectedGameTest(Deps::class, null, CyclopsRoom::class, NpcHitScript::class) { deps ->
            player.clearInv()
            advance(ticks = 2)
            body(deps)
        }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private companion object {
        const val BRONZE = 1
        const val IRON = 2
        const val STEEL = 3
        const val MITHRIL = 5
        const val ADAMANT = 6

        /** The cache map's doors (the part B paper): top floor wall on the west edge, Lorelai's on the east. */
        val TOP_DOOR = CoordGrid(2847, 3540, 2)
        val BASEMENT_DOOR = CoordGrid(2911, 9968, 0)

        /** Open floor in each room. */
        val TOP_SPOT = CoordGrid(2852, 3546, 2)
        val BASEMENT_SPOT = CoordGrid(2920, 9962, 0)
    }
}
