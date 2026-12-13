package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.bearyoursoul.BearYourSoul
import org.rsmod.content.quests.bearyoursoul.BearYourSoul.Companion.BEAR_YOUR_SOUL
import org.rsmod.content.quests.framework.ArceuusLibraryShelves
import org.rsmod.content.quests.framework.SpadeDig
import org.rsmod.map.CoordGrid

/**
 * Bear Your Soul (miniquest), one step per OSRS Wiki Quick guide step: the book in the Arceuus
 * Library, Aretha at the Soul Altar, the dig in the Arceuus church's crypt and the Key Master in
 * Cerberus' Lair.
 *
 * Not driven: the walk to the church crypt and the lair (the player is put on the dig spot). The
 * library's book turns up at random (1 in 12 per Search), so a bookcase is searched until it does.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BearYourSoulPlaythroughTest {
    /* Aretha at her world spawn (npcs_members_infobox.toml), beside the Soul Altar. */
    @Test
    fun GameTestState.`bear your soul playthrough`() =
        runPlaythrough(
            playthrough(BEAR_YOUR_SOUL, BearYourSoul::class, SpadeDig::class, ArceuusLibraryShelves::class) { route(ARETHA) }
        )

    /** The same route with Aretha beside the altar (north of it), past her spawn bug. */
    @Test
    fun GameTestState.`bear your soul aretha beside the altar`() =
        runPlaythrough(
            playthrough(BEAR_YOUR_SOUL, BearYourSoul::class, SpadeDig::class, ArceuusLibraryShelves::class) {
                route(ARETHA_BESIDE)
            }
        )

    private fun PlaythroughBuilder.route(aretha: CoordGrid) {
        // Before the book, Aretha has nothing to tell.
        talk(
            "arceuus_soulguardian",
            at = aretha,
            options = listOf("Okay, I'm respecting the souls."),
        )
        expectState(0)
        // Quick guide 1: find and read Soul Journey in the Arceuus Library.
        locOpUntil(
            BOOKCASE,
            "Search",
            near = LIBRARY,
            obj = "arceuus_library_soulbearerbook",
            count = 1,
            radius = 16,
            attempts = 150,
        )
        heldOp("arceuus_library_soulbearerbook", "Read", expectDialogue = true)
        expectState(BearYourSoul.READ)
        // Quick guide 2: Aretha tells where it is buried.
        talk(
            "arceuus_soulguardian",
            options = listOf("I've been reading your book...", "Yes please."),
        )
        expectState(BearYourSoul.TOLD)
        // Quick guide 3-5: dig in the church's crypt for the damaged soul bearer.
        give("spade")
        standAt(CRYPT)
        heldOp("spade", "Dig")
        expectCarrying("arceuus_soulbearer_damaged")
        expectState(BearYourSoul.TOLD)
        // Interruption: close the Key Master's chat before the repair; it's kept.
        talkAndClose("keeper_of_keys", closeAfter = 2, at = KEY_MASTER)
        expectCarrying("arceuus_soulbearer_damaged")
        expectState(BearYourSoul.TOLD)
        // Quick guide 6-7: the Key Master repairs it.
        talk("keeper_of_keys", options = listOf("Thanks, I will."))
        expectComplete()
        expectNotCarrying("arceuus_soulbearer_damaged")
        expectCarrying("arceuus_soulbearer")
    }

    /** Turning Aretha down leaves the book read and the crypt hidden. */
    @Test
    fun GameTestState.`bear your soul aretha declined`() =
        runPlaythrough(
            playthrough(BEAR_YOUR_SOUL, BearYourSoul::class, SpadeDig::class, ArceuusLibraryShelves::class) {
                // The book is found as in the main route: Search a library bookcase until it turns up.
                locOpUntil(
                    BOOKCASE,
                    "Search",
                    near = LIBRARY,
                    obj = "arceuus_library_soulbearerbook",
                    count = 1,
                    radius = 16,
                    attempts = 150,
                )
                expectCarrying("arceuus_library_soulbearerbook")
                heldOp("arceuus_library_soulbearerbook", "Read", expectDialogue = true)
                expectState(BearYourSoul.READ)
                talk(
                    "arceuus_soulguardian",
                    at = ARETHA_BESIDE,
                    options =
                        listOf(
                            "I've been reading your book...",
                            "No, I don't want your smelly soul bearer.",
                        ),
                )
                expectState(BearYourSoul.READ)
            }
        )

    private companion object {
        const val BOOKCASE = "archeuus_library_bookcase_g1_middle_01"

        /** Aretha's world spawn (inside the altar) and a tile north of the altar. */
        val ARETHA = coords("0_28_60_20_12")
        val ARETHA_BESIDE = coords("0_28_60_22_17")
        val LIBRARY = coords("0_25_59_32_31")
        /** The church's blood-stained centre (BearYourSoul CRYPT_X / CRYPT_Z). */
        val CRYPT = coords("0_26_59_36_18")
        val KEY_MASTER = coords("0_20_19_30_35")
    }
}
