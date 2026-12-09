package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.player.features.setSkillXpOverride
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.deserttreasure.DesertTreasure
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.deserttreasure.DesertTreasureBlood
import org.rsmod.content.quests.deserttreasure.DesertTreasureIce
import org.rsmod.content.quests.deserttreasure.DesertTreasurePyramid
import org.rsmod.content.quests.deserttreasure.DesertTreasureShadow
import org.rsmod.content.quests.deserttreasure.DesertTreasureSmoke
import org.rsmod.content.quests.digsite.DigSite.Companion.DIG_SITE
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.templeofikov.TempleOfIkov.Companion.TEMPLE_OF_IKOV
import org.rsmod.content.quests.touristtrap.TouristTrap.Companion.TOURIST_TRAP
import org.rsmod.content.quests.trollstronghold.TrollStronghold.Companion.TROLL_STRONGHOLD
import org.rsmod.content.quests.waterfall.WaterfallQuest.Companion.WATERFALL_QUEST
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Desert Treasure I's ending (OSRS Wiki Quick guide "Ancient Pyramid"): the four diamonds on the
 * obelisks (-> 13), the pyramid's top ladder, Azzanadra (quest complete, the Ancient Magicks), and
 * the temple altar swapping back to the standard book. Plus the Diamond of Ice's iced cave
 * entrance: a multiloc child's op (the base's data transport must not run while it is iced).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DesertTreasurePlaythroughTest {
    @Test
    fun GameTestState.`diamonds on the obelisks, Azzanadra and the altar`() =
        runPlaythrough(
            playthrough(DESERT_TREASURE, *SCRIPTS) {
                forceState(DesertTreasure.FIND_DIAMONDS)
                setLevel("magic", 50)
                for ((loc, at) in OBELISKS) placeLoc(loc, at)
                placeLoc("desert_laddertop", TOP_LADDER)
                placeLoc("dt_zaros_altar", ALTAR)
                for ((diamond, obelisk) in DIAMONDS) {
                    give(diamond)
                    useOnLoc(diamond, obelisk.first, near = obelisk.second, expectDialogue = true)
                    expectNotCarrying(diamond)
                }
                expectState(DesertTreasurePyramid.INSIDE)
                for (column in listOf("fd_column_blood", "fd_column_fire", "fd_column_ice", "fd_column_shadow")) {
                    expectVarbit(column, 1)
                }
                // Quick guide: down the ladder on top of the pyramid.
                locOp("desert_laddertop", "Climb-down", near = TOP_LADDER)
                expectNear(FLOOR_ONE, radius = 3)
                // Rule 10: the Magic reward from a 1x baseline (Wiki 20,006.9 = fine-xp 200069).
                var magicBefore = 0
                server("reward baseline at 1x") {
                    it.setSkillXpOverride(stats.magic, 1.0)
                    magicBefore = it.statMap.getFineXP(stats.magic)
                }
                // Quick guide: Azzanadra in the middle of the bottom floor (the floors skipped).
                talk("azzanadra", at = AZZANADRA)
                expectComplete()
                server("Magic reward 20,006.9") {
                    assertEquals(200069, it.statMap.getFineXP(stats.magic) - magicBefore)
                }
                server("the Ancient Magicks") { player ->
                    check(player.vars[varbits.spellbook] == Spellbook.Ancients.varValue) {
                        "not on the ancient book after Azzanadra (${player.vars[varbits.spellbook]})"
                    }
                }
                locOp("dt_zaros_altar", "Pray-at", near = ALTAR, expectDialogue = true)
                server("the altar's swap back") { player ->
                    check(player.vars[varbits.spellbook] == Spellbook.Standard.varValue) {
                        "the altar did not swap back to standard (${player.vars[varbits.spellbook]})"
                    }
                }
                server("swapping away sets no diary task") { player ->
                    check(AchievementDiaries().taskBits(player, DiaryRegion.Desert) and (1L shl 30) == 0L) { "bit 30 early" }
                }
                // Desert Hard 30: "Activate Ancient Magicks at the altar in the Jaldraocht Pyramid."
                locOp("dt_zaros_altar", "Pray-at", near = ALTAR, expectDialogue = true)
                server("Ancient Magicks at the altar") { player ->
                    check(player.vars[varbits.spellbook] == Spellbook.Ancients.varValue) { "not back on ancients" }
                    check(AchievementDiaries().taskBits(player, DiaryRegion.Desert) and (1L shl 30) != 0L) { "no bit 30" }
                }
            }
        )

    /*
     * The whole quest, 0 -> 15 (full-runner DoD: one unbroken chain, no ForceState), and each
     * diamond hunt on its own from 11 (so one CI run shows every broken phase). The chained run
     * earns every diamond; it is only handed what a player fetches (coins, the ingredients, a
     * tinderbox, lockpicks, a silver bar, garlic and spices, cake, spiked boots).
     */

    @Test
    fun GameTestState.`the whole quest from asgarnia to azzanadra`() =
        runPlaythrough(
            playthrough(DESERT_TREASURE, *SCRIPTS) {
                start()
                mirrors()
                smoke()
                shadow()
                blood()
                ice()
                pyramid()
            }
        )

    /** B2-17: the Bandit Camp's bandits and the ice trolls past the gate answer Talk-to (Wiki). */
    @Test
    fun GameTestState.`bandits and ice trolls talk`() =
        runPlaythrough(
            playthrough(DESERT_TREASURE, *SCRIPTS) {
                forceState(DesertTreasure.FIND_DIAMONDS)
                talk("fourdiamonds_sword_bandit_free")
                expectHeard("I have no interest in the world that betrayed my people.")
                talk("i_troll_guard", at = TROLL_FIELD, scripted = true)
                expectHeard("Hur hur hur! Well look here, a puny fleshy human!")
            }
        )

    @Test
    fun GameTestState.`the diamond of smoke`() =
        runPlaythrough(playthrough(DESERT_TREASURE, *SCRIPTS) { forceState(DesertTreasure.FIND_DIAMONDS); smoke() })

    @Test
    fun GameTestState.`the diamond of shadow`() =
        runPlaythrough(playthrough(DESERT_TREASURE, *SCRIPTS) { forceState(DesertTreasure.FIND_DIAMONDS); shadow() })

    @Test
    fun GameTestState.`the diamond of blood`() =
        runPlaythrough(playthrough(DESERT_TREASURE, *SCRIPTS) { forceState(DesertTreasure.FIND_DIAMONDS); blood() })

    @Test
    fun GameTestState.`the diamond of ice`() =
        runPlaythrough(playthrough(DESERT_TREASURE, *SCRIPTS) { forceState(DesertTreasure.FIND_DIAMONDS); ice() })

    /** 0 -> 8: the requirements, Asgarnia's etchings, Terry's translation, the bartender. */
    private fun PlaythroughBuilder.start() {
        for (quest in listOf(DIG_SITE, TEMPLE_OF_IKOV, TOURIST_TRAP, TROLL_STRONGHOLD, PRIEST_IN_PERIL, WATERFALL_QUEST)) {
            completeOtherQuest(quest)
        }
        setLevel("magic", 50)
        setLevel("thieving", 50)
        setLevel("firemaking", 53)
        setLevel("slayer", 10)
        talk("fourdiamonds_indiana_vis", at = ASGARNIA, options = listOf("Do you have any quests?", "Yes."))
        expectState(DesertTreasure.ETCHINGS)
        expectCarrying("four_diamonds_etchings")
        talk("archaeological_expert", at = TERRY)
        expectState(DesertTreasure.ETCHINGS_GIVEN)
        talk("archaeological_expert", at = TERRY)
        expectState(DesertTreasure.TRANSLATED)
        expectCarrying("four_diamonds_translation_primer")
        talk("fourdiamonds_indiana_vis", at = ASGARNIA, options = listOf("Read book"))
        expectState(DesertTreasure.TRANSLATION_READ)
        talk("fourdiamonds_indiana_vis", at = ASGARNIA, options = listOf("Help him"))
        expectState(DesertTreasure.PARTNERS)
        give("coins", 650)
        talk("fourdiamonds_bartender", at = BARTENDER, options = listOf("Buy a drink", "Buy a beer"))
        expectState(DesertTreasure.DRINK_BOUGHT)
        talk("fourdiamonds_bartender", at = BARTENDER, options = listOf("I heard about four diamonds..."))
        expectState(DesertTreasure.DIAMONDS_HEARD)
    }

    /** 8 -> 11: Eblis's ingredients and the mirrors. */
    private fun PlaythroughBuilder.mirrors() {
        talk(
            "fd_elder_village",
            at = EBLIS,
            options = listOf("Tell me of The four diamonds of Azzanadra", "Yes", "Yes, I will go get those for you."),
        )
        expectState(DesertTreasure.INGREDIENTS)
        // Two trips (the 27 unstackable items, the blood rune and the bartender's beer don't fit
        // in one pack); Eblis keeps count of a partial delivery.
        for ((obj, count) in INGREDIENTS.take(2)) give(obj, count)
        talk("fd_elder_village", at = EBLIS)
        expectState(DesertTreasure.INGREDIENTS)
        expectVarbit("fd_magiclog", 12)
        for ((obj, count) in INGREDIENTS.drop(2)) give(obj, count)
        talk("fd_elder_village", at = EBLIS)
        expectState(DesertTreasure.MIRRORS)
        for ((obj, _) in INGREDIENTS) expectNotCarrying(obj)
        talk("fd_elder_by_mirrors", at = EBLIS_MIRRORS)
        expectState(DesertTreasure.FIND_DIAMONDS)
    }

    /** The Smoke Dungeon: four torches, the burnt chest's warm key, Fareed's gate, Fareed. */
    private fun PlaythroughBuilder.smoke() {
        give("tinderbox")
        // Travel: the smokey well (3310,2962) climbs down into the dungeon.
        for ((torch, at) in TORCHES) {
            standAt(at.translate(-1, 0), teleport = true)
            useOnLoc("tinderbox", torch, near = at, expectDialogue = true)
        }
        for (varbit in listOf("fd_torch_count1", "fd_torch_count2", "fd_torch_count3", "fd_torch_count4")) {
            expectVarbit(varbit, 1)
        }
        locOp("fd_firedungeon_shutchest", "Open", near = SMOKE_CHEST, expectDialogue = true)
        expectCarrying("fd_firekey")
        standAt(FAREED_GATE.translate(-1, 0), teleport = true)
        locOp("fd_fw_metalgateclosed_r", "Open", near = FAREED_GATE, expectDialogue = true)
        expectVarbit("fd_firewargate", 1)
        kill("firediamond_firewarrior", at = FAREED)
        expectVarbit("fd_killed_firewarrior", 1)
        expectCarrying("fd_diamond_fire")
    }

    /** Rasolo's deal, Laheeb's chest, the ring of visibility and both of Damis's forms. */
    private fun PlaythroughBuilder.shadow() {
        talk("shadow_warrior_rasool", at = RASOLO, options = listOf("Ask about the Diamonds of Azzanadra", "Yes"))
        expectVarbit("fd_shadowwarrior_quest", DesertTreasureShadow.AGREED)
        give("lockpick", 3)
        setLevel("thieving", 50)
        // Three locks, each picked first time (rolls of 1 against the 60% odds at 50 Thieving).
        pinRandom(1, 1, 1)
        locOp("fd_bandit_shutchest", "Open", near = LAHEEB_CHEST, options = listOf("Yes"))
        expectCarrying("fd_sword_cross")
        talk("shadow_warrior_rasool", at = RASOLO)
        expectVarbit("fd_shadowwarrior_quest", DesertTreasureShadow.RING)
        expectCarrying("fd_ring_visibility")
        wear("fd_ring_visibility")
        // Travel: down the Shadow Dungeon's ladder (2547,3421) to the far eastern room.
        standAt(DAMIS.translate(-3, 0), teleport = true)
        kill("fd_damis_normal", at = DAMIS)
        killSpawned("fd_damis_tougher", near = DAMIS)
        expectVarbit("fd_shadowwarrior_quest", DesertTreasureShadow.KILLED)
        expectCarrying("fd_dark_diamond")
    }

    /** Malak's deal, Ruantun's pot, the priest's blessing, blood, garlic and spice, Dessous. */
    private fun PlaythroughBuilder.blood() {
        talk(
            "fourdiamonds_vampire_lord",
            at = MALAK,
            options =
                listOf(
                    // The menu's sixth option sits on its second page.
                    "More...",
                    "I am looking for a special Diamond...",
                    "Yes",
                    "How can I kill Dessous?",
                    "Actually, I don't need to know anything.",
                ),
        )
        // B2-17: the arrival scene (Malak collecting Roavar's tithe) plays before the first meeting.
        expectHeard("Come here, I would like to know what you are doing here.")
        expectVarbit("fdvw_cutscene", 1)
        expectVarbit("fdvw_subquest", DesertTreasureBlood.ASKED)
        give("silver_bar")
        talk("malak", at = RUANTUN)
        expectCarrying("fd_silver_pot")
        talk("high_priest_of_entrana", at = PRIEST)
        expectCarrying("fd_silver_pot_blessed")
        talk("fourdiamonds_vampire_lord", at = MALAK)
        expectCarrying("fd_silver_pot_blood_blessed")
        give("pestle_and_mortar")
        give("garlic")
        give("spicespot")
        useOnHeld("pestle_and_mortar", "garlic")
        expectCarrying("fd_crushed_garlic")
        useOnHeld("fd_crushed_garlic", "fd_silver_pot_blood_blessed", expectDialogue = true)
        useOnHeld("spicespot", "fd_silver_pot_blood_garlic_blessed", expectDialogue = true)
        expectCarrying("fd_silver_pot_blood_garlic_spiced_blessed")
        useOnLoc("fd_silver_pot_blood_garlic_spiced_blessed", "vampire_big_grave_noblood", near = TOMB, expectDialogue = true)
        killSpawned("blooddiamond_vampirewarrior", near = TOMB)
        expectVarbit("fdvw_subquest", DesertTreasureBlood.DESSOUS_DEAD)
        talk("fourdiamonds_vampire_lord", at = MALAK)
        expectVarbit("fdvw_subquest", DesertTreasureBlood.DIAMOND)
        expectCarrying("fd_blood_diamond")
    }

    /** The troll child's cake and deal, the ice gate, five trolls, Kamil, the ledge, the parents. */
    private fun PlaythroughBuilder.ice() {
        give("cake")
        useOnNpc("cake", "fourdiamonds_troll_child_crying", at = TROLL_CHILD)
        expectVarbit("fd_icewarrior_subquest", DesertTreasureIce.FED)
        talk("fourdiamonds_troll_child_crying", at = TROLL_CHILD, options = listOf("Yes"))
        expectVarbit("fd_icewarrior_subquest", DesertTreasureIce.DEAL)
        standAt(ICE_GATE.translate(-1, 0))
        locOp("icegate_left", "Go-through", near = ICE_GATE, expectDialogue = true)
        for (troll in ICE_TROLLS) kill(troll, at = TROLL_FIELD)
        expectVarbit("fd_icewarrior_trollskilled", 5)
        // A troll kill opens "A chunk of ice falls away from the cave entrance." (a messagebox; the
        // later kills find it open): click it away, or Kamil's line can't open.
        pauseButton("messagebox:continue", -1)
        idle(1)
        kill("icediamond_icewarrior", at = KAMIL)
        expectVarbit("fd_icewarrior_subquest", DesertTreasureIce.KAMIL_DEAD)
        // Kamil's death opens the player's line ("Well, that must have been the 'bad man'...").
        idle(2)
        pauseButton("chat_right:continue", -1)
        idle(2)
        give("death_spikedboots")
        wear("death_spikedboots")
        // Travel: Kamil's valley north to the foot of the ice ledge.
        standAt(LEDGE.translate(0, -2), teleport = true)
        locOp("trollrescue_blankmodel", "Use", near = LEDGE)
        locOp("icegate_right_small", "Go-through", near = SMALL_GATE, expectDialogue = true)
        npcOp("fd_trollblock1", "Smash-ice", at = DAD_BLOCK)
        // The second block frees both parents with a game message, no dialogue.
        npcOp("fd_trollblock2", "Smash-ice", at = MUM_BLOCK, expectDialogue = false)
        expectVarbit("fd_icewarrior_subquest", DesertTreasureIce.PARENTS_FREE)
        // Travel: back down to the troll child at the gate.
        standAt(TROLL_CHILD.translate(1, 0), teleport = true)
        talk("fourdiamonds_troll_child_crying", at = TROLL_CHILD)
        expectVarbit("fd_icewarrior_subquest", DesertTreasureIce.DIAMOND)
        expectCarrying("fd_icediamond")
    }

    /** 11 -> 15: the diamonds on the obelisks, the pyramid and Azzanadra (the diamonds earned). */
    private fun PlaythroughBuilder.pyramid() {
        for ((loc, at) in OBELISKS) placeLoc(loc, at)
        placeLoc("desert_laddertop", TOP_LADDER)
        for ((diamond, obelisk) in DIAMONDS) {
            useOnLoc(diamond, obelisk.first, near = obelisk.second, expectDialogue = true)
            expectNotCarrying(diamond)
        }
        expectState(DesertTreasurePyramid.INSIDE)
        locOp("desert_laddertop", "Climb-down", near = TOP_LADDER)
        talk("azzanadra", at = AZZANADRA)
        expectComplete()
    }

    /** Before the diamonds are placed the pyramid's top is a dead end. */
    @Test
    fun GameTestState.`the pyramid stays shut until the diamonds are placed`() =
        runPlaythrough(
            playthrough(DESERT_TREASURE, *SCRIPTS) {
                forceState(DesertTreasure.FIND_DIAMONDS)
                placeLoc("desert_laddertop", TOP_LADDER)
                locOp("desert_laddertop", "Climb-down", near = TOP_LADDER, expectDialogue = true)
                expectNear(TOP_LADDER, radius = 3)
            }
        )

    /** The iced cave entrance (multiloc child) refuses entry; the base's transport must not run. */
    @Test
    fun GameTestState.`the iced cave entrance stays shut`() =
        runPlaythrough(
            playthrough(DESERT_TREASURE, *SCRIPTS) {
                forceState(DesertTreasure.FIND_DIAMONDS)
                setVarbit("fd_icewarrior_subquest", DesertTreasureIce.DEAL)
                placeLoc("trollrescue_troll_cave_entrance", CAVE)
                locOp("trollrescue_troll_cave_entrance", "Enter", near = CAVE, expectDialogue = true)
                expectNear(CAVE, radius = 4)
            }
        )

    private companion object {
        val SCRIPTS =
            arrayOf<KClass<out PluginScript>>(
                DesertTreasure::class,
                DesertTreasureSmoke::class,
                DesertTreasureShadow::class,
                DesertTreasureBlood::class,
                DesertTreasureIce::class,
                DesertTreasurePyramid::class,
            )

        /** Map: the obelisks around the Jaldraocht Pyramid (QH: blood NW, smoke NE, ice SE, shadow SW). */
        val OBELISKS =
            listOf(
                "desert_treasure_oblix1" to CoordGrid(3220, 2909, 0),
                "desert_treasure_oblix2" to CoordGrid(3244, 2909, 0),
                "desert_treasure_oblix3" to CoordGrid(3244, 2885, 0),
                "desert_treasure_oblix4" to CoordGrid(3220, 2885, 0),
            )
        val DIAMONDS =
            listOf("fd_blood_diamond", "fd_diamond_fire", "fd_icediamond", "fd_dark_diamond").zip(OBELISKS)

        /** Map: the top ladder (3233,2897) and its data row's landing (2913,4954,3). */
        val TOP_LADDER = CoordGrid(3233, 2897, 0)
        val FLOOR_ONE = CoordGrid(2913, 4954, 3)
        /** Spawn 0_50_145_32_37; the altar (map 3232,9311). */
        val AZZANADRA = CoordGrid(3232, 9317, 0)
        val ALTAR = CoordGrid(3232, 9311, 0)
        /** Quest Helper DesertTreasure's NpcSteps. */
        val ASGARNIA = CoordGrid(3177, 3043, 0)
        val TERRY = CoordGrid(3359, 3334, 0)
        val BARTENDER = CoordGrid(3159, 2978, 0)
        val EBLIS = CoordGrid(3184, 2989, 0)
        val EBLIS_MIRRORS = CoordGrid(3214, 2954, 0)
        val RASOLO = CoordGrid(2531, 3420, 0)
        val MALAK = CoordGrid(3496, 3479, 0)
        val RUANTUN = CoordGrid(3112, 9690, 0)
        val PRIEST = CoordGrid(2851, 3350, 0)
        val TROLL_CHILD = CoordGrid(2835, 3740, 0)
        /** npcs.toml spawns: Fareed 0_51_146_51_31, Damis 0_42_79_57_59, Kamil 0_44_58_47_45. */
        val FAREED = CoordGrid(3315, 9375, 0)
        val DAMIS = CoordGrid(2745, 5115, 0)
        val KAMIL = CoordGrid(2863, 3757, 0)

        /** Eblis's list (DesertTreasure.ingredients). */
        val INGREDIENTS =
            listOf(
                "magic_logs" to 12,
                "steel_bar" to 6,
                "molten_glass" to 6,
                "ashes" to 1,
                "bones" to 1,
                "charcoal" to 1,
                "bloodrune" to 1,
            )

        /** Quest Helper's torch steps (the four corners of the Smoke Dungeon). */
        val TORCHES =
            listOf(
                "4d_standing_torch1" to CoordGrid(3323, 9398, 0),
                "4d_standing_torch2" to CoordGrid(3321, 9355, 0),
                "4d_standing_torch4" to CoordGrid(3207, 9395, 0),
                "4d_standing_torch3" to CoordGrid(3204, 9350, 0),
            )
        val SMOKE_CHEST = CoordGrid(3248, 9364, 0)
        val FAREED_GATE = CoordGrid(3305, 9376, 0)
        val LAHEEB_CHEST = CoordGrid(3169, 2967, 0)
        val TOMB = CoordGrid(3570, 3402, 0)

        val ICE_GATE = CoordGrid(2838, 3740, 0)
        /** npcs_members.toml: the ice trolls' spawns east of the gate (QH killIceTrolls 2854,3733). */
        val TROLL_FIELD = CoordGrid(2854, 3733, 0)
        val ICE_TROLLS =
            listOf(
                "trollrescue_icetroll_melee3",
                "trollrescue_icetroll_melee3",
                "trollrescue_icetroll_melee5",
                "trollrescue_icetroll_melee5",
                "trollrescue_icetroll_melee6",
            )
        val LEDGE = CoordGrid(2837, 3804, 0)
        val SMALL_GATE = CoordGrid(2854, 3811, 1)
        val DAD_BLOCK = CoordGrid(2826, 3808, 2)
        val MUM_BLOCK = CoordGrid(2826, 3812, 2)

        /** The ice cave entrance (loc_transports 6440 rows at 2867,3718-3720). */
        val CAVE = CoordGrid(2866, 3719, 0)
    }
}
