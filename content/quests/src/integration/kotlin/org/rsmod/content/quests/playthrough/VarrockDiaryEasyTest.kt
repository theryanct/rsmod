package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.content.generic.shops.GenericShopsScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.VarrockEasyScript
import org.rsmod.content.other.diaries.VarrockMuseumScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.demonslayer.DemonSlayer.Companion.DEMON_SLAYER
import org.rsmod.content.quests.grandtree.GrandTree.Companion.GRAND_TREE
import org.rsmod.content.quests.hazeelcult.HazeelCult.Companion.HAZEEL_CULT
import org.rsmod.content.quests.makinghistory.MakingHistory.Companion.MAKING_HISTORY
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal.Companion.MERLINS_CRYSTAL
import org.rsmod.content.quests.observatory.ObservatoryQuest.Companion.OBSERVATORY_QUEST
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.SHIELD_OF_ARRAV
import org.rsmod.content.quests.templeofikov.TempleOfIkov.Companion.TEMPLE_OF_IKOV
import org.rsmod.content.quests.whatliesbelow.WhatLiesBelow.Companion.WHAT_LIES_BELOW
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.construction.Sawmill
import org.rsmod.content.skills.crafting.Crafting
import org.rsmod.content.skills.fishing.scripts.Fishing
import org.rsmod.content.skills.mining.scripts.Mining
import org.rsmod.content.skills.runecraft.Runecraft
import org.rsmod.content.skills.thieving.Thieving
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * P2b Achievement Diaries: Varrock Easy (Ryan 2026-11-30), on the Quest Helper spine. Each task
 * runs through its REAL hook (the npc op / loc op / skill action), then the region's task varps
 * must hold exactly that task's QH bit (VarrockEasy: bits 1-14) and nothing else. Haig Halen's
 * Kudos (11): kudos come from telling Historian Minas about completed quests (VarrockMuseumScript).
 */
