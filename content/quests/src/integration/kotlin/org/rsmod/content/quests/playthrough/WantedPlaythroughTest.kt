package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.entertheabyss.EnterTheAbyss.Companion.ENTER_THE_ABYSS
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.losttribe.LostTribe.Companion.LOST_TRIBE
import org.rsmod.content.quests.priestinperil.PriestInPeril.Companion.PRIEST_IN_PERIL
import org.rsmod.content.quests.recruitmentdrive.RecruitmentDrive.Companion.RECRUITMENT_DRIVE
import org.rsmod.content.quests.wanted.Wanted
import org.rsmod.content.quests.wanted.Wanted.Companion.WANTED
import org.rsmod.map.CoordGrid

/**
 * Wanted!, one step per OSRS Wiki Quick guide step, from state 0 to complete through the real ops:
 * Sir Tiffy and Sir Amik (twice each), the Commorb (bought), Savant's briefing, Lord Daquarius and a
 * Black Knight, the Mage of Zamorak in Varrock and his 20 essence, the hunt (Canifis, a random
 * spot, the Champions' Guild, a random spot, the Dorgesh-Kaan mine, a random spot and its Black
 * Knight, the rune essence mine), Solus and Sir Amik. Every Quest Helper value the quest writes is
 * asserted in order (1, 3-11), with a relog after each stage (and between hunt locations; not
 * while a summoned fighter is up, which lives in the script's memory, or in the essence mine).
 *
 * The hunt's random spots (`rng.pick` over the unvisited ones) are made deterministic by seeding
 * the test random with zeros right before each picking scan ([seedRolls]): the pick is then the
 * first unvisited random spot in Wanted's list (5 Dragon Inn, 6 Wizards' Tower, 7 Slayer Tower).
 * The quest's own Commorb "Teleport me there." (Authored) takes the player to each spot, as the
 * Wiki's travel isn't built for most of them. Fights are one-hit kills of the npcs the quest spawns
 * (`killSpawned`); the Black Knight by Daquarius is a world spawn (`npcKilled`).
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class WantedPlaythroughTest {
    /** Set by the scope setup: queues zeros on the test random (a pick takes the first entry). */
    private var seedRolls: (() -> Unit)? = null

    @Test
    fun GameTestState.`wanted playthrough`() =
        runPlaythrough(
            playthrough(WANTED, Wanted::class, TempSpawnsScript::class) {
                requirements()
                setQuestPoints(REQUIRED_QP)
                // The fights (Solus, the summoned Black Knight) and the Flames of Zamorak.
                setLevel("hitpoints", 99)

                // Tiffy/Amik 1: Sir Tiffy in Falador Park. "Do you have any jobs for me yet?" is a
                // lone option (no menu); closed after "Yes." to see QH 1 before the plan (QH 3).
                talk("rd_teleporter_guy", at = TIFFY, options = listOf("Yes."), closeAt = CloseAt.AfterPages(1))
                expectState(Wanted.STARTED)
                relog()
                // "How will all that help?" is `other` (the menu re-shows); "What am I supposed to be
                // doing again?" > the Wanted! option ends the chat.
                talk(
                    "rd_teleporter_guy",
                    options = listOf("How will all that help?", "What am I supposed to be doing again?", ASK),
                )
                expectState(Wanted.ASKED_PLAN)
                relog()
                // 2: Sir Amik (White Knights' Castle, 2nd floor): decline the squire offer.
                talk("sir_amik_varze", at = AMIK, options = speakAbout("Wanted!") + listOf("No, not right now..."))
                expectState(Wanted.AMIK_VISITED)
                expectVarbit("wanted_joke_option", 0)
                relog()
                // 3: back to Tiffy.
                talk("rd_teleporter_guy", at = TIFFY, options = listOf(ASK))
                expectState(Wanted.CRISIS)
                relog()
                // 4: Sir Amik again.
                talk("sir_amik_varze", at = AMIK, options = speakAbout("Wanted!") + listOf("Sure, I'll help you!"))
                expectState(Wanted.DEPUTISED)
                relog()
                // 5: Tiffy: the Commorb explained (closed at "What would you like to do?" to see QH
                // 7), then bought for 10,000 coins.
                talk("rd_teleporter_guy", at = TIFFY, options = listOf(ASK), closeAt = CloseAt.AfterPages(1))
                expectState(Wanted.ORB_EXPLAINED)
                relog()
                give("coins", ORB_PRICE)
                talk("rd_teleporter_guy", options = listOf(ASK, "Buy One", "YES", "YES"))
                expectState(Wanted.HAS_ORB)
                expectCarrying("wanted_crystal_ball")
                expectNotCarrying("coins")
                relog()
                // 6: the Commorb's Contact: Savant's briefing.
                heldOp("wanted_crystal_ball", "Contact", options = listOf("Current Assignment"), expectDialogue = true)
                expectVarbit("wanted_commorb_intel", 1)
                expectState(Wanted.HAS_ORB)
                relog()

                // Daquarius 1-2: Lord Daquarius refuses; a Black Knight killed near him.
                talk("lord_daquarius", at = DAQUARIUS)
                expectVarbit("wanted_lord_d_exposition", 1)
                npcKilled("aggressive_black_knight", at = BLACK_KNIGHT)
                expectVarbit("wanted_black_knight_dead", 1)
                // 3: Daquarius again: the fur.
                talk("lord_daquarius")
                expectVarbit("wanted_daquarius_hint", 1)
                expectState(Wanted.HAS_ORB)
                relog()
                // Mage of Zamorak 1-2: the Varrock chapel mage names his price; 20 essence.
                talk("rcu_zammy_mage1_edge", at = MAGE, options = listOf("Solus Dellagar."))
                expectVarbit("wanted_zammy_mage_hint", 1)
                give("blankrune", 20)
                talk("rcu_zammy_mage1_edge")
                expectVarbit("wanted_zammy_mage_hint", 2)
                expectNotCarrying("blankrune")
                expectState(Wanted.HUNT)
                relog()

                hunt()

                // Final Battle: the rune essence mine (the Commorb teleport), Solus.
                contactAndTeleport()
                expectNear(ESSENCE_MINE, radius = 1)
                heldOp("wanted_crystal_ball", "Scan", expectDialogue = true)
                expectNpc("wanted_solus_attackable", near = ESSENCE_MINE)
                killSpawned("wanted_solus_attackable", near = ESSENCE_MINE)
                expectState(Wanted.DEFEATED)
                expectCarrying("wanted_solus_trophy")
                heldOp("wanted_crystal_ball", "Contact", expectDialogue = true)
                expectHeard("VERY well done")
                // Sir Amik: the hat.
                talk("sir_amik_varze", at = AMIK)
                expectComplete()
                expectNotCarrying("wanted_solus_trophy")
                relog()
                expectComplete()
            }
        ) {
            val scope = this
            seedRolls = { scope.random.fill(0, SEEDED_ROLLS) }
        }

    /**
     * Requirements: Sir Tiffy has nothing for Wanted! with only Recruitment Drive, nor with every
     * quest but 31 quest points; at 32 he starts it.
     */
    @Test
    fun GameTestState.`wanted needs its quests and 32 quest points`() =
        runPlaythrough(
            playthrough(WANTED, Wanted::class, TempSpawnsScript::class) {
                completeOtherQuest(RECRUITMENT_DRIVE)
                setQuestPoints(REQUIRED_QP)
                npcOp("rd_teleporter_guy", "Talk-to", at = TIFFY, expectDialogue = false)
                expectState(0)
                requirements()
                setQuestPoints(REQUIRED_QP - 1)
                npcOp("rd_teleporter_guy", "Talk-to", expectDialogue = false)
                expectState(0)
                setQuestPoints(REQUIRED_QP)
                talk("rd_teleporter_guy", options = listOf("Yes."), closeAt = CloseAt.AfterPages(1))
                expectState(Wanted.STARTED)
            }
        )

    private fun PlaythroughBuilder.requirements() {
        completeOtherQuest(RECRUITMENT_DRIVE)
        completeOtherQuest(LOST_TRIBE)
        completeOtherQuest(PRIEST_IN_PERIL)
        completeOtherQuest(ENTER_THE_ABYSS)
    }

    private fun PlaythroughBuilder.seed() {
        server("seed the hunt's spot pick") { seedRolls?.invoke() ?: error("no seeded random") }
    }

    /** Commorb Contact > Current Assignment (Savant's clue), then the quest's teleport offer. */
    private fun PlaythroughBuilder.contactAndTeleport() {
        heldOp(
            "wanted_crystal_ball",
            "Contact",
            options = listOf("Current Assignment", "Teleport me there."),
            expectDialogue = true,
        )
    }

    private fun PlaythroughBuilder.scan() {
        heldOp("wanted_crystal_ball", "Scan", expectDialogue = true)
    }

    /** Hunt for Solus: the seven locations (the essence mine's fight is the caller's). */
    private fun PlaythroughBuilder.hunt() {
        // Canifis: the first scan there is Savant's briefing, the second finds Solus.
        standAt(CANIFIS)
        scan()
        expectVarbit("wanted_mission1", 1)
        seed()
        scan()
        expectVarbit("wanted_mission1complete", 1)
        expectVarbit("wanted_mission5", 1)
        expectCarrying("greenmans_ale")
        relog()
        // 2: the Dragon Inn (random spot 5): Solus throws you to Camelot.
        contactAndTeleport()
        expectNear(DRAGON_INN, radius = 1)
        scan()
        expectVarbit("wanted_mission5complete", 1)
        expectVarbit("wanted_mission2", 1)
        expectCarrying("blue_cape")
        expectNear(CAMELOT, radius = 1)
        relog()
        // 3: the Champions' Guild.
        contactAndTeleport()
        expectNear(CHAMPIONS_GUILD, radius = 1)
        seed()
        scan()
        expectVarbit("wanted_mission2complete", 1)
        expectVarbit("wanted_mission6", 1)
        expectCarrying("bluewizhat")
        relog()
        // 4: the Wizards' Tower (random spot 6): the Flames of Zamorak, back to Falador.
        contactAndTeleport()
        expectNear(WIZARDS_TOWER, radius = 1)
        scan()
        expectVarbit("wanted_mission6complete", 1)
        expectVarbit("wanted_mission3", 1)
        // Savant pulls the player back before "Ow! What happened?" (Wiki); the spear comes after.
        expectNear(FALADOR_CASTLE, radius = 1)
        expectCarrying("cave_goblin_bone_spear")
        relog()
        // 5: the Dorgesh-Kaan mine.
        contactAndTeleport()
        expectNear(DORGESH_MINE, radius = 1)
        seed()
        scan()
        expectVarbit("wanted_mission3complete", 1)
        expectVarbit("wanted_mission7", 1)
        expectCarrying("slayer_earmuffs")
        relog()
        // 6: the Slayer Tower (random spot 7): Solus summons a Black Knight.
        contactAndTeleport()
        expectNear(SLAYER_TOWER, radius = 1)
        // Wiki: "It is not necessary to kill the Black Knight; you can simply run away." The essence
        // mine opens as the knight appears, so the hunt has moved on: a new scan here rightly finds
        // nothing. The automatic mid-relog check would redo the scan and demand the knight back, so it
        // is off for this one step; the relog below is of the same kind (new slot, the TempSpawn gone
        // with the logout) and the Contact after it proves the player goes on: the essence clue is owed
        // in the saved wanted_essence_due.
        timedRun("the hunt moves on as the Black Knight appears; a new scan here finds nothing") {
            scan()
            expectNpc("wanted_summoned_black_knight", near = SLAYER_TOWER)
        }
        expectVarbit("wanted_mission7complete", 1)
        expectVarbit("wanted_mission4", 1)
        relogHere(restart = false)
        // Savant calls with the essence clue.
        heldOp("wanted_crystal_ball", "Contact", expectDialogue = true)
        expectCarrying("cert_blankrune_high", 20)
        expectState(Wanted.HUNT)
        relog()
    }

    private companion object {
        const val SEEDED_ROLLS = 16
        const val REQUIRED_QP = 32
        const val ORB_PRICE = 10_000
        const val ASK = "Ask about the Wanted! Quest"

        val TIFFY = coords("0_46_52_53_45")
        val AMIK = coords("2_46_52_16_9")
        val DAQUARIUS = coords("0_45_151_12_16")
        /** The aggressive_black_knight world spawn next to Daquarius. */
        val BLACK_KNIGHT = coords("0_45_151_12_18")
        /** The Varrock chapel mage (`rcu_zammy_mage1_edge` multinpc base). */
        val MAGE = coords("0_50_52_59_58")

        /** Wanted's hunt tiles (its SPOTS teleports and throw-back landings). */
        val CANIFIS = CoordGrid(3495, 3476, 0)
        val DRAGON_INN = CoordGrid(2555, 3079, 0)
        val CAMELOT = CoordGrid(2759, 3476, 0)
        val CHAMPIONS_GUILD = CoordGrid(3191, 3360, 0)
        val WIZARDS_TOWER = CoordGrid(3107, 3158, 0)
        val FALADOR_CASTLE = CoordGrid(2966, 3346, 0)
        val DORGESH_MINE = CoordGrid(3322, 9617, 0)
        val SLAYER_TOWER = CoordGrid(3439, 3539, 0)
        val ESSENCE_MINE = CoordGrid(2911, 4832, 0)
    }
}
