package org.rsmod.content.generic.locs.take

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.player.interact.LocInteractions
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * "Take" on the scenery tools OSRS leaves lying around (a rope, spade, hammer, small fishing net,
 * bronze axe, tinderbox, chisel, pickaxe...) gives one of that tool, the way the real ones do.
 * Only these plain tools (by the loc's name): quest items, lockboxes, potions and supply crates
 * need real handlers. Guarded like the door fallback (bound locs keep priority); audited as
 * "tool scenery"; each use logs a `GENERIC-LOC` line.
 */
class TakeFallback
@Inject
constructor(private val locTypes: LocTypeList, private val locInteractions: LocInteractions) :
    PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        OpInterceptors.register(Interceptor())
    }

    private fun UnpackedLocType.tool(op: Int): ObjType? {
        if (!this.op.getOrNull(op - 1).equals("Take", ignoreCase = true)) return null
        return TakeObjs.byName[name.replace(TAGS, "").trim().lowercase()]
    }

    private inner class Interceptor : OpInterceptors.LocOp {
        override val auditName: String = "tool scenery"

        override fun auditCovers(type: UnpackedLocType, shape: Int, coords: CoordGrid, op: Int): Boolean =
            type.tool(op) != null

        override fun claims(player: Player, loc: BoundLocInfo, op: InteractionOp): Boolean {
            val type = locTypes[loc]
            if (type.tool(op.slot) == null) return false
            return locInteractions.opTrigger(player, loc, op, type) == null &&
                locInteractions.apTrigger(player, loc, op, type) == null
        }

        override suspend fun ProtectedAccess.run(loc: BoundLocInfo, op: InteractionOp) {
            val type = locTypes[loc]
            val obj = type.tool(op.slot) ?: return
            logger.info { "GENERIC-LOC take ${type.internalName ?: type.id} at ${loc.coords}" }
            if (inv.isFull()) {
                mes("You don't have enough inventory space.")
                return
            }
            invAdd(inv, obj)
            mes("You take the ${type.name.replace(TAGS, "").trim().lowercase()}.")
        }
    }

    private companion object {
        val TAGS = Regex("<[^>]+>")
    }
}

internal object TakeObjs : ObjReferences() {
    private val rope = find("rope")
    private val spade = find("spade")
    private val hammer = find("hammer")
    private val net = find("net")
    private val bronze_axe = find("bronze_axe")
    private val tinderbox = find("tinderbox")
    private val chisel = find("chisel")
    private val bronze_pickaxe = find("bronze_pickaxe")
    private val iron_pickaxe = find("iron_pickaxe")

    /** Lower-case loc name -> the tool it gives. */
    val byName: Map<String, ObjType> =
        mapOf(
            "rope" to rope,
            "spade" to spade,
            "hammer" to hammer,
            "hammers" to hammer,
            "small fishing net" to net,
            "bronze axe" to bronze_axe,
            "axes" to bronze_axe,
            "tinderbox" to tinderbox,
            "chisel" to chisel,
            "bronze pickaxe" to bronze_pickaxe,
            "iron pickaxe" to iron_pickaxe,
        )
}
