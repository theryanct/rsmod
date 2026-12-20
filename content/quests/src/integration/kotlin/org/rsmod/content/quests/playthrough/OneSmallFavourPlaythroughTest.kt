package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.junglepotion.JunglePotion.Companion.JUNGLE_POTION
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour
import org.rsmod.content.quests.onesmallfavour.OneSmallFavour.Companion.ONE_SMALL_FAVOUR
import org.rsmod.content.quests.onesmallfavour.OsfItems
import org.rsmod.content.quests.onesmallfavour.OsfWorld
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.shilovillage.ShiloAccess
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.map.CoordGrid

/**
 * One Small Favour, one step per OSRS Wiki Quick guide step, in five segments: the favours up to
 * the Apothecary, Tassie to Farsight, the sculpture to the animate rock scroll (with the landing
 * lights), Slagilith to the weather report, and the hand-backs to Yanni. Each later segment starts
 * from the state (and items) the one before ends with; the full route chains them. Npc coords are
 * the world spawns; the Wiki's chat option numbers count npc options the transcript doesn't list,
 * so the labels here are the transcript's.
 *
 * Not driven: travel and the H.A.M. trapdoor (the runner stands the player by each npc), combat
 * (Slagilith and Hammerspike's gang: their kill events are published), crafting (the landing
 * lights' gems are cut, and the clay spun and fired into a pot lid, off-screen: the cut gems and
 * the pot lid are given) and gathering (bars, herbs, the hot water, the pigeon cages: given).
 */
@Execution(ExecutionMode.SAME_THREAD)
class OneSmallFavourPlaythroughTest {
    /* Captain Bleemadge at his world spawn (npcs_members_infobox.toml), beside the glider. */
    @Test
    fun GameTestState.`one small favour playthrough`() =
        runPlaythrough(
            playthrough(ONE_SMALL_FAVOUR, *SCRIPTS) {
                startToApothecary()
                tassieToFarsight()
                sculptureToScroll()
                slagilithToReport()
                handBacksToYanni()
            }
        )

    @Test
    fun GameTestState.`one small favour to the apothecary`() =
        runPlaythrough(playthrough(ONE_SMALL_FAVOUR, *SCRIPTS) { startToApothecary() })

    /** From the Apothecary's offer accepted (state 45, the herbal tincture held). */
    @Test
    fun GameTestState.`one small favour from tassie`() =
        runPlaythrough(
            playthrough(ONE_SMALL_FAVOUR, *SCRIPTS) {
                forceState(OneSmallFavour.real(OneSmallFavour.APOTHECARY))
                setVarp("osf_step", OneSmallFavour.APOTHECARY)
                give("favour_herbal_tincture")
                tassieToFarsight(BLEEMADGE_BESIDE)
            }
        )

    /** From Farsight's favour accepted (state 75). */
    @Test
    fun GameTestState.`one small favour from the sculpture`() =
        runPlaythrough(
            playthrough(ONE_SMALL_FAVOUR, *SCRIPTS) {
                forceState(OneSmallFavour.real(OneSmallFavour.FARSIGHT))
                setVarp("osf_step", OneSmallFavour.FARSIGHT)
                give("favour_herbal_tincture")
                sculptureToScroll()
            }
        )

    /** From Cromperty's animate rock scroll (state 120). */
    @Test
    fun GameTestState.`one small favour from slagilith`() =
        runPlaythrough(
            playthrough(ONE_SMALL_FAVOUR, *SCRIPTS) {
                forceState(OneSmallFavour.real(OneSmallFavour.SCROLL))
                setVarp("osf_step", OneSmallFavour.SCROLL)
                give("favour_herbal_tincture")
                give("favour_animate_rock")
                slagilithToReport()
            }
        )

    /** From Farsight's weather report (state 160). */
    @Test
    fun GameTestState.`one small favour hand-backs`() =
        runPlaythrough(
            playthrough(ONE_SMALL_FAVOUR, *SCRIPTS) {
                forceState(OneSmallFavour.real(OneSmallFavour.REPORT))
                setVarp("osf_step", OneSmallFavour.REPORT)
                give("favour_herbal_tincture")
                give("favour_weather_report")
                handBacksToYanni(BLEEMADGE_BESIDE)
            }
        )

