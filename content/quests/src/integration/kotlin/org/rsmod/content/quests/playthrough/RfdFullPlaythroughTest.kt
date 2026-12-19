package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.ui.PlayerInterfaceUpdates
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.minigames.teamrewards.TeamRewardsScript
import org.rsmod.content.other.pets.Pets
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.gertrudescat.GertrudesCat
import org.rsmod.content.quests.lostcity.Zanaris
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI
import org.rsmod.content.quests.playthrough.AnotherCooksQuestPlaythroughTest.Companion.introSteps
import org.rsmod.content.quests.playthrough.RfdAwowogeiPlaythroughTest.Companion.awowogeiSteps
import org.rsmod.content.quests.playthrough.RfdEvilDavePlaythroughTest.Companion.daveSteps
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.earnQuestPoints
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.fightKit
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.sixFights
import org.rsmod.content.quests.playthrough.RfdGoblinGeneralsPlaythroughTest.Companion.goblinSteps
import org.rsmod.content.quests.playthrough.RfdLumbridgeGuidePlaythroughTest.Companion.guideSteps
import org.rsmod.content.quests.playthrough.RfdMountainDwarfPlaythroughTest.Companion.dwarfSteps
import org.rsmod.content.quests.playthrough.RfdPiratePetePlaythroughTest.Companion.peteSteps
import org.rsmod.content.quests.playthrough.RfdPrerequisites.rfdPrerequisites
import org.rsmod.content.quests.playthrough.RfdSirAmikPlaythroughTest.Companion.amikSteps
import org.rsmod.content.quests.playthrough.RfdSkrachPlaythroughTest.Companion.skrachSteps
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster.Companion.RFD_INTRO
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik.Companion.RFD_AMIK
import org.rsmod.content.quests.recipefordisaster.awowogei.HotRocks
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei.Companion.RFD_AWOWOGEI
import org.rsmod.content.quests.recipefordisaster.awowogei.SnakePit
import org.rsmod.content.quests.recipefordisaster.dave.RfdDave
import org.rsmod.content.quests.recipefordisaster.dave.RfdDave.Companion.RFD_DAVE
import org.rsmod.content.quests.recipefordisaster.dwarf.RfdDwarf
import org.rsmod.content.quests.recipefordisaster.dwarf.RfdDwarf.Companion.RFD_DWARF
import org.rsmod.content.quests.recipefordisaster.finale.AgrithNaNa
import org.rsmod.content.quests.recipefordisaster.finale.CulinaromancerFight
import org.rsmod.content.quests.recipefordisaster.finale.Dessourt
import org.rsmod.content.quests.recipefordisaster.finale.Flambeed
import org.rsmod.content.quests.recipefordisaster.finale.GelatinnothMother
import org.rsmod.content.quests.recipefordisaster.finale.Karamel
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale.Companion.RFD_FINALE
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins
import org.rsmod.content.quests.recipefordisaster.goblins.RfdGoblins.Companion.RFD_GOBLINS
import org.rsmod.content.quests.recipefordisaster.guide.RfdGuide
import org.rsmod.content.quests.recipefordisaster.guide.RfdGuide.Companion.RFD_GUIDE
import org.rsmod.content.quests.recipefordisaster.ogre.RfdOgre
import org.rsmod.content.quests.recipefordisaster.ogre.RfdOgre.Companion.RFD_OGRE
import org.rsmod.content.quests.recipefordisaster.pirate.RfdPirate
import org.rsmod.content.quests.recipefordisaster.pirate.RfdPirate.Companion.RFD_PIRATE
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.cooking.scripts.Cooking

