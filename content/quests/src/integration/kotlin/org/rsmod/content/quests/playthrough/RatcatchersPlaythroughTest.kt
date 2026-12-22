package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.generic.locs.ladders.LadderFallback
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.content.other.pets.PetHooks
import org.rsmod.content.other.pets.Pets
import org.rsmod.content.other.pets.petKey
import org.rsmod.content.quests.gertrudescat.GertrudesCat
import org.rsmod.content.quests.gertrudescat.GertrudesCat.Companion.GERTRUDES_CAT
import org.rsmod.content.quests.ratcatchers.RatPits
import org.rsmod.content.quests.ratcatchers.Ratcatchers
import org.rsmod.content.quests.ratcatchers.Ratcatchers.Companion.RATCATCHERS
import org.rsmod.content.quests.ratcatchers.RatcatchersFelkrash
import org.rsmod.content.quests.ratcatchers.RatcatchersJack
import org.rsmod.content.quests.ratcatchers.RatcatchersJoe
import org.rsmod.content.quests.ratcatchers.RatcatchersMansion
import org.rsmod.content.quests.thefeud.TheFeud
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * Ratcatchers, part 1 (stages 0-20): Gertrude, Grimesquit and Phingspet, the cat's 8 sewer rats
 * (7 set up server-side, the 8th caught with Chase Vermin) and the rat pole.
 */
class RatcatchersPlaythroughTest {
    @Test
    fun GameTestState.`gertrude does not start it before its requirements`() =
        runPlaythrough(
            playthrough(RATCATCHERS, Ratcatchers::class, GertrudesCat::class, Pets::class) {
                completeOtherQuest(GERTRUDES_CAT)
                give(CAT)
                // Gertrude's Cat's post-quest talk runs instead; Ratcatchers stays unstarted.
                talk("gertrude_post", at = GERTRUDE, options = listOf("I'll be off. See you another time."))
                expectState(0)
            }
        )

