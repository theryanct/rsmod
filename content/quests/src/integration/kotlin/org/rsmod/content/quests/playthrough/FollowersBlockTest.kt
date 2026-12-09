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
import org.rsmod.map.CoordGrid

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
     * switch it to a face mode, so it stood still once the chat closed. A quest follower and a pet
     * (a bare PlayerFollow npc, as Pets spawns them) keep their mode AND face target through a chat
     * and still catch up afterwards (the same teleport catch-up PetFollowersTest proves, with a
     * no-chat control first); an ordinary npc still turns to face the player for its line.
     */
    @Test
    fun GameTestState.`followers keep following through a chat, other npcs still face the player`() {
        resetQuestTalk()
        runInjectedGameTest(Deps::class, null, TempSpawnsScript::class) { deps ->
            // PetFollowersTest's open test square, with room for the far teleports.
            for (dx in -24..48 step 8) for (dz in -16..16 step 8) allocZoneCollision(OPEN.translate(dx, dz))
            player.teleport(OPEN)
            advance()
            val dog = npcTypes.values.first { it.internalName == "dogq_stray_dog_follower" }
            val quest = deps.followers.start(player, "dog", dog)
            val pet =
                spawnNpc(OPEN.translate(1, 1), dog) {
                    mode = NpcMode.PlayerFollow
                    facePlayer(player)
                }
            val followers = listOf("quest" to quest, "pet" to pet)
            fun checkFollowing(label: String) {
                for ((name, npc) in followers) {
                    assertEquals(NpcMode.PlayerFollow, npc.mode, "$name: mode $label")
                    assertSame(player, npc.facingTarget(players), "$name: face target $label")
                    assertTrue(npc.coords.level == player.coords.level && npc.coords.chebyshevDistance(player.coords) <= 2) {
                        "$name: not caught up $label: ${npc.coords} vs ${player.coords}"
                    }
                }
            }
            // Control, before any chat: a far teleport and both catch up.
            player.teleport(OPEN.translate(30, 0))
            advance(ticks = 4)
            checkFollowing("after the control teleport")
            for ((name, npc) in followers) {
                player.withProtectedAccess { startDialogue(npc) { chatNpc(neutral, "Woof.") } }
                advance()
                assertEquals(NpcMode.PlayerFollow, npc.mode, "$name: still follows during the chat")
                player.ifClose()
                advance()
            }
            player.teleport(OPEN)
            advance(ticks = 4)
            checkFollowing("after the chats and a teleport")
            val man = spawnNpc(OPEN.translate(0, 2), npcTypes.values.first { it.internalName == "man" })
            // chatNpc sets the face mode as the line opens; the mode processor may reset it a tick later.
            player.withProtectedAccess { startDialogue(man) { chatNpc(neutral, "Hello.") } }
            assertEquals(NpcMode.PlayerFaceClose, man.mode, "an ordinary npc faces the player for its line")
            assertSame(player, man.facingTarget(players), "and turns to the player")
            player.ifClose()
        }
    }

    private companion object {
        /** PetFollowersTest's FOLLOW_START: an empty square with no map collision. */
        val OPEN = CoordGrid(0, 100, 100, 32, 32)
    }

    /**
     * Regression (DttD's Zanik, runs 48091354743 / 48104549006 step 77): the playthrough runner's
     * state-change relog logs back in on the SAME slot. A persistent follower must come back then
     * too, twice in a row, and the old npc must not linger for the logged-out player object.
     */
    @Test
    fun GameTestState.`a persistent follower comes back after a same-slot relog`() {
        resetQuestTalk()
        val scripts = arrayOf(TempSpawnsScript::class, FollowersScript::class)
        runInjectedGameTest(Deps::class, null, *scripts) { deps ->
            val dog = npcTypes.values.first { it.internalName == "dogq_stray_dog_follower" }
            deps.followers.persist("dog", dog) { true }
            val before = deps.followers.start(player, "dog", dog)
            repeat(2) { round ->
                val loaded = relog()
                advance(ticks = 2)
                assertFalse(before.isSlotAssigned, "round $round: the old follower went with the logout")
                val after = deps.followers.active(loaded, "dog")
                assertTrue(after != null && after.isSlotAssigned, "round $round: back for the same-slot login")
                assertEquals(NpcMode.PlayerFollow, after!!.mode, "round $round: and following")
                assertSame(after, deps.registry.current(loaded), "round $round: re-registered")
            }
        }
    }
}
