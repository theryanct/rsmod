package org.rsmod.events

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class EventBusTierTest {
    private class Op(override val id: Long) : SuspendEvent<Unit>

    private val quest: suspend Unit.(Op) -> Unit = {}
    private val skill: suspend Unit.(Op) -> Unit = {}
    private val generic: suspend Unit.(Op) -> Unit = {}

    private fun EventBus.bind(tier: HandlerTier, owner: String, action: suspend Unit.(Op) -> Unit) =
        registering(tier, owner) { subscribeSuspend(Op::class.java, KEY, action) }

    @Test
    fun `higher tier wins whatever the boot order`() {
        val questFirst = EventBus().apply {
            bind(HandlerTier.QUEST, "Quest", quest)
            bind(HandlerTier.SKILL, "Skill", skill)
        }
        val skillFirst = EventBus().apply {
            bind(HandlerTier.SKILL, "Skill", skill)
            bind(HandlerTier.QUEST, "Quest", quest)
        }
        for (bus in listOf(questFirst, skillFirst)) {
            assertSame(quest, bus.suspend[Op::class.java, KEY])
            assertEquals(HandlerTier.QUEST, bus.tierOf(Op::class.java, KEY))
            assertEquals(1, bus.resolutions.size)
        }
        assertFalse(questFirst.resolutions.single().changedByTier)
        assertTrue(skillFirst.resolutions.single().changedByTier)
    }

    @Test
    fun `same tier twice fails and names both owners`() {
        val bus = EventBus().apply { bind(HandlerTier.SKILL, "Fishing", skill) }
        val e = assertThrows<IllegalStateException> { bus.bind(HandlerTier.SKILL, "Cooking", generic) }
        assertTrue(e.message!!.contains("Fishing") && e.message!!.contains("Cooking"))
    }

    @Test
    fun `isClaimed only reports bindings at or above the registering tier`() {
        val bus = EventBus().apply { bind(HandlerTier.SKILL, "Skill", skill) }
        bus.registering(HandlerTier.QUEST, "Quest") { assertFalse(bus.isClaimed(Op::class.java, KEY)) }
        bus.registering(HandlerTier.SKILL, "Skill2") { assertTrue(bus.isClaimed(Op::class.java, KEY)) }
        bus.registering(HandlerTier.GENERIC, "Gen") { assertTrue(bus.isClaimed(Op::class.java, KEY)) }
        // Outside a registration scope it is plain contains.
        assertTrue(bus.isClaimed(Op::class.java, KEY))
    }

    @Test
    fun `evictLowerTier removes only lower bindings`() {
        val bus = EventBus().apply { bind(HandlerTier.GENERIC, "Gen", generic) }
        bus.registering(HandlerTier.SKILL, "Skill") {
            assertTrue(bus.evictLowerTier(Op::class.java, KEY))
        }
        assertFalse(bus.contains(Op::class.java, KEY))
        bus.bind(HandlerTier.QUEST, "Quest", quest)
        bus.registering(HandlerTier.SKILL, "Skill") {
            assertFalse(bus.evictLowerTier(Op::class.java, KEY))
        }
        assertSame(quest, bus.suspend[Op::class.java, KEY])
    }

    @Test
    fun `tier from package`() {
        assertEquals(HandlerTier.QUEST, HandlerTier.forPackage("org.rsmod.content.quests.demonslayer"))
        assertEquals(HandlerTier.SKILL, HandlerTier.forPackage("org.rsmod.content.skills.fishing"))
        assertEquals(HandlerTier.GENERIC, HandlerTier.forPackage("org.rsmod.content.generic.locs.doors"))
        assertEquals(HandlerTier.FEATURE, HandlerTier.forPackage("org.rsmod.content.minigames.mta"))
    }

    private companion object {
        const val KEY = 42L
    }
}
