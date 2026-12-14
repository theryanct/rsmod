package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.minigames.teamrewards.TeamRewardsScript
import org.rsmod.content.other.trails.TrailScript
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * theryanct/rsmod-backlog#969: Honest Jimmy's Talk-to (Wiki "Transcript:Honest Jimmy", standard
 * dialogue). "The stuff" opens his free House of Stuff shop; the "map" is a medium clue scroll,
 * free per Ryan team-rewards rule (Wiki: 5,000 pieces of eight), through the treasure trails'
 * one-clue-per-tier resolver. Holding a medium clue (QuestGates on, X Marks the Spot not done: no
 * scroll box) plays the Wiki's "does not have 5,000 pieces of eight" lines instead.
 */
@Execution(ExecutionMode.SAME_THREAD)
class HonestJimmyTalkTest {
    @Test
    fun GameTestState.`talk-to plays honest jimmy's opening lines`() =
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class, TeamRewardsScript::class) {
                talk("honest_jimmy", options = listOf(NO_IDEA), at = HONEST_JIMMY)
                expectHeard("You here for the...stuff?")
                expectHeard("We talkin' the same language yet?")
                expectNotHeard("[miss/pal]")
                expectHeard("Then sling yer 'ook!")
            }
        )

    @Test
    fun GameTestState.`the stuff opens the house of stuff`() =
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class, TeamRewardsScript::class) {
                talk("honest_jimmy", options = listOf("Yes, I am here for the stuff."), at = HONEST_JIMMY)
                server("the House of Stuff is open") {
                    check(it.openedShop != null) { "the stuff opened no shop" }
                }
            }
        )

    @Test
    fun GameTestState.`the map is one free medium clue`() {
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class, TeamRewardsScript::class, TrailScript::class) {
                server("no medium clue yet") { p ->
                    check(world!!.mediumClues(p) == 0) { "already holding a medium clue" }
                }
                talk("honest_jimmy", options = listOf(MAPS, "Yes"), at = HONEST_JIMMY)
                expectHeard("I might have 5000 Pieces of Eight with your name on them if you have a map for me.")
                expectHeard("Ok, there you go, now try and keep this to yourself, ok?")
                // Free: no pieces of eight were held, none needed.
                expectNotCarrying("brew_piece_of_eight")
                server("one medium clue") { p ->
                    val count = world!!.mediumClues(p)
                    check(count == 1) { "medium clues carried: $count" }
                }
            }
        ) {
            world = this
        }
    }

    @Test
    fun GameTestState.`a second map is refused while holding a medium clue`() {
        var world: GameTestScope? = null
        runPlaythrough(
            playthrough(IMP_CATCHER, ImpCatcher::class, TeamRewardsScript::class, TrailScript::class) {
                server("quest gates on, x marks the spot not done (no scroll boxes)") { p ->
                    p.setFeature(Feature.QuestGates, true)
                }
                talk("honest_jimmy", options = listOf(MAPS, "Yes"), at = HONEST_JIMMY)
                talk("honest_jimmy", options = listOf(MAPS, "No."), at = HONEST_JIMMY)
                expectHeard("Well, no but...")
                expectHeard("Look, you want something or not?")
                expectHeard("Then sling yer 'ook!")
                expectNotHeard("Ok, there you go")
                server("still one medium clue") { p ->
                    val count = world!!.mediumClues(p)
                    check(count == 1) { "medium clues carried: $count" }
                }
            }
        ) {
            world = this
        }
    }

    private fun GameTestScope.mediumClues(player: Player): Int =
        player.inv.objs.count { obj ->
            obj != null && objTypes[obj].name == MEDIUM_CLUE_NAME
        }

    private companion object {
        /** world-spawns npcs_members_resolved.toml (Wiki map pin 3812,3021). */
        val HONEST_JIMMY = CoordGrid(3812, 3021, 0)
        const val NO_IDEA = "I have no idea what you mean."
        const val MAPS = "I hear you are the man to talk to about maps."
        const val MEDIUM_CLUE_NAME = "Clue scroll (medium)"
    }
}
