package org.rsmod.content.quests.playthrough

import java.lang.AssertionError
import kotlin.math.abs
import kotlin.reflect.KClass
import net.rsprot.protocol.game.incoming.buttons.If1Button
import net.rsprot.protocol.game.incoming.buttons.If3Button
import net.rsprot.protocol.game.incoming.buttons.IfSubOp
import net.rsprot.protocol.game.incoming.objs.OpObjT
import net.rsprot.protocol.game.incoming.resumed.ResumePCountDialog
import net.rsprot.protocol.game.incoming.resumed.ResumePauseButton
import net.rsprot.protocol.game.outgoing.interfaces.IfSetNpcHead
import net.rsprot.protocol.game.outgoing.interfaces.IfSetText
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import net.rsprot.protocol.game.outgoing.misc.player.RunClientScript
import net.rsprot.protocol.util.CombinedId
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.content
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.inv.HeldOpScript
import org.rsmod.api.inv.HeldUOpScript
import org.rsmod.api.inv.LocUOpScript
import org.rsmod.api.inv.NpcUOpScript
import org.rsmod.api.inv.PlayerUOpScript
import org.rsmod.api.player.events.interact.LocUDefaultEvents
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.events.interact.NpcUDefaultEvents
import org.rsmod.api.player.events.interact.NpcUEvents
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.stat.statBase
import org.rsmod.api.player.stopInvTransmit
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.player.ui.ifSetEvents
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.registry.loc.LocRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.generic.locs.doors.DoorFallback
import org.rsmod.content.generic.locs.doors.DoorScript
import org.rsmod.content.generic.locs.doors.DoubleDoorScript
import org.rsmod.content.generic.locs.gate.PicketGate
import org.rsmod.content.generic.locs.ladders.DungeonLadderScript
import org.rsmod.content.generic.locs.ladders.LadderFallback
import org.rsmod.content.generic.locs.ladders.LadderScript
import org.rsmod.content.generic.locs.staircase.SpiralStaircaseScript
import org.rsmod.content.generic.locs.transports.TransportFallback
import org.rsmod.content.interfaces.prayer.tab.Prayer
import org.rsmod.content.other.teleportjewellery.TeleportJewelleryScript
import org.rsmod.api.player.input.ResumePCountDialogInput
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.framework.applyCompletionVars
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.lostcity.LostCity
import org.rsmod.content.quests.piratestreasure.PiratesTreasure
import org.rsmod.content.skills.magic.utility.MagicUtilityScript
import org.rsmod.content.travel.charter.Charter
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocInfo
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.comp.UnpackedComponentType
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.interf.InterfaceType
import org.rsmod.game.type.inv.InvScope
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.varp.VarpSaveRules
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.routefinder.StepValidator
import org.rsmod.routefinder.collision.CollisionFlagMap
import org.rsmod.routefinder.flag.CollisionFlag
import org.rsmod.routefinder.loc.LocShapeConstants
import org.rsmod.routefinder.reach.ReachStrategy

/** A playthrough step failed; the message names the quest, the step and what happened. */
class PlaythroughFailure(message: String) : AssertionError(message)

/**
 * The client-input bridges every playthrough scope needs next to the quest's own scripts. A
 * wrapper that builds its own scope (a setup hook) must add these too: without them every use-on
 * step says "Nothing interesting happens" while the OpU diagnosis still reads bound=true (WotW's
 * knife on Lan in UiPlaythroughTest).
 */
internal val INV_U_BRIDGES =
    listOf(
        NpcUOpScript::class,
        LocUOpScript::class,
        PlayerUOpScript::class,
        HeldUOpScript::class,
        // Ground-item Take (pickUp steps; Nature Spirit's bowl and mirror said "Nothing
        // interesting happens" without it).
        org.rsmod.api.obj.plugin.ObjTakePlugin::class,
        // Inventory clicks (heldOp(click = true)) go through the real If3Button bridge.
        HeldOpScript::class,
        // Npc hits and deaths, as the live server has them: without NpcHitScript a queued hit
        // (kill/killSpawned, a quest's queueHit) is consumed by an unhandled hit queue, no damage,
        // no error (2026-11-30: Troll Romance, WLB, Ruff, Myreque "did not die within 50 ticks").
        org.rsmod.api.hit.plugin.NpcHitScript::class,
        org.rsmod.api.death.plugin.NpcDeathScript::class,
    )

/**
 * Strict mode's door / gate / ladder / stairs / transport scripts, as the live server has them.
 * The fallbacks register global [org.rsmod.api.player.interact.OpInterceptors]; every test world
 * clears those first (GameTestScope), so none outlives its world.
 */
internal val STRICT_LOC_SCRIPTS =
    listOf(
        DoorScript::class,
        DoubleDoorScript::class,
        PicketGate::class,
        LadderScript::class,
        DungeonLadderScript::class,
        SpiralStaircaseScript::class,
        DoorFallback::class,
        LadderFallback::class,
        TransportFallback::class,
        // Teleports the strict planner uses for long legs: spells and jewellery.
        MagicUtilityScript::class,
        TeleportJewelleryScript::class,
        // Npc travel the strict planner uses (TransportGraph): Port Sarim <-> Karamja boats,
        // Entrana monks, charter ships.
        PiratesTreasure::class,
        LostCity::class,
        Charter::class,
    )

/**
 * Strict mode's extra scripts (else none; also for wrappers that build their own scope): every
 * content / api PluginScript the live server loads ([StrictScripts], minus its exclusions) plus
 * [STRICT_LOC_SCRIPTS]. [all] false: only [STRICT_LOC_SCRIPTS] (the fallback when the full set
 * can't build a test world).
 */
internal fun strictLocScripts(all: Boolean = true): List<KClass<out PluginScript>> {
    if (!PlaythroughMode.strict) return emptyList()
    return if (all) STRICT_LOC_SCRIPTS + StrictScripts.all else STRICT_LOC_SCRIPTS
}
/** The if1 button types the client sends as If1Button: 1 ok, 4 toggle, 5 select. */
private val IF1_BUTTON_TYPES = setOf(1, 4, 5)

/**
 * Quests deliberately left out of BuiltQuests.all (T-PT1). [miniquest] defs (listRow
 * "miniquest_none": Lost Lover, Spirit of Adventure) are exempt already; add a name here only for a
 * real QuestDef that is unlisted on purpose.
 */
internal val UNLISTED_QUESTS: Set<String> = setOf("Spirit of Adventure")

/** If3Button op for HeldOp1..5 (HeldOpScript.toHeldOp, inverted). */
/** How far from `at` a scripted npcKilled looks for the quest's live spawn. */
private const val KILL_LOOKUP = 12

/** Ticks a killed npc's death sequence may take before it leaves the npc list (NpcKilledEvent). */
private const val DEATH_WAIT_TICKS = 15

/** Ticks a prayer click may take to turn the prayer on (a queued toggle runs next tick). */
private const val PRAY_TICKS = 3

/** A potion's own delay (3 ticks, as the 3-tick food delay): the fight's next prayer drink waits it out. */
private const val DRINK_WAIT_TICKS = 3

/** Prayer-potion clicks in a row that change nothing before the fight step fails. */
private const val IDLE_DRINKS_MAX = 3

/** Varps that regenerate on a timer: a relog may see them rise (never fall). */
private val REGEN_VARPS = setOf("sa_energy")

/**
 * Clocks the login/tick scripts advance (the strict runner loads them): a relog's tick may see them
 * rise. Before 2026-12-10 they failed 108 of 117 strict runs at their first relog (trust pyramid #4).
 */
private val CLOCK_VARPS = setOf("map_clock", "playtime", "date_vars", "date_minutes")

/** Strict runs: login recounts quest points from quest states (a test's injected qp is replaced). */
private val DERIVED_VARPS = setOf("qp", "qp_total")

/** The qp_total varbits the login recounts (the rest of that varp, e.g. tog_countdown, is not derived). */
private val DERIVED_QP_TOTAL_VARBITS = listOf("qp_max", "quests_completed_count", "quests_total_count")

/**
 * Varps the login recounts from the player's own state (the collection log), so the strict warm-up
 * ([warmUpRelog]) does not treat them as setup state. Add a varp here only with evidence.
 */
private fun isCounterVarp(name: String): Boolean = name in COLLECTION_COUNT_VARPS

/** The 13 varps CollectionLogScript.syncCounts writes (collection_count_unsynced is not one). */
private val COLLECTION_COUNT_VARPS =
    setOf("collection_count", "collection_count_highscores", "collection_count_max") +
        listOf("bosses", "raids", "clues", "minigames", "other").flatMap { listOf("collection_count_$it", "collection_count_${it}_max") }


private val HELD_BUTTON_OPS =
    listOf(IfButtonOp.Op2, IfButtonOp.Op3, IfButtonOp.Op4, IfButtonOp.Op6, IfButtonOp.Op7)

/**
 * Plays [playthrough]. [setup] runs on the test scope before the first step, e.g. to queue
 * `random` values that steer a quest's rolls (the scope's VariableGameRandom hands them out in
 * order, then falls back to its seeded default).
 */
fun GameTestState.runPlaythrough(playthrough: Playthrough, setup: GameTestScope.() -> Unit = {}) {
    PlaythroughMode.capture?.let {
        it += playthrough
        return
    }
    resetQuestTalk()
    val mapLocs = realMapLocs()
    val realCollision = realCollision()
    // The client sends use-item-on-npc/loc/player/item as an inv_items "T" op; these bridges
    // turn it into the OpU events quests bind (without them every OpU step reads bound=false).
    fun play(extra: List<KClass<out PluginScript>>, child: com.google.inject.AbstractModule?) {
        // A queued npc event nothing handles fails the playthrough (live only logs it): the
        // kill-after-relog class (no NpcHitScript loaded, hits silently dropped).
        org.rsmod.api.game.process.npc.UnhandledNpcQueues.strict = true
        val scripts = (playthrough.scripts + INV_U_BRIDGES + extra).toSet().toTypedArray()
        runInjectedGameTest(PlaythroughDeps::class, child, *scripts) { deps ->
            PlaythroughMode.strictScopeBuilt = true
            PlaythroughTypes.varBits = deps.varBitTypes
            PlaythroughTypes.varps = deps.varpTypes
            PlaythroughTypes.deps = deps
            setup()
            try {
                PlaythroughRunner(this, deps, mapLocs, playthrough, realCollision).run()
            } finally {
                org.rsmod.api.game.process.npc.UnhandledNpcQueues.strict = false
                characterDatabase.close()
            }
        }
    }
    if (!PlaythroughMode.strict) {
        // Magic scripts read MagicSpellRegistry, which only MagicSpellModule's provider fills.
        // (Also quest scripts that inject the registry themselves, e.g. Enakhra's ElTemple casts.)
        val magic =
            playthrough.scripts.any { script ->
                script.qualifiedName.orEmpty().startsWith("org.rsmod.content.skills.magic.") ||
                    script.java.constructors.any { c -> c.parameterTypes.any { it.name == "org.rsmod.api.spells.MagicSpellRegistry" } }
            }
        if (playthrough.combat) {
            play(CombatScripts.scripts, StrictScripts.childModule(all = false, extra = CombatScripts.MODULES))
            return
        }
        play(emptyList(), if (magic) StrictScripts.childModule(all = false) else null)
        return
    }
    // One probe pass first: scripts that can't be injected / started in a test world are listed
    // and left out (StrictScripts.probeFailures).
    StrictScripts.probe(this)
    // Strict: every script the live server loads. If that set can't build a test world (a
    // duplicate registration, a binding the test injector lacks), say why and use the hand-picked
    // set, so the quest is still reported.
    PlaythroughMode.strictScopeBuilt = false
    try {
        play(strictLocScripts(all = true), StrictScripts.childModule(all = true))
        PlaythroughMode.strictScope = "all ${StrictScripts.all.size} live scripts + ${StrictScripts.modules.size} modules"
    } catch (e: Throwable) {
        if (PlaythroughMode.strictScopeBuilt) throw e
        resetQuestTalk()
        // Guice lists its errors as "1) [Guice/...]: ..." lines: keep them, not just the header.
        val why = StrictScripts.errorText(e)
        PlaythroughMode.strictScope = "FALLBACK (all-scripts scope failed: ${e::class.simpleName}: $why)"
        println("PLAYTHROUGH ${playthrough.quest.name} strict scope: ${PlaythroughMode.strictScope}")
        play(strictLocScripts(all = false), StrictScripts.childModule(all = false))
    }
}

/** Bot mode: a dialogue menu is open and no option was queued; the caller answers it. */
internal class BotMenuPending(val labels: List<String>) : RuntimeException("menu open: $labels")

/**
 * The bot's world (tools/bot, BotSession): the same scope strict playthroughs get (every live
 * PluginScript + its child module, the real map's locs and collision), handed to [body] once.
 */
internal fun GameTestState.runBotScope(
    body: GameTestScope.(deps: PlaythroughDeps, mapLocs: LocRegistry?, realCollision: CollisionFlagMap?) -> Unit
) {
    PlaythroughMode.strict = true
    resetQuestTalk()
    val mapLocs = realMapLocs()
    val realCollision = realCollision()
    StrictScripts.probe(this)
    val scripts = (INV_U_BRIDGES + strictLocScripts(all = true)).toSet().toTypedArray()
    runInjectedGameTest(PlaythroughDeps::class, StrictScripts.childModule(all = true), *scripts) { deps ->
        PlaythroughMode.strictScopeBuilt = true
        PlaythroughTypes.varBits = deps.varBitTypes
        PlaythroughTypes.varps = deps.varpTypes
        println("BOT scope: all ${StrictScripts.all.size} live scripts + ${StrictScripts.modules.size} modules")
        body(deps, mapLocs, realCollision)
    }
}

/** Strict mode's child module for wrappers that build their own scope (else null). */
internal fun strictChildModule(): com.google.inject.AbstractModule? =
    if (PlaythroughMode.strict) StrictScripts.childModule(all = true) else null

/**
 * Executes the steps of a [Playthrough] against a [GameTestScope]:
 * - npc / loc ops are sent as client packets (`OpNpc` / `OpLoc`) on the op slot the client would
 *   show (multinpc / multiloc resolved), so the packet handler, op interceptors, route and the
 *   interaction processor all run;
 * - use-item ops enter at [org.rsmod.api.player.interact.NpcTInteractions] /
 *   [org.rsmod.api.player.interact.LocTInteractions] (the headless player has no inventory side
 *   panel for the `OpNpcT` / `OpLocT` handler's interface check), held ops through
 *   `ProtectedAccess.opHeldN` / `HeldUInteractions`, as the inventory script does;
 * - every dialogue page is continued and every menu answered with `ResumePauseButton` packets
 *   through the real [org.rsmod.api.net.rsprot.handlers.ResumePauseButtonHandler].
 */
