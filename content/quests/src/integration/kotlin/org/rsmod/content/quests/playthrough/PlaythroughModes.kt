package org.rsmod.content.quests.playthrough

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import kotlin.reflect.KClass
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState

/**
 * Ways a [PlaythroughRunner] can run besides the plain playthrough. Set by [InterruptionTest] and
 * [RequirementsTest] around calls to the existing playthrough tests, so the runners stay in one
 * place (the quest test files are not copied). Tests run on one thread (`SAME_THREAD`).
 */
object PlaythroughMode {
    /**
     * Closes every dialogue an action step opens after 0, 1, 2, ... pages (as the client's close
     * button does) and re-does the step while the quest state hasn't moved, until the dialogue
     * ends on its own: DoD item 2, "close the dialogue at each hand-in".
     */
    var interrupt: Boolean = false

    /**
     * Closed-chat sweep only: items an OSRS-faithful hand-over keeps when the chat is closed right
     * after it (item name -> how many closed attempts of one step may be topped up). The runner
     * gives back what a closed attempt used, up to the allowance, so the redo can hand it over
     * again. Rows come from [SpareItem]s, each with its Wiki cite.
     */
    var spare: Map<String, Int> = emptyMap()

    /**
     * Menus: a listed option that isn't offered is skipped (the next listed one that is offered is
     * picked); if none is, the dialogue is closed. A missing dialogue or unused options don't fail.
     */
    var lenientOptions: Boolean = false

    /** A failing action step is logged and skipped (Expect* steps still fail). */
    var swallowFailures: Boolean = false

    /** Collect-all regardless of PLAYTHROUGH_COLLECT_ALL (SpecPlayer always collects). */
    var forceCollectAll: Boolean = false

    /** [PlaythroughStep.Snapshot] results: label -> ("xp:<stat>" | "obj:<obj>") -> value. */
    val snapshots: HashMap<String, Map<String, Double>> = HashMap()

    /** When set, [runPlaythrough] / [PlaythroughRunner.run] only record the playthrough. */
    var capture: MutableList<Playthrough>? = null

    /** Inventory + worn obj counts (obj id -> count) at the end of the last run. */
    var finalItems: Map<Int, Int>? = null

    /** Game messages the last run saw on its ticks, with how often (Ds2WreckPlaythroughTest counts on it). */
    val messageCounts: HashMap<String, Int> = HashMap()

    /** The step log lines of the last run (println isn't shown for passing tests). */
    val lines: ArrayList<String> = ArrayList()

    /**
     * Strict mode (README "Strict mode"): no teleports (the player walks to every step with the
     * engine's route finder, through real doors and transports), and a gameplay-problems line
     * (REACH_REFUSED, NOTHING, NOOP, UNHANDLED, SCRIPT_ERROR) or a dialogue ending without its
     * step's expected state fails the step. Report-only: [StrictQuestReportTest].
     */
    var strict: Boolean = false

    /** Strict mode: game ticks the last run spent walking. */
    var strictTicks: Int = 0

    /** Strict mode: transports (ladders, stairs...) the last run used. */
    var strictTransports: Int = 0

    /** Strict mode: the failing step of the last run ("step 3 Talk-to cook"), if it failed. */
    var strictFailStep: String? = null

    /**
     * Strict mode: steps the last run got through, summed over every playthrough the test ran (a
     * runner's own step number restarts per playthrough). strict_gate.py ratchets on it.
     */
    var strictStepsDone: Int = 0

    /** Strict mode: pinned random values the last run never rolled for (report only, L14). */
    var strictUnusedPins: Int = 0

    /**
     * Strict mode: random draws the last run made, per stream (step, ticker, ambient), summed over
     * its playthroughs. Two runs of one sha must match exactly (the strict determinism check).
     */
    var strictStepDraws: Int = 0
    var strictTickerDraws: Int = 0
    var strictAmbientDraws: Int = 0

    /** Strict mode: combined hash of the drawn values (step, ticker, ambient), over its playthroughs. */
    var strictDrawHash: Int = 0

    /** Strict mode: the WARN lines of the last run (quest-spawned npcs, approximate walks...). */
    val strictWarns: ArrayList<String> = ArrayList()

