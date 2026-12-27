package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.rsmod.api.random.DefaultGameRandom
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.dragonslayer2.Ds2Keys
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque.Companion.IN_SEARCH_OF_THE_MYREQUE
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyrequeHooks
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.KEY_SCRIPTS
import org.rsmod.content.quests.playthrough.DragonSlayerIIPlaythroughTest.Companion.requirements
import org.rsmod.content.quests.playthrough.Ds2Picks.tristanDig

/**
 * Tristan's dig spots in Mort Myre (Ds2Keys.DIG_SPOTS). The first lies past the Hollows rope bridge (In Search of the
 * Myreque), which Dragon Slayer II doesn't need: it is drawn only for a player who can cross the bridge, and a saved
 * first spot without it is drawn again at the next Feel. Every spot is reached from the swamp's gate: on foot, the
 * first by the bridge.
 */
class Ds2DigSpotsTest {
    @Test
    fun `the bridge spot is drawn only for a player who can cross the bridge, every other spot either way`() {
        val random = DefaultGameRandom(SEED)
        val without = List(DRAWS) { Ds2Keys.drawSpot(bridge = false, random) }.toSet()
        val with = List(DRAWS) { Ds2Keys.drawSpot(bridge = true, random) }.toSet()
        val all = (1..Ds2Keys.DIG_SPOTS.size).toSet()
        check(without == all - Ds2Keys.BRIDGE_SPOT) { "without the bridge: drawn ${without.sorted()}" }
        check(with == all) { "with the bridge: drawn ${with.sorted()}" }
    }

    @Test
    fun GameTestState.`every dig spot is reached from the swamp's gate, on foot or by the hollows bridge`() {
        val flags = checkNotNull(realCollision()) { "no real collision loaded" }
        val gate = Ds2Picks.SWAMP_INSIDE
        val out = ArrayList<String>()
        for ((i, spot) in Ds2Keys.DIG_SPOTS.withIndex()) {
            val index = i + 1
            val reached =
                if (index == Ds2Keys.BRIDGE_SPOT) {
                    PickClicks.wayOnFoot(flags, gate, InSearchOfTheMyrequeHooks.BRIDGE_SOUTH, 0) != null &&
                        PickClicks.wayOnFoot(flags, InSearchOfTheMyrequeHooks.BRIDGE_NORTH, spot, Ds2Keys.DIG_RANGE) != null
                } else {
                    PickClicks.wayOnFoot(flags, gate, spot, Ds2Keys.DIG_RANGE) != null
                }
            if (!reached) out += "spot $index $spot"
        }
        check(out.isEmpty()) { "not reached from $gate: $out" }
    }

    @Test
    fun GameTestState.`a saved bridge spot without the bridge is drawn again at the next feel`() {
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *KEY_SCRIPTS) {
                requirements()
                setVarbit("ds2", DragonSlayerII.KEYS)
                setVarbit("ds2_mory", Ds2Keys.ORB)
                setVarbit("ds2_mory_coord", Ds2Keys.BRIDGE_SPOT)
                give("ds2_orb")
                standAt(Ds2Picks.SWAMP_INSIDE, teleport = true)
                heldOp("ds2_orb", "Feel")
                server("the spot is drawn again, not the bridge's") { player ->
                    val index = player.vars[checkNotNull(PlaythroughTypes.deps).varBitTypes.types.getValue(PlaythroughNames.varbit("ds2_mory_coord"))]
                    check(index in Ds2Keys.BRIDGE_SPOT + 1..Ds2Keys.DIG_SPOTS.size) { "ds2_mory_coord is $index" }
                }
            }
        )
    }

    /** A player who mended the bridge in the quest: the tree shows "Cross-bridge". */
    @Test
    fun GameTestState.`with the hollows bridge mended the bridge spot is reached over it and its piece dug up`() =
        bridgeSpotDug(rungs = 1)

    /**
     * The quest done but the pieces' varbits at 0 (a quest completed by command, an older save): the tree shows "Climb",
     * which crosses the whole bridge too, so the bridge spot is still reached.
     */
    @Test
    fun GameTestState.`with the quest done and the pieces unset the tree's climb crosses and the piece is dug up`() =
        bridgeSpotDug(rungs = 0)

    private fun GameTestState.bridgeSpotDug(rungs: Int) {
        var world: GameTestScope? = null
        val mapLocs = realMapLocs()
        runPlaythrough(
            playthrough(DRAGON_SLAYER_II, *KEY_SCRIPTS, InSearchOfTheMyreque::class) {
                requirements()
                completeOtherQuest(IN_SEARCH_OF_THE_MYREQUE)
                // The hellhound's kill shows the Stranger (InSearchOfTheMyrequeHooks.showStranger); a completed setup
                // has no kill, and the login would set it at the next relog, which the strict check reads as a change.
                setVarbit("thsfm_vanstrom_hide", 1)
                for (rung in Ds2Picks.BRIDGE_RUNGS) setVarbit(rung, rungs)
                setVarbit("ds2", DragonSlayerII.KEYS)
                setVarbit("ds2_mory", Ds2Keys.ORB)
                setVarbit("ds2_mory_coord", Ds2Keys.BRIDGE_SPOT)
                give("ds2_orb")
                give("spade")
                standAt(Ds2Picks.SWAMP_INSIDE, teleport = true)
                tristanDig({ checkNotNull(world) }, mapLocs, collision)
                expectVarbit("ds2_mory_coord", Ds2Keys.BRIDGE_SPOT)
                expectCarrying("dragonkin_key_mory")
                expectVarbit("ds2_mory", Ds2Keys.PIECE)
            }
        ) {
            world = this
        }
    }

    private companion object {
        const val SEED = 20261227L
        /** Enough that each of 24 spots comes up (the chance one is missed is below one in a billion). */
        const val DRAWS = 2000
    }
}
