package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.biohazard.Biohazard
import org.rsmod.content.quests.biohazard.Biohazard.Companion.BIOHAZARD
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.framework.QuestStateMigrationScript
import org.rsmod.content.skills.agility.GenericObstacles
import org.rsmod.map.CoordGrid

/**
 * Biohazard, one step per Quick guide step.
 *
 * Not covered: Elena's start dialogue. It needs Plague City complete, and that quest's `elenaquest`
 * varp has no varbit to set, so the quest starts at state 1 (`forceState`). The pigeon cage is taken
 * from behind Jerico's house. Also not covered: the rope ladder back (Kilron), the
 * HQ's doors, the mourners' fight itself (`kill` deals one hit), the south-east Varrock gate guard
 * who takes carried vials, Guidor's bedroom door, Julie, and the wrong-vial branches of the errand
 * boys.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BiohazardPlaythroughTest {
    /** Ryan (live): just after starting, the journal struck "Speak to Jerico" (one step ahead). */
    @Test
    fun GameTestState.`biohazard journal after starting shows jerico as the current step`() =
        runPlaythrough(
            playthrough(BIOHAZARD, Biohazard::class) {
                forceState(Biohazard.STARTED)
                server("journal: Jerico current, not struck") { player ->
                    val lines = QuestJournalText.render(player, BIOHAZARD.listRow)
                    check(lines.any { it.startsWith("<col=000080>Speak to <col=800000>Jerico") }) { "$lines" }
                    check(lines.none { it.startsWith("<str>Speak to Jerico") }) { "$lines" }
                }
                forceState(Biohazard.JERICO)
                server("journal: Jerico struck at 2") { player ->
                    val lines = QuestJournalText.render(player, BIOHAZARD.listRow)
                    check(lines.any { it.startsWith("<str>Speak to Jerico") }) { "$lines" }
                }
            }
        )

    /**
     * Real OSRS values (2026-11-29): an old save is translated once at login (old 11 vials -> 12),
     * and a second login doesn't translate it again (12 would otherwise become 14).
     */
    @Test
    fun GameTestState.`biohazard old saves are translated once at login`() =
        runPlaythrough(
            playthrough(BIOHAZARD, Biohazard::class, QuestStateMigrationScript::class) {
                setVarp("biohazard", 11)
                setVarp("quest_state_migrations", 0)
                relogHere(restart = false)
                expectState(Biohazard.VIALS)
                relogHere(restart = false)
                expectState(Biohazard.VIALS)
                setVarp("biohazard", 9)
                setVarp("quest_state_migrations", 0)
                relogHere(restart = false)
                expectState(Biohazard.SAMPLES)
            }
        )

    /**
     * silent_progress_npcs.py: before the samples stage the Chemist, his errand boys and Guidor's
     * wife said nothing at all (Talk-to did nothing). Each now has its Wiki line; no state moves.
     */
    @Test
    fun GameTestState.`biohazard npcs talk before the samples stage`() =
        runPlaythrough(
            playthrough(BIOHAZARD, Biohazard::class) {
                forceState(Biohazard.FEED_THROWN)
                talk("chemist", at = coords("0_45_50_52_10"), options = listOf("No.")) // 2932,3210
                talk("gambler1", at = coords("0_45_50_48_20")) // 2928,3220
                talk("guidors_wife", at = coords("0_51_52_17_54")) // 3281,3382
                expectState(Biohazard.FEED_THROWN)
            }
        )

    /**
     * Ryan (live, 2026-11-30): b117's 3 meant "Omart met"; the real 3 is the bird feed thrown. A
     * save at our 3 goes back to the real 2 at login (bit 1), keeping its bird feed.
     */
    @Test
    fun GameTestState.`biohazard omart-met saves go back to 2 at login`() =
        runPlaythrough(
            playthrough(BIOHAZARD, Biohazard::class, QuestStateMigrationScript::class) {
                // Ryan's save (2026-11-30): varp 68 = 3, 65706 = 1, at the watchtower with feed.
                setVarp("biohazard", 3)
                setVarp("quest_state_migrations", 1) // b117: bit 0 applied
                give("birdfeed")
                pickUp("pigeons", near = PIGEON_CAGE, radius = 2)
                expectCarrying("pigeons")
                standAt(WATCHTOWER_TILE)
                relogHere(restart = false)
                expectState(Biohazard.JERICO)
                expectJournal("Stand in the corner")
                // Away from the tower the Omart bit shows: the watchtower step, not Omart again.
                standAt(coords("0_40_51_0_2")) // Omart, 2560,3266
                expectJournal("Go north to the small watchtower")
                relogHere(restart = false)
                expectState(Biohazard.JERICO)
            }
        )

    @Test
    fun GameTestState.`biohazard playthrough`() =
        runPlaythrough(
            // GenericObstacles: the HQ backyard fence's Squeeze-through (as on the live server).
            playthrough(
                BIOHAZARD,
                Biohazard::class,
                NpcHitScript::class,
                NpcDeathScript::class,
                GenericObstacles::class,
            ) {
                val elena = coords("0_40_52_32_8") // 2592,3336
                val omart = coords("0_40_51_0_2") // 2560,3266
                // Requirement: Plague City (Elena is home); see the KDoc for the start.
                setVarbit("plaguecity_elena_at_home", 1)
                // Not started: no quest wants Jerico, so he talks as an ordinary npc (Wiki).
                talk("jerico", at = coords("0_40_51_55_61"))
                expectState(0)
                talk("omart", at = omart)
                expectState(0)
                forceState(Biohazard.STARTED)
                // Quick guide 2: Jerico, north of the Ardougne church.
                talk("jerico", at = coords("0_40_51_55_61")) // 2615,3325
                expectState(Biohazard.JERICO)
                // 3: bird feed from Jerico's cupboard.
                locOp(
                    "jericoscupboardshut",
                    "Open",
                    near = CoordGrid(2611, 3326, 0),
                    radius = 0,
                    expectDialogue = true,
                )
                expectCarrying("birdfeed")
                // A pigeon cage from behind Jerico's house.
                pickUp("pigeons", near = PIGEON_CAGE, radius = 2)
                expectCarrying("pigeons")
                expectJournal("Go south-west of Ardougne Castle and speak to Omart")
                // Kilron (by the wall) has no ladder talk before the wall step: his ordinary Talk-to.
                talk("kilron", at = coords("0_39_51_60_3"))
                expectState(Biohazard.JERICO)
                // 4: Omart, by the wall south of Ardougne (OSRS keeps the state at 2).
                talk("omart", at = omart)
                expectState(Biohazard.JERICO)
                expectJournal("Go north to the small watchtower")
                // 5: at the watchtower (Ryan's tile; Quest Helper 2562,3301), bird feed used on
                // the fence (2559,3301) -> 3, then the pigeons released -> 4.
                standAt(WATCHTOWER_TILE)
                expectJournal("Stand in the corner")
                useOnLoc(
                    "birdfeed",
                    "biowatchtower",
                    near = CoordGrid(2559, 3301, 0),
                    radius = 0,
                    expectDialogue = true,
                    from = WATCHTOWER_TILE,
                )
                expectNotCarrying("birdfeed")
                expectState(Biohazard.FEED_THROWN)
                expectJournal("Click open on the pigeon cage")
                standAt(WATCHTOWER_TILE)
                heldOp("pigeons", "Open", expectDialogue = true)
                expectState(Biohazard.DISTRACTED)
                expectCarrying("pigeoncage")
                expectJournal("Equip your gas mask")
                // 6: gas mask on, Omart's rope ladder over the wall.
                give("gasmask")
                wear("gasmask")
                talk("omart", at = omart, options = listOf("Okay, lets do it."))
                expectState(Biohazard.OVER_WALL)
                // 7: squeeze through the fence into the HQ backyard, a rotten apple in the
                // mourners' stew, then back through the fence.
                locOp(
                    "mournerstewfence",
                    "Squeeze-through",
                    near = CoordGrid(2541, 3331, 0),
                    radius = 0,
                )
                give("rottenapples")
                useOnLoc(
                    "rottenapples",
                    "mournercauldron",
                    near = CoordGrid(2543, 3332, 0),
                    radius = 1,
                    expectDialogue = true,
                )
                expectState(Biohazard.STEW)
                locOp(
                    "mournerstewfence",
                    "Squeeze-through",
                    near = CoordGrid(2541, 3331, 0),
                    radius = 0,
                )
                // 8: a medical gown from Nurse Sarah's cupboard; worn, the mourner lets you in.
                locOp(
                    "bionursescupboardshut",
                    "Open",
                    near = CoordGrid(2517, 3276, 0),
                    radius = 0,
                    expectDialogue = true,
                )
                expectCarrying("doctor_gown")
                wear("doctor_gown")
                talk("mourner_armed_guard", at = coords("0_39_52_55_2")) // 2551,3330
                expectState(Biohazard.GOWN)
                // 9: the sickest mourner upstairs attacks; he drops the gate key.
                val sick = coords("1_39_51_53_59") // 2549,3323,1
                talk(
                    "mournerstew2",
                    at = sick,
                    options = listOf("Just hold your breath and count to ten."),
                )
                kill("mournerstew2", at = sick)
                expectCarrying("mournerkeytw")
                // 10: through the gate; the distillator in the crate.
                locOp("mournerquaters_gatel", "Open", near = CoordGrid(2551, 3326, 1), radius = 0)
                locOp(
                    "mournercrateup",
                    "Search",
                    near = CoordGrid(2554, 3327, 1),
                    radius = 0,
                    expectDialogue = true,
                )
                expectState(Biohazard.DISTILLATOR)
                expectCarrying("distillator")
                // 11: back to Elena: the plague sample and three vials.
                talk("elena2", at = elena)
                expectState(Biohazard.SAMPLES)
                expectNotCarrying("distillator")
                for (obj in
                    listOf("plaguesample", "ethenea", "liquid_honey", "sulphuric_broline")) {
                    expectCarrying(obj)
                }
                // 12: the Chemist in Rimmington: touch paper.
                talk(
                    "chemist",
                    at = coords("0_45_50_52_10"),
                    options = listOf("Your quest."),
                ) // 2932,3210
                expectCarrying("touch_paper")
                // 13: each errand boy gets the vial he has no reason to steal.
                val rimmington = coords("0_45_50_48_20") // 2928,3220
                val handOuts =
                    listOf(
                        Triple(
                            "gambler1",
                            "liquid_honey",
                            "You give him the vial of liquid honey...",
                        ),
                        Triple("artist1", "ethenea", "You give him the vial of ethenea..."),
                        Triple(
                            "drunk1",
                            "sulphuric_broline",
                            "You give him the vial of sulphuric broline...",
                        ),
                    )
                for ((index, handOut) in handOuts.withIndex()) {
                    val (boy, vial, option) = handOut
                    talk(boy, at = rimmington.translateX(index), options = listOf(option))
                    expectNotCarrying(vial)
                }
                // 14: they hand them back at the Dancing Donkey in south-east Varrock. Chancy and Da
                // Vinci are the Rimmington types there too (rev 243's Varrock ids are invisible); the
                // runner keeps one npc per name, so the Rimmington copies are despawned first.
                kill("gambler1", harnessOnly = true)
                kill("artist1", harnessOnly = true)
                talk("gambler1", at = coords("0_51_52_7_60")) // 3271,3388
                expectCarrying("liquid_honey")
                talk("artist1", at = coords("0_51_52_8_61")) // 3272,3389
                expectCarrying("ethenea")
                talk("drunk2", at = coords("0_51_52_4_61")) // 3268,3389
                expectCarrying("sulphuric_broline")
                expectState(Biohazard.VIALS)
                // 15: Guidor, dressed as a priest.
                // Asyff (Varrock fancy dress) hands over an old priest gown, top and bottom, for free.
                talk("tailorp", at = coords("0_51_53_17_6"), options = listOf("Do you have a spare Priest Gown?"))
                expectCarrying("priest_gown")
                expectCarrying("priest_robe")
                wear("priest_gown")
                wear("priest_robe")
                talk(
                    "guidor",
                    at = coords("0_51_52_20_55"), // 3284,3383
                    options = listOf("I've come to ask your assistance in stopping a plague."),
                )
                expectState(Biohazard.GUIDOR)
                expectNotCarrying("plaguesample")
                expectNotCarrying("touch_paper")
                // 16: Elena, then King Lathas in East Ardougne castle.
                talk("elena2", at = elena)
                expectState(Biohazard.ELENA_TOLD)
                talk(
                    "kinglathas",
                    at = coords("1_40_51_18_30"), // 2578,3294,1
                    options = listOf("I don't think so."),
                )
                expectComplete()
            }
        )

    /** The journal's current (dark blue) line, as the modal renders it, contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val lines = QuestJournalText.render(player, BIOHAZARD.listRow)
            val current = lines.lastOrNull { it.startsWith("<col=000080>") }?.replace(Regex("<[^>]+>"), "")
            check(current != null && current.contains(text)) {
                "journal current line is '$current', expected '$text' (at ${player.coords})"
            }
        }
    }

    private companion object {
        /** Where Ryan stood when the cage wouldn't open (b117's watchtower was 30 tiles south). */
        val WATCHTOWER_TILE = CoordGrid(2562, 3300, 0)

        /** Jerico's pigeon cage behind his house: the quest's own `pigeons` spawn (objs.toml). */
        val PIGEON_CAGE = coords("0_40_51_56_58")
    }
}
