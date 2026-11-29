package org.rsmod.content.skills.prayer.scripts

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.isHeldOpBound
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.script.onOpHeld2
import org.rsmod.api.script.onOpHeld3
import org.rsmod.api.script.onOpHeld4
import org.rsmod.api.script.onOpHeld5
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.skills.prayer.configs.BoneXp
import org.rsmod.content.skills.prayer.configs.prayer_seqs
import org.rsmod.game.MapClock
import org.rsmod.game.inv.Inventory
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.synth.SynthType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

// Bury (bones) and Scatter (demonic ashes). Out of scope: Ectofuntus, bonecrusher, ash sanctifier.
// Barbarian pyre bonus (Wiki "Chewed bones"): after Barbarian Training's Firemaking lessons
// (`brut_craft_ship` 3), each pyre ship burnt with chewed bones stores bonus bones
// (`brut_prayer_total`); each bone buried while any are stored gives 3x xp and uses one.
class BoneBurying
@Inject
constructor(private val objTypes: ObjTypeList, private val mapClock: MapClock) :
    PluginScript() {
    override fun ScriptContext.startup() {
        // Bind the "Bury" op of every bone obj in the cache that we have a Wiki xp value for. The
        // op slot is read from the cache rather than assumed, and noted (cert) variants have no
        // held ops so they are skipped naturally.
        for (type in objTypes.values) {
            BoneXp.buryXp(type)?.let { xp -> bindHeldOp(type, "Bury") { inv, slot -> bury(inv, slot, type, xp) } }
            BoneXp.scatterXp(type)?.let { xp ->
                bindHeldOp(type, "Scatter") { inv, slot -> scatter(inv, slot, type, xp) }
            }
        }
    }

    private fun ScriptContext.bindHeldOp(
        type: UnpackedObjType,
        label: String,
        action: ProtectedAccess.(Inventory, Int) -> Unit,
    ) {
        for ((index, text) in type.iop.withIndex()) {
            if (!text.equals(label, ignoreCase = true)) {
                continue
            }
            when (index + 1) {
                1 -> if (!isHeldOpBound(type, 1)) onOpHeld1(type) { action(it.inventory, it.slot) }
                2 -> if (!isHeldOpBound(type, 2)) onOpHeld2(type) { action(it.inventory, it.slot) }
                3 -> if (!isHeldOpBound(type, 3)) onOpHeld3(type) { action(it.inventory, it.slot) }
                4 -> if (!isHeldOpBound(type, 4)) onOpHeld4(type) { action(it.inventory, it.slot) }
                5 -> if (!isHeldOpBound(type, 5)) onOpHeld5(type) { action(it.inventory, it.slot) }
            }
        }
    }

    private fun ProtectedAccess.bury(
        inventory: Inventory,
        slot: Int,
        type: UnpackedObjType,
        xp: Double,
    ) {
        // Bones can be buried once every 2 ticks.
        if (actionDelay > mapClock) {
            return
        }
        val obj = inventory[slot] ?: return
        if (obj.id != type.id) {
            return
        }
        actionDelay = mapClock + 2

        invDel(inventory, type, count = 1, slot = slot)
        mes("You dig a hole in the ground...")
        anim(prayer_seqs.human_pickupfloor)
        soundSynth(bury_sound)
        // Base Wiki xp; the server-wide prayer xp multiplier is applied in `statAdvance`.
        val bonus = barbarianBonus()
        statAdvance(stats.prayer, if (bonus) xp * BARBARIAN_MULTIPLIER else xp)
        mes("You bury the bones.")
        if (bonus) {
            mes("You gain extra prayer experience as the ancestral barbarian spirits watch over you.")
        }
    }

    /** Uses one stored barbarian bonus bone, if the player has one. */
    private fun ProtectedAccess.barbarianBonus(): Boolean {
        if (player.vars[BarbarianPrayerVarBits.craft_ship] < FIREMAKING_REPORTED) return false
        val stored = player.vars[BarbarianPrayerVarBits.prayer_total]
        if (stored <= 0) return false
        VarPlayerIntMapSetter.set(player, BarbarianPrayerVarBits.prayer_total, stored - 1)
        return true
    }

    private fun ProtectedAccess.scatter(
        inventory: Inventory,
        slot: Int,
        type: UnpackedObjType,
        xp: Double,
    ) {
        // Same 2-tick cadence as burying.
        if (actionDelay > mapClock) {
            return
        }
        val obj = inventory[slot] ?: return
        if (obj.id != type.id) {
            return
        }
        actionDelay = mapClock + 2

        invDel(inventory, type, count = 1, slot = slot)
        anim(prayer_seqs.farming_ingredient_sprinkle)
        statAdvance(stats.prayer, xp)
        mes("You scatter the ashes.")
    }

    private companion object {
        /** Synth 2738 (bury bones) has no symbol name in the rev 233 symbol dump. */
        val bury_sound = SynthType(internalId = 2738, internalName = "bury_bones")

        /** Wiki "Chewed bones": "a 3x experience bonus to the next few bones buried". */
        const val BARBARIAN_MULTIPLIER = 3.0
        const val FIREMAKING_REPORTED = 3

    }
}

/** Barbarian Training (cache varbits; content/quests barbariantraining). */
internal object BarbarianPrayerVarBits : VarBitReferences() {
    val craft_ship = find("brut_craft_ship")
    val prayer_total = find("brut_prayer_total")
}
