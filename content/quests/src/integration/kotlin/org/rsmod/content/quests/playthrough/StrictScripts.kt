package org.rsmod.content.quests.playthrough

import com.google.inject.AbstractModule
import com.google.inject.ConfigurationException
import com.google.inject.CreationException
import com.google.inject.Injector
import com.google.inject.ProvisionException
import com.google.inject.Provides
import io.github.classgraph.ClassGraph
import jakarta.inject.Inject
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.type.TypeListMap
import org.rsmod.game.type.category.CategoryTypeList
import org.rsmod.game.type.clientscript.ClientScriptTypeList
import org.rsmod.game.type.gameval.GameValNameMap
import org.rsmod.game.type.headbar.HeadbarTypeList
import org.rsmod.game.type.hitmark.HitmarkTypeList
import org.rsmod.game.type.jingle.JingleTypeList
import org.rsmod.game.type.midi.MidiTypeList
import org.rsmod.game.type.model.ModelTypeList
import org.rsmod.game.type.spot.SpotanimTypeList
import org.rsmod.game.type.struct.StructTypeList
import org.rsmod.game.type.varnbit.VarnBitTypeList
import org.rsmod.game.type.walktrig.WalkTriggerTypeList
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.plugin.scripts.startupWithTier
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
                install(TypeListModule())
                for (c in classes) install(c.getConstructor().newInstance())
                // Bound HERE so the probe gets the CHILD injector: a just-in-time ProbeDeps (it
                // only needs Injector) lands in the parent, whose getInstance can't see these
                // modules' bindings ("already configured on one or more child injectors"), which
                // dropped 103 scripts (all combat, spells, POH) from strict worlds and the bot.
                bind(ProbeDeps::class.java)
            }
        }
    }

    /**
     * The cache type lists GameTestScope's TestModule doesn't bind, from the same TypeListMap, as
     * the server's CacheModule provides them (round 8: "No injectable constructor for type
     * StructTypeList").
     */
    class TypeListModule : AbstractModule() {
        @Provides fun structs(map: TypeListMap): StructTypeList = map.structs

        @Provides fun spotanims(map: TypeListMap): SpotanimTypeList = map.spotanims

        @Provides fun jingles(map: TypeListMap): JingleTypeList = map.jingles

        @Provides fun walkTriggers(map: TypeListMap): WalkTriggerTypeList = map.walkTriggers

        @Provides fun varnbits(map: TypeListMap): VarnBitTypeList = map.varnbits

        @Provides fun headbars(map: TypeListMap): HeadbarTypeList = map.headbars

        @Provides fun hitmarks(map: TypeListMap): HitmarkTypeList = map.hitmarks

        @Provides fun categories(map: TypeListMap): CategoryTypeList = map.categories

        @Provides fun midis(map: TypeListMap): MidiTypeList = map.midis

        @Provides fun models(map: TypeListMap): ModelTypeList = map.models

        @Provides fun gameVals(map: TypeListMap): GameValNameMap = map.gameVals

        @Provides fun clientscripts(map: TypeListMap): ClientScriptTypeList = map.clientscripts
    }

    /** Every scanned script minus the ones the probe ([probe]) found can't run in a test world. */
    val all: List<KClass<out PluginScript>>
        get() = scanned.filter { it.java.name !in probeFailures }

    /** Scripts the one-pass probe could not inject or start, with every error it saw. */
    val probeFailures = LinkedHashMap<String, String>()

    /** The all-modules child module's own error, if it can't build a test world at all. */
    var moduleError: String? = null

    private var probed = false

    /**
     * One pass over every script, before the first strict playthrough: in one test world with the
     * full child module, each script is injected and started on its own, and every failure is
     * kept (all Guice error messages, not only the first). Failing scripts are left out of strict
     * test worlds and listed in the report ([probeFailures]).
     */
    fun probe(state: GameTestState) {
        if (probed) return
        probed = true
        StrictInterceptors.capture()
        try {
            state.runInjectedGameTest(ProbeDeps::class, childModule(all = true)) { deps ->
                val context = deps.injector.getInstance(ScriptContext::class.java)
                for (cls in scanned) {
                    try {
                        deps.injector.getInstance(cls.java).startupWithTier(context)
                    } catch (t: Throwable) {
                        probeFailures[cls.java.name] = errorText(t)
                    }
                }
            }
        } catch (t: Throwable) {
            moduleError = errorText(t)
        } finally {
            StrictInterceptors.restore()
            resetQuestTalk()
        }
        println("STRICT-PROBE ${scanned.size} scripts, ${probeFailures.size} can't run; module error: $moduleError")
        for ((name, why) in probeFailures) println("STRICT-PROBE $name: $why")
    }

    /** Every Guice error message of [t] (CreationException / ConfigurationException / ProvisionException), else its message. */
    fun errorText(t: Throwable): String {
        var e: Throwable? = t
        while (e != null) {
            val messages =
                when (e) {
                    is CreationException -> e.errorMessages.map { it.message }
                    is ConfigurationException -> e.errorMessages.map { it.message }
                    is ProvisionException -> e.errorMessages.map { it.message }
                    else -> null
                }
            if (messages != null) return messages.joinToString(" | ") { it.lineSequence().first() }.take(MAX_ERROR)
            if (e.cause === e) break
            e = e.cause
        }
        return "${t::class.simpleName}: ${t.message?.lineSequence()?.firstOrNull()}".take(MAX_ERROR)
    }

    private const val MAX_ERROR = 1500

    class ProbeDeps @Inject constructor(val injector: Injector)

    @Suppress("UNCHECKED_CAST")
    private val scanned: List<KClass<out PluginScript>> by lazy {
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
