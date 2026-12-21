package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.map.CoordGrid

/**
 * A playthrough without `combat = true` has no combat scripts, so a click on an npc's Attack does nothing, and a test
 * that waits for a fight waits for nothing (the Giant Scarab's minion test, runs 50689840322 to 50690938351). The runner
 * fails such a click at once, whether the playthrough's npcOp step makes it or a server step clicks for itself. An
 * Attack op a quest script binds itself is not combat, and stays allowed.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PlaythroughCombatGuardTest {
    @AfterEach
    fun reset() {
        PlaythroughMode.reset()
    }

    @Test
    fun GameTestState.`an npcOp Attack without combat fails loudly`() {
        val e =
            assertThrows<PlaythroughFailure> {
                runPlaythrough(
                    playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                        standAt(FIELD, teleport = true)
                        npcOp(COW, "Attack", at = FIELD.translateX(2), expectDialogue = false)
                    }
                )
            }
        assertTrue(GUARD in e.message.orEmpty(), "expected '$GUARD' in: ${e.message}")
    }

    @Test
    fun GameTestState.`a server step's own Attack click without combat fails loudly`() {
        lateinit var scope: GameTestScope
        val e =
            assertThrows<PlaythroughFailure> {
                runPlaythrough(
                    playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                        standAt(FIELD, teleport = true)
                        server("click Attack on a cow") { player ->
                            with(scope) {
                                val cow = spawnNpc(FIELD.translateX(2), npcTypes.values.first { it.internalName == COW })
                                player.opNpc2(cow)
                            }
                        }
                    }
                ) {
                    scope = this
                }
            }
        assertTrue(GUARD in e.message.orEmpty(), "expected '$GUARD' in: ${e.message}")
    }

    @Test
    fun GameTestState.`with combat an Attack click is a fight`() {
        runPlaythrough(
            playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
                combat = true
                standAt(FIELD, teleport = true)
                npcOp(COW, "Attack", at = FIELD.translateX(2), expectDialogue = false)
            }
        )
    }

    private companion object {
        const val GUARD = "combat scripts not loaded: set combat = true"
        const val COW = "cow"
        /** The cow field east of Lumbridge's river. */
        val FIELD = CoordGrid(3256, 3270, 0)
    }
}
