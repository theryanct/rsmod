package org.rsmod.content.skills.smithing.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.smithingLvl
import org.rsmod.api.player.ui.SkillMultiProduct
import org.rsmod.api.player.ui.SkillMultiVerb
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.skills.smithing.configs.SmithingSeqs
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Cannonballs (OSRS Wiki "Cannonball"): use a steel bar (or the ammo mould) on a furnace with the
 * ammo mould carried; 35 Smithing, 4 cannonballs and 25.6 xp per bar, one bar every
 * [TICKS_PER_BAR] ticks, quantity from the skillmulti chatbox. With the QuestGates toggle on,
 * Dwarf Cannon must be complete (client quest varp `mcannon` >= [DWARF_CANNON_COMPLETE]).
 *
 * Granite cannonballs (OSRS Wiki "Granite cannonball", "Granite dust"): a steel cannonball used on
 * granite dust, at [GRANITE_LEVEL] Smithing (boostable, no quest). "a message asks how many the
 * player would like to make. The stack of granite cannonballs is made instantly regardless of
 * quantity"; no xp. One dust per cannonball (the Wiki recipe's one of each).
 */
class Cannonballs
@Inject
constructor(
    private val objTypes: ObjTypeList,
    private val locTypes: LocTypeList,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        // Same furnaces Smelting binds: any loc named "...furnace" with a Smelt op.
        for (type in locTypes.values) {
            if (!type.name.contains("furnace", ignoreCase = true)) continue
            val exact = type.name.equals("Furnace", ignoreCase = true)
            val smelts =
                type.op.any { it.equals("Smelt", ignoreCase = true) || (exact && it.equals("Use", true)) }
            if (!smelts) continue
            onOpLocU(type, CannonballObjs.steel_bar) { choose() }
            onOpLocU(type, CannonballObjs.ammo_mould) { choose() }
        }
        onPlayerQueueWithArgs<Int>(CannonballQueues.make) { make(it.args) }
        onOpHeldU(CannonballObjs.cannonball, CannonballObjs.granite_dust) { coatGranite() }
    }

    private suspend fun ProtectedAccess.coatGranite() {
        if (player.smithingLvl < GRANITE_LEVEL) {
            // Authored (not Wiki).
            mes("You need a Smithing level of $GRANITE_LEVEL to make granite cannonballs.")
            return
        }
        val count = minOf(countDialog(), graniteMakeable())
        // Checked again after the prompt: the stacks can change while it is open.
        if (count <= 0 || graniteMakeable() < count) return
        // The granite stack needs a slot unless it's already there or a used-up stack frees one;
        // checked before anything is taken, so nothing is lost on a full inventory.
        val freesSlot =
            count == invTotal(inv, CannonballObjs.cannonball) || count == invTotal(inv, CannonballObjs.granite_dust)
        if (invTotal(inv, CannonballObjs.granite_cannonball) == 0 && !freesSlot && inv.freeSpace() == 0) {
            mes("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        invDel(inv, CannonballObjs.cannonball, count)
        invDel(inv, CannonballObjs.granite_dust, count)
        if (invAdd(inv, CannonballObjs.granite_cannonball, count).failure) {
            // Not expected after the check above; put both back rather than lose them.
            invAdd(inv, CannonballObjs.cannonball, count)
            invAdd(inv, CannonballObjs.granite_dust, count)
            return
        }
        // Wiki "Granite cannonball" (the "Granite dust" page words it "to your cannonballs.").
        mes("You apply a thick coating of granite dust to your steel cannonballs.")
    }

    private fun ProtectedAccess.graniteMakeable(): Int =
        minOf(invTotal(inv, CannonballObjs.cannonball), invTotal(inv, CannonballObjs.granite_dust))

    private suspend fun ProtectedAccess.choose() {
        if (!canMake()) return
        val bars = invTotal(inv, CannonballObjs.steel_bar)
        val ball = CannonballObjs.cannonball
        val choice =
            skillMulti(
                verb = SkillMultiVerb.MAKE,
                title = "How many bars do you want to make into cannonballs?",
                products = listOf(SkillMultiProduct(ball, objTypes[ball].name, available = true)),
                maxQuantity = bars.coerceIn(1, MAX_MAKE),
            )
        make(choice.quantity)
    }

    private fun ProtectedAccess.canMake(): Boolean {
        if (player.isFeatureOn(Feature.QuestGates) && vars[CannonballVarps.dwarf_cannon] < DWARF_CANNON_COMPLETE) {
            mes("You need to complete Dwarf Cannon to make cannonballs.")
            return false
        }
        if (player.smithingLvl < LEVEL) {
            mes("You need a Smithing level of $LEVEL to make cannonballs.")
            return false
        }
        if (CannonballObjs.ammo_mould !in inv) {
            mes("You need an ammo mould to make cannonballs.")
            return false
        }
        if (CannonballObjs.steel_bar !in inv) {
            mes("You need steel bars to make cannonballs.")
            return false
        }
        return true
    }

    private fun ProtectedAccess.make(remaining: Int) {
        if (!canMake()) return
        anim(SmithingSeqs.furnace)
        spam("You heat the steel bar into a liquid state.")
        invDel(inv, CannonballObjs.steel_bar, 1)
        invAdd(inv, CannonballObjs.cannonball, BALLS_PER_BAR)
        statAdvance(stats.smithing, XP_PER_BAR * xpMods.get(player, stats.smithing))
        spam("You remove the cannonballs from the mould.")
        // Morytania Medium: "Make a batch of cannonballs at the Port Phasmatys furnace." (authored
        // bounds: the town, furnace at 3687,3479).
        val c = player.coords
        if (c.x in 3650..3710 && c.z in 3455..3510) diaries.complete(player, DiaryTask.MorytaniaCannonballs)
        if (remaining > 1 && CannonballObjs.steel_bar in inv) {
            weakQueue(CannonballQueues.make, TICKS_PER_BAR, remaining - 1)
        }
    }

    private companion object {
        const val LEVEL = 35
        const val BALLS_PER_BAR = 4
        const val XP_PER_BAR = 25.6
        /** Wiki "Steel cannonball" recipe (ammo mould, either mould): "Make-X is 8, then 10 ticks". The first bar here is at once. */
        const val TICKS_PER_BAR = 10
        const val MAX_MAKE = 28
        const val GRANITE_LEVEL = 50
        /** Dwarf Cannon quest varp value once the quest is complete. */
        const val DWARF_CANNON_COMPLETE = 11
    }
}

internal object CannonballObjs : ObjReferences() {
    val steel_bar = find("steel_bar")
    val ammo_mould = find("ammo_mould")
    val cannonball = find("mcannonball")
    val granite_dust = find("granite_dust")
    val granite_cannonball = find("granite_cannonball")
}

internal object CannonballQueues : QueueReferences() {
    /** Custom queue (65504, skilling range). */
    val make = find("smithing_cannonballs")
}

internal object CannonballVarps : VarpReferences() {
    /** Client varp 0: Dwarf Cannon quest progress. */
    val dwarf_cannon = find("mcannon")
}
