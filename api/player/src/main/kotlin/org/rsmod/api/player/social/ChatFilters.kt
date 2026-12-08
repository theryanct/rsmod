package org.rsmod.api.player.social

import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.game.entity.Player

/**
 * The chatbox's public / private / trade filters (On, Friends, Off, Hide...). The client sends
 * them with SET_CHATFILTERSETTINGS when the player picks one and the server sends them back at
 * login; they are saved in the custom varp `chat_filters` (world 65831), 8 bits each, so a
 * relog keeps the player's choice instead of resetting every filter to On.
 */
public object ChatFilters {
    public fun Player.saveChatFilters(public: Int, private: Int, trade: Int) {
        val packed = (public and MASK) or ((private and MASK) shl 8) or ((trade and MASK) shl 16)
        VarPlayerIntMapSetter.set(this, ChatFilterVarps.filters, packed)
    }

    public val Player.publicChatFilter: Int
        get() = vars[ChatFilterVarps.filters] and MASK

    public val Player.privateChatFilter: Int
        get() = (vars[ChatFilterVarps.filters] shr 8) and MASK

    public val Player.tradeChatFilter: Int
        get() = (vars[ChatFilterVarps.filters] shr 16) and MASK

    private const val MASK = 0xFF
}

internal object ChatFilterVarps : VarpReferences() {
    val filters = find("chat_filters")
}
