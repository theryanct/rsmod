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
import org.rsmod.game.type.obj.ObjType
import org.rsmod.plugin.scripts.ScriptContext

/**
 * QUEST BLOCK 5: locked doors, gates and cells (Ryan 2026-11-29 building blocks; reviewed by world).
 *
 * One declaration gives every OSRS way through:
 * - the door's op ("Open"): passes when [unlocked]; while locked, carrying [key] unlocks it
 *   ([unlock] runs, e.g. set the flag / stage), else [onLocked] (the Wiki's locked text or event);
 * - Use [key] on the door: the same as Open-while-carrying (it was "Nothing interesting happens");
 * - a QuestAudit record ("LockedPassage"), so the npc-reach sweep treats the door as a wall
 *   (PiP's Drezel was missed as BEHIND-DOOR) and asks for talk-through-bars when an npc is inside.
 *   For that, bind the npc with QuestTalk.overBarrier / overBarrierBase (world's).
 *
 * Bind LAST in startup() for the Use-key pair (already-bound pairs are skipped with a WARN).
 */
public object LockedPassages {
    private val logger = InlineLogger()

    public fun ScriptContext.door(
        locTypes: LocTypeList,
        loc: LocType,
        quest: QuestDef?,
        key: ObjType?,
        unlocked: ProtectedAccess.() -> Boolean,
        unlock: suspend ProtectedAccess.(BoundLocInfo) -> Unit = {},
        onLocked: suspend ProtectedAccess.(BoundLocInfo) -> Unit,
        label: String = "Open",
    ) {
        suspend fun ProtectedAccess.tryPass(door: BoundLocInfo) {
            when {
                unlocked() -> passThroughWall(door)
                key != null && carries(key) -> {
                    unlock(door)
                    passThroughWall(door)
                }
                else -> onLocked(door)
            }
        }
        onLocOpLabel(locTypes, loc, label) { tryPass(it) }
        if (key != null) {
            val claimKey = EventBus.composeLongKey(loc.id, key.id)
            if (eventBus.isClaimed(LocUEvents.Op::class.java, claimKey)) {
                logger.warn { "LockedPassages: ${loc.internalName}+${key.internalName} already bound" }
            } else {
                onOpLocU(loc, key) { tryPass(it.loc) }
            }
        }
        QuestAudit.record(QuestAudit.Kind.Loc, locTypes[loc], "LockedPassage", quest)
    }
}
