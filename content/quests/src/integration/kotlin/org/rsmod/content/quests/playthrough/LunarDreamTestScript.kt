package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy
import org.rsmod.events.EventBus
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Test-side companion for the Lunar*PlaythroughTest classes: the dream ([LunarDiplomacy]'s
 * LunarHooks) is bound by the real anchor; this only keeps the bus, so a test can publish events
 * the quests module can't raise itself (the emote tab's PlayEmote).
 */
class LunarDreamTestScript @Inject constructor(eventBus: EventBus) : PluginScript() {
    init {
        bus = eventBus
    }

    override fun ScriptContext.startup() {}

    companion object {
        /**
         * The bus the script started on (tests publish events the module can't raise, e.g. emotes).
         */
        lateinit var bus: EventBus
        val LD = LunarDiplomacy.LUNAR_DIPLOMACY
    }
}
