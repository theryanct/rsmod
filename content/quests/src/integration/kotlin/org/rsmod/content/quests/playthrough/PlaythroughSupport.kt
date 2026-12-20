package org.rsmod.content.quests.playthrough

import com.google.inject.Guice
import jakarta.inject.Inject
import java.io.File
import java.lang.reflect.Modifier
import kotlin.reflect.KClass
import org.rsmod.api.net.rsprot.handlers.If1ButtonHandler
import org.rsmod.api.net.rsprot.handlers.If3ButtonHandler
import org.rsmod.api.net.rsprot.handlers.IfSubOpHandler
import org.rsmod.api.net.rsprot.handlers.ResumePauseButtonHandler
import org.rsmod.api.player.interact.HeldUInteractions
import org.rsmod.api.player.interact.LocInteractions
import org.rsmod.api.player.interact.LocTInteractions
import org.rsmod.api.player.interact.LocUInteractions
import org.rsmod.api.player.interact.NpcInteractions
import org.rsmod.api.player.interact.NpcTInteractions
import org.rsmod.api.player.interact.NpcUInteractions
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.registry.obj.ObjRegistry
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.type.symbols.name.NameMapping
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.ShopGates
import org.rsmod.game.entity.NpcList
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.game.type.varp.VarpTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.routefinder.RouteFinding
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.server.shared.module.SymbolModule

/**
 * What the runner needs from the test scope's injector (so it shares the scope's event bus,
 * registries and type lists). Everything here is a real engine/api class: dialogue resumes go
 * through the real [ResumePauseButtonHandler], interface clicks through the real
 * [If3ButtonHandler], use-item ops through the real [NpcTInteractions] / [LocTInteractions] /
 * [HeldUInteractions].
 */
class PlaythroughDeps
@Inject
constructor(
    val resumePauseButton: ResumePauseButtonHandler,
    val resumeCount: org.rsmod.api.net.rsprot.handlers.ResumePCountDialogHandler,
    val resumeString: org.rsmod.api.net.rsprot.handlers.ResumePStringDialogHandler,
    val if3Button: If3ButtonHandler,
    val opObjT: org.rsmod.api.net.rsprot.handlers.OpObjTHandler,
    val ifButtonT: org.rsmod.api.net.rsprot.handlers.IfButtonTHandler,
    val ifButtonD: org.rsmod.api.net.rsprot.handlers.IfButtonDHandler,
    val if1Button: If1ButtonHandler,
    val ifSubOp: IfSubOpHandler,
    val componentTypes: org.rsmod.game.type.comp.ComponentTypeList,
    val interfaceTypes: org.rsmod.game.type.interf.InterfaceTypeList,
    val npcInteractions: NpcInteractions,
    val npcTInteractions: NpcTInteractions,
    val locInteractions: LocInteractions,
    val locTInteractions: LocTInteractions,
    val locUInteractions: LocUInteractions,
    val npcUInteractions: NpcUInteractions,
    val heldUInteractions: HeldUInteractions,
    val protectedAccess: ProtectedAccessLauncher,
    val npcList: NpcList,
    val collision: CollisionFlagMap,
    val varBitTypes: VarBitTypeList,
    val varpTypes: VarpTypeList,
    val statTypes: StatTypeList,
    val objRegistry: ObjRegistry,
    val objRepo: ObjRepository,
    val npcRepo: NpcRepository,
)

/** Sym name -> id, read from the same `.sym` files the server resolves `find()` with. */
object PlaythroughNames {
    private val mapping: NameMapping by lazy {
        Guice.createInjector(SymbolModule).getInstance(NameMapping::class.java)
    }

    fun npc(name: String): Int = mapping.npcs[name] ?: error("No npc sym named '$name'.")

    fun npcOrNull(name: String): Int? = mapping.npcs[name]

    fun loc(name: String): Int = mapping.locs[name] ?: error("No loc sym named '$name'.")

    fun obj(name: String): Int = mapping.objs[name] ?: error("No obj sym named '$name'.")

    fun stat(name: String): Int = mapping.stats[name] ?: error("No stat sym named '$name'.")

    fun component(name: String): Int =
        mapping.components[name] ?: error("No component sym named '$name'.")

    fun varbit(name: String): Int =
        mapping.varbits[name] ?: error("No varbit sym named '$name'.")

    fun varp(name: String): Int = mapping.varps[name] ?: error("No varp sym named '$name'.")
}

/**
 * The game-test state boots the real server, whose `loadScripts` already ran every quest's
 * `startup()`. [QuestTalk] keeps its per-npc conversations in global maps, so a test scope's own
 * `startup()` would find the npc "already bound" (and skip binding it on the scope's event bus) or
 * throw on a second default conversation. Clearing those maps before each playthrough lets the
 * quest bind its Talk-to on the test scope exactly as it does on a real server boot. (Test-only,
 * via reflection: no change to the quest framework.)
 */
internal fun resetQuestTalk() {
    // ShopGates (a quest's shop unlock, e.g. Zogre's Uglug Nar) is the same kind of global
    // registry: a second startup() throws "two gates for npc".
    for (registry in listOf(QuestTalk::class.java, ShopGates::class.java)) clearStatics(registry)
}

