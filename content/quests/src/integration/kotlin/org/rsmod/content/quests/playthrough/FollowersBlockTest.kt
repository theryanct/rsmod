package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.player.features.FollowerRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.blocks.Followers
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.game.entity.npc.NpcMode

/**
 * QUEST BLOCK 1 (Followers): one follower per player and key, following, registered with the
 * engine's FollowerRegistry (Call follower, "your follower" ops), idempotent start/stop, gone
 * after the owner's logout. First quest use: A Ruff Situation's "has a follower" conditions.
 */
@Execution(ExecutionMode.SAME_THREAD)
class FollowersBlockTest {
    class Deps @Inject constructor(val followers: Followers, val registry: FollowerRegistry)

    @Test
    fun GameTestState.`start follows, registers, and is idempotent; stop cleans up`() {
        resetQuestTalk()
        runInjectedGameTest(Deps::class, null, TempSpawnsScript::class) { deps ->
            val dog = npcTypes.values.first { it.internalName == "dogq_stray_dog_follower" }
            assertFalse(deps.followers.has(player))
            val first = deps.followers.start(player, "dog", dog)
            val again = deps.followers.start(player, "dog", dog)
            assertSame(first, again, "a second start returns the follower already out")
            assertEquals(NpcMode.PlayerFollow, first.mode, "it follows the player")
            assertTrue(deps.followers.has(player), "registered as the player's follower")
            assertSame(first, deps.registry.current(player))
            deps.followers.stop(player, "dog")
            deps.followers.stop(player, "dog") // idempotent
            advance()
            assertFalse(first.isSlotAssigned, "put away")
            assertNull(deps.followers.active(player, "dog"))
            assertFalse(deps.followers.has(player))
        }
    }

    @Test
    fun GameTestState.`the owner's logout puts the follower away`() {
        resetQuestTalk()
        runInjectedGameTest(Deps::class, null, TempSpawnsScript::class) { deps ->
            val dog = npcTypes.values.first { it.internalName == "dogq_stray_dog_follower" }
            val npc = deps.followers.start(player, "dog", dog)
            val loaded = relog()
            advance()
            assertFalse(npc.isSlotAssigned, "despawned on logout")
            assertFalse(deps.followers.has(loaded), "the relogged player has no stale follower")
        }
    }
}
