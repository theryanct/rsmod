package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.gertrudescat.GertrudesCat.Companion.GERTRUDES_CAT
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper.Companion.ICTHLARINS_LITTLE_HELPER
import org.rsmod.map.CoordGrid

/**
 * Icthlarin's Little Helper, one step per OSRS Wiki Quick guide step: the wanderer, the four
 * flashbacks in Klenter's Pyramid, the Sphinx's riddle, the High Priest, the jar's return, the
 * embalmer's salt, sap and linen, the carpenter's holy symbol, the possessed priest and the
 * rewards.
 *
 * The quest's private stages are literal ints (IcthlarinsLittleHelper.Companion, the real OSRS
 * values per Quest Helper): 2 hypnotised, 3 woken, 4 flashback 1, 5 remembered (the Sphinx), 6 token, 7
 * return the jar, 8 in the pyramid, 9 flashback 2, 10 guardian dead, 11 jar taken, 12 put it back,
 * 14 jar returned, 15 preparations, 16 ceremony, 17 flashback 3, 18 symbol hidden, 19 flashback 3
 * over (left the east room; the possessed priest on entering again),
 * 23 saved, 24 thanked, 25 Icthlarin.
 *
 * The cat is a carried cat obj (the quest's simplification). Default stats make the jar the liver
 * (Het, melee). The salt water is collected for real (a bucket on the salt lake's edge north of
 * Sophanem, Quest Helper's site) and the suntrap makes the salt; the tree sap too (a knife on a
 * regular tree with the bucket the suntrap gave back; no tree in Sophanem, so Eyes of Glouphrie's
 * sourced tree north of Brimstail's cave).
 * Pit jumps and doors pick their direction from the player's side, so every one passes `side`.
 * TODO: the pyramid's inner locs have no Wiki map; their hints are around the code's pit row
 * (z 9195) and the ceremony High Priest's spawn (3308,9195), with wide radii; CI names the real one
 * if a hint misses.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class IcthlarinsLittleHelperPlaythroughTest {
    @Test
    fun GameTestState.`icthlarins little helper playthrough`() =
        runPlaythrough(
            playthrough(ICTHLARINS_LITTLE_HELPER, IcthlarinsLittleHelper::class) {
                toToken()
                // Quick guide: the High Priest takes the Sphinx's token.
                talk("ics_little_hipriest_town", at = HIGH_PRIEST, options = listOf(PRIEST_BYE))
                expectState(RETURN_JAR)
                expectNotCarrying("ics_little_sphinxstatue")
                secondFlashback()
                preparations()
                // Quick guide: the carpenter takes the willow logs and makes the holy symbol.
                give("willow_logs")
                // Siamun (Wiki transcript "Talking to Siamun") won't deal with you.
                talk("ics_little_linen2_nospots", at = SIAMUN)
                expectHeard("Clear off!")
                talk("ics_little_carpenter", at = CARPENTER)
                expectState(CEREMONY)
                expectNotCarrying("willow_logs")
                expectCarrying("ics_little_holy_symbol")
                ceremony()
            }
        )

    /**
     * Interruption: walking off from the High Priest before the token box keeps the token and the
     * state; talking again hands it over. The same for the carpenter between the logs and the
     * symbol: the logs are kept as given, and talking again hands over the finished symbol.
     */
    @Test
    fun GameTestState.`icthlarins little helper close at the hand-ins`() =
        runPlaythrough(
            playthrough(ICTHLARINS_LITTLE_HELPER, IcthlarinsLittleHelper::class) {
                toToken()
                talkAndClose("ics_little_hipriest_town", closeAfter = 2, at = HIGH_PRIEST)
                expectState(TOKEN)
                expectCarrying("ics_little_sphinxstatue")
                talk("ics_little_hipriest_town", options = listOf(PRIEST_BYE))
                expectState(RETURN_JAR)
                expectNotCarrying("ics_little_sphinxstatue")
                secondFlashback()
                preparations()
                give("willow_logs")
                // Pages: 7 lines, the logs box, "Thank you..."; closed before "There we go".
                talkAndClose("ics_little_carpenter", closeAfter = 9, at = CARPENTER)
                expectState(PREPARATIONS)
                expectNotCarrying("willow_logs")
                expectNotCarrying("ics_little_holy_symbol")
                talk("ics_little_carpenter")
                expectState(CEREMONY)
                expectCarrying("ics_little_holy_symbol")
            }
        )

    /**
     * Requirements: Gertrude's Cat and a cat. With a cat but before Gertrude's Cat the wanderer
     * only asks about cats; after it she offers the quest.
     */
    @Test
    fun GameTestState.`icthlarins little helper requirements`() =
        runPlaythrough(
            playthrough(ICTHLARINS_LITTLE_HELPER, IcthlarinsLittleHelper::class) {
                give(CAT)
                talk("ics_little_multi_wanderer", at = WANDERER, options = listOf(NO_TIME))
                expectState(0)
                completeOtherQuest(GERTRUDES_CAT)
                talk("ics_little_multi_wanderer", options = listOf("Yes."))
                expectState(IcthlarinsLittleHelper.STARTED)
            }
        )

    /** Quick guide "Starting out" + "The first flashback" + "The sphinx" (to the token). */
    private fun PlaythroughBuilder.toToken() {
        completeOtherQuest(GERTRUDES_CAT)
        give(CAT)
        // The wanderer north-east of Sophanem wants a full waterskin and a tinderbox.
        talk("ics_little_multi_wanderer", at = WANDERER, options = listOf("Yes."))
        expectState(IcthlarinsLittleHelper.STARTED)
        give("water_skin4")
        give("tinderbox")
        // She hypnotises you; you wake outside Klenter's Pyramid with a burial jar.
        talk("ics_little_multi_wanderer")
        // The stage goes 2 -> 3 after the wake-up chat, so a close part-way leaves 2. Not stuck: the
        // pyramid door below takes 2 and 3 alike, and its expectState(FLASHBACK1) proves that
        // recovery in the closed-chat sweep.
        expectState(WOKEN, plainOnly = true)
        expectNotCarrying("water_skin4")
        expectNotCarrying("tinderbox")
        expectCarrying(JAR)
        expectNear(PYRAMID_OUTSIDE, radius = 0)
        // Touch the pyramid door: flashback 1.
        locOp("icthalarins_temple_door", "Open", near = PYRAMID_DOOR, radius = 4)
        expectState(FLASHBACK1)
        // The west door's puzzle (the quest solves it on opening) puts you outside.
        locOp("icthalarins_ancient_temple_door_1", "Open", near = WEST_DOOR, radius = 20, side = Side.North)
        expectState(REMEMBERED)
        // The Sphinx: the riddle's answer is 9.
        talk(
            "ics_little_sphinx",
            at = SPHINX,
            options = listOf("Okay, that sounds fair.", "9.", "Totally positive.", "I'll go speak with the High Priest."),
        )
        expectState(TOKEN)
        expectCarrying("ics_little_sphinxstatue")
        expectCarrying(CAT)
    }

    /** Quick guide "The second flashback": the jar, its apparition, and the jar put back. */
    private fun PlaythroughBuilder.secondFlashback() {
        locOp("icthalarins_temple_door", "Open", near = PYRAMID_DOOR, radius = 4)
        expectState(IN_PYRAMID)
        locOp("ics_little_pit_to", "Jump-across", near = PIT_SOUTH, radius = 20, side = Side.South)
        expectState(FLASHBACK2)
        locOp("ics_little_pot_liver", "Take", near = JAR_ROOM, radius = 20)
        npcKilled("ics_little_het", at = JAR_ROOM)
        expectState(GUARDIAN_DEAD)
        locOp("ics_little_pot_liver", "Take", near = JAR_ROOM, radius = 20)
        expectState(JAR_TAKEN)
        expectCarrying(JAR)
        // Jump back south: the flashback ends; then return the jar through the west door.
        locOp("ics_little_pit_from", "Jump-across", near = PIT_NORTH, radius = 20, side = Side.North)
        expectState(PUT_BACK)
        locOp("icthalarins_ancient_temple_door_1", "Open", near = WEST_DOOR, radius = 20, side = Side.North)
        expectState(JAR_RETURNED)
        expectNotCarrying(JAR)
        locOp("ics_ladder", "Climb-up", near = PYRAMID_INSIDE, radius = 8)
        expectNear(PYRAMID_OUTSIDE, radius = 0)
    }

    /** Quick guide "Preparing for the ceremony": the High Priest, then the embalmer's supplies. */
    private fun PlaythroughBuilder.preparations() {
        talk("ics_little_hipriest_town", at = HIGH_PRIEST, options = listOf(PRIEST_BYE))
        expectState(PREPARATIONS)
        // Salt: a bucket of salt lake water, poured on the suntrap north-east of the embalmer.
        give("bucket_empty")
        useOnLoc("bucket_empty", "icthalarins_waters_edge", near = SALT_LAKE, radius = 2)
        expectCarrying("ics_little_saltwaterbucket")
        useOnLoc("ics_little_saltwaterbucket", "icthalarins_suntrap_centre", near = SUNTRAP, radius = 2)
        expectCarrying("ics_little_pileofsalt")
        expectNotCarrying("ics_little_saltwaterbucket")
        // Sap: a knife on a tree drips sap into the bucket the suntrap gave back.
        expectCarrying("bucket_empty")
        give("knife")
        useOnLoc("knife", "tree", near = SAP_TREE, radius = 1, expectDialogue = true)
        expectCarrying("ics_little_sap_bucket")
        // Linen: Raetul sells a sheet for 30 coins.
        give("coins", 30)
        talk("ics_little_linen1_2op", at = RAETUL)
        expectCarrying("ics_little_linen")
        expectNotCarrying("coins")
        talk("ics_little_embalmer_nospots", at = EMBALMER)
        expectNotCarrying("ics_little_pileofsalt")
        expectNotCarrying("ics_little_sap_bucket")
        expectNotCarrying("ics_little_linen")
        // The embalmer's hand-ins live in ilh_progress.
        relog()
        expectState(PREPARATIONS)
    }

    /** Quick guide "The third flashback" + "The fourth flashback": the ceremony and the rewards. */
    private fun PlaythroughBuilder.ceremony() {
        locOp("icthalarins_temple_door", "Open", near = PYRAMID_DOOR, radius = 4)
        expectNear(PYRAMID_INSIDE, radius = 0)
        locOp("ics_little_pit_to", "Jump-across", near = PIT_SOUTH, radius = 20, side = Side.South)
        expectState(FLASHBACK3)
        expectCarrying("ics_little_unholy_symbol")
        useOnLoc("ics_little_unholy_symbol", "ics_sarcophigi_door_2_op", near = CEREMONY_ROOM, radius = 20)
        expectState(SYMBOL_HIDDEN)
        expectNotCarrying("ics_little_unholy_symbol")
        // Quick guide: "Exit the room." (QH 18: leave the east room): flashback 3 ends.
        locOp("icthalarins_ancient_temple_door_2", "Open", near = CEREMONY_ROOM, radius = 20, side = Side.South)
        expectState(POSSESSED)
        // "...enter the eastern room again": the ceremony, the Devourer possesses a priest.
        locOp("icthalarins_ancient_temple_door_2", "Open", near = CEREMONY_ROOM, radius = 20, side = Side.North)
        expectState(POSSESSED)
        expectNpc("ics_little_possessedpriest", near = CEREMONY_ROOM, radius = 20)
        npcKilled("ics_little_possessedpriest", at = CEREMONY_ROOM)
        expectState(SAVED)
        talk("ics_little_hipriest_ceremony", at = CEREMONY_PRIEST)
        expectState(THANKED)
        expectNotCarrying("ics_little_holy_symbol")
        // Leaving the chamber: flashback 4, Icthlarin frees you.
        locOp("icthalarins_ancient_temple_door_2", "Open", near = CEREMONY_ROOM, radius = 20, side = Side.South)
        expectState(ICTHLARIN)
        expectNear(PYRAMID_OUTSIDE, radius = 0)
        talk("ics_little_hipriest_town", at = HIGH_PRIEST)
        expectComplete()
        expectCarrying("ics_little_amulet_of_catspeak")
    }

    private companion object {
        const val WOKEN = 3
        const val FLASHBACK1 = 4
        const val REMEMBERED = 5
        const val TOKEN = 6
        const val RETURN_JAR = 7
        const val IN_PYRAMID = 8
        const val FLASHBACK2 = 9
        const val GUARDIAN_DEAD = 10
        const val JAR_TAKEN = 11
        const val PUT_BACK = 12
        const val JAR_RETURNED = 14
        const val PREPARATIONS = 15
        const val CEREMONY = 16
        const val FLASHBACK3 = 17
        const val SYMBOL_HIDDEN = 18
        const val POSSESSED = 19
        const val SAVED = 23
        const val THANKED = 24
        const val ICTHLARIN = 25

        const val CAT = "growncatobject"
        const val JAR = "ics_little_canopic_jar_liver"
        const val PRIEST_BYE = "I'd better get going."
        const val NO_TIME = "I have no time for idle chit chat. I've got to go."

        /** World spawns (Sophanem and the desert north-east of it). */
        val WANDERER = coords("0_51_44_51_33")
        val SPHINX = coords("0_51_43_33_33")
        val HIGH_PRIEST = coords("0_51_43_17_18")
        val CARPENTER = coords("0_51_43_49_18")
        val SIAMUN = CoordGrid(3315, 2786, 0) // world spawn
        val EMBALMER = coords("0_51_43_22_2")
        val RAETUL = coords("0_51_43_52_34")
        val CEREMONY_PRIEST = coords("0_51_143_44_43")

        /** The quest's wake-up tile and the pyramid door (Wiki map: Klenter's Pyramid 3295,2773). */
        val PYRAMID_OUTSIDE = CoordGrid(3294, 2781, 0)
        /** The suntrap's centre (real map loc, north-east of the embalmer). */
        val SUNTRAP = CoordGrid(3305, 2756, 0)
        /** Quest Helper's fillBucketWithWater: icthalarins_waters_edge (qh_steps.tsv 3286,2840,0). */
        val SALT_LAKE = CoordGrid(3286, 2840, 0)
        /**
         * A regular tree north of Brimstail's cave (Wiki: "a tree just north ... between two Oak
         * trees"; EyesOfGlouphriePlaythroughTest's SAP_TREE, the same knife-on-tree sap step).
         */
        val SAP_TREE = CoordGrid(2397, 3425, 0)
        val PYRAMID_DOOR = CoordGrid(3294, 2780, 0)
        /** Inside, by the entrance ladder (the quest's telejump tile). */
        val PYRAMID_INSIDE = CoordGrid(3277, 9173, 0)
        /** Either side of the pit row (z 9195; the quest lands you at 9193 / 9197). */
        val PIT_SOUTH = CoordGrid(3285, 9193, 0)
        val PIT_NORTH = CoordGrid(3285, 9197, 0)
        val WEST_DOOR = CoordGrid(3278, 9196, 0)
        val JAR_ROOM = CoordGrid(3280, 9200, 0)
        val CEREMONY_ROOM = CoordGrid(3304, 9195, 0)
    }
}
