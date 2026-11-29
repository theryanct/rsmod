package org.rsmod.content.quests.playthrough

import com.google.inject.AbstractModule
import io.github.classgraph.ClassGraph
import kotlin.reflect.KClass
import org.rsmod.plugin.module.PluginModule
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.server.shared.PluginConstants

/**
 * Every PluginScript the live server loads, for strict test worlds: the same ClassGraph scan the
 * server's PluginScriptLoader runs (ScannerModule: [PluginConstants.searchPackages], concrete
 * subclasses of PluginScript), from main code only (integration-test helper scripts left out),
 * minus [EXCLUDED]. Scanned once per JVM.
 */
internal object StrictScripts {
    /** Scripts that can't coexist in a test world, with why (class name -> reason). */
    val EXCLUDED: Map<String, String> =
        mapOf(
            // These need bindings from the excluded infrastructure modules below (round 7:
            // "No injectable constructor for type NetworkService<Player>").
            "org.rsmod.api.net.rsprot.NetworkScript" to "starts the network service (NetworkModule; test clients are capture clients)",
            "org.rsmod.api.realm.config.updater.RealmConfigUpdaterScript" to "realm config updates (RealmConfigUpdaterModule; test realm)",
            "org.rsmod.content.other.commands.RealmConfigCommands" to "admin realm-config commands (GameDbManager / RealmConfigUpdater: no db, test realm)",
        )

    /**
     * Server infrastructure PluginModules a test world must not install (class name -> reason);
     * the test injector binds its own stand-ins (TestCharacterDatabase, the test realm).
     */
    val EXCLUDED_MODULES: Map<String, String> =
        mapOf(
            "org.rsmod.api.db.gateway.GameDbModule" to "the game database gateway (the test world has no db)",
            "org.rsmod.api.net.rsprot.NetworkModule" to "the network stack (test clients are capture clients)",
            "org.rsmod.api.realm.config.RealmConfigModule" to "realm config loading (the test injector binds a test realm)",
            "org.rsmod.api.realm.config.updater.RealmConfigUpdaterModule" to "realm config updates (test realm)",
            // GameTestScope's TestModule owns the InvisibleLevelMod multibinder; a child injector
            // can't add to a parent's set (Guice: "Set<InvisibleLevelMod> was bound multiple
            // times"), so these guild boosts (invisible +levels) are off in strict test worlds.
            "org.rsmod.content.skills.mining.MiningModule" to "adds to the test parent's InvisibleLevelMod set (Mining Guild boost)",
            "org.rsmod.content.skills.woodcutting.WoodcuttingModule" to "adds to the test parent's InvisibleLevelMod set (Woodcutting Guild boost)",
        )

    /**
     * Modules the hand-picked fallback set needs: MagicUtilityScript reads MagicSpellRegistry,
     * which only MagicSpellModule's provider initialises (a plain injection leaves its lateinit
     * maps unset: round 5's "lateinit property objSpells has not been initialized").
     */
    private val ESSENTIAL_MODULES =
        listOf("org.rsmod.api.spells.MagicSpellModule", "org.rsmod.api.spells.runes.MagicRunesModule")

    /**
     * Every PluginModule the server installs (PluginModuleLoader: direct subclasses of
     * PluginModule under the search packages), minus [EXCLUDED_MODULES].
     */
    @Suppress("UNCHECKED_CAST")
    val modules: List<Class<out PluginModule>> by lazy {
        ClassGraph()
            .enableClassInfo()
            .rejectPackages(PluginModule::class.java.packageName)
            .acceptPackages(*PluginConstants.searchPackages)
            .scan()
            .use { result ->
                result.getSubclasses(PluginModule::class.java).directOnly()
                    .filter { !it.isAbstract }
                    .filter { info ->
                        val from = info.classpathElementFile?.invariantSeparatorsPath.orEmpty()
                        "/integration" !in from && "/test" !in from
                    }
                    .filter { it.name !in EXCLUDED_MODULES }
                    .mapNotNull { info -> runCatching { info.loadClass() as Class<out PluginModule> }.getOrNull() }
            }
    }

    /**
     * The strict test world's child module: every live PluginModule ([all]) or just the ones the
     * hand-picked set needs. Fresh module instances each time (one per test world).
     */
    @Suppress("UNCHECKED_CAST")
    fun childModule(all: Boolean): AbstractModule {
        val classes =
            if (all) {
                modules
            } else {
                ESSENTIAL_MODULES.mapNotNull { name -> runCatching { Class.forName(name) as Class<out PluginModule> }.getOrNull() }
            }
        return object : AbstractModule() {
            override fun configure() {
                for (c in classes) install(c.getConstructor().newInstance())
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    val all: List<KClass<out PluginScript>> by lazy {
        ClassGraph()
            .ignoreClassVisibility()
            .enableClassInfo()
            .acceptPackages(*PluginConstants.searchPackages)
            .scan()
            .use { result ->
                result.getSubclasses(PluginScript::class.java)
                    .filter { !it.isAbstract && !it.isInterface }
                    .filter { info ->
                        val from = info.classpathElementFile?.invariantSeparatorsPath.orEmpty()
                        "/integration" !in from && "/test" !in from && "/jmh" !in from
                    }
                    .filter { it.name !in EXCLUDED }
                    .mapNotNull { info -> runCatching { (info.loadClass() as Class<out PluginScript>).kotlin }.getOrNull() }
            }
    }
}
