package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * A quest played from scratch: the plugin scripts to load and the steps (from the OSRS Wiki Quick
 * guide) a headless test player goes through. Run it with [runPlaythrough].
 *
 * ```
 * playthrough(COOKS_ASSISTANT, CooksAssistant::class) {
 *     talk("cook", at = coords("0_50_50_8_15"), options = listOf("What's wrong?", "Yes."))
 *     expectState(1)
 *     give("pot_flour")
 *     ...
 *     expectComplete()
 * }
 * ```
 *
 * Npcs, locs and objs are named by their sym name (what `find("...")` takes).
 */
class Playthrough(
    val quest: QuestDef,
    val scripts: List<KClass<out PluginScript>>,
    val steps: List<PlaythroughStep>,
)

fun playthrough(
    quest: QuestDef,
    vararg scripts: KClass<out PluginScript>,
    block: PlaythroughBuilder.() -> Unit,
): Playthrough {
    require(scripts.isNotEmpty()) { "${quest.name}: pass the quest's PluginScript class(es)." }
    val builder = PlaythroughBuilder().apply(block)
    return Playthrough(quest, scripts.toList(), builder.steps.toList())
}

/** Parses the `level_mx_mz_lx_lz` coords format used by the `npcs.toml` spawn files. */
fun coords(text: String): CoordGrid {
    val parts = text.split('_').map(String::toInt)
    require(parts.size == 5) { "Expected level_mx_mz_lx_lz, got '$text'." }
    return CoordGrid(parts[0], parts[1], parts[2], parts[3], parts[4])
}

sealed class PlaythroughStep {
    abstract val desc: String

    /** Puts [count] of [obj] straight into the inventory (gathering is not under test). */
    class Give(val obj: String, val count: Int) : PlaythroughStep() {
        override val desc: String
            get() = "give $count x $obj"
    }

    /** Clicks the npc op labelled [op] (e.g. "Talk-to") on [npc]. */
    class NpcOp(
        val npc: String,
        val op: String,
        val at: CoordGrid?,
        val options: List<String>,
        val expectDialogue: Boolean,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "$op $npc"
    }

    /**
     * Takes (op3) the ground [obj] nearest [near] within [radius]; if none is in the test world
     * (map obj spawns aren't loaded) one is placed at [near] (logged as a warning).
     */
    class PickUp(val obj: String, val near: CoordGrid, val radius: Int) : PlaythroughStep() {
        override val desc: String
            get() = "take $obj near $near"
    }

    /** Clicks the loc op labelled [op] on the [loc] found within [radius] tiles of [near]. */
    class LocOp(
        val loc: String,
        val op: String,
        val near: CoordGrid,
        val radius: Int,
        val options: List<String>,
        val expectDialogue: Boolean,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "$op $loc"
    }

    /** Uses inventory [obj] on [npc]. */
    class UseOnNpc(
        val obj: String,
        val npc: String,
        val at: CoordGrid?,
        val options: List<String>,
        val expectDialogue: Boolean,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "use $obj on $npc"
    }

    /** Uses inventory [obj] on the [loc] found within [radius] tiles of [near]. */
    class UseOnLoc(
        val obj: String,
        val loc: String,
        val near: CoordGrid,
        val radius: Int,
        val options: List<String>,
        val expectDialogue: Boolean,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "use $obj on $loc"
    }

    /** Uses inventory [obj] on inventory [target]. */
    class UseOnHeld(
        val obj: String,
        val target: String,
        val options: List<String>,
        val expectDialogue: Boolean,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "use $obj on $target"
    }

    /** Clicks the inventory op labelled [op] on [obj]; `"Wear|Wield"` tries each label. */
    class HeldOp(
        val obj: String,
        val op: String,
        val options: List<String>,
        val expectDialogue: Boolean,
        /** false: don't wait for the player to settle (the op suspends on an interface). */
        val settle: Boolean = true,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "$op $obj (inventory)"
    }

    /**
     * Clicks [op] on [npc] like [NpcOp], answers [closeAfter] dialogue pages (menus pick from
     * [options]), then closes the dialogue as the client's close button does (`CloseModal` ->
     * `ifClose`). The step passes once the player is idle and no dialogue reopens.
     */
    class Interrupt(
        val npc: String,
        val op: String,
        val at: CoordGrid?,
        val options: List<String>,
        val closeAfter: Int,
    ) : PlaythroughStep() {
        override val desc: String
            get() = "$op $npc, close after $closeAfter page(s)"
    }

    /** Sets [varbit] to [value]: progress a skill tracks outside the quest (e.g. catches). */
    class SetVarbit(val varbit: String, val value: Int) : PlaythroughStep() {
        override val desc: String
            get() = "set varbit $varbit = $value"
    }

    /** Sets [stat]'s base and current level (quest requirements; training is not under test). */
    class SetLevel(val stat: String, val level: Int) : PlaythroughStep() {
        override val desc: String
            get() = "set $stat level $level"
    }

    /**
     * Sets the quest state directly: only past a random roll the runner can't drive (a lockpick
     * that fails 1 time in 3). Say which roll in a comment.
     */
    class ForceState(val state: Int) : PlaythroughStep() {
        override val desc: String
            get() = "force state $state"
    }

    /** Spawns [npc] and kills it with one big hit (needs the death scripts loaded). */
    class Kill(val npc: String, val at: CoordGrid?) : PlaythroughStep() {
        override val desc: String
            get() = "kill $npc"
    }

    /** Sends resume_pausebutton on [component] (sym name) with [sub], as a client script does. */
    class PauseButton(val component: String, val sub: Int) : PlaythroughStep() {
        override val desc: String
            get() = "pause button $component sub $sub"
    }

