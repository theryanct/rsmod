package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.endure
import org.rsmod.content.quests.playthrough.FinaleHits.Companion.restored
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.enterArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.finale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.leaveArena
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.readyForFinale
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.scope
import org.rsmod.content.quests.playthrough.RfdFinaleSteps.startFight
import org.rsmod.content.quests.recipefordisaster.finale.AgrithNaNa
import org.rsmod.content.quests.recipefordisaster.finale.Flambeed
import org.rsmod.content.quests.recipefordisaster.finale.RfdFinale
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType

/**
 * Two players in the arena at once. Ours, not the Wiki's: a boss is its own player's alone. The first player
 * has beaten Agrith-Na-Na and fights Flambeed; both players' progress is set by hand.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdFinaleTwoPlayersTest {
    @Test
    fun GameTestState.`nobody else can hurt a boss, draw it or see its drop`() =
        finale(Flambeed::class) {
            combat = true
            readyForFinale(beaten = 1)
            give("ice_gloves")
            wear("ice_gloves")
            enterArena()
            lateinit var other: Player
            var full = 0
            server("another player comes to stand by the boss") {
                other = join()
                with(scope) { other.telejump(RfdFinale.BOSS_POST.translate(0, -3)) }
                full = boss().hitpoints
            }
            repeat(30) {
                server("they attack, and hit it with everything else there is") { owner ->
                    assertEquals(full, boss().hitpoints, "hitpoints left")
                    assertSame(owner, FinaleSight.target(FLAMBEED), "who he fights")
                    assertEquals(99, other.hitpoints, "the other player's hitpoints")
                    owner.restored()
                    with(scope) { other.opNpc2(boss()) }
                    // An area spell, a special attack, a cannon and a thrall all end in one of these.
                    for (type in listOf(HitType.Melee, HitType.Ranged, HitType.Magic, HitType.Typeless)) {
                        FinaleSight.hit(FLAMBEED, by = other, damage = 50, type = type)
                    }
                }
            }
            server("the owner's hits count") { FinaleSight.hit(FLAMBEED, by = it, damage = full) }
            endure(12)
            expectVarbit("hundred_minionskilled_tally", 2)
            server("the owner's kill and the owner's cakes") { owner ->
                assertEquals(0, FinaleSight.progress(other, "hundred_minionskilled_tally"), "the other player's tally")
                assertEquals(5, FinaleSight.onFloor("cake", seenBy = owner), "cakes the owner sees")
                assertEquals(0, FinaleSight.onFloor("cake", seenBy = other), "cakes the other player sees")
            }
        }

    @Test
    fun GameTestState.`leaving or logging out ends one player's fight only`() =
        finale(AgrithNaNa::class, Flambeed::class) {
            combat = true
            readyForFinale(beaten = 1)
            give("ice_gloves")
            wear("ice_gloves")
            enterArena()
            lateinit var other: Player
            lateinit var theirs: Npc
            lateinit var ours: Npc
            server("another player is in here too, with Agrith-Na-Na still to beat") {
                other = join(inArena = true)
            }
            endure(3)
            server("close their chat") { with(scope) { other.ifClose() } }
            endure(3)
            server("each has their own boss") {
                theirs = checkNotNull(FinaleSight.npc(AGRITH)) { "no boss for the other player" }
                ours = boss()
                assertSame(other, FinaleSight.target(AGRITH), "who Agrith-Na-Na fights")
                assertSame(it, FinaleSight.target(FLAMBEED), "who Flambeed fights")
                other.restored()
            }
            fun theirsGoesOn() =
                server("the other player's fight goes on") {
                    assertSame(theirs, FinaleSight.npc(AGRITH), "the other player's boss")
                    assertSame(other, FinaleSight.target(AGRITH), "who it fights")
                    other.restored()
                }

            leaveArena()
            server("his boss left with the player") { assertNull(FinaleSight.npc(FLAMBEED)) }
            theirsGoesOn()
            enterArena()
            server("back for a new fight") {
                assertNotSame(ours, boss())
                assertSame(it, FinaleSight.target(FLAMBEED), "who Flambeed fights")
                ours = boss()
                other.restored()
            }

            relogHere(restart = false)
            theirsGoesOn()
            startFight()
            server("a new fight after the logout too") {
                assertNotSame(ours, boss())
                assertSame(it, FinaleSight.target(FLAMBEED), "who Flambeed fights")
            }
            theirsGoesOn()

            server("now the other player leaves") { with(scope) { other.telejump(RfdFinale.CASTLE_SIDE) } }
            endure(3)
            server("only theirs is gone") {
                assertNull(FinaleSight.npc(AGRITH), "the other player's boss")
                assertNotNull(FinaleSight.npc(FLAMBEED), "the first player's boss")
                assertSame(it, FinaleSight.target(FLAMBEED), "who Flambeed fights")
            }
            expectVarbit("hundred_minionskilled_tally", 1)
        }

    /** A second player, at level 99; [inArena]: with the portal open, logging in inside the arena. */
    private fun join(inArena: Boolean = false): Player {
        // Not the default: that is the first player's own number again.
        val at = if (inArena) RfdFinale.ARRIVAL else RfdFinale.CASTLE_SIDE
        val other = scope.registerPlayer(at, uuid = OTHER_UUID)
        if (inArena) FinaleSight.setProgress(other, "hundred_main_quest_var", RfdFinale.PORTAL_OPEN)
        with(scope) {
            for (stat in listOf(stats.hitpoints, stats.attack, stats.strength, stats.defence)) other.setBaseLevel(stat, 99)
        }
        other.restored()
        return other
    }

    private fun boss(): Npc = checkNotNull(FinaleSight.npc(FLAMBEED)) { "Flambeed isn't here" }

    private companion object {
        const val AGRITH = "hundred_minion1"
        const val FLAMBEED = "hundred_minion2"
        const val OTHER_UUID = 777L
    }
}
