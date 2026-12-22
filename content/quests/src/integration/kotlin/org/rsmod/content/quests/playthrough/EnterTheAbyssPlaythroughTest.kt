package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.entertheabyss.EnterTheAbyss
import org.rsmod.content.quests.entertheabyss.EnterTheAbyss.Companion.ENTER_THE_ABYSS
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.lostcity.LostCity.Companion.LOST_CITY
import org.rsmod.content.quests.trollstronghold.TrollStronghold.Companion.TROLL_STRONGHOLD
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.skills.runecraft.Abyss
import org.rsmod.content.skills.runecraft.EssenceMine
import org.rsmod.content.skills.runecraft.Runecraft
import org.rsmod.map.CoordGrid

/**
 * Enter the Abyss (miniquest), one step per OSRS Wiki Quick guide step, through the world spawns:
 * the Wilderness mage (`rcu_zammy_mage1` multinpc base), the Varrock mage (`rcu_zammy_mage1_edge`
 * base, shown from stage 1) and the essence-mine teleporters Aubury (`aubury_2op`, his Talk-to
 * option), Sedridor (`head_wizard` base, Teleport op) and Cromperty (`cromperty_pre_diary`,
 * Teleport op). Then the reward: the Wilderness mage's Abyss teleport and the Abyss itself.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class EnterTheAbyssPlaythroughTest {
    @Test
    fun GameTestState.`enter the abyss playthrough`() =
        runWith(
            playthrough(ENTER_THE_ABYSS, *SCRIPTS) {
                strictTeleportArea(3008..3071, 4800..4863, "the Abyss: the Zamorak mage teleports you in and the rifts out")
                strictTeleportArea(2880..2943, 4800..4863, "rune essence mine: npc teleport in (Aubury/Sedridor), portal out")
                strictTeleportArea(2816..2879, 4800..4863, "air altar interior: entered through the ruins, left by the portal")
                meetAndGetOrb()
                chargeOrb()
                // Quick guide 6-8: the orb back to the mage; the rewards come with it.
                talk("rcu_zammy_mage1_edge", options = listOf("I'd better be off."))
                expectComplete()
                expectNotCarrying("scrying_orb_full")
                expectCarrying("rcu_pouch_small")
                expectCarrying("rcu_instruction_book")
            },
            ::runeMysteries,
        )

    /** Requirement: without Rune Mysteries he only gives his ordinary Wilderness greeting. */
    @Test
    fun GameTestState.`enter the abyss needs rune mysteries`() =
        runWith(
            playthrough(ENTER_THE_ABYSS, *SCRIPTS) {
                strictTeleportArea(3008..3071, 4800..4863, "the Abyss: the Zamorak mage teleports you in and the rifts out")
                strictTeleportArea(2880..2943, 4800..4863, "rune essence mine: npc teleport in (Aubury/Sedridor), portal out")
                strictTeleportArea(2816..2879, 4800..4863, "air altar interior: entered through the ruins, left by the portal")
                talk("rcu_zammy_mage1", at = WILD_MAGE, options = listOf("Alright, I'll go."))
                expectState(0)
            },
            {},
        )

    /** Interruption: closing the deal before the orb is handed over keeps stage 1; it re-runs. */
    @Test
    fun GameTestState.`enter the abyss close before the orb`() =
        runWith(
            playthrough(ENTER_THE_ABYSS, *SCRIPTS) {
                strictTeleportArea(3008..3071, 4800..4863, "the Abyss: the Zamorak mage teleports you in and the rifts out")
                strictTeleportArea(2880..2943, 4800..4863, "rune essence mine: npc teleport in (Aubury/Sedridor), portal out")
                strictTeleportArea(2816..2879, 4800..4863, "air altar interior: entered through the ruins, left by the portal")
                talk("rcu_zammy_mage1", at = WILD_MAGE, options = listOf("Alright, I'll go."))
                expectState(EnterTheAbyss.MET)
                talk("rcu_zammy_mage1_edge", at = VARROCK_MAGE, options = DEAL, closeAt = CloseAt.AfterPages(3))
                expectState(EnterTheAbyss.MET)
                expectNotCarrying("scrying_orb_empty")
                talk("rcu_zammy_mage1_edge", options = DEAL)
                expectState(EnterTheAbyss.ORB)
                expectCarrying("scrying_orb_empty")
            },
            ::runeMysteries,
        )

    /** "I need to think about it." parks the offer; the next talk offers the deal again. */
    @Test
    fun GameTestState.`enter the abyss think about it then deal`() =
        runWith(
            playthrough(ENTER_THE_ABYSS, *SCRIPTS) {
                strictTeleportArea(3008..3071, 4800..4863, "the Abyss: the Zamorak mage teleports you in and the rifts out")
                strictTeleportArea(2880..2943, 4800..4863, "rune essence mine: npc teleport in (Aubury/Sedridor), portal out")
                strictTeleportArea(2816..2879, 4800..4863, "air altar interior: entered through the ruins, left by the portal")
                talk("rcu_zammy_mage1", at = WILD_MAGE, options = listOf("Alright, I'll go."))
                talk("rcu_zammy_mage1_edge", at = VARROCK_MAGE, options = DEAL.dropLast(1) + "I need to think about it.")
                expectState(EnterTheAbyss.MET)
                talk("rcu_zammy_mage1_edge", options = listOf("Deal."))
                expectState(EnterTheAbyss.ORB)
                expectCarrying("scrying_orb_empty")
            },
            ::runeMysteries,
        )

    /** Interruption: closing at "You hand the orb..." keeps the orb; the next talk completes. */
    @Test
    fun GameTestState.`enter the abyss close at the orb hand-in`() =
        runWith(
            playthrough(ENTER_THE_ABYSS, *SCRIPTS) {
                strictTeleportArea(3008..3071, 4800..4863, "the Abyss: the Zamorak mage teleports you in and the rifts out")
                strictTeleportArea(2880..2943, 4800..4863, "rune essence mine: npc teleport in (Aubury/Sedridor), portal out")
                strictTeleportArea(2816..2879, 4800..4863, "air altar interior: entered through the ruins, left by the portal")
                meetAndGetOrb()
                chargeOrb()
                talk("rcu_zammy_mage1_edge", closeAt = CloseAt.Box)
                expectState(EnterTheAbyss.CHARGED)
                expectCarrying("scrying_orb_full")
                talk("rcu_zammy_mage1_edge", options = listOf("I'd better be off."))
                expectComplete()
            },
            ::runeMysteries,
        )

    /**
     * Interruption: closing at "The Mage of Zamorak hands you a book and a pouch." (page 17)
     * still completes: the orb, rewards and end state change together at that box.
     */
    @Test
    fun GameTestState.`enter the abyss close at the reward box`() =
        runWith(
            playthrough(ENTER_THE_ABYSS, *SCRIPTS) {
                strictTeleportArea(3008..3071, 4800..4863, "the Abyss: the Zamorak mage teleports you in and the rifts out")
                strictTeleportArea(2880..2943, 4800..4863, "rune essence mine: npc teleport in (Aubury/Sedridor), portal out")
                strictTeleportArea(2816..2879, 4800..4863, "air altar interior: entered through the ruins, left by the portal")
                meetAndGetOrb()
                chargeOrb()
                talk("rcu_zammy_mage1_edge", closeAt = CloseAt.AfterPages(16))
                expectComplete()
                expectNotCarrying("scrying_orb_full")
                expectCarrying("rcu_pouch_small")
                talk("rcu_zammy_mage1_edge", options = listOf("Nothing. I'm just looking around."))
            },
            ::runeMysteries,
        )

    /** The reward: the Wilderness mage's Abyss teleport, an obstacle, and a rift to an altar. */
    @Test
    fun GameTestState.`enter the abyss reward abyss teleport and rifts`() =
        runWith(
            playthrough(ENTER_THE_ABYSS, *SCRIPTS) {
                strictTeleportArea(3008..3071, 4800..4863, "the Abyss: the Zamorak mage teleports you in and the rifts out")
                strictTeleportArea(2880..2943, 4800..4863, "rune essence mine: npc teleport in (Aubury/Sedridor), portal out")
                strictTeleportArea(2816..2879, 4800..4863, "air altar interior: entered through the ruins, left by the portal")
                talk("rcu_zammy_mage1", at = WILD_MAGE, options = listOf("Could you teleport me to the Abyss?"))
                expectNear(ABYSS_CENTRE, 30)
                // Layout 0: the passage is spot 7 (north), rocks at spot 2.
                setVarbit("rcu_abyssal_generator", 0)
                locOp("rcu_blankmodel", "Go-through", near = SPOT_7, radius = 2)
                expectNear(SPOT_7_INNER_SIDE, 4)
                locOp("abyss_exit_to_air", "Exit-through", near = AIR_RIFT, radius = 2)
                expectNear(AIR_ALTAR, 6)
                // The Teleport op does the same; at 99 Mining the rocks always give way.
                npcOp("rcu_zammy_mage1", "Teleport", expectDialogue = false)
                expectNear(ABYSS_CENTRE, 30)
                setVarbit("rcu_abyssal_generator", 0)
                setLevel("mining", 99)
                give("bronze_pickaxe")
                locOp("rcu_abyssal_barrier_teeth1", "Mine", near = SPOT_2, radius = 2)
                // Anywhere on the inner side, along the line from the rock to the centre.
                expectNear(SPOT_2_INNER_SIDE, 4)
            },
            { scope ->
                runeMysteries(scope)
                scope.player.setQuestState(ENTER_THE_ABYSS, EnterTheAbyss.COMPLETE)
            },
        )

    /**
     * rsmod-backlog#1381: the cosmic and law rifts are Abyss.kt's (runecraft), which gates them itself, so the generic
     * transport rows for them were never used (the fallback only takes unbound ops). Shortest Path: cosmic needs Lost
     * City, law Troll Stronghold. Refused before, through to the altar after.
     */
    @Test
    fun GameTestState.`the cosmic and law rifts need lost city and troll stronghold`() =
        runWith(
            playthrough(ENTER_THE_ABYSS, *SCRIPTS) {
                strictTeleportArea(3008..3071, 4800..4863, "the Abyss: the Zamorak mage teleports you in and the rifts out")
                strictTeleportArea(2880..2943, 4800..4863, "rune essence mine: npc teleport in (Aubury/Sedridor), portal out")
                strictTeleportArea(2816..2879, 4800..4863, "air altar interior: entered through the ruins, left by the portal")
                strictTeleportArea(2112..2175, 4800..4863, "cosmic altar interior: entered through a rift, left by the portal")
                strictTeleportArea(2432..2495, 4800..4863, "law altar interior: entered through a rift, left by the portal")
                for ((rift, at, quest, altar) in GATED_RIFTS) {
                    npcOp("rcu_zammy_mage1", "Teleport", at = WILD_MAGE, expectDialogue = false)
                    expectNear(ABYSS_CENTRE, 30)
                    setVarbit("rcu_abyssal_generator", 0)
                    locOp("rcu_blankmodel", "Go-through", near = SPOT_7, radius = 2)
                    expectNear(SPOT_7_INNER_SIDE, 4)
                    locOp(rift, "Exit-through", near = at, radius = 3)
                    expectMessage("You need to complete ${quest.name} to use this rift.")
                    expectNear(at, 4)
                    completeOtherQuest(quest)
                    locOp(rift, "Exit-through", near = at, radius = 3)
                    expectNear(altar, 6)
                }
            },
            { scope ->
                runeMysteries(scope)
                scope.player.setQuestState(ENTER_THE_ABYSS, EnterTheAbyss.COMPLETE)
            },
        )

    /** Quick guide 1-2: the Wilderness meeting, then the deal in Varrock's Chaos Temple. */
    private fun PlaythroughBuilder.meetAndGetOrb() {
        talk("rcu_zammy_mage1", at = WILD_MAGE, options = listOf("Alright, I'll go."))
        expectState(EnterTheAbyss.MET)
        talk("rcu_zammy_mage1_edge", at = VARROCK_MAGE, options = DEAL)
        expectState(EnterTheAbyss.ORB)
        expectCarrying("scrying_orb_empty")
    }

    /** Quick guide 3-5: Aubury, Sedridor and Cromperty teleport you to the rune essence mine. */
    private fun PlaythroughBuilder.chargeOrb() {
        talk("aubury_2op", at = AUBURY, options = listOf("Can you teleport me to the Rune Essence?"))
        expectVarbit("rcu_essencespot_aubury", 1)
        npcOp("head_wizard", "Teleport", at = SEDRIDOR, expectDialogue = false)
        expectVarbit("rcu_essencespot_wizardstower", 1)
        expectCarrying("scrying_orb_empty")
        npcOp("cromperty_pre_diary", "Teleport", at = CROMPERTY, expectDialogue = false)
        expectVarbit("rcu_essencespot_cromperty", 1)
        expectCarrying("scrying_orb_full")
        // QH 3: the full orb moves the miniquest on.
        expectState(EnterTheAbyss.CHARGED)
    }

    private fun runeMysteries(scope: GameTestScope) {
        scope.player.setQuestState(RUNE_MYSTERIES, RUNE_MYSTERIES.complete)
    }

    /** [runPlaythrough] with [setup] run on the fresh scope first (quest requirements). */
    private fun GameTestState.runWith(playthrough: Playthrough, setup: (GameTestScope) -> Unit) {
        resetQuestTalk()
        val mapLocs = realMapLocs()
        val realCollision = realCollision()
        val scripts = ((playthrough.scripts + INV_U_BRIDGES) + strictLocScripts()).toSet().toTypedArray()
        runInjectedGameTest(PlaythroughDeps::class, strictChildModule(), *scripts) { deps ->
            setup(this)
            PlaythroughRunner(this, deps, mapLocs, playthrough, realCollision).run()
        }
    }

    private companion object {
        val SCRIPTS = arrayOf(EnterTheAbyss::class, Runecraft::class, EssenceMine::class, Abyss::class)

        /** Quick guide 2 (transcript labels): runes -> worth your while -> steal secrets -> Deal. */
        val DEAL =
            listOf(
                "Where do you get your runes from?",
                "Maybe I could make it worth your while?",
                "I did it so that I could then steal their secrets.",
                "Deal.",
            )

        val WILD_MAGE = coords("0_48_55_35_35")
        val VARROCK_MAGE = coords("0_50_52_59_58")
        val AUBURY = coords("0_50_53_53_10")
        val SEDRIDOR = coords("0_48_149_31_35")
        val CROMPERTY = coords("0_41_51_60_61")

        val ABYSS_CENTRE = CoordGrid(3039, 4832, 0)
        val SPOT_2 = CoordGrid(3026, 4813, 0)
        val SPOT_2_INNER_SIDE = CoordGrid(3030, 4820, 0)
        val SPOT_7 = CoordGrid(3038, 4853, 0)
        /** Between the passage's inner tile (3039,4851) and 8 tiles towards the centre. */
        val SPOT_7_INNER_SIDE = CoordGrid(3039, 4847, 0)
        val AIR_RIFT = CoordGrid(3047, 4825, 0)
        val AIR_ALTAR = CoordGrid(2841, 4830, 0)

        /** Rift, the tile Shortest Path uses it from, its quest, the altar's arrival tile (RunecraftData). */
        val GATED_RIFTS =
            listOf(
                Rift("abyss_exit_to_cosmic", CoordGrid(3028, 4837, 0), LOST_CITY, CoordGrid(2141, 4832, 0)),
                Rift("abyss_exit_to_law", CoordGrid(3049, 4839, 0), TROLL_STRONGHOLD, CoordGrid(2463, 4831, 0)),
            )
    }

    private data class Rift(val loc: String, val at: CoordGrid, val quest: QuestDef, val altar: CoordGrid)
}
