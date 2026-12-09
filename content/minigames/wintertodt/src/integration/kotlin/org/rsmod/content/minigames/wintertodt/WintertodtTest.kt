package org.rsmod.content.minigames.wintertodt

import jakarta.inject.Inject
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.interact.HeldUInteractions
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.stat.StatType
import org.rsmod.map.CoordGrid

/** The solo Wintertodt (Wiki): entry gate, rounds, braziers, kindling and the reward cart. */
class WintertodtTest {
    class Deps @Inject constructor(val heldU: HeldUInteractions)

    @Test
    fun GameTestState.`the doors of dinh need 50 firemaking`() =
        runGameTest(WintertodtScript::class) {
            allocArea()
            level(stats.firemaking, 49)
            val door = door()
            player.teleport(OUTSIDE)
            player.opLoc1(door)
            val text = "You need a Firemaking level of 50 to enter the Wintertodt's prison."
            assertTrue(advanceSeeing(text, ticks = 8)) { "no rejection; at ${player.coords}" }
            assertTrue(player.coords.z < PRISON_SOUTH) { "entered at ${player.coords}" }
        }

    @Test
    fun GameTestState.`a round starts a minute after entering and lighting a brazier pays 6 x firemaking`() =
        runGameTest(WintertodtScript::class) {
            allocArea()
            level(stats.firemaking, 60)
            // Cold hits are (16 - W - 2B) x 100 / FM = 26 at FM 60 with no warm items.
            level(stats.hitpoints, 99)
            val door = door()
            player.teleport(OUTSIDE)
            player.opLoc1(door)
            advanceUntil({ player.coords.z >= PRISON_SOUTH }, timeoutTicks = 12)
            assertEquals(1000, player.vars[WintVarBits.warmth])
            val brazier = brazier()
            advance(ticks = 105) // The 60-second wait (100 ticks) before the round.
            player.clearInv()
            player.inv[0] = InvObj(obj("tinderbox"))
            // East edge: the map walls the SW brazier's west and south edges (wint_inviswall on
            // x 1620 and z 3996), so both refused (CI 48124454032, 48134365160).
            player.teleport(SW_BRAZIER.translate(3, 1))
            advance(ticks = 1)
            val xp = player.statMap.getFineXP(stats.firemaking)
            player.opLoc1(brazier)
            waitFor("brazier lit", 20) { player.statMap.getFineXP(stats.firemaking) > xp }
            assertEquals(3600, player.statMap.getFineXP(stats.firemaking) - xp) // 6 x 60 = 360 xp.
            assertTrue(locExists(SW_BRAZIER, locType("wint_brazier_lit"))) { "brazier not lit" }
        }

    /** Ryan 2026-12-08: 0 warmth still kills, but it is a safe death that keeps every item. */
    @Test
    fun GameTestState.`freezing at 0 warmth is a safe death that keeps every item`() =
        runGameTest(WintertodtScript::class) {
            allocArea()
            level(stats.firemaking, 60)
            level(stats.hitpoints, 99)
            val door = door()
            player.teleport(OUTSIDE)
            player.opLoc1(door)
            advanceUntil({ player.coords.z >= PRISON_SOUTH }, timeoutTicks = 12)
            player.clearInv()
            player.inv[0] = InvObj(obj("tinderbox"))
            player.inv[1] = InvObj(obj("coins"), 500)
            advance(ticks = 105) // The round starts; the cold hits outside the safe area.
            player.teleport(SW_BRAZIER.translate(3, 1))
            VarPlayerIntMapSetter.set(player, WintVarBits.warmth, 10) // 1%: the next cold hit takes it to 0.
            // 0 warmth: the player leaves the prison and warmth resets to full before the death is
            // queued (PlayerDeath isn't loaded here, so the respawn itself isn't run; it drops
            // nothing either way).
            waitFor("frozen to death", 150) { player.vars[WintVarBits.warmth] == 1000 }
            advance(ticks = 8)
            assertEquals(obj("tinderbox").id, player.inv[0]?.id) { "inv=${player.inv.filterNotNull()}" }
            assertEquals(500, player.inv.count(obj("coins"))) { "inv=${player.inv.filterNotNull()}" }
        }

