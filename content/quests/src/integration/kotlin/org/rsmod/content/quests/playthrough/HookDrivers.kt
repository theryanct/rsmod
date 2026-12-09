package org.rsmod.content.quests.playthrough

/**
 * SpecPlayer M3 (design 4): a hook / kotlin: edge's state change happens inside Kotlin the spec
 * can't describe (a scene, a minigame). Its HookDriver (test source set, next to the quest's
 * playthrough) adds the steps that play that scene up to the edge's target state. The spec's
 * trigger (a talk/interact that fires the hook) runs first; a `kotlin:` edge has no trigger,
 * so its driver plays all of it. No driver = gap `no_driver`.
 */
internal fun interface HookDriver {
    fun PlaythroughBuilder.drive(edge: SpecPlan.Edge)
}

internal object HookDrivers {
    private val drivers = HashMap<Pair<String, String>, HookDriver>()

    /** [hook] is the hook name (`hook:<name>`) or the `kotlin:<name>` transition's name. */
    fun register(quest: String, hook: String, driver: HookDriver) {
        drivers[quest to hook] = driver
    }

    fun find(quest: String, hook: String): HookDriver? = drivers[quest to hook]

    fun unregister(quest: String, hook: String) {
        drivers.remove(quest to hook)
    }

    /** The driver key of an edge that needs one, else null. */
    fun keyOf(edge: SpecPlan.Edge): String? = edge.hook ?: (edge.trigger as? SpecPlan.Trigger.Kotlin)?.name
}