@Execution(ExecutionMode.SAME_THREAD)
class VarrockDiaryEasyTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Varrock task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Varrock), "bits")
        }
        expectVarbit("varrock_easy_count", 1)
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class,
                *scripts, block = block,
            )
        )

    @Test
    fun GameTestState.`1 browsing thessalia's store`() = task(GenericShopsScript::class) {
        npcOp("thessalia_normal", "Trade", at = THESSALIA, expectDialogue = false)
        server("Thessalia's shop is open") { check(it.openedShop != null) { "Trade opened no shop" } }
        expectOnlyBit(1)
    }

    @Test
    fun GameTestState.`2 aubury's essence mine teleport`() = task(Runecraft::class) {
        completeOtherQuest(RUNE_MYSTERIES)
        talk("aubury_2op", at = AUBURY, options = listOf("Can you teleport me to the Rune Essence?"))
        expectOnlyBit(2)
    }

    @Test
    fun GameTestState.`3 mining iron in the south-east varrock mine`() = task(Mining::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        // Rocks never deplete: one free slot ends the auto-repeat after one ore (noted gathering off).
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 26)
        standAt(VARROCK_MINE, teleport = true)
        locOp("ironrock1", "Mine", near = VARROCK_IRON, radius = 3)
        idle(40)
        expectCarrying("iron_ore")
        expectOnlyBit(3)
    }

    @Test
    fun GameTestState.`4 a normal plank at the sawmill`() = task(Sawmill::class) {
        give("logs")
        give("coins", 100)
        npcOp("poh_sawmill_opp", "Buy-plank", at = SAWMILL, from = COUNTER, expectDialogue = false)
        expectCarrying("woodplank")
        expectOnlyBit(4)
    }

    @Test
    fun GameTestState.`5 entering the stronghold of security's second level`() = task(TransportFallback::class) {
        standAt(WAR_LADDER_STAND, teleport = true)
        locOp("sos_war_ladd_down", "Climb-down", near = WAR_LADDER, radius = 3)
        idle(3)
        server("on the Famine level") {
            val c = it.coords
            check(c.level == 0 && c.x in 1984..2047 && c.z in 5184..5247) { "landed at $c, not by $FAMINE_ARRIVAL" }
        }
        expectOnlyBit(5)
    }

    @Test
    fun GameTestState.`6 jumping the fence south of varrock`() = task(Agility::class) {
        setLevel("agility", 13)
        standAt(FENCE_SOUTH, teleport = true)
        locOp("lumbridge_sc_fencejump", "Jump-over", near = FENCE, radius = 3)
        idle(5)
        expectOnlyBit(6)
    }

    @Test
    fun GameTestState.`7 chopping a dying tree in the lumber yard`() = task(Woodcutting::class) {
        setLevel("woodcutting", 99)
        give("bronze_axe")
        // One free slot ends the auto-repeat after one log (noted gathering off).
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 26)
        standAt(DYING_TREE_STAND, teleport = true)
        locOp("fai_varrock_dead_tree", "Chop down", near = DYING_TREE, radius = 1)
        idle(40)
        expectCarrying("logs")
        expectOnlyBit(7)
    }

    @Test
    fun GameTestState.`8 buying a newspaper from benny`() = task(VarrockEasyScript::class) {
        give("coins", 50)
        talk(
            "qip_soa_newspaperseller",
            at = BENNY,
            options = listOf("Can I have a newspaper, please?", "Sure, here you go..."),
        )
        expectCarrying("qip_soa_newspaper2")
        expectNotCarrying("coins")
        expectOnlyBit(8)
    }

    @Test
    fun GameTestState.`benny sells no paper without 50 coins`() = task(VarrockEasyScript::class) {
        give("coins", 49)
        talk("qip_soa_newspaperseller", at = BENNY, options = listOf("How much does a paper cost?"))
        expectHeard("Well, no cash, no paper. Live in ignorance.")
        expectNotCarrying("qip_soa_newspaper2")
        server("no Varrock bit") { p -> assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Varrock)) }
    }

    @Test
    fun GameTestState.`9 giving a stray dog a bone`() = task(VarrockEasyScript::class) {
        give("bones")
        useOnNpc("bones", "dog_stray", at = STRAY_DOG, expectDialogue = false)
        expectNotCarrying("bones")
        expectOnlyBit(9)
    }

    @Test
    fun GameTestState.`meat feeds a stray dog but isn't a bone`() = task(VarrockEasyScript::class) {
        give("cooked_meat")
        useOnNpc("cooked_meat", "dog_stray", at = STRAY_DOG, expectDialogue = false)
        expectNotCarrying("cooked_meat")
        server("no Varrock bit") { p -> assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Varrock)) }
    }

    @Test
    fun GameTestState.`toby gives varrock armour 1 once all easy tasks are done`() = task(VarrockEasyScript::class) {
        // QH VarrockEasy bits 1-14.
        setVarp("varrock_achievement_diary", 0x7FFE)
        talk("toby_varrock_diary", at = TOBY, options = listOf("Bye!"))
        expectCarrying("varrock_armour_easy")
        expectCarrying("diary_easy_lamp")
        expectVarbit("varrock_easy_reward", 1)
        // A relog: the task varp is saved and the login recount rebuilds the tab's count.
        relog()
        expectVarbit("varrock_easy_count", 14)
        expectVarbit("varrock_diary_easy_complete", 1)
        expectVarbit("varrock_easy_reward", 1)
    }

    @Test
    fun GameTestState.`10 firing a bowl in the barbarian village oven`() = task(Crafting::class) {
        setLevel("crafting", 99)
        give("bowl_unfired")
        standAt(POTTERY, teleport = true)
        // Used on the oven, the menu lists only what that item makes (the bowl).
        useOnLoc("bowl_unfired", "fai_barbarian_pottery_oven", near = OVEN, radius = 3)
        idle(10)
        expectCarrying("bowl_empty")
        expectOnlyBit(10)
    }

    @Test
    fun GameTestState.`12 crafting earth runes`() = task(Runecraft::class) {
        setLevel("runecrafting", 9)
        give("blankrune", 5)
        standAt(EARTH_ALTAR, teleport = true)
        locOp("earth_altar", "Craft-rune", near = EARTH_ALTAR, radius = 12)
        expectCarrying("earthrune", 5)
        expectOnlyBit(12)
    }

    @Test
    fun GameTestState.`13 catching trout at barbarian village`() = task(Fishing::class) {
        // 29: Lure can't roll salmon (30) yet.
        setLevel("fishing", 29)
        give("fly_fishing_rod")
        give("feather", 50)
        // Spots never deplete: one free slot ends the auto-repeat (noted gathering off).
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 25)
        standAt(BARBARIAN_SHORE, teleport = true)
        npcOp("0_48_53_freshfish", "Lure", at = BARBARIAN_SPOT, expectDialogue = false)
        idle(300)
        expectCarrying("raw_trout")
        expectOnlyBit(13)
    }

    @Test
    fun GameTestState.`14 stealing from the varrock tea stall`() = task(Thieving::class) {
        setLevel("thieving", 99)
        // Noted gathering (default on) would note the tea.
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        standAt(TEA_STALL_STAND, teleport = true)
        locOp("tea_stall", "Steal-from", near = TEA_STALL, radius = 3)
        idle(5)
        expectCarrying("cup_of_tea")
        expectOnlyBit(14)
    }

    @Test
    fun GameTestState.`iron mined at al kharid sets no varrock bit`() = task(Mining::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        server("noted gathering off") { it.setFeature(Feature.NotedGathering, false) }
        give("bronze_bar", 26)
        standAt(AL_KHARID_IRON, teleport = true)
        locOp("ironrock1", "Mine", near = AL_KHARID_IRON, radius = 14)
        idle(40)
        expectCarrying("iron_ore")
        server("no Varrock bit outside Varrock") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Varrock))
        }
    }

    @Test
    fun GameTestState.`11 speaking to haig halen with 50 kudos`() =
        task(VarrockMuseumScript::class, ShieldOfArrav::class) {
            // Ten quests x 5 kudos (Wiki Kudos "Quests that grant rewards").
            for (quest in FIFTY_KUDOS) completeOtherQuest(quest)
            talk("vm_timeline_historian", at = MINAS, options = listOf(INFORMATION))
            expectVarbit("vm_kudos", 50)
            for (flag in FIFTY_KUDOS_FLAGS) expectVarbit(flag, 1)
            expectVarbit("vm_surok", 0)
            expectCarrying("vm_reward_arrav")
            expectCarrying("vm_reward_merlin")
            expectCarrying("vm_reward_history")
            talk("curator", at = CURATOR)
            expectOnlyBit(11)
        }

    /** world review: an onTalk observer never binds Talk-to, so every observed npc needs its own handler. */
    @Test
    fun GameTestState.`every onTalk observer npc has a quest talk handler`() =
        task(VarrockMuseumScript::class, ShieldOfArrav::class) {
            server("no unbound onTalk observers") {
                assertEquals(emptyList<Int>(), org.rsmod.content.quests.framework.QuestTalk.unboundObservers())
            }
        }

    @Test
    fun GameTestState.`haig halen under 50 kudos sets no varrock bit`() =
        task(VarrockMuseumScript::class, ShieldOfArrav::class) {
            for (quest in FIFTY_KUDOS.drop(1)) completeOtherQuest(quest)
            talk("vm_timeline_historian", at = MINAS, options = listOf(INFORMATION))
            expectVarbit("vm_kudos", 45)
            talk("curator", at = CURATOR)
            server("no Varrock bit") { p -> assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Varrock)) }
        }

    @Test
    fun GameTestState.`telling minas twice gives no extra kudos`() = task(VarrockMuseumScript::class) {
        completeOtherQuest(RUNE_MYSTERIES)
        talk("vm_timeline_historian", at = MINAS, options = listOf(INFORMATION))
        expectVarbit("vm_kudos", 5)
        expectVarbit("vm_runes", 1)
        talk("vm_timeline_historian", at = MINAS, options = listOf(INFORMATION))
        expectHeard(
            "No matter. I'm sure you'll find more. Look around the Museum, explore the city and maybe " +
                "do some quests, and I'm sure you'll find out something worth telling.",
        )
        expectVarbit("vm_kudos", 5)
    }

    @Test
    fun GameTestState.`telling minas about shield of arrav gives the antique lamp`() =
        task(VarrockMuseumScript::class) {
            completeOtherQuest(SHIELD_OF_ARRAV)
            talk("vm_timeline_historian", at = MINAS, options = listOf(INFORMATION))
            expectVarbit("vm_soa", 1)
            expectVarbit("vm_kudos", 5)
            expectCarrying("vm_reward_arrav")
            expectNotCarrying("vm_reward_merlin")
            // Kudos and display flags are saved (varps `vm` / `vm_displays`).
            relog()
            expectVarbit("vm_soa", 1)
            expectVarbit("vm_kudos", 5)
        }

    @Test
    fun GameTestState.`what lies below needs the dagon'hai history`() = task(VarrockMuseumScript::class) {
        completeOtherQuest(WHAT_LIES_BELOW)
        talk("vm_timeline_historian", at = MINAS, options = listOf(INFORMATION))
        expectHeard("That sounds good - bring me that and we'll create a display.")
        expectVarbit("vm_surok", 0)
        expectVarbit("vm_kudos", 0)
        give("surok_tome")
        talk("vm_timeline_historian", at = MINAS, options = listOf(INFORMATION))
        expectVarbit("vm_surok", 1)
        expectVarbit("vm_kudos", 5)
    }

    private companion object {
        const val INFORMATION = "I have some information which might be of use in your displays."
        /** The ten built quests Minas credits without an item (What Lies Below needs a book). */
        val FIFTY_KUDOS =
            listOf(
                DEMON_SLAYER, SHIELD_OF_ARRAV, RUNE_MYSTERIES, OBSERVATORY_QUEST, MERLINS_CRYSTAL,
                GRAND_TREE, PRIEST_IN_PERIL, MAKING_HISTORY, TEMPLE_OF_IKOV, HAZEEL_CULT,
            )
        val FIFTY_KUDOS_FLAGS =
            listOf(
                "vm_silverlight", "vm_soa", "vm_runes", "vm_observatory", "vm_excalibur",
                "vm_glider", "vm_salveknights", "vm_lathas", "vm_staff_of_armadyl", "vm_ardy",
            )
        /** Historian Minas (Wiki 3265,3454 plane 1) and Curator Haig Halen (quests npcs.toml). */
        val MINAS = CoordGrid(3265, 3454, 1)
        val CURATOR = CoordGrid(3256, 3448, 0)
        /** Benny (diaries npcs.toml, Wiki map 3220,3431) and Toby (world-spawns, 3225,3415). */
        val BENNY = CoordGrid(3220, 3431, 0)
        val TOBY = CoordGrid(3225, 3415, 0)
        /** A Varrock stray dog spawn (world-spawns npcs.toml 0_50_53_0_7; Wiki x:3200,y:3399). */
        val STRAY_DOG = CoordGrid(3200, 3399, 0)
        val THESSALIA = CoordGrid(3206, 3416, 0)
        val AUBURY = CoordGrid(3253, 3402, 0)
        /** South-east Varrock mine: ironrock1 at 3285,3369 (cache map), a free tile beside it. */
        val VARROCK_IRON = CoordGrid(3285, 3369, 0)
        val VARROCK_MINE = CoordGrid(3287, 3367, 0)
        /** The Lumber Yard's sawmill operator (3302,3492) and the tile across his counter. */
        val SAWMILL = coords("0_51_54_38_36")
        val COUNTER = CoordGrid(3302, 3491, 0)
        /** The Vault of War's down ladder (1902,5222) and its loc_transports.tsv landing. */
        val WAR_LADDER = CoordGrid(1902, 5222, 0)
        val WAR_LADDER_STAND = CoordGrid(1903, 5222, 0)
        val FAMINE_ARRIVAL = CoordGrid(2042, 5245, 0)
        /** lumbridge_sc_fencejump at 3240,3335; agility.tsv sides 3240,3334 / 3240,3335. */
        val FENCE = CoordGrid(3240, 3335, 0)
        val FENCE_SOUTH = CoordGrid(3240, 3334, 0)
        /** One of the Lumber Yard's seven fai_varrock_dead_tree placements. */
        val DYING_TREE = CoordGrid(3298, 3498, 0)
        val DYING_TREE_STAND = CoordGrid(3297, 3498, 0)
        /** Barbarian Village pottery: the oven at 3084,3407. */
        val OVEN = CoordGrid(3084, 3407, 0)
        val POTTERY = CoordGrid(3085, 3407, 0)
        /** The earth altar's arrival tile (RunecraftData); the altar is at 2657,4840. */
        val EARTH_ALTAR = CoordGrid(2655, 4830, 0)
        /** Barbarian Village rod spot (npcs_infobox.toml) and Ryan's shore tile (FishingSpotStaticTest). */
        val BARBARIAN_SPOT = CoordGrid(3104, 3424, 0)
        val BARBARIAN_SHORE = CoordGrid(3105, 3430, 0)
        val TEA_STALL = CoordGrid(3269, 3410, 0)
        val TEA_STALL_STAND = CoordGrid(3268, 3410, 0)
        val AL_KHARID_IRON = CoordGrid(3299, 3310, 0)
    }
}
