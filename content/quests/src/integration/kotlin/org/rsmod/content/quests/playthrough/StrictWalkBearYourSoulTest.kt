package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.junit.jupiter.api.parallel.Isolated
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.bearyoursoul.BearYourSoul
import org.rsmod.content.quests.bearyoursoul.BearYourSoul.Companion.BEAR_YOUR_SOUL
import org.rsmod.content.quests.clientofkourend.VeosBoat
import org.rsmod.map.CoordGrid

/**
 * Strict play of Bear Your Soul stops at step 13 (B4 strict run 50774040529): no route from the Arceuus crypt to the
 * Key Master in Cerberus' Lair (the search hit its 300,000 cap). The lair's only way in is the Taverley Dungeon cave
 * crawl in quest code (BearYourSoul.enterLair), which the walker doesn't know (#1306). Is a player stuck there? No, if
 * the crawl works at that stage: from the crawl's own side of Taverley Dungeon, this crawls in, in strict mode, and
 * has the Key Master repair the soul bearer. (Getting from Kourend to Taverley Dungeon is ordinary world travel.)
 */
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
class StrictWalkBearYourSoulTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`strict - into cerberus' lair by the crawl to the key master`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(BEAR_YOUR_SOUL, BearYourSoul::class) {
                forceState(BearYourSoul.TOLD)
                give("arceuus_soulbearer_damaged")
                standAt(TAVERLEY_SIDE, teleport = true)
                locOp("hellhound_cave_entrance_a_01", "Crawl", near = TAVERLEY_SIDE, radius = 8)
                expectNear(LAIR_ARRIVAL, radius = 2)
                talk("keeper_of_keys", at = KEY_MASTER, options = listOf("Thanks, I will."))
                expectComplete()
                expectCarrying("arceuus_soulbearer")
            }
        )
    }

    /**
     * The first leg, from strict's own stop tile (the crypt's dig spot, a surface area of Arceuus: BearYourSoul CRYPT_X/Z,
     * level 0, no loc in or out): the walker reaches Veos on the Port Piscarilius dock in strict mode and his boat takes
     * the player to Port Sarim, on the mainland (VeosBoat, after X Marks the Spot). Port Sarim to Taverley Dungeon is
     * mainland walking; the test above covers the lair's crawl.
     */
    @Test
    fun GameTestState.`strict - from the crypt out of kourend by veos's boat`() {
        PlaythroughMode.strict = true
        runPlaythrough(
            playthrough(BEAR_YOUR_SOUL, BearYourSoul::class, VeosBoat::class) {
                forceState(BearYourSoul.TOLD)
                give("arceuus_soulbearer_damaged")
                // X Marks the Spot complete (its quest varbit) and Veos's travel variant shown (ClientOfKourendPlaythroughTest).
                setVarbit("cluequest", 8)
                setVarbit("veos_sarim_vis", 4)
                setVarbit("veos_pisc_vis", 2)
                standAt(STRICT_STOP, teleport = true)
                npcOp("veos", "Port Sarim", at = VEOS_PISC, expectDialogue = false)
                expectNear(PORT_SARIM, radius = 4)
            }
        )
    }

    private companion object {
        /** B4 strict run 50774040529, BearYourSoul step 13: "no route from 0_26_59_36_18" (the crypt's dig spot). */
        val STRICT_STOP = CoordGrid(1700, 3794, 0)
        /** ClientOfKourendPlaythroughTest VEOS_PISC; VeosBoat's Port Sarim landing. */
        val VEOS_PISC = coords("0_28_57_32_42")
        val PORT_SARIM = CoordGrid(3054, 3252, 0)
        /** BearYourSoul.kt: where the lair's crawl back puts you (Taverley Dungeon), and the lair's arrival. */
        val TAVERLEY_SIDE = CoordGrid(2872, 9847, 0)
        val LAIR_ARRIVAL = CoordGrid(1310, 1239, 0)
        /** BearYourSoulPlaythroughTest KEY_MASTER (0_20_19_30_35). */
        val KEY_MASTER = CoordGrid(1310, 1251, 0)
    }
}
