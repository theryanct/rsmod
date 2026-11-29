package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.eadgarsruse.EadgarsRuse.Companion.EADGARS_RUSE
import org.rsmod.content.quests.junglepotion.JunglePotion.Companion.JUNGLE_POTION
import org.rsmod.content.quests.myarmsbigadventure.MyArmsBigAdventure
import org.rsmod.content.quests.myarmsbigadventure.MyArmsBigAdventure.Companion.MY_ARMS_BIG_ADVENTURE
import org.rsmod.content.quests.thefeud.TheFeud.Companion.THE_FEUD
import org.rsmod.map.CoordGrid

/**
 * My Arm's Big Adventure, one step per OSRS Wiki Quick guide step: Burntmeat, My Arm in the
 * kitchen, the goutweedy lump from the Death Plateau pot, the roof, the farming manual, the dung
 * and supercompost, Captain Barnaby's ship, My Arm and Murcaily in Tai Bwo Wannai, the farming
 * tools, the two rocs, the harvest, Burntmeat's reward and My Arm's secret.
 *
 * The quest's private stages are literal ints (MyArmsBigAdventure.Companion): 30 lump wanted, 40
 * lump found, 90 roof, 100 manual, 110 fertilise, 120 treated, 160 Brimhaven, 170 Murcaily, 220
 * back on the roof, 230 weeds, 240 weeded, 250 planted, 260 baby roc, 270 giant roc, 280 roc dead,
 * 290 harvest, 300 harvested, 310 rewarded.
 *
 * The tools go to My Arm in the code's order (rake, tubers, dibber, then supercompost to grow it);
 * the Quick guide gives the compost before the tubers, which the quest would turn away (the patch
 * is already treated). Fights aren't simulated (`npcKilled`); Captain Barnaby speaks within My
 * Arm's conversation (the quest folds the docks into it).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MyArmsBigAdventurePlaythroughTest {
    @Test
    fun GameTestState.`my arms big adventure playthrough`() =
        runPlaythrough(
            playthrough(MY_ARMS_BIG_ADVENTURE, MyArmsBigAdventure::class) {
                requirements()
                start()
                lump()
                // Quick guide: give My Arm the lump; he leads you up to the roof.
                talk("myarm_multi_kitchen", at = KITCHEN_ARM)
                expectState(ROOF)
                expectNotCarrying("myarm_lump")
                roofPatch()
                karamja()
                farming()
                ending()
            }
        )

    /**
     * Interruption: walking off from My Arm before he eats the lump keeps it (and the state);
     * talking again hands it over and goes up to the roof.
     */
    @Test
    fun GameTestState.`my arms big adventure close at the lump hand-in`() =
        runPlaythrough(
            playthrough(MY_ARMS_BIG_ADVENTURE, MyArmsBigAdventure::class) {
                requirements()
                start()
                lump()
                talkAndClose("myarm_multi_kitchen", closeAfter = 2, at = KITCHEN_ARM)
                expectState(HAVE_LUMP)
                expectCarrying("myarm_lump")
                talk("myarm_multi_kitchen", at = KITCHEN_ARM)
                expectState(ROOF)
                expectNotCarrying("myarm_lump")
            }
        )

    /**
     * Requirements: Eadgar's Ruse, The Feud and Jungle Potion, 29 Farming and 10 Woodcutting.
     * Burntmeat turns you away at 28 Farming or 9 Woodcutting and starts the quest at 29 / 10.
     */
    @Test
    fun GameTestState.`my arms big adventure requirements`() =
        runPlaythrough(
            playthrough(MY_ARMS_BIG_ADVENTURE, MyArmsBigAdventure::class) {
                completeOtherQuest(EADGARS_RUSE)
                completeOtherQuest(THE_FEUD)
                completeOtherQuest(JUNGLE_POTION)
                setLevel("woodcutting", 10)
                setLevel("farming", 28)
                talk("eadgar_troll_chief_cook", at = BURNTMEAT)
                expectState(0)
                setLevel("farming", 29)
                setLevel("woodcutting", 9)
                talk("eadgar_troll_chief_cook")
                expectState(0)
                setLevel("woodcutting", 10)
                start()
            }
        )

    private fun PlaythroughBuilder.requirements() {
        completeOtherQuest(EADGARS_RUSE)
        completeOtherQuest(THE_FEUD)
        completeOtherQuest(JUNGLE_POTION)
        setLevel("farming", 29)
        setLevel("woodcutting", 10)
    }

    /** Quick guide "The adventurer": Burntmeat in the Troll Stronghold kitchen, then My Arm. */
    private fun PlaythroughBuilder.start() {
        talk(
            "eadgar_troll_chief_cook",
            at = BURNTMEAT,
            options = listOf("Yes.", "Alright, I'll lend him a hand."),
        )
        expectState(MyArmsBigAdventure.STARTED)
    }

    /** My Arm wants the goutweedy lump; a bucket in the Death Plateau cooking pot finds it. */
    private fun PlaythroughBuilder.lump() {
        talk("myarm_multi_kitchen", at = KITCHEN_ARM)
        expectState(FETCH_LUMP)
        give("bucket_empty")
        useOnLoc("bucket_empty", "death_troll_cauldron", near = COOKING_POT, radius = 3)
        expectState(HAVE_LUMP)
        expectCarrying("myarm_lump")
    }

    /** Quick guide "Getting the goutweed" (roof part): the manual, the dung and the supercompost. */
    private fun PlaythroughBuilder.roofPatch() {
        talk("myarm_fixed", at = ROOF_ARM)
        expectState(MANUAL)
        expectCarrying("myarm_book")
        heldOp("myarm_book", "Read")
        // The manual's read flag lives in myarm_progress.
        relog()
        talk("myarm_fixed")
        expectState(FERTILISE)
        give("spade")
        give("feud_camel_pooh_bucket", 3)
        give("bucket_supercompost", 7)
        useOnLoc("feud_camel_pooh_bucket", "myarm_fakepatch_soil1", near = PATCH, radius = 4)
        expectVarbit("myarm_dung", 1)
        relog()
        expectVarbit("myarm_dung", 1)
        repeat(2) {
            useOnLoc("feud_camel_pooh_bucket", "myarm_fakepatch_soil1", near = PATCH, radius = 4)
        }
        expectVarbit("myarm_dung", 3)
        expectNotCarrying("feud_camel_pooh_bucket")
        repeat(7) {
            useOnLoc("bucket_supercompost", "myarm_fakepatch_soil1", near = PATCH, radius = 4)
        }
        expectVarbit("myarm_supercompost", 7)
        expectState(TREATED)
        expectNotCarrying("bucket_supercompost")
    }

    /** Quick guide "Getting the tubers": Barnaby's ship, My Arm by the store, then Murcaily. */
    private fun PlaythroughBuilder.karamja() {
        talk("myarm_fixed", at = ROOF_ARM, options = listOf("That is My Arm. We'd like to go to Karamja."))
        expectState(BRIMHAVEN)
        talk("myarm_multi_brimhaven", at = BRIMHAVEN_ARM)
        expectState(MURCAILY)
        // His menu's other options have no transcript, so "A troll called My Arm wants a
        // favour..." is a lone option and runs without a menu.
        talk("tbwcu_murcaily_multinpc", at = MURCAILY_SPAWN)
        expectState(ARDOUGNE)
        expectCarrying("myarm_hardytubers")
    }

    /** Quick guide "Teaching a troll to farm": the tools, then the baby and giant rocs. */
    private fun PlaythroughBuilder.farming() {
        talk("myarm_fixed", at = ROOF_ARM)
        expectState(WEEDS)
        give("rake")
        useOnNpc("rake", "myarm_fixed", expectDialogue = false)
        expectState(WEEDED)
        useOnNpc("myarm_hardytubers", "myarm_fixed")
        expectVarbit("myarm_tubers", 1)
        expectNotCarrying("myarm_hardytubers")
        give("dibber")
        useOnNpc("dibber", "myarm_fixed")
        expectState(PLANTED)
        give("bucket_supercompost")
        useOnNpc("bucket_supercompost", "myarm_fixed")
        expectState(BABY_ROC)
        npcKilled("myarm_baby_roc", at = BABY_ROC_TILE)
        expectState(GIANT_ROC)
        npcKilled("myarm_giant_roc", at = GIANT_ROC_TILE)
        expectState(ROC_DEAD)
    }

    /** Quick guide "The end": the spade, Burntmeat's burnt meat and My Arm's secret. */
    private fun PlaythroughBuilder.ending() {
        talk("myarm_fixed", at = ROOF_ARM)
        expectState(HARVEST)
        useOnNpc("spade", "myarm_fixed")
        expectState(HARVESTED)
        talk("eadgar_troll_chief_cook", at = BURNTMEAT)
        expectState(REWARDED)
        expectCarrying("burnt_meat")
        talk("myarm_fixed", at = ROOF_ARM)
        expectComplete()
    }

    private companion object {
        const val FETCH_LUMP = 30
        const val HAVE_LUMP = 40
        const val ROOF = 90
        const val MANUAL = 100
        const val FERTILISE = 110
        const val TREATED = 120
        const val BRIMHAVEN = 160
        const val MURCAILY = 170
        const val ARDOUGNE = 220
        const val WEEDS = 230
        const val WEEDED = 240
        const val PLANTED = 250
        const val BABY_ROC = 260
        const val GIANT_ROC = 270
        const val ROC_DEAD = 280
        const val HARVEST = 290
        const val HARVESTED = 300
        const val REWARDED = 310

        /** World spawns: Burntmeat and the kitchen My Arm (Troll Stronghold, level 1). */
        val BURNTMEAT = coords("1_44_157_30_8")
        val KITCHEN_ARM = coords("1_44_157_27_6")
        /** The roof My Arm (`myarm_fixed`, 2830,3697; Companions spawns it). */
        val ROOF_ARM = coords("0_44_57_14_49")
        /** By Jiminua's store, Karamja (`myarm_multi_brimhaven`). */
        val BRIMHAVEN_ARM = coords("0_43_48_23_50")
        val MURCAILY_SPAWN = coords("0_44_48_0_12")
        /** Wiki map: the cooking pot on Death Plateau. */
        val COOKING_POT = CoordGrid(2863, 3590, 0)
        /** Wiki map: the Troll Stronghold roof herb patch (My Arm's fake patch). */
        val PATCH = CoordGrid(2826, 3694, 0)
        /** Where the quest spawns the rocs (MyArmsBigAdventure.Companion). */
        val BABY_ROC_TILE = CoordGrid(2827, 3692, 0)
        val GIANT_ROC_TILE = CoordGrid(2824, 3686, 0)
    }
}