/**
 * All of Recipe for Disaster in one go: from asking the Cook for a quest, through the dining room and the
 * eight council members, to the last scroll after six fights against bosses that fight back. Each part is
 * played by its own test's steps. No state of Recipe for Disaster is set by hand.
 *
 * Set by hand, not played:
 * - at the start, every prerequisite quest and level (RfdPrerequisites), and more quests for the 175
 *   quest points;
 * - in Skrach's part, Cooking and Firemaking: below what its two cooks need, for their refusals, then
 *   enough; both are put back after it;
 * - before the fights, level 99 combat stats and Auto Retaliate off; in them, Hitpoints, Attack, Strength
 *   and Defence are set back to 99 every tick in place of food and potions, and the chat before each fight
 *   is closed from the server's side.
 * Given, not earned:
 * - what the parts' tests give: things bought or made elsewhere, and three of Evil Dave's four spices, his cat
 *   and hell-rat, the stuffed snake's corpse and King Awowogei's greegrees and amulet;
 * - a whip and ice gloves for the fights.
 * Between parts the pack, worn items and bank are emptied, and most travel is a teleport (`standAt`). The
 * arena starts without what an earlier test left in it (FinaleSight).
 *
 * Sir Amik comes before the dwarf: his steps ask the Cook about a dwarf nobody has inspected yet.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdFullPlaythroughTest {
    @Test
    fun GameTestState.`recipe for disaster from the cook to the culinaromancer playthrough`() =
        runPlaythrough(
            playthrough(
                RFD_FINALE,
                RfdFinale::class,
                RecipeForDisaster::class,
                CooksAssistant::class,
                RfdAmik::class,
                RfdDwarf::class,
                RfdPirate::class,
                RfdGuide::class,
                RfdOgre::class,
                RfdAwowogei::class,
                RfdDave::class,
                RfdGoblins::class,
                AgrithNaNa::class,
                Flambeed::class,
                Karamel::class,
                Dessourt::class,
                GelatinnothMother::class,
                CulinaromancerFight::class,
                FinaleSight::class,
                TempSpawnsScript::class,
                TeamRewardsScript::class,
                Zanaris::class,
                Cooking::class,
                MonkeyMadnessI::class,
                HotRocks::class,
                SnakePit::class,
                Agility::class,
                GertrudesCat::class,
                Pets::class,
            ) {
                combat = true
                earnQuestPoints()
                rfdPrerequisites()

                council(RFD_INTRO) { introSteps() }
                council(RFD_AMIK) { amikSteps() }
                council(RFD_DWARF) { dwarfSteps() }
                council(RFD_PIRATE) { peteSteps() }
                council(RFD_GUIDE) { guideSteps() }
                council(RFD_OGRE) { skrachSteps() }
                setLevel("cooking", 70)
                setLevel("firemaking", 50)
                council(RFD_AWOWOGEI) { awowogeiSteps() }
                council(RFD_DAVE) { daveSteps { RfdFinaleSteps.scope } }
                expectState(RecipeForDisaster.FROZEN)
                council(RFD_GOBLINS) { goblinSteps() }
                expectState(RfdFinale.PORTAL_OPEN)
                expectNear(RfdFinale.CASTLE_SIDE, radius = 2)

                // The runner logs out by itself when a boss appears, which restarts that fight by design.
                timedRun("a logout restarts the current fight") {
                    fightKit()
                    sixFights()
                }
                expectMessage("completed a quest: <col=7f0000>Defeating the Culinaromancer")
                expectCarrying("hundred_rewardlamp")
                expectComplete()
            }
        ) {
            RfdFinaleSteps.scope = this
        }

    private companion object {
        /** One part, then everything carried, worn and banked is put away for good. */
        fun PlaythroughBuilder.council(quest: QuestDef, steps: PlaythroughBuilder.() -> Unit) =
            part(quest) {
                steps()
                server("empty the pack, worn items and bank") { player ->
                    with(RfdFinaleSteps.scope) {
                        player.clearAllInvs()
                        // As taking the weapon off does; else the tab names it until the next login.
                        PlayerInterfaceUpdates.updateCombatTab(player, objTypes)
                    }
                }
            }
    }
}
