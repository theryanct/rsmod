package org.rsmod.plugin.scripts

import org.rsmod.events.HandlerTier

public abstract class PluginScript {
    /**
     * Precedence of this script's op/event bindings when another script binds the same key.
     * Null (default) infers it from the package: quests > feature > skills > generic.
     */
    public open val tier: HandlerTier?
        get() = null

    public abstract fun ScriptContext.startup()
}

/** The tier this script's registrations are made at. */
public val PluginScript.resolvedTier: HandlerTier
    get() = tier ?: HandlerTier.forClass(javaClass)

/** Runs [PluginScript.startup] with registrations attributed to this script and its tier. */
public fun PluginScript.startupWithTier(context: ScriptContext) {
    context.eventBus.registering(resolvedTier, javaClass.name) { with(this@startupWithTier) { context.startup() } }
}
