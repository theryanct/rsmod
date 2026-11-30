package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.junglepotion.JunglePotion.Companion.JUNGLE_POTION
import org.rsmod.content.quests.shilovillage.ShiloDungeons
import org.rsmod.content.quests.shilovillage.ShiloVillage
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE

/**
 * Shilo Village, one step per OSRS Wiki Quick guide step, in the guide's four sections; each later
 * section starts from the state the one before it leaves (seeded with forceState and its items).
 * Loc coords are the rev 243 map placements (tools/agility/maplocs.py).
 *
 * Not driven: the walks (the runner teleports next to each target, so the Cairn Isle rocks, the
 * tomb's rocks and the ways out are skipped), the reading of the Bervirius notes, and the fights:
 * Nazastarool's three forms are "killed" by publishing their kill events.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ShiloVillagePlaythroughTest {
    @Test
    fun GameTestState.`shilo village starting out`() =
        runPlaythrough(
            playthrough(SHILO_VILLAGE, ShiloVillage::class, ShiloDungeons::class) {
                // Requirements: Jungle Potion, 32 Agility, 20 Crafting.
                completeOtherQuest(JUNGLE_POTION)
                setLevel("agility", 32)
                setLevel("crafting", 20)
                // Mosol Rei outside Shilo Village hands over the Wampum belt (the quest stays 0).
                talk(
                    "mosol_rei_multi",
                    at = MOSOL,
                    options =
                        listOf(
                            "Why do I need to run?",
                            "Rashiliyia? Who is she?",
                            "What can we do?",
                            "Why are the undead here?",
                            "Legend you say?",
                            "Oh come on, you must know something.",
                            "Maybe you know someone who does know something?",
                            "I'll go to see the Shaman.",
                            "Yes, I'm sure and I'll take the Wampum belt to Trufitus.",
                        ),
                )
                expectState(0)
                expectCarrying("mosol_wampum_belt")
                // The belt on Trufitus in Tai Bwo Wannai; agreeing to look for Ah Za Rhoon starts
                // it.
                useOnNpc(
                    "mosol_wampum_belt",
                    "trufitus",
                    at = TRUFITUS,
                    options =
                        listOf(
                            "What do you know about Rashiliyia?",
                            "So there is nothing we can do?",
                            "Should I start to evacuate the Island?",
                            "Mosol Rei said something about a legend?",
                            "Why was it called Ah Za Rhoon?",
                            "Thanks for the information!",
                            "Do you know anything more about the temple?",
                            "Tell me more.",
                            "I am going to search for Ah Za Rhoon!",
                            "Yes.",
                        ),
                )
                expectState(ShiloVillage.real(1))
                expectNotCarrying("mosol_wampum_belt")
            }
        )

    @Test
    fun GameTestState.`shilo village ah za rhoon`() =
        runPlaythrough(
            playthrough(SHILO_VILLAGE, ShiloVillage::class, ShiloDungeons::class) {
                // Seed: the quest started (the end of "starting out").
                setLevel("agility", 99) // 32 to climb down; 99 makes the loose rocks' slip rare.
                setLevel("crafting", 20)
                forceState(ShiloVillage.real(1))
                setVarp("shilo_step", 1)
                give("spade")
                give("lit_candle")
                give("rope")
                // The spade on the mound of earth uncovers the fissure.
                useOnLoc(
                    "spade",
                    "ahzarhoon_entrance",
                    near = MOUND,
                ) // Its lines are game messages.
                expectState(ShiloVillage.real(1))
                // A lit candle into the fissure, then the rope (both are lost).
                useOnLoc(
                    "lit_candle",
                    "ahzarhoon_entrance_fissure",
                    near = MOUND,
                    options = listOf("Yes"),
                    expectDialogue = true,
                )
                expectState(ShiloVillage.real(2))
                expectNotCarrying("lit_candle")
                useOnLoc("rope", "ahzarhoon_entrance_fissure", near = MOUND, expectDialogue = true)
                expectState(ShiloVillage.real(3))
                expectNotCarrying("rope")
                // Climb down the fissure (32 Agility).
                locOp(
                    "ahzarhoon_entrance_fissure_withrope",
                    "Search",
                    near = MOUND,
                    options = listOf("Yes, I'll give it a go!"),
                    expectDialogue = true,
                )
                expectState(ShiloVillage.real(3))
                // The cave-in at 2 leads into the ruins.
                locOp(
                    "secretrubble",
                    "Search",
                    near = NORTH_CAVE_IN,
                    radius = 3,
                    options = listOf("Yes, I'll wriggle through."),
                    expectDialogue = true,
                )
                expectState(ShiloVillage.real(3))
                // The loose rocks at 6: the tattered scroll; read it.
                locOp(
                    "secretrubblebook",
                    "Search",
                    near = LOOSE_ROCKS,
                    radius = 3,
                    options =
                        listOf("Yes, I'll carefully move the rocks to see what's behind them."),
                    expectDialogue = true,
                )
                expectCarrying("zqberviriusscroll")
                heldOp(
                    "zqberviriusscroll",
                    "Read",
                    options = listOf("Yes please."),
                    expectDialogue = true,
                )
                expectCarrying("zqberviriusscroll")
                // The sacks at 7: the crumpled scroll; read it.
                locOp("zqsacks", "Search", near = SACKS, radius = 3, expectDialogue = true)
                expectCarrying("zqrashiliyiascroll")
                heldOp(
                    "zqrashiliyiascroll",
                    "Read",
                    options = listOf("Yes please."),
                    expectDialogue = true,
                )
                expectCarrying("zqrashiliyiascroll")
                // The ancient gallows at 8: Zadimus' corpse.
                locOp(
                    "zqgallows",
                    "Search",
                    near = GALLOWS,
                    radius = 3,
                    options = listOf("Yes, I may find something else on the corpse."),
                    expectDialogue = true,
                )
                expectCarrying("zqzadimusbones")
                // Bury the corpse by the tribal statue near Trufitus' hut. (The use only walks the
                // player to the statue, as the runner has no plain walk step; nothing handles it.)
                useOnLoc("zqzadimusbones", "tbwt_tribal_statue", near = TRIBAL_STATUE, radius = 1)
                heldOp("zqzadimusbones", "Bury", expectDialogue = true)
                expectState(ShiloVillage.real(4))
                expectNotCarrying("zqzadimusbones")
                expectCarrying("zqboneshard")
            }
        )

    @Test
    fun GameTestState.`shilo village tomb of bervirius`() =
        runPlaythrough(
            playthrough(SHILO_VILLAGE, ShiloVillage::class, ShiloDungeons::class) {
                // Seed: Zadimus buried (the end of "Ah Za Rhoon").
                setLevel("agility", 32)
                setLevel("crafting", 20)
                forceState(ShiloVillage.real(4))
                setVarp("shilo_step", 4)
                give("bronzecraftwire")
                give("chisel")
                // Cairn Isle's well stacked rocks: crawl in (32 Agility).
                locOp(
                    "zqrocks",
                    "Search",
                    near = CAIRN,
                    radius = 3,
                    options = listOf("Yes please, I can think of nothing nicer!"),
                    expectDialogue = true,
                )
                expectState(ShiloVillage.real(4))
                // The dolmen: the sword pommel, the locating crystal and Bervirius' notes.
                locOp(
                    "zqdolmen",
                    "Search",
                    near = BERVIRIUS_DOLMEN,
                    radius = 3,
                    expectDialogue = true,
                )
                expectState(ShiloVillage.real(6))
                expectCarrying("zqbevsword")
                expectCarrying("zqcrystal")
                expectCarrying("zqberviriusscroll2")
                // A chisel on the pommel makes the bone beads; bronze wire the Beads of the Dead.
                useOnHeld("chisel", "zqbevsword")
                expectCarrying("zqbonebeads")
                expectNotCarrying("zqbevsword")
                useOnHeld("bronzecraftwire", "zqbonebeads")
                expectCarrying("zqdeadbeads")
                expectNotCarrying("zqbonebeads")
                expectNotCarrying("bronzecraftwire")
            }
        )

    @Test
    fun GameTestState.`shilo village tomb of rashiliyia and finishing up`() =
        runPlaythrough(
            playthrough(SHILO_VILLAGE, ShiloVillage::class, ShiloDungeons::class) {
                // Seed: Bervirius' tomb found and the Beads of the Dead made.
                setLevel("agility", 32)
                setLevel("crafting", 20)
                forceState(ShiloVillage.real(6))
                setVarp("shilo_step", 6)
                give("zqdeadbeads")
                give("zqboneshard")
                give("chisel")
                give("bones", 3)
                // The bright green palm tree reveals the carved doors.
                locOp("zqquest_hidytree", "Search", near = PALMS, radius = 3) // Game messages.
                expectVarbit("zqdoor_multi", 1)
                // Search the doors: the keyhole.
                locOp("hillsideclosedl", "Search", near = DOORS, radius = 3, expectDialogue = true)
                expectVarbit("zqdoor_multi", 1)
                // A chisel on the bone shard makes the bone key (20 Crafting, once the doors show).
                useOnHeld("chisel", "zqboneshard")
                expectCarrying("zqbonekey")
                expectNotCarrying("zqboneshard")
                // Wear the Beads of the Dead; the key opens the doors.
                wear("zqdeadbeads")
                expectNotCarrying("zqdeadbeads")
                useOnLoc(
                    "zqbonekey",
                    "hillsideclosedl",
                    near = DOORS,
                    radius = 3,
                    expectDialogue = true,
                )
                expectState(ShiloVillage.real(7))
                // The ancient gate (the beads keep Rashiliyia off; no undead rise).
                locOp("zombiequeengateclosedl", "Open", near = TOMB_GATE, radius = 3)
                expectState(ShiloVillage.real(7))
                // Three bones (used, not buried) in the tomb doors.
                useOnLoc(
                    "bones",
                    "thzq_tombrooml1",
                    near = TOMB_DOORS,
                    radius = 3,
                    expectDialogue = true,
                )
                expectState(ShiloVillage.real(8))
                useOnLoc(
                    "bones",
                    "thzq_tombrooml1",
                    near = TOMB_DOORS,
                    radius = 3,
                    expectDialogue = true,
                )
                expectState(ShiloVillage.real(9))
                useOnLoc(
                    "bones",
                    "thzq_tombrooml1",
                    near = TOMB_DOORS,
                    radius = 3,
                    expectDialogue = true,
                )
                expectState(ShiloVillage.real(10))
                expectNotCarrying("bones")
                // The dolmen raises Nazastarool; his three forms.
                locOp(
                    "zqrashdolmen",
                    "Search",
                    near = TOMB_DOLMEN,
                    radius = 3,
                    expectDialogue = true,
                )
                expectState(ShiloVillage.real(10))
                npcKilled("zq_mainzombie1", at = NAZ_SPAWN, scripted = true)
                expectState(ShiloVillage.real(11))
                npcKilled("zq_mainzombie2", at = NAZ_SPAWN, scripted = true)
                expectState(ShiloVillage.real(12))
                npcKilled("zq_mainzombie3", at = NAZ_SPAWN, scripted = true)
                expectState(ShiloVillage.real(13))
                // Rashiliyia's corpse (straight to the inventory as the ghost falls).
                expectCarrying("zqcorpse")
                // Finishing up: the corpse on Bervirius' dolmen on Cairn Isle.
                useOnLoc(
                    "zqcorpse",
                    "zqdolmen",
                    near = BERVIRIUS_DOLMEN,
                    radius = 3,
                    expectDialogue = true,
                )
                expectNotCarrying("zqcorpse")
                expectComplete()
            }
        )

    private companion object {
        /** World spawns: Mosol Rei (infobox spawns), Trufitus (quests npcs.toml). */
        val MOSOL = coords("0_45_46_3_7")
        val TRUFITUS = coords("0_43_48_57_14")

        /* Map locs (rev 243). */
        /** The mound of earth `ahzarhoon_entrance` (2921,2999). */
        val MOUND = coords("0_45_46_41_55")
        /** The north cave-in (2887,9373). */
        val NORTH_CAVE_IN = coords("0_45_146_7_29")
        /** The loose rocks (2885,9317), sacks (2939,9285) and gallows (2934,9325). */
        val LOOSE_ROCKS = coords("0_45_145_5_37")
        val SACKS = coords("0_45_145_59_5")
        val GALLOWS = coords("0_45_145_54_45")
        /** Tai Bwo Wannai's tribal statue (2795,3090). */
        val TRIBAL_STATUE = coords("0_43_48_43_18")
        /** Cairn Isle's well stacked rocks (2762,2990) and Bervirius' dolmen (2766,9364). */
        val CAIRN = coords("0_43_46_10_46")
        val BERVIRIUS_DOLMEN = coords("0_43_146_14_20")
        /** The palm trees (2915,3092) and hillside doors (2916-2917,3090). */
        val PALMS = coords("0_45_48_35_20")
        val DOORS = coords("0_45_48_36_18")
        /**
         * The ancient gate (2928,9516), the first tomb doors (2892,9480) and dolmen (2892,9487).
         */
        val TOMB_GATE = coords("0_45_148_48_44")
        val TOMB_DOORS = coords("0_45_148_12_8")
        val TOMB_DOLMEN = coords("0_45_148_12_15")
        /** Nazastarool's spawn in the first tomb room (ShiloDungeons NAZ_SPAWN_1, 2890,9484). */
        val NAZ_SPAWN = coords("0_45_148_10_12")
    }
}
