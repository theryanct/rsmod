package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.pets.Pets
import org.rsmod.content.quests.digsite.DigSite
import org.rsmod.content.quests.digsite.DigSiteActivities
import org.rsmod.content.quests.digsite.DigSite.Companion.DIG_SITE
import org.rsmod.map.CoordGrid

/**
 * The Dig Site, one step per OSRS Wiki Quick guide step, through the three exams (stage 7, the
 * level 3 certificate). An exam's right answer is only offered once its student has told you it,
 * so the failed first sitting picks the wrong answers that are shown instead.
 *
 * Then "Helping the expert" to completion: the invitation, a workman, mixing the compound, the west
 * winch, blowing the bricks, the stone tablet back to Terry.
 *
 * Driven finds: the special cup (a tray, tea for the panning guide, panning and the tray's search),
 * the talisman (the south cupboard's specimen jar, then a level 3 dig), the ground charcoal (a
 * specimen tray's charcoal, then the pestle and mortar) and the arcenia root (picked in the bricked
 * chamber). Each find roll is pinned.
 *
 * Not driven: the other finds (the teddy's bush, the opal, stealing the skull: given here), the
 * cup of tea, pestle and mortar and specimen brush (brought), and
 * the chemicals' sources (the barrel, Doug's chest key and the chest: given here).
 */