class PlaythroughRunner(
    private val scope: GameTestScope,
    private val deps: PlaythroughDeps,
    private val mapLocs: LocRegistry?,
    private val playthrough: Playthrough,
    /** The real map's collision ([realCollision]); null: approach tiles are not checked against it. */
    private val realCollision: CollisionFlagMap? = null,
) {
    /** The quest being played: the playthrough's own, or the current [PlaythroughStep.Part]'s. */
    private var quest = playthrough.quest

    /** Every quest this playthrough plays; more than one only with [PlaythroughStep.Part]. */
    private val partQuests =
        (playthrough.steps.mapNotNull { (it as? PlaythroughStep.Part)?.quest } + playthrough.quest).distinct()
    private val player: Player
        get() = scope.player

    private val spawned = HashMap<String, Npc>()

    /** World-spawned npcs by (base type id, spawn tile): two children of one base share it. */
    private val worldSpawned = HashMap<Pair<Int, CoordGrid>, Npc>()

    /**
     * Real map locs (coords, shape) copied into the test world. One that is gone again was removed
     * by a script (an opened door), so [copyRealWalls] must not put it back.
     */
    private val copiedMapLocs = HashSet<Pair<CoordGrid, Int>>()

    /**
     * The last step a player could do again ([redoable]): what restarts a chain when the step
     * just done can't be (Legends' heroes: killing San Tojalon raises Irvig, a relog clears him,
     * and the player uses the totem again).
     */
    /** Recent [redoable] steps, newest last (a mid-relog redo falls back to them). */
    private val recentRedoables = ArrayDeque<PlaythroughStep>()

    /** The last plain door an "Open" left shut (evidence for a later "can't reach"). */
    private var shutDoor: String? = null

    private var stepIndex = 0

    /**
     * Collect-all (PLAYTHROUGH_COLLECT_ALL=1; default in focused-integ.yml): a failed expect step
     * (state, items, varbits, ...) is logged and the run carries on, ending with every failing step.
     * Action, movement and teleport steps still stop the run: later steps would start from the wrong
     * place. One CI round then shows all the expect reds instead of one per round (DttD 12-09).
     */
    private val collectAll: Boolean = System.getenv("PLAYTHROUGH_COLLECT_ALL") == "1" || PlaythroughMode.forceCollectAll
    private val collected = mutableListOf<String>()

    private fun isExpectStep(step: PlaythroughStep): Boolean = step::class.simpleName.orEmpty().startsWith("Expect")
    private var currentStep: PlaythroughStep? = null

    // Playthrough trace (Ryan 2026-12-09): each step's start snapshot and the op it sent, printed
    // by [fail] only when the step fails (see [PlaythroughTrace]).
    private var traceTile: CoordGrid? = null
    private var traceState: Int = 0
    private var traceInv: Map<String, Int> = emptyMap()
    private var traceOp: (() -> String)? = null
    private var traceKill: String? = null
    private var traceOffered: List<String>? = null

    /** Strict mode ([PlaythroughMode.strict]): walk everywhere, fail on gameplay problems. */
    private val strict = PlaythroughMode.strict

    /** Whether a [drive] of the current step showed a dialogue page (strict state-change check). */
    private var driveSawDialogue = false

    private val walker: StrictWalker? =
        if (strict && mapLocs != null && realCollision != null) {
            StrictWalker(
                scope, deps, mapLocs, realCollision,
                log = { log("step $stepIndex strict", it) },
                fail = { fail(it) },
                useLoc = { loc, slot, prefer -> strictUseLoc(loc, slot, prefer) },
                useNpc = { edge -> strictUseNpc(edge) },
                teleportAreas = playthrough.strictTeleports,
                useTeleport = { edge -> strictTeleport(edge) },
                lastMessages = { driveMessages.toList() },
            )
        } else {
            null
        }

    /** The quest state when the last action step began (for "state unchanged" failures). */
    private var lastActionState: Int? = null

    /** What each interruption did, for failure messages (interrupt mode). */
    private val closes = ArrayList<String>()

    /** Interrupt mode: close the step's dialogue once this many pages are answered. */
    private var softCloseAfter: Int? = null

    /** Whether the last [drive] closed the dialogue at [softCloseAfter]. */
    private var softClosed = false

    /** A step done again after an interruption: menus may differ (see [PlaythroughMode]). */
    private var lenientRedo = false

    /** Quest temp npcs an automatic mid-sequence relog already covered (one relog per npc). */
    private val midRelogged = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Npc, Boolean>())

    /** Mid-sequence relogs done (declared [PlaythroughStep.RelogHere] + automatic). */
    private var midRelogs = 0

    /** This step's state, when [autoRelog] handed its relog to [autoMidRelog]; cleared after the step. */
    private var handedOver: Int? = null

    /**
     * A state whose only relog was handed to [autoMidRelog] and put off for combat (rsmod-backlog#1394), with the
     * npcs then alive. [settleOwedRelog] pays it once a logout is allowed; one still owed is printed (OWED-RELOG).
     */
    private data class OwedRelog(val state: Int, val npcs: String)

    private var owedRelog: OwedRelog? = null

    fun run() {
        try {
            runSteps()
        } finally {
            if (strict) {
                PlaythroughMode.strictStepDraws += scope.random.stepDraws
                PlaythroughMode.strictTickerDraws += scope.random.tickerDraws
                PlaythroughMode.strictAmbientDraws += scope.random.ambientDraws
                PlaythroughMode.strictDrawHash =
                    ((PlaythroughMode.strictDrawHash * 31 + scope.random.stepHash) * 31 + scope.random.tickerHash) * 31 +
                        scope.random.ambientHash
            }
        }
    }

    /* Bot hooks (BotSession, tools/bot): one step at a time, menus left open for the caller. */

    /** Bot mode: a menu with no queued option throws [BotMenuPending] instead of failing. */
    internal var botMode = false

    internal val botHeard: List<String>
        get() = heard.toList()

    internal val botMessages: List<String>
        get() = driveMessages.toList()

    internal val botWalker: StrictWalker?
        get() = walker

    internal fun botPrepare() {
        if (player.observerUUID == null) player.observerUUID = OBSERVER_UUID
        tick()
    }

    /** Runs [step] through the normal dispatch; returns null, or the failure text. */
    internal fun botStep(step: PlaythroughStep): String? {
        stepIndex++
        currentStep = step
        return try {
            execute(step)
            null
        } catch (e: PlaythroughFailure) {
            e.message ?: e.toString()
        }
    }

    /** Answers the open menu ([labels]) with [label], then drives the dialogue on. */
    internal fun botAnswer(labels: List<String>, label: String): String? =
        try {
            currentStep = null
            drive(listOf(label), expectDialogue = false, initialLabels = labels) { "bot answer \"$label\"" }
            null
        } catch (e: PlaythroughFailure) {
            e.message ?: e.toString()
        }

    /** Strict walk (real route, doors, transports) to exactly [dest]; null or why it stopped. */
    internal fun botWalk(dest: CoordGrid): String? =
        try {
            currentStep = null
            strictWalk(StrictGoal(dest, exact = true))
            null
        } catch (e: PlaythroughFailure) {
            e.message ?: e.toString()
        }

    internal fun botDescribe(npc: Npc): String = describe(npc)

    internal fun botOpenDialogue(): String? = openDialogue()?.name

    internal fun botIdle(): Boolean = isIdle()

    internal fun botState(): Int = state()

    private fun runSteps() {
        PlaythroughMode.capture?.let {
            it += playthrough
            return
        }
        qhSplitVars = readQhSplitVars()
        with(scope) {
            player.clearAllInvs()
            // A real login sets this; player-owned ground objs need it (Recruitment Drive,
            // Tourist Trap: "`observerUUID` not set").
            if (player.observerUUID == null) player.observerUUID = TEST_OBSERVER
            player.teleport(STAGING)
        }
        // A logged-in player always has one (account load); npc death drops are owned by it.
        if (player.observerUUID == null) player.observerUUID = OBSERVER_UUID
        tick()
        if (strict) {
            // L14: pinned values reach only the step's own rolls (not world tickers), range-checked.
            scope.random.isolatePins = true
            strictStart()
        }
        log("start", "state ${state()}")
        // Strict warm-up (L01): after the leading setup steps, before the first other step.
        val warmUpAt = if (strict) playthrough.steps.indexOfFirst { !isSetupStep(it) }.let { if (it < 0) playthrough.steps.size else it } else -1
        setupPrefixEnd = if (WARM_UP && warmUpAt < playthrough.steps.size) warmUpAt else -1
        for ((index, step) in playthrough.steps.withIndex()) {
            if (index == warmUpAt) warmUpRelog(index)
            stepIndex = index + 1
            currentStep = step
            if (step is PlaythroughStep.Part) {
                execute(step)
                if (strict) PlaythroughMode.strictStepsDone++
                continue
            }
            // A closed chat excuses a "heard" line only for the expectations right after that step.
            if (step.isAction()) stepClosed = false
            val before = state()
            val beforeTile = player.coords
            slotsBeforeStep = deps.npcList.mapTo(HashSet()) { it }
            inStep.startStep(before)
            runCatching { recordVisible() }.onFailure { println("TEXTSHOT-ERROR\t${quest.name}\tvisible: $it") }
            traceTile = beforeTile
            traceState = before
            traceInv = invCounts()
            traceOp = null
            traceKill = null
            traceOffered = null
            val splitBefore = qhSplitVars.map { it.second() }
            val othersBefore = partQuests.filter { it != quest }.map { it to player.questState(it) }
            if (strict) {
                StrictProblems.lines.clear()
                StrictProblems.clearDedupe()
                driveSawDialogue = false
            }
            when {
                strict && step is PlaythroughStep.WalkTalk ->
                    log("step $stepIndex", "skipped in strict mode (a dialogue walk, not a playthrough step)")
                PlaythroughMode.interrupt && interruptible(step) ->
                    interruptStep(step, expectsAfter(index))
                PlaythroughMode.swallowFailures && step.isAction() -> tolerant(step)
                collectAll && isExpectStep(step) ->
                    try {
                        execute(step)
                    } catch (e: PlaythroughFailure) {
                        collected += e.message.orEmpty()
                        log("step $stepIndex COLLECTED", e.message.orEmpty())
                    }
                else -> execute(step)
            }
            if (strict) {
                strictChecks(step, index)
                PlaythroughMode.strictStepsDone++
            }
            val after = state()
            log("step $stepIndex ${step.desc}", "state $before -> $after")
            if (after != before) qhTrace(step, before, after, beforeTile)
            for ((i, split) in qhSplitVars.withIndex()) {
                val now = split.second()
                if (now != splitBefore[i]) qhTrace(step, splitBefore[i], now, beforeTile, "${quest.name}@${split.first}")
            }
            // A step of one part can move another's state: two may share a var (RFD's first and last).
            for ((other, otherBefore) in othersBefore) {
                val now = player.questState(other)
                if (now != otherBefore && otherBefore < other.complete) qhTrace(step, otherBefore, now, beforeTile, other.name)
            }
            // Not after a forced state: it skips the quest's own derived vars (Cold War's login
            // sync re-derives peng_var bits a real state change would already have set).
            if (after != before && step !is PlaythroughStep.Relog && step !is PlaythroughStep.ForceState) {
                autoRelog(after, step)
            }
            // Not after a dialogue walk / probe: they visit every branch, not a player's sequence.
            if (midRelogs(step)) autoMidRelog(step)
            handedOver = null
            settleOwedRelog()
            if (redoable(step)) {
                recentRedoables.addLast(step)
                if (recentRedoables.size > RECENT_REDOABLES) recentRedoables.removeFirst()
            }
        }
        PlaythroughMode.finalItems = items()
        if (strict) noteUnusedPins("at the end of the run")
        reportStageJudged()
        recordStrict()
        owedRelog?.let { dropOwedRelog(it, "the run ended") }
        log("done", "state ${state()} (complete=${player.isQuestComplete(quest)}; mid-sequence relogs: $midRelogs)")
        if (collected.isNotEmpty()) {
            throw PlaythroughFailure(
                "PLAYTHROUGH ${quest.name}: ${collected.size} failing expect step(s) (collect-all):\n" +
                    collected.joinToString("\n") { "  - $it" }
            )
        }
    }

    /* Quest Helper sync trace (tools/quest-check/qh_semantic.py reads it from the JUnit XML) */

    /**
     * One `QH-TRACE` stdout line per state change: quest, before, after, the step's kind and
     * targets (npc/loc/obj names: Quest Helper's gameval names, lowercased), the player's tile, and
     * the journal's current text after the change ([QuestJournalText.currentText]), then the player's
     * tile before the step (travel steps: the checker compares it instead of the arrival tile). The
     * checker matches each `before -> after` to Quest Helper's `steps.put(before, ...)` targets (the
     * meaning check). [questField] `Quest Name@var` marks a change of one of [qhSplitVars].
     */
    private fun qhTrace(
        step: PlaythroughStep,
        before: Int,
        after: Int,
        beforeTile: CoordGrid,
        questField: String = quest.name,
    ) {
        // A forced state is still a stage the journal renders: traced (kind ForceState) for the journal check
        // only; qh_semantic skips it for meaning/coords.
        if (step is PlaythroughStep.Relog || step is PlaythroughStep.RelogHere) return
        val targets =
            when (step) {
                is PlaythroughStep.NpcOp -> step.npc
                is PlaythroughStep.NpcOpFrom -> step.npc
                is PlaythroughStep.LocOp -> step.loc
                is PlaythroughStep.LocOpUntil -> step.loc
                is PlaythroughStep.LocOpUntilAt -> step.loc
                is PlaythroughStep.LocOpFor -> step.loc
                is PlaythroughStep.UseOnLoc -> "${step.obj}>${step.loc}"
                is PlaythroughStep.UseOnEachLoc -> "${step.obj}>${step.loc}"
                is PlaythroughStep.UseOnNpc -> "${step.obj}>${step.npc}"
                is PlaythroughStep.UseOnHeld -> "${step.obj}>${step.target}"
                is PlaythroughStep.HeldOp -> step.obj
                is PlaythroughStep.HeldSubOp -> step.obj
                is PlaythroughStep.PickUp -> step.obj
                is PlaythroughStep.Kill -> step.npc
                is PlaythroughStep.KillForDrop -> "${step.npc}>${step.obj}"
                is PlaythroughStep.KillSpawned -> step.npc
                is PlaythroughStep.HitSpawned -> step.npc
                is PlaythroughStep.NpcKilled -> step.npc
                else -> ""
            }
        val journal =
            if (questField != quest.name) {
                "" // the journal follows the quest-list var: checked on the main line only
            } else {
                runCatching { QuestJournalText.currentText(player, quest.listRow) }.getOrDefault("")
            }
        val c = player.coords
        val b = beforeTile
        val kind = step::class.simpleName.orEmpty()
        println(
            listOf(
                    "QH-TRACE", questField, before, after, kind, targets, "${c.x},${c.z},${c.level}", journal,
                    "${b.x},${b.z},${b.level}",
                )
                .joinToString("\t") { it.toString().replace('\t', ' ').replace('\n', ' ') }
        )
        // Evidence only: a textshot error must never fail a playthrough that passes.
        runCatching { textshot(questField, before, after, kind, targets) }.onFailure { println("TEXTSHOT-ERROR\t${quest.name}\t$it") }
        if (questField == quest.name) {
            runCatching { stageVisibility(before, beforeTile) }.onFailure { println("TEXTSHOT-ERROR\t${quest.name}\tstage: $it") }
        }
    }

    /**
     * Event evidence (trust pyramid, 2026-12-10): what a player's client would show at this state
     * change, as text. One `TEXTSHOT` stdout line per QH-TRACE line: quest, before -> after, step,
     * tile, every npc within [TEXTSHOT_RADIUS] tiles as `name=shownForm[ops]` (INVISIBLE when the
     * resolved form only has placeholder models: the Ruff Situation dog class), ground items within
     * the radius as `name@x,z`, and the last chat lines. tools/ci/textshots.py turns them into one
     * evidence file per test class and fails a playthrough with QH-TRACE lines but no TEXTSHOT.
     */
    private fun textshot(questField: String, before: Int, after: Int, kind: String, targets: String) {
        val c = player.coords
        val npcs =
            deps.npcList
                .filter { it.coords.level == c.level && abs(it.coords.x - c.x) <= TEXTSHOT_RADIUS && abs(it.coords.z - c.z) <= TEXTSHOT_RADIUS }
                .sortedBy { abs(it.coords.x - c.x) + abs(it.coords.z - c.z) }
                .take(TEXTSHOT_MAX)
                .joinToString(" ") { npc ->
                    val shown = deps.npcInteractions.multiNpc(npc.visType, player.vars) ?: npc.visType
                    val name = npc.type.internalName ?: "${npc.type.id}"
                    if (shown.models.none { it !in PLACEHOLDER_MODELS }) "$name=INVISIBLE"
                    else "$name=${shown.internalName ?: shown.id}[${shown.op.filterNotNull().joinToString("/")}]"
                }
        val objs =
            zonesAround(c, TEXTSHOT_RADIUS)
                .flatMap { deps.objRegistry.findAll(ZoneKey.from(it)) }
                .filter { abs(it.coords.x - c.x) <= TEXTSHOT_RADIUS && abs(it.coords.z - c.z) <= TEXTSHOT_RADIUS && it.coords.level == c.level }
                .take(TEXTSHOT_MAX)
                .joinToString(" ") { "${objName(it.type)}@${it.coords.x},${it.coords.z}" }
        val chat = recentMessages.toList().takeLast(TEXTSHOT_CHAT).joinToString(" | ")
        println(
            listOf("TEXTSHOT", questField, "$before->$after", "$kind:$targets", "${c.x},${c.z},${c.level}", "npcs: $npcs", "objs: $objs", "chat: $chat")
                .joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }
        )
    }

    /**
     * Stage visibility (trust pyramid #1, 2026-12-10; the Ruff Situation dog class): when the player
     * advances the quest out of [value], every Quest Helper NpcStep of that value
     * (tools/quest-check/qh_steps.tsv) whose point is within [STAGE_VIS_NEAR] tiles of where they
     * stood (the test world stages npcs around the player, so far points are not judged) must have had,
     * at some point while the quest was at [value] (before a step, or when clicked: [visibleDuring]),
     * an npc within [STAGE_VIS_RADIUS] tiles of it whose resolved form a client shows (non-placeholder
     * models) with at least one op. Else one `STAGE-INVISIBLE quest value x,z,level text` line;
     * tools/ci/stage_invisible.py fails on lines not in its baseline.
     */
    private fun stageVisibility(value: Int, at: CoordGrid) {
        val steps = qhNpcSteps[qhKey(quest.name)]?.get(value) ?: return
        val seen = visibleDuring.remove(value).orEmpty()
        val spawnsHere = spawnsVisibleDuring.remove(value).orEmpty()
        val inStepHere = inStep.take(value)
        for ((x, z, level, text, targets) in steps) {
            if (level != at.level || abs(x - at.x) > STAGE_VIS_NEAR || abs(z - at.z) > STAGE_VIS_NEAR) continue
            stageJudged++
            val ok = seen.any { it.level == level && abs(it.x - x) <= STAGE_VIS_RADIUS && abs(it.z - z) <= STAGE_VIS_RADIUS }
            if (ok) continue
            // The step's own spawn, seen alive >= 2 ticks: only as QH's npc (id), never by tile alone.
            if (inStep.matches(inStepHere, x, z, level, STAGE_VIS_RADIUS, qhTargetIds(targets))) {
                println("STAGE-INSTEP\t${quest.name}\t$value\t$x,$z,$level")
                continue
            }
            // A world spawn (npcs*.toml) the test world never staged still counts when its form at
            // this value's vars is visible with an op (recorded in [recordVisible]); evidence names it.
            val spawn =
                spawnsHere
                    .filter { (k, v) ->
                        val c = k.coords
                        val d = maxOf(abs(c.x - x), abs(c.z - z))
                        // Quest Helper's own match, by npc id (no name tokens: ogre_guard2 is not
                        // ogre_guard3, a guard is not a guardian): QH's gameval names are our syms.
                        c.level == level && d <= STAGE_VIS_RADIUS && qhNpcMatch(v.baseId, v.shownId, qhTargetIds(targets))
                    }
                    .minByOrNull { (k, _) -> maxOf(abs(k.coords.x - x), abs(k.coords.z - z)) }
            if (spawn != null) {
                val c = spawn.key.coords
                val v = spawn.value
                val name = v.label
                println("STAGE-SPAWN\t${quest.name}\t$value\t$x,$z,$level\t$name@${c.x},${c.z},${c.level}\tdist=${maxOf(abs(c.x - x), abs(c.z - z))}")
            } else {
                val near =
                    worldSpawnTypes.filter { (_, c) -> c.level == level }
                        .minByOrNull { (_, c) -> maxOf(abs(c.x - x), abs(c.z - z)) }
                        ?.let { (t, c) -> "nearest=${t.internalName ?: t.id}(${t.id})@${c.x},${c.z},${c.level} d=${maxOf(abs(c.x - x), abs(c.z - z))}" }
                        ?: "nearest=none"
                println("STAGE-INVISIBLE\t${quest.name}\t$value\t$x,$z,$level\t$near\t${text.take(120)}")
            }
        }
    }

    /** Quest Helper npc-step points [stageVisibility] judged for this [quest] (STAGE-JUDGED: proof it ran). */
    private var stageJudged = 0

    private fun reportStageJudged() {
        if (qhNpcSteps[qhKey(quest.name)] != null) println("STAGE-JUDGED\t${quest.name}\t$stageJudged")
        stageJudged = 0
    }

    /** Switches [quest]; what was recorded per state value belongs to the one before. */
    private fun startPart(step: PlaythroughStep.Part) {
        reportStageJudged()
        quest = step.quest ?: playthrough.quest
        lastActionState = null
        visibleDuring.clear()
        spawnsVisibleDuring.clear()
        inStep = InStepSightings()
        qhSplitVars = readQhSplitVars()
        log("step $stepIndex", "${step.desc}, state ${state()}")
    }

    /** Tiles of npcs a client showed (form with models + an op) while the quest was at each value. */
    private val visibleDuring = HashMap<Int, MutableSet<CoordGrid>>()

    private fun seenVisible(value: Int): MutableSet<CoordGrid> = visibleDuring.getOrPut(value) { HashSet() }

    /** The npcs alive before the current step (identity), for [sampleInStep]. */
    private var slotsBeforeStep: Set<Npc> = emptySet()

    /**
     * An npc the step itself spawned (a walk-up, a cutscene, a fight's spawn) is never sampled before
     * a step, and may be gone by its end (PT 3: the Gardener spawns, attacks and dies inside the dig).
     * Sampled after every tick of a running step ([sampleInStep]); credited per [InStepSightings].
     */
    private var inStep = InStepSightings()

    /** After each tick of a running step: the step's own spawns, alive and shown, for [inStep]. */
    private fun sampleInStep() {
        if (currentStep == null || stepIndex <= 0 || qhNpcSteps[qhKey(quest.name)] == null) return
        val samples =
            deps.npcList.filter { it !in slotsBeforeStep }.map { npc ->
                val form = deps.npcInteractions.multiNpc(npc.visType, player.vars)
                val shown = form ?: npc.visType
                val visible = shown.models.any { it !in PLACEHOLDER_MODELS } && shown.op.any { it != null }
                val c = npc.coords
                InStepSightings.Sample(npc, c.x, c.z, c.level, npc.visType.id, shown.id, npc.hitpoints > 0, visible)
            }
        inStep.sample(state(), samples)
    }

    /** World spawns (toml) near the player whose form at each value's vars a client shows: tile -> "name(id)". */
    private val spawnsVisibleDuring = HashMap<Int, MutableMap<SpawnKey, SpawnSeen>>()


    /** Before each step: every npc near the player that the client shows now, for [stageVisibility]. */
    /** npc internal name (lowercase) -> id: Quest Helper's gameval names are our npc syms. */
    private val npcIdByName: Map<String, Int> by lazy {
        scope.npcTypes.types.values.mapNotNull { t -> t.internalName?.lowercase()?.let { it to t.id } }.toMap()
    }

    /** QH step targets as npc ids; a name with no npc type drops out (then nothing can match it). */
    private fun qhTargetIds(targets: Set<String>): Set<Int> = targets.mapNotNull { npcIdByName[it.lowercase()] }.toSet()

    private fun recordVisible() {
        if (qhNpcSteps[qhKey(quest.name)] == null) return
        val c = player.coords
        val set = seenVisible(state())
        deps.npcList.forEach { npc ->
            if (npc.coords.level == c.level && abs(npc.coords.x - c.x) <= STAGE_VIS_NEAR && abs(npc.coords.z - c.z) <= STAGE_VIS_NEAR) {
                val shown = deps.npcInteractions.multiNpc(npc.visType, player.vars) ?: npc.visType
                if (shown.models.any { it !in PLACEHOLDER_MODELS } && shown.op.any { it != null }) set.add(npc.coords)
            }
        }
        val spawns = spawnsVisibleDuring.getOrPut(state()) { HashMap() }
        for ((type, coords) in worldSpawnTypes) {
            if (coords.level != c.level || abs(coords.x - c.x) > STAGE_VIS_NEAR || abs(coords.z - c.z) > STAGE_VIS_NEAR) continue
            val shown = deps.npcInteractions.multiNpc(type, player.vars) ?: type
            // Models are enough for a spawn Quest Helper names (a spell target has no click op, e.g.
            // Enakhra's fountain); [stageVisibility] then needs QH's npc id ([qhNpcMatch]).
            if (shown.models.any { it !in PLACEHOLDER_MODELS }) {
                recordWorldSpawn(spawns, coords, SpawnSeen("${type.internalName ?: type.id}(${type.id})", type.id, shown.id))
            }
        }
    }

    /**
     * The vars Quest Helper keys this quest's helpers on instead of our QuestDef var
     * (tools/quest-check/qh_helper_vars.tsv, e.g. Shield of Arrav's gang varps): name + reader.
     */
    private var qhSplitVars: List<Pair<String, () -> Int>> = emptyList()

    private fun readQhSplitVars(): List<Pair<String, () -> Int>> =
        qhHelperVars.filter { it.first == quest.name }.mapNotNull { (_, v) ->
            val name = v.substringAfter(':')
            runCatching {
                if (v.startsWith("varp:")) {
                    val type = deps.varpTypes[PlaythroughNames.varp(name)] ?: return@runCatching null
                    name to { player.vars[type] }
                } else {
                    val type = deps.varBitTypes.types[PlaythroughNames.varbit(name)] ?: return@runCatching null
                    name to { player.vars[type] }
                }
            }.getOrNull()
        }

    /* Strict mode */

    private fun recordStrict() {
        val w = walker ?: return
        PlaythroughMode.strictTicks += w.ticks - recordedTicks
        PlaythroughMode.strictTransports += w.transportsUsed - recordedTransports
        recordedTicks = w.ticks
        recordedTransports = w.transportsUsed
    }

    private var recordedTicks = 0
    private var recordedTransports = 0

    /**
     * Pinned values nothing rolled for fail the run (L14 follow-up; report-only before, with a clean
     * baseline measured first). A pin the step's own roll never took means the test pins a roll the
     * quest does not make (or one a ticker used to eat): the playthrough is not testing what it says.
     */
    private fun noteUnusedPins(where: String) {
        val left =
            scope.random.pendingCount + scope.random.tickerPendingCount + scope.random.ambientPendingCount +
                if (scope.random.fillUnused) 1 else 0
        if (left == 0) return
        PlaythroughMode.strictUnusedPins += left
        log("unused pins", "$left pinned random value(s) or fill never rolled $where")
        fail("[UNUSED_PINS] $left pinned random value(s) (or a fill) were never rolled $where: pin only the rolls the step makes")
    }

    /**
     * Strict mode's start: a real tile near the quest start ([Playthrough.strictStart], else next
     * to the first step's target), the one placement strict mode makes.
     */
    private fun strictStart() {
        val w = walker ?: fail("[SETUP] strict mode needs the booted server's real map (loc registry + collision)")
        val declared = playthrough.strictStart
        val target = declared ?: firstTarget()
        if (target == null) {
            log("strict start", "no step names a place; starting at $STAGING")
            w.loadAround(STAGING, STRICT_START_RADIUS)
            return
        }
        w.loadAround(target, STRICT_START_RADIUS)
        val start = declared ?: nearestWalkable(target)
        with(scope) { player.teleport(start) }
        tick()
        val why = if (declared != null) "declared strictStart" else "next to the first step's target $target"
        log("strict start", "$why: ${player.coords}")
    }

    /**
     * Strict mode, before step 1 (runner limit L01, strict triage 12-11): relog until a login
     * changes nothing (at most [WARM_UP_RELOGS]), so the login scripts' catch-up for the test's
     * setup (prerequisite quests marked complete without their rewards: lamps, XP, music
     * backfill, collection counts, derived quest bits) fires before any relog is diffed. Without
     * it the first state-change relog read that catch-up as "lost on relog" (21 strict rows).
     *
     * Only gains are absorbed. Anything the setup held that is gone after the warm-up (a varp
     * whose bits were cleared and value fell, an item, a stat's base level or XP, a string varp)
     * still fails as "lost on relog". Every later relog is diffed exactly as before.
     */
    private fun warmUpRelog(after: Int) {
        if (!AUTO_RELOG || quest.name in autoRelogBaseline || !WARM_UP) return
        val label = "strict warm-up after step $after"
        closeIdleModal()
        if (!isIdle() || player.ui.modals.isNotEmpty()) {
            log(label, "skipped (player busy)")
            return
        }
        val at = player.coords
        val setup = snapshot(player)
        val stateBefore = state()
        val splitBefore = qhSplitVars.map { it.second() }
        val logBefore = HashMap(player.collectionLog.obtained)
        var last = setup
        var relogs = 0
        // A pin set by an earlier setup step (pinRandom is in the prefix) is for a later roll: the
        // login scripts' rolls during the relog must not eat it.
        scope.random.pinsHeld = true
        warmingUp = true
        try {
            while (relogs < WARM_UP_RELOGS) {
                val loaded = scope.relog()
                if (scope.player !== loaded) fail("the scope still points at the logged-out player")
                tick()
                relogs++
                val now = snapshot(player)
                val changed = loginChanges(last, now)
                last = now
                if (changed.isEmpty()) break
                log(label, "relog $relogs: login changed ${changed.joinToString("; ")}")
            }
        } finally {
            scope.random.pinsHeld = false
            warmingUp = false
        }
        val lost = ArrayList(setupLost(setup, last))
        for ((id, count) in logBefore) {
            val now = player.collectionLog.obtained[id] ?: 0
            if (now < count) lost += "collection log obj $id $count -> $now"
        }
        // A login may not raise the quest's own progress: that would be absorbed as setup.
        if (state() != stateBefore) lost += "quest state $stateBefore -> ${state()}"
        for ((i, split) in qhSplitVars.withIndex()) {
            val now = split.second()
            if (now != splitBefore[i]) lost += "quest var ${split.first} ${splitBefore[i]} -> $now"
        }
        if (lost.isNotEmpty()) fail("lost on relog ($label, setup state): ${lost.joinToString("; ")}")
        // Login recounted qp from quest states and replaced the injected value: put it back, or a
        // quest's own qp check (Heroes' Quest: 55) would fail on the runner's account.
        lastSetQuestPoints?.let { qp ->
            val type = deps.varpTypes.types[PlaythroughNames.varp("qp")] ?: fail("no qp varp type")
            if (player.vars[type] != qp) {
                log(label, "login recounted qp ${player.vars[type]}; restored the setup's $qp")
                VarPlayerIntMapSetter.set(player, type, qp)
            }
        }
        if (player.coords != at) {
            // Teleport-allowed in strict mode too: undoes a login relocation before step 1.
            prepareZone(at)
            with(scope) { player.teleport(at) }
            tick()
        }
        log(label, "$relogs relog(s); login catch-up absorbed")
    }

    /**
     * The steps that only build the quest's starting state (closed list, 12-12): the warm-up runs
     * after this leading prefix. ForceState, Server, StandAt, held ops, TimedRun and Snapshot end it
     * (a Snapshot before the warm-up would put catch-up XP inside the reward diff).
     */
    private fun isSetupStep(step: PlaythroughStep): Boolean =
        step is PlaythroughStep.CompleteOtherQuest || step is PlaythroughStep.SetOtherQuestState ||
            step is PlaythroughStep.SetQuestPoints || step is PlaythroughStep.SetLevel ||
            step is PlaythroughStep.Give || step is PlaythroughStep.GrantIfMissing ||
            step is PlaythroughStep.SetVarp || step is PlaythroughStep.SetVarbit ||
            step is PlaythroughStep.QuestGates || step is PlaythroughStep.PinRandom ||
            step is PlaythroughStep.InterruptOnce ||
            step is PlaythroughStep.PinTickerRandom || step is PlaythroughStep.FillRandom ||
            step === PlaythroughStep.ClearPins || step is PlaythroughStep.PreloadZone ||
            step is PlaythroughStep.WorldNpc || step is PlaythroughStep.PlaceLoc

    /** What a login changed between two snapshots (perm varps, perm invs, stats, string varps). */
    private fun loginChanges(before: Snapshot, after: Snapshot): List<String> {
        val out = ArrayList<String>()
        for (varp in before.permVarps.keys + after.permVarps.keys) {
            val a = before.permVarps[varp] ?: 0
            val b = after.permVarps[varp] ?: 0
            if (a != b) out += "varp ${varpName(varp)} $a -> $b"
        }
        for (inv in before.permInvs.keys + after.permInvs.keys) {
            val a = before.permInvs[inv].orEmpty()
            val b = after.permInvs[inv].orEmpty()
            if (a != b) out += "inv $inv $a -> $b"
        }
        for ((stat, value) in before.stats) if (after.stats[stat] != value) out += "stat $stat $value -> ${after.stats[stat]}"
        if (before.strVars != after.strVars) out += "string varps ${before.strVars} -> ${after.strVars}"
        return out
    }

    /** What the setup held that is gone after the warm-up (see [warmUpRelog]): losses, never gains. */
    private fun setupLost(setup: Snapshot, after: Snapshot): List<String> {
        val out = ArrayList<String>()
        for ((varp, value) in setup.permVarps) {
            val now = after.permVarps[varp] ?: 0
            val name = varpName(varp)
            when {
                // Recounted at login from the player's own state (the collection log, 12-12 run: a test-set
                // 7 reads 0 after login): not setup state a login can lose.
                isCounterVarp(name) -> Unit
                // Login recounts quest points from quest states: a test's injected qp is replaced (the
                // same exemption relog() makes in strict mode; Heroes' Quest 55 -> 13, run 48932307122).
                name == "qp" -> Unit
                // qp_total: only the recounted varbits are exempt; any other cleared bit is a loss.
                name == "qp_total" ->
                    (value and now.inv() and derivedQpTotalMask().inv()).takeIf { it != 0 }?.let {
                        out += "varp $name $value -> $now (bits cleared: $it)"
                    }
                // Clocks and regenerating varps: the ones relog() already lets rise. A +1 can clear
                // low bits (7 -> 8), so they may rise, never fall.
                // date_vars wraps every minute (61332 -> 46 in FairytaleII, run 48933861751): no setup state.
                name == "date_vars" -> Unit
                name in CLOCK_VARPS || name in REGEN_VARPS ->
                    if (now.toUInt() < value.toUInt()) out += "varp $name $value -> $now"
                // Any other varp is a set of flags: the catch-up may set bits, never clear one (a
                // cleared low bit plus a set higher bit still rises numerically: ClientOfKourend).
                (value and now.inv()) != 0 -> out += "varp $name $value -> $now (bits cleared: ${value and now.inv()})"
            }
        }
        for ((inv, objs) in setup.permInvs) {
            val now = after.permInvs[inv].orEmpty().map { it.substringAfter(':') }.toMutableList()
            for (obj in objs.map { it.substringAfter(':') }) if (!now.remove(obj)) out += "inv $inv lost $obj"
        }
        for ((stat, value) in setup.stats) {
            val (base, _, xp) = value.split('/')
            val now = after.stats[stat]?.split('/') ?: continue
            if (now[0].toInt() < base.toInt() || now[2].toInt() < xp.toInt()) out += "stat $stat $value -> ${after.stats[stat]}"
        }
        for ((varp, value) in setup.strVars) {
            if (after.strVars[varp] != value) out += "string varp ${varpName(varp)} '$value' -> '${after.strVars[varp]}' (not persisted)"
        }
        return out
    }

    /** The first place a step needs the player (npc spawn, loc, tile), for the default start. */
    private fun firstTarget(): CoordGrid? {
        for (step in playthrough.steps) {
            val target =
                when (step) {
                    is PlaythroughStep.NpcOp -> step.from ?: npcSpawnTile(step.npc, step.at, step.scripted)
                    is PlaythroughStep.UseOnNpc -> npcSpawnTile(step.npc, step.at, step.scripted)
                    is PlaythroughStep.Interrupt -> npcSpawnTile(step.npc, step.at, step.scripted)
                    is PlaythroughStep.Kill -> npcSpawnTile(step.npc, step.at, step.scripted)
                    is PlaythroughStep.KillForDrop -> npcSpawnTile(step.npc, step.at, false)
                    is PlaythroughStep.NpcKilled -> npcSpawnTile(step.npc, step.at, step.scripted)
                    is PlaythroughStep.LocOp -> step.from ?: step.near
                    is PlaythroughStep.UseOnLoc -> step.from ?: step.near
                    is PlaythroughStep.LocOpUntil -> step.near
                    is PlaythroughStep.LocOpUntilAt -> step.from
                    is PlaythroughStep.LocOpFor -> step.near
                    is PlaythroughStep.UseOnEachLoc -> step.near
                    is PlaythroughStep.PickUp -> step.near
                    is PlaythroughStep.StandAt -> step.coords
                    else -> null
                }
            if (target != null) return target
        }
        return null
    }

    private fun npcSpawnTile(name: String, at: CoordGrid?, scripted: Boolean): CoordGrid? {
        if (scripted) return at
        val id = PlaythroughNames.npcOrNull(name) ?: return at
        val centre = at ?: player.coords
        val showing = spawnsShowing(id).filter { (_, c) -> c.level == centre.level }
        val pick =
            if (at != null) {
                showing
                    .filter { (_, c) -> c.chebyshevDistance(at) <= NPC_SPAWN_RADIUS }
                    .minByOrNull { (_, c) -> c.chebyshevDistance(at) }
            } else {
                showing.minByOrNull { (_, c) -> c.chebyshevDistance(centre) }
            }
        return pick?.second ?: at
    }

    /** The nearest tile to [target] (not on it) that is walkable in the real map. */
    /**
     * The nearest walkable tile around [target] from which the target is reached on foot without
     * a door (StrictWalker.reachesOnFoot). The first walkable ring tile used to win, even boxed in
     * by furniture (Gertrude: a 1-tile pocket between her table, chair and stool) or across a
     * locked door (Achietties: inside the Heroes' Guild). Falls back to the first walkable tile.
     */
    private fun nearestWalkable(target: CoordGrid): CoordGrid {
        val real = realCollision ?: return target
        var fallback: CoordGrid? = null
        for (r in 1..STRICT_START_RADIUS) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    if (maxOf(abs(dx), abs(dz)) != r) continue
                    val c = target.translate(dx, dz)
                    if (!real.isZoneAllocated(c.x, c.z, c.level) || !walkable(real, c)) continue
                    if (fallback == null) fallback = c
                    if (walker?.reachesOnFoot(c, target) != false) return c
                }
            }
        }
        return fallback ?: target
    }

    /**
     * After each strict step: a gameplay-problems line logged during it fails it, and so does a
     * dialogue that ended without the state the Expect* steps right after it want.
     */
    private fun strictChecks(step: PlaythroughStep, index: Int) {
        recordStrict()
        val problems = StrictProblems.lines.toList()
        val first = problems.firstOrNull()
        if (first != null) {
            val more = if (problems.size > 1) " (+${problems.size - 1} more: ${problems.drop(1).take(3)})" else ""
            fail("[${StrictProblems.kind(first)}] $first$more")
        }
        if (!driveSawDialogue || !step.isAction()) return
        // A tile check counts as the step's outcome only in the closed-chat sweep; here it fails as its own step.
        val expects = expectsAfter(index).takeWhile { it !is PlaythroughStep.ExpectNear }
        if (expects.isEmpty() || reached(expects)) return
        val missing = expects.filter { !reached(listOf(it)) }.map { it.desc }
        fail("[NO_STATE_CHANGE] the dialogue closed without $missing (state ${state()})")
    }

    private fun strictWalk(goal: StrictGoal) {
        val w = walker ?: fail("[SETUP] strict mode needs the booted server's real map")
        closeIdleModal()
        w.walkTo(goal)
        recordStrict()
    }

    /** A door / ladder / stairs op for the strict walker: the op packet, then its dialogue driven. */
    private fun strictUseLoc(loc: BoundLocInfo, slot: Int, prefer: List<String>) {
        val traced = interactionOp(slot)
        traceOp = { PlaythroughTrace.locClaim(scope.eventBus, deps.locInteractions.opTrigger(player, loc, traced), player, loc, traced) }
        val saw = driveSawDialogue
        closeIdleModal()
        scope.client.clearOutgoing()
        with(scope) {
            when (slot) {
                1 -> player.opLoc1(loc)
                2 -> player.opLoc2(loc)
                3 -> player.opLoc3(loc)
                4 -> player.opLoc4(loc)
                else -> player.opLoc5(loc)
            }
        }
        drive(emptyList(), expectDialogue = false, chooser = preferChooser(prefer)) { "strict walk: loc at ${loc.coords}" }
        driveSawDialogue = saw
    }

    /** Menus pick the first of [prefer] (in order) a label contains, else the first label. */
    private fun preferChooser(prefer: List<String>): (List<String>) -> Int = { shown ->
        // A paged menu (jewellery past 5 destinations, charters): page on with "More..." until
        // the wanted label shows (round 6's skills necklace picked page 1's Fishing Guild).
        prefer.asSequence()
            .map { want -> shown.indexOfFirst { it.contains(want, ignoreCase = true) } }
            .firstOrNull { it >= 0 }
            ?: shown.indexOfFirst { prefer.isNotEmpty() && it.startsWith("More", ignoreCase = true) }.takeIf { it >= 0 }
            ?: 0
    }

    /** The game messages the last [drive] saw (the strict walker reads a transport's refusal). */
    private var driveMessages: List<String> = emptyList()

    /** The game messages the last idle step saw (shown when a following server check fails). */
    /** The game messages of the last few steps (they only live one tick), for failure reports. */
    private val recentMessages = ArrayDeque<String>()

    /** True while [warmUpRelog] ticks: no in-step sampling (see [tick]). */
    private var warmingUp = false

    /** [scope] advance that keeps each tick's game messages in [recentMessages]. */
    private fun tick(ticks: Int = 1) {
        repeat(ticks) {
            scope.advance()
            // Evidence only: a sampling fault must never fail the playthrough itself.
            // Not while warming up: currentStep is still the last setup step, so a prefix spawn
            // would be credited to it as its own (InStepSightings).
            if (!warmingUp) runCatching { sampleInStep() }.onFailure { println("STAGE-INSTEP-ERROR\t${quest.name}\t$it") }
            for (m in scope.client.filterIsInstance<MessageGame>()) {
                PlaythroughMode.messageCounts.merge(m.message, 1, Int::plus)
                recentMessages.addLast(m.message)
                if (recentMessages.size > RECENT_MESSAGES) recentMessages.removeFirst()
            }
        }
    }

    /**
     * A teleport edge for the strict walker, through the real input: a spell is the magic tab's
     * button (If3Button through the handler; runes and Magic level granted if missing, the level
     * restored after), jewellery the inventory Rub click and its destination menu (the item granted
     * if not carried, removed after). Every grant is logged as a WARN.
     */
    private fun strictTeleport(edge: TeleportEdge) {
        val saw = driveSawDialogue
        closeIdleModal()
        val before = items()
        val obj = edge.obj
        if (obj != null) {
            val type = objType(obj)
            if (player.inv.count(type) == 0) {
                log("step $stepIndex WARN", "granted $obj for ${edge.desc}")
                launch { invAdd(inv, type, 1) }
            }
            val (held, slot) = heldSlot(obj)
            val index = held.iop.indexOfFirst { it.equals("Rub", ignoreCase = true) }
            if (index !in 0..4) fail("[TRANSPORT_BROKEN] $obj has no Rub op (iops=${held.iop.toList()})")
            scope.client.clearOutgoing()
            val event = IfOverlayButton(player, components.inv_items, slot, held, HELD_BUTTON_OPS[index])
            if (!scope.eventBus.publish(event)) fail("[TRANSPORT_BROKEN] no inv_items button handler for Rub on $obj")
            drive(emptyList(), expectDialogue = false, chooser = preferChooser(listOfNotNull(edge.label))) { "strict walk: ${edge.desc}" }
        } else {
            val magic = deps.statTypes.types[PlaythroughNames.stat("magic")] ?: fail("no magic stat type")
            val base = player.statBase(magic)
            val current = player.stat(magic)
            if (base < edge.magic) {
                log("step $stepIndex WARN", "granted Magic ${edge.magic} (was $base) for ${edge.desc}")
                with(scope) {
                    player.setBaseLevel(magic, edge.magic)
                    player.setCurrentLevel(magic, edge.magic)
                }
            }
            for ((rune, count) in edge.runes) {
                val type = objType(rune)
                val have = player.inv.count(type)
                if (have < count) {
                    log("step $stepIndex WARN", "granted ${count - have} x $rune for ${edge.desc}")
                    launch { invAdd(inv, type, count - have) }
                }
            }
            if (!player.ui.containsOverlay(interfaces.magic_spellbook)) {
                with(scope) { player.ifOpenOverlay(interfaces.magic_spellbook, components.toplevel_target_side6) }
            }
            val packed = PlaythroughNames.component(edge.component!!)
            scope.client.clearOutgoing()
            scope.client.queue(deps.if3Button, If3Button(CombinedId(packed ushr 16, packed and 0xFFFF), -1, obj = -1, op = 1))
            drive(emptyList(), expectDialogue = false) { "strict walk: ${edge.desc}" }
            if (base < edge.magic) {
                with(scope) {
                    player.setBaseLevel(magic, base)
                    player.setCurrentLevel(magic, current)
                }
            }
        }
        // Take back what was granted and is left over (the used jewellery, spare runes).
        val after = items()
        for ((id, count) in after) {
            val extra = count - (before[id] ?: 0)
            val type = scope.objTypes.types[id] ?: continue
            if (extra > 0 && player.inv.count(type) >= extra) launch { invDel(inv, type, extra) }
        }
        driveSawDialogue = saw
    }

    /**
     * An npc travel edge for the strict walker: the world-spawned npc's real op (the fare topped up
     * first, logged), then its menus. A missing op or npc fails as the plain runner would.
     */
    private fun strictUseNpc(edge: TransportEdge.Npc) {
        val saw = driveSawDialogue
        if (edge.fare > 0) {
            val coins = objType("coins")
            val held = player.inv.count(coins)
            if (held < edge.fare) {
                log("step $stepIndex WARN", "gave ${edge.fare - held} coins for the fare (${edge.desc})")
                closeIdleModal()
                launch { invAdd(inv, coins, edge.fare - held) }
            }
        }
        val npc = spawnFor(edge.npc, edge.origin, scripted = false, lenient = true)
        clickNpc(npc, edge.op)
        drive(emptyList(), expectDialogue = false, chooser = preferChooser(edge.prefer)) { "strict walk: ${edge.desc}" }
        driveSawDialogue = saw
    }

    /** Strict mode: [coords]'s zones hold the real map before anything is spawned / placed there. */
    /** Finds the nearest real [step].loc around the player, then runs the normal loc op / use step on it. */
    private fun locNearPlayer(step: PlaythroughStep.LocNearPlayer) {
        val here = player.coords
        val found =
            allLocsFor(step.loc, here, step.radius).firstOrNull()
                ?: fail("${step.loc} is not within ${step.radius} tiles of the player at $here: give the spec interact a tile")
        log("step $stepIndex SPECLOCATE", "${step.loc} at ${found.coords}")
        val b = PlaythroughBuilder()
        val dialogue = step.options.isNotEmpty()
        if (step.use != null) {
            b.useOnLoc(step.use, step.loc, near = found.coords, radius = 1, options = step.options, expectDialogue = dialogue)
        } else {
            b.locOp(step.loc, step.op!!, near = found.coords, radius = 1, options = step.options, expectDialogue = dialogue)
        }
        for (s in b.steps) execute(s)
    }

    /** Buy-1 clicks on the open shop's [step].obj slot; closes the shop after. */
    private fun buyFromShop(step: PlaythroughStep.BuyFromShop) {
        val type = objType(step.obj)
        val before = player.inv.count(type)
        repeat(step.count) {
            val shop = player.openedShop ?: fail("buy ${step.obj}: no shop is open (did Trade open one?)")
            val slot = shop.inv.indexOfFirst { it?.id == type.id }
            if (slot == -1) fail("buy ${step.obj}: not in the shop's stock")
            ifButton(PlaythroughStep.IfButton("shopmain:items", sub = slot + 1, op = 2, obj = step.obj))
        }
        val got = player.inv.count(type) - before
        if (got < step.count) fail("buy ${step.obj}: bought $got of ${step.count} (coins/stock/inv space?)")
        log("step $stepIndex SPECBUY", "${step.obj} x$got")
        if (player.ui.modals.isNotEmpty()) with(scope) { player.ifClose() }
    }

    /** Copies the real locs (strict: + collision, via the walker) of the zones around step.at. */
    private fun preloadZone(step: PlaythroughStep.PreloadZone) {
        val w = walker
        if (w != null) {
            w.loadAround(step.at, step.radius)
            log("step $stepIndex", "${step.desc}: loaded (strict walker)")
            return
        }
        val locs = mapLocs ?: fail("[SETUP] preloadZone needs the booted server's real map (loc registry)")
        var placed = 0
        val r = step.radius
        val lvl = step.at.level
        for (zx in ((step.at.x - r) shr 3)..((step.at.x + r) shr 3)) {
            for (zz in ((step.at.z - r) shr 3)..((step.at.z + r) shr 3)) {
                val base = CoordGrid(zx shl 3, zz shl 3, lvl)
                val key = ZoneKey.fromAbsolute(base.x, base.z, lvl)
                val present = scope.findLocs(base).map { it.coords to it.layer }.toHashSet()
                for (loc in locs.findAll(key)) {
                    if (!present.add(loc.coords to loc.layer)) continue
                    val type = scope.locTypes.types[loc.id] ?: continue
                    scope.placeMapLoc(loc.coords, type, loc.shape, loc.angle)
                    placed++
                }
            }
        }
        log("step $stepIndex", "${step.desc}: placed $placed locs")
    }

    private fun prepareZone(coords: CoordGrid) {
        walker?.loadAround(coords, STRICT_ZONE_RADIUS)
        scope.allocZoneCollision(coords)
    }

    /**
     * Quest DoD #2 for every playthrough: after each step that changes the quest state, save and
     * reload the player (the real [relog] step) so the rest of the run proves the stage survives
     * a logout. Skipped while the player is busy (a cutscene or modal mid-step) and for quests in
     * [AUTO_RELOG_BASELINE] (known failures; that file only shrinks). Off with
     * PLAYTHROUGH_AUTO_RELOG=0.
     */
    /** The steps [autoMidRelog] runs after (shared with [autoRelog]'s deferral). */
    private fun midRelogs(step: PlaythroughStep): Boolean =
        step !is PlaythroughStep.Relog && step !is PlaythroughStep.RelogHere &&
            step !is PlaythroughStep.WalkTalk && step !is PlaythroughStep.Probe && step.isAction()

    /** Inside [PlaythroughStep.TimedRun] (its reason), no auto-relogs. */
    private var timedRun: String? = null

    /** Strict: index of the first non-setup step (the warm-up relog runs there); -1 when not strict. */
    private var setupPrefixEnd = -1

    private fun autoRelog(state: Int, step: PlaythroughStep) {
        if (!AUTO_RELOG || quest.name in autoRelogBaseline) return
        // Strict, inside the leading setup steps (a test setting the quest to its chapter's start): the login
        // catch-up for the setup (prerequisite quests' completion vars) has not been absorbed yet, so a
        // relog here would read it as a change. The warm-up relog after the prefix covers it, and diffs
        // the setup state (quest state included) for anything a login loses.
        if (stepIndex <= setupPrefixEnd) {
            log("step $stepIndex auto-relog", "skipped at state $state (setup prefix; the warm-up relog covers it)")
            return
        }
        timedRun?.let {
            log("step $stepIndex auto-relog", "skipped at state $state (timed run: $it)")
            return
        }
        // A state change that starts a sequence (a fight's TempSpawn, a follower) is the mid-relog
        // check's: it relogs AND redoes the step when the logout cleared the npc, as a player would
        // (What Lies Below's "Bring it on!" at 115). A plain relog here would leave the run without it.
        // Only for an action step: autoMidRelog runs for those alone (world review), so deferring a
        // Server/SetVar/Give change would leave that state with no relog at all.
        // And only when the step can be redone (a kill can't: Mage Arena's next Kolodion form).
        if (MID_RELOG && quest.name !in midRelogBaseline && midRelogs(step) && redoable(step) && questTempNpcs().any { it !in midRelogged }) {
            log("step $stepIndex auto-relog", "deferred to mid-relog at state $state (quest temp npc alive)")
            handedOver = state
            return
        }
        closeIdleModal()
        if (!isIdle() || player.ui.modals.isNotEmpty()) {
            log("step $stepIndex auto-relog", "skipped at state $state (player busy)")
            return
        }
        log("step $stepIndex auto-relog", "state $state")
        try {
            relog(auto = true)
        } catch (e: PlaythroughFailure) {
            fail("AUTO-RELOG at state $state: ${e.message?.substringAfter(": ")}")
        }
    }

    /**
     * After every step: pay an [owedRelog] once the game allows a logout. Npcs still alive: [autoMidRelog] relogs
     * (and redoes) after the next action step, which clears it. Npcs gone: the plain auto-relog of that state, as
     * [autoRelog] would have done. If the quest moved on first, that state can't be relogged any more: OWED-RELOG.
     */
    private fun settleOwedRelog() {
        val owed = owedRelog ?: return
        if (state() != owed.state) return dropOwedRelog(owed, "the quest moved on to state ${state()} first")
        if (player.currentMapClock <= player.preventLogoutUntil || timedRun != null) return
        if (questTempNpcs().any { it !in midRelogged }) return
        closeIdleModal()
        if (!isIdle() || player.ui.modals.isNotEmpty()) return
        owedRelog = null
        log("step $stepIndex auto-relog", "state ${owed.state}, owed since combat (${owed.npcs} gone)")
        try {
            relog(auto = true)
        } catch (e: PlaythroughFailure) {
            fail("AUTO-RELOG at state ${owed.state}: ${e.message?.substringAfter(": ")}")
        }
    }

    /** One countable line per state whose handed-over relog never ran: quest, state, npcs, why. */
    private fun dropOwedRelog(owed: OwedRelog, why: String) {
        owedRelog = null
        println("OWED-RELOG\t${quest.name}\t${owed.state}\t${owed.npcs}\t$why")
        log("owed relog", "state ${owed.state} never relogged (${owed.npcs}): $why")
    }

    /**
     * The quest's temp npcs (fight opponents, followers/tails, cutscene actors: spawned with a
     * finite lifespan) around the player. The runner's own staged npcs are permanent, so every
     * temp npc here is one the quest spawned for this player.
     */
    private fun questTempNpcs(): List<Npc> {
        val at = player.coords
        return deps.npcList.filter { npc ->
            npc.lifecycleDelCycle != -1 &&
                npc.coords.level == at.level &&
                npc.coords.chebyshevDistance(at) <= MID_RELOG_RADIUS &&
                // The world's roaming implings are temp spawns too, but no quest's: one wandering
                // past made What Lies Below's mid-relog read it as "the login re-created a quest
                // npc" and skip the redo of "Bring it on!", so the king never came back (strict
                // steps 82 / 98).
                npc.type.internalName?.startsWith("ii_impling") != true
        }
    }

    /**
     * Quest DoD #2, mid-sequence: the state-change [autoRelog] never fires inside a sequence (a
     * fight, a follower, a cutscene), where Children of the Sun lost its tail. After any action
     * step that leaves a new quest temp npc alive near the player, log out and back in on a new
     * slot ([midRelog], npcs kept: a live relog) once per npc. Then resume as a player would: if
     * the quest's npcs are still there, carry on (the rest of the run proves the sequence still
     * finishes with the new `uid`); if the quest cleared them on logout / login, do [step] again
     * (talk to the npc again, re-enter) and it must bring the sequence back. Quests in
     * [MID_RELOG_BASELINE] are skipped (known failures, that file only shrinks). Off with
     * PLAYTHROUGH_MID_RELOG=0.
     */
    private fun autoMidRelog(step: PlaythroughStep) {
        if (!MID_RELOG || quest.name in midRelogBaseline) return
        if (timedRun != null) return
        // The interruption / tolerant modes replay steps themselves: one disruption at a time.
        if (PlaythroughMode.interrupt || PlaythroughMode.swallowFailures) return
        val fresh = questTempNpcs().filter { it !in midRelogged }
        if (fresh.isEmpty()) return
        // Only where a real relog could happen: in combat the game refuses a logout ("You can't log out until 10
        // seconds after the end of combat.", preventLogoutUntil). MM1's arriving Jungle Demon was relogged mid-attack,
        // the redo then walked back into his blows, and the player died (rsmod-backlog#1394). Not marked as relogged:
        // the npcs get their relog after a later step, once the logout is allowed. A state relog handed over here
        // is owed until then (settleOwedRelog), so it isn't lost if the npcs die first.
        if (player.currentMapClock <= player.preventLogoutUntil) {
            log("step $stepIndex mid-relog", "deferred: no logout in combat (${fresh.joinToString { describe(it) }})")
            handedOver?.let { if (owedRelog == null) owedRelog = OwedRelog(it, fresh.joinToString { n -> describe(n) }) }
            return
        }
        owedRelog = null
        midRelogged += fresh
        val why = "auto: quest temp npc ${fresh.joinToString { describe(it) }} alive"
        val prayed = prayersOn()
        midRelog(why, restart = false)
        // A player back from a logout turns their prayers on again before carrying on: the redo below can
        // walk straight back into the fight (MM1's sigil lands next to the Jungle Demon, who casts at once:
        // strict 50705657928 and 50708015020 died there, rsmod-backlog#1394).
        restorePrayers(prayed, why)
        val gone = fresh.filter { deps.npcList[it.slotId] !== it }
        if (gone.isEmpty()) return
        // A persisted follower (Followers.persist) is re-created on login: already restored, no
        // redo (redoing would re-click an npc that is following, and has no Talk-to, now). Only
        // a new npc of a gone npc's type, or a follower (a persisted one may come back as its
        // base form, DttD's Zanik), counts: a world impling that happens to spawn nearby is not
        // the quest's npc, and skipping the redo for one left What Lies Below without its king
        // (backlog#1093). Since #1203 the impling login timer runs its full time, so a login's
        // first tick no longer rolls one; a roaming impling can still be there.
        val goneTypes = gone.mapTo(HashSet()) { it.type.id }
        val recreated =
            questTempNpcs().filter {
                it !in midRelogged && (it.type.id in goneTypes || it.mode == org.rsmod.game.entity.npc.NpcMode.PlayerFollow)
            }
        if (recreated.isNotEmpty()) {
            midRelogged += recreated
            log("step $stepIndex mid-relog", "the login re-created ${recreated.joinToString { describe(it) }}: no redo")
            return
        }
        // The newest step a player could do again: one whose item was used up (a spell cast,
        // a dagger handed over) can't be, so an older one restarts the sequence instead
        // (Legends: the cast Holy Force -> push the boulder again).
        val redo = (listOf(step).filter(::redoable) + recentRedoables.reversed()).firstOrNull(::canRedo)
        if (redo == null) {
            fail("MID-RELOG ($why): the quest despawned ${gone.size} of its npcs on the relog and '${step.desc}' can't be redone to restart the sequence")
        }
        log("step $stepIndex mid-relog", "the quest cleared ${gone.size} npc(s) on the relog: doing '${redo.desc}' again")
        val stateBefore = state()
        lenientRedo = true
        try {
            execute(redo)
        } catch (e: PlaythroughFailure) {
            fail("MID-RELOG ($why): redoing the step after the relog failed: ${e.message?.substringAfter(": ")}")
        } catch (e: RedoUnavailable) {
            fail("MID-RELOG ($why): the step can't be done again after the relog: ${e.message}")
        } finally {
            lenientRedo = false
        }
        val back = questTempNpcs().filter { it !in midRelogged }
        if (back.isEmpty()) {
            fail("MID-RELOG ($why): '${redo.desc}' again (state $stateBefore -> ${state()}) didn't restart the sequence (no quest npc came back)")
        }
        midRelogged += back
    }

    /** A [redoable] step whose held item (if it uses one) the player still carries. */
    private fun canRedo(step: PlaythroughStep): Boolean {
        val obj =
            when (step) {
                is PlaythroughStep.HeldOp -> step.obj
                is PlaythroughStep.UseOnNpc -> step.obj
                is PlaythroughStep.UseOnLoc -> step.obj
                else -> return true
            }
        return player.inv.objs.any { it != null && scope.objTypes.types[it.id]?.internalName == obj }
    }

    /** Steps a player can simply do again after a relog to restart a sequence. */
    private fun redoable(step: PlaythroughStep): Boolean =
        step is PlaythroughStep.NpcOp ||
            step is PlaythroughStep.LocOp ||
            step is PlaythroughStep.UseOnNpc ||
            step is PlaythroughStep.UseOnLoc ||
            step is PlaythroughStep.NpcOpFrom ||
            // A held op that summoned the npc (Wanted!'s crystal ball Scan): a player operates it again.
            step is PlaythroughStep.HeldOp ||
            // Taking a ground item that summoned the npc (Legends' Viyeldi by his hat): take it again.
            step is PlaythroughStep.PickUp

    /**
     * A logout in the middle of a sequence: the player is dropped even when busy (a disconnect
     * doesn't wait for idle), saved and loaded onto a NEW slot (a new `uid`, a new [Player], as
     * live), so script state keyed by the old player is gone. [restart]: a server restart, in
     * its real order: logout (save), the quest's temp npcs around the player are despawned (the
     * world boots empty), THEN the player logs in, so login-restore hooks see the empty world.
     * In-memory quest maps keyed by the old player can't be cleared generically; the new slot
     * (new uid / new [Player]) already makes them unreachable.
     */
    private fun midRelog(why: String, restart: Boolean) {
        val temps = questTempNpcs()
        val oldSlot = player.slotId
        player.clearInteraction()
        var despawned = 0
        val despawnTemps = {
            for (npc in temps) {
                if (deps.npcList[npc.slotId] === npc) {
                    deps.npcRepo.del(npc, Int.MAX_VALUE)
                    despawned++
                }
            }
        }
        try {
            relog(auto = true, mid = true, beforeLogin = if (restart) despawnTemps else ({}))
        } catch (e: PlaythroughFailure) {
            fail("MID-RELOG ($why): ${e.message?.substringAfter(": ")}")
        }
        midRelogs++
        log(
            "step $stepIndex mid-relog",
            "$why; slot $oldSlot -> ${player.slotId}" +
                (if (restart) "; server restart: $despawned quest temp npc(s) despawned" else "")
        )
    }

    /* Interruptions (PlaythroughMode.interrupt) */

    private fun interruptible(step: PlaythroughStep): Boolean =
        when (step) {
            is PlaythroughStep.NpcOp -> step.closeAt == null
            is PlaythroughStep.UseOnNpc -> step.closeAt == null
            is PlaythroughStep.UseOnLoc -> step.closeAt == null
            is PlaythroughStep.LocOp -> step.settle
            is PlaythroughStep.UseOnHeld -> true
            is PlaythroughStep.HeldOp -> step.settle && step.closeAt == null
            is PlaythroughStep.NpcKilled -> true
            else -> false
        }

    /** The Expect* steps right after step [index] (0-based): what the step must achieve. */
    private fun expectsAfter(index: Int): List<PlaythroughStep> =
        playthrough.steps.drop(index + 1).takeWhile { !it.isAction() }

    /** Whether every one of [expects] holds now (no failure is raised). */
    private fun reached(expects: List<PlaythroughStep>): Boolean =
        expects.all { step ->
            when (step) {
                is PlaythroughStep.ExpectState -> step.plainOnly || state() == step.state
                is PlaythroughStep.ExpectComplete -> player.isQuestComplete(quest)
                is PlaythroughStep.ExpectStarted -> state() > 0
                is PlaythroughStep.ExpectCarrying -> player.inv.count(objType(step.obj)) >= step.count
                is PlaythroughStep.ExpectNotCarrying -> player.inv.count(objType(step.obj)) == 0
                is PlaythroughStep.ExpectVarbit -> {
                    if (step.plainOnly) return@all true
                    val type = deps.varBitTypes.types[PlaythroughNames.varbit(step.varbit)]
                    type != null && player.vars[type] == step.value
                }
                is PlaythroughStep.ExpectLevel -> player.coords.level == step.level
                // A close before the move (a blindfold, a teleport at the end of the chat) is not the outcome.
                is PlaythroughStep.ExpectNear -> {
                    val at = player.coords
                    step.plainOnly ||
                        at.level == step.coords.level &&
                        at.x in step.coords.x - step.radius..step.coords.x + step.radius &&
                        at.z in step.coords.z - step.radius..step.coords.z + step.radius
                }
                // An npc the step must call or send away (a temp npc dismissed at the chat's end).
                is PlaythroughStep.ExpectNpc -> (spawnedNear(step.npc, step.near, step.radius) != null) == step.present
                else -> true
            }
        }

    /**
     * Plays [step] with its dialogue closed after 0, 1, 2, ... pages, as a player closing the
     * chatbox (or walking off) would, until the dialogue ends before the close. After each close,
     * if the step's outcome ([expects], the Expect* steps after it) already holds, the playthrough
     * carries on from there; if not, the step is done again (a re-talk), and closed one page
     * later. (With no Expect* after it, any change of state or items counts as its outcome.) A
     * hand-in or reward lost to a close shows up as a later step failing, with the closes listed
     * in its message.
     */
    private fun interruptStep(step: PlaythroughStep, expects: List<PlaythroughStep>) {
        toppedUp.clear()
        interruptStepInner(step, expects)
        // A spare given back that the redo never used: the closed attempt had already completed the
        // hand-over (nothing was owed), so the surplus goes again. Either the redo took nothing of it
        // (the count is as right after the top-up), or the step's own outcome says the item must be
        // gone (an expect-not-carrying right after it): the redo took part of the coins (a later
        // purchase in the same talk) but not the hand-over's share.
        for ((id, given) in toppedUp) {
            val type = scope.objTypes.types[id] ?: continue
            val (n, level) = given
            val held = player.inv.count(type)
            val owedGone = expects.any { it is PlaythroughStep.ExpectNotCarrying && objType(it.obj).id == id }
            if (held > 0 && n > 0 && (held == level || owedGone)) {
                launch { invDel(inv, type, minOf(n, held)) }
            }
        }
        toppedUp.clear()
    }

    /** Spare items given back in the step being swept: obj id -> (amount, count held right after the top-up). */
    private val toppedUp = HashMap<Int, Pair<Int, Int>>()

    private fun interruptStepInner(step: PlaythroughStep, expects: List<PlaythroughStep>) {
        // Expects that already held before the step say nothing about it: play it to the end.
        val trivial = expects.isNotEmpty() && reached(expects)
        val first = closeSnapshot()
        firstAttempt = first
        stepClosed = false
        redoPicked.clear()
        // A step pinned by the pinRandom just before it rolls again when it is done again (an
        // offer re-made after a close): queue the same values for every redo.
        val pins = (playthrough.steps.getOrNull(stepIndex - 2) as? PlaythroughStep.PinRandom)?.values
        val once = playthrough.steps.getOrNull(stepIndex - 2) is PlaythroughStep.InterruptOnce
        val redoFirst = (playthrough.steps.getOrNull(stepIndex - 2) as? PlaythroughStep.RedoFirst)?.steps
        var pages = 0
        val spareLeft = HashMap(PlaythroughMode.spare)
        while (true) {
            val before = closeSnapshot()
            if (pages > 0 && pins != null && !scope.random.pending) for (value in pins) scope.random.then = value
            lenientRedo = pages > 0
            redoMoved = pages > 0 && state() != first.state
            try {
                if (pages > 0 && redoFirst != null) {
                    for (prelude in redoFirst) {
                        try {
                            execute(prelude)
                        } catch (e: RedoUnavailable) {
                            log("step $stepIndex redo", "first step skipped (${e.message})")
                        } catch (e: PlaythroughFailure) {
                            log("step $stepIndex redo", "first step skipped (${e.message})")
                        }
                    }
                }
                // Only the step itself is closed: the way back to it (redoFirst) is played whole.
                softCloseAfter = pages
                softClosed = false
                execute(step)
            } catch (e: RedoUnavailable) {
                closes += "step $stepIndex can't be done again (${e.message}); carrying on"
                log("step $stepIndex redo", "can't be done again (${e.message})")
                return
            } finally {
                softCloseAfter = null
                lenientRedo = false
                redoMoved = false
            }
            if (!softClosed) {
                // stepClosed stays set: this last attempt is a re-talk after the closes (Katrine's "Have you got
                // those crossbows" for her first offer), so the first run's lines are not owed here. The plain
                // run of the same playthrough still checks every heard line in full.
                if (pages > 0 && !trivial && expects.isNotEmpty() && !reached(expects)) {
                    retalk(step, expects, first)
                }
                return
            }
            settleAfterClose()
            stepClosed = true
            val after = closeSnapshot()
            val note =
                "step $stepIndex ${step.desc} closed after $pages page(s): state " +
                    "${before.state} -> ${after.state}${itemDiff(before.items, after.items)}"
            closes += note
            log("step $stepIndex interrupt", note)
            topUpSpares(before, after, spareLeft)
            val changed = after.state != before.state || after.items != before.items
            val done =
                when {
                    once -> true
                    expects.isEmpty() -> changed
                    trivial -> false
                    else -> reached(expects)
                }
            if (done) return
            pages++
            if (pages > MAX_INTERRUPT_PAGES) {
                fail("the dialogue was still open after $MAX_INTERRUPT_PAGES pages")
            }
        }
    }

    /**
     * A re-done step ended without its outcome, having made progress: a re-talk picks up one part
     * at a time (Irena's two skills after a close), so talk again while each one moves the state
     * or items, a few times at most.
     */
    private fun retalk(step: PlaythroughStep, expects: List<PlaythroughStep>, first: CloseSnapshot) {
        redoPicked.clear()
        retalking = true
        try {
            retalkLoop(step, expects, first)
        } finally {
            retalking = false
        }
        if (!reached(expects)) {
            val missing = expects.filter { !reached(listOf(it)) }.map { it.desc }
            closes += "step $stepIndex done again after the closes ended without $missing"
        }
    }

    private fun retalkLoop(step: PlaythroughStep, expects: List<PlaythroughStep>, first: CloseSnapshot) {
        var tries = 0
        while (!reached(expects) && tries++ < MAX_RETALKS) {
            lenientRedo = true
            redoMoved = state() != first.state
            try {
                execute(step)
            } catch (e: RedoUnavailable) {
                break
            } finally {
                lenientRedo = false
                redoMoved = false
            }
        }
    }

    /** The step can't be clicked again after an interruption (its npc's op is gone). */
    private class RedoUnavailable(message: String) : RuntimeException(message)

    /** Menu labels re-talks of the current step already picked (interrupt mode). */
    private val redoPicked = HashSet<String>()

    /** In [retalk]: menus prefer options earlier re-talks didn't pick (a question menu). */
    private var retalking = false

    /** Interrupt mode: the state and items before the step's first attempt. */
    private var firstAttempt: CloseSnapshot? = null

    /** A re-done step after the quest state moved (an npc's [PlaythroughStep.NpcOp.resumeNpc]). */
    private var redoMoved = false

    private fun settleAfterClose() {
        repeat(SETTLE_TICKS * 2) {
            if (isIdle() && player.ui.modals.isEmpty()) return
            tick()
        }
    }

    private class CloseSnapshot(val state: Int, val items: Map<Int, Int>)

    private fun closeSnapshot(): CloseSnapshot = CloseSnapshot(state(), items())

    /** Inventory + worn obj counts by obj id. */
    private fun items(): Map<Int, Int> {
        val counts = HashMap<Int, Int>()
        for (inv in listOf(player.inv, player.worn)) {
            for (slot in inv.indices) {
                val obj = inv[slot] ?: continue
                counts[obj.id] = (counts[obj.id] ?: 0) + obj.count
            }
        }
        return counts
    }

    /**
     * Gives back what a closed attempt used of an allowed spare item ([PlaythroughMode.spare]: an
     * OSRS-faithful hand-over that a closed chat keeps), so the redo can hand it over again. Only when the
     * state did not advance: a hand-over that completed is not redone, so nothing is owed back.
     */
    private fun topUpSpares(before: CloseSnapshot, after: CloseSnapshot, left: MutableMap<String, Int>) {
        if (after.state != before.state) return
        for ((name, remaining) in left.toMap()) {
            if (remaining <= 0) continue
            val id = PlaythroughNames.obj(name)
            val used = (before.items[id] ?: 0) - (after.items[id] ?: 0)
            if (used <= 0) continue
            val n = minOf(used, remaining)
            left[name] = remaining - n
            give(PlaythroughStep.Give(name, n))
            toppedUp[id] = n to player.inv.count(scope.objTypes.types[id]!!)
            log("step $stepIndex spare", "gave back $n x $name (allowance)")
        }
    }

    private fun itemDiff(before: Map<Int, Int>, after: Map<Int, Int>): String {
        fun diff(a: Map<Int, Int>, b: Map<Int, Int>): List<String> =
            a.mapNotNull { (id, n) ->
                val d = n - (b[id] ?: 0)
                if (d > 0) "${objName(id)} x$d" else null
            }
        val lost = diff(before, after)
        val gained = diff(after, before)
        val parts = ArrayList<String>()
        if (lost.isNotEmpty()) parts += "lost $lost"
        if (gained.isNotEmpty()) parts += "gained $gained"
        return if (parts.isEmpty()) "" else "; " + parts.joinToString("; ")
    }

    private fun objName(id: Int): String = scope.objTypes.types[id]?.internalName ?: id.toString()

    /* Requirement checks (PlaythroughMode.swallowFailures) */

    private fun PlaythroughStep.isTargetAction(): Boolean =
        this is PlaythroughStep.NpcOp ||
            this is PlaythroughStep.LocOp ||
            this is PlaythroughStep.UseOnNpc ||
            this is PlaythroughStep.UseOnLoc ||
            this is PlaythroughStep.HeldOp

    private fun PlaythroughStep.isAction(): Boolean =
        when (this) {
            is PlaythroughStep.ExpectState,
            is PlaythroughStep.ExpectComplete,
            is PlaythroughStep.ExpectStarted,
            is PlaythroughStep.ExpectCarrying,
            is PlaythroughStep.ExpectNotCarrying,
            is PlaythroughStep.ExpectNotOnFloor,
            is PlaythroughStep.ExpectVarbit,
            is PlaythroughStep.ExpectHeard,
            is PlaythroughStep.ExpectChathead,
            is PlaythroughStep.ExpectMessage,
            is PlaythroughStep.ExpectNpc,
            is PlaythroughStep.ExpectNear,
            is PlaythroughStep.TimedRun,
            is PlaythroughStep.WorldNpc,
            is PlaythroughStep.PreloadZone,
            is PlaythroughStep.Snapshot,
            is PlaythroughStep.ExpectLevel -> false
            else -> true
        }

    /** Action steps run so far under [tolerant]. */
    private var tolerantActions = 0

    /**
     * Runs [step]; a failure (e.g. the start was refused, so a later step can't run) is logged.
     * Not for the first action: the attempt to start must itself run (or a blocked check could
     * pass on an unreachable npc).
     */
    private fun tolerant(step: PlaythroughStep) {
        val target = step.isTargetAction()
        val first = target && tolerantActions == 0
        if (target) tolerantActions++
        try {
            execute(step)
        } catch (e: PlaythroughFailure) {
            if (first) throw e
            log("step $stepIndex skipped", e.message ?: "failed")
            if (player.ui.modals.isNotEmpty()) with(scope) { player.ifClose() }
            settleAfterClose()
        }
    }

    private fun execute(step: PlaythroughStep) {
        when (step) {
            is PlaythroughStep.Part -> startPart(step)
            is PlaythroughStep.Give -> give(step)
            is PlaythroughStep.GrantIfMissing -> {
                val type = objType(step.obj)
                val held = player.inv.count(type) + player.worn.count(type)
                if (held < step.count) {
                    give(PlaythroughStep.Give(step.obj, step.count - held))
                    log("step $stepIndex SPECGRANT", "${step.obj} x${step.count - held}: ${step.why}")
                }
            }
            is PlaythroughStep.Snapshot -> {
                val values = LinkedHashMap<String, Double>()
                for (stat in step.stats) {
                    val type = deps.statTypes.types[PlaythroughNames.stat(stat)] ?: fail("no stat type '$stat'")
                    values["xp:$stat"] = player.statMap.getXP(type).toDouble()
                }
                for (obj in step.objs) {
                    val type = objType(obj)
                    values["obj:$obj"] = (player.inv.count(type) + player.worn.count(type)).toDouble()
                }
                PlaythroughMode.snapshots[step.label] = values
            }
            is PlaythroughStep.PickUp -> pickUp(step)
            is PlaythroughStep.NpcOp -> npcOp(step)
            is PlaythroughStep.Interrupt -> interrupt(step)
            is PlaythroughStep.StandAt -> standAt(step)
            is PlaythroughStep.SetVarbit -> setVarbit(step)
            is PlaythroughStep.SetVarp -> setVarp(step)
            is PlaythroughStep.ForceState -> forceState(step.state)
            is PlaythroughStep.CompleteOtherQuest -> completeOtherQuest(step)
            is PlaythroughStep.WalkTalk -> walkTalk(step)
            is PlaythroughStep.Probe -> probe(step)
            is PlaythroughStep.SetLevel -> setLevel(step)
            is PlaythroughStep.LocOp -> locOp(step)
            is PlaythroughStep.UseOnNpc -> useOnNpc(step)
            is PlaythroughStep.UseOnLoc -> useOnLoc(step)
            is PlaythroughStep.PlaceLoc -> {
                scope.placeMapLoc(step.at, locType(PlaythroughNames.loc(step.loc)))
            }
            is PlaythroughStep.UseOnEachLoc -> useOnEachLoc(step)
            is PlaythroughStep.LocOpUntil -> locOpUntil(step)
            is PlaythroughStep.LocOpUntilAt -> locOpUntilAt(step)
            is PlaythroughStep.EatIfBelow -> {
                if (eat(step.food, step.below)) tick(EAT_SETTLE_TICKS)
            }
            is PlaythroughStep.LocOpFor -> locOpFor(step)
            is PlaythroughStep.UseOnHeld -> useOnHeld(step)
            is PlaythroughStep.HeldOp -> heldOp(step)
            is PlaythroughStep.HeldSubOp -> heldSubOp(step)
            is PlaythroughStep.Kill -> kill(step)
            is PlaythroughStep.KillForDrop -> killForDrop(step)
            is PlaythroughStep.NpcKilled -> npcKilled(step)
            is PlaythroughStep.KillSpawned -> killSpawned(step)
            is PlaythroughStep.HitSpawned -> hitSpawned(step)
            is PlaythroughStep.ExpectNpc -> expectNpc(step)
            is PlaythroughStep.WorldNpc -> stageWorldNpc(step)
            is PlaythroughStep.Fight -> fight(step)
            is PlaythroughStep.Pray -> pray(step)
            is PlaythroughStep.Idle -> {
                // Keep the game messages an idle step sees (a background action's own, e.g. a
                // chop loop) for later failure messages: they only live one tick.
                tick(step.ticks)
            }
            is PlaythroughStep.IfButton -> ifButton(step)
            is PlaythroughStep.IfButtonD -> ifButtonD(step)
            is PlaythroughStep.Unequip -> unequip(step)
            is PlaythroughStep.CastOnHeld -> castOnHeld(step)
            is PlaythroughStep.PauseButton -> pauseButton(step)
            is PlaythroughStep.Relog -> relog()
            is PlaythroughStep.RelogHere -> midRelog("declared", restart = step.restart)
            is PlaythroughStep.BuyFromShop -> buyFromShop(step)
            is PlaythroughStep.LocNearPlayer -> locNearPlayer(step)
            is PlaythroughStep.TimedRun -> {
                timedRun = if (step.on) step.reason else null
                log("step $stepIndex", step.desc)
            }
            is PlaythroughStep.PreloadZone -> preloadZone(step)
            is PlaythroughStep.NpcOpFrom -> npcOpFrom(step)
            is PlaythroughStep.PinRandom -> {
                for (value in step.values) scope.random.then = value
            }
            is PlaythroughStep.InterruptOnce -> Unit
            is PlaythroughStep.RedoFirst -> Unit
            is PlaythroughStep.PinTickerRandom -> {
                scope.random.pinTicker(step.caller, *step.values.toIntArray())
            }
            is PlaythroughStep.FillRandom -> scope.random.fill(step.value, Int.MAX_VALUE)
            is PlaythroughStep.ClearPins -> {
                if (strict) noteUnusedPins("at clearPins")
                scope.random.clearQueued()
            }
            is PlaythroughStep.CastOnObjFrom -> castOnObjFrom(step)
            is PlaythroughStep.CastOnLoc -> castOnLoc(step)
            is PlaythroughStep.Server -> {
                if (!step.keepModal) closeIdleModal()
                try {
                    step.action(player)
                } catch (e: IllegalStateException) {
                    fail("${e.message}; recent messages: ${recentMessages.toList()}")
                }
                tick()
            }
            is PlaythroughStep.QuestGates -> player.setFeature(Feature.QuestGates, step.on)
            is PlaythroughStep.SetQuestPoints -> setQuestPoints(step.points)
            is PlaythroughStep.SetOtherQuestState -> player.setQuestState(step.other, step.state)
            is PlaythroughStep.ExpectStarted ->
                if (state() <= 0) fail("expected the quest to have started, state ${state()}")
            is PlaythroughStep.ExpectState ->
                if (!step.plainOnly || !PlaythroughMode.interrupt) expectState(step.state)
            is PlaythroughStep.ExpectComplete -> expectComplete()
            is PlaythroughStep.ExpectCarrying -> expectCarrying(step)
            is PlaythroughStep.ExpectNotCarrying -> expectNotCarrying(step)
            is PlaythroughStep.ExpectNotOnFloor -> expectNotOnFloor(step)
            is PlaythroughStep.ExpectNear -> expectNear(step)
            is PlaythroughStep.ExpectVarbit -> expectVarbit(step)
            is PlaythroughStep.ExpectLevel -> expectLevel(step.level)
            is PlaythroughStep.ExpectHeard -> expectHeard(step)
            is PlaythroughStep.ExpectChathead -> expectChathead(step)
            is PlaythroughStep.ExpectMessage -> expectMessage(step)
        }
    }

    /** Text the last [drive] put on interface components (chat names, lines, boxes), in order. */
    private val heard = ArrayList<String>()

    /** Npc ids the last [drive] put in a chat page's head (IfSetNpcHead), in order. */
    private val heads = ArrayList<Int>()

    private fun expectChathead(step: PlaythroughStep.ExpectChathead) {
        val id = PlaythroughNames.npc(step.npc)
        if ((id in heads) != step.shown) {
            val what = if (step.shown) "never showed" else "showed"
            fail("the last dialogue $what ${step.npc}'s chathead (id $id); heads: $heads")
        }
    }

    /**
     * Interrupt mode: the last interruptible step had its dialogue closed. The lines after a
     * committed hand-in are then never heard (a re-talk says something else), so [expectHeard] of
     * a line the step should show doesn't apply; its items and state expects still do.
     */
    private var stepClosed = false

    private fun expectHeard(step: PlaythroughStep.ExpectHeard) {
        fun norm(text: String) = text.replace(Regex("<br\\s*/?>"), " ").replace(Regex("\\s+"), " ").trim()
        // A text worked out at run time is whole (a box over several pages): the pages' "continue" lines left out.
        val pages = if (step.textOf == null) heard else heard.filterNot { norm(it) == PAUSE_TEXT }
        val shown = norm(pages.joinToString(" "))
        val text = step.textOf?.invoke(player) ?: step.text
        val found = norm(text) in shown
        if (step.heard && !found && PlaythroughMode.interrupt && stepClosed) {
            log("step $stepIndex heard", "\"$text\" not shown: the step's dialogue was closed")
            return
        }
        if (found != step.heard) {
            val what = if (step.heard) "never showed" else "showed"
            fail("the last dialogue $what \"$text\"; pages: ${heard.takeLast(LINES_SHOWN * 2)}")
        }
    }

    private fun expectMessage(step: PlaythroughStep.ExpectMessage) {
        if (recentMessages.none { step.text in it }) {
            fail("no recent game message contained \"${step.text}\"; messages: ${recentMessages.toList()}")
        }
    }

    /* Setup and assertions */

    private fun give(step: PlaythroughStep.Give) {
        val type = objType(step.obj)
        closeIdleModal()
        launch { invAdd(inv, type, step.count) }
        val held = player.inv.count(type)
        if (held < step.count) fail("could not add ${step.count} x ${step.obj} (holding $held)")
    }

    private fun setVarp(step: PlaythroughStep.SetVarp) {
        val id = PlaythroughNames.varp(step.varp)
        val type = deps.varpTypes[id] ?: fail("no varp type '${step.varp}'")
        VarPlayerIntMapSetter.set(player, type, step.value)
        if (player.vars[type] != step.value) fail("varp ${step.varp} reads ${player.vars[type]} after setting it")
    }

    private fun setVarbit(step: PlaythroughStep.SetVarbit) {
        val id = PlaythroughNames.varbit(step.varbit)
        val type = deps.varBitTypes.types[id] ?: fail("no varbit type '${step.varbit}'")
        VarPlayerIntMapSetter.set(player, type, step.value)
        val actual = player.vars[type]
        if (actual != step.value) {
            fail("varbit ${step.varbit} reads $actual after setting it to ${step.value}")
        }
    }

    private fun standAt(step: PlaythroughStep.StandAt) {
        closeIdleModal()
        if (strict && !step.teleport) {
            strictWalk(StrictGoal(step.coords, exact = true))
            // A zone scene can stop the walk on the zone's edge: the scene is what's checked then.
            if (step.expectDialogue) {
                drive(step.options, expectDialogue = true) { "arriving at ${step.coords}" }
                return
            }
            if (player.coords != step.coords) fail("the player stands at ${player.coords}")
            return
        }
        prepareZone(step.coords)
        if (step.expectDialogue) {
            // A zone/mapzone enter fires only for a move made inside a tick (the input phase sets
            // previousCoords = coords first): teleport from the player's own queue, as a quest
            // teleport or a walk does, not between ticks (WotW's war tent never opened).
            launch {
                delay(1)
                telejump(step.coords)
            }
            // drive advances the ticks itself, so the scene's first page/menu is read as it is sent.
            drive(step.options, expectDialogue = true) { "arriving at ${step.coords}" }
            if (player.coords != step.coords) fail("the player stands at ${player.coords}")
            return
        }
        with(scope) { player.teleport(step.coords) }
        tick()
        if (player.coords != step.coords) fail("the player stands at ${player.coords}")
    }

    private fun setLevel(step: PlaythroughStep.SetLevel) {
        val id = PlaythroughNames.stat(step.stat)
        val type = deps.statTypes.types[id] ?: fail("no stat type '${step.stat}'")
        with(scope) {
            player.setBaseLevel(type, step.level)
            player.setCurrentLevel(type, step.level)
        }
    }

    /** Bits of qp_total that login recomputes (see [DERIVED_QP_TOTAL_VARBITS]). */
    private fun derivedQpTotalMask(): Int {
        var mask = 0
        for (name in DERIVED_QP_TOTAL_VARBITS) {
            val type = deps.varBitTypes.types[PlaythroughNames.varbit(name)] ?: continue
            if (varpName(type.baseVar.id) != "qp_total") continue
            for (bit in type.bits) mask = mask or (1 shl bit)
        }
        return mask
    }

    /** The last quest points a step set: login recounts qp, so the warm-up restores it. */
    private var lastSetQuestPoints: Int? = null

    private fun setQuestPoints(points: Int) {
        lastSetQuestPoints = points
        val type = deps.varpTypes.types[PlaythroughNames.varp("qp")] ?: fail("no qp varp type")
        VarPlayerIntMapSetter.set(player, type, points)
        if (player.vars[type] != points) fail("quest points read ${player.vars[type]}, set $points")
    }

    private fun forceState(state: Int) {
        closeIdleModal()
        player.setQuestState(quest, state)
        if (state() != state) fail("the quest state reads ${state()} after forcing $state")
    }

    private fun completeOtherQuest(step: PlaythroughStep.CompleteOtherQuest) {
        val other = step.other
        if (other == quest) fail("completeOtherQuest is for requirements, not ${quest.name} itself")
        player.setQuestState(other, other.complete)
        if (!player.isQuestComplete(other)) fail("${other.name} doesn't read complete after setting it")
        // The world state every real ending leaves (QuestDef.completionVars), as the game's completion does.
        player.applyCompletionVars(other)
    }

    private fun expectState(expected: Int) {
        val actual = state()
        if (actual == expected) return
        val previous = lastActionState
        val what =
            if (previous != null && previous == actual) {
                "state unchanged ($actual) by the last action; expected $expected"
            } else {
                "expected state $expected, found $actual"
            }
        fail(what)
    }

    private fun expectComplete() {
        // T-PT1 (checker 12-09): a quest missing from BuiltQuests.all can't complete through the
        // framework in game (no quest points, list, completion) even when the playthrough's state does
        // (The Eyes of Glouphrie, b198). Deliberately unlisted quests are named in UNLISTED_QUESTS.
        val unlisted = quest.listRow == "miniquest_none" || quest.name in UNLISTED_QUESTS
        if (!unlisted && BuiltQuests.all.none { it === quest || it.name == quest.name }) {
            fail("'${quest.name}' is not in BuiltQuests.all (framework/QuestList.kt): it can't complete in game")
        }
        val actual = state()
        if (actual == quest.complete && player.isQuestComplete(quest)) return
        val previous = lastActionState
        val unchanged = if (previous != null && previous == actual) " (state unchanged)" else ""
        fail("expected the complete state ${quest.complete}, found $actual$unchanged")
    }

    private fun expectCarrying(step: PlaythroughStep.ExpectCarrying) {
        val type = objType(step.obj)
        val held = player.inv.count(type)
        if (held < step.count) {
            fail("expected to carry ${step.count} x ${step.obj}, carrying $held; ${invSummary()}; recent messages: ${recentMessages.toList()}")
        }
    }

    private fun expectVarbit(step: PlaythroughStep.ExpectVarbit) {
        if (step.plainOnly && PlaythroughMode.interrupt) return
        val id = PlaythroughNames.varbit(step.varbit)
        val type = deps.varBitTypes.types[id] ?: fail("no varbit type '${step.varbit}'")
        val actual = player.vars[type]
        if (actual != step.value) {
            fail("expected varbit ${step.varbit} = ${step.value}, found $actual; at ${player.coords}; recent messages: ${recentMessages.toList()}")
        }
    }

    private fun expectLevel(level: Int) {
        val coords = player.coords
        if (coords.level != level) fail("expected to be on level $level, standing at $coords")
    }

    private fun expectNotCarrying(step: PlaythroughStep.ExpectNotCarrying) {
        val held = player.inv.count(objType(step.obj))
        if (held > 0) fail("expected not to carry ${step.obj}, carrying $held; ${invSummary()}")
    }

    private fun expectNotOnFloor(step: PlaythroughStep.ExpectNotOnFloor) {
        val found = floorObj(objType(step.obj).id, step.near, step.radius)
        if (found) fail("expected no ${step.obj} on the floor within ${step.radius} of ${step.near}")
    }

    private fun expectNear(step: PlaythroughStep.ExpectNear) {
        if (step.plainOnly && PlaythroughMode.interrupt) return
        val at = player.coords
        val near =
            at.level == step.coords.level &&
                at.x in step.coords.x - step.radius..step.coords.x + step.radius &&
                at.z in step.coords.z - step.radius..step.coords.z + step.radius
        if (!near) fail("expected within ${step.radius} of ${step.coords}, at $at")
        if (!step.walkable) return
        val real = realCollision ?: fail("no real collision loaded to check $at is walkable")
        if (!real.isZoneAllocated(at.x, at.z, at.level)) fail("the real map has no collision at $at")
        if (!walkable(real, at)) fail("landed on $at, which the real map blocks (wall or loc)")
    }

    /* Relog */

    /**
     * Saves and reloads the player and fails on anything lost. A coords change is accepted only
     * when it is a declared [LoginRelocation]; after an [auto] relog the player is then put back
     * at the saved coords so the playthrough's route continues.
     */
    private fun relog(auto: Boolean = false, mid: Boolean = false, beforeLogin: () -> Unit = {}) {
        closeIdleModal()
        if (!mid && (!isIdle() || player.ui.modals.isNotEmpty())) {
            fail("can't relog: the player is busy (interaction or modal open)")
        }
        val before = snapshot(player)
        val loaded = scope.relog(newSlot = mid, beforeLogin = beforeLogin)
        if (scope.player !== loaded) fail("the scope still points at the logged-out player")
        tick()
        val after = snapshot(player)

        val lost = ArrayList<String>()
        // Mid-sequence, a quest may rightly reset a Perm var on login (an "in fight" / "followed"
        // flag whose npc is gone) or move the player out of an instance: logged, not failed
        // (persistence of every Perm var is proven by the state-change relogs).
        val reset = ArrayList<String>()
        for ((varp, value) in before.permVarps) {
            val now = after.permVarps[varp] ?: 0
            // A regenerating varp (spec energy: SpecialEnergyScript's +100 timer, restarted on
            // login) may rise across the relog's tick; only a drop is a loss (world 12-09, ASoH).
            if (now > value && varpName(varp) in REGEN_VARPS) continue
            // Strict only (its real login/tick scripts run): clocks tick, and login recounts the quest
            // points a test injected (setQuestPoints). Plain runs keep checking both.
            if (strict && now > value && varpName(varp) in CLOCK_VARPS) continue
            if (strict && varpName(varp) in DERIVED_VARPS) continue
            // date_vars wraps every minute (61412 -> 105, EadgarsRuse run 48938234921): a relog that
            // crosses a minute boundary is no loss. date_minutes is a clock (CLOCK_VARPS: may rise).
            if (strict && varpName(varp) == "date_vars") continue
            if (now != value) (if (mid) reset else lost) += "varp ${varpName(varp)} $value -> $now"
        }
        for ((inv, objs) in before.permInvs) {
            val now = after.permInvs[inv].orEmpty()
            if (now != objs) lost += "inv $inv $objs -> $now"
        }
        for ((stat, value) in before.stats) {
            val now = after.stats[stat]
            if (now != value) lost += "stat $stat $value -> $now"
        }
        val relocation =
            playthrough.loginRelocations.firstOrNull { it.covers(before.coords) && after.coords == it.to }
        if (after.coords != before.coords && relocation == null) {
            (if (mid) reset else lost) += "coords ${before.coords} -> ${after.coords}"
        }
        // String varps are not persisted at all yet (no table; V12 reserved for devops): any
        // quest that starts using one fails here until persistence is built.
        for ((varp, value) in before.strVars) {
            val now = after.strVars[varp]
            if (now != value) lost += "string varp ${varpName(varp)} '$value' -> '$now' (not persisted)"
        }
        if (lost.isNotEmpty()) fail("lost on relog: ${lost.joinToString("; ")}")
        if (reset.isNotEmpty()) log("step $stepIndex relog", "changed on login (mid-sequence): ${reset.joinToString("; ")}")
        if (relocation != null && after.coords != before.coords) {
            log("step $stepIndex relog", "relocation accepted (${relocation.reason}): ${before.coords} -> ${after.coords}")
            if (auto) {
                // Teleport-allowed in strict mode too: undoes a relog's relocation (runner-made).
                prepareZone(before.coords)
                with(scope) { player.teleport(before.coords) }
                tick()
                if (player.coords != before.coords) fail("couldn't return to ${before.coords} after the relocation")
            }
        }

        val dropped = before.tempVarps.filterValues { it != 0 }.keys.map(::varpName)
        val tempInvs = before.tempInvs.filterValues { it.isNotEmpty() }.keys
        log(
            "step $stepIndex relog",
            "saved + reloaded through ${scope.characterDatabase.pipelineNames}; " +
                "${before.permVarps.size} perm varps, ${before.permInvs.size} perm invs kept" +
                (if (dropped.isEmpty()) "" else "; temp varps dropped (by design): $dropped") +
                (if (tempInvs.isEmpty()) "" else "; temp invs dropped (by design): $tempInvs")
        )
    }

    private class Snapshot(
        val permVarps: Map<Int, Int>,
        val tempVarps: Map<Int, Int>,
        val permInvs: Map<String, List<String>>,
        val tempInvs: Map<String, List<String>>,
        val stats: Map<String, String>,
        val coords: CoordGrid,
        val strVars: Map<Int, String>,
    )

    private fun snapshot(player: Player): Snapshot {
        val perm = HashMap<Int, Int>()
        val temp = HashMap<Int, Int>()
        for ((id, value) in player.vars) {
            val saved = deps.varpTypes[id]?.let(VarpSaveRules::isSaved) == true
            if (saved) perm[id] = value else temp[id] = value
        }
        val permInvs = HashMap<String, List<String>>()
        val tempInvs = HashMap<String, List<String>>()
        for (inv in player.invMap.values) {
            val objs =
                inv.indices.mapNotNull { slot ->
                    inv[slot]?.let { "$slot:${it.id}x${it.count}/${it.vars}" }
                }
            val name = inv.type.internalName ?: "${inv.type.id}"
            if (inv.type.scope == InvScope.Perm) permInvs[name] = objs else tempInvs[name] = objs
        }
        val stats = LinkedHashMap<String, String>()
        for (type in deps.statTypes.values) {
            stats["${type.internalName}"] =
                "${player.statBase(type)}/${player.stat(type)}/${player.statMap.getFineXP(type)}"
        }
        return Snapshot(
            permVarps = perm,
            tempVarps = temp,
            permInvs = permInvs,
            tempInvs = tempInvs,
            stats = stats,
            coords = player.coords,
            strVars = HashMap(player.strVars.backing),
        )
    }

    private fun varpName(id: Int): String = deps.varpTypes[id]?.internalName ?: "$id"

    /* Actions */

    /**
     * Eats [PlaythroughStep.Fight.food] (the real inventory click, Eat op) when hitpoints are below
     * eatBelow% of base and the player carries it; true when it clicked. Dead players eat nothing.
     */
    private fun eat(step: PlaythroughStep.Fight): Boolean = eat(step.food, step.eatBelow)

    private fun eat(food: String?, eatBelow: Int): Boolean {
        if (food == null) return false
        val hp = player.hitpoints
        if (hp <= 0 || hp * 100 >= player.baseHitpointsLvl * eatBelow) return false
        return clickEat(food)
    }

    /** The real inventory click on [food]'s Eat or Drink op; true when it was handled. */
    private fun clickEat(food: String): Boolean {
        val type = objType(food)
        val slot = player.inv.indices.firstOrNull { player.inv[it]?.id == type.id } ?: return false
        val op = type.iop.indexOfFirst { it.equals("Eat", true) || it.equals("Drink", true) } + 1
        if (op !in 1..5) fail("$food has no Eat/Drink op (iops=${type.iop.toList()})")
        val before = player.inv.count(type)
        val handled = scope.eventBus.publish(IfOverlayButton(player, components.inv_items, slot, type, HELD_BUTTON_OPS[op - 1]))
        fightTrace?.attempted(food, handled, before) { player.inv.count(type) }
        return handled
    }

    /**
     * [PlaythroughStep.Fight.drink]: a prayer potion's Drink (the real inventory click) when prayer is below
     * drinkBelow, the fewest doses first; true when it clicked. A drink the potion's own delay refuses is tried again.
     */
    private fun drinkPrayer(step: PlaythroughStep.Fight): Boolean {
        if (step.drink.isEmpty() || player.hitpoints <= 0) return false
        if (player.stat(org.rsmod.api.config.refs.stats.prayer) >= step.drinkBelow) return false
        // One click, then the potion's delay waited out, as a player sees the points come back before clicking again.
        if (sinceDrink in 0 until DRINK_WAIT_TICKS) {
            sinceDrink++
            return false
        }
        val potion = step.drink.reversed().firstOrNull { name -> player.inv.count(objType(name)) > 0 } ?: return false
        sinceDrink = 0
        val before = player.inv.count(objType(potion))
        val points = player.stat(org.rsmod.api.config.refs.stats.prayer)
        val clicked = clickEat(potion)
        // A drink that takes no dose and gives no points is no drink (focused 52162735310: 80 clicks, "4 -> 4 held",
        // no potion script loaded). Waited out twice for a refused click (a delay), the third stops the fight.
        if (player.inv.count(objType(potion)) == before && player.stat(org.rsmod.api.config.refs.stats.prayer) <= points) {
            if (++idleDrinks >= IDLE_DRINKS_MAX) {
                fail("'${step.desc}': drinking $potion changed nothing $IDLE_DRINKS_MAX times running (still $before held, prayer $points): is its drink script loaded?")
            }
        } else {
            idleDrinks = 0
        }
        return clicked
    }

    /** [drinkPrayer]'s clicks in a row that took no dose. */
    private var idleDrinks = 0

    /** Ticks since [drinkPrayer]'s last click (-1: none waiting). */
    private var sinceDrink = -1

    /** [PlaythroughStep.Fight.keepPraying]: its button clicked again when it is off and there are points for it. */
    private fun keepPraying(step: PlaythroughStep.Fight) {
        val name = step.keepPraying ?: return
        if (player.hitpoints <= 0 || player.stat(org.rsmod.api.config.refs.stats.prayer) <= 0) return
        val repo = ChildInjectorProbe.prayers ?: return
        val (component, prayer) =
            repo.prayerComponents.entries.firstOrNull {
                val enabled = it.value.enabled.internalName
                enabled == name || enabled == "prayer_" + name.replace("_", "")
            }?.toPair() ?: fail("no prayer with enabled varbit '$name'")
        if (player.vars[prayer.enabled] != 0) return
        log("step $stepIndex fight", "$name is off (prayer ${player.stat(org.rsmod.api.config.refs.stats.prayer)}): on again")
        clickPrayer(component, prayer)
    }

    /** [PlaythroughStep.Pray]: clicks the prayer's own button on the prayer tab (PrayerTabScript), then checks it is on. */
    private fun pray(step: PlaythroughStep.Pray) {
        if (!playthrough.combat) fail("'${step.desc}' needs `combat = true` (the prayer tab is loaded with combat)")
        val repo =
            ChildInjectorProbe.prayers
                ?: fail("'${step.desc}': no PrayerRepository (ChildInjectorProbe not loaded; child injector: ${ChildInjectorProbe.isChild})")
        val (component, prayer) =
            repo.prayerComponents.entries.firstOrNull {
                val name = it.value.enabled.internalName
                name == step.prayer || name == "prayer_" + step.prayer.replace("_", "")
            }?.toPair()
                ?: fail("no prayer with enabled varbit '${step.prayer}' (have ${repo.prayerList.map { it.enabled.internalName }})")
        if (player.vars[prayer.enabled] != 0) {
            log("step $stepIndex pray", "${step.prayer} already on")
            return
        }
        if (!clickPrayer(component, prayer)) {
            fail("${step.prayer} did not turn on (prayer ${player.stat(org.rsmod.api.config.refs.stats.prayer)}); recent messages: ${recentMessages.toList()}")
        }
        log("step $stepIndex pray", "${step.prayer} on")
    }

    /** Clicks [prayer]'s button on the prayer tab, as the player; whether it is on after [PRAY_TICKS]. */
    private fun clickPrayer(component: ComponentType, prayer: Prayer): Boolean {
        scope.eventBus.publish(IfOverlayButton(player, component, -1, null, IfButtonOp.Op1))
        repeat(PRAY_TICKS) { if (player.vars[prayer.enabled] == 0) tick() }
        return player.vars[prayer.enabled] != 0
    }

    /** The prayers that are on now, with their buttons (none in a playthrough without combat). */
    private fun prayersOn(): List<Pair<ComponentType, Prayer>> {
        if (!playthrough.combat) return emptyList()
        val repo = ChildInjectorProbe.prayers ?: return emptyList()
        return repo.prayerComponents.entries.filter { player.vars[it.value.enabled] != 0 }.map { it.toPair() }
    }

    /** Turns [prayed] back on where the relog turned them off, as a player back from a logout does. */
    private fun restorePrayers(prayed: List<Pair<ComponentType, Prayer>>, why: String) {
        val off = prayed.filter { (_, prayer) -> player.vars[prayer.enabled] == 0 }
        if (off.isEmpty()) return
        for ((component, prayer) in off) {
            if (!clickPrayer(component, prayer)) {
                fail("MID-RELOG ($why): ${prayer.enabled.internalName} was on before the relog and did not turn on again (prayer ${player.stat(org.rsmod.api.config.refs.stats.prayer)}); recent messages: ${recentMessages.toList()}")
            }
        }
        log("step $stepIndex mid-relog", "prayers on again after the login: ${off.joinToString { it.second.enabled.internalName.orEmpty() }}")
    }

    /** The npc [step] fights: the game's own live spawn near `at` ([PlaythroughStep.Fight.spawned]) or a staged one. */
    private fun fightTarget(step: PlaythroughStep.Fight): Npc {
        if (!step.spawned) return npcFor(step.npc, step.at, scripted = false)
        val at = step.at ?: fail("'${step.desc}': spawned = true needs `at` (where the quest spawns it)")
        val npc =
            spawnedNear(step.npc, at, KILL_LOOKUP)
                ?: fail("'${step.desc}': no live ${step.npc} within $KILL_LOOKUP tiles of $at (spawned = true fights the game's own spawn; did the quest spawn it?)")
        approachNpc(npc)
        return npc
    }

    /** Fights it out under a [FightWatch]: ammo never runs out, and a player who can't fight is an error of the test. */
    private fun fight(step: PlaythroughStep.Fight) {
        if (!playthrough.combat) fail("'${step.desc}' needs `combat = true` (no PvN combat loaded)")
        // Attack would swing the staff: a mage's fight that never casts a spell.
        val held = player.worn[Wearpos.RightHand.slot]?.id
        val mage = CombatGear.ALL.firstOrNull { it.spell != null && PlaythroughNames.obj(it.weapon) == held }
        if (mage != null) fail("${mage.weapon} of '$mage' is in hand: the fight step can't cast yet; use the cast step")
        if (step.asTheyAre) {
            // The quest's own levels: a drain or a hurt stays as it is, and the base levels are the test's setup.
            val off = step.stats.levels.filter { (stat, level) -> player.statBase(stat) != level }
            if (off.isNotEmpty()) {
                fail("'${step.desc}': base levels ${off.map { (stat, level) -> "${stat.internalName} ${player.statBase(stat)}, not $level" }}")
            }
        } else {
            for ((stat, level) in step.stats.levels) {
                with(scope) {
                    player.setBaseLevel(stat, level)
                    player.setCurrentLevel(stat, level)
                }
            }
        }
        log("step $stepIndex fight", "${step.npc} with ${step.stats}")
        val first = fightTarget(step)
        try {
            // Without the runes: no spell is cast here, and a quest may count those the player carries.
            FightWatch.over(scope, first, runes = false) { watch ->
                val trace = DeathTrace(player).also { it.install() }
                fightTrace = trace
                try {
                    fight(step, first, watch)
                } finally {
                    trace.uninstall()
                    fightTrace = null
                }
            }
        } catch (e: TestSetupError) {
            fail("'${step.desc}': ${e.message}")
        }
    }

    // The running fight step's hits and eat clicks, shown only if the player dies ([DeathTrace]).
    private var fightTrace: DeathTrace? = null

    private fun fight(step: PlaythroughStep.Fight, first: Npc, watch: FightWatch) {
        var npc = first
        watch.check(unarmed = true)
        clickNpc(npc, "Attack")
        var clicks = 1
        var eats = 0
        for (t in 1..step.maxTicks) {
            watch.refill()
            // His health on the last tick he was still in the world: a kill reads 0 there or after it (the killing hit,
            // then the death sequence); a spawn running out (Nezikchened's 500 ticks) reads above 0 in both.
            val hpBefore = if (npc.isSlotAssigned) npc.hitpoints else 0
            tick()
            fightTrace?.ticked()
            val held = step.until(player, npc)
            if (held && step.untilDesc == UNTIL_IT_DIES && !npc.isSlotAssigned && hpBefore > 0 && npc.hitpoints > 0) {
                fail(
                    "'${step.desc}': ${step.npc} left after $t tick(s) at ${npc.hitpoints} of ${npc.type.hitpoints} health, " +
                        "not killed (a spawn that ran out is no win); $watch; recent messages: ${recentMessages.toList()}"
                )
            }
            if (player.hitpoints <= 0) {
                // A lost fight, also when the player was chasing him: never an error of the setup.
                fail(
                    "the player died after $t tick(s) of fighting ${step.npc} (${npc.hitpoints} of ${npc.type.hitpoints} health left), " +
                        "with ${step.stats} and $eats eat(s); $watch; he attacked ${watch.hits.size} times; recent messages: ${recentMessages.toList()}; $fightTrace"
                )
            }
            if (held) {
                log("step $stepIndex fight", "${step.untilDesc} after $t tick(s), $clicks Attack click(s), $eats eat(s)")
                // NpcKilledEvent (the quest's kill hook, and a kill's dialogue) fires when the death
                // sequence ends, ticks after hp reaches 0 on the killing hit: wait for the npc to go,
                // with or without [then], so the next expect sees the kill (Ribbiting step 56).
                if (npc.hitpoints <= 0) {
                    var waited = 0
                    while (waited++ < DEATH_WAIT_TICKS && npc.isSlotAssigned && deps.npcList[npc.slotId] === npc) tick()
                }
                val then = step.then ?: return
                drive(then, expectDialogue = true) { "the dialogue after '${step.untilDesc}' (fighting ${step.npc})" }
                return
            }
            val ate = eat(step) || drinkPrayer(step)
            if (ate) eats++
            keepPraying(step)
            watch.ticked(busy = ate)
            watch.checkStyle()
            // Stunned (Dad's giant swing, Wiki "Stun (status)": no walking, no attacking): a player waits it out. A click
            // now walks nowhere and ends in "I can't reach that!" (strict REACH_REFUSED, rsmod-backlog#1395).
            if (player.interaction == null && !player.isDelayed && !player.isFrozen()) {
                if (!npc.isSlotAssigned || npc.hitpoints <= 0) {
                    npc = fightTarget(step)
                    watch.npc = npc
                }
                clickNpc(npc, "Attack")
                clicks++
            }
        }
        watch.checkLost()
        fail("'${step.untilDesc}' never held within ${step.maxTicks} ticks of fighting ${step.npc} ($clicks clicks, $eats eats); $watch; recent messages: ${recentMessages.toList()}")
    }

    private fun npcOp(step: PlaythroughStep.NpcOp) {
        val resume = step.resumeNpc
        val from = step.resumeFromState
        val handOver = redoMoved && resume != null && (from == null || state() >= from)
        var npc =
            if (handOver) {
                npcFor(resume!!.first, resume.second, scripted = step.scripted)
            } else {
                // scripted: click the game's OWN live spawn near `at` when there is one (an ent's
                // trunk belongs to its killer), as npcKilled does; otherwise stage one as before.
                val live = if (step.scripted) step.at?.let { spawnedNear(step.npc, it, KILL_LOOKUP) } else null
                live?.also { npc -> val from = step.from; if (from != null) standFrom(from, describe(npc)) else approachNpc(npc) }
                    ?: npcFor(step.npc, step.at, scripted = step.scripted, from = step.from)
            }
        val diagnosis =
            try {
                clickNpc(npc, step.op)
            } catch (e: RedoUnavailable) {
                // The npc changed form part-way (its op is gone): whoever carries on instead.
                if (resume == null) throw e
                npc = npcFor(resume.first, resume.second, scripted = step.scripted)
                clickNpc(npc, "Talk-to")
            }
        val options = if (lenientRedo) step.options + step.resume else step.options
        drive(options, step.expectDialogue, closeAt = step.closeAt, walkOut = step.walkOut) { diagnosis }
    }

    private fun npcOpFrom(step: PlaythroughStep.NpcOpFrom) {
        val id = PlaythroughNames.npc(step.npc)
        val npc =
            deps.npcList
                .filter { it.type.id == id }
                .minByOrNull { abs(it.coords.x - player.coords.x) + abs(it.coords.z - player.coords.z) }
                // A world spawn (not live in the test world yet): staged like a Talk-to's npc.
                ?: runCatching { npcFor(step.npc, null) }.getOrNull()
                ?: fail("no ${step.npc} npc in the world (the quest spawns it)")
        // The test world has no map collision: allocate the zones the npc may move through.
        walker?.loadAround(npc.coords, NPC_OP_FROM_RADIUS)
        for (dx in -NPC_OP_FROM_RADIUS..NPC_OP_FROM_RADIUS step 8) {
            for (dz in -NPC_OP_FROM_RADIUS..NPC_OP_FROM_RADIUS step 8) {
                scope.allocZoneCollision(npc.coords.translate(dx, dz))
            }
        }
        val stand = npc.coords.translate(step.dx, step.dz)
        closeIdleModal()
        if (strict) {
            strictWalk(StrictGoal(stand, exact = true, desc = "$stand next to ${describe(npc)}"))
        } else {
            with(scope) { player.teleport(stand) }
            tick()
        }
        if (player.coords != stand) fail("could not stand at $stand next to ${describe(npc)}")
        if (!npc.isSlotAssigned) fail("${step.npc} left or died before '${step.op}' (${npc.hitpoints} of ${npc.type.hitpoints} health left)")
        val spell = step.spell
        val diagnosis = if (spell != null) castOnNpc(npc, spell) else clickNpc(npc, step.op)
        drive(step.options, step.expectDialogue) { diagnosis }
    }

    private fun castOnObjFrom(step: PlaythroughStep.CastOnObjFrom) {
        val type = objType(step.obj)
        val obj =
            zonesAround(step.near, CAST_OBJ_RADIUS)
                .flatMap { deps.objRegistry.findAll(ZoneKey.from(it)) }
                .filter { it.type == type.id }
                .minByOrNull { it.coords.chebyshevDistance(step.near) }
                ?: run {
                    log("step $stepIndex WARN", "no ${step.obj} within $CAST_OBJ_RADIUS of ${step.near}; placing one")
                    deps.objRepo.add(type, step.near, PICKUP_DURATION)
                }
        closeIdleModal()
        scope.allocZoneCollision(step.from)
        with(scope) { player.teleport(step.from) }
        tick()
        if (!player.ui.containsOverlay(interfaces.magic_spellbook)) {
            with(scope) { player.ifOpenOverlay(interfaces.magic_spellbook, components.toplevel_target_side6) }
            tick()
        }
        val packed = PlaythroughNames.component(step.spell)
        beginAction()
        scope.client.clearOutgoing()
        val message = OpObjT(type.id, obj.coords.x, obj.coords.z, false, CombinedId(packed ushr 16, packed and 0xFFFF), -1, -1)
        scope.client.queue(deps.opObjT, message)
        drive(emptyList(), step.expectDialogue) {
            "cast ${step.spell} on ${step.obj} at ${obj.coords} from ${step.from} (held: ${player.inv.count(type)})"
        }
    }

    /** A spellbook spell cast on a loc, as the client's spell-on-loc targeting sends it (OpLocT). */
    private fun castOnLoc(step: PlaythroughStep.CastOnLoc) {
        val loc = locFor(step.loc, step.near, step.radius)
        val type = scope.locTypes[loc]
        closeIdleModal()
        if (!player.ui.containsOverlay(interfaces.magic_spellbook)) {
            with(scope) { player.ifOpenOverlay(interfaces.magic_spellbook, components.toplevel_target_side6) }
            tick()
        }
        val spell = deps.componentTypes[org.rsmod.game.ui.Component(PlaythroughNames.component(step.spell))]
        approach(loc.coords, loc.width, loc.length, loc.angleId, loc.shapeId, loc.forceApproachFlags)
        beginAction()
        deps.locTInteractions.interact(player, loc, type, null, spell, -1)
        drive(step.options, step.expectDialogue) { "cast ${step.spell} on ${step.loc} at ${loc.coords}" }
    }

    /** A spellbook spell cast on [npc], as the client's spell-on-npc targeting sends it. */
    private fun castOnNpc(npc: Npc, spell: String): String {
        val type = deps.componentTypes[org.rsmod.game.ui.Component(PlaythroughNames.component(spell))]
        val bound = deps.npcTInteractions.hasApTrigger(player, npc, type, -1, null) ||
            deps.npcTInteractions.hasOpTrigger(player, npc, type, -1, null)
        beginAction()
        deps.npcTInteractions.interact(player, npc, type, -1, null)
        return "${describe(npc)}: spell $spell trigger bound=$bound"
    }

    private fun interrupt(step: PlaythroughStep.Interrupt) {
        val npc = npcFor(step.npc, step.at, scripted = step.scripted)
        val diagnosis = clickNpc(npc, step.op)
        drive(step.options, expectDialogue = true, closeAfter = step.closeAfter) { diagnosis }
    }

    /** Sends the op packet for the [op] label on [npc]; returns its op-binding diagnosis. */
    private fun clickNpc(npc: Npc, op: String): String {
        val shown = deps.npcInteractions.multiNpc(npc.visType, player.vars) ?: npc.visType
        if (shown.models.any { it !in PLACEHOLDER_MODELS } && shown.op.any { it != null }) seenVisible(state()).add(npc.coords)
        // Trace: until a slot is picked, every op slot's claim (a "no such op" failure shows what is bound).
        traceOp = {
            (1..5).joinToString(" | ") { s ->
                val o = interactionOp(s)
                "op$s '${shown.op.getOrNull(s - 1)}': " +
                    PlaythroughTrace.npcClaim(scope.eventBus, deps.npcInteractions.opTrigger(player, npc, o), player, npc, o)
            }
        }
        requireVisible(npc, shown, op)
        var slot = opSlot(shown.op.toList(), op)
        // A step done again after an interruption: the op may be gone (Sleeping Giants' "Strike"
        // becomes "Talk-to" once the quest starts); a player would talk to the npc.
        if (slot !in 1..5 && lenientRedo) slot = opSlot(shown.op.toList(), "Talk-to")
        if (slot !in 1..5 && lenientRedo) throw RedoUnavailable("${describe(npc)} has no '$op' op")
        if (slot !in 1..5) {
            fail(
                "${describe(npc)} has no '$op' op (ops=${shown.op.toList()}); " +
                    "the click is not offered"
            )
        }
        val diagnosis = npcDiagnosis(npc, slot, op)
        val traced = interactionOp(slot)
        traceOp = { "op$slot '$op': " + PlaythroughTrace.npcClaim(scope.eventBus, deps.npcInteractions.opTrigger(player, npc, traced), player, npc, traced) }
        beginAction()
        with(scope) {
            when (slot) {
                1 -> player.opNpc1(npc)
                2 -> player.opNpc2(npc)
                3 -> player.opNpc3(npc)
                4 -> player.opNpc4(npc)
                else -> player.opNpc5(npc)
            }
        }
        return diagnosis
    }

    private fun locOp(step: PlaythroughStep.LocOp) {
        val talk = step.resumeTalk
        if (lenientRedo && talk != null) {
            // The loc already acted (a door that moved the player on): the npc there carries the chat on.
            npcOp(PlaythroughStep.NpcOp(talk, "Talk-to", null, step.options, true))
            return
        }
        val loc = locFor(step.loc, step.near, step.radius)
        val type = scope.locTypes[loc]
        val shown = deps.locInteractions.multiLoc(loc, type, player.vars)
        val shownType = if (shown != null) scope.locTypes[shown] else type
        val slot = opSlot(shownType.op.toList(), step.op)
        // A step done again after an interruption: the loc may have changed form (a pushed wall is open).
        if (slot !in 1..5 && lenientRedo) {
            val next = step.resumeOp ?: throw RedoUnavailable("loc ${shownType.internalName ?: shownType.id} has no '${step.op}' op")
            // The loc changed form (the plank is out): the new form's own op carries on.
            locOp(
                PlaythroughStep.LocOp(
                    step.loc, next, step.near, step.radius, emptyList(), step.expectDialogue,
                    side = step.side, from = step.from, closeAt = null, settle = step.settle,
                )
            )
            return
        }
        if (slot !in 1..5) {
            fail(
                "loc ${shownType.internalName ?: shownType.id} at ${loc.coords} has no " +
                    "'${step.op}' op (ops=${shownType.op.toList()})"
            )
        }
        val op = interactionOp(slot)
        traceOp = { PlaythroughTrace.locClaim(scope.eventBus, deps.locInteractions.opTrigger(player, loc, op), player, loc, op) }
        val bound = deps.locInteractions.hasOpTrigger(player, loc, op)
        val from = step.from
        if (from != null) {
            moveTo(from)
        } else {
            approach(loc.coords, loc.width, loc.length, loc.angleId, loc.shapeId, loc.forceApproachFlags, side = step.side)
        }
        beginAction()
        with(scope) {
            when (slot) {
                1 -> player.opLoc1(loc)
                2 -> player.opLoc2(loc)
                3 -> player.opLoc3(loc)
                4 -> player.opLoc4(loc)
                else -> player.opLoc5(loc)
            }
        }
        if (!step.settle) {
            repeat(SETTLE_TICKS) { tick() }
            return
        }
        drive(step.options, step.expectDialogue, closeAt = step.closeAt) {
            "loc ${type.internalName ?: type.id} at ${loc.coords}: op trigger bound=$bound"
        }
        // A plain door still shut after its op (the click never reached it): kept for the next
        // "can't reach" failure, which is where it shows.
        if (type.contentGroup == content.closed_single_door.id) {
            val zone = CoordGrid(loc.coords.x and 7.inv(), loc.coords.z and 7.inv(), loc.coords.level)
            val stillShut = scope.findLocs(zone).any { it.coords == loc.coords && it.id == loc.id && it.shapeId == loc.shapeId }
            if (stillShut) {
                shutDoor = "step $stepIndex '${step.op}' left ${type.internalName} at ${loc.coords} shut (${reachDump()}; player ${player.coords}, last tick: ${scope.client.filterIsInstance<MessageGame>().map { it.message }})"
                log("step $stepIndex", shutDoor!!)
            }
        }
    }

    /**
     * Whether an OpU script for [obj] is bound to [npc] (its shown type or multinpc variant) by
     * type or as a type default. Not the inv_items T op: the inv-plugin bridge binds that for
     * every target, so it would always read true.
     */
    private fun npcUBound(npc: Npc, obj: UnpackedObjType): Boolean {
        val bus = scope.eventBus
        val multi = deps.npcUInteractions.multiNpc(npc.visType, player.vars)
        val types = listOfNotNull(npc.visType, multi)
        return types.any {
            bus.contains(NpcUEvents.Op::class.java, EventBus.composeLongKey(it.id, obj.id)) ||
                bus.contains(NpcUDefaultEvents.OpType::class.java, it.id.toLong())
        }
    }

    /** As [npcUBound], for a loc and its multiloc variant. */
    private fun locUBound(loc: BoundLocInfo, type: UnpackedLocType, obj: UnpackedObjType): Boolean {
        val bus = scope.eventBus
        val multi =
            deps.locUInteractions.multiLoc(loc, type, player.vars)?.let { scope.locTypes[it] }
        return listOfNotNull(type, multi).any {
            bus.contains(LocUEvents.Op::class.java, EventBus.composeLongKey(it.id, obj.id)) ||
                bus.contains(LocUDefaultEvents.OpType::class.java, it.id.toLong())
        }
    }

    private fun useOnNpc(step: PlaythroughStep.UseOnNpc) {
        val npc = npcFor(step.npc, step.at, scripted = step.scripted)
        // Done again after an interruption with the item already used up (a serum dose): the
        // npc it worked on is talked to instead.
        val held = player.inv.count(objType(step.obj))
        val before = firstAttempt?.items?.get(objType(step.obj).id) ?: 0
        if (lenientRedo && (held == 0 || held < before)) {
            val other = step.resumeObj
            if (other != null) {
                // The npc has no Talk-to (the Varrock mage): the quest's other item goes on.
                useOnNpc(PlaythroughStep.UseOnNpc(other, step.npc, step.at, step.options, true, null, step.scripted))
                return
            }
            val diagnosis = clickNpc(npc, "Talk-to")
            drive(step.options, expectDialogue = false) { diagnosis }
            return
        }
        requireVisible(npc, deps.npcInteractions.multiNpc(npc.visType, player.vars) ?: npc.visType, "Use ${step.obj}")
        val (type, slot) = heldSlot(step.obj)
        val hasTrigger = npcUBound(npc, type)
        beginAction()
        deps.npcTInteractions.interact(player, npc, components.inv_items, slot, type)
        drive(step.options, step.expectDialogue, closeAt = step.closeAt) {
            "${describe(npc)}: OpU trigger for ${step.obj} bound=$hasTrigger"
        }
    }

    private fun useOnLoc(step: PlaythroughStep.UseOnLoc) {
        val loc = locFor(step.loc, step.near, step.radius)
        relogWhen = step.relogWhen
        try {
            useOn(loc, step.obj, step.options, step.expectDialogue, step.closeAt, step.from, step.movesAway)
            if (relogWhen != null) fail("relogWhen never held during '${step.desc}'")
        } finally {
            relogWhen = null
        }
    }

    /** [PlaythroughStep.UseOnLoc.relogWhen] of the running step: checked every [drive] tick. */
    private var relogWhen: ((Player) -> Boolean)? = null

    private fun useOnEachLoc(step: PlaythroughStep.UseOnEachLoc) {
        val locs = allLocsFor(step.loc, step.near, step.radius)
        if (locs.size < step.expected) {
            fail(
                "found ${locs.size} '${step.loc}' within ${step.radius} of ${step.near}, " +
                    "expected at least ${step.expected}"
            )
        }
        for (loc in locs) {
            log("step $stepIndex each", "use ${step.obj} on ${step.loc} at ${loc.coords}")
            useOn(loc, step.obj, emptyList(), expectDialogue = false, closeAt = null)
        }
    }

    private fun useOn(
        loc: BoundLocInfo,
        obj: String,
        options: List<String>,
        expectDialogue: Boolean,
        closeAt: CloseAt?,
        from: CoordGrid? = null,
        movesAway: Boolean = false,
    ) {
        val (objType, slot) = heldSlot(obj)
        val type = scope.locTypes[loc]
        val hasTrigger = locUBound(loc, type, objType)
        if (from != null) {
            moveTo(from)
        } else {
            approach(loc.coords, loc.width, loc.length, loc.angleId, loc.shapeId, loc.forceApproachFlags)
        }
        beginAction()
        deps.locTInteractions.interact(player, loc, type, objType, components.inv_items, slot)
        if (from != null) {
            // Used from a distance: the ap trigger fires where the player stands; walking off
            // [from] means the op path was taken instead (no ap trigger fired). [movesAway]: the use
            // itself moves the player at once (Elid's rope), further than a tick's walk of two tiles.
            tick()
            val at = player.coords
            val carried = movesAway && (at.level != from.level || at.chebyshevDistance(from) > 2)
            if (at != from && !carried) {
                fail(
                    "use $obj on ${type.internalName ?: type.id} at ${loc.coords} from $from: the " +
                        "player walked to ${player.coords} (no ap trigger fired)"
                )
            }
        }
        drive(options, expectDialogue, closeAt = closeAt) {
            "loc ${type.internalName ?: type.id} at ${loc.coords}: OpU trigger for " +
                "$obj bound=$hasTrigger"
        }
    }

    private fun locOpFor(step: PlaythroughStep.LocOpFor) {
        val loc = locFor(step.loc, step.near, step.radius)
        val type = scope.locTypes[loc]
        val shown = deps.locInteractions.multiLoc(loc, type, player.vars)
        val shownType = if (shown != null) scope.locTypes[shown] else type
        val slot = opSlot(shownType.op.toList(), step.op)
        // A step done again after an interruption: the loc may have changed form (a pushed door is open).
        if (slot !in 1..5 && lenientRedo) throw RedoUnavailable("loc ${shownType.internalName ?: shownType.id} has no '${step.op}' op")
        if (slot !in 1..5) {
            fail("loc ${shownType.internalName ?: shownType.id} at ${loc.coords} has no '${step.op}' op (ops=${shownType.op.toList()})")
        }
        val traced = interactionOp(slot)
        traceOp = { PlaythroughTrace.locClaim(scope.eventBus, deps.locInteractions.opTrigger(player, loc, traced), player, loc, traced) }
        approach(loc.coords, loc.width, loc.length, loc.angleId, loc.shapeId, loc.forceApproachFlags)
        beginAction()
        with(scope) {
            when (slot) {
                1 -> player.opLoc1(loc)
                2 -> player.opLoc2(loc)
                3 -> player.opLoc3(loc)
                4 -> player.opLoc4(loc)
                else -> player.opLoc5(loc)
            }
        }
        val until = step.until
        var held = false
        var ran = 0
        for (tick in 1..step.ticks) {
            tick()
            ran = tick
            if (until != null && until(player)) {
                held = true
                break
            }
        }
        if (until != null && !held) fail("'${step.untilDesc}' never held within ${step.ticks} ticks of ${step.op}")
        // A walk click is ignored while the player is delayed (MoveGameClickHandler): wait for a free tick.
        var waited = 0
        while (player.isDelayed && waited < MAX_DELAY_WAIT) {
            tick()
            waited++
        }
        if (player.isDelayed) fail("still delayed $MAX_DELAY_WAIT ticks after ${step.op}; can't cancel it")
        with(scope) { player.clearPendingAction() }
        tick()
        log("step $stepIndex hold", "${step.op} ran $ran tick(s)" + (if (waited > 0) " (+$waited delayed)" else "") + ", cancelled")
    }

    private fun locOpUntil(step: PlaythroughStep.LocOpUntil) {
        val type = objType(step.obj)
        val attempt =
            PlaythroughStep.LocOp(
                step.loc,
                step.op,
                step.near,
                step.radius,
                emptyList(),
                expectDialogue = false,
            )
        for (tries in 1..step.attempts) {
            if (player.inv.count(type) == step.count) return
            log("step $stepIndex attempt", "$tries")
            locOp(attempt)
        }
        val held = player.inv.count(type)
        if (held != step.count) {
            fail(
                "still carrying $held x ${step.obj} (want ${step.count}) after " +
                    "${step.attempts} attempts; ${invSummary()}"
            )
        }
    }

    private fun locOpUntilAt(step: PlaythroughStep.LocOpUntilAt) {
        val attempt = PlaythroughStep.LocOp(step.loc, step.op, step.near, step.radius, emptyList(), expectDialogue = false, from = step.from)
        for (tries in 1..step.attempts) {
            if (player.coords == step.land) return
            log("step $stepIndex attempt", "$tries")
            locOp(attempt)
        }
        if (player.coords != step.land) fail("not at ${step.land} after ${step.attempts} attempts (at ${player.coords})")
    }

    private fun useOnHeld(step: PlaythroughStep.UseOnHeld) {
        val (first, firstSlot) = heldSlot(step.obj)
        val (second, secondSlot) = heldSlot(step.target)
        beginAction()
        launch {
            deps.heldUInteractions.interact(this, inv, first, firstSlot, second, secondSlot)
        }
        drive(step.options, step.expectDialogue) { "held use ${step.obj} -> ${step.target}" }
    }

    private fun heldSubOp(step: PlaythroughStep.HeldSubOp) {
        val (type, slot) = heldSlot(step.obj)
        val index = type.iop.indexOfFirst { it.equals(step.op, ignoreCase = true) }
        if (index !in 0..4) fail("${step.obj} has no ${step.op} op (iops=${type.iop.toList()})")
        val subs =
            when (index) {
                0 -> type.isubop1
                1 -> type.isubop2
                2 -> type.isubop3
                3 -> type.isubop4
                else -> type.isubop5
            }
        val subIndex = subs?.indexOfFirst { it.equals(step.subop, ignoreCase = true) } ?: -1
        if (subIndex < 0) fail("${step.obj} ${step.op} has no '${step.subop}' (subops=${subs?.toList()})")
        val packed = PlaythroughNames.component("inventory:items")
        beginAction()
        // The live gameframe keeps the inventory open in side3; the handler only dispatches
        // clicks on open overlays, and the headless player has none until we open it.
        if (!player.ui.containsOverlay(interfaces.inventory)) {
            with(scope) { player.ifOpenOverlay(interfaces.inventory, components.toplevel_target_side3) }
        }
        val message =
            IfSubOp(
                combinedId = CombinedId(packed ushr 16, packed and 0xFFFF),
                sub = slot,
                obj = type.id,
                op = HELD_BUTTON_OPS[index].slot,
                // The 243 client sends the sub-menu index 0-based (live-confirmed).
                subop = step.raw ?: subIndex,
            )
        scope.client.queue(deps.ifSubOp, message)
        drive(emptyList(), expectDialogue = false) { "${step.op} > ${step.subop} on ${step.obj}" }
    }

    /** Spell-on-item: the client's targeting sends the spell component onto the inventory slot. */
    private fun castOnHeld(step: PlaythroughStep.CastOnHeld) {
        val (type, slot) = heldSlot(step.obj)
        val spell = org.rsmod.game.ui.Component(PlaythroughNames.component(step.spell))
        beginAction()
        // IfButtonTHandler drops the packet unless both interfaces are open overlays (the live
        // gameframe has them in side6 / side3; the headless player has none until we open them).
        with(scope) {
            if (!player.ui.containsOverlay(interfaces.magic_spellbook)) {
                player.ifOpenOverlay(interfaces.magic_spellbook, components.toplevel_target_side6)
            }
            if (!player.ui.containsOverlay(interfaces.inventory)) {
                player.ifOpenOverlay(interfaces.inventory, components.toplevel_target_side3)
            }
            // The handler also needs the slot's Target event, which the live InvOpenScript sets
            // with the inventory (CI run 47748253371: the cast was dropped without it).
            player.ifSetEvents(
                components.inv_items,
                player.inv.indices,
                org.rsmod.game.type.interf.IfEvent.TgtCom,
                org.rsmod.game.type.interf.IfEvent.Target,
            )
        }
        val inv = components.inv_items.packed
        // The client's spell-on-item packet (spell component -> inventory slot), not a server event.
        val message =
            net.rsprot.protocol.game.incoming.buttons.IfButtonT(
                CombinedId(spell.packed ushr 16, spell.packed and 0xFFFF), -1, -1,
                CombinedId(inv ushr 16, inv and 0xFFFF), slot, type.id,
            )
        scope.client.queue(deps.ifButtonT, message)
        drive(emptyList(), expectDialogue = false) { "cast ${step.spell} on ${step.obj}" }
    }

    private fun heldOp(step: PlaythroughStep.HeldOp) {
        val (type, slot) = heldSlot(step.obj)
        val labels = step.op.split('|')
        val index = type.iop.indexOfFirst { iop -> labels.any { iop.equals(it, true) } }
        // The client shows "Drop" for an obj whose iop5 is unset (e.g. bat_bones: [Bury, ..., null]).
        val defaultDrop = type.iop.getOrNull(4) == null && labels.any { it.equals("Drop", true) }
        val op = if (index < 0 && defaultDrop) 5 else index + 1
        if (op !in 1..5) {
            fail("${step.obj} has no ${labels.joinToString("/")} op (iops=${type.iop.toList()})")
        }
        beginAction()
        if (step.click) {
            // The client's inventory click: HeldOpScript maps If op2..op7 (skipping op5, Use) to
            // HeldOp1..5, closes interfaces and refuses while busy, then runs the HeldOp script.
            val buttonOp = HELD_BUTTON_OPS[op - 1]
            val event = IfOverlayButton(player, components.inv_items, slot, type, buttonOp)
            if (!scope.eventBus.publish(event)) fail("no inv_items button handler (HeldOpScript)")
        } else launch {
            when (op) {
                1 -> opHeld1(slot)
                2 -> opHeld2(slot)
                3 -> opHeld3(slot)
                4 -> opHeld4(slot)
                else -> opHeld5(slot)
            }
        }
        if (!step.settle) {
            repeat(SETTLE_TICKS) { tick() }
            return
        }
        drive(step.options, step.expectDialogue, closeAt = step.closeAt) { "held op $op on ${step.obj}" }
    }

    private fun killForDrop(step: PlaythroughStep.KillForDrop) {
        val type = objType(step.obj)
        // What the kills left on the floor (CI 48400450746: 200 imps, no red bead): say what dropped.
        val seen = HashMap<Int, Int>()
        val deaths = ArrayList<CoordGrid>()
        for (kills in 1..step.maxKills) {
            val target = npcFor(step.npc, step.at)
            if (deaths.size < 5) deaths += target.coords
            kill(PlaythroughStep.Kill(step.npc, step.at))
            tick()
            zonesAround(step.at, step.radius).flatMap { deps.objRegistry.findAll(ZoneKey.from(it)) }.forEach { seen.merge(it.type, 1, Int::plus) }
            // The drop lands on the death tick or the next one.
            repeat(DROP_SETTLE_TICKS) {
                if (floorObj(type.id, step.at, step.radius)) {
                    log("step $stepIndex", "${step.obj} dropped after $kills ${step.npc} kill(s)")
                    pickUp(PlaythroughStep.PickUp(step.obj, step.at, step.radius, placeIfMissing = false))
                    return
                }
                tick()
            }
        }
        val names = seen.entries.sortedByDescending { it.value }.take(12).joinToString { (id, n) -> "${scope.objTypes.types[id]?.internalName ?: id}x$n" }
        fail("no ${step.obj} from ${step.maxKills} ${step.npc} kills near ${step.at}; first deaths at $deaths; floor tally (obj x kill-ticks seen): [$names]")
    }

    private fun floorObj(id: Int, near: CoordGrid, radius: Int): Boolean =
        zonesAround(near, radius).flatMap { deps.objRegistry.findAll(ZoneKey.from(it)) }.any {
            it.type == id && it.coords.level == near.level && it.coords.chebyshevDistance(near) <= radius
        }

    private fun kill(step: PlaythroughStep.Kill) {
        val npc = npcFor(step.npc, step.at, scripted = step.scripted)
        if (!step.harnessOnly) requireAttackOp(npc)
        beginAction()
        // Credit the player as the combat manager does, so the death has a hero (NpcKilledEvent).
        npc.heroPoints(player, KILL_DAMAGE)
        traceKill = "${describe(npc)} heroes=${npc.heroPoints.toMutableList()} (player uuid ${player.uuid}); hp=${npc.hitpoints}"
        with(scope) { npc.queueHit(player, 1, HitType.Typeless, KILL_DAMAGE) }
        repeat(KILL_TICKS) {
            tick()
            if (deps.npcList[npc.slotId] !== npc) {
                spawned.remove(step.npc)
                return
            }
        }
        fail(
            "${describe(npc)} did not die within $KILL_TICKS ticks of a $KILL_DAMAGE hit " +
                "(hp=${npc.hitpoints}; hp unchanged = the hit was never processed, a quest " +
                "hit modifier or an unhandled hit queue)"
        )
    }

    /**
     * A step may only click an npc a player can see: not one shown on the empty placeholder model
     * (vm_archaeologist1-6_npc_dummy, a hidden multinpc). REPORT-ONLY until the baseline is agreed
     * (2026-12-06): logs `STEP-INVISIBLE <quest>	<npc>	<op>`; `-Drsmod.stepVisibility=fail`
     * fails the step instead.
     */
    private fun requireVisible(npc: Npc, shown: UnpackedNpcType, op: String) {
        if (shown.models.any { it !in PLACEHOLDER_MODELS } && shown.op.any { it != null }) seenVisible(state()).add(npc.coords)
        if (shown.models.any { it !in PLACEHOLDER_MODELS }) return
        val what = "${describe(npc)} is invisible (models=${shown.models.toList()}); a player could not '$op' it"
        if (System.getProperty("rsmod.stepVisibility") == "fail") fail(what)
        println("STEP-INVISIBLE	${quest.name}	${shown.internalName ?: shown.id}	$op	$what")
    }

    /**
     * Kill steps inject the death hit directly, so without this a quest monster with no Attack op
     * passes (Biohazard's upstairs mourner spawned as the Talk-to-only mournerstew3).
     */
    private fun requireAttackOp(npc: Npc) {
        val shown = deps.npcInteractions.multiNpc(npc.visType, player.vars) ?: npc.visType
        requireVisible(npc, shown, "Attack")
        if (opSlot(shown.op.toList(), "Attack") !in 1..5) {
            fail("${describe(npc)} has no 'Attack' op (ops=${shown.op.toList()}); a player could not fight it")
        }
    }

    private fun spawnedNear(name: String, near: CoordGrid, radius: Int): Npc? {
        val id = PlaythroughNames.npc(name)
        return deps.npcList
            .filter { it.type.id == id && it.coords.level == near.level }
            .filter { abs(it.coords.x - near.x) <= radius && abs(it.coords.z - near.z) <= radius }
            .minByOrNull { abs(it.coords.x - near.x) + abs(it.coords.z - near.z) }
    }

    private fun hitSpawned(step: PlaythroughStep.HitSpawned) {
        val npc =
            spawnedNear(step.npc, step.near, step.radius)
                ?: fail("no live ${step.npc} within ${step.radius} of ${step.near} (the quest spawns it)")
        closeIdleModal()
        if (step.damage > 0) {
            requireAttackOp(npc)
            npc.heroPoints(player, step.damage)
            with(scope) { npc.queueHit(player, 1, HitType.Typeless, step.damage) }
            repeat(HIT_TICKS) { tick() }
        }
        if (deps.npcList[npc.slotId] !== npc) fail("${describe(npc)} died from a ${step.damage} hit")
        if (npc.hitpoints != step.expectHp) {
            fail("${describe(npc)} has ${npc.hitpoints} hp after a ${step.damage} hit, expected ${step.expectHp}")
        }
    }

    private fun killSpawned(step: PlaythroughStep.KillSpawned) {
        val npc =
            spawnedNear(step.npc, step.near, step.radius)
                ?: fail("no live ${step.npc} within ${step.radius} of ${step.near} (the quest spawns it)")
        requireAttackOp(npc)
        closeIdleModal()
        if (step.credit) npc.heroPoints(player, KILL_DAMAGE)
        traceKill = "${describe(npc)} credit=${step.credit} heroes=${npc.heroPoints.toMutableList()} (player uuid ${player.uuid}); hp=${npc.hitpoints}"
        with(scope) { npc.queueHit(player, 1, HitType.Typeless, KILL_DAMAGE) }
        val seen = ArrayList<String>()
        repeat(KILL_TICKS) {
            tick()
            seen += scope.client.filterIsInstance<MessageGame>().map { it.message }
            if (deps.npcList[npc.slotId] !== npc) {
                val mes = step.mes
                if (mes != null && seen.none { mes in it }) {
                    fail("${describe(npc)} died without the message \"$mes\"; messages: $seen")
                }
                // world 12-09 (DM step 108): a death that opens a dialogue leaves the player busy;
                // drive it to idle, as npcKilled does.
                drive(step.options, expectDialogue = false) { "after killing ${describe(npc)}" }
                return
            }
        }
        fail("${describe(npc)} did not die within $KILL_TICKS ticks of a $KILL_DAMAGE hit")
    }

    private fun expectNpc(step: PlaythroughStep.ExpectNpc) {
        val found = spawnedNear(step.npc, step.near, step.radius)
        if (step.present && found == null) {
            // What IS around (a follower that went missing after a relog, CI 48104549006 step 77).
            val around =
                deps.npcList
                    .filter { it.coords.level == player.coords.level && it.coords.chebyshevDistance(player.coords) <= 16 }
                    .joinToString { "${it.type.internalName}@${it.coords}" }
            fail("no live ${step.npc} within ${step.radius} of ${step.near}; player ${player.coords}, npcs within 16: [$around]; recent messages: ${recentMessages.toList()}")
        }
        if (!step.present && found != null) fail("${describe(found)} is still near ${step.near}")
    }

    private fun npcKilled(step: PlaythroughStep.NpcKilled) {
        // A sweep redo of a kill whose after-talk was closed: the player talks to the npc that replays it.
        if (lenientRedo && step.retalk != null) {
            execute(step.retalk)
            return
        }
        // scripted: kill the quest's OWN live spawn when there is one (blocks such as TempSpawns
        // credit by npc identity, as the live game does); otherwise stage one as before.
        val live = if (step.scripted) step.at?.let { spawnedNear(step.npc, it, KILL_LOOKUP) } else null
        val npc = live ?: npcFor(step.npc, step.at, scripted = step.scripted)
        beginAction()
        traceKill = "${describe(npc)}: NpcKilledEvent published directly (credit forced)"
        scope.eventBus.publish(NpcKilledEvent(npc, player))
        drive(emptyList(), expectDialogue = false) { "kill of ${describe(npc)}" }
    }

    /**
     * An interface click, as the client sends it; the open modal is left open for it. The packet
     * type follows the component's cache format, as the real client does: an old-style (if1)
     * component sends If1Button (no slot, no op, no if3 events), an if3 one If3Button.
     */
    private fun ifButtonD(step: PlaythroughStep.IfButtonD) {
        val packed = PlaythroughNames.component(step.component)
        if (player.ui.modals.isEmpty() && player.ui.overlays.isEmpty()) fail("no interface is open to drag on ${step.component}")
        lastActionState = state()
        scope.client.clearOutgoing()
        val id = CombinedId(packed ushr 16, packed and 0xFFFF)
        val message =
            net.rsprot.protocol.game.incoming.buttons.IfButtonD(
                id,
                step.fromSub,
                step.fromObj?.let { objType(it).id } ?: -1,
                id,
                step.toSub,
                step.toObj?.let { objType(it).id } ?: -1,
            )
        scope.client.queue(deps.ifButtonD, message)
        drive(emptyList(), expectDialogue = false) { "drag ${step.component} ${step.fromSub} -> ${step.toSub}" }
    }

    private fun ifButton(step: PlaythroughStep.IfButton) {
        val packed = PlaythroughNames.component(step.component)
        val comp = deps.componentTypes[org.rsmod.game.ui.Component(packed)]
        if (!comp.v3) {
            if1Button(step, packed, comp)
            return
        }
        // A spell click (Minigame Teleport): the live gameframe keeps the spellbook open in side6,
        // the headless player has none until we open it (as castOnObjFrom does).
        if (packed ushr 16 == interfaces.magic_spellbook.id && !player.ui.containsOverlay(interfaces.magic_spellbook)) {
            with(scope) { player.ifOpenOverlay(interfaces.magic_spellbook, components.toplevel_target_side6) }
            tick()
        }
        // A modal, or an overlay tab (the penguin emote tab): both take If3Button clicks.
        if (player.ui.modals.isEmpty() && player.ui.overlays.isEmpty()) fail("no interface is open to click ${step.component}")
        // The server drops a click on a button with no static or server-set events: fail here
        // instead of "state unchanged" later.
        val event = org.rsmod.game.type.interf.IfEvent.entries.first { it.name == "Op${step.op}" }
        val slot = if (step.sub < 0) 0 else step.sub
        val static = step.sub < 0 && comp.hasEvent(event)
        if (!static && !player.ui.hasEvent(comp, slot, event)) {
            fail("${step.component} has no op${step.op} events (needs ifSetEvents when the modal opens)")
        }
        lastActionState = state()
        scope.client.clearOutgoing()
        val message =
            If3Button(CombinedId(packed ushr 16, packed and 0xFFFF), step.sub, obj = step.obj?.let { objType(it).id } ?: -1, op = step.op)
        scope.client.queue(deps.if3Button, message)
        if (!step.settle) {
            repeat(SETTLE_TICKS) { tick() }
            return
        }
        drive(emptyList(), expectDialogue = false) { "click ${step.component}" }
    }

    /**
     * An if1 click (Dwarf Cannon's toolkit, Animal Magnetism's notes, the tanner): the client only
     * offers a menu entry, and sends If1Button, for if1 button types 1 (ok), 4 (toggle) and 5
     * (select). The packet carries just the component, so a slot or op on the step is a test bug.
     */
    private fun if1Button(step: PlaythroughStep.IfButton, packed: Int, comp: UnpackedComponentType) {
        if (comp.buttonType !in IF1_BUTTON_TYPES) {
            fail("${step.component} is an if1 buttontype ${comp.buttonType}: the client sends no If1Button for it")
        }
        if (step.sub >= 0 || step.op != 1) {
            fail("${step.component} is if1: its click has no slot or op (sub=${step.sub} op=${step.op})")
        }
        val interfaceType = deps.interfaceTypes[org.rsmod.game.ui.Component(packed)]
        if (!player.ui.containsModal(interfaceType) && !player.ui.containsOverlay(interfaceType)) {
            fail("${step.component}'s interface is not open; recent messages: ${recentMessages.toList()}")
        }
        lastActionState = state()
        scope.client.clearOutgoing()
        scope.client.queue(deps.if1Button, If1Button(CombinedId(packed ushr 16, packed and 0xFFFF)))
        drive(emptyList(), expectDialogue = false) { "if1 click ${step.component}" }
    }

    private fun unequip(step: PlaythroughStep.Unequip) {
        val type = objType(step.obj)
        val slot =
            player.worn.indices.firstOrNull { player.worn[it]?.id == type.id }
                ?: fail("not wearing ${step.obj}")
        closeIdleModal()
        launch { wornUnequip(slot) }
        tick()
        if (player.inv.count(type) == 0) fail("${step.obj} did not come off; ${invSummary()}")
        if (step.expectDialogue || step.options.isNotEmpty()) {
            drive(step.options, step.expectDialogue) { "unequip ${step.obj}" }
        }
    }

    /* Dialogue driver */

    /**
     * Advances one tick at a time (outgoing messages only live for one tick), continuing each
     * dialogue page and answering each menu with the next of [options], until the player is idle.
     * With [closeAfter], the dialogue is closed (as the client's close button does) once that many
     * pages have been answered; it must not reopen, and the player must settle. With [closeAt],
     * the dialogue is closed once every option is picked (after that many more pages, or at the
     * first box); later dialogue is driven as usual.
     */
    private fun drive(
        options: List<String>,
        expectDialogue: Boolean,
        closeAfter: Int? = null,
        closeAt: CloseAt? = null,
        chooser: ((List<String>) -> Int)? = null,
        initialLabels: List<String>? = null,
        walkOut: List<String> = emptyList(),
        diagnosis: () -> String,
    ) {
        val fallback = ArrayDeque(walkOut)
        var pagesAfterOptions = 0
        var interrupted = false
        val pending = ArrayDeque(options)
        val seen = ArrayList<String>()
        driveMessages = seen
        var sawDialogue = false
        var labels: List<String>? = initialLabels
        var idleTicks = 0
        var stuckTicks = 0
        var settled = false
        var pages = 0
        var closed = false
        var reopens = 0
        val hardCloseAfter = closeAfter
        val closeAfterPages = closeAfter ?: softCloseAfter
        val lenient = PlaythroughMode.lenientOptions || lenientRedo
        var firstPicks = 0
        heard.clear()
        heads.clear()
        // Tick 0 reads what a synchronously launched action (held ops) already wrote.
        for (tick in 0..MAX_TICKS) {
            if (tick > 0) tick()
            val cut = relogWhen
            if (cut != null && cut(player)) {
                relogWhen = null
                log("step $stepIndex relog", "logging out mid-action (state ${state()})")
                midRelog("relogWhen", restart = false)
                return
            }
            val texts = scope.client.filterIsInstance<MessageGame>().map { it.message }
            seen += texts
            heard += scope.client.filterIsInstance<IfSetText>().map { it.text }
            heads += scope.client.filterIsInstance<IfSetNpcHead>().map { it.npc }
            val menu =
                scope.client.filterIsInstance<RunClientScript>().lastOrNull {
                    it.id == CHATBOX_MULTI_SCRIPT || it.id == MENU_SCRIPT
                }
            if (menu != null) {
                labels = (menu.values.getOrNull(1) as? String)?.split('|')
                traceOffered = labels
            }
            // An "Enter amount:" count dialog: answered with the next `#<n>` option (default 1, a
            // wrong answer, for dialogue walks), through the real ResumePCountDialog handler.
            if (player.activeCoroutine?.isAwaiting(ResumePCountDialogInput::class) == true) {
                val count = pending.firstOrNull()?.takeIf { it.startsWith("#") }?.let { pending.removeFirst().drop(1).toInt() } ?: 1
                log("step $stepIndex count", "entered $count")
                scope.client.queue(deps.resumeCount, ResumePCountDialog(count))
                sawDialogue = true
                driveSawDialogue = true
                stuckTicks = 0
                idleTicks = 0
                continue
            }
            // A string input ("Enter a possible translation..."): answered with the next `$<text>`
            // option, through the real ResumePStringDialog handler.
            if (player.activeCoroutine?.isAwaiting(org.rsmod.api.player.input.ResumePStringDialogInput::class) == true) {
                val text = pending.firstOrNull()?.takeIf { it.startsWith("$") }?.let { pending.removeFirst().drop(1) }
                    ?: fail("a string input is open but no `\$<text>` option is queued")
                log("step $stepIndex string", "typed \"$text\"")
                scope.client.queue(deps.resumeString, net.rsprot.protocol.game.incoming.resumed.ResumePStringDialog(text))
                sawDialogue = true
                driveSawDialogue = true
                stuckTicks = 0
                idleTicks = 0
                continue
            }
            val dialogue = openDialogue()
            if (dialogue == null) {
                stuckTicks = 0
                idleTicks = if (isIdle()) idleTicks + 1 else 0
                // A dialogue that is expected but opens from a timer (MM1's zoo minder once the greegree is off) may
                // come a few ticks late: wait for it rather than settle. Only a step that would fail otherwise waits.
                val awaiting = expectDialogue && !sawDialogue && !lenientRedo && tick < EXPECTED_DIALOGUE_GRACE_TICKS
                if (idleTicks >= SETTLE_TICKS && !awaiting) {
                    settled = true
                    break
                }
                continue
            }
            idleTicks = 0
            if (expectDialogue && !sawDialogue && tick > 1) {
                // Visible in the step log: a dialogue the game opens late (a timer's) stays noticed.
                log("step $stepIndex dialogue", "opened after $tick ticks")
            }
            sawDialogue = true
            driveSawDialogue = true
            if (closed && softClosed && closeAfterPages != null && reopens < MAX_REOPENS) {
                // A scripted sequence (a chase, a cutscene) goes on to its next chat after the one the sweep
                // closed: the player closes each in turn. A chat that never stays closed hits the cap and fails.
                reopens++
                log("step $stepIndex close", "'${dialogue.name}' followed the closed chat; closed again ($reopens)")
                with(scope) { player.ifClose() }
                continue
            }
            if (closed) {
                fail(
                    "dialogue '${dialogue.name}' reopened after the close; last lines: " +
                        "${seen.takeLast(LINES_SHOWN)}"
                )
            }
            if (closeAfterPages != null && pages >= closeAfterPages) {
                log("step $stepIndex close", "closed '${dialogue.name}' after $pages page(s)")
                with(scope) { player.ifClose() }
                closed = true
                if (hardCloseAfter == null) softClosed = true
                continue
            }
            stuckTicks = if (texts.isNotEmpty() || menu != null) 0 else stuckTicks + 1
            if (stuckTicks > STUCK_TICKS) {
                fail(
                    "dialogue '${dialogue.name}' ignored the resume for $STUCK_TICKS ticks; " +
                        "last lines: ${seen.takeLast(LINES_SHOWN)}"
                )
            }
            if (closeAt != null && !interrupted && pending.isEmpty()) {
                val close =
                    when (closeAt) {
                        is CloseAt.AfterPages -> pagesAfterOptions >= closeAt.pages
                        is CloseAt.Box -> dialogue.name in BOX_DIALOGUES
                    }
                if (close) {
                    log("step $stepIndex interrupt", "closing '${dialogue.name}'")
                    with(scope) { player.ifClose() }
                    interrupted = true
                    stuckTicks = 0
                    continue
                }
            }
            pages++
            if (lenientRedo && !dialogue.menu) {
                log("step $stepIndex re-do page", "${dialogue.name}: ${texts.lastOrNull() ?: ""}")
            }
            if (!dialogue.menu) {
                if (pending.isEmpty()) pagesAfterOptions++
                resume(if (dialogue.name == "skillmulti") skillMultiSpaceButton() else dialogue.button, dialogue.sub)
                continue
            }
            val shown = labels ?: fail("a menu opened but its labels were never sent")
            if (chooser != null) {
                if (pages > WALK_MAX_PAGES) fail("LOOP: over $WALK_MAX_PAGES pages; menu $shown")
                val picked = chooser(shown)
                labels = null
                if (picked < 0) {
                    // Every option already taken and each loops back: the player closes the chat.
                    with(scope) { player.ifClose() }
                    closed = true
                    continue
                }
                resume(dialogue.button, picked + dialogue.firstSub)
                continue
            }
            if (lenient) {
                // Pick the first listed option this menu offers (the rest stay listed), one not
                // picked by an earlier re-talk of this step first (a question menu re-asked).
                val offered = pending.filter { labelIndex(shown, it) >= 0 }
                val pick =
                    (if (retalking) offered.firstOrNull { it !in redoPicked } else null)
                        ?: offered.firstOrNull()
                if (pick != null) {
                    pending.remove(pick)
                    if (retalking) redoPicked += pick
                    log("step $stepIndex menu", "picked \"$pick\" from $shown (lenient)")
                    labels = null
                    resume(dialogue.button, labelIndex(shown, pick) + dialogue.firstSub)
                    continue
                }
                // A re-talk after an interruption: a resume menu the plain run never sees.
                // Carry on with its first option, as a player picking up the conversation would.
                if (lenientRedo && firstPicks < MAX_FIRST_PICKS) {
                    firstPicks++
                    closes += "step $stepIndex re-talk offered none of the listed options, picked the first: $shown"
                    labels = null
                    resume(dialogue.button, dialogue.firstSub)
                    continue
                }
                log("step $stepIndex lenient", "no listed option in $shown; closing")
                with(scope) { player.ifClose() }
                closed = true
                continue
            }
            if (pending.isEmpty()) {
                val out = fallback.firstOrNull { labelIndex(shown, it) >= 0 }
                if (out != null) {
                    while (fallback.isNotEmpty() && fallback.removeFirst() != out) Unit
                    log("step $stepIndex menu", "walked out with \"$out\" from $shown")
                    labels = null
                    resume(dialogue.button, labelIndex(shown, out) + dialogue.firstSub)
                    continue
                }
            }
            // An option listed with ifOffered and absent from this menu: dropped, the next one is matched.
            while (pending.firstOrNull()?.startsWith(IF_OFFERED) == true && labelIndex(shown, pending.first()) < 0) {
                log("step $stepIndex menu", "not offered: \"${pending.first().removePrefix(IF_OFFERED)}\" in $shown")
                pending.removeFirst()
            }
            val want =
                pending.firstOrNull()
                    ?: if (botMode) throw BotMenuPending(shown)
                    else fail("a menu opened with no option left to pick; options seen: $shown")
            val index = labelIndex(shown, want)
            if (index < 0) {
                fail("option label not found: \"$want\"; options seen: $shown")
            }
            log("step $stepIndex menu", "picked \"$want\" from $shown")
            pending.removeFirst()
            labels = null
            resume(dialogue.button, index + dialogue.firstSub)
        }
        if (!settled) {
            fail(
                "never settled within $MAX_TICKS ticks (interaction=${player.interaction}, " +
                    "protected=${player.isModalButtonProtected}); last lines: " +
                    "${seen.takeLast(LINES_SHOWN)}"
            )
        }
        if (lenient) {
            if (lenientRedo && !sawDialogue) {
                log("step $stepIndex re-done", "no dialogue opened; messages: ${seen.takeLast(LINES_SHOWN)}")
            }
            return
        }
        if (expectDialogue && !sawDialogue) {
            val reach = if (seen.any { "can't reach" in it }) "; ${reachDump()}${shutDoor?.let { "; earlier: $it" } ?: ""}" else ""
            fail(
                "dialogue never opened; ${diagnosis()}; messages: ${seen.takeLast(LINES_SHOWN)}$reach"
            )
        }
        if (hardCloseAfter != null && !closed) {
            fail(
                "the dialogue ended after $pages page(s), before the close after $closeAfter; " +
                    "lines seen: ${seen.takeLast(LINES_SHOWN)}"
            )
        }
        if (pending.any { !it.startsWith(IF_OFFERED) } && !closed) {
            fail("options never offered: $pending; lines seen: ${seen.takeLast(LINES_SHOWN)}")
        }
        // A sweep close (softClosed) already closed it: the step's own close point was passed.
        if (closeAt != null && !interrupted && !(closed && softClosed)) {
            fail(
                "the dialogue ended before it could be closed (${closeAt.desc}, " +
                    "$pagesAfterOptions page(s) after the options)"
            )
        }
    }

    private fun labelIndex(shown: List<String>, listed: String): Int {
        val label = listed.removePrefix(IF_OFFERED)
        val exact = shown.indexOf(label)
        return if (exact >= 0) exact else shown.indexOfFirst { it.equals(label, ignoreCase = true) }
    }

    private class Pause(
        val name: String,
        val interf: InterfaceType,
        val button: ComponentType,
        val sub: Int,
        val menu: Boolean = false,
        /** The resume sub of a menu's first option: chat menus count from 1, `menu()` lists from 0. */
        val firstSub: Int = 1,
    )

    // Subcomponents match the if_events each dialogue enables (PlayerInterfaceExtensions).
    private fun pauses(): List<Pause> =
        listOf(
            Pause("chat_left", interfaces.chat_left, components.chat_left_pbutton, -1),
            Pause("chat_right", interfaces.chat_right, components.chat_right_pbutton, -1),
            Pause("messagebox", interfaces.messagebox, components.messagebox_pbutton, -1),
            Pause("objectbox", interfaces.obj_dialogue, components.objectbox_pbutton, 0),
            Pause(
                "objectbox_double",
                interfaces.double_obj_dialogue,
                components.objectbox_double_pbutton,
                -1,
            ),
            Pause("levelup", interfaces.levelup_display, components.levelup_continue, -1),
            Pause("chatmenu", interfaces.chatmenu, components.chatmenu_pbutton, 1, menu = true),
            // A main-modal `menu()` list (Sir Renitee's crests, ...): its labels come in script 217.
            Pause("menu", interfaces.menu, components.menu_list, 0, menu = true, firstSub = 0),
            skillMultiPause,
        )

    /**
     * A skill's "How many do you wish to make?" chatbox (skillmulti, e.g. Herblore's potions): the
     * first product, quantity 1 (the resume's sub is the quantity).
     */
    /**
     * The skillmulti slot a player would click: the first product they can make (Smelting lists every
     * bar, so slot a is greyed bronze when only gold ore is carried); slot a when nothing is recorded.
     */
    private fun skillMultiSpaceButton(): ComponentType {
        val slot = org.rsmod.api.player.ui.SkillMultiShown.firstAvailable(player) ?: 0
        val component = org.rsmod.game.ui.Component(PlaythroughNames.component("skillmulti:${'a' + slot}"))
        return deps.componentTypes[component]
    }

    private val skillMultiPause: Pause by lazy {
        val first = org.rsmod.game.ui.Component(PlaythroughNames.component("skillmulti:a"))
        Pause("skillmulti", deps.interfaceTypes[first], deps.componentTypes[first], 1)
    }

    private fun openDialogue(): Pause? {
        val known = pauses().firstOrNull { player.ui.containsModal(it.interf) }
        if (known != null) return known
        if (player.ui.getModalOrNull(components.chatbox_chatmodal) != null) {
            fail("an unsupported chatbox dialogue is open (modals=${player.ui.modals.values})")
        }
        return null
    }

    private fun pauseButton(step: PlaythroughStep.PauseButton) {
        val packed = PlaythroughNames.component(step.component)
        val message = ResumePauseButton(CombinedId(packed ushr 16, packed and 0xFFFF), step.sub)
        scope.client.queue(deps.resumePauseButton, message)
        repeat(PAUSE_TICKS) { tick() }
    }

    private fun resume(button: ComponentType, sub: Int) {
        val message = ResumePauseButton(CombinedId(button.interfaceId, button.component), sub)
        scope.client.queue(deps.resumePauseButton, message)
    }

    private fun isIdle(): Boolean = player.interaction == null && !player.isModalButtonProtected

    /** Like a client click: dismiss an idle modal (e.g. the quest scroll) before the next op. */
    private fun pickUp(step: PlaythroughStep.PickUp) {
        val type = objType(step.obj)
        val found =
            zonesAround(step.near, step.radius)
                .flatMap { deps.objRegistry.findAll(ZoneKey.from(it)) }
                .filter { it.type == type.id }
                .minByOrNull { it.coords.chebyshevDistance(step.near) }
        if (found == null && !step.placeIfMissing) fail("no ${step.obj} on the floor within ${step.radius} of ${step.near}")
        val obj =
            found
                ?: run {
                    log("step $stepIndex WARN", "no ${step.obj} within ${step.radius} of ${step.near}; placing one")
                    deps.objRepo.add(type, step.near, PICKUP_DURATION)
                }
        // The engine reaches objs with a 1x1 rectangle (BoundValidator.touches(Obj): CENTREPIECE_STRAIGHT):
        // on a blocked tile (an item on a table) only an orthogonal neighbour without the facing wall
        // works. The default shape (-1) never reached, so the runner stood on a walled tile (Giant Dwarf).
        val from = step.from
        if (from != null && !strict) {
            scope.allocZoneCollision(from)
            with(scope) { player.teleport(from) }
            tick()
        } else {
            approach(obj.coords, 1, 1, shape = LocShapeConstants.CENTREPIECE_STRAIGHT)
        }
        val before = player.inv.count(type)
        beginAction()
        with(scope) { player.opObj3(obj) }
        drive(emptyList(), expectDialogue = false) {
            "take ${step.obj} at ${obj.coords} (held before: $before, after: ${player.inv.count(type)})"
        }
    }

    private fun beginAction() {
        lastActionState = state()
        closeIdleModal()
        // Only what the action itself writes is inspected (a held op can open a menu at once).
        scope.client.clearOutgoing()
    }

    private fun closeIdleModal() {
        if (!player.isModalButtonProtected && player.ui.modals.isNotEmpty()) {
            with(scope) { player.ifClose() }
        }
    }

    /* Probe (SharedNpcTalkTest) */

    private fun probe(step: PlaythroughStep.Probe) {
        val before = state()
        try {
            step.block(probeAccess)
        } finally {
            probeAccess.reset()
            player.setQuestState(quest, before)
        }
    }

    private val probeAccess =
        object : PlaythroughProbe {
            override fun reset() {
                closeIdleModal()
                with(scope) { player.ifClose() }
                // A probe loads only quest scripts, so ShopScript's on-close (which un-caches the
                // shop's shared inv) never runs: the next shop open threw on every later click.
                player.openedShop?.let { shop ->
                    player.stopInvTransmit(shop.inv)
                    player.openedShop = null
                }
                with(scope) { player.clearInv() }
                settleAfterClose()
            }

            override fun setState(quest: org.rsmod.content.quests.framework.QuestDef, state: Int) {
                player.setQuestState(quest, state)
            }

            override fun stateOf(quest: org.rsmod.content.quests.framework.QuestDef): Int =
                player.questState(quest)

            override fun maxStats() {
                // "Every requirement met" includes quest points (Wanted! needs 32): stats alone
                // left Tiffy's start hidden.
                setQuestPoints(MAX_QUEST_POINTS)
                for (type in deps.statTypes.types.values) {
                    if (type.unreleased) continue
                    val level = runCatching { type.maxLevel }.getOrDefault(MAX_STAT_LEVEL)
                    with(scope) {
                        player.setBaseLevel(type, level)
                        player.setCurrentLevel(type, level)
                    }
                }
            }

            override fun runSetup(step: PlaythroughStep) = execute(step)

            override fun talkOnce(npc: String): org.rsmod.content.quests.framework.QuestTalk.Dispatch? {
                // Lenient like walkPaths: a counter / barrier npc (npc_barriers.tsv) reads as walled
                // in by the strict reach check; the probe only needs the talk to dispatch.
                lenientReach = true
                val target = try { npcFor(npc, null, lenient = true) } finally { lenientReach = false }
                val shown = deps.npcInteractions.multiNpc(target.visType, player.vars) ?: target.visType
                if (opSlot(shown.op.toList(), "Talk-to") !in 1..5) return null
                org.rsmod.content.quests.framework.QuestTalk.clearLastDispatch()
                clickNpc(target, "Talk-to")
                try {
                    drive(emptyList(), expectDialogue = false, chooser = { -1 }) { "probe $npc" }
                } catch (e: PlaythroughFailure) {
                    // The dispatch is already recorded; a chat that misbehaves after the close is
                    // DialogueTreeWalkTest's to report.
                    log("probe", "talk to $npc: ${e.message?.lines()?.first()}")
                }
                return org.rsmod.content.quests.framework.QuestTalk.lastDispatch
            }

            override fun anyPathMoves(
                npc: String,
                quest: org.rsmod.content.quests.framework.QuestDef,
                maxPaths: Int,
                restore: () -> Unit,
            ): Boolean = walkPaths(npc, quest, maxPaths, restore)

            override fun walkForced(
                npc: String,
                quest: org.rsmod.content.quests.framework.QuestDef,
                maxPaths: Int,
                restore: () -> Unit,
            ): ForcedWalk {
                val sections = LinkedHashSet<Pair<org.rsmod.content.quests.framework.QuestDialogue, String>>()
                org.rsmod.content.quests.framework.QuestTalk.forced = quest.name
                org.rsmod.content.quests.framework.QuestDialogue.recorder = { d, title -> sections += d to title }
                try {
                    val moved = walkPaths(npc, quest, maxPaths, restore)
                    return ForcedWalk(sections.toList(), moved)
                } finally {
                    org.rsmod.content.quests.framework.QuestTalk.forced = null
                    org.rsmod.content.quests.framework.QuestDialogue.recorder = null
                }
            }

            private fun walkPaths(
                npc: String,
                quest: org.rsmod.content.quests.framework.QuestDef,
                maxPaths: Int,
                restore: () -> Unit,
            ): Boolean {
                val queue = ArrayDeque<List<Int>>()
                queue += emptyList<Int>()
                val explored = HashSet<String>()
                var paths = 0
                while (queue.isNotEmpty() && paths < maxPaths) {
                    val prefix = queue.removeFirst()
                    paths++
                    reset()
                    restore()
                    val start = player.questState(quest)
                    val menus = ArrayList<List<String>>()
                    val taken = ArrayList<Int>()
                    val usedHere = HashSet<String>()
                    try {
                        val target = npcFor(npc, null)
                        val shown = deps.npcInteractions.multiNpc(target.visType, player.vars) ?: target.visType
                        if (opSlot(shown.op.toList(), "Talk-to") !in 1..5) return false
                        clickNpc(target, "Talk-to")
                        drive(emptyList(), expectDialogue = false, chooser = { labels ->
                            val depth = menus.size
                            val sig = labels.joinToString("|")
                            val pick =
                                if (depth < prefix.size) {
                                    prefix[depth].coerceAtMost(labels.lastIndex)
                                } else {
                                    labels.indices.firstOrNull { "$sig#$it" !in usedHere } ?: -1
                                }
                            if (pick >= 0) {
                                usedHere += "$sig#$pick"
                                explored += "$sig#$pick"
                                menus += labels
                                taken += pick
                            }
                            pick
                        }) { "probe walk $npc" }
                    } catch (e: PlaythroughFailure) {
                        // A broken branch is DialogueTreeWalkTest's to report; try the next path.
                    }
                    if (player.questState(quest) != start) return true
                    for (depth in prefix.size until menus.size) {
                        val sig = menus[depth].joinToString("|")
                        for (alt in menus[depth].indices) {
                            if (!explored.add("$sig#$alt")) continue
                            queue += taken.take(depth) + alt
                        }
                    }
                }
                return false
            }
        }

    /* Dialogue tree walk */

    private fun walkTalk(step: PlaythroughStep.WalkTalk) {
        walkVarps = step.varps
        val npcs = step.npc?.let(::listOf) ?: questNpcs()
        if (npcs.isEmpty()) fail("no quest npcs bound via QuestTalk to walk")
        val states = step.states ?: questStates()
        val inv = player.inv.indices.mapNotNull { player.inv[it] }
        val problems = ArrayList<String>()
        var conversations = 0
        for (state in states) {
            for (npc in npcs) {
                conversations += walkNpc(npc, state, inv, step.maxPaths, problems)
            }
        }
        if (step.npc == null) problems += baseBindingProblems(npcs, states, inv)
        restoreFor(states.first(), inv)
        log("step $stepIndex walk", "$conversations conversations, ${problems.size} problem(s)")
        if (problems.isNotEmpty()) {
            fail("dialogue walk: ${problems.size} problem(s):\n" + problems.joinToString("\n"))
        }
    }

    /** Breadth-first over option paths; each (menu, option) pair is explored once per state. */
    private fun walkNpc(
        name: String,
        state: Int,
        held: List<org.rsmod.game.inv.InvObj>,
        maxPaths: Int,
        problems: MutableList<String>,
    ): Int {
        val queue = ArrayDeque<List<Int>>()
        queue += emptyList<Int>()
        val explored = HashSet<String>()
        var paths = 0
        while (queue.isNotEmpty() && paths < maxPaths) {
            val prefix = queue.removeFirst()
            paths++
            restoreFor(state, held)
            val menus = ArrayList<List<String>>()
            val taken = ArrayList<Int>()
            val usedHere = HashSet<String>()
            try {
                // Lenient: a quest npc with no world spawn (the quest spawns it) is staged.
                lenientReach = true
                val npc = try { npcFor(name, null, lenient = true) } finally { lenientReach = false }
                // Op-less at this stage (a multinpc's hidden form): nothing to walk.
                val shown = deps.npcInteractions.multiNpc(npc.visType, player.vars) ?: npc.visType
                if (opSlot(shown.op.toList(), "Talk-to") !in 1..5) continue
                clickNpc(npc, "Talk-to")
                drive(emptyList(), expectDialogue = false, chooser = { shown ->
                    val depth = menus.size
                    val sig = shown.joinToString("|")
                    val pick =
                        if (depth < prefix.size) {
                            prefix[depth].coerceAtMost(shown.lastIndex)
                        } else {
                            // Past the prefix: an option not yet used in this conversation (so a
                            // menu that loops back is left, not re-picked forever), else the last.
                            shown.indices.firstOrNull { "$sig#$it" !in usedHere } ?: -1
                        }
                    if (pick >= 0) {
                        usedHere += "$sig#$pick"
                        explored += "$sig#$pick"
                        menus += shown
                        taken += pick
                    }
                    pick
                }) { "walk $name" }
            } catch (e: PlaythroughFailure) {
                problems += "state $state $name: ${e.message?.lines()?.first()?.substringAfter("quest npc: ")} | route ${route(menus, taken).take(400)}"
                continue
            } catch (e: Throwable) {
                problems += "state $state $name: CRASH $e | route ${route(menus, taken).take(400)}"
                continue
            }
            for (depth in prefix.size until menus.size) {
                val sig = menus[depth].joinToString("|")
                for (alt in menus[depth].indices) {
                    if (!explored.add("$sig#$alt")) continue
                    queue += taken.take(depth) + alt
                }
            }
        }
        return paths
    }

    private fun route(menus: List<List<String>>, taken: List<Int>): String =
        if (taken.isEmpty()) "(no menu)"
        else taken.indices.joinToString(" > ") { "\"${menus[it].getOrNull(taken[it])}\"" }

    /** The current walk's [PlaythroughStep.WalkTalk.varps], set again before every path. */
    private var walkVarps: Map<String, Int> = emptyMap()

    private fun restoreFor(state: Int, held: List<org.rsmod.game.inv.InvObj>) {
        closeIdleModal()
        with(scope) { player.ifClose() }
        player.setQuestState(quest, state)
        for ((name, value) in walkVarps) {
            val type = deps.varpTypes[PlaythroughNames.varp(name)] ?: fail("no varp type '$name'")
            VarPlayerIntMapSetter.set(player, type, value)
        }
        with(scope) { player.clearInv() }
        val types = held.mapNotNull { obj -> scope.objTypes.types[obj.id]?.let { it to obj.count } }
        if (types.isNotEmpty()) launch { for ((type, count) in types) invAdd(inv, type, count) }
    }

    /**
     * Npcs this quest talks through (QuestAudit): QuestTalk binds for the quest, plus Talk-to ops
     * bound from the quest's own package (quests that bind Talk-to directly, e.g. Waterfall).
     */
    private fun questNpcs(): List<String> {
        val pkg = quest.definedIn + "."
        return org.rsmod.content.quests.framework.QuestAudit.binds()
            .filter { it.kind == org.rsmod.content.quests.framework.QuestAudit.Kind.Npc }
            .filter { bind ->
                bind.quest == quest.name ||
                    (bind.site.startsWith(pkg) && bind.use.contains("Talk-to", ignoreCase = true))
            }
            .mapNotNull { it.name }
            .distinct()
    }

    /**
     * 0, every `const val` Int in 1..complete that the quest's plugin classes declare (their state
     * constants), and the end state.
     */
    private fun questStates(): List<Int> {
        val found = sortedSetOf(0, quest.complete)
        for (script in playthrough.scripts) {
            val classes = listOf(script.java) + script.java.declaredClasses.toList()
            for (cls in classes) {
                for (field in cls.declaredFields) {
                    if (!java.lang.reflect.Modifier.isStatic(field.modifiers)) continue
                    if (field.type != Int::class.javaPrimitiveType) continue
                    if (!java.lang.reflect.Modifier.isFinal(field.modifiers)) continue
                    val value = runCatching { field.isAccessible = true; field.getInt(null) }.getOrNull()
                    if (value != null && value in 1..quest.complete) found += value
                }
            }
        }
        return found.toList()
    }

    /**
     * The world spawns a multinpc's op-less BASE, and clicks arrive on the base id: Talk-to bound
     * only on the children never runs (Reldo, Imp Catcher's wizard). For every world-spawned base
     * whose variants include one of [npcs], at each state, the click must reach a listener.
     */
    private fun baseBindingProblems(
        npcs: List<String>,
        states: List<Int>,
        held: List<org.rsmod.game.inv.InvObj>,
    ): List<String> {
        val childIds = npcs.mapNotNull { PlaythroughNames.npcOrNull(it) }.toSet()
        val bases =
            WorldNpcSpawns.byNpc.keys
                .mapNotNull { name -> PlaythroughNames.npcOrNull(name)?.let { scope.npcTypes.types[it] } }
                .filter { type -> type.multiNpc.any { (it.toInt() and 0xFFFF) in childIds } }
                .distinctBy { it.id }
        val out = ArrayList<String>()
        for (base in bases) {
            for (state in states) {
                restoreFor(state, held)
                scope.allocZoneCollision(STAGING.translateX(3))
                val npc = scope.spawnNpc(STAGING.translateX(3), base)
                val shown = deps.npcInteractions.multiNpc(npc.visType, player.vars) ?: npc.visType
                val slot = opSlot(shown.op.toList(), "Talk-to")
                if (slot !in 1..5) continue
                val diagnosis = npcDiagnosis(npc, slot, "Talk-to")
                if ("published under the spawned npc's id" in diagnosis) {
                    out += "state $state: world-spawned base ${base.internalName}: $diagnosis"
                    break
                }
            }
        }
        return out
    }

    /* Targets */

    /**
     * The [name] npc, approached (or, with [from], clicked from that tile). Spawned where the world
     * spawns it, as [locFor] copies the real map's loc: the toml spawn of [name], or of a multinpc
     * base whose variants include it, within [NPC_SPAWN_RADIUS] of [at] (anywhere if null: the
     * one nearest the player). The BASE is spawned there, so the op resolves through the multinpc
     * exactly as for a client. No such spawn fails the step (the runner used to spawn whatever type
     * the test named at `at`, so a test could talk to an npc the client never shows there).
     * [scripted]: the quest spawns it; staged at [at] / next to the player, unchecked. [lenient]
     * (dialogue walks): staged with a WARN instead of failing.
     */
    /** Spawns [step]'s world npc without moving the player (npcFor approaches it: a jump scripts see). */
    private fun stageWorldNpc(step: PlaythroughStep.WorldNpc) {
        if (spawned[step.npc]?.takeIf { deps.npcList[it.slotId] === it } == null) {
            spawned[step.npc] = spawnFor(step.npc, step.at, scripted = false, lenient = false)
        }
    }

    private fun npcFor(
        name: String,
        at: CoordGrid?,
        scripted: Boolean = false,
        from: CoordGrid? = null,
        lenient: Boolean = false,
    ): Npc {
        // Reuse the npc this run already spawned only near the step's tile: one npc id can stand
        // in two places (Bone Voyage's sawmill operator: Varrock, then the Woodcutting Guild).
        val existing =
            spawned[name]?.takeIf {
                deps.npcList[it.slotId] === it &&
                    (at == null || (it.coords.level == at.level && it.coords.chebyshevDistance(at) <= NPC_SPAWN_RADIUS))
            }
        val npc = existing ?: spawnFor(name, at, scripted, lenient).also { spawned[name] = it }
        if (from != null) {
            copyRealWalls(npc.coords, npc.size, from)
            standFrom(from, describe(npc))
        } else {
            approachNpc(npc)
        }
        return npc
    }

    /**
     * Copies the real map's walls (bars, railings, fences) between [at] (a [size] footprint) and
     * [from] into the test world, which has none, so a click from [from] meets the same edge as a
     * live client (TGV's Tracker gnome 2: only an ap trigger reaches him across the railing).
     */
    private fun copyRealWalls(at: CoordGrid, size: Int, from: CoordGrid) {
        val registry = mapLocs ?: return
        val minX = minOf(at.x, from.x) - 1
        val maxX = maxOf(at.x + size - 1, from.x) + 1
        val minZ = minOf(at.z, from.z) - 1
        val maxZ = maxOf(at.z + size - 1, from.z) + 1
        val zones = zonesAround(at, maxOf(maxX - minX, maxZ - minZ))
        val placed = zones.flatMap { scope.findLocs(it) }.map { it.coords to it.shapeId }.toHashSet()
        zones
            .flatMap { registry.findAll(ZoneKey.from(it)) }
            .filter { it.coords.level == at.level && it.shapeId in WALL_SHAPES }
            .filter { it.coords.x in minX..maxX && it.coords.z in minZ..maxZ }
            // A zone the strict walker loaded already has its real walls; one missing now was
            // removed by a script (an opened door) and must stay gone.
            .filter { walker?.isLoaded(it.coords) != true }
            .filter { (it.coords to it.shapeId) !in copiedMapLocs && placed.add(it.coords to it.shapeId) }
            .forEach {
                copiedMapLocs += it.coords to it.shapeId
                scope.placeMapLoc(it.coords, locType(it.id), it.shape, it.angle)
            }
    }

    private fun spawnFor(name: String, at: CoordGrid?, scripted: Boolean, lenient: Boolean): Npc {
        val type = scope.npcTypes.types[PlaythroughNames.npc(name)] ?: fail("no npc type '$name'")
        val real = if (scripted) null else worldSpawnFor(name, type.id, at, lenient)
        if (real != null) {
            val (base, coords) = real
            val key = base.id to coords
            worldSpawned[key]?.takeIf { deps.npcList[it.slotId] === it }?.let { return it }
            if (base.id != type.id) {
                log("step $stepIndex", "'$name' is shown by the world-spawned base ${base.internalName} at $coords")
            }
            prepareZone(coords)
            return scope.spawnNpc(coords, base).also { worldSpawned[key] = it }
        }
        // Strict mode: a quest-spawned npc appears where the step says, or beside the player
        // (not back at the staging tile, which the player would have to walk to).
        val coords = at ?: if (strict) player.coords.translateX(1) else STAGING.translateX(2)
        if (strict) log("step $stepIndex WARN", "npc '$name' is quest-spawned (not a world spawn); staged at $coords")
        prepareZone(coords)
        return scope.spawnNpc(coords, type)
    }

    /** Every world spawn (toml) with its type. */
    private val worldSpawnTypes: List<Pair<UnpackedNpcType, CoordGrid>> by lazy {
        WorldNpcSpawns.all.mapNotNull { spawn ->
            val id = PlaythroughNames.npcOrNull(spawn.npc) ?: return@mapNotNull null
            scope.npcTypes.types[id]?.let { it to spawn.coords }
        }
    }

    private val showingCache = HashMap<Int, List<Pair<UnpackedNpcType, CoordGrid>>>()

    /** World spawns of [id] itself or of a multinpc base that can show it. */
    private fun spawnsShowing(id: Int): List<Pair<UnpackedNpcType, CoordGrid>> =
        showingCache.getOrPut(id) {
            worldSpawnTypes.filter { (type, _) ->
                type.id == id ||
                    type.multiNpcDefault == id ||
                    type.multiNpc.any { (it.toInt() and 0xFFFF) == id }
            }
        }

    private fun worldSpawnFor(
        name: String,
        id: Int,
        at: CoordGrid?,
        lenient: Boolean,
    ): Pair<UnpackedNpcType, CoordGrid>? {
        val showing = spawnsShowing(id)
        val centre = at ?: player.coords
        fun distance(coords: CoordGrid): Int =
            (if (coords.level != centre.level) DIFFERENT_LEVEL else 0) + coords.chebyshevDistance(centre)
        // Two bases can show one child at different var values (Fenkenstrain's Gardener Ghost: the
        // world's follower base at 1, the quest's stationary base at 0): the one showing it NOW wins.
        fun hidden(base: UnpackedNpcType): Int =
            if (base.id == id || deps.npcInteractions.multiNpc(base, player.vars)?.id == id) 0 else 1
        val pick =
            if (at != null) {
                showing
                    .filter { (_, c) -> c.level == at.level && c.chebyshevDistance(at) <= NPC_SPAWN_RADIUS }
                    .minWithOrNull(compareBy({ hidden(it.first) }, { it.second.chebyshevDistance(at) }))
            } else {
                showing.minWithOrNull(compareBy({ hidden(it.first) }, { distance(it.second) }))
            }
        if (pick != null) return pick
        val nearest = showing.minByOrNull { (_, c) -> distance(c) }
        val where = if (at != null) "near $at (within $NPC_SPAWN_RADIUS, same level)" else "anywhere"
        val hint =
            if (nearest != null) {
                "nearest real spawn of $name (or of a base showing it) is " +
                    "${nearest.first.internalName} at ${nearest.second}"
            } else {
                "there is no toml spawn of $name or of a multinpc base showing it"
            }
        // No world spawn of it anywhere: the quest spawns it (a boss, a summoned npc), staged as
        // before. Only a type the world does spawn, but elsewhere, is a wrong `at` / spawn.
        if (lenient || nearest == null) {
            log("step $stepIndex WARN", "npc '$name' is not world-spawned $where; $hint; staging it")
            return null
        }
        fail(
            "npc '$name' is not world-spawned $where; $hint " +
                "(fix `at` or the spawn, or scripted = true if the quest spawns it)"
        )
    }

    /** Stands on [from] (a step's `from`: talking across bars or a counter) without approaching. */
    private fun standFrom(from: CoordGrid, target: String) {
        val real = realCollision
        if (real != null && real.isZoneAllocated(from.x, from.z, from.level) && !walkable(real, from)) {
            fail("from $from (to reach $target) is not a walkable tile in the real map")
        }
        closeIdleModal()
        if (strict) {
            strictWalk(StrictGoal(from, exact = true, desc = "$from (to reach $target)"))
        } else {
            scope.allocZoneCollision(from)
            with(scope) { player.teleport(from) }
            tick()
        }
        if (player.coords != from) fail("could not stand at $from to reach $target")
    }

    /** A step's `from` tile: walked to in strict mode, else stood on directly. */
    private fun moveTo(from: CoordGrid) {
        if (strict) {
            closeIdleModal()
            strictWalk(StrictGoal(from, exact = true))
            return
        }
        with(scope) { player.teleport(from) }
        tick()
    }

    /**
     * Next to [npc] by the engine's npc reach (exclusive rectangle, shape -2). It used shape -1
     * (no strategy: "reached" only when standing on the npc), so every ring tile failed the
     * reach check and the first walkable one won, sometimes across a wall: CANT-REACH for the
     * sawmill operator, Eohric, tracker2 and Jorral (all indoors behind a wall line).
     */
    private fun approachNpc(npc: Npc) =
        approach(npc.coords, npc.size, npc.size, shape = NPC_REACH_SHAPE, npcTarget = true)

    /** Dialogue walks: a walled-in npc is a WARN (the walk tests dialogue, not reach). */
    private var lenientReach = false

    /**
     * Finds the [name] loc within [radius] of [near]: first in the test world (placed earlier or
     * changed by a script), then in the real map (copied into the test world with its shape and
     * angle), else places it at [near] (logged as a warning). A multiloc whose variants include
     * [name] matches too, as that is what the map holds.
     */
    private fun locFor(name: String, near: CoordGrid, radius: Int): BoundLocInfo {
        // "a|b|c": any of these (a loc a script changes stage by stage, e.g. Mort'ton's temple
        // walls templewall_base -> templewall_1..10); the first is the real map's / stand-in.
        val names = name.split('|')
        val id = PlaythroughNames.loc(names.first())
        val zones = zonesAround(near, radius)
        val local =
            names.firstNotNullOfOrNull { alt ->
                closest(near, radius, PlaythroughNames.loc(alt), zones.flatMap { scope.findLocs(it) })
            }
        if (local != null) return BoundLocInfo(local, scope.locTypes[local])

        val registry = mapLocs
        val real =
            if (registry != null) {
                closest(near, radius, id, zones.flatMap { registry.findAll(ZoneKey.from(it)) })
            } else {
                null
            }
        if (real != null) {
            val type = locType(real.id)
            copiedMapLocs += real.coords to real.shapeId
            return scope.placeMapLoc(real.coords, type, real.shape, real.angle)
        }
        // Name the nearest real one (any level, 96 tiles) so a wrong `near` is a one-line fix
        // (Waterfall's chest was 26 tiles west of the ladder the test searched around).
        val nearest =
            registry?.let { reg ->
                (0..3)
                    .asSequence()
                    .map { CoordGrid(near.x, near.z, it) }
                    .mapNotNull { centre ->
                        closest(centre, WIDE_RADIUS, id, zonesAround(centre, WIDE_RADIUS).flatMap {
                            reg.findAll(ZoneKey.from(it))
                        })
                    }
                    .minByOrNull { abs(it.coords.x - near.x) + abs(it.coords.z - near.z) }
            }
        // A real one nearby means the step's coords are wrong: placing a stand-in there hid that
        // (Waterfall's chest and crate "worked" but never gave their items).
        if (nearest != null) {
            fail("loc '$name' not within $radius of $near; the nearest real one is at ${nearest.coords}")
        }
        // Not in the cache map anywhere near: in the live game nothing is there unless a script
        // spawns it, which the test world would already hold (Monk's Friend's stone circle ladder
        // and Rag and Bone Man's removed pot-boiler both "worked" here as stand-ins while Ryan saw
        // nothing). Known offenders are in [STAND_IN_BASELINE], which only shrinks.
        if ("${quest.name}\t$name" !in standInBaseline) {
            fail(
                "loc '$name' is not in the real map within $WIDE_RADIUS of $near and no script placed " +
                    "it: the client shows nothing there. Spawn it in the quest script, use the real " +
                    "loc, or placeLoc() it if the quest itself adds it"
            )
        }
        log(
            "step $stepIndex WARN",
            "loc '$name' not in the real map within $WIDE_RADIUS of $near; placing it there (baseline)",
        )
        return scope.placeMapLoc(near, locType(id))
    }

    private fun closest(
        near: CoordGrid,
        radius: Int,
        id: Int,
        locs: Sequence<LocInfo>,
    ): LocInfo? =
        locs
            .filter { it.coords.level == near.level && it.coords.chebyshevDistance(near) <= radius }
            .filter { matches(it.id, id) }
            .minByOrNull { it.coords.chebyshevDistance(near) }

    /**
     * Every [name] loc within [radius] of [near], closest first: the test world's, then the real
     * map's (copied into the test world). None is placed when the map has none.
     */
    private fun allLocsFor(name: String, near: CoordGrid, radius: Int): List<BoundLocInfo> {
        val id = PlaythroughNames.loc(name)
        val zones = zonesAround(near, radius).toList()
        val local = within(near, radius, id, zones.asSequence().flatMap { scope.findLocs(it) })
        val found = local.map { BoundLocInfo(it, scope.locTypes[it]) }.toMutableList()
        val taken = local.map { it.coords }.toHashSet()
        val registry = mapLocs
        if (registry != null) {
            val inMap = zones.asSequence().flatMap { registry.findAll(ZoneKey.from(it)) }
            for (loc in within(near, radius, id, inMap)) {
                if (!taken.add(loc.coords)) continue
                copiedMapLocs += loc.coords to loc.shapeId
                found += scope.placeMapLoc(loc.coords, locType(loc.id), loc.shape, loc.angle)
            }
        }
        return found.sortedBy { it.coords.chebyshevDistance(near) }
    }

    private fun within(
        near: CoordGrid,
        radius: Int,
        id: Int,
        locs: Sequence<LocInfo>,
    ): List<LocInfo> =
        locs
            .filter { it.coords.level == near.level && it.coords.chebyshevDistance(near) <= radius }
            .filter { matches(it.id, id) }
            .toList()

    /** The 1-based op slot labelled [label] (`"A|B"`: the first label present), or 0. */
    private fun opSlot(ops: List<String?>, label: String): Int {
        for (alternative in label.split('|')) {
            val index = ops.indexOfFirst { it.equals(alternative, ignoreCase = true) }
            if (index >= 0) return index + 1
        }
        return 0
    }

    private fun matches(locId: Int, wanted: Int): Boolean {
        if (locId == wanted) return true
        val type = scope.locTypes.types[locId] ?: return false
        if (type.multiLocDefault == wanted) return true
        return type.multiLoc.any { (it.toInt() and 0xFFFF) == wanted }
    }

    /** One coord per zone covering the square of [radius] around [centre]. */
    private fun zonesAround(centre: CoordGrid, radius: Int): Sequence<CoordGrid> {
        val byZone = LinkedHashMap<ZoneKey, CoordGrid>()
        for (dx in -radius..radius) {
            for (dz in -radius..radius) {
                val coords = centre.translate(dx, dz)
                byZone.putIfAbsent(ZoneKey.from(coords), coords)
            }
        }
        return byZone.values.asSequence()
    }

    /** Teleports next to the target (a free tile around its footprint) and lets it settle. */
    private fun approach(
        target: CoordGrid,
        width: Int,
        length: Int,
        angle: Int = 0,
        shape: Int = -1,
        blockAccess: Int = 0,
        side: Side? = null,
        npcTarget: Boolean = false,
    ) {
        if (strict) {
            val sideOk: ((Int, Int) -> Boolean)? =
                when (side) {
                    null -> null
                    Side.West -> { x, _ -> x < target.x }
                    Side.East -> { x, _ -> x >= target.x + width }
                    Side.South -> { _, z -> z < target.z }
                    Side.North -> { _, z -> z >= target.z + length }
                }
            val what = if (npcTarget) "npc at $target" else "${width}x$length target at $target"
            strictWalk(StrictGoal(target, width, length, shape, angle, blockAccess, side = sideOk, desc = what))
            return
        }
        val ring =
            (1..2).asSequence().flatMap { gap ->
                sequence {
                    for (x in -gap until width + gap) {
                        yield(target.translate(x, -gap))
                        yield(target.translate(x, length + gap - 1))
                    }
                    for (z in -gap + 1 until length + gap - 1) {
                        yield(target.translate(-gap, z))
                        yield(target.translate(width + gap - 1, z))
                    }
                }
            }
        // A walkable tile across a wall can't use the target ("I can't reach that!": Jorral,
        // Gertrude, the trip hammer): prefer a tile the engine's own reach check accepts.
        // Never a corner: npcs and most locs can't be used diagonally (Gertrude's CANT-REACH from
        // (14,16) to (15,17)), and a corner can still pass a rectangle reach check.
        fun corner(tile: CoordGrid): Boolean {
            val dx = tile.x - target.x
            val dz = tile.z - target.z
            return (dx < 0 || dx >= width) && (dz < 0 || dz >= length)
        }
        // Wall decorations (shapes 4-8: candles, signs) are used from their own tile.
        val own = if (shape in 4..8 && isWalkable(target)) listOf(target) else emptyList()
        fun onSide(tile: CoordGrid): Boolean =
            when (side) {
                null -> true
                Side.West -> tile.x < target.x
                Side.East -> tile.x >= target.x + width
                Side.South -> tile.z < target.z
                Side.North -> tile.z >= target.z + length
            }
        val candidates = own + ring.filterNot(::corner).filter(::onSide).toList()
        val walkable = candidates.filter(::isWalkable)
        fun reaches(flags: CollisionFlagMap, tile: CoordGrid): Boolean =
            ReachStrategy.reached(
                flags = flags,
                level = target.level,
                srcX = tile.x,
                srcZ = tile.z,
                destX = target.x,
                destZ = target.z,
                destWidth = width,
                destLength = length,
                srcSize = 1,
                locAngle = angle,
                locShape = shape,
                blockAccessFlags = blockAccess,
            )
        val testReach = walkable.filter { reaches(deps.collision, it) }
        // The test world holds only the locs a step placed, so a tile inside a cell passed the
        // reach check (TGV's Tracker gnome 2 behind the jail railing: the runner talked from inside
        // the cell, live players got "I can't reach that!"). In the real map the tile must also be
        // walk-connected to the open side, not walled in with the target.
        val connected = connectedReachTiles(target, width, length, candidates, npcTarget, ::reaches)
        val reachDest =
            if (connected != null) {
                testReach.firstOrNull { it in connected } ?: connected.firstOrNull { it in walkable }
            } else {
                testReach.firstOrNull()
            }
        if (reachDest == null) {
            log(
                "step $stepIndex WARN",
                "no tile around $target (${width}x$length shape=$shape angle=$angle) passes the reach " +
                    "check (${walkable.size} walkable); standing at ${walkable.firstOrNull() ?: target}",
            )
        }
        val dest = reachDest ?: walkable.firstOrNull() ?: target
        with(scope) { player.teleport(dest) }
        tick()
    }

    /**
     * Of [candidates], the tiles that pass [reaches] in the real map AND are walk-connected to the
     * open side; null when the real map can't tell (no real collision there, no tile passes its
     * reach check, every tile is walled in: a cellar reached by a ladder, or a counter between).
     * Fails when the only tiles that reach the target are walled in with it while an open tile
     * right beside it can't reach it (a wall edge between: jail bars).
     */
    private fun connectedReachTiles(
        target: CoordGrid,
        width: Int,
        length: Int,
        candidates: List<CoordGrid>,
        npcTarget: Boolean,
        reaches: (CollisionFlagMap, CoordGrid) -> Boolean,
    ): List<CoordGrid>? {
        val real = realCollision ?: return null
        if (!real.isZoneAllocated(target.x, target.z, target.level)) return null
        val tiles =
            candidates.distinct().filter { real.isZoneAllocated(it.x, it.z, it.level) && walkable(real, it) }
        val reachReal = tiles.filter { reaches(real, it) }
        if (reachReal.isEmpty()) return null
        val doors = doorTiles(target)
        val open = tiles.filter { escapes(real, it, target, width, length, doors) }
        val good = reachReal.filter { it in open }
        if (good.isNotEmpty()) return good
        // Only a wall edge between the open side and the target (bars, a railing) is failed: an
        // open tile right beside it that can't reach it. A counter between (the open tiles 2 away,
        // shopkeepers, bartenders) keeps the old pick.
        fun besideTarget(c: CoordGrid): Boolean =
            c.x in target.x - 1..target.x + width && c.z in target.z - 1..target.z + length
        if (open.none(::besideTarget)) return null
        // Locs (a bookcase on a wall, upstairs rooms reached by stairs or a ladder) and upper
        // floors read as walled in too often: prefer the open tile, never fail. The failure is
        // for a level-0 npc (jail bars, a pocket the spawn put him in).
        if (!npcTarget || target.level != 0 || lenientReach) {
            log(
                "step $stepIndex WARN",
                "the tiles that reach $target ($reachReal) look walled in with it in the real map",
            )
            return null
        }
        fail(
            "no walk-connected tile reaches $target: $reachReal pass the reach check but are walled " +
                "in with it, and the open side ${open.take(LINES_SHOWN)} can't reach it in the real " +
                "map (click across with `from = <tile>` if the content binds an ap trigger there, " +
                "else fix the spawn)"
        )
    }

    /**
     * Whether [start] walks (cardinal steps on the real collision; doors and gates count as open)
     * out to [ESCAPE_RADIUS] of the target or over [ESCAPE_TILES] tiles, without crossing it.
     */
    private fun escapes(
        real: CollisionFlagMap,
        start: CoordGrid,
        target: CoordGrid,
        width: Int,
        length: Int,
        doors: Set<CoordGrid>,
    ): Boolean {
        val steps = realSteps ?: return true
        fun onTarget(c: CoordGrid): Boolean =
            c.x in target.x until target.x + width && c.z in target.z until target.z + length
        val seen = hashSetOf(start)
        val queue = ArrayDeque(listOf(start))
        while (queue.isNotEmpty()) {
            val at = queue.removeFirst()
            if (at.chebyshevDistance(target) >= ESCAPE_RADIUS || seen.size >= ESCAPE_TILES) return true
            for ((dx, dz) in CARDINALS) {
                val next = at.translate(dx, dz)
                if (next in seen || onTarget(next)) continue
                if (!real.isZoneAllocated(next.x, next.z, next.level)) continue
                val free =
                    steps.canTravel(at.level, at.x, at.z, dx, dz) ||
                        ((at in doors || next in doors) && walkable(real, next))
                if (!free) continue
                seen += next
                queue += next
            }
        }
        return false
    }

    private val realSteps: StepValidator? by lazy { realCollision?.let(::StepValidator) }

    /** Tiles at and beside the real map's doors and gates (wall locs with any op). */
    private fun doorTiles(target: CoordGrid): Set<CoordGrid> {
        val registry = mapLocs ?: return emptySet()
        return zonesAround(target, ESCAPE_RADIUS + 1)
            .flatMap { registry.findAll(ZoneKey.from(it)) }
            .filter { it.shapeId in WALL_SHAPES }
            .filter { loc ->
                // Any op on a wall loc (Open, Knock-at, Pick-lock...): a door or gate.
                val type = scope.locTypes.types[loc.id] ?: return@filter false
                type.op.any { !it.isNullOrBlank() }
            }
            .flatMap { loc -> listOf(loc.coords) + CARDINALS.map { (dx, dz) -> loc.coords.translate(dx, dz) } }
            .toSet()
    }

    private fun walkable(flags: CollisionFlagMap, coords: CoordGrid): Boolean =
        (flags[coords.x, coords.z, coords.level] and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0

    /**
     * "I can't reach that!" evidence: where the player and the npcs nearby stand, the collision
     * flags around the player, and every loc within 2 tiles (name, shape, angle).
     */
    private fun reachDump(): String {
        val at = player.coords
        val npcs = deps.npcList.filter { it.coords.chebyshevDistance(at) <= 3 }
            .joinToString { "${it.type.internalName}@${it.coords.x},${it.coords.z}" }
        val flags = buildList {
            for (dz in 1 downTo -1) for (dx in -2..1) {
                val c = at.translate(dx, dz)
                val f = if (deps.collision.isZoneAllocated(c.x, c.z, c.level)) deps.collision[c.x, c.z, c.level].toString(16) else "-"
                add("${c.x},${c.z}=$f")
            }
        }
        val locs = (setOf(at) + (-2..2).flatMap { dx -> (-2..2).map { dz -> at.translate(dx, dz) } })
            .map { CoordGrid(it.x and 7.inv(), it.z and 7.inv(), it.level) }.toSet()
            .flatMap { scope.findLocs(it) }
            .filter { it.coords.chebyshevDistance(at) <= 2 }
            .joinToString { "${scope.locTypes[it].internalName}@${it.coords.x},${it.coords.z} s${it.shapeId} a${it.angleId}" }
        return "REACH player@${at.x},${at.z} npcs[$npcs] flags[${flags.joinToString(" ")}] locs[$locs]"
    }

    private fun isWalkable(coords: CoordGrid): Boolean {
        val collision = deps.collision
        if (!collision.isZoneAllocated(coords.x, coords.z, coords.level)) return false
        val flags = collision[coords.x, coords.z, coords.level]
        return (flags and (CollisionFlag.LOC or CollisionFlag.BLOCK_WALK)) == 0
    }

    private fun heldSlot(name: String): Pair<UnpackedObjType, Int> {
        val type = objType(name)
        val slot =
            player.inv.indices.firstOrNull { player.inv[it]?.id == type.id }
                ?: if (lenientRedo) throw RedoUnavailable("not carrying $name") else fail("not carrying $name; ${invSummary()}")
        return type to slot
    }

    /* Diagnostics */

    private fun npcDiagnosis(npc: Npc, slot: Int, label: String): String {
        val trigger = deps.npcInteractions.opTrigger(player, npc, interactionOp(slot))
        val base = "${describe(npc)} '$label' (op$slot)"
        if (trigger == null) {
            return "$base: no script binds it (on the npc or the multinpc variant it shows)"
        }
        if (!scope.eventBus.contains(trigger::class.java, trigger.id)) {
            return "$base: a handler resolves on the shown multinpc variant, but the op event " +
                "is published under the spawned npc's id ${trigger.id} where nothing listens " +
                "(bind the spawned base, e.g. QuestTalk.forwardBase)"
        }
        return "$base: a handler is bound but opened no dialogue"
    }

    private fun describe(npc: Npc): String {
        val shown = deps.npcInteractions.multiNpc(npc.visType, player.vars)
        val spawnedName = npc.visType.internalName ?: npc.visType.id.toString()
        return if (shown == null || shown.id == npc.visType.id) {
            "npc $spawnedName"
        } else {
            "npc $spawnedName (multinpc showing ${shown.internalName ?: shown.id})"
        }
    }

    private fun invCounts(): Map<String, Int> {
        val counts = LinkedHashMap<String, Int>()
        for (slot in player.inv.indices) {
            val obj = player.inv[slot] ?: continue
            val name = scope.objTypes.types[obj.id]?.internalName ?: obj.id.toString()
            counts[name] = (counts[name] ?: 0) + obj.count
        }
        return counts
    }

    /** The TRACE block [fail] appends (12-09); never masks the real failure. */
    private fun traceBlock(): String =
        runCatching {
            val lines = ArrayList<String>()
            lines += "op: " + (traceOp?.let { runCatching(it).getOrElse { e -> "lookup failed: $e" } } ?: "(no op sent this step)")
            val moving = player.routeDestination.size > 0
            lines += "tile: $traceTile -> ${player.coords} (moving=$moving, route left=${player.routeDestination.size}, delayed=${player.isDelayed})"
            lines += "quest: state $traceState -> ${state()}"
            lines += "messages: ${recentMessages.toList().takeLast(5)}"
            lines += "dialogue heard: ${heard.takeLast(5)}"
            lines += "options offered: ${traceOffered ?: "(no menu this step)"}"
            lines += "modals: ${player.ui.modals.values}"
            lines += "inventory: " + PlaythroughTrace.invDelta(traceInv, invCounts())
            traceKill?.let { lines += "kill: $it" }
            // Collect-all (skilling 12-09): an action failure ends the run before the final
            // collected throw, so the expect misses gathered so far ride along here.
            if (collected.isNotEmpty()) {
                lines += "earlier expect failures (collect-all, ${collected.size}):"
                collected.forEach { lines += "  - " + it.lineSequence().first() }
            }
            lines.joinToString("") { "\n  TRACE $it" }
        }.getOrElse { "\n  TRACE unavailable: $it" }

    private fun invSummary(): String {
        val held =
            player.inv.indices.mapNotNull { slot ->
                player.inv[slot]?.let { obj ->
                    val type = scope.objTypes.types[obj.id]
                    "${type?.internalName ?: obj.id} x${obj.count}"
                }
            }
        return "inventory=$held"
    }

    /* Helpers */

    private fun state(): Int = player.questState(quest)

    private fun objType(name: String): UnpackedObjType =
        scope.objTypes.types[PlaythroughNames.obj(name)] ?: fail("no obj type '$name'")

    private fun locType(id: Int): UnpackedLocType =
        scope.locTypes.types[id] ?: fail("no loc type $id")

    private fun interactionOp(slot: Int): InteractionOp =
        when (slot) {
            1 -> InteractionOp.Op1
            2 -> InteractionOp.Op2
            3 -> InteractionOp.Op3
            4 -> InteractionOp.Op4
            else -> InteractionOp.Op5
        }

    private fun launch(block: suspend ProtectedAccess.() -> Unit) {
        val sent = scope.client.outgoingMessages.size
        if (!deps.protectedAccess.launch(player, block = block)) {
            fail(
                "the player is busy (protected access unavailable): delayed=${player.isDelayed} " +
                    "modals=${player.ui.modals.values} suspended=${player.activeCoroutine?.isSuspended}"
            )
        }
        // A handler that refuses at once (item-on-item: "You need to complete ...") sends its mes
        // before the next tick, and scope.advance() clears the capture first: keep those lines.
        for (m in scope.client.outgoingMessages.drop(sent)) {
            if (m !is MessageGame) continue
            recentMessages.addLast(m.message)
            if (recentMessages.size > RECENT_MESSAGES) recentMessages.removeFirst()
        }
    }

    private fun log(where: String, text: String) {
        val line = "PLAYTHROUGH ${quest.name} $where: $text"
        println(line)
        PlaythroughMode.lines += line
        if (strict && ("WARN" in where || text.startsWith("WARN"))) PlaythroughMode.strictWarns += line
    }

    /** A close note whose "state a -> b" differs (the diagnosis of a sweep failure needs those, not every page). */
    private fun stateMoved(note: String): Boolean {
        val m = Regex("state (-?\\d+) -> (-?\\d+)").find(note) ?: return false
        return m.groupValues[1] != m.groupValues[2]
    }

    private fun fail(what: String): Nothing {
        val step = currentStep
        val at = if (step != null) "step $stepIndex ${step.desc}" else "setup"
        val moved = closes.filter { it.contains("; lost") || it.contains("; gained") || stateMoved(it) }
        val recent =
            if (closes.isEmpty()) ""
            else
                "; last closes: ${closes.takeLast(LINES_SHOWN)}" +
                    (if (moved.isEmpty()) "" else "; closes that moved state or items: ${moved.takeLast(MOVED_SHOWN)}")
        if (strict) {
            if (PlaythroughMode.strictFailStep == null) PlaythroughMode.strictFailStep = at
            recordStrict()
        }
        throw PlaythroughFailure("PLAYTHROUGH ${quest.name} $at: $what$recent${traceBlock()}")
    }

    private companion object {
        /** [locOpFor]: ticks to wait for a delay to end before the cancel click. */
        const val MAX_DELAY_WAIT = 10
        /** [castOnObjFrom]: how far from its `near` the ground obj may lie. */
        const val CAST_OBJ_RADIUS = 6
        /** A walkable tile east of Lumbridge (the woodcutting tests' spot). */
        val STAGING = CoordGrid(0, 50, 50, 34, 31)

        val BOX_DIALOGUES = setOf("messagebox", "objectbox", "objectbox_double")
        const val CHATBOX_MULTI_SCRIPT = 58
        /** ClientScripts.menu: (title, joined choices, hotkeys). */
        const val MENU_SCRIPT = 217
        const val OBSERVER_UUID = 1L
        const val MAX_TICKS = 300
        const val SETTLE_TICKS = 2

        /** How long a step that expects a dialogue waits for one to open before settling without it. */
        const val EXPECTED_DIALOGUE_GRACE_TICKS = 6
        const val STUCK_TICKS = 5
        const val WIDE_RADIUS = 96
        val AUTO_RELOG: Boolean = System.getenv("PLAYTHROUGH_AUTO_RELOG") != "0"
        const val AUTO_RELOG_BASELINE = "content/quests/src/integration/resources/auto-relog-baseline.txt"
        val autoRelogBaseline: Set<String> by lazy { baseline(AUTO_RELOG_BASELINE) }
        val MID_RELOG: Boolean = System.getenv("PLAYTHROUGH_MID_RELOG") != "0"
        /** [warmUpRelog]: at most this many relogs before step 1 (stops at the first that changes nothing). */
        const val WARM_UP_RELOGS = 3
        /** PLAYTHROUGH_WARM_UP=0 turns [warmUpRelog] off (diagnosing a row the warm-up may have moved). */
        val WARM_UP: Boolean = System.getenv("PLAYTHROUGH_WARM_UP") != "0"
        const val MID_RELOG_BASELINE = "content/quests/src/integration/resources/mid-relog-baseline.txt"
        val midRelogBaseline: Set<String> by lazy { baseline(MID_RELOG_BASELINE) }
        /** How close a quest temp npc must be to count as the player's (fight, tail, cutscene). */
        const val MID_RELOG_RADIUS = 32
        const val RECENT_REDOABLES = 8

        /** Quest Helper split vars: tools/quest-check/qh_helper_vars.tsv (written by qh_semantic.py --regen). */
        const val QH_HELPER_VARS = "tools/quest-check/qh_helper_vars.tsv"

        /** (our QuestDef name, `varp:x` / `varbit:x`) per [QH_HELPER_VARS] row. */
        val qhHelperVars: List<Pair<String, String>> by lazy {
            val root =
                generateSequence(java.io.File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                    .firstOrNull { java.io.File(it, "content/quests").isDirectory }
            java.io.File(root ?: java.io.File("."), QH_HELPER_VARS)
                .takeIf { it.isFile }?.readLines()
                ?.filter { it.isNotBlank() && !it.startsWith("#") }
                ?.map { it.split('\t') }?.filter { it.size >= 6 }
                ?.map { it[1] to it[5] }?.distinct()
                ?: emptyList()
        }

        const val STAGE_VIS_RADIUS = 8
        const val STAGE_VIS_NEAR = 32
        /** Quest Helper dir key for a quest name: lowercase letters/digits only ("A Ruff Situation" -> aruffsituation). */
        fun qhKey(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }

        data class QhPoint(val x: Int, val z: Int, val level: Int, val text: String, val targets: Set<String> = emptySet())

        /** helper_dir -> value -> NpcStep points, from tools/quest-check/qh_steps.tsv. */
        val qhNpcSteps: Map<String, Map<Int, List<QhPoint>>> by lazy {
            val root =
                generateSequence(java.io.File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                    .firstOrNull { java.io.File(it, "content/quests").isDirectory }
            val rows =
                java.io.File(root ?: java.io.File("."), "tools/quest-check/qh_steps.tsv")
                    .takeIf { it.isFile }?.readLines().orEmpty()
                    .filter { it.isNotBlank() && !it.startsWith("#") }
                    .map { it.split('\t') }
                    .filter { it.size >= 7 && it[3] == "NpcStep" && it[1].toIntOrNull() != null }
            rows.mapNotNull { r ->
                val p = r[5].split(',').mapNotNull { it.trim().toIntOrNull() }
                val targets = r[4].split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
                if (p.size < 3) null else Triple(r[0], r[1].toInt(), QhPoint(p[0], p[1], p[2], r[6], targets))
            }
                .groupBy({ it.first }) { it.second to it.third }
                .mapValues { (_, v) -> v.groupBy({ it.first }) { it.second }.mapValues { it.value.distinct() } }
        }

        /** Quest names in a baseline file (one per line, `#` comments; owner notes after a tab). */
        fun baseline(path: String): Set<String> {
            val root =
                generateSequence(java.io.File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                    .firstOrNull { java.io.File(it, "content/quests").isDirectory }
            return java.io.File(root ?: java.io.File("."), path)
                .takeIf { it.isFile }?.readLines()
                ?.map { it.substringBefore('#').substringBefore('\t').trim() }?.filter { it.isNotEmpty() }?.toSet()
                ?: emptySet()
        }
        /** `quest name<TAB>loc` pairs a playthrough may still stand in (see [locFor]); only shrinks. */
        const val STAND_IN_BASELINE = "content/quests/src/integration/resources/loc-standin-baseline.txt"
        val standInBaseline: Set<String> by lazy {
            val root =
                generateSequence(java.io.File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
                    .firstOrNull { java.io.File(it, "content/quests").isDirectory }
            java.io.File(root ?: java.io.File("."), STAND_IN_BASELINE)
                .takeIf { it.isFile }?.readLines()
                ?.map { it.substringBefore('#').trimEnd() }?.filter { it.isNotBlank() }?.toSet()
                ?: emptySet()
        }
        /** A walked conversation longer than this is a loop. */
        const val WALK_MAX_PAGES = 400
        /** ReachStrategy's RECTANGLE_EXCLUSIVE (how npcs are reached). */
        const val NPC_REACH_SHAPE = -2
        /** How far from a step's `at` the npc's real world spawn may be. */
        const val NPC_SPAWN_RADIUS = 12
        /** Ranks a spawn on another level behind every same-level one. */
        const val DIFFERENT_LEVEL = 100_000
        /** A ring tile that walks this far from the target (or over [ESCAPE_TILES]) isn't walled in. */
        const val ESCAPE_RADIUS = 10
        const val ESCAPE_TILES = 120
        val CARDINALS = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
        /** Wall shapes (straight, corner, L, diagonal): where a door or gate sits. */
        val WALL_SHAPES = setOf(0, 1, 2, 3, 9)
        /** Tiles around a quest-spawned npc whose collision zones [npcOpFrom] allocates. */
        const val NPC_OP_FROM_RADIUS = 16
        const val LINES_SHOWN = 6

        /** A box page's pause line. */
        const val PAUSE_TEXT = org.rsmod.api.config.Constants.cm_pausebutton
        const val MOVED_SHOWN = 14
        const val RECENT_MESSAGES = 20
        const val MAX_INTERRUPT_PAGES = 400
        /** An eat's click and its heal (the food's own delay). */
        const val EAT_SETTLE_TICKS = 3
        const val MAX_REOPENS = 8
        const val MAX_FIRST_PICKS = 3
        const val MAX_RETALKS = 3
        const val KILL_DAMAGE = 10_000
        /** The empty npc model OSRS uses for invisible stand-ins (tools/quest-check/npc_placeholder_models.py). */
        val PLACEHOLDER_MODELS = setOf(25362)
        const val TEXTSHOT_RADIUS = 10
        const val TEXTSHOT_MAX = 12
        const val TEXTSHOT_CHAT = 4
        const val KILL_TICKS = 50
        /** Ticks for one queued hit to land (delay 1) and its modifiers to run. */
        const val HIT_TICKS = 3
        const val DROP_SETTLE_TICKS = 2
        const val PAUSE_TICKS = 3
        const val TEST_OBSERVER = 1L
        const val PICKUP_DURATION = 500
        /** Strict mode: tiles around the start / a spawn whose zones get the real map. */
        const val STRICT_START_RADIUS = 8
        const val STRICT_ZONE_RADIUS = 8
        const val MAX_QUEST_POINTS = 1000
        const val MAX_STAT_LEVEL = 99
    }
}

/**
 * Quest Helper's npc check (quest-helper DetailedQuestStep.npcPassesChecks): the npc's id or its
 * composition id is one of the step's ids. Ours: the spawn's type id or the id of the form the client
 * shows at these vars. A step naming no npc (no ids) matches nothing: never vacuous.
 */
internal fun qhNpcMatch(baseId: Int, shownId: Int, targetIds: Set<Int>): Boolean =
    targetIds.isNotEmpty() && (baseId in targetIds || shownId in targetIds)
