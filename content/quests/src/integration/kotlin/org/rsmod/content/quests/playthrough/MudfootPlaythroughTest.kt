package org.rsmod.content.quests.playthrough

import org.rsmod.content.quests.framework.blocks.FollowersScript
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.mudfoot.MudfootsBigAdventure
import org.rsmod.content.quests.mudfoot.MudfootsBigAdventure.Companion.MUDFOOT

/**
 * Mudfoot's Big Adventure, one step per OSRS Wiki Quick guide step: Captain Harlan (Lumbridge
 * general store), Mudfoot at each of his spots (multinpc bases on `mba_mudfoot_vis`) and the three
 * outlaws ("Confront"). The fights themselves are combat, which isn't under test: each outlaw the
 * quest spawns is "killed" by publishing its kill event (`npcKilled`).
 *
 * The confrontations open no dialogue: their transcript sections only hold weapon conditions the
 * quest doesn't answer (it ignores the player's weapon), so they run silently.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MudfootPlaythroughTest {
    @Test
    fun GameTestState.`mudfoots big adventure playthrough`() =
        runPlaythrough(
            playthrough(MUDFOOT, MudfootsBigAdventure::class, TempSpawnsScript::class, FollowersScript::class) {
                toAllBeaten()
                // Quick guide 7: back to Harlan with Mudfoot.
                talk("captain_harlan", options = listOf(DEALT_WITH))
                expectComplete()
                expectCarrying("mba_lamp", 4)
                expectCarrying("coins", 500)
            }
        )

    /** Interruption: closing at Harlan's bounty boxes grants nothing; talking again pays once. */
    @Test
    fun GameTestState.`mudfoots big adventure close the bounty then talk again`() =
        runPlaythrough(
            playthrough(MUDFOOT, MudfootsBigAdventure::class, TempSpawnsScript::class, FollowersScript::class) {
                toAllBeaten()
                talk("captain_harlan", options = listOf(DEALT_WITH), closeAt = CloseAt.Box)
                expectState(MudfootsBigAdventure.FINISHING) // Quest Helper 30: Harlan again
                expectNotCarrying("mba_lamp")
                talk("captain_harlan", options = listOf(DEALT_WITH))
                expectComplete()
                expectCarrying("mba_lamp", 4)
                expectCarrying("coins", 500)
            }
        )

    /** Quick guide 1-6: Harlan's bounty, Mudfoot, the store, the windmill, woods and graveyard. */
    private fun PlaythroughBuilder.toAllBeaten() {
        // Strict mode loads combat: the test player died to an outlaw (strict 50774040529). The Wiki recommends no levels
        // (outlaws: combat 6-8, max hit 2): a new account's, 10 Hitpoints and 1 in the rest.
        setCombatStats(CombatStats(attack = 1, strength = 1, defence = 1, hitpoints = 10, ranged = 1, magic = 1, prayer = 1))
        // Quick guide 1: Captain Harlan. Walking off right after "Yes." leaves Quest Helper 2
        // (talk to Harlan); talking to him again finishes his chat.
        talk(
            "captain_harlan",
            at = HARLAN,
            options = listOf("Do you need help with anything?", "Yes."),
            closeAt = CloseAt.AfterPages(0),
        )
        expectState(MudfootsBigAdventure.STARTED)
        talk("captain_harlan", options = listOf("Could you remind me where those stolen goods were seen?"))
        expectState(MudfootsBigAdventure.SENT) // Quest Helper 4: Harlan sends you to Mudfoot
        // Quick guide 2: Mudfoot, in the ruined building south of the cow field.
        talk("mba_mudfoot_ruined_building", at = MUDFOOT_HOUSE)
        expectState(MudfootsBigAdventure.FOLLOWING)
        // Quick guide 3: the outlaw at the general store.
        npcOp(
            "mba_outlaw_ranged_general_store",
            "Confront",
            at = STORE_OUTLAW,
            options = listOf("Thanks. I'd best get going."),
        )
        expectState(MudfootsBigAdventure.CONFRONTED)
        // Quick guide 4: Mudfoot at the windmill starts the ranger's fight.
        npcOp("mba_mudfoot_windmill", "Talk-to", at = MUDFOOT_WINDMILL, expectDialogue = false)
        npcKilled("mba_outlaw_ranged_combat", at = WINDMILL_OUTLAW, scripted = true, retalk = "mba_mudfoot_woods", retalkAt = MUDFOOT_WOODS)
        // The kill (14) opens Mudfoot's after-battle talk, which sends you on (Quest Helper 16).
        expectState(MudfootsBigAdventure.MAGE_SENT)
        // Quick guide 5: Mudfoot in the woods, then the mage.
        talk("mba_mudfoot_woods", at = MUDFOOT_WOODS, options = listOf("Where to, Mudfoot?"))
        npcOp("mba_outlaw_magic_woods", "Confront", at = WOODS_OUTLAW, expectDialogue = false)
        expectState(MudfootsBigAdventure.MAGE_FIGHTING) // Quest Helper 18: fight the mage
        npcKilled("mba_outlaw_magic_combat", at = WOODS_OUTLAW, scripted = true, retalk = "mba_mudfoot_graveyard")
        expectState(MudfootsBigAdventure.WARRIOR_SENT) // 20, then the after-battle talk: 22
        // Quick guide 6: the armoured warrior in the graveyard.
        npcOp(
            "mba_outlaw_melee_graveyard",
            "Confront",
            at = GRAVEYARD_OUTLAW,
            expectDialogue = false,
        )
        expectState(MudfootsBigAdventure.WARRIOR_FIGHTING) // Quest Helper 24: fight the warrior
        npcKilled("mba_outlaw_melee_combat", at = GRAVEYARD_OUTLAW, scripted = true, retalk = "mba_mudfoot_graveyard")
        expectState(MudfootsBigAdventure.RETURNING) // 26, then the after-battle talk: 28
        expectNotCarrying("mba_lamp")
    }

    private companion object {
        const val DEALT_WITH = "All of those thieves have been dealt with."
        val HARLAN = coords("0_50_50_18_38")
        val MUDFOOT_HOUSE = coords("0_50_50_47_51")
        val STORE_OUTLAW = coords("0_50_50_12_45")
        val MUDFOOT_WINDMILL = coords("0_49_51_38_31")
        val WINDMILL_OUTLAW = coords("0_49_51_38_36")
        val MUDFOOT_WOODS = coords("0_49_50_42_50")
        val WOODS_OUTLAW = coords("0_49_50_36_40")
        val GRAVEYARD_OUTLAW = coords("0_50_49_43_61") // 3243,3197: Lumbridge graveyard
    }
}
