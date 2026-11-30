package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.magearena.MageArena
import org.rsmod.content.quests.magearena.MageArena.Companion.MAGE_ARENA_I
import org.rsmod.map.CoordGrid

/**
 * QUEST BLOCK 2 (TempSpawns). Example migration: Mage Arena I's Kolodion forms (one personal
 * spawn at a time, the next form on the owner's kill).
 */
@Execution(ExecutionMode.SAME_THREAD)
class TempSpawnsBlockTest {
    class Deps @Inject constructor(val spawns: TempSpawns)

    /** Kolodion's five forms through the block: each kill spawns the next; the last defeats him. */
    @Test
    fun GameTestState.`kolodion's forms are personal temp spawns killed in turn`() =
        runPlaythrough(
            playthrough(MAGE_ARENA_I, MageArena::class, TempSpawnsScript::class) {
                setLevel("magic", 60)
                talk(
                    "arenamage1",
                    at = KOLODION,
                    options = listOf("Can I fight here?", "Yes indeedy.", "Okay, let's fight."),
                )
                expectState(MageArena.FIRST_FORM)
                for (form in FORMS) {
                    // The runner relogs after each state change; logging out ends the duel (the
                    // owner's temp spawns despawn), and talking to Kolodion again resumes it at the
                    // current form, as in OSRS (spawn is idempotent if it's still up).
                    npcOp("arenamage1", "Talk-to", at = KOLODION, expectDialogue = false)
                    // scripted: the quest's own spawn (TempSpawns credits that npc, not a stand-in).
                    npcKilled(form, at = FORM_SPAWN, scripted = true)
                }
                expectState(MageArena.DEFEATED)
            }
        )

    @Test
    fun GameTestState.`spawn is idempotent per key and despawn cleans up`() {
        resetQuestTalk()
        runInjectedGameTest(Deps::class, null, TempSpawnsScript::class) { deps ->
            val type = npcTypes.values.first { it.internalName == "kolhuman" }
            val at = player.coords.translateX(2)
            val first = deps.spawns.spawn(player, "test", type, at, lifetime = 100)
            val again = deps.spawns.spawn(player, "test", type, at, lifetime = 100)
            assertSame(first, again, "a second spawn under the same key returns the live one")
            assertTrue(first.isSlotAssigned)
            deps.spawns.despawn(player, "test")
            deps.spawns.despawn(player, "test") // idempotent
            advance()
            assertFalse(first.isSlotAssigned, "despawned")
            assertNull(deps.spawns.active(player, "test"))
        }
    }

    @Test
    fun GameTestState.`lifetime running out calls onGone once`() {
        resetQuestTalk()
        runInjectedGameTest(Deps::class, null, TempSpawnsScript::class) { deps ->
            val type = npcTypes.values.first { it.internalName == "kolhuman" }
            var gone = 0
            val at = player.coords.translateX(2)
            deps.spawns.spawn(player, "t", type, at, lifetime = 2, onGone = { gone++ })
            advance(ticks = 5)
            assertNull(deps.spawns.active(player, "t"))
            assertNull(deps.spawns.active(player, "t"))
            assertEquals(1, gone, "onGone runs once")
        }
    }

    /** world review: the owner's logout despawns it, and the relogged owner (new uid) can respawn. */
    @Test
    fun GameTestState.`relog despawns the owner's spawn and allows a new one`() {
        resetQuestTalk()
        runInjectedGameTest(Deps::class, null, TempSpawnsScript::class) { deps ->
            val type = npcTypes.values.first { it.internalName == "kolhuman" }
            val at = player.coords.translateX(2)
            val before = deps.spawns.spawn(player, "r", type, at, lifetime = 500)
            val loaded = relog()
            advance()
            assertFalse(before.isSlotAssigned, "the owner's logout despawned it")
            val after = deps.spawns.spawn(loaded, "r", type, at, lifetime = 500)
            assertNotSame(before, after, "the relogged owner gets a fresh spawn")
            assertTrue(after.isSlotAssigned)
        }
    }

    private companion object {
        val KOLODION = coords("0_39_73_41_45")
        val FORM_SPAWN = CoordGrid(3105, 3938, 0)
        val FORMS = listOf("kolhuman", "kologre", "kolspider", "kolethereal", "koldemon")
    }
}
