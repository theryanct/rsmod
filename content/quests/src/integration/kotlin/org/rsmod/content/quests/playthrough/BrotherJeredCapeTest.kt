package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid

/**
 * Brother Jered (Ryan 2026-12-06: he floated over the Edgeville Monastery's open courtyard and
 * Talk-to never reached him). Strict mode: the live scripts, the real map's locs and collision,
 * and real walking. At 99 Prayer the player climbs the east 31-Prayer ladder, walks to his world
 * spawn on the 1st-floor ring and buys the Prayer cape (with its hood) for 99,000 coins.
 */
@Execution(ExecutionMode.SAME_THREAD)
class BrotherJeredCapeTest {
    @Test
    fun GameTestState.`a 99 prayer player climbs to jered and buys the prayer cape`() {
        PlaythroughMode.reset()
        PlaythroughMode.strict = true
        try {
            runPlaythrough(
                playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                    setLevel("prayer", 99)
                    give("coins", 99_000)
                    standAt(GROUND, teleport = true)
                    // A non-member's first climb is stopped by Abbot Langley: 31+ Prayer joins the order.
                    locOp(
                        "monasteryladder",
                        "Climb-up",
                        near = EAST_LADDER,
                        radius = 2,
                        options = listOf("Well can I join your order?"),
                        expectDialogue = true,
                    )
                    locOp("monasteryladder", "Climb-up", near = EAST_LADDER, radius = 2)
                    expectNear(EAST_LADDER_TOP, radius = 3, walkable = true)
                    npcOp(
                        "brother_jered",
                        "Talk-to",
                        at = JERED,
                        options =
                            listOf(
                                "What can you do to help a bold adventurer like myself?",
                                "Yes, please. So few people have Skillcapes of Prayer!",
                                "I am always happy to contribute towards the monastery's upkeep.",
                            ),
                    )
                    expectCarrying("skillcape_prayer")
                    expectCarrying("skillcape_prayer_hood")
                    expectNotCarrying("coins")
                }
            )
        } finally {
            PlaythroughMode.reset()
        }
    }

    private companion object {
        /** Ground floor, south of the east ladder (Monastery, Edgeville). */
        val GROUND = CoordGrid(3057, 3486, 0)
        val EAST_LADDER = CoordGrid(3057, 3483, 0)
        val EAST_LADDER_TOP = CoordGrid(3057, 3483, 1)
        /** His world spawn (npcs_infobox.toml), on the 1st-floor ring. */
        val JERED = CoordGrid(3057, 3491, 1)
    }
}
