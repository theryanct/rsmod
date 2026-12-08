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
import org.rsmod.content.quests.framework.blocks.FollowersScript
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
    fun GameTestState.`start follows, registers and is idempotent, stop cleans up`() {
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

    /** world review (Mudfoot case): a persistent quest follower comes back after a relog. */
    @Test
    fun GameTestState.`a persistent follower comes back for the relogged player and follows`() {
        resetQuestTalk()
        val scripts = arrayOf(TempSpawnsScript::class, FollowersScript::class)
        runInjectedGameTest(Deps::class, null, *scripts) { deps ->
            val dog = npcTypes.values.first { it.internalName == "dogq_stray_dog_follower" }
            var wanted = true
            deps.followers.persist("dog", dog) { wanted }
            val before = deps.followers.start(player, "dog", dog)
            val loaded = relog(newSlot = true)
            advance()
            assertFalse(before.isSlotAssigned, "the old follower went with the logout")
            val after = deps.followers.active(loaded, "dog")
            assertTrue(after != null && after.isSlotAssigned, "back for the new player object")
            assertEquals(NpcMode.PlayerFollow, after!!.mode, "and following")
            assertTrue(deps.followers.has(loaded, "dog"))
            assertSame(after, deps.registry.current(loaded), "re-registered with the registry")
            // No longer wanted (e.g. the quest stage moved on): not restored.
            wanted = false
            val again = relog(newSlot = true)
            advance()
            assertFalse(deps.followers.has(again, "dog"))
        }
    }
    /**
     * Regression (DttD's Zanik, runs 47999669445 / 48010769282): a chat line from a follower used to
     * switch it to a face mode, so it stood still once the chat closed. A quest follower and a bare
     * PlayerFollow npc (as pets and thralls are) keep following through a chat; an ordinary npc
     * still turns to face the player for its line.
     */
    @Test
    fun GameTestState.`followers keep following through a chat, other npcs still face the player`() {
        resetQuestTalk()
        runInjectedGameTest(Deps::class, null, TempSpawnsScript::class) { deps ->
            // Off the region edge (the default spawn is 0_50_50_0_0); everyone stays inside one
            // allocated zone (x/z 16-23), as unallocated tiles block the walk (CI 48019956152).
            val start = player.coords.translate(16, 16)
            allocZoneCollision(start)
            player.teleport(start)
            advance()
            // The quest follower spawns on a neighbour tile, possibly in the zone west or south.
            for (dx in -8..8 step 8) for (dz in -8..8 step 8) allocZoneCollision(start.translate(dx, dz))
            val dog = npcTypes.values.first { it.internalName == "dogq_stray_dog_follower" }
            val quest = deps.followers.start(player, "dog", dog)
            val pet =
                spawnNpc(start.translate(1, 1), npcTypes.values.first { it.internalName == "dogq_stray_dog_follower" }) {
                    mode = NpcMode.PlayerFollow
                    facePlayer(player)
                }
            val man = spawnNpc(start.translate(0, 2), npcTypes.values.first { it.internalName == "man" })
            for (npc in listOf(quest, pet)) {
                player.withProtectedAccess { startDialogue(npc) { chatNpc(neutral, "Woof.") } }
                advance()
                assertEquals(NpcMode.PlayerFollow, npc.mode, "${npc.id} still follows during the chat")
                player.ifClose()
                advance()
                assertEquals(NpcMode.PlayerFollow, npc.mode, "${npc.id} still follows after the chat")
            }
            player.teleport(start.translate(4, 0))
            advance(ticks = 8)
            for (npc in listOf(quest, pet)) {
                assertEquals(NpcMode.PlayerFollow, npc.mode, "${npc.id} still following after the move")
                assertTrue(npc.coords.chebyshevDistance(player.coords) <= 2) { "${npc.id} caught up: ${npc.coords} vs ${player.coords}" }
            }
            player.withProtectedAccess { startDialogue(man) { chatNpc(neutral, "Hello.") } }
            advance()
            assertEquals(NpcMode.PlayerFaceClose, man.mode, "an ordinary npc faces the player for its line")
            player.ifClose()
        }
    }
}
