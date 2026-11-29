package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.priestinperil.PriestInPeril
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.map.CoordGrid

/**
 * Priest in Peril, one step per OSRS Wiki Quick guide step: King Roald, the temple door, the
 * Temple Guardian in the mausoleum, Roald's fury, Drezel in his cell, the hooded monk's golden key,
 * the southern monument's iron key, murky water from the well, the cell gate, Drezel's blessing,
 * the vampyre's coffin, Drezel in the mausoleum and the 50 essence. Loc coords are the real map's
 * (the runner takes the closest loc of that name); npcs are the bases the world spawns (Drezel's
 * cell `priestperiltrappedmonk` and mausoleum `priestperiltrappedmonk2` multis).
 *
 * The test world has no map collision, so the player stands next to Drezel in his cell: this
 * checks his talk binding, not that the through-the-bars ap reaches him from outside the gate.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PriestInPerilPlaythroughTest {
    /**
     * From Ryan's live state (2026-11-29): sent back by Roald (state 5) with the iron key already
     * swapped at the monument, not yet talked to Drezel. He uses the key on the gate first (Drezel
     * introduces himself through the bars), has no murky water yet, then fetches it.
     */
    @Test
    fun GameTestState.`priest in peril from ryan's state`() =
        runPlaythrough(
            playthrough(PRIEST_IN_PERIL, PriestInPeril::class) {
                // Ryan's save: the state and the key he holds (played below in the full run).
                forceState(PriestInPeril.SENT_BACK)
                give("pipkey_iron")
                useOnLoc(
                    "pipkey_iron",
                    "pip_prisondoor",
                    near = CELL_GATE,
                    radius = 2,
                    options = listOf("What do we do?"),
                    expectDialogue = true,
                )
                expectState(PriestInPeril.UNLOCKED)
                talk("priestperiltrappedmonk", at = DREZEL_CELL)
                expectHeard("First, why don't you try and get hold of some?")
                expectState(PriestInPeril.UNLOCKED)
                give("bucket_empty")
                fillBucket()
                talk("priestperiltrappedmonk", at = DREZEL_CELL)
                expectHeard("I've managed to purify this water again")
                expectCarrying("bucket_blessedwater")
                expectNotCarrying("bucket_murkywater")
                sealCoffin()
                river()
            }
        )

    /** Ryan's state, the Wiki order: Drezel first, then the well, then the key on the gate. */
    @Test
    fun GameTestState.`priest in peril from ryan's state talking first`() =
        runPlaythrough(
            playthrough(PRIEST_IN_PERIL, PriestInPeril::class) {
                // Ryan's save: the state and the key he holds (played below in the full run).
                forceState(PriestInPeril.SENT_BACK)
                give("pipkey_iron")
                talk("priestperiltrappedmonk", at = DREZEL_CELL, options = listOf("What do we do?"))
                expectState(PriestInPeril.MET_DREZEL)
                give("bucket_empty")
                vampyre()
                river()
            }
        )

    /** The whole quest from King Roald, Quick guide order. */
    @Test
    fun GameTestState.`priest in peril playthrough`() =
        runPlaythrough(
            playthrough(
                PRIEST_IN_PERIL,
                PriestInPeril::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            ) {
                startingOut()
                // The vampyre: back to the temple, the door opens now.
                locOp("priestperiltempledoorl", "Open", near = TEMPLE_DOOR, radius = 2)
                locOp("paterdomus_spiralstairs", "Climb-up", near = STAIRS, radius = 2)
                expectLevel(1)
                talk("priestperiltrappedmonk", at = DREZEL_CELL, options = listOf("What do we do?"))
                expectState(PriestInPeril.MET_DREZEL)
                kill("priestperilevilmonk3", at = HOODED_MONK)
                pickUp("pipkey_gold", near = HOODED_MONK)
                expectCarrying("pipkey_gold")
                // The golden key doesn't fit Drezel's gate.
                useOnLoc("pipkey_gold", "pip_prisondoor", near = CELL_GATE, radius = 2, expectDialogue = true)
                expectHeard("does not fit")
                expectState(PriestInPeril.MET_DREZEL)
                monuments()
                give("bucket_empty")
                vampyre()
                river()
            }
        )

    /**
     * Interruption: closing the chat during the last essence hand-in (after the essence is taken,
     * before the reward) must not strand the player; talking again finishes the quest.
     */
    @Test
    fun GameTestState.`priest in peril close at the last essence hand-in`() =
        runPlaythrough(
            playthrough(PRIEST_IN_PERIL, PriestInPeril::class) {
                // The cell part is played in the tests above.
                forceState(PriestInPeril.SEALED)
                talk("priestperiltrappedmonk2", at = DREZEL_MAUSOLEUM)
                expectState(PriestInPeril.BARRIER)
                give("blankrune", 25)
                talk("priestperiltrappedmonk2")
                expectNotCarrying("blankrune")
                give("blankrune", 25)
                talkAndClose("priestperiltrappedmonk2", closeAfter = 3)
                expectState(PriestInPeril.BARRIER)
                expectNotCarrying("blankrune")
                talk("priestperiltrappedmonk2", options = listOf(FAREWELL))
                expectComplete()
                expectCarrying("dagger_wolfbane")
            }
        )

    /**
     * Branches the playthrough skips: murky water on the coffin, noted essence, and the holy
     * barrier (Priest in Peril has no skill or quest requirements; the barrier is its gate into
     * Morytania, shut until the quest is complete).
     */
    @Test
    fun GameTestState.`priest in peril branches and the barrier`() =
        runPlaythrough(
            playthrough(PRIEST_IN_PERIL, PriestInPeril::class) {
                // The cell part is played in the tests above.
                forceState(PriestInPeril.UNLOCKED)
                give("bucket_murkywater")
                useOnLoc("bucket_murkywater", "priestperil_coffin_noanim", near = COFFIN, radius = 2, expectDialogue = true)
                expectHeard("I think I'd better check with Drezel first.")
                expectState(PriestInPeril.UNLOCKED)
                expectCarrying("bucket_murkywater")
                forceState(PriestInPeril.SEALED)
                talk("priestperiltrappedmonk2", at = DREZEL_MAUSOLEUM)
                expectState(PriestInPeril.BARRIER)
                locOp(
                    "pip_underground_wall_side_withportal",
                    "Pass-through",
                    near = BARRIER,
                    radius = 2,
                    expectDialogue = true,
                )
                expectHeard("It is taking all of my willpower to hold that barrier in place.")
                // Still on the mausoleum side.
                expectNear(BARRIER_NORTH, radius = 1, walkable = true)
                give("cert_blankrune", 50)
                talk("priestperiltrappedmonk2", at = DREZEL_MAUSOLEUM)
                expectHeard("How is that supposed to help me?")
                expectState(PriestInPeril.BARRIER)
                expectCarrying("cert_blankrune", 50)
            }
        )

    /** Quick guide "Starting out": Roald, the temple door, the guardian; then Roald's fury. */
    private fun PlaythroughBuilder.startingOut() {
        talk(
            "king_roald",
            at = ROALD,
            options =
                // "Yes, I think I've heard of it." is a lone option (no menu).
                listOf("I'm looking for a quest!", "Yes.", "I'll get going."),
        )
        expectState(PriestInPeril.STARTED)
        locOp(
            "priestperiltempledoorl",
            "Open",
            near = TEMPLE_DOOR,
            radius = 2,
            options = listOf("King Roald sent me to check on Drezel."),
            expectDialogue = true,
        )
        expectState(PriestInPeril.ASKED)
        locOp("trapdoor", "Open", near = TRAPDOOR, radius = 2)
        locOp("trapdoor_open", "Climb-down", near = TRAPDOOR, radius = 2)
        expectNear(MAUSOLEUM, radius = 2)
        kill("priestperilguarddog", at = GUARDIAN)
        expectState(PriestInPeril.DOG_DEAD)
        talk("king_roald", at = ROALD, options = listOf("About that job I'm doing..."))
        expectHeard("Are you a complete imbecile?")
        expectState(PriestInPeril.SENT_BACK)
    }

    /** The monuments: study them, the wrong one does nothing, the southern one swaps the key. */
    private fun PlaythroughBuilder.monuments() {
        locOp("pip_underground_door1", "Open", near = MONUMENT_GATE, radius = 2)
        locOp("priestperil_grave_base4", "Study", near = KEY_MONUMENT, radius = 1)
        useOnLoc("pipkey_gold", "priestperil_grave_base1", near = OTHER_MONUMENT, radius = 1)
        expectCarrying("pipkey_gold")
        expectNotCarrying("pipkey_iron")
        useOnLoc("pipkey_gold", "priestperil_grave_base4", near = KEY_MONUMENT, radius = 1, expectDialogue = true)
        expectHeard("You swap the Golden key for the Iron key.")
        expectCarrying("pipkey_iron")
        expectNotCarrying("pipkey_gold")
    }

    /** At MET_DREZEL with the iron key and a bucket: the well, the gate, the blessing, the coffin. */
    private fun PlaythroughBuilder.vampyre() {
        fillBucket()
        useOnLoc("pipkey_iron", "pip_prisondoor", near = CELL_GATE, radius = 2)
        expectState(PriestInPeril.UNLOCKED)
        talk("priestperiltrappedmonk", at = DREZEL_CELL)
        expectHeard("I've managed to purify this water again")
        expectCarrying("bucket_blessedwater")
        expectNotCarrying("bucket_murkywater")
        sealCoffin()
    }

    private fun PlaythroughBuilder.fillBucket() {
        useOnLoc("bucket_empty", "priestperil_well", near = WELL, radius = 2, expectDialogue = true)
        expectCarrying("bucket_murkywater")
        expectNotCarrying("bucket_empty")
    }

    private fun PlaythroughBuilder.sealCoffin() {
        useOnLoc("bucket_blessedwater", "priestperil_coffin_noanim", near = COFFIN, radius = 2, expectDialogue = true)
        expectState(PriestInPeril.SEALED)
        expectCarrying("bucket_empty")
        expectNotCarrying("bucket_blessedwater")
    }

    /** Quick guide "The River Salve": Drezel again, the mausoleum, 50 essence in two trips. */
    private fun PlaythroughBuilder.river() {
        talk("priestperiltrappedmonk", at = DREZEL_CELL)
        expectHeard("meet me down in the mausoleum")
        locOp("pip_underground_door2", "Open", near = DREZEL_GATE, radius = 2)
        talk("priestperiltrappedmonk2", at = DREZEL_MAUSOLEUM)
        expectHeard("If you could bring me fifty essence")
        expectState(PriestInPeril.BARRIER)
        give("blankrune", 25)
        talk("priestperiltrappedmonk2")
        expectHeard("I need 25 more.")
        expectNotCarrying("blankrune")
        expectState(PriestInPeril.BARRIER)
        // The count Drezel keeps survives a logout (the `pip_essence` server varp).
        relog()
        give("blankrune_high", 25)
        talk("priestperiltrappedmonk2", options = listOf(FAREWELL))
        expectComplete()
        expectNotCarrying("blankrune_high")
        expectCarrying("dagger_wolfbane")
        crossBarrier()
    }

    /**
     * Into Morytania and back (Ryan, live: Pass-through did nothing after the quest): the holy
     * barrier comes out by the Salve bridge, the east trapdoor leads back down to the corridor
     * north of the barrier. Both landings are checked against the real map's collision.
     */
    private fun PlaythroughBuilder.crossBarrier() {
        locOp("pip_underground_wall_side_withportal", "Pass-through", near = BARRIER, radius = 2)
        expectNear(BARRIER_EXIT, radius = 0, walkable = true)
        locOp("pipeastsidetrapdoor", "Open", near = EAST_TRAPDOOR, radius = 1)
        locOp("pipeastsidetrapdoor_open", "Climb-down", near = EAST_TRAPDOOR, radius = 1)
        expectNear(BARRIER_NORTH, radius = 0, walkable = true)
        locOp("pip_underground_wall_side_withportal", "Pass-through", near = BARRIER, radius = 2)
        expectNear(BARRIER_EXIT, radius = 0, walkable = true)
    }

    private companion object {
        /** Drezel's last menu after the reward (Wiki: the second option ends the chat). */
        const val FAREWELL = "And you. See you later."
        val ROALD = coords("0_50_54_22_16")
        /** Paterdomus temple's front door (west wall). */
        val TEMPLE_DOOR = CoordGrid(3408, 3489, 0)
        val STAIRS = CoordGrid(3417, 3492, 0)
        /** The mausoleum trapdoor north of the temple. */
        val TRAPDOOR = CoordGrid(3405, 3507, 0)
        val MAUSOLEUM = CoordGrid(3405, 9906, 0)
        val GUARDIAN = coords("0_53_154_13_46")
        val HOODED_MONK = coords("0_53_54_19_33")
        val DREZEL_CELL = coords("2_53_54_25_32")
        val CELL_GATE = CoordGrid(3415, 3489, 2)
        val COFFIN = CoordGrid(3413, 3486, 2)
        val MONUMENT_GATE = CoordGrid(3405, 9895, 0)
        /** The southern monument (`priestperil_grave_base4`) holds the iron key. */
        val KEY_MONUMENT = CoordGrid(3423, 9884, 0)
        val OTHER_MONUMENT = CoordGrid(3417, 9890, 0)
        val WELL = CoordGrid(3423, 9890, 0)
        val DREZEL_GATE = CoordGrid(3431, 9897, 0)
        val DREZEL_MAUSOLEUM = coords("0_53_154_48_39")
        val BARRIER = CoordGrid(3440, 9886, 0)
        /** The mausoleum corridor tile north of the barrier, where the east trapdoor lands. */
        val BARRIER_NORTH = CoordGrid(3440, 9887, 0)
        /** Where the barrier comes out: by the east trapdoor, at the west end of the Salve bridge. */
        val BARRIER_EXIT = CoordGrid(3423, 3485, 0)
        val EAST_TRAPDOOR = CoordGrid(3422, 3485, 0)
    }
}
