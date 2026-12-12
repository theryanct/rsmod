package org.rsmod.content.other.commands

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import java.nio.file.Files
import java.nio.file.Path
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.player.ui.IfModalButton
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.player.ui.IfOverlaySubOp
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.events.EventBus
import org.rsmod.game.type.comp.ComponentTypeList
import org.rsmod.game.type.comp.UnpackedComponentType
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

internal typealias c2_fixture_components = C2FixtureComponents

/**
 * Boot fixture components for [C2InterfaceDump]: the Ranging Guild ticket exchange (interface 2) is
 * never opened or bound by this server; both components have an op ("*") the cache enables. With
 * the dump on, [bound] gets a no-op overlay handler; boot-test.sh then requires the dump to show it
 * bound and [unbound] listed unbound. tools/quest-check/interface_lint.py skips the interface.
 */
internal object C2FixtureComponents : ComponentReferences() {
    val bound = find("rangingguild_ticketexchange:value")
    val unbound = find("rangingguild_ticketexchange:1")
}

/**
 * C2 interface lint dump (v8 item 12), only with `-Drsmod.c2dump=true` (tools/ci/boot-test.sh sets
 * it with C2DUMP=1). On the first cycle, after every script has bound, it writes
 * `.data/logs/interface-components.tsv`: each component that has an op label, an if1 button type,
 * a static op event, or a bound button handler, with what the live [EventBus] holds for it.
 * tools/quest-check/interface_lint.py reads it. Handler truth is runtime because sweeps bind
 * buttons in loops that a static scan cannot resolve (as with C1's ::unboundops).
 *
 * Columns: interface, component, name, v3, buttontype, ops (op1..opN labels, `|`-joined), static
 * (op slots the cache events enable, as `If3ButtonHandler`/`InterfaceEvents.isEnabled` read them
 * for comsub -1), overlay / modal / subop (1 when the bus has an `IfOverlayButton` /
 * `IfModalButton` / `IfOverlaySubOp` handler for the component), onop (1 when the client runs a
 * cs2 onOp script for it).
 */
class C2InterfaceDump
@Inject
constructor(private val eventBus: EventBus, private val componentTypes: ComponentTypeList) :
    PluginScript() {
    private val logger = InlineLogger()
    private var done = false

    override fun ScriptContext.startup() {
        if (System.getProperty(PROPERTY) != "true") return
        onIfOverlayButton(c2_fixture_components.bound) {}
        onEvent<GameLifecycle.LateCycle> { dump() }
    }

    private fun dump() {
        if (done) return
        done = true
        val result = runCatching { write() }
        // boot-test.sh requires "c2dump: ok"; any failure leaves the gate without a dump (exit 2).
        result.onSuccess { (rows, bound) ->
            logger.info { "c2dump: ok $rows components ($bound bound) -> $OUT" }
        }
        result.onFailure { logger.error(it) { "c2dump: FAILED ${it.message}" } }
    }

    private fun write(): Pair<Int, Int> {
        var rows = 0
        var bound = 0
        val out = Path.of(OUT)
        Files.createDirectories(out.parent)
        Files.newBufferedWriter(out).use { w ->
            w.write("interface\tcomponent\tname\tv3\tbuttontype\tops\tstatic\toverlay\tmodal\tsubop\tonop\n")
            for (comp in componentTypes.values.sortedBy { it.packed }) {
                val overlay = eventBus.keyed[IfOverlayButton::class.java, comp.packed] != null
                val modal = eventBus.isClaimed(IfModalButton::class.java, comp.packed)
                val subop = eventBus.keyed[IfOverlaySubOp::class.java, comp.packed] != null
                val static = staticOps(comp)
                val labels = comp.op.map { it.replace('\t', ' ').replace('|', '/') }
                val hasOp = labels.any { it.isNotBlank() }
                if (!hasOp && comp.buttonType == 0 && static.isEmpty() && !overlay && !modal && !subop) {
                    continue
                }
                val name = comp.internalName ?: ""
                val component = comp.packed and 0xFFFF
                val cols =
                    listOf(
                        comp.interfaceId,
                        component,
                        name,
                        flag(comp.v3),
                        comp.buttonType,
                        labels.joinToString("|"),
                        static.joinToString(","),
                        flag(overlay),
                        flag(modal),
                        flag(subop),
                        flag(comp.onOp != null),
                    )
                w.write(cols.joinToString("\t", postfix = "\n"))
                rows++
                if (overlay || modal || subop) bound++
            }
        }
        return rows to bound
    }

    private fun staticOps(comp: UnpackedComponentType): List<Int> =
        STATIC_OPS.withIndex().filter { (_, event) -> comp.hasEvent(event) }.map { it.index + 1 }

    private fun flag(b: Boolean): Int = if (b) 1 else 0

    private companion object {
        const val PROPERTY = "rsmod.c2dump"
        const val OUT = ".data/logs/interface-components.tsv"
        /** hasEvent maps Op1..Op10 to the cache's v1 op bits; higher ops have none. */
        val STATIC_OPS =
            listOf(
                IfEvent.Op1,
                IfEvent.Op2,
                IfEvent.Op3,
                IfEvent.Op4,
                IfEvent.Op5,
                IfEvent.Op6,
                IfEvent.Op7,
                IfEvent.Op8,
                IfEvent.Op9,
                IfEvent.Op10,
            )
    }
}
