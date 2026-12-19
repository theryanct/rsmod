package org.rsmod.content.quests.playthrough

import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.naturespirit.GhastHunters
import org.rsmod.content.quests.naturespirit.MortMyreHazards
import org.rsmod.content.quests.naturespirit.NatureSpirit
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * The cause behind [HazardSpend]: a ghast that comes near a player with a charged druid pouch takes
 * exactly one charge and says so once (Wiki "Druid pouch"), with no dialogue involved. The quest's
 * closed-chat sweep counts on that message.
 */
@Execution(ExecutionMode.SAME_THREAD)
class GhastPouchSpendTest {
    @Test
    fun GameTestState.`a ghast attack takes one pouch charge and says so once`() = ghastRoll(ATTACKS, spent = 1)

    @Test
    fun GameTestState.`a ghast that holds back takes none`() = ghastRoll(HOLDS_BACK, spent = 0)

    /**
     * Every test world's first player has the same uid. A ghast still hunting when a world ended once
     * kept the pouch from working in the next one (Nature Spirit's closed-chat sweep, run 50427738130).
     */
    @Test
    fun GameTestState.`a ghast from an earlier world does not hunt in the next`() {
        var uid = 0
        runInjectedGameTest(GhastHunters::class) { hunters ->
            player.placeAt(BY_GHAST)
            hunters.reveal(player, spawnNpc(GHAST, npcTypes.values.first { it.internalName == "ghast_invis" }))
            assertEquals(true, hunters.isHunted(player), "hunted in the first world")
            uid = player.uid.packed
        }
        runInjectedGameTest(GhastHunters::class) { hunters ->
            player.placeAt(BY_GHAST)
            assertEquals(uid, player.uid.packed, "the next world's player has the same uid")
            assertEquals(false, hunters.isHunted(player), "hunted in the next world")
        }
    }

    @Test
    fun GameTestState.`a ghast the player got away from no longer blocks the pouch`() =
        ghastRoll(ATTACKS, spent = 1) {
            val ghast = npcTypes.values.first { it.internalName == "ghast_invis" }
            player.placeAt(FAR.translateX(1))
            spawnNpc(FAR, ghast)
            assertEquals(1, ticksByGhast(), "the next ghast's message after fleeing")
            assertEquals(CHARGES - 2, player.count(pouch()), "charges after fleeing")
        }

    private fun GameTestScope.pouch() = firstObjType { it.internalName == "druid_pouch" }

    /** One ghast interval; how often the pouch said it revealed a ghast. */
    private fun GameTestScope.ticksByGhast(): Int {
        var said = 0
        repeat(GHAST_INTERVAL + 1) {
            advance()
            said += client.filterIsInstance<MessageGame>().count { it.message == GHAST_POUCH.message }
        }
        return said
    }

    /** The player stands by an invisible ghast for one ghast interval; every roll is [roll]. */
    private fun GameTestState.ghastRoll(roll: Int, spent: Int, then: GameTestScope.() -> Unit = {}) =
        runGameTest(MortMyreHazards::class) {
            val pouch = pouch()
            player.setQuestState(NatureSpirit.NATURE_SPIRIT, NatureSpirit.SICKLE)
            player.clearInv()
            player.placeAt(BY_GHAST)
            player.withProtectedAccess { invAdd(inv, pouch, CHARGES) }
            // Logging in inside the swamp starts the ghast timer, as it does in the game.
            val online: Player = relog()
            val ghast = npcTypes.values.first { it.internalName == "ghast_invis" }
            spawnNpc(GHAST, ghast)
            // Every roll reads it, the ghast's own included (an npc's wander roll could eat a single pin).
            random.fill(roll, count = 1000)
            val said = ticksByGhast()
            assertEquals(CHARGES - spent, online.count(pouch), "charges left")
            assertEquals(spent, said, "times the message came")
            then()
        }

    @Test
    fun `the sweep only accepts charges the ghasts took`() {
        val pouch = GHAST_POUCH
        assertNull(pouch.mismatch(missing = 0, plainSpends = 0, interruptedSpends = 0), "nothing happened")
        assertNull(pouch.mismatch(missing = 1, plainSpends = 0, interruptedSpends = 1), "one more ghast")
        assertNull(pouch.mismatch(missing = -1, plainSpends = 1, interruptedSpends = 0), "one ghast fewer")
        assertNotNull(pouch.mismatch(missing = 1, plainSpends = 0, interruptedSpends = 0), "a charge lost to a close")
        assertNotNull(pouch.mismatch(missing = 2, plainSpends = 0, interruptedSpends = 1), "one of two lost to a close")
        assertNotNull(pouch.mismatch(missing = 0, plainSpends = 0, interruptedSpends = 1), "a charge too many")
    }

    private companion object {
        const val CHARGES = 3
        const val GHAST_INTERVAL = 8
        const val ATTACKS = 1
        const val HOLDS_BACK = 2
        /** NatureSpiritPlaythroughTest's ghast (npcs.toml), and the tile next to it. */
        val GHAST = CoordGrid(0, 54, 53, 1, 19)
        val BY_GHAST = CoordGrid(0, 54, 53, 2, 19)
        /** Still in the swamp, far out of the first ghast's sight. */
        val FAR = CoordGrid(0, 54, 53, 40, 19)
    }
}