private fun clearStatics(type: Class<*>) {
    for (field in type.declaredFields) {
        if (!Modifier.isStatic(field.modifiers) || field.name == "INSTANCE") continue
        field.isAccessible = true
        when (val value = field.get(null)) {
            is MutableMap<*, *> -> value.clear()
            is MutableCollection<*> -> value.clear()
            else -> Unit
        }
    }
}

/**
 * The booted server's loc registry, which holds the real map locs (a test scope starts with an
 * empty one). Read-only: the runner copies the locs it needs into the test scope.
 */
internal fun GameTestState.realMapLocs(): LocRegistry? {
    var registry: LocRegistry? = null
    runAdvancedGameTest { advanced -> registry = advanced.readOnly.locRegistry }
    return registry
}

/**
 * The booted server's collision (the real map; a test scope starts with none but what it places).
 * Read-only: the runner checks approach tiles against it (walls, bars, walled-in pockets).
 */
internal fun GameTestState.realCollision(): CollisionFlagMap? {
    var flags: CollisionFlagMap? = null
    runAdvancedGameTest { advanced -> flags = advanced.readOnly.collision }
    return flags
}

/** Whether a player at [from] can walk up to a [size] by [size] npc at [npc], with the game's own route finder. */
internal fun CollisionFlagMap.walksUpTo(from: CoordGrid, npc: CoordGrid, size: Int): Boolean {
    // -2: next to it, not under it, as RouteFactory asks for a route to an npc.
    val route =
        RouteFinding(this)
            .findRoute(from.level, from.x, from.z, npc.x, npc.z, destWidth = size, destLength = size, locShape = -2)
    return route.success && !route.alternative
}

/** The running playthrough's type lists (set by [runPlaythrough]), for [miniquest]'s varbit. */
internal object PlaythroughTypes {
    lateinit var varBits: VarBitTypeList
    lateinit var varps: VarpTypeList
}

/**
 * A [QuestDef] for an unlisted miniquest that has none (no quest-list row, points or scroll),
 * tracked by the cache varbit [varbit] and complete at [complete]: Lost Lover, Spirit of Adventure.
 */
fun miniquest(name: String, varbit: String, complete: Int): QuestDef =
    QuestDef(
        name = name,
        varbit = {
            val id = PlaythroughNames.varbit(varbit)
            PlaythroughTypes.varBits.types[id] ?: error("No varbit type '$varbit' ($id).")
        },
        complete = complete,
        questPoints = 0,
        rewards = emptyList(),
        scrollObj = { error("$name has no quest scroll.") },
        listRow = "miniquest_none",
    )

/** Every concrete PluginScript class directly in package [pkg] (a quest's [QuestDef.definedIn]). */
@Suppress("UNCHECKED_CAST")
internal fun packageScripts(pkg: String): List<KClass<out PluginScript>> {
    val path = pkg.replace('.', '/')
    val loader = Thread.currentThread().contextClassLoader ?: PlaythroughNames::class.java.classLoader
    val names = LinkedHashSet<String>()
    for (url in loader.getResources(path).toList()) {
        when (url.protocol) {
            "file" ->
                File(url.toURI()).listFiles()?.forEach { f ->
                    if (f.isFile && f.name.endsWith(".class")) names += f.name.removeSuffix(".class")
                }
            "jar" -> {
                val jar = (url.openConnection() as java.net.JarURLConnection).jarFile
                for (entry in jar.entries()) {
                    val n = entry.name
                    if (n.startsWith("$path/") && n.endsWith(".class") && '/' !in n.removePrefix("$path/")) {
                        names += n.removePrefix("$path/").removeSuffix(".class")
                    }
                }
            }
        }
    }
    return names
        .filter { '$' !in it }
        .mapNotNull { runCatching { Class.forName("$pkg.$it", false, loader) }.getOrNull() }
        .filter { PluginScript::class.java.isAssignableFrom(it) && !Modifier.isAbstract(it.modifiers) }
        .map { (it as Class<out PluginScript>).kotlin }
}

/**
 * [quest]'s states as its [scripts] declare them: 0, every `const val` Int in 1..complete on the
 * script classes (and their nested/companion classes), and the end state (as the dialogue walk).
 */
internal fun declaredQuestStates(quest: QuestDef, scripts: List<KClass<out PluginScript>>): List<Int> {
    val found = sortedSetOf(0, quest.complete)
    for (script in scripts) {
        val classes = listOf(script.java) + script.java.declaredClasses.toList()
        for (cls in classes) {
            for (field in cls.declaredFields) {
                if (!Modifier.isStatic(field.modifiers) || !Modifier.isFinal(field.modifiers)) continue
                if (field.type != Int::class.javaPrimitiveType) continue
                val value = runCatching { field.isAccessible = true; field.getInt(null) }.getOrNull()
                if (value != null && value in 1..quest.complete) found += value
            }
        }
    }
    return found.toList()
}
