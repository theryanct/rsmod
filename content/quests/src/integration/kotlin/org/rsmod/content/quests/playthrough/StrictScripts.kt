package org.rsmod.content.quests.playthrough

import io.github.classgraph.ClassGraph
import kotlin.reflect.KClass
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
    val EXCLUDED: Map<String, String> = emptyMap()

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
