package org.rsmod.content.minigames.castlewars

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.commons.player.queueCombatRetaliate
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.script.onEvent
import org.rsmod.api.spells.events.CastleWarsBarrageEvent
import org.rsmod.api.spells.events.SpellHitEvent
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.factory.npcTypeFactory
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.minigames.castlewars.CastleWarsScript.Companion.GAME_TICKS
import org.rsmod.content.minigames.castlewars.CastleWarsScript.Companion.LOBBY
import org.rsmod.content.minigames.castlewars.CastleWarsScript.Companion.SARA_RESPAWN
import org.rsmod.content.minigames.castlewars.CastleWarsScript.Companion.SARA_WAITING
import org.rsmod.content.minigames.castlewars.CastleWarsScript.Companion.WAIT_TICKS
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Castle Wars, slice A (Wiki "Castle Wars"): the lobby portals, the waiting room, the 20-minute
 * solo game, safe death into the respawn room, tickets at the end, and leaving / relogging taking
 * the cloak back and putting the player in the lobby.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CastleWarsTest {
    @Test
    fun `the ticket table is the Wiki's non-Castle-Wars-world one`() {
        assertEquals(3, CastleWarsScript.tickets(1, 0))
        assertEquals(2, CastleWarsScript.tickets(2, 1))
        assertEquals(1, CastleWarsScript.tickets(0, 1))
        assertEquals(1, CastleWarsScript.tickets(1, 2))
        assertEquals(1, CastleWarsScript.tickets(0, 0))
        assertEquals(2, CastleWarsScript.tickets(1, 1))
    }

    @Test
    fun GameTestState.`the Saradomin portal leads to the waiting room wearing the team cloak`() =
        runGameTest(CastleWarsScript::class) {
            joinSaradomin()
            assertEquals(SARA_WAITING, player.coords)
            assertEquals(cloak().id, player.worn[Wearpos.Back.slot]?.id)
        }

    @Test
    fun GameTestState.`capes and food stay out of the arena`() =
        runGameTest(CastleWarsScript::class) {
            setUpLobby()
            val cape = firstObjType { it.internalName == "red_cape" }
            player.worn[Wearpos.Back.slot] = InvObj(cape)
            opPortal()
            assertEquals(PORTAL_STAND, player.coords) { "entered wearing a cape" }

            player.worn[Wearpos.Back.slot] = null
            val shark = firstObjType { it.internalName == "shark" }
            player.inv[0] = InvObj(shark)
            opPortal()
            assertEquals(PORTAL_STAND, player.coords) { "entered with food" }
        }

    @Test
    fun GameTestState.`the game starts in the respawn room and pays tickets at the end`() =
        runGameTest(CastleWarsScript::class) {
            joinSaradomin()
            allocZoneCollision(SARA_RESPAWN)
            advance(ticks = WAIT_TICKS + 1)
            assertEquals(SARA_RESPAWN, player.coords)

            advance(ticks = GAME_TICKS + 2)
            assertEquals(LOBBY, player.coords)
            assertNull(player.worn[Wearpos.Back.slot]) { "cloak kept after the game" }
            // A 0-0 draw: 1 ticket at 1x.
            assertEquals(1, player.inv.count(ticket()))
        }

    @Test
    fun GameTestState.`dying in the game keeps the items and respawns in the respawn room`() =
        runGameTest(CastleWarsScript::class, PlayerHitScript::class, PlayerDeathScript::class) {
            joinSaradomin()
            allocZoneCollision(SARA_RESPAWN)
            advance(ticks = WAIT_TICKS + 1)
            val rune = firstObjType { it.internalName == "rune_platebody" }
            player.inv[0] = InvObj(rune)

            // Out on the arena's ground floor, away from the respawn room.
            allocZoneCollision(ARENA)
            player.placeAt(ARENA)
            val npc = spawnNpc(ARENA.translate(1, 0), enemy)
            player.setCurrentLevel(stats.hitpoints, 5)
            player.queueCombatRetaliate(npc, delay = 1)
            player.queueHit(npc, delay = 1, HitType.Typeless, damage = 5)
            advanceUntil({ player.hitpoints == 0 }, timeoutTicks = 5) { "the hit didn't kill" }
            advanceUntil({ player.hitpoints > 0 }, timeoutTicks = 20) { "never respawned" }
            assertEquals(SARA_RESPAWN.level, player.coords.level) {
                "respawned at ${player.coords}"
            }
            assertTrue(player.coords.chebyshevDistance(SARA_RESPAWN) <= 2) {
                "respawned at ${player.coords}"
            }
            assertEquals(1, player.inv.count(rune)) { "lost items on death" }
            assertEquals(cloak().id, player.worn[Wearpos.Back.slot]?.id)
        }

    @Test
    fun GameTestState.`logging out mid-game ends it in the lobby without the cloak`() =
        runGameTest(CastleWarsScript::class) {
            joinSaradomin()
            val back = relog()
            assertEquals(LOBBY, back.coords)
            assertNull(back.worn[Wearpos.Back.slot])
        }

    @Test
    fun GameTestState.`a crash-login inside the arena lands in the lobby`() =
        runGameTest(CastleWarsScript::class) {
            allocZoneCollision(LOBBY)
            player.placeAt(SARA_RESPAWN)
            player.worn[Wearpos.Back.slot] = InvObj(cloak())
            eventBus.publish(SessionStateEvent.Login(player))
            advance(ticks = 1)
            assertEquals(LOBBY, player.coords)
            assertNull(player.worn[Wearpos.Back.slot])
        }

    @Test
    fun GameTestState.`taking the Zamorak standard home scores and pays a shut-out win`() =
        runGameTest(CastleWarsScript::class) {
            startSaradominGame()
            val sword = firstObjType { it.internalName == "rune_sword" }
            player.worn[Wearpos.RightHand.slot] = InvObj(sword)

            allocZoneCollision(ZAM_STANDARD)
            player.placeAt(ZAM_STANDARD.translate(1, 0))
            advance(ticks = 1)
            player.opLoc1(placeMapLoc(ZAM_STANDARD, locType("castlewars_zamorak_banner+stand")))
            advance(ticks = 3)
            val banner = firstObjType { it.internalName == "castlewars_zamorak_banner" }
            assertEquals(banner.id, player.worn[Wearpos.RightHand.slot]?.id) { "no banner" }
            assertEquals(1, player.inv.count(sword)) { "the sword didn't go to the pack" }

            allocZoneCollision(SARA_STANDARD)
            player.placeAt(SARA_STANDARD.translate(-1, 0))
            advance(ticks = 1)
            player.opLoc1(placeMapLoc(SARA_STANDARD, locType("castlewars_saradomin_banner+stand")))
            advance(ticks = 3)
            assertNull(player.worn[Wearpos.RightHand.slot]) { "banner kept after scoring" }

            player.placeAt(SARA_RESPAWN)
            advance(ticks = GAME_TICKS)
            // 1-0: a shut-out win, 3 tickets at 1x.
            assertEquals(3, player.inv.count(ticket()))
        }

    @Test
    fun GameTestState.`an Ice Barrage on an opponent fires the Castle Wars barrage event`() =
        runGameTest(CastleWarsScript::class, BarrageRecorder::class) {
            BarrageRecorder.seen.clear()
            startSaradominGame()
            val spot = CastleWarsScript.Team.Zamorak.guardSpotsForTest().first()
            val opponent =
                npcRepo.findAll(org.rsmod.map.zone.ZoneKey.from(spot), 1).first {
                    it.type.internalName == "zamorak_mage"
                }
            val barrage = firstObjType { it.internalName == "94_ice_barrage" }
            val blast = firstObjType { it.internalName == "59_fire_blast" }
            eventBus.publish(SpellHitEvent(player, opponent, blast))
            assertEquals(0, BarrageRecorder.seen.size) { "a fire blast counted" }
            eventBus.publish(SpellHitEvent(player, opponent, barrage))
            assertEquals(1, BarrageRecorder.seen.size)
        }

    @Test
    fun GameTestState.`bandages come from the table and stay in the game`() =
        runGameTest(CastleWarsScript::class) {
            startSaradominGame()
            val table = CoordGrid(2423, 3078, 1)
            allocZoneCollision(table)
            player.placeAt(table.translate(0, -1))
            advance(ticks = 1)
            player.opLoc2(placeMapLoc(table, locType("castlewars_table_bandages_saradomin")))
            advance(ticks = 3)
            val bandages = firstObjType { it.internalName == "castlewars_bandages" }
            assertEquals(5, player.inv.count(bandages))

            player.setBaseLevel(stats.hitpoints, 50)
            player.setCurrentLevel(stats.hitpoints, 20)
            val slot = player.inv.indexOfFirst { it?.id == bandages.id }
            player.withProtectedAccess { opHeld1(slot) }
            advance(ticks = 2)
            assertEquals(25, player.hitpoints)
            assertEquals(4, player.inv.count(bandages))

            val back = relog()
            assertEquals(0, back.inv.count(bandages)) { "game supplies left the game" }
        }

    class BarrageRecorder : PluginScript() {
        override fun ScriptContext.startup() {
            onEvent<CastleWarsBarrageEvent> { seen += this }
        }

        companion object {
            val seen = ArrayList<CastleWarsBarrageEvent>()
        }
    }

    private fun GameTestScope.startSaradominGame() {
        joinSaradomin()
        allocZoneCollision(SARA_RESPAWN)
        for (spot in CastleWarsScript.Team.Zamorak.guardSpotsForTest()) allocZoneCollision(spot)
        advance(ticks = WAIT_TICKS + 1)
        assertEquals(SARA_RESPAWN, player.coords)
    }

    private fun GameTestScope.locType(name: String) =
        findLocTypes { it.internalName == name }.first()

    private fun GameTestScope.cloak(): UnpackedObjType = firstObjType {
        it.internalName == "castlewars_cloak_saradomin"
    }

    private fun GameTestScope.ticket(): UnpackedObjType = firstObjType {
        it.internalName == "castlewars_ticket"
    }

    private fun GameTestScope.setUpLobby() {
        player.clearInv()
        allocZoneCollision(PORTAL)
        allocZoneCollision(LOBBY)
        allocZoneCollision(SARA_WAITING)
        player.teleport(PORTAL_STAND)
        advance(ticks = 1)
    }

    private fun GameTestScope.opPortal() {
        val type = findLocTypes { it.internalName == "castlewars_saradomin_tele" }.first()
        val portal = placeMapLoc(PORTAL, type)
        player.opLoc1(portal)
        advance(ticks = 5)
    }

    private fun GameTestScope.joinSaradomin() {
        setUpLobby()
        opPortal()
        assertEquals(SARA_WAITING, player.coords) { "the portal didn't take the player in" }
    }

    private companion object {
        /** castlewars_saradomin_tele, the cache map's placement. */
        val PORTAL = CoordGrid(2436, 3096, 0)
        val PORTAL_STAND = CoordGrid(2438, 3096, 0)
        /** The open field between the castles. */
        val ARENA = CoordGrid(2400, 3104, 0)
        val SARA_STANDARD = CoordGrid(2429, 3074, 3)
        val ZAM_STANDARD = CoordGrid(2370, 3133, 3)

        fun CastleWarsScript.Team.guardSpotsForTest(): List<CoordGrid> =
            with(CastleWarsScript.Companion) { guardSpots() }

        val enemy =
            npcTypeFactory.create {
                name = "Zamorak warrior"
                op[1] = "Attack"
                size = 1
                hitpoints = 7
                defaultMode = NpcMode.None
            }
    }
}
