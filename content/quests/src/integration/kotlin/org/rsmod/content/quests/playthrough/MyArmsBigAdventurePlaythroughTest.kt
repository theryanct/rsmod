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
 * and supercompost, Captain Barnaby on Ardougne dock, My Arm and Murcaily in Tai Bwo Wannai, the farming
 * tools, the two rocs, the harvest, Burntmeat's reward and My Arm's secret.
 *
 * The quest's private stages are literal ints, the real OSRS values (Quest Helper
 * MyArmsBigAdventure; MyArmsBigAdventure.Companion): 10/20/30 Burntmeat's start chat, 50 My Arm's
 * talk, 60 lump wanted (and carried), 70 lump eaten, 80 roof, 90 manual, 100 manual read, 110
 * fertilise, 120 treated, 130/140 My Arm's talk, 150 Ardougne docks, 160 Brimhaven dock, 170 My
 * Arm in the village, 180 Murcaily, 200 Murcaily's tuber handed over, 210 the rumble over, 220
 * Ardougne, 230 back to the roof, 240 the farming items (`myarm_fakepatch` 6 raked, 7
 * composted), 250 the baby roc, 260 the giant roc, 270 the spade, 280 harvested, 290 Burntmeat,
 * 300 Burntmeat told, 310 rewarded.
 *
 * The tools go to My Arm in the Quick guide's order (rake, supercompost, tubers, dibber). Fights
 * aren't simulated (`npcKilled`). Captain Barnaby is the real npc on Ardougne dock (`myarm_barnaby`,
 * shown by `myarm_barnabyswap`): the roof talk fades to the docks and he asks first.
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
                expectState(FETCH_LUMP)
                expectCarrying("myarm_lump")
                talk("myarm_multi_kitchen", at = KITCHEN_ARM)
                expectState(ROOF)
                expectNotCarrying("myarm_lump")
            }
        )

    /**
     * Interruption (QH 70): walking off after My Arm eats the lump keeps the eaten state; talking
     * again ("Interrupting the dialogue after giving My Arm the goutweedy lump") goes up to the roof.
     */
    @Test
    fun GameTestState.`my arms big adventure close after the lump is eaten`() =
        runPlaythrough(
            playthrough(MY_ARMS_BIG_ADVENTURE, MyArmsBigAdventure::class) {
                requirements()
                start()
                lump()
                // Pages: 5 lines, then the "My Arm has eaten the goutweedy lump." box.
                talkAndClose("myarm_multi_kitchen", closeAfter = 6, at = KITCHEN_ARM)
                expectState(LUMP_EATEN)
                expectNotCarrying("myarm_lump")
                talk("myarm_multi_kitchen", at = KITCHEN_ARM)
                expectState(ROOF)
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

    /**
     * Quick guide "The adventurer": Burntmeat in the Troll Stronghold kitchen. Walked off three
     * times, at each Quest Helper value of his chat (all "talk to Burntmeat"): right after "Yes."
     * (10), on the first line after the cutscene (20; the re-talk is the Wiki's "after
     * interrupting his cutscene"), right after the last answer (30, his question again).
     */
    private fun PlaythroughBuilder.start() {
        talk("eadgar_troll_chief_cook", at = BURNTMEAT, options = listOf("Yes."), closeAt = CloseAt.AfterPages(0))
        expectState(BEGUN)
        // Pages: his 3 resume lines, "Yah. But Burntmeat..." to "Oh b..." (15), then "You killed..." (18).
        talk("eadgar_troll_chief_cook", closeAt = CloseAt.AfterPages(18))
        expectState(CUTSCENE_SEEN)
        talk("eadgar_troll_chief_cook", options = listOf(LEND_A_HAND), closeAt = CloseAt.AfterPages(0))
        expectState(AGREED)
        talk("eadgar_troll_chief_cook", options = listOf(LEND_A_HAND))
        expectState(MyArmsBigAdventure.STARTED)
    }

    /** My Arm wants the goutweedy lump; a bucket in the Death Plateau cooking pot finds it. */
    private fun PlaythroughBuilder.lump() {
        // Walked off on My Arm's second line (Quest Helper 50, still "talk to My Arm").
        talk("myarm_multi_kitchen", at = KITCHEN_ARM, closeAt = CloseAt.AfterPages(1))
        expectState(ARM_MET)
        talk("myarm_multi_kitchen", at = KITCHEN_ARM)
        expectState(FETCH_LUMP)
        give("bucket_empty")
        useOnLoc("bucket_empty", "death_troll_cauldron", near = COOKING_POT, radius = 3)
        // QH 60 covers the lump in hand too: the state stays.
        expectState(FETCH_LUMP)
        expectCarrying("myarm_lump")
    }

    /** Quick guide "Getting the goutweed" (roof part): the manual, the dung and the supercompost. */
    private fun PlaythroughBuilder.roofPatch() {
        talk("myarm_fixed", at = ROOF_ARM)
        expectState(MANUAL)
        expectCarrying("myarm_book")
        heldOp("myarm_book", "Read")
        expectState(READ)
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

    /**
     * Quick guide "Getting the tubers": the roof talk fades to Ardougne docks, where declining
     * Barnaby leaves you there (My Arm waits on the dock); Barnaby again, the ship lands at
     * Brimhaven and My Arm runs ahead (QH 160 -> 170); My Arm by the store, then Murcaily.
     */
    private fun PlaythroughBuilder.karamja() {
        // My Arm's after-treating talk walked off twice (Quest Helper 130 as it starts, 140 once
        // he names Murcaily: page 4 is "It's a long way..."), then the fade to the docks (150).
        talk("myarm_fixed", at = ROOF_ARM, closeAt = CloseAt.AfterPages(1))
        expectState(PLANNED)
        talk("myarm_fixed", closeAt = CloseAt.AfterPages(4))
        expectState(WALKING)
        talk("myarm_fixed", options = listOf("I think I'll come back another time."))
        expectState(TRIP)
        expectVarbit("myarm_barnabyswap", 1)
        talk("myarm_multi_ardougne", at = ARDOUGNE_ARM)
        expectState(TRIP)
        // Walking off as the ship lands (page 44 after the pick: My Arm's "Urrrgh! My Arm feeling
        // sick...") leaves Quest Helper 160 (talkAfterBoat): My Arm on Brimhaven dock finishes it.
        talk(
            "myarm_barnaby",
            at = BARNABY,
            options = listOf("That is My Arm. We'd like to go to Karamja."),
            closeAt = CloseAt.AfterPages(44),
        )
        expectState(BRIMHAVEN)
        expectVarbit("myarm_barnabyswap", 0)
        talk("myarm_multi_brimhaven", at = BRIMHAVEN_ARM)
        expectState(VILLAGE)
        talk("myarm_multi_village", at = VILLAGE_ARM)
        expectState(MURCAILY)
        // His menu's other options have no transcript, so "A troll called My Arm wants a
        // favour..." is a lone option and runs without a menu. Closed at his tuber box (Quest
        // Helper 200: the tuber handed over), Murcaily again finishes it.
        talk("tbwcu_murcaily_multinpc", at = MURCAILY_SPAWN, closeAt = CloseAt.Box)
        expectState(TUBERS_GIVEN)
        expectCarrying("myarm_hardytubers")
        // Walked off at "Murcaily has given you lots more hardy gout tubers." (page 31: the
        // rumble is over, Quest Helper 210); My Arm by the store finishes it and sails you back
        // (220); My Arm on Ardougne dock sends you to the roof (230).
        talk("tbwcu_murcaily_multinpc", at = MURCAILY_SPAWN, closeAt = CloseAt.AfterPages(31))
        expectState(RUMBLED)
        talk("myarm_multi_village", at = VILLAGE_ARM)
        expectState(ARDOUGNE)
        expectCarrying("myarm_hardytubers")
        talk("myarm_multi_ardougne", at = ARDOUGNE_ARM)
        expectState(READY)
    }

    /** Quick guide "Teaching a troll to farm": the tools, then the baby and giant rocs. */
    private fun PlaythroughBuilder.farming() {
        talk("myarm_fixed", at = ROOF_ARM)
        expectState(GROW)
        give("rake")
        useOnNpc("rake", "myarm_fixed", expectDialogue = false)
        expectState(GROW)
        expectVarbit("myarm_fakepatch", 6)
        give("bucket_supercompost")
        useOnNpc("bucket_supercompost", "myarm_fixed", expectDialogue = false)
        expectVarbit("myarm_fakepatch", 7)
        expectNotCarrying("bucket_supercompost")
        useOnNpc("myarm_hardytubers", "myarm_fixed")
        expectVarbit("myarm_tubers", 1)
        expectNotCarrying("myarm_hardytubers")
        give("dibber")
        useOnNpc("dibber", "myarm_fixed")
        expectState(BIRDS)
        expectVarbit("myarm_fakepatch", 14)
        npcKilled("myarm_baby_roc", at = BABY_ROC_TILE)
        expectState(GIANT_ROC)
        npcKilled("myarm_giant_roc", at = GIANT_ROC_TILE)
        expectState(HARVEST)
    }

    /** Quick guide "The end": the spade, Burntmeat's burnt meat and My Arm's secret. */
    private fun PlaythroughBuilder.ending() {
        talk("myarm_fixed", at = ROOF_ARM)
        expectState(HARVEST)
        // Walking off at the harvest box leaves Quest Helper 280 (talk to My Arm after the
        // harvest); talking to him again finishes it.
        useOnNpc("spade", "myarm_fixed", closeAt = CloseAt.Box)
        expectState(HARVESTED)
        talk("myarm_fixed")
        expectState(TELL_BURNTMEAT)
        // Walked off before the meat (Quest Helper 300); Burntmeat again gives it.
        talk("eadgar_troll_chief_cook", at = BURNTMEAT, closeAt = CloseAt.AfterPages(1))
        expectState(TOLD)
        expectNotCarrying("burnt_meat")
        talk("eadgar_troll_chief_cook")
        expectState(REWARDED)
        expectCarrying("burnt_meat")
        talk("myarm_fixed", at = ROOF_ARM)
        expectComplete()
    }

    private companion object {
        const val LEND_A_HAND = "Alright, I'll lend him a hand."
        const val BEGUN = 10
        const val CUTSCENE_SEEN = 20
        const val AGREED = 30
        const val ARM_MET = 50
        const val FETCH_LUMP = 60
        const val LUMP_EATEN = 70
        const val ROOF = 80
        const val MANUAL = 90
        const val READ = 100
        const val FERTILISE = 110
        const val TREATED = 120
        const val PLANNED = 130
        const val WALKING = 140
        const val TRIP = 150
        const val BRIMHAVEN = 160
        const val VILLAGE = 170
        const val MURCAILY = 180
        const val TUBERS_GIVEN = 200
        const val RUMBLED = 210
        const val ARDOUGNE = 220
        const val READY = 230
        const val GROW = 240
        const val BIRDS = 250
        const val GIANT_ROC = 260
        const val HARVEST = 270
        const val HARVESTED = 280
        const val TELL_BURNTMEAT = 290
        const val TOLD = 300
        const val REWARDED = 310

        /** World spawns: Burntmeat and the kitchen My Arm (Troll Stronghold, level 1). */
        val BURNTMEAT = coords("1_44_157_30_8")
        val KITCHEN_ARM = coords("1_44_157_39_5")
        /** The roof My Arm (`myarm_fixed`, 2830,3697; Companions spawns it). */
        val ROOF_ARM = coords("0_44_57_14_49")
        /** Ardougne dock: Captain Barnaby (QH 2683,3275) and My Arm beside him (`myarm_multi_ardougne`). */
        val BARNABY = coords("0_41_51_59_11")
        val ARDOUGNE_ARM = coords("0_41_51_60_11")
        /** Brimhaven dock (`myarm_multi_brimhaven`, shows at 160; QH talkAfterBoat 2772,3223). */
        val BRIMHAVEN_ARM = coords("0_43_50_20_23")
        /** East of the Tai Bwo Wannai general store (`myarm_multi_village`, QH 2781,3123). */
        val VILLAGE_ARM = coords("0_43_48_29_51")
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
