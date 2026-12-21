package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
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
    @Test
    fun GameTestState.`mage arena i playthrough`() =
        runPlaythrough(
            playthrough(MAGE_ARENA_I, MageArena::class, TempSpawnsScript::class) {
                setLevel("magic", 60)
                // Kolodion hits back in strict play (god spells up to 20, and poisonous: Wiki Kolodion infobox), and a
                // starting-level player died there (B4 strict run 50774040529 step 4). The Wiki's recommended player:
                // Combat 55 (Mage Arena I infobox) and 37 Prayer for Protect from Magic (Kolodion, Strategy). With 60
                // Magic, 55 Hitpoints and 40 Defence make combat level 57.
                setLevel("hitpoints", 55)
                setLevel("defence", 40)
                setLevel("prayer", 37)
                // Those levels alone still died in strict (run 50780100826: poisoned, then dead before the second talk).
                // The Wiki's strategy is to protect: Protect from Magic stops his spells and their poison
                // (KolodionFightTest "50 spells against the prayer"). combat = true loads the prayer tab.
                combat = true
                pray("protect_from_magic")
                talk(
                    "arenamage1",
                    at = KOLODION,
                    options = listOf("Can I fight here?", "Yes indeedy.", "Okay, let's fight."),
                )
                expectState(MageArena.FIRST_FORM)
                // The relog after the start despawns his form (TempSpawns); talking to him again
                // restarts the duel at the current form, as in game. Each next form spawns on the kill.
                npcOp("arenamage1", "Talk-to", at = KOLODION, expectDialogue = false)
                idle(2)
                for ((index, form) in FORMS.withIndex()) {
                    // Each new form's relog (DoD mid-relog) despawns it: Kolodion restarts the duel.
                    if (index > 0) {
                        npcOp("arenamage1", "Talk-to", at = KOLODION, expectDialogue = false)
                        idle(2)
                    }
                    npcKilled(form, at = FORM_SPAWN, scripted = true)
                }
                expectState(MageArena.DEFEATED)
                locOp("magearena_waterportal1", "Step-into", near = BANK)
                locOp("magearena_statue_saradomin", "Pray-at", near = SARADOMIN_STATUE)
                expectCarrying("saradomin_cape")
                talk("magearena_guardian", at = GUARDIAN)
                expectState(MageArena.STAFF)
                expectCarrying("saradomin_staff")
                locOp("magearena_waterportal2", "Step-into", near = CHAMBER, radius = 16)
                talk("arenamage1", at = KOLODION, options = listOf("I think I've had enough for now."))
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
        val FORM_SPAWN = CoordGrid(3106, 3938, 0)
        val BANK = CoordGrid(2538, 4716, 0)
        val CHAMBER = CoordGrid(2508, 4689, 0)
        /**
         * The god statues are 31 tiles north of the chamber's exit pool (cache map: Saradomin
         * 2500,4720, Guthix 2507,4723, Zamorak 2516,4720; pools 2541,4719 bank / 2508,4686
         * chamber, the Wiki's map-26 pins shifted by +576, +5640, as is the guardian at 2508,4696).
         */
        val SARADOMIN_STATUE = CoordGrid(2500, 4720, 0)
        val FORMS = listOf("kolhuman", "kologre", "kolspider", "kolethereal", "koldemon")
    }
}
