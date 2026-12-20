package org.rsmod.content.quests.playthrough

import com.google.inject.Injector
import jakarta.inject.Inject
import org.rsmod.content.interfaces.prayer.tab.PrayerRepository
import org.rsmod.game.entity.NpcList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Loaded with `combat = true`: hands the runner what only the combat child injector binds
 * (PrayerRepository). Depending on it directly forces this script's just-in-time binding into the
 * child: a class that only needs `Injector` is bound in the parent (Guice JIT rule), where
 * PrayerRepository can't be resolved (ChildBindingAlreadySet, CI 48447791009).
 */
class ChildInjectorProbe
@Inject
constructor(private val repo: PrayerRepository, private val npcList: NpcList, private val injector: Injector) : PluginScript() {
    override fun ScriptContext.startup() {
        prayers = repo
        npcs = npcList
        // Diagnostic (2nd strike on pray): whether this is a child injector.
        isChild = injector.parent != null
    }

    companion object {
        @Volatile
        var prayers: PrayerRepository? = null

        @Volatile
        var npcs: NpcList? = null

        @Volatile
        var isChild: Boolean? = null
    }
}
