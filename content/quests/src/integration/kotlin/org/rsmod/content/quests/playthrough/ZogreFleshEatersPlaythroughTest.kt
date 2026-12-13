package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.bigchompy.BigChompy.Companion.BIG_CHOMPY
import org.rsmod.content.quests.junglepotion.JunglePotion.Companion.JUNGLE_POTION
import org.rsmod.content.quests.zogre.ZogreFleshEaters
import org.rsmod.content.quests.zogre.ZogreFleshEaters.Companion.ZOGRE
import org.rsmod.map.CoordGrid

/**
 * Zogre Flesh Eaters, one step per OSRS Wiki Quick guide step, from the Ogre guard's barricade to
 * the ogre artefact handed to Grish.
 *
 * Grish starts it once his requirements are met (the other quests completed, the levels set).
 * Not driven: the stairs and stone doors (the runner teleports next to each target), the
 * zombie and Slash Bash fights (their kill events are published; Slash Bash's ogre artefact is
 * taken from his floor drop), the zombie's backpack (given), and the portrait's Crafting
 * roll (a good portrait is given after the papyrus is drawn on). The coffin lid's Strength roll is
 * retried until the prism comes out.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ZogreFleshEatersPlaythroughTest {
    @Test
    fun GameTestState.`zogre flesh eaters the zombie`() =
        runPlaythrough(
            playthrough(ZOGRE, ZogreFleshEaters::class) {
                // Seed: the Ogre guard has crushed the barricade (the playthrough's first step).
                forceState(3)
                setVarbit("thzfe_blocking_barricade", 1)
                // The cave: search the skeleton by the broken lectern, kill the zombie.
                locOp("zogre_brentle_skeleton", "Search", near = LECTERN, expectDialogue = true)
                npcKilled("zogre_human_brentle_vahn", at = ZOMBIE, scripted = true)
                expectVarbit("thzfe_brentle_skele", 1)
            }
        )

    @Test
    fun GameTestState.`zogre flesh eaters playthrough`() =
        runPlaythrough(
            playthrough(ZOGRE, ZogreFleshEaters::class) {
                // Grish's start: his requirements (Big Chompy Bird Hunting, Jungle Potion, Smithing 4,
                // Herblore 8, Ranged 30), then "Can I help in any way?".
                completeOtherQuest(BIG_CHOMPY)
                completeOtherQuest(JUNGLE_POTION)
                setLevel("smithing", 4)
                setLevel("herblore", 8)
                setLevel("ranged", 30)
                talk(
                    "zogre_ogre_shaman",
                    at = GRISH,
                    options =
                        listOf(
                            "What do you mean sickies?",
                            "Can I help in any way?",
                            "Ok, I'll check things out then and report back.",
                            "Yes, I'm really sure!",
                        ),
                )
                expectState(2)
                expectCarrying("cooked_chompy", 3)
                // The Ogre guard crushes the barricade.
                talk("zogre_ogre_guard", at = GUARD)
                expectState(3)
                expectVarbit("thzfe_blocking_barricade", 1)
                // The cave: the skeleton search and the zombie fight are their own
                // segment below; seeded past them here.
                setVarbit("thzfe_brentle_skele", 1)
                // Open the ruined backpack: tankard, rotten food and a knife.
                give("zogre_brentle_vahn_backpack")
                heldOp("zogre_brentle_vahn_backpack", "Open", expectDialogue = true)
                expectNotCarrying("zogre_brentle_vahn_backpack")
                expectCarrying("zogre_dragon_tankard")
                expectCarrying("knife")
                expectCarrying("rotten_food")
                // The broken lectern's torn page.
                locOp("zogre_lecturn", "Search", near = LECTERN, expectDialogue = true)
                expectCarrying("zogre_necromantic_page")
                // The coffin: search it, knife the lock, lift the lid and search it for the prism.
                locOp("zogre_coffin_special", "Search", near = LECTERN, radius = 10, expectDialogue = true)
                expectVarbit("thzfe_prismsearch", 1)
                useOnLoc("knife", "zogre_coffin_special", near = LECTERN, radius = 10, expectDialogue = true)
                expectVarbit("thzfe_prismsearch", 2)
                setLevel("strength", 99)
                locOpUntil(
                    "zogre_coffin_special",
                    "Search",
                    near = LECTERN,
                    obj = "zogre_black_prism",
                    count = 1,
                    radius = 10,
                )
                expectVarbit("thzfe_prismsearch", 3)
                // Yanille: the tankard on the Dragon Inn bartender.
                useOnNpc("zogre_dragon_tankard", "dragon_bartender", at = BARTENDER)
                expectVarbit("thzfe_innkeepermugshown", 1)
                // Zavistic Rarve reads the prism and the page.
                talk("zogre_human_zavistic_rarve", at = ZAVISTIC)
                expectState(3)
                expectVarbit("thzfe_prismsearch", 4)
                // Sithik Ints: "Do you mind if I look around?"
                locOp(
                    "ogre_bedman_loc",
                    "Talk-to",
                    near = SITHIK,
                    options = listOf("Do you mind if I look around?", "Ok, thanks."),
                    expectDialogue = true,
                )
                // His drawers, cupboard and wardrobe.
                locOp("sithiks_drawers", "Search", near = SITHIK, expectDialogue = true)
                expectCarrying("papyrus")
                expectCarrying("charcoal")
                expectCarrying("zogre_portrait_book")
                locOp("sithiks_cupboard", "Search", near = SITHIK, expectDialogue = true)
                expectCarrying("zogre_necrobook")
                locOp("sithiks_wardrobe", "Search", near = SITHIK, expectDialogue = true)
                expectCarrying("zogre_hambook")
                // Read all three books.
                heldOp("zogre_portrait_book", "Read", expectDialogue = true)
                heldOp("zogre_necrobook", "Read", expectDialogue = true)
                heldOp("zogre_hambook", "Read", expectDialogue = true)
                // The three books on Sithik.
                useOnLoc("zogre_portrait_book", "ogre_bedman_loc", near = SITHIK, expectDialogue = true)
                useOnLoc("zogre_necrobook", "ogre_bedman_loc", near = SITHIK, expectDialogue = true)
                useOnLoc("zogre_hambook", "ogre_bedman_loc", near = SITHIK, expectDialogue = true)
                // Papyrus on Sithik: a portrait (the Crafting roll, see the class doc).
                useOnLoc("papyrus", "ogre_bedman_loc", near = SITHIK, expectDialogue = true)
                expectNotCarrying("papyrus")
                give("zogre_sithik_portrait_good")
                useOnLoc("zogre_sithik_portrait_good", "ogre_bedman_loc", near = SITHIK, expectDialogue = true)
                // The tankard, then the portrait, on the bartender: he signs it.
                useOnNpc("zogre_dragon_tankard", "dragon_bartender")
                useOnNpc("zogre_sithik_portrait_good", "dragon_bartender")
                expectCarrying("zogre_sithik_portrait_signed")
                expectVarbit("thzfe_innkeeperportraitshown", 1)
                // Zavistic sees the books, the tankard and the signed portrait: the strange potion.
                talk(
                    "zogre_human_zavistic_rarve",
                    options = listOf("I have some items that I'd like you to look at."),
                )
                expectState(4)
                expectCarrying("zogre_ogre_trans_potion")
                expectNotCarrying("zogre_necrobook")
                expectNotCarrying("zogre_hambook")
                expectNotCarrying("zogre_dragon_tankard")
                expectNotCarrying("zogre_sithik_portrait_signed")
                // The potion in his tea (on the drawers).
                useOnLoc("zogre_ogre_trans_potion", "sithiks_drawers", near = SITHIK, expectDialogue = true)
                expectState(6)
                expectCarrying("empty_dye_bottle")
                // Sithik, now an ogre, answers all three questions.
                locOp(
                    "ogre_bedman_loc",
                    "Talk-to",
                    near = SITHIK,
                    options =
                        listOf(
                            "How do I remove the effects of the spell from the area?",
                            "How do I get rid of the undead ogres?",
                            "How do I get rid of the disease?",
                            "Sorry, I have to go.",
                        ),
                    expectDialogue = true,
                )
                expectState(8)
                expectVarbit("thzfe_sithik_transformed", 2)
                expectVarbit("thzfe_makebrutalarrow", 1)
                expectVarbit("thzfe_makecuredisease", 1)
                // Grish: the ogre gate key.
                talk(
                    "zogre_ogre_shaman",
                    at = GRISH,
                    options = listOf("I found who's responsible for the Zogres being here."),
                )
                expectState(10)
                expectCarrying("zogre_tomb_artefact_key")
                // Grish again: the comp ogre bow.
                talk(
                    "zogre_ogre_shaman",
                    options =
                        listOf("There must be an easier way to kill these zogres!", "Sorry, I have to go."),
                )
                expectVarbit("thzfe_makecompozogrebow", 1)
                // The stand in the ceremonial chamber: Slash Bash.
                locOp("zogre_stand", "Search", near = STAND, expectDialogue = true)
                npcKilled("zogre_slash_bash", at = BASH, scripted = true)
                expectState(12)
                // He drops the ogre artefact where he falls (ZogreFleshEaters.npcKilled); taken
                // from the floor, not placed if missing. Then to Grish.
                pickUp("zogre_artifacts", near = BASH, placeIfMissing = false)
                expectCarrying("zogre_artifacts")
                talk("zogre_ogre_shaman", options = listOf("Yeah, I have them here!"))
                expectComplete()
                expectNotCarrying("zogre_artifacts")
                expectNotCarrying("zogre_tomb_artefact_key")
            }
        )

    /** Without Big Chompy Bird Hunting, Jungle Potion and the stats, Grish won't start it. */
    @Test
    fun GameTestState.`zogre flesh eaters needs the requirements`() =
        runPlaythrough(
            playthrough(ZOGRE, ZogreFleshEaters::class) {
                talk(
                    "zogre_ogre_shaman",
                    at = GRISH,
                    options = listOf("What do you mean sickies?", "Can I help in any way?"),
                )
                expectState(0)
                expectNotCarrying("cooked_chompy")
            }
        )

    private companion object {
        val GRISH = coords("0_38_47_12_42")
        val GUARD = coords("0_38_47_22_39")
        /** Jiggig dungeon (level 2): the broken lectern, the skeleton and the coffin to its west. */
        val LECTERN = CoordGrid(2443, 9459, 2)
        /** The ceremonial chamber's stand (Wiki map pin). */
        val STAND = CoordGrid(2483, 9445, 0)
        /** Where the quest spawns the zombie and Slash Bash. */
        val ZOMBIE = CoordGrid(2442, 9457, 2)
        val BASH = CoordGrid(2479, 9442, 0)
        val BARTENDER = coords("0_39_48_59_7")
        val ZAVISTIC = coords("0_40_48_31_16")
        /** Sithik's bed, upstairs in the guest house north of the Wizards' Guild. */
        val SITHIK = CoordGrid(2592, 3104, 1)
    }
}
