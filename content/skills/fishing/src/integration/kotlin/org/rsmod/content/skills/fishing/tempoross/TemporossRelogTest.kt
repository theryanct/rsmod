package org.rsmod.content.skills.fishing.tempoross

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.player.SessionStateEvent
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.varp.VarpLifetime
import org.rsmod.map.CoordGrid

/**
 * Tempoross relog safety (relog() saves through the production pipelines and reloads): reward
 * permits and the kill count survive a logout; logging out mid-game drops the game and puts the
 * player back on the Unkah dock (no stranding in the instance). Harpoonfish never leave the cove:
 * they are removed on logout, a teleport out, and a crash-login from a mid-game save.
 */
class TemporossRelogTest {
    @Test
    fun GameTestState.`permits and kill count survive a relog`() =
        runGameTest(Tempoross::class) {
            val permits = cacheTypes.varps.getValue(PERMITS)
            val kills = cacheTypes.varps.getValue(KILLS)
            for (varp in listOf(permits, kills)) {
                assertTrue(varp.scope == VarpLifetime.Perm) { "varp ${varp.id} (${varp.internalName}) is ${varp.scope}" }
            }
            val mirror = cacheTypes.varbits.getValue(REWARD_PERMITS)
            assertTrue(cacheTypes.varps.getValue(mirror.varpId).scope == VarpLifetime.Perm) {
                "tempoross_rewardpermits base varp is not Perm"
            }
            player.setVarp(permits, 37)
            player.setVarp(kills, 12)
            player.setVarBit(mirror, 37)

            relog()
            assertEquals(37, player.vars[permits])
            assertEquals(12, player.vars[kills])
            assertEquals(37, player.vars[mirror])
        }

    @Test
    fun GameTestState.`logging out mid-game puts the player back on the Unkah dock without harpoonfish`() =
        runGameTest(Tempoross::class) {
            startGame()
            giveFish()
            assertEquals(1, player.vars[cacheTypes.varps.getValue(IN_GAME)])

            relog()
            assertEquals(UNKAH_DOCK, player.coords)
            assertEquals(0, player.vars[cacheTypes.varbits.getValue(TETHERED)])
            assertEquals(0, player.vars[cacheTypes.varps.getValue(IN_GAME)])
            assertNoFish()
            advance(ticks = 2)
            assertEquals(UNKAH_DOCK, player.coords)
        }

    @Test
    fun GameTestState.`teleporting out of the cove ends the game and takes the harpoonfish`() =
        runGameTest(Tempoross::class) {
            startGame()
            giveFish()
            allocZoneCollision(AL_KHARID)
            player.telejump(AL_KHARID)
            advanceUntil({ raw().let { player.inv.count(it) } == 0 }, timeoutTicks = 20) {
                "harpoonfish still held 20 ticks after teleporting out: ${player.inv.objs.filterNotNull()}"
            }
            assertNoFish()
            assertEquals(0, player.vars[cacheTypes.varps.getValue(IN_GAME)])
        }

    /** rsmod-backlog#1284: the trip back to the dock must not cut the player's death short. */
    @Test
    fun GameTestState.`dying as the game ends is a whole death`() =
        runGameTest(Tempoross::class, PlayerHitScript::class, PlayerDeathScript::class) {
            dieJustBeforeTheBoat()
            advance(ticks = 20)
            assertEquals(99, player.hitpoints)
            assertTrue(player.coords.chebyshevDistance(LUMBRIDGE) <= 2) { "at ${player.coords}" }
            assertNoFish()
            assertEquals(0, player.vars[cacheTypes.varps.getValue(IN_GAME)])
        }

    @Test
    fun GameTestState.`a crash-login from a mid-game save lands on the Unkah dock`() =
        runGameTest(Tempoross::class) {
            // What an autosave taken mid-game leaves after a crash: instance coords whose region is
            // gone, the in-game marker set, harpoonfish held, and no game in memory.
            val stale = CoordGrid(RegionRegistry.START_COORD_X + 100, 3000, 0)
            allocZoneCollision(stale)
            allocZoneCollision(UNKAH_DOCK)
            player.placeAt(stale)
            player.setVarp(cacheTypes.varps.getValue(IN_GAME), 1)
            giveFish()

            eventBus.publish(SessionStateEvent.Login(player))
            advance(ticks = 1)
            assertEquals(UNKAH_DOCK, player.coords)
            assertEquals(0, player.vars[cacheTypes.varps.getValue(IN_GAME)])
            assertNoFish()
        }

