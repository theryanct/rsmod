package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.magearena.MageArena
import org.rsmod.content.quests.magearena.MageArena.Companion.MAGE_ARENA_I
import org.rsmod.map.CoordGrid

/**
 * QUEST BLOCK 2 (TempSpawns). Example migration: Mage Arena I's Kolodion forms (one personal
 * spawn at a time, the next form on the owner's kill).
 */
@Execution(ExecutionMode.SAME_THREAD)
class TempSpawnsBlockTest {
    /** Kolodion's five forms through the block: each kill spawns the next; the last defeats him. */
    @Test
    fun GameTestState.`kolodion's forms are personal temp spawns killed in turn`() =
        runPlaythrough(
            playthrough(MAGE_ARENA_I, MageArena::class, TempSpawns::class) {
                setLevel("magic", 60)
                talk(
                    "arenamage1",
                    at = KOLODION,
                    options = listOf("Can I fight here?", "Yes indeedy.", "Okay, let's fight."),
                )
                expectState(MageArena.FIRST_FORM)
                for (form in FORMS) npcKilled(form, at = FORM_SPAWN)
                expectState(MageArena.DEFEATED)
            }
        )

    @Test
    fun GameTestState.`spawn is idempotent per key and despawn cleans up`() {
        resetQuestTalk()
        TempSpawns.resetForTests()
        runInjectedGameTest(PlaythroughDeps::class, null, TempSpawns::class) {
            val type = npcTypes.values.first { it.internalName == "kolhuman" }
            val at = player.coords.translateX(2)
            val first = TempSpawns.spawn(player, "test", type, at, lifetime = 100)
            val again = TempSpawns.spawn(player, "test", type, at, lifetime = 100)
            assertSame(first, again, "a second spawn under the same key returns the live one")
            assertTrue(first.isSlotAssigned)
            TempSpawns.despawn(player, "test")
            TempSpawns.despawn(player, "test") // idempotent
            advance()
            assertFalse(first.isSlotAssigned, "despawned")
            assertNull(TempSpawns.active(player, "test"))
        }
    }

    @Test
    fun GameTestState.`lifetime running out calls onGone once`() {
        resetQuestTalk()
        TempSpawns.resetForTests()
        runInjectedGameTest(PlaythroughDeps::class, null, TempSpawns::class) {
            val type = npcTypes.values.first { it.internalName == "kolhuman" }
            var gone = 0
            TempSpawns.spawn(player, "t", type, player.coords.translateX(2), 2, onGone = { gone++ })
            advance(ticks = 5)
            assertNull(TempSpawns.active(player, "t"))
            assertNull(TempSpawns.active(player, "t"))
            assertTrue(gone == 1, "onGone ran $gone times")
        }
    }

    private companion object {
        val KOLODION = coords("0_39_73_41_45")
        val FORM_SPAWN = CoordGrid(3105, 3938, 0)
        val FORMS = listOf("kolhuman", "kologre", "kolspider", "kolethereal", "koldemon")
    }
}
