package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.rsmod.content.quests.lunardiplomacy.LunarHooks
import org.rsmod.events.EventBus
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Binds Lunar Diplomacy's dream ([LunarHooks]) for the Lunar*PlaythroughTest classes. ONE class for
 * all of them: the test boot starts every integration PluginScript on a bus, so a script per test
 * class bound the hooks once each (SharedLocUse: "claims ... twice").
 */
class LunarDreamTestScript @Inject constructor(private val hooks: LunarHooks, eventBus: EventBus) :
    PluginScript() {
    init {
        bus = eventBus
    }

    override fun ScriptContext.startup() {
        with(hooks) { bindScenes(LD) }
    }

    companion object {
        /**
         * The bus the script started on (tests publish events the module can't raise, e.g. emotes).
         */
        lateinit var bus: EventBus
        val LD = miniquest("Lunar Diplomacy", "lunar_quest_main", 190)
    }
}
