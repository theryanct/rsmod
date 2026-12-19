package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.betweenarock.BetweenARock
import org.rsmod.content.quests.betweenarock.BetweenARock.Companion.BETWEEN_A_ROCK
import org.rsmod.content.quests.betweenarock.RockMine
import org.rsmod.content.quests.dwarfcannon.DwarfCannon.Companion.DWARF_CANNON
import org.rsmod.content.quests.fishingcontest.FishingContest.Companion.FISHING_CONTEST
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.framework.QuestStateMigrationScript
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.skills.crafting.Crafting
import org.rsmod.map.CoordGrid

/**
 * Between a Rock..., one step per OSRS Wiki Quick guide step. Dwarf Cannon and Fishing Contest (the
 * quest requirements) are marked complete before the first step. Dondakan is spawned as the world's
 * `dwarfrock_multi_dondakan` base (the quest binds its two children).
 *
 * Rolad's first two pages are earned: a scorpion kill in the Dwarven Mine (1 in 4) and a mine cart
 * search (1 in 3), each roll pinned to the find.
 *
 * Not driven: the ferry/boat rides (the runner teleports next to each target); Rolad's third page
 * (the mining override on the next rock mined: the page is given); the
 * schematic overlay puzzle (the quest's "Assemble" op stands in for it); mining the 15 gold ore
 * (given after the launch, which takes any gold carried).
 *
 * The Arzinian Avatar is the quest's own spawn (`RockMine.faceTheBeing`; only that npc instance
 * counts): its kill event is published on that spawn.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BetweenARockPlaythroughTest {
    @Test
    fun GameTestState.`between a rock playthrough`() =
        runWithRequirements(
            playthrough(BETWEEN_A_ROCK, BetweenARock::class, RockMine::class, Crafting::class) {
                strictTeleportArea(2304..2367, 4928..4991, "Arzinian Mine: the quest teleports you in and out")
                // The rock: Dondakan in the Keldagrim mines.
                talk(
                    "dwarfrock_multi_dondakan",
                    at = DONDAKAN,
                    options = listOf("Why are you firing a cannon at a wall?", "Yes."),
                )
                expectState(BetweenARock.STARTED)
                // The Dwarven Engineer in the Consortium's palace smithing shop.
                talk("dwarfrock_engineer1", at = ENGINEER)
                expectState(BetweenARock.ROLAD)
                expectVarbit("dwarfrock_met_engineer", 1)
                // Finding the pages: Rolad at the Ice Mountain camp.
                talk("dwarfrock_rolad", at = ROLAD)
                expectState(BetweenARock.PAGES)
                // Page 1: a scorpion killed in the Dwarven Mine (its 1-in-4 roll pinned to the drop).
                pinRandom(0)
                npcKilled("scorpion", at = MINE_SCORPION)
                expectCarrying("dwarf_rock_page1")
                // Page 2: a search of one of the mine carts (its 1-in-3 roll pinned to the find).
                pinRandom(0)
                locOp("dwarfrock_book_cart", "Search", near = BOOK_CART, expectDialogue = true)
                expectCarrying("dwarf_rock_page2")
                // Page 3: the next rock mined in the mine (see the class doc: given).
                give("dwarf_rock_page3")
                talk("dwarfrock_rolad", options = listOf("Of course. (lie)"))
                expectState(BetweenARock.BOOK)
                expectNotCarrying("dwarf_rock_page1")
                expectNotCarrying("dwarf_rock_page2")
                expectNotCarrying("dwarf_rock_page3")
                expectCarrying("dwarf_rock_book")
                // Read Dwarven lore in its entirety.
                heldOp("dwarf_rock_book", "Read", expectDialogue = true)
                expectState(BetweenARock.READ)
                expectCarrying("dwarf_rock_book")
                // The golden cannonball: back to Dondakan, then a gold bar on him.
                talk("dwarfrock_multi_dondakan", options = listOf("I'll be back later."))
                expectState(BetweenARock.GOLD)
                give("gold_bar")
                useOnNpc("gold_bar", "dwarfrock_multi_dondakan")
                expectState(BetweenARock.GOLD)
                expectVarbit("dwarfrock_gold_cannonball", 1)
                expectCarrying("gold_bar")
                // A gold bar on a furnace (Edgeville) with an ammo mould.
                give("ammo_mould")
                useOnLoc(
                    "gold_bar",
                    "furnace",
                    near = EDGEVILLE_FURNACE,
                    options = listOf("Yes."),
                    expectDialogue = true,
                )
                expectNotCarrying("gold_bar")
                expectCarrying("dwarf_rock_cannonball_gold")
                // The golden cannonball on Dondakan: his schematic.
                useOnNpc(
                    "dwarf_rock_cannonball_gold",
                    "dwarfrock_multi_dondakan",
                    options =
                        listOf(
                            "Yes, I'm sure this will crack open the rock.",
                            "So you want to... fire me into the rock?",
                            "I can't argue with that, shoot me in!",
                        ),
                )
                expectState(BetweenARock.SCHEMATICS)
                expectNotCarrying("dwarf_rock_cannonball_gold")
                expectCarrying("dwarf_rock_schematic1")
                // The gold helmet and schematics: tear the base schematic out of the book.
                heldOp("dwarf_rock_book", "Read", options = listOf("Yes."), expectDialogue = true)
                expectNotCarrying("dwarf_rock_book")
                expectCarrying("dwarf_rock_base_schematic")
                // The Dwarven Engineer's schematic.
                talk("dwarfrock_engineer1")
                expectCarrying("dwarf_rock_schematic2")
                // Three gold bars on the nearby anvil (50 Smithing, a hammer).
                setLevel("smithing", 50)
                give("hammer")
                give("gold_bar", 3)
                useOnLoc("gold_bar", "anvil", near = ENGINEER, radius = 12)
                expectNotCarrying("gold_bar")
                expectCarrying("dwarf_goldrock_helmet")
                // Completing the schematics: Khorvak in the White Wolf Mountain pub.
                talk(
                    "dwarfrock_engineer2",
                    at = KHORVAK,
                    options = listOf("No, I've had enough of buying drinks for people!"),
                )
                expectCarrying("dwarf_rock_schematic3")
                // Assemble the four pieces.
                heldOp("dwarf_rock_base_schematic", "Assemble")
                expectState(BetweenARock.ASSEMBLED)
                expectVarbit("dwarfrock_schematics_solved", 1)
                expectCarrying("dwarf_rock_schematic_assembled")
                expectNotCarrying("dwarf_rock_schematic1")
                // Final battle: helmet on, Dondakan fires you into the rock.
                wear("dwarf_goldrock_helmet")
                expectNotCarrying("dwarf_goldrock_helmet")
                talk("dwarfrock_multi_dondakan", options = listOf("You may fire when ready!"))
                expectVarbit("dwarfrock_inside_visited", 1)
                expectState(BetweenARock.ASSEMBLED)
                // 15 gold ore mined inside (see the class doc): the level 75 avatar.
                give("gold_ore", 15)
                // Through the first set of flames.
                locOp("dwarf_firewall_straight", "Jump-through", near = OUTER_FLAMES, radius = 6)
                expectState(BetweenARock.ASSEMBLED)
                // Talk to the second set of flames: the Arzinian Being summons its avatar. Even
                // stats counter with the mage form; the 1-in-10 random form is pinned off.
                pinRandom(1, 1, 1, 1)
                locOp(
                    "dwarf_firewall_centre_straight",
                    "Talk-to",
                    near = CENTRE_FLAMES,
                    radius = 16,
                    expectDialogue = true,
                )
                expectState(BetweenARock.ASSEMBLED)
                expectCarrying("gold_ore", 15)
                // 15+ gold: the weakest (yellow) mage avatar, the quest's own spawn by the player
                // (its kill event: the avatar swaps form on a hit the carried gold doesn't allow).
                npcKilled("dwarf_rock_avatar_mage_yellow", at = CENTRE_FLAMES, scripted = true)
                expectState(BetweenARock.DEFEATED)
                // The rock pulls you back out; Dondakan's reward.
                idle(4)
                talk("dwarfrock_multi_dondakan", at = DONDAKAN)
                expectComplete()
                expectCarrying("rune_pickaxe")
            }
        )

    /** Without Dwarf Cannon and Fishing Contest Dondakan won't offer the quest. */
    @Test
    fun GameTestState.`between a rock needs its requirements`() =
        runPlaythrough(
            playthrough(BETWEEN_A_ROCK, BetweenARock::class) {
                strictTeleportArea(2304..2367, 4928..4991, "Arzinian Mine: the quest teleports you in and out")
                talk("dwarfrock_multi_dondakan", at = DONDAKAN)
                expectState(0)
            }
        )

    /** #1265: gold, the cannonball and the shot are all Quest Helper's 60; 70 is the talk after it. */
    @Test
    fun GameTestState.`between a rock walking off after the shot`() =
        runPlaythrough(
            playthrough(BETWEEN_A_ROCK, BetweenARock::class, RockMine::class) {
                forceState(BetweenARock.GOLD)
                expectJournal("Use a gold bar on him")
                give("gold_bar")
                useOnNpc("gold_bar", "dwarfrock_multi_dondakan", at = DONDAKAN)
                expectState(BetweenARock.GOLD)
                expectVarbit("dwarfrock_gold_cannonball", 1)
                expectJournal("make a golden cannon ball")
                give("dwarf_rock_cannonball_gold")
                expectJournal("Use the golden cannon ball on Dondakan")
                useOnNpc(
                    "dwarf_rock_cannonball_gold",
                    "dwarfrock_multi_dondakan",
                    options =
                        listOf(
                            "Yes, I'm sure this will crack open the rock.",
                            "My head's spinning, I have to go for a bit.",
                        ),
                )
                expectState(BetweenARock.FIRED)
                expectVarbit("dwarfrock_fired_gold_cannonball", 1)
                expectNotCarrying("dwarf_rock_cannonball_gold")
                expectNotCarrying("dwarf_rock_schematic1")
                server("journal sends you back to Dondakan") { player ->
                    val page = QuestJournalText.render(player, BETWEEN_A_ROCK.listRow)
                    check(page.any { "ball is fired: talk to" in it }) { "no line about the shot in $page" }
                }
                // Another cannonball isn't used up: he goes on from the shot, as when you talk to him.
                give("dwarf_rock_cannonball_gold")
                useOnNpc(
                    "dwarf_rock_cannonball_gold",
                    "dwarfrock_multi_dondakan",
                    options = listOf("My head's spinning, I have to go for a bit."),
                )
                expectState(BetweenARock.FIRED)
                expectCarrying("dwarf_rock_cannonball_gold")
                // Back later, without another cannonball.
                talk(
                    "dwarfrock_multi_dondakan",
                    options =
                        listOf(
                            "So you want to... fire me into the rock?",
                            "I can't argue with that, shoot me in!",
                        ),
                )
                expectState(BetweenARock.SCHEMATICS)
                expectCarrying("dwarf_rock_schematic1")
            }
        )

    @Test
    fun GameTestState.`between a rock old saves are translated once`() =
        runPlaythrough(
            playthrough(BETWEEN_A_ROCK, BetweenARock::class, RockMine::class, QuestStateMigrationScript::class) {
                oldSave(50, BetweenARock.READ, gold = 0)
                oldSave(60, BetweenARock.GOLD, gold = 0)
                oldSave(80, BetweenARock.SCHEMATICS, gold = 0)
                oldSave(110, BetweenARock.COMPLETE, gold = 0)
                // Past the shot: already the real 70.
                setVarbit("dwarfrock_fired_gold_cannonball", 1)
                oldSave(70, BetweenARock.FIRED, gold = 0)
                // Before it: 60, with the gold seen, so he isn't asked for it again.
                setVarbit("dwarfrock_fired_gold_cannonball", 0)
                oldSave(70, BetweenARock.GOLD, gold = 1)
                expectJournal("make a golden cannon ball")
            }
        )

    /** A save from before the numbers moved: [old] becomes [new] at login, and a second login keeps it. */
    private fun PlaythroughBuilder.oldSave(old: Int, new: Int, gold: Int) {
        setVarbit("dwarfrock_quest", old)
        setVarp("quest_state_migrations", 0)
        relogHere(restart = false)
        expectState(new)
        expectVarbit("dwarfrock_gold_cannonball", gold)
        relogHere(restart = false)
        expectState(new)
        expectVarbit("dwarfrock_gold_cannonball", gold)
    }

    /** The journal's current (dark blue) line contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val current = QuestJournalText.currentText(player, BETWEEN_A_ROCK.listRow)
            check(text in current) { "journal shows '$current', expected '$text'" }
        }
    }

    /**
     * [runPlaythrough] with Dwarf Cannon and Fishing Contest complete on the fresh scope (the
     * runner's own entry has no setup hook).
     */
    private fun GameTestState.runWithRequirements(playthrough: Playthrough) {
        resetQuestTalk()
        val mapLocs = realMapLocs()
        val realCollision = realCollision()
        val scripts = ((playthrough.scripts + INV_U_BRIDGES) + strictLocScripts()).toSet().toTypedArray()
        runInjectedGameTest(PlaythroughDeps::class, strictChildModule(), *scripts) { deps ->
            complete(DWARF_CANNON)
            complete(FISHING_CONTEST)
            PlaythroughRunner(this, deps, mapLocs, playthrough, realCollision).run()
        }
    }

    private companion object {
        val DONDAKAN = coords("0_44_158_8_56")
        val ENGINEER = coords("0_44_159_55_23")
        val ROLAD = coords("0_47_53_13_60")
        val KHORVAK = coords("0_44_154_48_20")
        /** A Dwarven Mine scorpion's world spawn (npcs.toml), by Quest Helper's killScorpion (3043,9796). */
        val MINE_SCORPION = coords("0_47_153_34_1")
        /** A `dwarfrock_book_cart` in the Dwarven Mine (qh_loc_sites.tsv). */
        val BOOK_CART = CoordGrid(3017, 9845, 0)
        /** Edgeville's furnace (the quick guide's suggestion). */
        val EDGEVILLE_FURNACE = CoordGrid(3108, 3500, 0)
        /** RockMine: the outer wall of flame west of the landing tile (2344,4958). */
        val OUTER_FLAMES = CoordGrid(2347, 4958, 0)
        /** The centre of the flame rings (guessed: east of the outer wall). */
        val CENTRE_FLAMES = CoordGrid(2357, 4958, 0)

        fun GameTestScope.complete(quest: QuestDef) {
            player.setQuestState(quest, quest.complete)
        }
    }
}