    @Test
    fun GameTestState.`part 1 gertrude, the sisters and the cat's rats`() {
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(RATCATCHERS, Ratcatchers::class, GertrudesCat::class, Pets::class) {
                completeOtherQuest(GERTRUDES_CAT)
                completeOtherQuest(ICTHLARINS)
                completeOtherQuest(GIANT_DWARF)
                give(CAT)
                talk("gertrude_post", at = GERTRUDE, options = listOf("Yes.", "I'll be off. See you another time."))
                expectState(Ratcatchers.TOLD)

                standAt(SISTERS.translate(0, -2), teleport = true)
                heldOp(CAT, "Drop", expectDialogue = false)
                idle(2)
                talk("vc_grimesquit", at = SISTERS)
                expectState(Ratcatchers.TASK_SET)

                setVarbit("ratcatch_ometer", Ratcatchers.RATS_NEEDED - 1)
                server("a sewer rat beside the cat") { _ ->
                    val scope = world!!
                    val rat = scope.npcTypes.values.first { it.internalName == "rat" }
                    scope.allocZoneCollision(RAT)
                    scope.spawnNpc(RAT, rat)
                }
                server("one cat follows the player") { player ->
                    // The runner relogs (new slot) while the cat follows: exactly one cat may be left.
                    val cats =
                        world!!.npcRepo.findAll(ZoneKey.from(player.coords), 2).filter { it.type.internalName == "growncat" }.toList()
                    check(cats.size == 1) {
                        "growncats after relog: ${cats.map { "${it.slotId}@${it.coords} del=${it.lifecycleDelCycle}" }}; " +
                            "player slot ${player.slotId} uid ${player.uid.packed} at ${player.coords}"
                    }
                    // The follower map
                    // must hold this cat under the player's pet key after the relog.
                    val owned = PetHooks.follower(player)
                    check(owned === cats.single()) {
                        "cat not the player's follower after relog: follower=${owned?.let { "${it.slotId}@${it.coords}" }} " +
                            "cat=${cats.single().slotId}; userId=${runCatching { player.userId }.getOrNull()} " +
                            "petKey=${player.petKey} uid=${player.uid.packed}"
                    }
                }
                pinRandom(0) // the cat's catch roll: 0 catches it
                npcOp("growncat", "Chase", at = SISTERS.translate(0, -2), scripted = true) // opens "Upon catching the 8th rat"
                idle(6)
                expectState(Ratcatchers.RATS_CAUGHT)

                talk("vc_grimesquit", at = SISTERS)
                expectState(Ratcatchers.SENT_TO_JIMMY)
                expectCarrying("vc_rat_pole")
            }
        ) {
            world = this
        }
    }

    @Test
    fun GameTestState.`part 2 jimmy, the mansion and the six rats`() {
        runPlaythrough(
            playthrough(RATCATCHERS, Ratcatchers::class, RatcatchersMansion::class, GertrudesCat::class, Pets::class) {
                completeOtherQuest(GERTRUDES_CAT)
                completeOtherQuest(ICTHLARINS)
                completeOtherQuest(GIANT_DWARF)
                setVarbit("ratcatch_var", Ratcatchers.SENT_TO_JIMMY)
                give(CAT)
                standAt(JIMMY.translate(0, -1), teleport = true)
                heldOp(CAT, "Drop", expectDialogue = false)
                idle(2)
                talk("vc_jimmy_dazzler", at = JIMMY)
                expectState(RatcatchersMansion.DIRECTED)
                expectCarrying("ratcatchers_party_directions")

                heldOp("ratcatchers_party_directions", "Read", options = listOf("Follow the directions to the house."))
                idle(2)
                expectNear(RatcatchersMansion.ENTRY, radius = 0)

                standAt(TRELLIS_OUTSIDE, teleport = true)
                locOp("vc_trellis_base", "Climb-up", near = TRELLIS, radius = 1)
                idle(2)
                expectState(RatcatchersMansion.CATCHING)
                expectNear(TRELLIS_TOP, radius = 0)

                // Five rats already caught; the sixth (in the kitchen below the ladder) ends the task.
                for (i in 1..5) setVarbit("vc_raton_off$i", 1)
                standAt(LAST_RAT.translate(0, -2), teleport = true)
                idle(3)
                pinRandom(0) // the catch roll: 0 is under the cat's 75%
                npcOp("growncat", "Chase", at = LAST_RAT.translate(0, -2), scripted = true) // opens "After catching the final rat"
                idle(6)
                expectState(Ratcatchers.MANOR_CLEARED)

                standAt(JIMMY.translate(0, -1), teleport = true)
                idle(3)
                talk("vc_jimmy_dazzler", at = JIMMY)
                expectState(Ratcatchers.SENT_TO_JACK)
                expectCarrying("ratpits_manual")
            }
        )
    }

    @Test
    fun GameTestState.`a guard who sees you sends you back, the rats stay caught`() {
        runPlaythrough(
            playthrough(RATCATCHERS, Ratcatchers::class, RatcatchersMansion::class, GertrudesCat::class, Pets::class) {
                completeOtherQuest(GERTRUDES_CAT)
                completeOtherQuest(ICTHLARINS)
                completeOtherQuest(GIANT_DWARF)
                setVarbit("ratcatch_var", Ratcatchers.SENT_TO_JIMMY)
                setVarbit("vc_raton_off1", 1)
                give(CAT)
                standAt(JIMMY.translate(0, -1), teleport = true)
                heldOp(CAT, "Drop", expectDialogue = false)
                idle(2)
                talk("vc_jimmy_dazzler", at = JIMMY)
                expectState(RatcatchersMansion.DIRECTED)
                heldOp("ratcatchers_party_directions", "Read", options = listOf("Follow the directions to the house."))
                idle(2)
                // On the south-west guard's own tile (his first stop): seen without a line-of-sight
                // check (test zones have no collision).
                standAt(SOUTH_WEST_GUARD, teleport = true)
                idle(3)
                expectNear(RatcatchersMansion.ENTRY, radius = 0)
                expectVarbit("vc_raton_off1", 1)
            }
        )
    }

    @Test
    fun GameTestState.`part 3 hooknosed jack, the poisoned rat holes, pox and the king rat`() {
        runPlaythrough(
            playthrough(RATCATCHERS, Ratcatchers::class, RatcatchersJack::class, Pets::class, LadderFallback::class, TransportFallback::class) {
                setVarbit("ratcatch_var", RatcatchersJack.SENT_TO_JACK)
                give("vial_empty")
                give("kwuarm")
                give("red_spiders_eggs")
                give("cheese", 4)
                talk("vc_hooknosed_jack", at = JACK)
                expectState(RatcatchersJack.POISONING)
                talk("vc_hooknosed_jack", at = JACK, options = listOf("Can you make me some rat poison?"))
                expectCarrying("rat_poison")

                repeat(4) { useOnHeld("rat_poison", "cheese") }
                expectCarrying("ratcatchers_poisonedcheese")
                // Up the warehouse's real ladder, as a player climbs it (B4 strict run 50774040529 step 16: the loft
                // tile the test stood on has no way out to the rat holes).
                locOp("fai_varrock_ladder", "Climb-up", near = LADDER, radius = 2)
                expectLevel(1)
                for ((i, hole) in RAT_HOLES.withIndex()) {
                    useOnLoc("ratcatchers_poisonedcheese", "ratcatchers_rathole${i + 1}", near = hole, radius = 1)
                }
                expectState(RatcatchersJack.RATS_POISONED)

                locOp("fai_varrock_laddertop", "Climb-down", near = LADDER_TOP, radius = 2)
                expectLevel(0)
                standAt(JACK.translate(0, -1), teleport = true)
                talk("vc_hooknosed_jack", at = JACK)
                expectState(RatcatchersJack.POX_SICK)

                give("bucket_milk")
                give("unicorn_horn_dust")
                give("marentill")
                talk("apothecary", at = APOTHECARY)
                expectState(RatcatchersJack.ANTIPOISON_MADE)
                expectCarrying("ratcatchers_cat_antipoison")

                talk("vc_hooknosed_jack", at = JACK)
                expectState(RatcatchersJack.KING_RAT)

                // A wily cat (12 hp, max hit 2) that hits for 2 every round while the king rat
                // misses: five rounds (rolls: cat hit, cat damage, rat hit).
                give("wileycatobject")
                locOp("fai_varrock_ladder", "Climb-up", near = LADDER, radius = 2)
                expectLevel(1)
                useOnLoc("wileycatobject", "vc_blank_walldecor", near = WALL_HOLE, radius = 2, options = listOf("Yes", "Be careful in there, cat!"))
                pinRandom(0, 2, 9999, 0, 2, 9999, 0, 2, 9999, 0, 2, 9999, 0, 2)
                idle(24)
                expectState(RatcatchersJack.KING_RAT_DEAD)
                expectCarrying("wileycatobject")

                locOp("fai_varrock_laddertop", "Climb-down", near = LADDER_TOP, radius = 2)
                expectLevel(0)
                standAt(JACK.translate(0, -1), teleport = true)
                talk("vc_hooknosed_jack", at = JACK)
                expectState(RatcatchersJack.SENT_TO_JOE)
            }
        )
    }

    @Test
    fun GameTestState.`part 4 smokin' joe and the smoked-out rats`() {
        runPlaythrough(
            playthrough(RATCATCHERS, Ratcatchers::class, RatcatchersJoe::class, Pets::class) {
                setVarbit("ratcatch_var", RatcatchersJoe.SENT_TO_JOE)
                talk("vc_smokin_joe", at = JOE)
                expectState(RatcatchersJoe.SMOKING)

                give("weeds")
                give("pot_empty")
                give("tinderbox")
                useOnHeld("weeds", "pot_empty")
                expectCarrying("ratcatchers_weedpot")
                useOnHeld("tinderbox", "ratcatchers_weedpot")
                expectCarrying("ratcatchers_smokey_weedpot")

                give("ics_little_amulet_of_catspeak")
                wear("ics_little_amulet_of_catspeak")
                give(CAT)
                standAt(JOE_HOLE.translate(-1, 0), teleport = true)
                heldOp(CAT, "Drop", expectDialogue = false)
                idle(2)
                useOnLoc("ratcatchers_smokey_weedpot", "ratcatchers_rathole5", near = JOE_HOLE, radius = 1)
                expectVarbit("ratcatch_catknowsdrill", 1)
                expectState(RatcatchersJoe.SMOKING)
                useOnLoc("ratcatchers_smokey_weedpot", "ratcatchers_rathole5", near = JOE_HOLE, radius = 1)
                expectState(RatcatchersJoe.RATS_SMOKED)

                talk("vc_smokin_joe", at = JOE)
                expectState(RatcatchersJoe.SENT_TO_FACE)
            }
        )
    }

    @Test
    fun GameTestState.`part 5 felkrash, ali's flute and the pied piper of port sarim`() {
        runPlaythrough(
            playthrough(RATCATCHERS, Ratcatchers::class, RatcatchersFelkrash::class, TheFeud::class) {
                setVarbit("ratcatch_var", RatcatchersFelkrash.SENT_TO_FACE)
                standAt(FELKRASH.translate(1, 0), teleport = true)
                talk("vc_felkrash_the_bard", at = FELKRASH)
                expectState(RatcatchersFelkrash.PORT_TASK_SET)

                standAt(FACE.translate(-1, -1), teleport = true)
                talk(
                    "vc_face",
                    at = FACE,
                    options = listOf("I just don't think Felkrash was that impressive."),
                )
                expectState(RatcatchersFelkrash.STORY_HEARD)

                give("coins", 101)
                useOnLoc(
                    "coins",
                    "feud_money_bowl",
                    near = MONEY_POT,
                    radius = 2,
                    options =
                        listOf(
                            // "I want to talk to you about animal charming." is the only option left
                            // (the "Can I have a go?" one is hidden): a one-option menu is auto-picked.
                            "What if I offered you some money?",
                            "Forget about it. I don't care that much.",
                            "Walk away slowly",
                            "Stop",
                        ),
                    expectDialogue = true,
                )
                expectState(RatcatchersFelkrash.CHARM_LEARNT)
                expectCarrying("snake_flute")
                expectCarrying("ratcatchers_music")

                standAt(RatcatchersFelkrash.DOCKS, teleport = true)
                heldOp("snake_flute", "Play", expectDialogue = false)
                // D, G, E, F#, (octave) D, B, C#, A by the note-name buttons (the cache's hole buttons
                // are if1 buttontype 0: the client sends nothing for them).
                for ((page, note) in listOf("d", "g", "e", "fsharp", "d", "b", "csharp", "a").withIndex()) {
                    if (page == 4) ifButton("ratcatcher_flute:rc_flute_up_octave")
                    // No toggle back: it re-fingers the raised D an octave down (CI 48111481986: 63, not
                    // 127). Turning the page sets the octave from the next page's note.
                    ifButton("ratcatcher_flute:rc_flute_$note")
                    if (page < 7) ifButton("ratcatcher_flute:rc_flute_next_note") // next_layer is its graphic (if1 type 0)
                }
                expectVarbit("vc_note5", 127)
                ifButton("ratcatcher_flute:rc_flute_play")
                idle(4)
                expectState(RatcatchersFelkrash.RATS_CHARMED)

                give("overgrowncatobject")
                standAt(FELKRASH.translate(1, 0), teleport = true)
                talk("vc_felkrash_the_bard", at = FELKRASH)
                expectState(Ratcatchers.COMPLETE)
                expectCarrying("wileycatobject")
            }
        )
    }

    @Test
    fun GameTestState.`rat pits - the gates, the port sarim visit and a match`() {
        runPlaythrough(
            playthrough(RATCATCHERS, Ratcatchers::class, RatPits::class, Pets::class) {
                // Ardougne's pit stays shut before Jimmy's manual.
                setVarbit("ratcatch_var", Ratcatchers.MANOR_CLEARED)
                standAt(ARDY_PIT_TOP.translate(0, 1), teleport = true)
                locOp("vc_ladder_down", "Climb-down", near = ARDY_PIT_TOP, radius = 1, from = ARDY_PIT_TOP.translate(0, 1))
                idle(2)
                expectNear(ARDY_PIT_TOP, radius = 2)

                setVarbit("ratcatch_var", Ratcatchers.COMPLETE)
                locOp("vc_ladder_down", "Climb-down", near = ARDY_PIT_TOP, radius = 1, from = ARDY_PIT_TOP.translate(0, 1))
                idle(2)
                expectNear(CoordGrid(2662, 9641, 0), radius = 3)

                standAt(SARIM_MANHOLE.translate(0, 1), teleport = true)
                locOp("vc_manhole_open", "Climb-down", near = SARIM_MANHOLE, radius = 1, from = SARIM_MANHOLE.translate(0, 1))
                idle(2)
                expectNear(CoordGrid(2962, 9650, 0), radius = 3)
                server("falador medium rat pits bit") { p ->
                    val bits = AchievementDiaries().taskBits(p, DiaryRegion.Falador)
                    assertTrue(bits and (1L shl 16) != 0L, "FaladorRatPits bit")
                }

                // Varrock: talking to Jack with a cat following is a won match (Trawler-style, no bet).
                give(CAT)
                standAt(JACK.translate(0, -1), teleport = true)
                heldOp(CAT, "Drop", expectDialogue = false)
                idle(2)
                talk("vc_hooknosed_jack", at = JACK)
                expectMessage("Your cat wins the match!")
            }
        )
    }

    private companion object {
        // Wiki requirements (B2-14); GIANT_DWARF is internal to main, so look both up by name.
        val ICTHLARINS = BuiltQuests.all.single { it.name == "Icthlarin's Little Helper" }
        val GIANT_DWARF = BuiltQuests.all.single { it.name == "The Giant Dwarf" }
        const val CAT = "growncatobject"
        /** gertrude spawn, quests npcs.toml 0_49_53_15_17. */
        val GERTRUDE = CoordGrid(3151, 3409, 0)
        /** vc_grimesquit spawn, world-spawns 0_50_154_43_10. */
        val SISTERS = CoordGrid(3243, 9866, 0)
        val RAT = CoordGrid(3241, 9863, 0)
        /** vc_ladder_down (Ardougne Rat Pits) and vc_manhole_open (Port Sarim), cache map. */
        val ARDY_PIT_TOP = CoordGrid(2561, 3320, 0)
        val SARIM_MANHOLE = CoordGrid(3018, 3232, 0)
        /** vc_felkrash_the_bard and vc_face spawns (world-spawns 0_46_150_33_39, 0_47_50_11_33: one east of Bellemorde, the stack sweep). */
        val FELKRASH = CoordGrid(2977, 9639, 0)
        val FACE = CoordGrid(3019, 3233, 0)
        /** feud_money_bowl (QH 3355,2953). */
        val MONEY_POT = CoordGrid(3355, 2953, 0)
        /** vc_smokin_joe spawn, world-spawns (Wiki 2930,10213); his rat hole (cache map). */
        val JOE = CoordGrid(2930, 10213, 0)
        val JOE_HOLE = CoordGrid(2933, 10212, 0)
        /** vc_hooknosed_jack spawn, world-spawns 0_51_53_5_9. */
        val JACK = CoordGrid(3269, 3401, 0)
        /** apothecary spawn, quests npcs.toml 0_49_53_59_12. */
        val APOTHECARY = CoordGrid(3195, 3404, 0)
        /** The warehouse's ladder and its top a floor up (fai_varrock_ladder / fai_varrock_laddertop, cache map). */
        val LADDER = CoordGrid(3268, 3379, 0)
        val LADDER_TOP = CoordGrid(3268, 3379, 1)
        /** ratcatchers_rathole1-4 (cache map). */
        val RAT_HOLES = listOf(CoordGrid(3265, 3378, 1), CoordGrid(3273, 3377, 1), CoordGrid(3273, 3381, 1), CoordGrid(3271, 3384, 1))
        /** vc_blank_walldecor (cache map). */
        val WALL_HOLE = CoordGrid(3270, 3379, 1)
        /** vc_jimmy_dazzler spawn, world-spawns (Wiki 2562,3320). */
        val JIMMY = CoordGrid(2562, 3320, 0)
        /** vc_trellis_base (cache map 2844,5105); outside is north of it, the top is upstairs. */
        val TRELLIS = CoordGrid(2844, 5105, 0)
        val TRELLIS_OUTSIDE = CoordGrid(2844, 5106, 0)
        val TRELLIS_TOP = CoordGrid(2844, 5104, 1)
        /** RatcatchersMansion.RAT_SPOTS[5]. */
        val LAST_RAT = CoordGrid(2861, 5096, 0)
        /** ratcatcher_guard_left_front's spawn stop (Wiki pin 2840,5067). */
        val SOUTH_WEST_GUARD = CoordGrid(2840, 5067, 0)
    }
}
