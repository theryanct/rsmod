package org.rsmod.content.quests.framework.blocks

import com.github.michaelbull.logging.InlineLogger
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.events.interact.NpcUEvents
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varp.VarpType
import org.rsmod.plugin.scripts.ScriptContext

/**
 * QUEST BLOCK 4: hand-ins (Ryan 2026-11-29 building blocks; reviewed by world).
 *
 * Bug class: a Talk-to conversation takes an item, but using the item on the npc said "Nothing
 * interesting happens" (Thurgo, the Squire, Lawgof, and 72 of ui's hand-ins). OSRS players do both.
 *
 * - [useOnTalk]: using any of the hand-in items on the npc runs the npc's Talk-to exactly as a
 *   click would ([questTalk]: QuestTalk's quest choice, `wants` gates, default conversation), so
 *   stage logic, the transcript section, and commitOnClose live in one place and a player who
 *   can't start the quest gets the normal reply. Pass a custom `talk` only for npcs that aren't
 *   QuestTalk-registered. HandIns does NOT own the npc's QuestTalk `wants`: the quest's talk
 *   handler decides per stage (including "have you got X yet?" without the item), as the
 *   shared-npc menu rule wants.
 * - [useOnLoc]: the same for locs (an item used on an altar, a machine, a chest).
 * - [handInUpTo]: partial or multi-trip hand-ins (PiP's 50 essence in two trips, R&B bones, toads).
 *   Takes what the player carries up to what's still owed, and adds it to a progress var.
 *
 * Bind LAST in script startup(). Pairs already bound are skipped with a WARN, never doubled (two
 * handlers for one op id crash the boot). tools/quest-check/handin_use_on.py counts these calls
 * as Use-on coverage.
 */
public object HandIns {
    private val logger = InlineLogger()

    /** Use-item-on-[npc] for each of [objs] runs [talk] (default: the npc's full Talk-to). */
    public fun ScriptContext.useOnTalk(
        npc: NpcType,
        objs: Iterable<ObjType>,
        talk: suspend ProtectedAccess.(Npc) -> Unit = { questTalk(it, npc) },
    ) {
        for (obj in objs) {
            val key = EventBus.composeLongKey(npc.id, obj.id)
            if (eventBus.isClaimed(NpcUEvents.Op::class.java, key)) {
                // Fine when the quest bound it first. Call useOnTalk LAST in startup(): a
                // binding registered after it would be a second handler (boot crash).
                logger.warn { "HandIns: ${npc.internalName}+${obj.internalName} already bound" }
                continue
            }
            onOpNpcU(npc, obj) { talk(it.npc) }
        }
    }

    /** [useOnTalk] with the npc's full Talk-to (QuestTalk) for each of [objs]. */
    public fun ScriptContext.useOnTalk(npc: NpcType, vararg objs: ObjType): Unit =
        useOnTalk(npc, objs.asIterable())

    /** Use-item-on-[loc] for each of [objs] runs [action] (usually the loc's own op handler). */
    public fun ScriptContext.useOnLoc(
        loc: LocType,
        objs: Iterable<ObjType>,
        action: suspend ProtectedAccess.(BoundLocInfo, ObjType) -> Unit,
    ) {
        for (obj in objs) {
            val key = EventBus.composeLongKey(loc.id, obj.id)
            if (eventBus.isClaimed(LocUEvents.Op::class.java, key)) {
                logger.warn { "HandIns: ${loc.internalName}+${obj.internalName} already bound" }
                continue
            }
            onOpLocU(loc, obj) { action(it.loc, obj) }
        }
    }

    /**
     * Hands in up to the [total] still owed of [obj]: owed = [total] - progress. Removes what's
     * carried (at most owed), adds it to [progress], and returns the number taken (0 if none was
     * carried or nothing is owed). Item removal and progress change together, so call it from the
     * commit of a commitOnClose (or after the dialogue) and never before the reply that says so.
     */
    public fun ProtectedAccess.handInUpTo(obj: ObjType, progress: VarBitType, total: Int): Int {
        val width = progress.msb - progress.lsb + 1
        require(width >= 31 || total < (1 shl width)) {
            "handInUpTo: total $total doesn't fit ${progress.internalName} ($width bits)"
        }
        val owed = (total - player.vars[progress]).coerceAtLeast(0)
        val taken = take(obj, owed)
        if (taken > 0) VarPlayerIntMapSetter.set(player, progress, player.vars[progress] + taken)
        return taken
    }

    public fun ProtectedAccess.handInUpTo(obj: ObjType, progress: VarpType, total: Int): Int {
        val owed = (total - player.vars[progress]).coerceAtLeast(0)
        val taken = take(obj, owed)
        if (taken > 0) VarPlayerIntMapSetter.set(player, progress, player.vars[progress] + taken)
        return taken
    }

    /** How many of [total] are still owed on [progress]. */
    public fun ProtectedAccess.owed(progress: VarBitType, total: Int): Int =
        (total - player.vars[progress]).coerceAtLeast(0)

    public fun ProtectedAccess.owed(progress: VarpType, total: Int): Int =
        (total - player.vars[progress]).coerceAtLeast(0)

    private fun ProtectedAccess.take(obj: ObjType, owed: Int): Int {
        if (owed <= 0) return 0
        val count = minOf(invTotal(inv, obj), owed)
        if (count <= 0) return 0
        return if (invDel(inv, obj, count).success) count else 0
    }
}
