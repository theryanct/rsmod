package org.rsmod.content.quests.framework.blocks

import com.github.michaelbull.logging.InlineLogger
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onOpLocU
import org.rsmod.content.quests.framework.QuestAudit
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.events.EventBus
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/**
 * QUEST BLOCK 5: locked doors, gates, cells and barriers (Ryan 2026-11-29 building blocks;
 * reviewed by world).
 *
 * One declaration gives every OSRS way through:
 * - the door's op ("Open"): passes when [unlocked]; while locked, carrying [key] unlocks it
 *   ([unlock] runs, e.g. set the flag / stage), else [onLocked] (the Wiki's locked text or event);
 * - Use [key] on the door: the same as Open-while-carrying (it was "Nothing interesting happens");
 * - QuestAudit records ("LockedPassage"; the key as "LockedPassage key"), so the npc-reach sweep
 *   treats the door as a wall and the hand-in sweep knows the key's Use-on is covered. Npcs inside
 *   are bound with QuestTalk.overBarrier / overBarrierBase (world's).
 *
 * [pass]: [Passage.Wall] (default) steps through an edge wall/door (passThroughWall). Full-tile
 * barriers and portals must say where the player goes ([Passage.To] / [Passage.ToFn]): Wall mode on
 * a non-wall shape throws (a SCRIPT_ERROR, so tests fail) instead of leaving the player in place
 * (PiP's holy barrier).
 *
 * Multilocs: the op is bound on [loc] and on each multiloc child that has the [label] (quest doors
 * are often an op-less base), and boot fails if none does. Bind LAST in startup() (an already-bound
 * Use-key pair is skipped with a WARN).
 */
public object LockedPassages {
    private val logger = InlineLogger()

    /** Where Open takes the player once it's unlocked. */
    public sealed class Passage {
        /** Through an edge wall/door: to the tile on the other side (shapes 0-3 and 9 only). */
        public data object Wall : Passage()

        /** A full-tile barrier/portal: always to [dest]. */
        public data class To(val dest: CoordGrid) : Passage()

        /** A barrier crossed both ways: [dest] picks the destination from the player's side. */
        public class ToFn(public val dest: ProtectedAccess.(BoundLocInfo) -> CoordGrid) : Passage()
    }

    public fun ScriptContext.door(
        locTypes: LocTypeList,
        loc: LocType,
        quest: QuestDef?,
        key: ObjType?,
        unlocked: ProtectedAccess.() -> Boolean,
        unlock: suspend ProtectedAccess.(BoundLocInfo) -> Unit = {},
        onLocked: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
        label: String = "Open",
        pass: Passage = Passage.Wall,
    ) {
        suspend fun ProtectedAccess.through(door: BoundLocInfo) {
            when (pass) {
                Passage.Wall -> {
                    check(door.shapeId in WALL_SHAPES) {
                        "LockedPassages: ${locTypes[loc].internalName} at ${door.coords} has " +
                            "shape " +
                            "${door.shapeId} (not a wall): use pass = Passage.To(..) / ToFn"
                    }
                    passThroughWall(door)
                }
                is Passage.To -> telejump(pass.dest)
                is Passage.ToFn -> telejump(pass.dest(this, door))
            }
        }

        suspend fun ProtectedAccess.tryPass(door: BoundLocInfo) {
            when {
                unlocked() -> through(door)
                key != null && carries(key) -> {
                    unlock(door)
                    through(door)
                }
                else -> onLocked(door)
            }
        }

        val base = locTypes[loc]
        val targets = bindTargets(locTypes, loc, label)
        check(targets.isNotEmpty()) {
            "LockedPassages: no '$label' op on ${base.internalName} or its multiloc children"
        }
        for (type in targets) onLocOpLabel(locTypes, type, label) { tryPass(it) }
        if (key != null) {
            for (type in candidates(locTypes, loc)) {
                val claimKey = EventBus.composeLongKey(type.id, key.id)
                if (eventBus.isClaimed(LocUEvents.Op::class.java, claimKey)) {
                    logger.warn {
                        "LockedPassages: ${type.internalName}+${key.internalName} already bound"
                    }
                    continue
                }
                onOpLocU(type, key) { tryPass(it.loc) }
            }
        }
        QuestAudit.record(QuestAudit.Kind.Loc, base, "LockedPassage", quest)
        if (key != null) {
            val use = "LockedPassage key ${base.internalName}"
            QuestAudit.record(QuestAudit.Kind.Obj, key, use, quest)
        }
    }

    /** [loc] and every multiloc child the client may show instead (base first). */
    public fun candidates(locTypes: LocTypeList, loc: LocType): List<UnpackedLocType> {
        val base = locTypes[loc]
        val children = base.multiLoc.map { it.toInt() and 0xFFFF }.filter { it != 0xFFFF }
        return (listOf(base.id) + children + base.multiLocDefault)
            .distinct()
            .mapNotNull { locTypes[it] }
    }

    /**
     * The types [door] binds [label] on: [loc] and each multiloc child that has the op (an op-less
     * base binds nothing itself; the engine resolves the shown child first).
     */
    public fun bindTargets(locTypes: LocTypeList, loc: LocType, label: String): List<UnpackedLocType> =
        candidates(locTypes, loc).filter { type -> type.op.any { it.equals(label, ignoreCase = true) } }

    /** Wall shapes: straight, diagonal-corner, L-corner, square-corner, diagonal wall. */
    private val WALL_SHAPES = setOf(0, 1, 2, 3, 9)
}