@Execution(ExecutionMode.SAME_THREAD)
class DigSitePlaythroughTest {
    @Test
    fun GameTestState.`dig site playthrough`() =
        runPlaythrough(
            // Pets: strict runs every live script, so the digs' skill-pet rolls come first there;
            // loaded here too, so both modes roll the same (as Ratcatchers).
            playthrough(DIG_SITE, DigSite::class, DigSiteActivities::class, Pets::class) {
                // Requirements: 25 Thieving, 10 Agility, 10 Herblore.
                setLevel("thieving", 25)
                setLevel("agility", 10)
                setLevel("herblore", 10)
                // Starting out: an examiner at the Exam Centre.
                talk("examiner", at = EXAMINER, options = listOf("Can I take an exam?", "Yes."))
                expectState(1)
                expectCarrying("digplainletter")
                // Curator Haig Halen stamps the letter.
                talk("curator", at = CURATOR)
                expectState(1)
                expectVarbit("itcuratorletter", 1)
                expectNotCarrying("digplainletter")
                expectCarrying("recommendedletter")
                // Back to the examiner: the letter is taken and the first exam is failed.
                // Without the students' answers only the wrong answers are offered: fail all three.
                talk(
                    "examiner",
                    options =
                        listOf(
                            "The study of planets and the history of the worlds.",
                            "Magic users, miners and their escorts.",
                            "Rubber chickens to be worn on the head at all times.",
                        ),
                )
                expectState(2)
                expectNotCarrying("recommendedletter")
                expectNotCarrying("level1certificate")
                // Lost and found: each student is asked, then handed their find.
                talk("student2", at = STUDENT_TEDDY)
                give("rock_sample3")
                talk("student2")
                expectNotCarrying("rock_sample3")
                talk("student3", at = STUDENT_CUP)
                // The special cup: a tray from the dig site, tea for the panning guide, then pan
                // and search the tray. The cup is the 17-19 share of the panning table (40 shares).
                pickUp("tray_empty", near = PANNING_TRAY, radius = 2)
                give("cup_of_tea") // Brought (not under test).
                talk("panning_guide", at = PANNING_GUIDE)
                expectNotCarrying("cup_of_tea")
                locOp("panning_point", "Pan", near = PANNING_POINT, radius = 2)
                expectCarrying("tray_mud")
                pinRandom(17)
                heldOp("tray_mud", "Search", expectDialogue = true)
                expectCarrying("rock_sample2")
                talk("student3")
                expectNotCarrying("rock_sample2")
                talk("student1", at = STUDENT_SKULL)
                give("rock_sample1")
                talk("student1")
                expectNotCarrying("rock_sample1")
                // The first exam again, with the students' answers.
                talk(
                    "examiner",
                    options =
                        listOf(
                            "Yes, I certainly am.",
                            "The study of the earth, its contents and history.",
                            "All that have passed the appropriate Earth Sciences exam.",
                            "Gloves and boots to be worn at all times; proper tools must be used.",
                        ),
                )
                expectState(3)
                expectCarrying("level1certificate")
                expectCarrying("trowel")
                // The second exam's answers from the three students.
                talk("student1")
                talk("student2")
                talk("student3")
                // Interruption: close the second exam at its first question. No certificate, no
                // stage change; the re-sit passes.
                talkAndClose(
                    "examiner",
                    closeAfter = 5,
                    options = listOf("I am ready for the next exam."),
                )
                expectState(3)
                expectNotCarrying("level2certificate")
                talk(
                    "examiner",
                    options =
                        listOf(
                            "I am ready for the next exam.",
                            "Samples taken in rough form; kept only in sealed containers.",
                            "Finds must be carefully handled, and gloves worn.",
                            "Always handle with care; strike cleanly on its cleaving point.",
                        ),
                )
                expectState(4)
                expectCarrying("level2certificate")
                // The third exam's answers; the purple-skirt student wants an opal first.
                talk("student1")
                talk("student3")
                talk("student2")
                give("opal")
                talk("student2")
                expectNotCarrying("opal")
                expectState(4)
                talk(
                    "examiner",
                    options =
                        listOf(
                            "I am ready for the last exam...",
                            "Samples cleaned, and carried only in specimen jars.",
                            "Brush carefully and slowly using short strokes.",
                            "Handle bones very carefully and keep them away from other samples.",
                        ),
                )
                expectState(5)
                expectCarrying("level3certificate")
                expectCarrying("level1certificate")
                expectCarrying("level2certificate")
                // Helping the expert: a specimen jar from the Exam Centre's south cupboard, then the
                // level 3 dig (trowel, brush and jar) turns up the talisman, the table's first share
                // (20 shares). The brush is pickpocketed from a workman (thieving: not under test).
                locOp("qip_digsite_cupboardshut", "Open", near = SOUTH_CUPBOARD, radius = 1)
                locOp("qip_digsite_cupboardopen", "Search", near = SOUTH_CUPBOARD, radius = 1, expectDialogue = true)
                expectCarrying("specimen_jar")
                give("specimen_brush")
                // The dig's Mining XP rolls for the Rock golem first (Pets: every xp gain in a pet's
                // skill rolls, 0 = the pet): pinned 1, no pet; then the find, 0.
                pinRandom(1, 0)
                useOnLoc("trowel", "digdugupsoil2", near = TALISMAN_SOIL, radius = 1, expectDialogue = true)
                expectCarrying("digtalisman")
                talk("archaeological_expert", at = TERRY)
                expectCarrying("digexpertscroll")
                // A workman takes the invitation: the shafts are open.
                useOnNpc("digexpertscroll", "digworkman1", at = WORKMAN)
                expectNotCarrying("digexpertscroll")
                // The compound: the barrel's and chest's chemicals are given; the charcoal comes
                // from a specimen tray (the jar is still carried; the tray table's third share: coins,
                // dagger, charcoal, weight 1 each), is ground with a pestle and mortar (brought),
                // then mixed by hand.
                give("nitroglycerin")
                give("ammonium_nitrate")
                expectCarrying("specimen_jar")
                // The search's Mining XP rolls for the Rock golem first (as the dig): 1, no pet; then
                // the find, 2.
                pinRandom(1, 2)
                locOp("specimen_tray", "Search", near = SPECIMEN_TRAY, radius = 1)
                expectCarrying("charcoal")
                give("pestle_and_mortar")
                useOnHeld("pestle_and_mortar", "charcoal")
                expectCarrying("ground_charcoal")
                useOnHeld("nitroglycerin", "ammonium_nitrate")
                useOnHeld("precharcoalmixture", "ground_charcoal")
                // Down the west winch to the bricked chamber.
                give("rope")
                give("tinderbox")
                useOnLoc("rope", "digwinch1", near = WEST_WINCH)
                locOp("digwinch1", "Operate", near = WEST_WINCH)
                expectNear(WEST_CHAMBER_BRICKED, radius = 4)
                // The arcenia root growing in the chamber completes the compound.
                pickUp("arcenia_root", near = ARCENIA_ROOT, radius = 2)
                useOnHeld("postcharcoalmixture", "arcenia_root")
                expectCarrying("digcompound")
                // Pour the compound on the bricks and light it.
                useOnLoc("digcompound", "digblastbrick", near = BRICKS, expectDialogue = true)
                useOnLoc("tinderbox", "digblastbrick", near = BRICKS, expectDialogue = true)
                expectState(DigSite.BLOWN)
                // The stone tablet in the opened chamber, back up the rope, and to Terry.
                locOp("qip_digsite_zaros_stone_tablet_01", "Take", near = TABLET)
                expectCarrying("zarosstonetablet")
                locOp("winchladder2", "Climb-up", near = WEST_CHAMBER_OPEN, radius = 16)
                talk("archaeological_expert", at = TERRY)
                expectComplete()
                expectNotCarrying("zarosstonetablet")
                expectCarrying("gold_bar", 2)
            }
        )

