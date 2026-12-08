package org.rsmod.api.net.rsprot.handlers

import net.rsprot.protocol.game.incoming.misc.user.SetChatFilterSettings
import org.rsmod.api.player.social.ChatFilters.saveChatFilters
import org.rsmod.game.entity.Player

/** Saves the chatbox filters the player picked so the login sends them back (see ChatFilters). */
class SetChatFilterSettingsHandler : MessageHandler<SetChatFilterSettings> {
    override fun handle(player: Player, message: SetChatFilterSettings) {
        player.saveChatFilters(message.publicChatFilter, message.privateChatFilter, message.tradeChatFilter)
    }
}
