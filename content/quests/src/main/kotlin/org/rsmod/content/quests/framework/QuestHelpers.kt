package org.rsmod.content.quests.framework

import kotlin.coroutines.cancellation.CancellationException
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.events.interact.HeldObjEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpHeld2
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.script.onOpHeld5
import org.rsmod.api.script.onApLoc1
import org.rsmod.api.script.onApLoc2
import org.rsmod.api.script.onApLoc3
import org.rsmod.api.script.onApLoc4
import org.rsmod.api.script.onApLoc5
import org.rsmod.api.script.onApNpc1
import org.rsmod.api.script.onApNpc2
import org.rsmod.api.script.onApNpc3
import org.rsmod.api.script.onApNpc4
import org.rsmod.api.script.onApNpc5
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/** Binds [npc]'s op labelled [label] (e.g. "Talk-to"); returns `false` if it has no such op. */
public fun ScriptContext.onNpcOpLabel(
    npcTypes: NpcTypeList,
    npc: NpcType,
    label: String,
    action: suspend ProtectedAccess.(Npc) -> Unit,
): Boolean {
    val slot = npcTypes[npc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
    if (slot > 0) QuestAudit.record(QuestAudit.Kind.Npc, npc, "op$slot $label")
    when (slot) {
        1 -> onOpNpc1(npc) { action(it.npc) }
        2 -> onOpNpc2(npc) { action(it.npc) }
        3 -> onOpNpc3(npc) { action(it.npc) }
        4 -> onOpNpc4(npc) { action(it.npc) }
        5 -> onOpNpc5(npc) { action(it.npc) }
        else -> {
            QuestAudit.recordMiss(QuestAudit.Kind.Npc, npc, label, npcTypes[npc].op)
            return false
        }
    }
    return true
}

/** Binds [loc]'s op labelled [label] (e.g. "Search"); returns `false` if it has no such op. */
public fun ScriptContext.onLocOpLabel(
    locTypes: LocTypeList,
    loc: LocType,
    label: String,
    action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
): Boolean {
    val slot = locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
    if (slot > 0) QuestAudit.record(QuestAudit.Kind.Loc, loc, "op$slot $label")
    when (slot) {
        1 -> onOpLoc1(loc) { action(it.loc) }
        2 -> onOpLoc2(loc) { action(it.loc) }
        3 -> onOpLoc3(loc) { action(it.loc) }
        4 -> onOpLoc4(loc) { action(it.loc) }
        5 -> onOpLoc5(loc) { action(it.loc) }
        else -> {
            QuestAudit.recordMiss(QuestAudit.Kind.Loc, loc, label, locTypes[loc].op)
            return false
        }
    }
    return true
}

/**
 * The ap twin of [onLocOpLabel]: runs [action] from up to [range] tiles with line of sight, for a
 * loc the player can see but whose walk reach always fails ("I can't reach that!": wall fungi,
 * crates stacked against a wall; reach sweep SEE-NOT-REACH rows). Bind it next to the op bind.
 */
public fun ScriptContext.onLocApLabel(
    locTypes: LocTypeList,
    loc: LocType,
    label: String,
    range: Int = 1,
    action: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
): Boolean {
    val slot = locTypes[loc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
    when (slot) {
        1 -> onApLoc1(loc) { if (isWithinApRange(it.loc, range)) action(it.loc) }
        2 -> onApLoc2(loc) { if (isWithinApRange(it.loc, range)) action(it.loc) }
        3 -> onApLoc3(loc) { if (isWithinApRange(it.loc, range)) action(it.loc) }
        4 -> onApLoc4(loc) { if (isWithinApRange(it.loc, range)) action(it.loc) }
        5 -> onApLoc5(loc) { if (isWithinApRange(it.loc, range)) action(it.loc) }
        else -> {
            QuestAudit.recordMiss(QuestAudit.Kind.Loc, loc, label, locTypes[loc].op)
            return false
        }
    }
    return true
}

/**
 * The ap twin of [onNpcOpLabel]: runs [action] from up to [range] tiles with line of sight, for an
 * npc the player can see but never walk to (jailed behind bars, behind a rail or counter: Tracker
 * gnome 2, Wormbrain; NpcReachSweepTest SEE-NOT-REACH rows). Bind it next to the op bind.
 */
public fun ScriptContext.onNpcApLabel(
    npcTypes: NpcTypeList,
    npc: NpcType,
    label: String,
    range: Int = 2,
    action: suspend ProtectedAccess.(Npc) -> Unit,
): Boolean {
    val slot = npcTypes[npc].op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
    when (slot) {
        1 -> onApNpc1(npc) { if (isWithinApRange(it.npc, range)) action(it.npc) }
        2 -> onApNpc2(npc) { if (isWithinApRange(it.npc, range)) action(it.npc) }
        3 -> onApNpc3(npc) { if (isWithinApRange(it.npc, range)) action(it.npc) }
        4 -> onApNpc4(npc) { if (isWithinApRange(it.npc, range)) action(it.npc) }
        5 -> onApNpc5(npc) { if (isWithinApRange(it.npc, range)) action(it.npc) }
        else -> {
            QuestAudit.recordMiss(QuestAudit.Kind.Npc, npc, label, npcTypes[npc].op)
            return false
        }
    }
    return true
}

/**
 * Binds held obj [obj]'s inventory op labelled [label] (e.g. "Dig", "Read") unless another script
 * already handles it; returns `false` if the op is missing or taken.
 */
public fun ScriptContext.onHeldOpLabel(
    objTypes: ObjTypeList,
    obj: ObjType,
    label: String,
    action: suspend ProtectedAccess.() -> Unit,
): Boolean {
    val op = objTypes[obj].iop.indexOfFirst { it.equals(label, ignoreCase = true) } + 1
    val event =
        when (op) {
            1 -> HeldObjEvents.Op1::class.java
            2 -> HeldObjEvents.Op2::class.java
            3 -> HeldObjEvents.Op3::class.java
            4 -> HeldObjEvents.Op4::class.java
            5 -> HeldObjEvents.Op5::class.java
            else -> {
                QuestAudit.recordMiss(QuestAudit.Kind.Obj, obj, label, objTypes[obj].iop)
                return false
            }
        }
    if (eventBus.isClaimed(event, obj.id)) return false
    QuestAudit.record(QuestAudit.Kind.Obj, obj, "held op$op $label")
    when (op) {
        1 -> onOpHeld1(obj) { action() }
        2 -> onOpHeld2(obj) { action() }
        3 -> onOpHeld3(obj) { action() }
        4 -> onOpHeld4(obj) { action() }
        else -> onOpHeld5(obj) { action() }
    }
    return true
}

/**
 * Steps the player through wall-shaped [door] to the tile on its other side (rotation 0 west
 * edge, 1 north, 2 east, 3 south), for quest doors that never visibly open.
 */
public suspend fun ProtectedAccess.passThroughWall(door: BoundLocInfo) {
    stepThroughWall(door)
}

/**
 * [passThroughWall] that reports whether the player landed on the far side (a door that eats a
 * key takes it only then). A straight wall picks the far tile by the player's side, not by
 * distance: the engine also reaches it from the two tiles along the wall, which are as close to
 * either tile, and the old distance tie put the player on the door tile on their own side
 * (Melzar's Maze red door: key gone, player not through).
 */
public suspend fun ProtectedAccess.stepThroughWall(door: BoundLocInfo): Boolean {
    val (a, b) = wallTiles(door)
    val here = player.coords
    val dest =
        if (door.shapeId == 0) {
            if (onDoorTileSide(door, here) == onDoorTileSide(door, a)) b else a
        } else if (here.chebyshevDistance(a) <= here.chebyshevDistance(b)) {
            b
        } else {
            a
        }
    telejump(dest)
    val moved = player.coords == dest
    delay(1)
    return moved
}

/**
 * Whether [tile] is the east (or north, for an east-west wall) of [door]'s two tiles: "crossed to
 * the east side" checks must not compare with the wall's own x (it is the east tile itself when
 * the wall sits on the west edge: Misthalin's damaged wall never played Lacey's scene).
 */
public fun isFarSideOf(door: BoundLocInfo, tile: CoordGrid): Boolean {
    val (a, b) = wallTiles(door)
    val far = if (a.x != b.x) (if (a.x > b.x) a else b) else (if (a.z > b.z) a else b)
    return tile == far
}

/**
 * True when [a] and [b] are on the same side of wall-shaped [door] (from its angle: 0 west edge,
 * 1 north, 2 east, 3 south). Use it instead of comparing a raw x or z with the door's: which axis
 * the wall crosses depends on the angle. Pass a tile known to be on one side (an npc's spawn, a
 * landing tile) as [b]. Only meaningful for straight-wall shapes (`wall_straight`, shape 0).
 */
public fun sameSideOfWall(door: BoundLocInfo, a: CoordGrid, b: CoordGrid): Boolean =
    onDoorTileSide(door, a) == onDoorTileSide(door, b)

/** Whether [c] is on the side of a wall-shaped [door] that holds the door tile itself. */
public fun onDoorTileSide(door: BoundLocInfo, c: CoordGrid): Boolean {
    val at = door.coords
    return when (door.angleId and 3) {
        0 -> c.x >= at.x
        1 -> c.z <= at.z
        2 -> c.x <= at.x
        else -> c.z >= at.z
    }
}

/** The two tiles a wall-shaped [door] separates, in passThroughWall's original order. */
private fun wallTiles(door: BoundLocInfo): Pair<CoordGrid, CoordGrid> {
    val at = door.coords
    return when (door.angleId and 3) {
        0 -> at.translate(-1, 0) to at
        1 -> at to at.translate(0, 1)
        2 -> at to at.translate(1, 0)
        else -> at.translate(0, -1) to at
    }
}

/** Hooks from lambdas, for quests that only need a few conditions and side effects. */
public class SimpleQuestHooks(
    private val conditions: Map<String, () -> Boolean> = emptyMap(),
    private val defaultCondition: (String) -> Boolean = { false },
    private val options: Map<String, suspend () -> Unit> = emptyMap(),
    private val boxes: Map<String, suspend () -> Boolean> = emptyMap(),
    private val actions: Map<String, suspend () -> Unit> = emptyMap(),
    private val rewrites: (String) -> String = { it },
    private val visibility: Map<String, () -> Boolean> = emptyMap(),
    /** Exact line text -> what runs just before it shows (a spec's `marks`). */
    private val lines: Map<String, () -> Unit> = emptyMap(),
) : QuestDialogueHooks {
    override suspend fun Dialogue.onLine(text: String) {
        lines[text]?.invoke()
    }

    override fun visible(label: String): Boolean = visibility[label]?.invoke() ?: true

    override fun condition(text: String): Boolean =
        conditions[text]?.invoke() ?: defaultCondition(text)

    override suspend fun Dialogue.onOption(label: String) {
        options[label]?.invoke()
    }

    override suspend fun Dialogue.onBox(text: String): Boolean = boxes[text]?.invoke() ?: false

    override suspend fun Dialogue.onAction(tag: String) {
        actions[tag]?.invoke()
    }

    override fun takesOver(tag: String): Boolean = tag in actions

    override fun rewrite(text: String): String = rewrites(text)
}

/**
 * Runs [dialogue] then [commit], and also runs [commit] when the player closes the dialogue
 * part-way (the script is cancelled at a page): what the dialogue already handed over (a box that
 * took or gave an item) is saved as it would be in OSRS, where the item and the state change go
 * together. [commit] must not suspend. It should write only what the hooks that actually ran (or
 * the player's items) say happened. An unconditional state change is acceptable only when the chat
 * is exposition: closing on the first page then skips lines the player can hear again, never a
 * required item exchange or a choice.
 */
public suspend fun ProtectedAccess.commitOnClose(
    commit: ProtectedAccess.() -> Unit,
    dialogue: suspend ProtectedAccess.() -> Unit,
) {
    try {
        dialogue()
    } catch (e: CancellationException) {
        commit()
        throw e
    }
    commit()
}

/** Runs one transcript [section] with [npc] (or without an npc for item/loc dialogue). */
public suspend fun ProtectedAccess.runQuestSection(
    npc: Npc?,
    dialogue: QuestDialogue,
    section: String,
    hooks: QuestDialogueHooks = SimpleQuestHooks(),
    speakers: Map<String, NpcType> = emptyMap(),
    /** A resume point: start at [section]'s one line saying this (see [QuestDialogue.from]). */
    from: String? = null,
    /** Stop after [section]'s one top-level line saying this (see [QuestDialogue.until]). */
    until: String? = null,
) {
    val nodes =
        when {
            from != null -> dialogue.from(section, from)
            until != null -> dialogue.until(section, until)
            else -> dialogue.section(section)
        }
    if (npc != null) {
        startDialogue(npc) { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
    } else {
        startDialogue { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
    }
}

/** Runs the branch under [option] in [section] (see [QuestDialogue.branch]). */
public suspend fun ProtectedAccess.runQuestBranch(
    npc: Npc?,
    dialogue: QuestDialogue,
    section: String,
    option: String,
    hooks: QuestDialogueHooks = SimpleQuestHooks(),
    speakers: Map<String, NpcType> = emptyMap(),
) {
    val nodes = dialogue.branch(section, option)
    if (npc != null) {
        startDialogue(npc) { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
    } else {
        startDialogue { QuestDialogueRunner(hooks, speakers).run(this, nodes) }
    }
}

public fun ProtectedAccess.carries(obj: ObjType, count: Int = 1): Boolean =
    invTotal(inv, obj) >= count

/** Removes one of each obj (or the given counts); call only after [carries] checks. */
public fun ProtectedAccess.takeAll(vararg objs: Pair<ObjType, Int>) {
    for ((obj, count) in objs) {
        invDel(inv, obj, count)
    }
}