    /** Declining the examiner's start prompt leaves the quest unstarted and no letter. */
    @Test
    fun GameTestState.`dig site declined start`() =
        runPlaythrough(
            playthrough(DIG_SITE, DigSite::class, DigSiteActivities::class) {
                talk("examiner", at = EXAMINER, options = listOf("Can I take an exam?", "No."))
                expectState(0)
                expectNotCarrying("digplainletter")
            }
        )

    private companion object {
        val EXAMINER = coords("0_52_52_36_14")
        val CURATOR = coords("0_50_53_56_56")
        /** student1 wants the animal skull, student2 the teddy, student3 the special cup. */
        val STUDENT_SKULL = coords("0_52_53_35_5")
        val STUDENT_TEDDY = coords("0_52_53_20_32")
        val STUDENT_CUP = coords("0_52_53_42_24")
        val TERRY = coords("0_52_52_25_7")
        val WORKMAN = coords("0_52_53_37_37")
        /** The Zaros stone tablet in the opened chamber (map). */
        val TABLET = coords("0_52_152_45_18")
        /** Wiki map / DigSiteActivities: the west winch, the bricked chamber, the opened one. */
        val WEST_WINCH = coords("0_52_53_24_24")
        val WEST_CHAMBER_BRICKED = coords("0_52_153_41_35")
        val BRICKS = coords("0_52_153_50_32")
        val WEST_CHAMBER_OPEN = coords("0_52_152_41_35")
        /** The empty panning tray's world spawn (worldspawns objs.toml; Quest Helper takeTray 3369,3378). */
        val PANNING_TRAY = coords("0_52_52_41_50")
        /** A specimen tray (OSRS Wiki "Specimen tray" map pin 3353,3386). */
        val SPECIMEN_TRAY = CoordGrid(3353, 3386, 0)
        /** The panning guide's world spawn (npcs_members_infobox.toml). */
        val PANNING_GUIDE = coords("0_52_52_48_51")
        /** Quest Helper panWater: the panning point in the river. */
        val PANNING_POINT = CoordGrid(3384, 3381, 0)
        /** Quest Helper getJar: the Exam Centre's south wall cupboard (DigLocs: the specimen jar one). */
        val SOUTH_CUPBOARD = CoordGrid(3355, 3332, 0)
        /** Quest Helper digForTalisman: the north-east level 3 soil (DigSiteActivities.digLevel 3370-3378, 3437-3443). */
        val TALISMAN_SOIL = CoordGrid(3374, 3438, 0)
        /** An arcenia root in the bricked west chamber: the quest's own spawn (objs.toml). */
        val ARCENIA_ROOT = coords("0_52_153_36_36")
    }
}
