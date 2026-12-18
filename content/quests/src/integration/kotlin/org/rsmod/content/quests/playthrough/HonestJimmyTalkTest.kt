package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.ClueDrops
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.minigames.teamrewards.TeamRewardsScript
import org.rsmod.content.quests.impcatcher.ImpCatcher
import org.rsmod.content.quests.impcatcher.ImpCatcher.Companion.IMP_CATCHER
import org.rsmod.game.entity.Player
import org.rsmod.map.CoordGrid

/**
 * theryanct/rsmod-backlog#969: Honest Jimmy's Talk-to (Wiki "Transcript:Honest Jimmy", standard
 * dialogue). "The stuff" opens his free House of Stuff shop; the "map" is a medium clue scroll,
 * free per Ryan team-rewards rule (Wiki: 5,000 pieces of eight), through the treasure trails'
 * one-clue-per-tier resolver (stood in here, see [withClueResolver]). When it gives nothing (a
 * medium clue already held, no scroll box) the Wiki's "does not have 5,000 pieces of eight" lines
 * play instead.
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
        withClueResolver {
            runPlaythrough(
                playthrough(IMP_CATCHER, ImpCatcher::class, TeamRewardsScript::class) {
                    server("one-clue-per-tier resolver; no medium clue yet") { p ->
                        world!!.installResolver()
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
    }

    @Test
    fun GameTestState.`a second map is refused while holding a medium clue`() {
        var world: GameTestScope? = null
        withClueResolver {
            runPlaythrough(
                playthrough(IMP_CATCHER, ImpCatcher::class, TeamRewardsScript::class) {
                    server("one-clue-per-tier resolver") { world!!.installResolver() }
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
    }

    /**
     * Game-test scopes load no clue-helper db rows (TrailScript logs "0 steps"), so the real
     * resolver can never make a medium clue here. These tests stand in a resolver with the trail
     * system's rule (TrailScript.resolveDrop, scroll boxes off): a real medium clue obj when none is
     * held, else nothing. Restored afterwards.
     */
    private inline fun withClueResolver(block: () -> Unit) {
        val saved = ClueDrops.resolver
        try {
            block()
        } finally {
            ClueDrops.resolver = saved
        }
    }

    private fun GameTestScope.installResolver() {
        val clue = objTypes.values.first { it.internalName == MEDIUM_CLUE_OBJ }
        ClueDrops.resolver =
            ClueDrops.Resolver { hero, tier ->
                if (tier == "medium" && mediumClues(hero) == 0) clue else null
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
        /** A cache medium clue obj (gallery objs.tsv 2801, "Clue scroll (medium)"). */
        const val MEDIUM_CLUE_OBJ = "trail_clue_medium_sextant001"
    }
}