    class ExpectState(val state: Int) : PlaythroughStep() {
        override val desc: String
            get() = "expect state $state"
    }

    object ExpectComplete : PlaythroughStep() {
        override val desc: String
            get() = "expect complete"
    }

    class ExpectCarrying(val obj: String, val count: Int) : PlaythroughStep() {
        override val desc: String
            get() = "expect carrying $count x $obj"
    }

    class ExpectVarbit(val varbit: String, val value: Int) : PlaythroughStep() {
        override val desc: String
            get() = "expect varbit $varbit = $value"
    }

    class ExpectNotCarrying(val obj: String) : PlaythroughStep() {
        override val desc: String
            get() = "expect not carrying $obj"
    }
}

@DslMarker annotation class PlaythroughDslMarker

/**
 * The step DSL. `options` are dialogue menu labels picked in order, one per menu that opens; every
 * other dialogue page is clicked through. A menu whose labels don't contain the next option, a menu
 * with no option left, or an option never offered all fail the step.
 */
@PlaythroughDslMarker
class PlaythroughBuilder {
    internal val steps = mutableListOf<PlaythroughStep>()

    fun give(obj: String, count: Int = 1) {
        steps += PlaythroughStep.Give(obj, count)
    }

    /** "Talk-to" [npc]: spawned at [at] (its world spawn), or next to the player if null. */
    fun talk(npc: String, options: List<String> = emptyList(), at: CoordGrid? = null) {
        npcOp(npc, "Talk-to", options, at, expectDialogue = true)
    }

    fun npcOp(
        npc: String,
        op: String,
        options: List<String> = emptyList(),
        at: CoordGrid? = null,
        expectDialogue: Boolean = true,
    ) {
        steps += PlaythroughStep.NpcOp(npc, op, at, options, expectDialogue)
    }

    fun pickUp(obj: String, near: CoordGrid, radius: Int = 10) {
        steps += PlaythroughStep.PickUp(obj, near, radius)
    }

    fun locOp(
        loc: String,
        op: String,
        near: CoordGrid,
        options: List<String> = emptyList(),
        radius: Int = DEFAULT_LOC_RADIUS,
        expectDialogue: Boolean = false,
    ) {
        steps += PlaythroughStep.LocOp(loc, op, near, radius, options, expectDialogue)
    }

    fun useOnNpc(
        obj: String,
        npc: String,
        options: List<String> = emptyList(),
        at: CoordGrid? = null,
        expectDialogue: Boolean = true,
    ) {
        steps += PlaythroughStep.UseOnNpc(obj, npc, at, options, expectDialogue)
    }

    fun useOnLoc(
        obj: String,
        loc: String,
        near: CoordGrid,
        options: List<String> = emptyList(),
        radius: Int = DEFAULT_LOC_RADIUS,
        expectDialogue: Boolean = false,
    ) {
        steps += PlaythroughStep.UseOnLoc(obj, loc, near, radius, options, expectDialogue)
    }

    fun useOnHeld(
        obj: String,
        target: String,
        options: List<String> = emptyList(),
        expectDialogue: Boolean = false,
    ) {
        steps += PlaythroughStep.UseOnHeld(obj, target, options, expectDialogue)
    }

    fun heldOp(
        obj: String,
        op: String,
        options: List<String> = emptyList(),
        expectDialogue: Boolean = false,
        settle: Boolean = true,
    ) {
        steps += PlaythroughStep.HeldOp(obj, op, options, expectDialogue, settle)
    }

    /** Equips [obj] through its real inventory op (Wear / Wield / Equip). */
    fun wear(obj: String) {
        heldOp(obj, "Wear|Wield|Equip")
    }

    /**
     * "Talk-to" [npc], answer [closeAfter] pages, then close the dialogue mid-chat (the
     * interruption case: a re-talk afterwards must lose no items and not stall).
     */
    fun talkAndClose(
        npc: String,
        closeAfter: Int,
        options: List<String> = emptyList(),
        at: CoordGrid? = null,
    ) {
        steps += PlaythroughStep.Interrupt(npc, "Talk-to", at, options, closeAfter)
    }

    /** Sets a varbit the quest reads but a skill writes (gathering is not under test). */
    fun setVarbit(varbit: String, value: Int) {
        steps += PlaythroughStep.SetVarbit(varbit, value)
    }

    /** Meets a level requirement: sets [stat] (a stat sym name, e.g. "smithing") to [level]. */
    fun setLevel(stat: String, level: Int) {
        steps += PlaythroughStep.SetLevel(stat, level)
    }

    /** Skips a random roll by setting the quest state (comment which roll). */
    fun forceState(state: Int) {
        steps += PlaythroughStep.ForceState(state)
    }

    fun kill(npc: String, at: CoordGrid? = null) {
        steps += PlaythroughStep.Kill(npc, at)
    }

    fun pauseButton(component: String, sub: Int) {
        steps += PlaythroughStep.PauseButton(component, sub)
    }

    fun expectState(state: Int) {
        steps += PlaythroughStep.ExpectState(state)
    }

    fun expectComplete() {
        steps += PlaythroughStep.ExpectComplete
    }

    fun expectCarrying(obj: String, count: Int = 1) {
        steps += PlaythroughStep.ExpectCarrying(obj, count)
    }

    /** Asserts a quest sub-state kept in its own varbit (e.g. a tutorial or a step's flag). */
    fun expectVarbit(varbit: String, value: Int) {
        steps += PlaythroughStep.ExpectVarbit(varbit, value)
    }

    /** Asserts none of [obj] is in the inventory (a hand-in took it). */
    fun expectNotCarrying(obj: String) {
        steps += PlaythroughStep.ExpectNotCarrying(obj)
    }

    private companion object {
        const val DEFAULT_LOC_RADIUS = 8
    }
}
