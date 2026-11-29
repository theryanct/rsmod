package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.content.quests.restlessghost.RestlessGhost
import org.rsmod.content.quests.restlessghost.RestlessGhost.Companion.RESTLESS_GHOST
import org.rsmod.content.quests.runemysteries.RuneMysteries
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.sheepshearer.SheepShearer
import org.rsmod.content.quests.sheepshearer.SheepShearer.Companion.SHEEP_SHEARER

/**
 * F2P quests played from scratch, one step per OSRS Wiki Quick guide step. Npc coords are the world
 * spawns (`npcs.toml`); option labels are the menus the quest's transcript shows.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class F2pPlaythroughTest {
    @Test
    fun GameTestState.`cooks assistant playthrough`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                val cook = coords("0_50_50_8_15")
                // Quick guide 1: talk to the Cook in Lumbridge Castle's kitchen.
                talk(
                    "cook",
                    at = cook,
                    options =
                        listOf(
                            "What's wrong?",
                            "Yes.",
                            "Actually, I know where to find this stuff.",
                        ),
                )
                expectState(1)
                // Talking again empty-handed keeps the quest where it is.
                talk("cook", options = listOf("I'll get right on it."))
                expectState(1)
                // Quick guide 2-4: an egg, a bucket of milk and a pot of flour.
                give("egg")
                give("bucket_milk")
                give("pot_flour")
                // Quick guide 5: hand them in.
                talk("cook")
                expectComplete()
            }
        )

    /** The Quick guide's route: gather first, then one conversation starts and finishes it. */
    @Test
    fun GameTestState.`cooks assistant quick guide route`() =
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                give("egg")
                give("bucket_milk")
                give("pot_flour")
                talk("cook", at = coords("0_50_50_8_15"), options = listOf("What's wrong?", "Yes."))
                expectComplete()
            }
        )

    @Test
    fun GameTestState.`sheep shearer playthrough`() =
        runPlaythrough(
            playthrough(SHEEP_SHEARER, SheepShearer::class) {
                val fred = coords("0_49_51_53_9")
                // Quick guide 1: talk to Fred the Farmer (he hands over shears).
                talk(
                    "fred_the_farmer",
                    at = fred,
                    options = listOf("I'm looking for a quest.", "Yes."),
                )
                expectState(1)
                expectCarrying("shears")
                // Quick guide 2-3: shear sheep, spin 20 balls of wool; hand in over two visits.
                give("ball_of_wool", 5)
                talk("fred_the_farmer")
                expectState(6)
                give("ball_of_wool", 15)
                talk(
                    "fred_the_farmer",
                    options = listOf("I need to talk to you about shearing these sheep!"),
                )
                expectComplete()
                expectCarrying("coins", 60)
            }
        )

    /*
     * BUG (dialogue runner / transcript): QuestDialogueRunner only groups *consecutive* option
     * nodes into a menu. In restless_ghost.dialogue a node sits between the options of two menus
     * (Aereck's "Take care travelling..." line between "Yes" and "No"; Urhney's "Father Urhney
     * hands you an amulet." box between "He's got a ghost haunting his graveyard." and "You mean
     * he gets himself into lots of problems?"), so each menu splits into lone options that run
     * without being shown: the quest starts without the "Start The Restless Ghost quest?" prompt
     * and Urhney's follow-up menu never appears. OSRS (Quick guide) shows both menus. Fix the
     * transcript indentation (or the runner's grouping), then re-enable. Until then the coffin,
     * altar, wear and OpU steps below are not exercised.
     */
    @Disabled("Restless Ghost: start prompt and Urhney menu split into auto-picked lone options")
    @Test
    fun GameTestState.`the restless ghost playthrough`() =
        runPlaythrough(
            playthrough(RESTLESS_GHOST, RestlessGhost::class) {
                val ghost = coords("0_50_49_50_57")
                val towerBasement = coords("0_48_149_31_35")
                // Quick guide 1: Father Aereck in the Lumbridge church.
                talk(
                    "father_aereck",
                    at = coords("0_50_50_44_6"),
                    options = listOf("I'm looking for a quest!", "Yes"),
                )
                expectState(1)
                // Quick guide 2: Father Urhney in the Lumbridge Swamp hands over the amulet.
                talk(
                    "father_urhney",
                    at = coords("0_49_49_10_38"),
                    options =
                        listOf(
                            "Father Aereck sent me to talk to you.",
                            "He's got a ghost haunting his graveyard.",
                        ),
                )
                expectState(2)
                expectCarrying("amulet_of_ghostspeak")
                // Quick guide 3: wear the amulet and talk to the ghost by the coffin.
                wear("amulet_of_ghostspeak")
                expectState(2)
                talk(
                    "ghostx",
                    at = ghost,
                    options = listOf("Yep, now tell me what the problem is."),
                )
                expectState(3)
                // Quick guide 4: search the altar in the Wizards' Tower basement for the skull.
                locOp("restless_ghost_altar_skull", "Search", near = towerBasement, radius = 24)
                expectState(4)
                expectCarrying("ghostskull")
                // Quick guide 5: back at the coffin, open it and use the skull on it.
                locOp("shutghostcoffin", "Open", near = ghost, radius = 6)
                useOnLoc(
                    "ghostskull",
                    "openghostcoffin",
                    near = ghost,
                    radius = 6,
                    expectDialogue = true,
                )
                expectComplete()
            }
        )

    @Test
    fun GameTestState.`rune mysteries playthrough`() =
        runPlaythrough(
            playthrough(RUNE_MYSTERIES, RuneMysteries::class) {
                // The world spawns the op-less multinpc base `head_wizard` (see forwardBase).
                val sedridor = coords("0_48_149_31_35")
                // Quick guide 1: Duke Horacio, Lumbridge Castle first floor.
                talk(
                    "duke_of_lumbridge",
                    at = coords("1_50_50_10_24"),
                    options = listOf("Have you any quests for me?", "Yes."),
                )
                expectState(1)
                expectCarrying("air_talisman")
                // Quick guide 2: Archmage Sedridor, Wizards' Tower basement. (The guide skips the
                // lore with "Actually, I'm not interested."; that route is the disabled test
                // below. "Go ahead." is the other valid route.)
                talk(
                    "head_wizard",
                    at = sedridor,
                    options = listOf("Okay, here you are.", "Go ahead.", "Yes, certainly."),
                )
                expectState(3)
                expectCarrying("research_package")
                // Quick guide 3: Aubury's rune shop in Varrock. Regression (Ryan 2026-11-28): his
                // Talk-to must run the quest step while the package is held, not Runecraft's teleport.
                talk(
                    "aubury_2op",
                    at = coords("0_50_53_53_10"),
                    options =
                        listOf("I've been sent here with a package for you.", "No, thank you."),
                )
                expectState(5)
                expectCarrying("research_notes")
                // Quick guide 4: back to Sedridor with the notes.
                talk("head_wizard", options = listOf("I'd better get going."))
                expectComplete()
                expectCarrying("air_talisman")
            }
        )

    /*
     * BUG (Rune Mysteries, transcript): the Quick guide's route answers Sedridor with "Actually,
     * I'm not interested." then "Yes, certainly.". In rune_mysteries.dialogue that branch's
     * "Yes, certainly." holds only `action above` (the Wiki's shorthand for "as the Go ahead
     * branch"), so the runner hands out no research package and the state stays 1: a player who
     * skips the lore can never continue. Fix: give that branch the package lines (or a hook that
     * runs the Go-ahead "Yes, certainly." branch), then re-enable.
     */
    @Disabled("Rune Mysteries: 'Actually, I'm not interested.' route hands out no package")
    @Test
    fun GameTestState.`rune mysteries quick guide route`() =
        runPlaythrough(
            playthrough(RUNE_MYSTERIES, RuneMysteries::class) {
                talk(
                    "duke_of_lumbridge",
                    at = coords("1_50_50_10_24"),
                    options = listOf("Have you any quests for me?", "Yes."),
                )
                expectState(1)
                talk(
                    "head_wizard",
                    at = coords("0_48_149_31_35"),
                    options =
                        listOf(
                            "Okay, here you are.",
                            "Actually, I'm not interested.",
                            "Yes, certainly.",
                        ),
                )
                expectState(3)
                expectCarrying("research_package")
            }
        )

    /*
     * BUG (Imp Catcher): the world spawns `wizard_mizgog` (npcs.toml), a multinpc base, but
     * ImpCatcher binds Talk-to only on its variants `wizard_mizgog_quest` / `wizard_mizgog_post`.
     * NpcInteractions resolves the trigger on the variant, yet the op event is published under the
     * spawned npc's id (NpcEvents.Op uses npc.id), where nothing listens: clicking Talk-to on
     * Mizgog does nothing, so the quest cannot be started. Fix: forward the base's op
     * (`QuestTalk.forwardBase`, as Rune Mysteries does for `head_wizard`). Re-enable after.
     */
    @Disabled("Imp Catcher: Talk-to bound on wizard_mizgog variants, spawn is the op-less base")
    @Test
    fun GameTestState.`imp catcher playthrough`() =
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class) {
                // Quick guide 1: Wizard Mizgog, top floor of the Wizards' Tower.
                talk(
                    "wizard_mizgog",
                    at = coords("2_48_49_32_28"),
                    options = listOf("Give me a quest please.", "Yes."),
                )
                expectState(1)
                // Quick guide 2: the four beads (dropped by imps).
                give("red_bead")
                give("yellow_bead")
                give("black_bead")
                give("white_bead")
                // Quick guide 3: hand them in.
                talk("wizard_mizgog")
                expectComplete()
                expectCarrying("amulet_of_accuracy")
            }
        )
}