    /** Turning Yanni down ("No.") leaves the quest unstarted. */
    @Test
    fun GameTestState.`one small favour declined start`() =
        runPlaythrough(
            playthrough(ONE_SMALL_FAVOUR, *SCRIPTS) {
                startRequirements()
                talk(
                    "shiloantiques",
                    at = YANNI,
                    options = listOf("Is there anything else interesting to do around here?", "No."),
                )
                expectState(0)
            }
        )

    /**
     * Without the start requirements (here: Shilo Village done, Rune Mysteries not) One Small Favour
     * doesn't want Yanni: Talk-to is his everyday antiques chat (Wiki Transcript:Yanni Salika).
     */
    @Test
    fun GameTestState.`yanni talks normally without the one small favour requirements`() =
        runPlaythrough(
            playthrough(ONE_SMALL_FAVOUR, *SCRIPTS, ShiloAccess::class) {
                for (quest in listOf(SHILO_VILLAGE, JUNGLE_POTION, DRUIDIC_RITUAL)) completeOtherQuest(quest)
                talk("shiloantiques", at = YANNI, options = listOf("Hmm, sorry, not interested."))
                expectHeard("Greetings Bwana! My name is Yanni and I buy and sell antiques.")
                expectState(0)
            }
        )

    private companion object {
        val SCRIPTS = arrayOf(OneSmallFavour::class, OsfWorld::class, OsfItems::class, TempSpawnsScript::class)

        val YANNI = coords("0_44_46_20_40")
        val FORESTER = coords("0_44_45_34_60")
        val BRIAN = coords("0_47_50_19_49")
        /** `aggie` is the multinpc base the world spawns; the quest binds its children. */
        val AGGIE = coords("0_48_50_14_58")
        val JOHANHUS = coords("0_49_150_36_20")
        val FRED = coords("0_49_51_53_9")
        val SETH = coords("0_50_51_23_29")
        val HORVIK = coords("0_50_53_30_45")
        val APOTHECARY = coords("0_49_53_59_12")
        val TASSIE = coords("0_48_53_13_17")
        val HAMMERSPIKE = coords("0_46_153_21_19")
        val SANFEW = coords("1_45_53_17_34")
        /** Captain Bleemadge: the `pilot_white_wolf` multinpc base. */
        val BLEEMADGE = coords("0_44_54_31_42")
        /** West of the glider (the segments' spot from before his world spawn moved there). */
        val BLEEMADGE_BESIDE = coords("0_44_54_31_44")
        val ARHEIN = coords("0_43_53_51_40")
        val FARSIGHT = coords("0_42_54_14_17")
        val CROMPERTY = coords("0_41_51_60_61")
        val TINDEL = coords("0_41_49_49_14")
        /** `rantz` and `gnormadium_avlafrim` are multinpc bases. */
        val RANTZ = coords("0_41_46_6_37")
        val GNORMADIUM = coords("0_39_46_48_27")

        /** The life-like sculpture in the Goblin Cave (2621,9835), and a tile in front of it. */
        val SCULPTURE = coords("0_40_153_61_43")
        val BY_SCULPTURE = coords("0_40_153_62_43")
        /** Farsight's roof ladder (2715,3472, level 1), the weather vane (2702,3476, level 3). */
        val ROOF_LADDER = coords("1_42_54_27_16")
        val VANE = coords("3_42_54_14_20")
        /** The anvil north of Farsight's house (2713,3492). */
        val ANVIL = coords("0_42_54_25_36")

        /** The landing lights: x per gem (OsfGem), rows z 2969 (light 1) and 2974 (light 2). */
        val LIGHTS =
            listOf(
                Triple("sapphire", "sapphire", 49),
                Triple("opal", "opal", 52),
                Triple("red_topaz", "topaz", 55),
                Triple("jade", "jade", 58),
            )

        /**
         * Yanni's start requirements (Wiki): Rune Mysteries and Shilo Village, with Shilo's own
         * chain (Jungle Potion, and Druidic Ritual under it) complete as on a real account.
         */
        fun PlaythroughBuilder.startRequirements() {
            for (quest in listOf(RUNE_MYSTERIES, SHILO_VILLAGE, JUNGLE_POTION, DRUIDIC_RITUAL)) {
                completeOtherQuest(quest)
            }
        }

        fun PlaythroughBuilder.startToApothecary() {
            startRequirements()
            // Agreeing to the favours: Yanni Salika in Shilo Village.
            talk(
                "shiloantiques",
                at = YANNI,
                options =
                    listOf(
                        "Is there anything else interesting to do around here?",
                        "Yes.",
                        "I'll get going then!",
                    ),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.STARTED))
            // A jungle forester south of Shilo: the blunt axe.
            talk(
                "jungleforester_m",
                at = FORESTER,
                options =
                    listOf(
                        "I need to talk to you about red mahogany.",
                        "Okay, I'll take your axe to get it sharpened.",
                    ),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.FORESTER))
            expectCarrying("favour_jungleforesteraxe_blunt")
            // Brian in Port Sarim takes the axe.
            talk(
                "brian",
                at = BRIAN,
                options =
                    listOf(
                        "Do you sharpen axes?",
                        "Look, can you sharpen this cursed axe or what?",
                        "Ok, ok, I'll do it! I'll go and see Aggie.",
                    ),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.BRIAN))
            expectNotCarrying("favour_jungleforesteraxe_blunt")
            // Aggie in Draynor.
            talk(
                "aggie",
                at = AGGIE,
                options =
                    listOf(
                        "Could I ask you about being a character witness?",
                        "Let me guess, you're going to ask me to do you a favour?",
                        "Oh, Ok, I'll see if I can find Jimmy.",
                    ),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.AGGIE))
            // Johanhus Ulsbrecht in the H.A.M. Hideout.
            talk(
                "favour_johanhus_ulsbrecht",
                at = JOHANHUS,
                options =
                    listOf(
                        "I'm looking for Jimmy the Chisel.",
                        "And I suppose you need me to do you a favour?",
                        "Ok, Jimmy has to be worth more than a few scrawny chickens!",
                    ),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.JOHANHUS))
            // Fred the Farmer (the transcript's only option runs without a menu).
            talk("fred_the_farmer", at = FRED)
            expectState(OneSmallFavour.real(OneSmallFavour.FRED))
            // Seth Groats at the chicken farm.
            talk(
                "favour_seth_groats",
                at = SETH,
                options = listOf("Oh, ok! I guess it's not that much further to Varrock!"),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.SETH))
            // Horvik in Varrock takes 3 steel bars.
            give("steel_bar", 3)
            talk(
                "horvik_the_armourer",
                at = HORVIK,
                options = listOf("Ok, I guess one good turn deserves another."),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.HORVIK))
            expectNotCarrying("steel_bar")
            // The Apothecary: the herbal tincture and Barbarian Village.
            talk(
                "apothecary",
                at = APOTHECARY,
                options = listOf("I guess I can go to the Barbarian Village."),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.APOTHECARY))
            expectCarrying("favour_herbal_tincture")
        }

        fun PlaythroughBuilder.tassieToFarsight(bleemadge: CoordGrid = BLEEMADGE) {
            // Tassie Slipcast in Barbarian Village.
            talk(
                "favour_tassie_slipcast",
                at = TASSIE,
                options = listOf("Ok, I'll deal with Hammerspike!"),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.TASSIE))
            // Hammerspike Stoutbeard in the Dwarven Mine.
            talk(
                "favour_hammerspike_stoutbeard",
                at = HAMMERSPIKE,
                options =
                    listOf(
                        "Oh, come on...do something nice for Tassie.",
                        "Have you always been a gangster?",
                        "Ok, another favour...I think I can manage that.",
                    ),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.HAMMERSPIKE))
            // Sanfew in Taverley (the first question is the transcript's only option).
            talk(
                "sanfew",
                at = SANFEW,
                options =
                    listOf(
                        "Do you accept dwarves?",
                        "A dwarf I know wants to become an initiate.",
                        "Yep, it's a deal.",
                    ),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.SANFEW))
            // The Guthix rest: hot water into a cup, then a harralander, 2 guam and a marrentill.
            setLevel("herblore", 18)
            give("bowl_hot_water")
            give("cup_empty")
            give("harralander")
            give("guam_leaf", 2)
            give("marentill")
            useOnHeld("bowl_hot_water", "cup_empty")
            expectCarrying("cup_hot_water")
            useOnHeld("cup_hot_water", "harralander")
            expectNotCarrying("guam_leaf")
            expectNotCarrying("marentill")
            expectCarrying("cup_guthix_rest_3")
            // Captain Bleemadge on White Wolf Mountain.
            talk(
                "pilot_white_wolf",
                at = bleemadge,
                options =
                    listOf(
                        "I have a special tea here for you from Sanfew!",
                        "Ok, I'll go and get you some T.R.A.S.H.",
                    ),
                // After the tea (the chat closed): his menu picks up from it.
                resume = listOf("How was that tea?"),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.BLEEMADGE))
            expectNotCarrying("cup_guthix_rest_3")
            // Arhein on the Catherby docks.
            talk(
                "arhein",
                at = ARHEIN,
                options = listOf("I need to talk T.R.A.S.H. to you.", "Yes, Ok, I'll do it!"),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.ARHEIN))
            // Phantuwti Fanstuwi Farsight in Seers' Village.
            talk(
                "favour_phantuwti_farsight",
                at = FARSIGHT,
                options =
                    listOf(
                        "Hi, can you give me a weather forecast?",
                        "What can I do to help?",
                        "Yes, Ok, I'll do it.",
                    ),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.FARSIGHT))
        }

        fun PlaythroughBuilder.sculptureToScroll() {
            // The sculpture in the Goblin Cave.
            locOp(
                "favour_lady_in_wall",
                "Search",
                near = SCULPTURE,
                radius = 1,
                expectDialogue = true,
            )
            expectState(OneSmallFavour.real(OneSmallFavour.SCULPTURE))
            // Wizard Cromperty in East Ardougne.
            talk(
                "cromperty_pre_diary",
                at = CROMPERTY,
                options =
                    listOf(
                        "I need to talk to you about a girl stuck in some rock!",
                        "Oh! Ok, one more 'small favour' isn't going to kill me...I hope!",
                    ),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.CROMPERTY))
            // Tindel Marchant in Port Khazard: the stodgy mattress.
            talk(
                "tindel_marchant",
                at = TINDEL,
                options =
                    listOf("Wizard Cromperty sent me to get some iron oxide.", "Okay, I'll do it!"),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.TINDEL))
            expectCarrying("favour_matress_stodgy")
            // Rantz in the Feldip Hills.
            talk(
                "rantz",
                at = RANTZ,
                options =
                    listOf(
                        "I need to talk to you about a mattress.",
                        "Can you fill this mattress with feathers?",
                        "Ok, I'll see what I can do.",
                    ),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.RANTZ))
            // Gnormadium Avlafrim at the landing strip.
            talk(
                "gnormadium_avlafrim",
                at = GNORMADIUM,
                options =
                    listOf(
                        "Rantz said I should help you finish this project.",
                        "Yes, I'll take a look at them.",
                    ),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.GNORMADIUM))
            // Each landing light: search it for the uncut gem, cut it (given), put it back.
            for ((gem, bits, lx) in LIGHTS) {
                for ((light, lz) in listOf(1 to 25, 2 to 30)) {
                    val at = coords("0_39_46_${lx}_$lz")
                    locOp(
                        "favour_landinglight_broken",
                        "Search",
                        near = at,
                        radius = 0,
                        expectDialogue = true,
                    )
                    expectCarrying("uncut_$gem")
                    expectVarbit("${bits}light${light}_taken", 1)
                    give(gem)
                    useOnLoc(
                        gem,
                        "favour_landinglight_broken",
                        near = at,
                        radius = 0,
                        expectDialogue = true,
                    )
                    expectVarbit("${bits}light${light}_fixed", 1)
                }
            }
            expectState(OneSmallFavour.real(OneSmallFavour.GNORMADIUM))
            // Completing the favours: Gnormadium, Rantz, Tindel, Cromperty.
            talk("gnormadium_avlafrim", options = listOf("I've fixed all the lights!"))
            expectState(OneSmallFavour.real(OneSmallFavour.LIGHTS_DONE))
            expectVarbit("all_lights_fixed", 1)
            talk(
                "rantz",
                options = listOf("Ok, I've helped that Gnome, he shouldn't bother you anymore."),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.COMFY))
            expectCarrying("favour_matress_comfy")
            talk("tindel_marchant", options = listOf("I have the mattress."))
            expectState(OneSmallFavour.real(OneSmallFavour.OXIDE))
            expectCarrying("favour_iron_oxide")
            talk("cromperty_pre_diary", options = listOf("I have that iron oxide you asked for!"))
            expectState(OneSmallFavour.real(OneSmallFavour.SCROLL))
            expectNotCarrying("favour_iron_oxide")
            expectCarrying("favour_animate_rock")
        }

        fun PlaythroughBuilder.slagilithToReport() {
            // Read the animate rock scroll in front of the sculpture.
            standAt(BY_SCULPTURE)
            heldOp("favour_animate_rock", "Read", expectDialogue = true)
            expectState(OneSmallFavour.real(OneSmallFavour.SLAGILITH))
            // Kill Slagilith (by the sculpture, so the next read is in range).
            npcKilled("slagilith", at = BY_SCULPTURE.translateX(1), scripted = true)
            expectState(OneSmallFavour.real(OneSmallFavour.SLAGILITH_DEAD))
            // Read the scroll again to free Petra.
            standAt(BY_SCULPTURE)
            heldOp("favour_animate_rock", "Read", expectDialogue = true)
            expectState(OneSmallFavour.real(OneSmallFavour.PETRA))
            // Farsight: the weather vane.
            talk(
                "favour_phantuwti_farsight",
                at = FARSIGHT,
                options =
                    listOf(
                        "I've released Petra, she should have returned.",
                        "I'll run you through if you don't give me that weather report.",
                        "Why can't you get a clear picture?",
                        "Which special Seers tools do you mean?",
                        "You're talking in riddles, just give me a straight answer!",
                        "What do you mean, 'special combination of items'?",
                    ),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.VANE_TOLD))
            // Climb to the roof (36 Agility), hammer the vane, search it for the three parts.
            setLevel("agility", 36)
            locOp("favour_seer_ladder", "Climb-up", near = ROOF_LADDER, radius = 1)
            expectLevel(3)
            give("hammer")
            useOnLoc(
                "hammer",
                "favour_weathervane_broken",
                near = VANE,
                radius = 1,
                expectDialogue = true,
            )
            expectState(OneSmallFavour.real(OneSmallFavour.VANE_LOOSE))
            locOp(
                "favour_weathervane_broken",
                "Search",
                near = VANE,
                radius = 1,
                expectDialogue = true,
            )
            expectState(OneSmallFavour.real(OneSmallFavour.PARTS_TAKEN))
            // Each part on the anvil with its bar (30 Smithing).
            setLevel("smithing", 30)
            give("bronze_bar")
            give("steel_bar")
            give("iron_bar")
            for (part in listOf("ornament", "directionals", "pillar")) {
                expectCarrying("favour_${part}_broken")
                useOnLoc(
                    "favour_${part}_broken",
                    "anvil",
                    near = ANVIL,
                    radius = 1,
                    expectDialogue = true,
                )
                expectCarrying("favour_${part}_fixed")
            }
            expectNotCarrying("bronze_bar")
            expectNotCarrying("steel_bar")
            expectNotCarrying("iron_bar")
            // Each part back on the vane.
            for ((part, varbit) in
                listOf(
                    "ornament" to "ornamentfixed",
                    "directionals" to "directionalsfixed",
                    "pillar" to "rotatingpillarfixed",
                )) {
                useOnLoc(
                    "favour_${part}_fixed",
                    "favour_weathervane_broken",
                    near = VANE,
                    radius = 1,
                    expectDialogue = true,
                )
                expectVarbit(varbit, 1)
            }
            expectState(OneSmallFavour.real(OneSmallFavour.VANE_FIXED))
            expectVarbit("weathervanefixed", 1)
            // Farsight's weather report.
            talk(
                "favour_phantuwti_farsight",
                at = FARSIGHT,
                options = listOf("I've fixed the weather vane!"),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.REPORT))
            expectCarrying("favour_weather_report")
        }

        fun PlaythroughBuilder.handBacksToYanni(bleemadge: CoordGrid = BLEEMADGE) {
            // Arhein in Catherby.
            talk("arhein", at = ARHEIN, options = listOf("I have the weather report for you."))
            expectState(OneSmallFavour.real(OneSmallFavour.ARHEIN_DONE))
            // Captain Bleemadge.
            talk(
                "pilot_white_wolf",
                at = bleemadge,
                options = listOf("Hey there, did you get your T.R.A.S.H?"),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.BLEEMADGE_DONE))
            // Sanfew.
            talk(
                "sanfew",
                at = SANFEW,
                options =
                    listOf("Hi there, the Gnome Pilot has agreed to take you to see the ogres!"),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.SANFEW_DONE))
            // Hammerspike's men attack; kill them, then talk to him again.
            talk("favour_hammerspike_stoutbeard", at = HAMMERSPIKE)
            expectState(OneSmallFavour.real(OneSmallFavour.GANG))
            npcKilled("favour_gangster_dwarf", at = HAMMERSPIKE.translateX(1))
            npcKilled("favour_gangster_dwarf_2", at = HAMMERSPIKE.translateX(-1))
            npcKilled("favour_gangster_dwarf_3", at = HAMMERSPIKE.translateZ(1))
            expectState(OneSmallFavour.real(OneSmallFavour.GANG))
            talk("favour_hammerspike_stoutbeard", at = HAMMERSPIKE)
            expectState(OneSmallFavour.real(OneSmallFavour.HAMMERSPIKE_DONE))
            // Tassie's clay; the fired pot lid (crafting, given) on an empty pot.
            talk("favour_tassie_slipcast", at = TASSIE)
            expectState(OneSmallFavour.real(OneSmallFavour.CLAY))
            expectCarrying("softclay")
            give("potlid")
            give("pot_empty")
            useOnHeld("potlid", "pot_empty")
            expectCarrying("favour_airtight_pot")
            // The Apothecary's breathing salts.
            talk("apothecary", at = APOTHECARY, options = listOf("Talk about One Small Favour."))
            expectState(OneSmallFavour.real(OneSmallFavour.SALTS))
            expectNotCarrying("favour_airtight_pot")
            expectCarrying("favour_breathing_salts")
            // Horvik: the medicine, then the five pigeon cages.
            talk(
                "horvik_the_armourer",
                at = HORVIK,
                options = listOf("I have the tincture and the breathing salts."),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.MEDICINE))
            expectNotCarrying("favour_herbal_tincture")
            expectNotCarrying("favour_breathing_salts")
            give("pigeoncage", 5)
            talk(
                "horvik_the_armourer",
                options = listOf("I have the five pigeon cages you asked for!"),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.CAGES))
            expectNotCarrying("pigeoncage")
            expectCarrying("favour_chicken_cage", 5)
            // Seth Groats takes the chicken cages.
            talk("favour_seth_groats", at = SETH)
            expectState(OneSmallFavour.real(OneSmallFavour.SETH_DONE))
            expectNotCarrying("favour_chicken_cage")
            // Johanhus, Aggie, Brian, the jungle forester.
            talk(
                "favour_johanhus_ulsbrecht",
                at = JOHANHUS,
                options = listOf("You're in luck, I've managed to swing that chicken deal for you."),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.JIMMY))
            talk("aggie", at = AGGIE, options = listOf("Good news! Jimmy has been released!"))
            expectState(OneSmallFavour.real(OneSmallFavour.AGGIE_DONE))
            talk("brian", at = BRIAN, options = listOf("I've returned with good news."))
            expectState(OneSmallFavour.real(OneSmallFavour.AXE))
            expectCarrying("favour_jungleforesteraxe_sharp")
            talk(
                "jungleforester_m",
                at = FORESTER,
                options = listOf("Good news, I have your sharpened axe!"),
            )
            expectState(OneSmallFavour.real(OneSmallFavour.LOGS))
            expectNotCarrying("favour_jungleforesteraxe_sharp")
            expectCarrying("favour_mahogany_log")
            // Yanni: the red mahogany.
            talk(
                "shiloantiques",
                at = YANNI,
                options = listOf("Here's the red mahogany you asked for."),
            )
            expectNotCarrying("favour_mahogany_log")
            expectCarrying("favour_key_ring")
            expectCarrying("thosf_reward_lamp", 2)
            expectComplete()
        }
    }
}