    @Test
    fun GameTestState.`tempoross in-game marker is a Perm varp`() =
        runGameTest {
            val varp = cacheTypes.varps.getValue(IN_GAME)
            assertTrue(varp.scope == VarpLifetime.Perm) { "varp ${varp.id} (${varp.internalName}) is ${varp.scope}" }
        }

    @Test
    fun GameTestState.`logging out while dying as the game ends saves a whole player outside the cove`() =
        runGameTest(Tempoross::class, PlayerHitScript::class, PlayerDeathScript::class) {
            dieJustBeforeTheBoat()
            val leaving = player
            // Every tick: a press within 16 ticks of a hit is refused, not remembered.
            advanceUntil({ leaving.loggingOut.also { if (!it) leaving.manualLogout = true } }, timeoutTicks = 130) { "never logged out" }
            characterDatabase.save(leaving)
            val saved = characterDatabase.load()
            assertEquals(99, saved.hitpoints)
            assertTrue(!RegionRegistry.inWorkingArea(saved.coords)) { "still in the cove: ${saved.coords}" }
            assertEquals(0, saved.vars[cacheTypes.varps.getValue(IN_GAME)])
        }

    private fun GameTestScope.dieJustBeforeTheBoat() {
        allocZoneCollision(LUMBRIDGE)
        player.setBaseLevel(stats.hitpoints, 99)
        player.setCurrentLevel(stats.hitpoints, 99)
        startGame()
        // Nobody fights: the storm ends the game, and the boat leaves BOAT_TICKS later.
        advanceUntil({ runCatching { assertMessageSent(STORM) }.isSuccess }, timeoutTicks = 600) { "the storm never won" }
        giveFish()
        advance(ticks = BOAT_TICKS - 6)
        player.queueHit(delay = 1, type = HitType.Typeless, damage = 200)
        advanceUntil({ player.hitpoints == 0 }, timeoutTicks = 4) { "the hit didn't land" }
        assertTrue(RegionRegistry.inWorkingArea(player.coords)) { "the boat left before the death: ${player.coords}" }
    }

    private fun GameTestScope.startGame() {
        player.setBaseLevel(stats.fishing, 99)
        player.setCurrentLevel(stats.fishing, 99)
        player.clearInv()
        val ladderType = findLocTypes { it.internalName == "tempoross_lobby_ladder" }.first()
        allocZoneCollision(LADDER)
        val ladder = placeMapLoc(LADDER, ladderType)
        allocZoneCollision(LADDER.translateZ(-1))
        allocZoneCollision(UNKAH_DOCK)
        player.teleport(LADDER.translateZ(-1))
        advance(ticks = 1)
        opLocLabel(ladder, ladderType.op, "Solo-start")
        advanceUntil({ RegionRegistry.inWorkingArea(player.coords) }, timeoutTicks = 10) {
            "Solo-start did not move the player into the cove instance: ${player.coords}"
        }
    }

    private fun GameTestScope.raw(): UnpackedObjType = firstObjType { it.internalName == "tempoross_raw_harpoonfish" }

    private fun GameTestScope.cooked(): UnpackedObjType = firstObjType { it.internalName == "tempoross_harpoonfish" }

    private fun GameTestScope.giveFish() {
        player.inv[20] = InvObj(raw())
        player.inv[21] = InvObj(raw())
        player.inv[22] = InvObj(cooked())
    }

    private fun GameTestScope.assertNoFish() {
        assertEquals(0, player.inv.count(raw()))
        assertEquals(0, player.inv.count(cooked()))
    }

    private fun GameTestScope.opLocLabel(loc: BoundLocInfo, ops: Array<String?>, label: String) {
        val op = ops.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
        when (op) {
            1 -> player.opLoc1(loc)
            2 -> player.opLoc2(loc)
            3 -> player.opLoc3(loc)
            4 -> player.opLoc4(loc)
            5 -> player.opLoc5(loc)
            else -> error("tempoross_lobby_ladder has no '$label' op")
        }
    }

    private companion object {
        /** Ruins of Unkah lobby; any walkable tile works for the placed ladder. */
        val LADDER = CoordGrid(3135, 2840, 0)
        val UNKAH_DOCK = CoordGrid(3147, 2841, 0)
        val AL_KHARID = CoordGrid(3271, 3145, 0)
        val LUMBRIDGE = CoordGrid(3221, 3218, 0)
        /** TemporossTuning.END_DELAY. */
        const val BOAT_TICKS = 30
        const val STORM = "The storm overwhelms the cove. You are washed back to the Ruins of Unkah."
        const val PERMITS = 65540
        const val KILLS = 2934
        const val REWARD_PERMITS = 11936
        const val TETHERED = 11895
        const val IN_GAME = 65984
    }
}
