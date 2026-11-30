package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.dragonslayer.DragonSlayer.Companion.DRAGON_SLAYER
import org.rsmod.content.quests.heroesquest.HeroesQuest
import org.rsmod.content.quests.heroesquest.HeroesQuest.Companion.HEROES_QUEST
import org.rsmod.content.quests.lostcity.LostCity.Companion.LOST_CITY
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal.Companion.MERLINS_CRYSTAL
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.SHIELD_OF_ARRAV
import org.rsmod.map.CoordGrid

/**
 * Heroes' Quest, one step per OSRS Wiki Quick guide step, on the code's solo route (the real quest
 * needs a partner from the other gang): Achietties; the Phoenix armband (Straven, Alfonse's
 * gherkin, Charlie, the kitchen's secret wall, Scarface Pete's side door, Charlie's key, Grip shot,
 * Charlie's candlestick, Straven); the ice gloves and the firebird's feather; Gerrant's slime, the
 * blamish oil, the oily rod and a cooked lava eel; then Achietties again. A second playthrough takes
 * the Black Arm armband (Katrine, Grubor, Trobert's papers, Garv in black armour, Grip's key, his
 * drinks cabinet, Grip killed, the treasure room's chest, Katrine).
 *
 * Fights aren't simulated (`npcKilled`) and fishing isn't loaded, so the raw lava eel is given.
 * Loc coords are the real map's (the runner takes the closest loc of that name).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HeroesQuestPlaythroughTest {
    @Test
    fun GameTestState.`heroes quest playthrough`() =
        runPlaythrough(
            playthrough(HEROES_QUEST, HeroesQuest::class) {
                requirements()
                start()
                phoenixArmband()
                feather()
                lavaEel()
                // Handing in the items.
                talk("achietties", at = ACHIETTIES)
                expectComplete()
                expectNotCarrying("hot_feather")
                expectNotCarrying("lava_eel")
                expectNotCarrying("master_thief_armband")
            }
        )

    /** The Black Arm Gang's solo route to the armband (Grip fought after his drinks cabinet). */
    @Test
    fun GameTestState.`heroes quest black arm armband`() =
        runPlaythrough(
            playthrough(HEROES_QUEST, HeroesQuest::class) {
                requirements()
                start()
                setVarp("blackarmgang", BLACK_ARM_COMPLETE)
                talk("katrine", at = KATRINE, options = listOf("Is there any way I can get the rank of master thief?"))
                expectState(HeroesQuest.BA_KATRINE)
                // Grubor answers through his door (OSRS): the password at the door lets you in.
                locOp("grubordoor", "Open", near = GRUBOR_DOOR, radius = 1, options = listOf("Four leaved clover."))
                expectState(HeroesQuest.BA_DOOR)
                talk(
                    "trobert",
                    at = TROBERT,
                    // Inside Grubor's house (through the password door): stand beside him.
                    from = CoordGrid(2809, 3173, 0),
                    options =
                        listOf("So can you help me get Scarface Pete's candlesticks?", "I volunteer to undertake that mission!"),
                )
                expectCarrying("id_papers")
                expectState(HeroesQuest.BA_ID_PAPERS)
                for (piece in listOf("black_full_helm", "black_platebody", "black_platelegs")) {
                    give(piece)
                    wear(piece)
                }
                talk("garv", at = GARV)
                expectState(HeroesQuest.BA_MANSION)
                locOp("garvdoor", "Open", near = GARV_DOOR, radius = 1)
                talk("grip", at = GRIP, options = listOf("So what do my duties involve?", "Anything I can do now?"))
                expectNotCarrying("id_papers")
                expectCarrying("misc_key")
                expectState(HeroesQuest.BA_GRIP_TALK)
                locOp("gripcbshut", "Open", near = CABINET, radius = 1, options = listOf("He won't notice me having a quick look."))
                npcKilled("grip", at = GRIP)
                pickUp("grip_keys", near = GRIP, radius = 2)
                locOp("pete_treasuredoor", "Open", near = TREASURE_DOOR, radius = 1)
                locOp("shutcandlechest", "Open", near = CHEST, radius = 1)
                expectCarrying("petecandlestick")
                expectState(HeroesQuest.BA_CHEST)
                talk("katrine", at = KATRINE)
                expectCarrying("master_thief_armband")
                expectState(HeroesQuest.BA_DONE)
                expectNotCarrying("petecandlestick")
            }
        )

    /** Interruption: walking off from Achietties' hand-in keeps the three items; talking again ends it. */
    @Test
    fun GameTestState.`heroes quest close at achietties then talk again`() =
        runPlaythrough(
            playthrough(HEROES_QUEST, HeroesQuest::class) {
                requirements()
                start()
                // The three items (their routes are played above).
                give("hot_feather")
                give("lava_eel")
                give("master_thief_armband")
                talkAndClose("achietties", closeAfter = 2, at = ACHIETTIES)
                expectState(HeroesQuest.STARTED)
                expectCarrying("hot_feather")
                expectCarrying("lava_eel")
                expectCarrying("master_thief_armband")
                talk("achietties")
                expectComplete()
                expectNotCarrying("hot_feather")
            }
        )

    /**
     * Requirements: Achietties turns you away without the four quests and 55 quest points; the
     * blamish oil needs 25 Herblore and the lava eel 53 Cooking.
     */
    @Test
    fun GameTestState.`heroes quest requirements`() =
        runPlaythrough(
            playthrough(HEROES_QUEST, HeroesQuest::class) {
                talk("achietties", at = ACHIETTIES, options = listOf("Yes."))
                expectState(0)
                for (quest in listOf(SHIELD_OF_ARRAV, LOST_CITY, MERLINS_CRYSTAL, DRAGON_SLAYER)) completeOtherQuest(quest)
                setQuestPoints(START_QP - 1)
                talk("achietties", options = listOf("Yes."))
                expectState(0)
                setQuestPoints(START_QP)
                start()
                give("blamish_snail_slime")
                give("harralandervial")
                setLevel("herblore", 24)
                useOnHeld("blamish_snail_slime", "harralandervial")
                expectNotCarrying("blamish_oil")
                setLevel("herblore", 25)
                useOnHeld("blamish_snail_slime", "harralandervial")
                expectCarrying("blamish_oil")
                give("raw_lava_eel")
                setLevel("cooking", 52)
                useOnLoc("raw_lava_eel", "range", near = RANGE, radius = 1)
                expectNotCarrying("lava_eel")
                setLevel("cooking", 53)
                useOnLoc("raw_lava_eel", "range", near = RANGE, radius = 1)
                expectCarrying("lava_eel")
            }
        )

    private fun PlaythroughBuilder.requirements() {
        for (quest in listOf(SHIELD_OF_ARRAV, LOST_CITY, MERLINS_CRYSTAL, DRAGON_SLAYER)) completeOtherQuest(quest)
        setQuestPoints(START_QP)
        setLevel("cooking", 53)
        setLevel("fishing", 53)
        setLevel("herblore", 25)
        setLevel("mining", 50)
    }

    /** Quick guide: Achietties outside the Heroes' Guild. */
    private fun PlaythroughBuilder.start() {
        talk("achietties", at = ACHIETTIES, options = listOf("Yes.", "I'll start looking for all those things then."))
        expectState(HeroesQuest.STARTED)
    }

    /** Master Thieves' armband, Phoenix Gang (solo: Charlie's inside man fills the partner's part). */
    private fun PlaythroughBuilder.phoenixArmband() {
        setVarp("phoenixgang", PHOENIX_COMPLETE)
        // heroquest on Quest Helper's Phoenix milestones (2-6).
        talk("straven", at = STRAVEN)
        expectState(HeroesQuest.PHX_STRAVEN)
        talk("alfonse_the_waiter", at = ALFONSE, options = listOf("Do you sell Gherkins?"))
        expectState(HeroesQuest.PHX_WAITER)
        locOp("herokitchendoor", "Open", near = KITCHEN_DOOR, radius = 1)
        talk(
            "charlie_the_cook",
            at = CHARLIE,
            options = listOf("I'm a fellow member of the Phoenix gang.", "I want to steal Scarface Pete's candlesticks."),
        )
        expectState(HeroesQuest.PHX_COOK)
        locOp("herokitchenpanel", "Push", near = KITCHEN_PANEL, radius = 1)
        // Pete's side door is locked; Charlie's lads lifted a key that fits it.
        locOp("pete_sidedoor", "Open", near = SIDE_DOOR, radius = 1)
        expectNotCarrying("misc_key")
        talk("charlie_the_cook", at = CHARLIE)
        expectCarrying("misc_key")
        locOp("pete_sidedoor", "Open", near = SIDE_DOOR, radius = 1)
        // Grip shot from the arrowslit room; the inside man grabs a candlestick.
        npcKilled("grip", at = GRIP)
        expectState(HeroesQuest.PHX_CANDLESTICK)
        talk("charlie_the_cook", at = CHARLIE)
        expectCarrying("petecandlestick")
        talk("straven", at = STRAVEN)
        expectCarrying("master_thief_armband")
        expectNotCarrying("petecandlestick")
        expectState(HeroesQuest.PHX_DONE)
    }

    /** Entrana firebird feather: the Ice Queen's gloves (past the rock slide, Mining 50). */
    private fun PlaythroughBuilder.feather() {
        give("bronze_pickaxe")
        locOp("herorockslide", "Mine", near = ROCKSLIDE, radius = 0)
        npcKilled("ice_queen", at = ICE_QUEEN)
        pickUp("ice_gloves", near = ICE_QUEEN, radius = 2)
        wear("ice_gloves")
        npcKilled("fire_bird", at = FIREBIRD)
        pickUp("hot_feather", near = FIREBIRD, radius = 2)
        expectCarrying("hot_feather")
    }

    /** Cooked lava eel: Gerrant's slime, the blamish oil, the oily rod, then a range. */
    private fun PlaythroughBuilder.lavaEel() {
        talk("gerrant", at = GERRANT, options = listOf("I want to find out how to catch a lava eel."))
        expectCarrying("blamish_snail_slime")
        give("harralandervial")
        useOnHeld("blamish_snail_slime", "harralandervial")
        expectCarrying("blamish_oil")
        give("fishing_rod")
        useOnHeld("blamish_oil", "fishing_rod")
        expectCarrying("oily_fishing_rod")
        // TODO: lava eel fishing belongs to the fishing skill (not loaded); the catch is given.
        give("raw_lava_eel")
        useOnLoc("raw_lava_eel", "range", near = RANGE, radius = 1)
        expectCarrying("lava_eel")
    }

    private companion object {
        const val START_QP = 55
        /** Shield of Arrav complete for each gang (`phoenixgang` 10, `blackarmgang` 4). */
        const val PHOENIX_COMPLETE = 10
        const val BLACK_ARM_COMPLETE = 4

        /** World spawns. */
        val ACHIETTIES = coords("0_45_54_22_55")
        val STRAVEN = coords("0_50_152_46_52")
        val ALFONSE = coords("0_43_49_41_52")
        val CHARLIE = coords("0_43_49_37_56")
        val GRIP = coords("0_43_49_22_56")
        val GARV = coords("0_43_49_22_50")
        val KATRINE = coords("0_49_52_50_57")
        val GRUBOR = coords("0_43_49_58_37")
        /** Inside Grubor's house (the spawn list puts him on Grubor's tile). */
        val TROBERT = CoordGrid(2813, 3172, 0)
        val GERRANT = coords("0_47_50_5_26")
        val ICE_QUEEN = coords("0_44_155_50_36")
        val FIREBIRD = coords("0_44_52_31_58")
        /** Real map locs. */
        val KITCHEN_DOOR = CoordGrid(2788, 3189, 0)
        val KITCHEN_PANEL = CoordGrid(2787, 3190, 0)
        val RANGE = CoordGrid(2787, 3191, 0)
        val SIDE_DOOR = CoordGrid(2781, 3197, 0)
        val GRUBOR_DOOR = CoordGrid(2811, 3170, 0)
        val GARV_DOOR = CoordGrid(2774, 3187, 0)
        val CABINET = CoordGrid(2775, 3196, 0)
        val TREASURE_DOOR = CoordGrid(2764, 3197, 0)
        val CHEST = CoordGrid(2766, 3199, 0)
        val ROCKSLIDE = CoordGrid(2838, 3517, 0)
    }
}
