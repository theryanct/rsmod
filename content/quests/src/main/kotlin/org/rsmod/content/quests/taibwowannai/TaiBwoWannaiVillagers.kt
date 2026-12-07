package org.rsmod.content.quests.taibwowannai

import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Tai Bwo Wannai's villagers are multinpcs on their `chat_*` varbits (cache): 1 is the villager
 * with trading sticks to give, 2-7 the one without, and 0 has no form at all, so a player who
 * never set them saw no Murcaily, Safta Doc or Gabooty. The varbits are written by Tai Bwo Wannai
 * Cleanup, which isn't built, so on login an unset one becomes 2 (no sticks to give: Safta Doc's
 * "I've already given you some trading sticks" reply).
 */
public class TaiBwoWannaiVillagers : PluginScript() {
    override fun ScriptContext.startup() {
        onPlayerLogin {
            for (chat in VillagerVarBits.all) {
                if (player.vars[chat] == 0) VarPlayerIntMapSetter.set(player, chat, NO_STICKS)
            }
        }
    }

    private companion object {
        const val NO_STICKS = 2
    }
}

internal object VillagerVarBits : VarBitReferences() {
    val all =
        listOf(
            find("chat_sharimika"),
            find("chat_mamma"),
            find("chat_layleen"),
            find("chat_karaday"),
            find("chat_safta"),
            find("chat_gabooty"),
            find("chat_fanellaman"),
            find("chat_jag"),
            find("chat_murc"),
            find("chat_rion"),
        )
}
