package org.rsmod.content.quests.playthrough

import com.google.inject.Injector
import jakarta.inject.Inject
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Loaded with `combat = true`: keeps the injector that created it, the child injector that holds
 * the combat modules' bindings (PrayerRepository). PlaythroughDeps comes from the parent, where a
 * child-only binding can't be resolved (Guice ChildBindingAlreadySet).
 */
class ChildInjectorProbe @Inject constructor(private val injector: Injector) : PluginScript() {
    override fun ScriptContext.startup() {
        current = injector
    }

    companion object {
        @Volatile
        var current: Injector? = null
    }
}
