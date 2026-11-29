package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.blackknights.BlackKnightsFortress
import org.rsmod.content.quests.blackknights.BlackKnightsFortress.Companion.BLACK_KNIGHTS_FORTRESS
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.demonslayer.DemonSlayer.Companion.DEMON_SLAYER
import org.rsmod.content.quests.dragonslayer.DragonSlayer.Companion.DRAGON_SLAYER
import org.rsmod.content.quests.ernest.ErnestTheChicken.Companion.ERNEST
import org.rsmod.content.quests.framework.grantQuest
import org.rsmod.content.quests.knightssword.KnightsSword.Companion.KNIGHTS_SWORD
import org.rsmod.content.quests.restlessghost.RestlessGhost.Companion.RESTLESS_GHOST

/**
 * Black Knights' Fortress played from scratch along the OSRS Wiki Quick guide route. Npc coords
 * are the world spawns (`content/quests/.../npcs.toml`, `world-spawns/.../npcs.toml`), option
 * labels come from `black_knights_fortress.dialogue`. The Wiki guide has no map pins for the
 * fortress locs, so each loc is searched around the room it sits in (guard door: the KDoc's
 * 3016,3514; grill: the witch's room, ground floor; hole: above the cauldron, 1st floor). If a loc
 * isn't within the radius the runner places one and logs WARN.
 *
 * The 12 QP requirement is only checked with the QuestGates toggle on (default off), so the setup
 * turns it on and grants 12 QP of F2P quests the way the `qp` varp is really raised
 * ([grantQuest] -> syncQuestPoints); a second test checks Sir Amik refuses below 12 QP.
 *
 * Ladders are recorded transports (not quest code) and are skipped: the runner teleports next to
 * each door, wall, grill and hole.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BlackKnightsFortressPlaythroughTest {
    @Test
    fun GameTestState.`black knights' fortress playthrough`() =
        runPlaythroughWith(
            playthrough(BLACK_KNIGHTS_FORTRESS, BlackKnightsFortress::class) {
                // Quick guide 1: Sir Amik Varze, White Knights' Castle 2nd floor. The Wiki's last
                // pick "Ok, I'll do my best." is now the "Start ... quest?" Yes/No menu.
                talk(
                    "sir_amik_varze",
                    at = AMIK,
                    options =
                        listOf(
                            "I seek a quest!",
                            "I laugh in the face of danger!",
                            "Yes.",
                        ),
                )
                expectState(STARTED)
                // Talking again mid-mission changes nothing.
                talk("sir_amik_varze")
                expectState(STARTED)

                // Quick guide 2: without the uniform the guards turn you away (the guard's
                // "So what is this uniform?" is a bare `above` resolved from the door section).
                talk(
                    "fortressguard_01",
                    at = GUARD,
                    options = listOf("So what is this uniform?"),
                )
                locOp(
                    "bkfortressdoor1",
                    "Open",
                    near = GUARD_DOOR,
                    options = listOf("Oh, sorry."),
                    expectDialogue = true,
                )
                expectState(STARTED)

                // Quick guide 3: equip iron chainbody + bronze med helm and enter by the sturdy
                // door. Disguised, the guard only tells you to get back on duty and the door
                // opens without a word.
                give("iron_chainbody")
                give("bronze_med_helm")
                heldOp("iron_chainbody", "Wear")
                heldOp("bronze_med_helm", "Wear")
                expectNotCarrying("iron_chainbody")
                expectNotCarrying("bronze_med_helm")
                talk("fortressguard_01", at = GUARD)
                locOp("bkfortressdoor1", "Open", near = GUARD_DOOR)
                expectState(STARTED)

                // Quick guide 4: push the wall in front of you (ladders skipped).
                locOp("bksecretdoor", "Push", near = GUARD_DOOR, radius = 10)

                // A cabbage before overhearing the witch is refused and kept.
                give("cabbage")
                useOnLoc("cabbage", "blackknighthole", near = HOLE, radius = 10, expectDialogue = true)
                expectCarrying("cabbage")
                expectState(STARTED)

                // Quick guide 5-6: Listen-at the grill on the eastern wall.
                locOp("witchgrill", "Listen-at", near = GRILL, radius = 10, expectDialogue = true)
                expectState(HEARD)

                // Not in the Quick guide (optional): report the secret weapon to Sir Amik. No
                // state change in this implementation.
                talk("sir_amik_varze", at = AMIK)
                expectState(HEARD)

                // Quick guide 7: the dining area door. The guard's warning is answered with
                // "Okay, I won't." here: "I don't care. I'm going in anyway." spawns an aggressive
                // Black Knight for 200 ticks that would fight the level-3 test player through
                // the remaining steps (the runner teleports past the room anyway).
                locOp(
                    "bkfortressdoor3",
                    "Open",
                    near = GUARD_DOOR,
                    radius = 16,
                    options = listOf("Okay, I won't."),
                    expectDialogue = true,
                )
                expectState(HEARD)

                // A Draynor Manor (magic) cabbage would help the witch: refused and kept.
                give("magic_cabbage")
                useOnLoc(
                    "magic_cabbage",
                    "blackknighthole",
                    near = HOLE,
                    radius = 10,
                    expectDialogue = true,
                )
                expectCarrying("magic_cabbage")
                expectState(HEARD)

                // Quick guide 8-9: push the wall upstairs (skipped, ladders) and use a normal
                // cabbage on the hole.
                useOnLoc("cabbage", "blackknighthole", near = HOLE, radius = 10, expectDialogue = true)
                expectNotCarrying("cabbage")
                expectState(SABOTAGED)

                // The grill now plays the witch's rant; nothing changes.
                locOp("witchgrill", "Listen-at", near = GRILL, radius = 10, expectDialogue = true)
                expectState(SABOTAGED)

                // Quick guide 10: back to Sir Amik for 2,500 coins.
                talk("sir_amik_varze", at = AMIK)
                expectCarrying("coins", 2500)
                expectComplete()
            },
            gatedWith12Qp,
        )

    /** QuestGates on with 0 QP: Sir Amik turns you away and the quest stays unstarted. */
    @Test
    fun GameTestState.`black knights' fortress needs 12 quest points`() =
        runPlaythroughWith(
            playthrough(BLACK_KNIGHTS_FORTRESS, BlackKnightsFortress::class) {
                talk("sir_amik_varze", at = AMIK)
                expectState(0)
            },
            { player.setFeature(Feature.QuestGates, true) },
        )

    /* Harness (as UiPlaythroughTest.runPlaythroughWith) */

    private fun GameTestState.runPlaythroughWith(
        playthrough: Playthrough,
        setup: GameTestScope.() -> Unit,
    ) {
        resetQuestTalk()
        val mapLocs = realMapLocs()
        val scripts = playthrough.scripts.toTypedArray()
        runInjectedGameTest(PlaythroughDeps::class, null, *scripts) { deps ->
            setup()
            PlaythroughRunner(this, deps, mapLocs, playthrough).run()
        }
    }

    /** QuestGates on and exactly 12 QP: Ernest 4 + Demon Slayer 3 + Dragon Slayer 2 + 3 x 1. */
    private val gatedWith12Qp: GameTestScope.() -> Unit = {
        player.setFeature(Feature.QuestGates, true)
        val quests =
            listOf(ERNEST, DEMON_SLAYER, DRAGON_SLAYER, KNIGHTS_SWORD, RESTLESS_GHOST, COOKS_ASSISTANT)
        quests.forEach { player.grantQuest(it) }
    }

    private companion object {
        // BlackKnightsFortress has no named state constants; these mirror its KDoc (spy varp).
        const val STARTED = 1
        const val HEARD = 2
        const val SABOTAGED = 3

        val AMIK = coords("2_46_52_16_9")
        /** fortressguard_01 spawn beside the guards' entrance. */
        val GUARD = coords("0_47_54_8_57")
        /** BkfLocs.guard_door KDoc: 3016,3514. */
        val GUARD_DOOR = coords("0_47_54_8_58")
        /** The witch's room (Black Knight Captain spawn, 3028,3508); the grill is on its wall. */
        val GRILL = coords("0_47_54_20_52")
        /** Above the witch's cauldron, 1st floor. */
        val HOLE = coords("1_47_54_22_51")
    }
}
