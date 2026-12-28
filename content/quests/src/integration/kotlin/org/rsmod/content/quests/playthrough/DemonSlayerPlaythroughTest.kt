@file:OptIn(InternalApi::class)

package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.demonslayer.DemonSlayer
import org.rsmod.content.quests.demonslayer.DemonSlayer.Companion.DEMON_SLAYER
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * Demon Slayer. Regression (Ryan 2026-11-28): the quest never started (only the last option of a
 * three-menu chat started it) and the incantation read "[word 1]... [word 2]...". Paying Aris now
 * starts it and rolls the words the vision recites.
 *
 * The main playthrough goes on to the stone circle and Delrith: the circle's area trigger is
 * queued as the engine does on entry (the test world has no map areas), Delrith is killed with
 * Silverlight wielded (one big hit; any hit hurts him, double with Silverlight: QuestBossItemHitTest) and the weakened Delrith is
 * banished with the incantation. Not driven: the summoning cutscene (cutscenes aren't driven by
 * the runner; its seen bit is set, as a second visit has it), the three keys' gathering (given),
 * and the random incantation roll (pinned to Carlem Aber Camerinthum Purchai Gabindo).
 */
@Execution(ExecutionMode.SAME_THREAD)
class DemonSlayerPlaythroughTest {
    @Test
    fun GameTestState.`demon slayer playthrough`() {
        lateinit var scope: GameTestScope
        var other: Player? = null // once: a strict sweep may replay the step
        runPlaythrough(
            playthrough(DEMON_SLAYER, DemonSlayer::class, NpcHitScript::class, NpcDeathScript::class, FightWorld::class) {
                give("coins", 1)
                // Quick guide 1: pay Aris in Varrock square, hear the vision, accept.
                talk(
                    "aris",
                    at = coords("0_50_53_3_32"),
                    options =
                        listOf(
                            "Yes.",
                            "So how did Wally kill Delrith?",
                            "Okay, thanks. I'll do my best to stop the demon.",
                        ),
                )
                expectState(1)
                expectNotCarrying("coins")
                // Quick guide 2-5: the three keys (Rovin, the kitchen drain, Traiborn's bones).
                give("silverlight_key_1")
                give("silverlight_key_2")
                give("silverlight_key_3")
                // Quick guide 6: Sir Prysin opens the case.
                talk("sir_prysin", at = coords("0_50_54_3_16"))
                expectState(2)
                expectCarrying("silverlight")
                expectJournal("Wield Silverlight and go to the Dark wizards")
                // Aris's roll, pinned (the start shuffles WORDS into these varbits).
                for (slot in 1..5) setVarbit("delrith_incantation_$slot", slot - 1)
                // Quick guide 14: Silverlight wielded, into the stone circle south of Varrock.
                wear("silverlight")
                setVarbit("delrith_seen_summoning_cutscene", 1)
                expectJournal("Defeat Delrith; right-click Delrith and banish him")
                standAt(IN_CIRCLE)
                server("walk into the stone circle (area delrith_circle)") { it.engineQueueArea(DELRITH_CIRCLE_AREA) }
                expectNpc("delrith", near = ALTAR)
                // Wiki: "The final part takes place in an instance of the Varrock stone circle": nobody else reaches
                // him. Ours share the circle: another player's hit does nothing, and with that player first in his
                // hero points the weakened Delrith is still his summoner's.
                server("another player hits him and is first in his hero points") {
                    val delrith = delrith(scope)
                    val them = other ?: scope.registerPlayer(IN_CIRCLE.translate(1, 0), uuid = OTHER_UUID).also { other = it }
                    assertEquals(0, delrith.queueHit(them, 1, HitType.Melee, delrith.hitpoints, FightWorld.modifier).damage, "another player's hit")
                    delrith.heroPoints(them, OTHER_HERO_POINTS)
                }
                // 15: Delrith down, then Banish with the incantation.
                killSpawned("delrith", near = ALTAR)
                expectState(2)
                npcOpFrom(
                    "delrith_weakened",
                    "Banish",
                    dx = 0,
                    dz = -1,
                    options = DemonSlayer.WORDS,
                    expectDialogue = true,
                )
                expectComplete()
                // Silverlight is kept (wielded): take it off to see it's still the player's.
                unequip("silverlight")
                expectCarrying("silverlight")
            }
        ) {
            scope = this
        }
    }

    private fun delrith(scope: GameTestScope): Npc =
        scope.npcRepo.findAll(ZoneKey.from(ALTAR), 1).first { it.type.internalName == "delrith" }

    /** Leaving after paying (no last menu) still starts the quest. */
    @Test
    fun GameTestState.`demon slayer starts when paying aris`() =
        runPlaythrough(
            playthrough(DEMON_SLAYER, DemonSlayer::class) {
                give("coins", 1)
                talkAndClose(
                    "aris",
                    closeAfter = 4,
                    options = listOf("Yes."),
                    at = coords("0_50_53_3_32"),
                )
                expectState(1)
            }
        )

    /** The journal's current (dark blue) line, as the modal renders it, contains [text]. */
    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows: $text") { player ->
            val lines = QuestJournalText.render(player, DEMON_SLAYER.listRow)
            val current = lines.lastOrNull { it.startsWith("<col=000080>") }?.replace(Regex("<[^>]+>"), "")
            check(current != null && current.contains(text)) {
                "journal current line is '$current', expected '$text' (at ${player.coords})"
            }
        }
    }

    private companion object {
        /** The stone table in the circle south of Varrock, where the quest spawns Delrith. */
        val ALTAR = CoordGrid(3227, 3369, 0)
        /** Inside the `delrith_circle` polygon (3221..3236, 3362..3378). */
        val IN_CIRCLE = CoordGrid(3227, 3365, 0)
        /** `delrith_circle` in area.sym. */
        const val DELRITH_CIRCLE_AREA: Short = 32763
        /** Not the default: that is the first player's own number. */
        const val OTHER_UUID = 777L
        /** More than the kill step's credit (10_000) and hit: the other player is first in his hero points. */
        const val OTHER_HERO_POINTS = 100_000
    }
}