    /** Strict mode: which script set the last run's test world had ("all N live scripts" / FALLBACK). */
    var strictScope: String = "-"

    /** Strict mode: set once the test world was built (a later failure isn't a scope failure). */
    var strictScopeBuilt: Boolean = false

    /** Strict mode: the declared quest-only-area teleports the last run made ("from -> to: reason"). */
    val strictTeleportsUsed: ArrayList<String> = ArrayList()

    /** Test-only: the strict walker's A* node cap ([StrictWalker.MAX_NODES] unless a fixture lowers it). */
    var strictMaxNodes: Int = StrictWalker.MAX_NODES

    /**
     * false: a walk never uses a teleport the player was not given (spells and jewellery handed out on long
     * legs, declared quest-only areas), so one that arrives is a way on foot, by real ladders, doors and boats.
     */
    var walkTeleports: Boolean = true

    fun reset() {
        strictMaxNodes = StrictWalker.MAX_NODES
        walkTeleports = true
        interrupt = false
        spare = emptyMap()
        lenientOptions = false
        swallowFailures = false
        capture = null
        finalItems = null
        messageCounts.clear()
        lines.clear()
        strict = false
        strictTicks = 0
        strictTransports = 0
        strictFailStep = null
        strictStepsDone = 0
        strictUnusedPins = 0
        strictStepDraws = 0
        strictTickerDraws = 0
        strictAmbientDraws = 0
        strictDrawHash = 0
        strictWarns.clear()
        strictTeleportsUsed.clear()
        strictScope = "-"
        strictScopeBuilt = false
    }
}

/** The enabled (not `@Disabled`) `@Test` methods of a playthrough test class, in source order. */
internal fun enabledPlaythroughTests(type: KClass<*>): List<Method> =
    playthroughTests(type).filter { !it.isAnnotationPresent(Disabled::class.java) }

/** Every `@Test fun GameTestState.x()` of a playthrough test class (disabled ones too). */
internal fun playthroughTests(type: KClass<*>): List<Method> =
    type.java.declaredMethods
        .filter { it.isAnnotationPresent(Test::class.java) }
        .filter { it.parameterTypes.singleOrNull() == GameTestState::class.java }
        .sortedBy { it.name }

/**
 * Calls a playthrough test method (`fun GameTestState.x()`) on a fresh instance of its class, with the
 * class's own no-argument `@BeforeEach` methods first and its `@AfterEach` ones after, as JUnit runs it.
 * [beforeTeardown] runs between the two, pass or fail, so a caller can read [PlaythroughMode] before an
 * `@AfterEach` resets it.
 */
internal fun GameTestState.invokePlaythroughTest(method: Method, beforeTeardown: () -> Unit = {}) {
    val instance = method.declaringClass.getDeclaredConstructor().newInstance()
    fun hooks(annotation: Class<out Annotation>): List<Method> =
        method.declaringClass.declaredMethods
            .filter { it.isAnnotationPresent(annotation) && it.parameterCount == 0 }
            .sortedBy { it.name }
    fun call(target: Method, vararg args: Any) {
        target.isAccessible = true
        try {
            target.invoke(instance, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
    }
    try {
        for (before in hooks(BeforeEach::class.java)) call(before)
        call(method, this)
    } finally {
        try {
            beforeTeardown()
        } finally {
            for (after in hooks(AfterEach::class.java)) call(after)
        }
    }
}

/** The playthroughs a test method would run, without running them. */
internal fun GameTestState.capturePlaythroughs(method: Method): List<Playthrough> {
    val captured = ArrayList<Playthrough>()
    PlaythroughMode.reset()
    PlaythroughMode.capture = captured
    try {
        invokePlaythroughTest(method)
    } finally {
        PlaythroughMode.reset()
    }
    return captured
}

/** Finds the `@Test` method named [name] (its backticked Kotlin name) on [type]. */
internal fun playthroughTest(type: KClass<*>, name: String): Method =
    playthroughTests(type).firstOrNull { it.name == name }
        ?: error("${type.simpleName} has no @Test `$name`; has ${playthroughTests(type).map { it.name }}")