    @Test
    fun GameTestState.`a knife turns a bruma root into kindling`() =
        runInjectedGameTest(Deps::class, null, WintertodtScript::class) { deps ->
            allocArea()
            level(stats.fletching, 50)
            player.teleport(SW_BRAZIER.translate(-1, 5)) // Outside the safe area.
            player.clearInv()
            val knife = obj("knife")
            val root = obj("wint_bruma_root")
            player.inv[0] = InvObj(knife)
            player.inv[1] = InvObj(root)
            val xp = player.statMap.getFineXP(stats.fletching)
            player.withProtectedAccess { deps.heldU.interact(this, player.inv, knife, 0, root, 1) }
            advanceUntil({ player.count(obj("wint_bruma_kindling")) > 0 }, timeoutTicks = 10)
            assertEquals(0, player.count(root))
            assertEquals(300, player.statMap.getFineXP(stats.fletching) - xp) // 0.6 x 50 = 30 xp.
        }

    @Test
    fun GameTestState.`the reward cart pays out stored rewards`() =
        runGameTest(WintertodtScript::class) {
            allocArea()
            val cart = placeOnce(CART, locType("wint_reward_pile"))
            // forceapproach 27 = N|E|W blocked: only the south side reaches (world, CI 48124454032).
            player.teleport(CART.translate(1, -1))
            advance(ticks = 1)
            player.clearInv()
            player.setVarBit(WintVarBits.reward_pool, 3)
            player.opLoc3(cart) // Big-search: up to 5.
            waitFor("cart searched", 20) { player.vars[WintVarBits.reward_pool] == 0 }
            assertTrue(player.inv.count { it != null } > 0) { "no rewards" }
        }

    /** Loads collision for the zones the tests walk in (door, outside, SW brazier, cart). */
    private fun GameTestScope.allocArea() {
        for (c in listOf(DOOR, OUTSIDE, SW_BRAZIER, CART)) {
            for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(c.translate(dx, dz))
        }
    }

    private fun GameTestScope.level(stat: StatType, level: Int) {
        player.setBaseLevel(stat, level)
        player.setCurrentLevel(stat, level)
    }

    /** Advances up to [ticks], true once a game message containing [text] is seen (they live one tick). */
    /**
     * Advances until [done], else fails with what happened (CI 48108251351: both the brazier and
     * the cart op timed out with no trace): game messages seen, coords, hp, warmth, inventory.
     */
    private fun GameTestScope.waitFor(what: String, ticks: Int, done: () -> Boolean) {
        val seen = mutableListOf<String>()
        repeat(ticks) {
            advance()
            seen += client.filterIsInstance<MessageGame>().map { it.message }
            if (done()) return
        }
        error(
            "$what: not after $ticks ticks; messages=$seen at=${player.coords} " +
                "hp=${player.hitpoints} warmth=${player.vars[WintVarBits.warmth]} " +
                "pool=${player.vars[WintVarBits.reward_pool]} inv=${player.inv.filterNotNull().map { it.id }}"
        )
    }

    private fun GameTestScope.advanceSeeing(text: String, ticks: Int): Boolean {
        repeat(ticks) {
            advance()
            if (client.filterIsInstance<MessageGame>().any { text in it.message }) return true
        }
        return false
    }

    private fun GameTestScope.obj(name: String) = firstObjType { it.internalName == name }

    private fun GameTestScope.locType(name: String): UnpackedLocType = findLocTypes { it.internalName == name }.first()

    private fun GameTestScope.placeOnce(at: CoordGrid, type: UnpackedLocType): BoundLocInfo {
        val existing = findLoc(at, type)
        return if (existing != null) BoundLocInfo(existing, type) else placeMapLoc(at, type)
    }

    private fun GameTestScope.door(): BoundLocInfo = placeOnce(DOOR, locType("wint_door"))

    private fun GameTestScope.brazier(): BoundLocInfo = placeOnce(SW_BRAZIER, locType("wint_brazier"))

    private companion object {
        val DOOR = CoordGrid(1627, 3964, 0)
        val OUTSIDE = CoordGrid(1630, 3961, 0)
        val SW_BRAZIER = CoordGrid(1620, 3997, 0)
        val CART = CoordGrid(1635, 3941, 0)
        const val PRISON_SOUTH = 3968
    }
}
