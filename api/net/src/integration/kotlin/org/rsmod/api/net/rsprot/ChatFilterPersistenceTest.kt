package org.rsmod.api.net.rsprot

import net.rsprot.protocol.game.incoming.misc.user.SetChatFilterSettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rsmod.api.net.rsprot.handlers.SetChatFilterSettingsHandler
import org.rsmod.api.player.social.ChatFilters.privateChatFilter
import org.rsmod.api.player.social.ChatFilters.publicChatFilter
import org.rsmod.api.player.social.ChatFilters.tradeChatFilter
import org.rsmod.api.testing.GameTestState

/** Ryan 2026-12-07: chatbox filters reset to On every login; they are saved now (ChatFilters). */
class ChatFilterPersistenceTest {
    @Test
    fun GameTestState.`chat filters picked in the chatbox survive a relog`() = runGameTest {
        assertEquals(0, player.publicChatFilter)
        SetChatFilterSettingsHandler().handle(player, SetChatFilterSettings(3, 2, 1))

        relog()
        assertEquals(3, player.publicChatFilter)
        assertEquals(2, player.privateChatFilter)
        assertEquals(1, player.tradeChatFilter)

        SetChatFilterSettingsHandler().handle(player, SetChatFilterSettings(0, 0, 2))
        relog(newSlot = true)
        assertEquals(0, player.publicChatFilter)
        assertEquals(0, player.privateChatFilter)
        assertEquals(2, player.tradeChatFilter)
    }
}
