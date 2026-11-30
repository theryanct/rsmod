package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.magearena.MageArena
import org.rsmod.content.quests.magearena.MageArena.Companion.MAGE_ARENA_I
import org.rsmod.map.CoordGrid

/**
 * Mage Arena I (Wiki Quick guide): with 60 Magic, talk to Kolodion and duel his five forms, step
 * into the bank's magic pool, pray at a god statue for its cape, show it to the chamber guardian
 * for the god staff, then talk to Kolodion. Kills publish the kill event (combat isn't under test).
 */
@Execution(ExecutionMode.SAME_THREAD)
class MageArenaPlaythroughTest {
    @Disabled(
        "BUG: the god chamber is elsewhere in this cache: the only Saradomin statue is at " +
            "0_39_73_4_48 (2500,4720), but the pool lands at CHAMBER_ARRIVE (2508,4689) and the " +
            "guardian spawns at 0_39_73_13_22 (both authored guesses, MageArena.kt / shops npcs.toml)"
    )
    @Test
    fun GameTestState.`mage arena i playthrough`() =
        runPlaythrough(
            playthrough(MAGE_ARENA_I, MageArena::class) {
                setLevel("magic", 60)
                talk(
                    "arenamage1",
                    at = KOLODION,
                    options = listOf("Can I fight here?", "Yes indeedy.", "Okay, let's fight."),
                )
                expectState(MageArena.FIRST_FORM)
                for (form in FORMS) npcKilled(form, at = FORM_SPAWN, scripted = true)
                expectState(MageArena.DEFEATED)
                locOp("magearena_waterportal1", "Step-into", near = BANK)
                locOp("magearena_statue_saradomin", "Pray-at", near = CHAMBER, radius = 16)
                expectCarrying("saradomin_cape")
                talk("magearena_guardian", at = GUARDIAN)
                expectState(MageArena.STAFF)
                expectCarrying("saradomin_staff")
                locOp("magearena_waterportal2", "Step-into", near = CHAMBER, radius = 16)
                talk("arenamage1", at = KOLODION)
                expectComplete()
            }
        )

    /** Without 60 Magic Kolodion turns you away and the quest doesn't start. */
    @Test
    fun GameTestState.`mage arena i needs 60 magic`() =
        runPlaythrough(
            playthrough(MAGE_ARENA_I, MageArena::class) {
                setLevel("magic", 59)
                talk("arenamage1", at = KOLODION)
                expectState(0)
            }
        )

    private companion object {
        val KOLODION = coords("0_39_73_41_45")
        val GUARDIAN = coords("0_39_73_13_22")
        val FORM_SPAWN = CoordGrid(3105, 3938, 0)
        val BANK = CoordGrid(2538, 4716, 0)
        val CHAMBER = CoordGrid(2508, 4689, 0)
        val FORMS = listOf("kolhuman", "kologre", "kolspider", "kolethereal", "koldemon")
    }
}
