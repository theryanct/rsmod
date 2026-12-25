package org.rsmod.content.other.diaries

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import kotlin.math.min
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.params
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldLabel
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpWorn2
import org.rsmod.api.script.onOpWorn3
import org.rsmod.api.script.onOpWorn4
import org.rsmod.api.script.onOpWorn5
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.api.type.refs.synth.SynthReferences
import org.rsmod.content.skills.magic.utility.AlchemyHooks
import org.rsmod.content.skills.magic.utility.AlchemyHooks.alchemyAnswer
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lumbridge & Draynor Achievement Diary, Easy tier (Ryan 2026-11-29, P2b). The two kill tasks
 * (NpcKilledEvent: the hero of a drop-rolling death) and the Easy reward, Explorer's ring 1. The
 * other ten tasks are hooked where their content is (Agility, EssenceMine, Runecraft, Hans,
 * Thieving, Firemaking, Fishing, Cooking, Mining, One Small Favour's H.A.M. trapdoor); Mikasi's
 * claim is in the Lumbridge module (HatiusCosaintus.kt).
 *
 * Explorer's ring 1 (OSRS Wiki): "Energy" restores 50% run energy twice a day; "Check" shows the
 * day's restores and alchemy casts left. Daily uses are the cache's server varbits
 * (`lumbridge_energy_restore`, `lumbridge_free_alchs`), reset when `daily_reset_lastcheckday`
 * isn't today (00:00 UTC, as OSRS; [diaryDailyReset], shared with the Falador shield). Free Low
 * Alchemy, 30 a day, no Magic xp (Wiki), needs Magic 21: use an item on the ring (the Wiki's "alchemise items by using it on the Explorer's ring"); the
 * "Alchemy" op says so (simplified: the OSRS op selects the spell's item cursor client-side).
 */
class LumbridgeEasyScript
@Inject
constructor(private val objTypes: ObjTypeList, private val diaries: AchievementDiaries) :
    PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        onEvent<NpcKilledEvent> { killed(npc, hero) }
        bindRing("Check", worn = null) { checkRing() }
        bindRing("Energy", worn = "Energy") { restoreEnergy() }
        bindRing("Alchemy", worn = "Alchemy") { alchemy() }
        onOpHeldU(LumbObjs.explorers_ring_1) { ringAlch(it.second, it.secondSlot) }
    }

    private fun killed(npc: Npc, hero: Player) {
        val c = npc.coords
        // "Slay a Cave bug beneath Lumbridge Swamp." (the swamp caves, map squares 49-50 x 149).
        if (npc.id == LumbNpcs.cave_bug.id && c.x in 3136..3263 && c.z in 9536..9599) {
            diaries.complete(hero, DiaryTask.LumbCaveBug)
        }
        // "Kill a Zombie in Draynor Sewers." (map square 48 x 150-151).
        if (LumbNpcs.zombies.any { it.id == npc.id } && c.x in 3072..3135 && c.z in 9600..9727) {
            diaries.complete(hero, DiaryTask.LumbZombie)
        }
    }

    private fun ScriptContext.bindRing(
        label: String,
        worn: String?,
        action: suspend ProtectedAccess.() -> Unit,
    ) {
        val ring = LumbObjs.explorers_ring_1
        if (!onOpHeldLabel(objTypes, ring, label, action)) {
            logger.warn { "Explorer's ring 1: no free \"$label\" op." }
        }
        if (worn == null) return
        val unpacked = objTypes[ring]
        val slot = WEAR_OPS.indexOfFirst { unpacked.paramOrNull(it).equals(worn, ignoreCase = true) }
        when (slot + 2) {
            2 -> onOpWorn2(ring) { action() }
            3 -> onOpWorn3(ring) { action() }
            4 -> onOpWorn4(ring) { action() }
            5 -> onOpWorn5(ring) { action() }
            else -> logger.warn { "Explorer's ring 1: no worn \"$worn\" op." }
        }
    }

    // Authored message texts (the Wiki gives the content, not the exact wording).
    private fun ProtectedAccess.checkRing() {
        diaryDailyReset()
        val energy = ENERGY_PER_DAY - vars[DailyVarBits.lumbridge_energy_used]
        val alchs = ALCHS_PER_DAY - vars[DailyVarBits.lumbridge_alchs_used]
        mes("Your Explorer's ring has $energy run energy restores and $alchs alchemy casts left today.")
    }

    private fun ProtectedAccess.restoreEnergy() {
        diaryDailyReset()
        val used = vars[DailyVarBits.lumbridge_energy_used]
        if (used >= ENERGY_PER_DAY) {
            mes("Your Explorer's ring has no run energy restores left today.") // Authored
            return
        }
        if (player.runEnergy >= constants.run_max_energy) {
            mes("Your run energy is already full.") // Authored
            return
        }
        vars[DailyVarBits.lumbridge_energy_used] = used + 1
        player.runEnergy = min(constants.run_max_energy, player.runEnergy + constants.run_max_energy / 2)
        val left = ENERGY_PER_DAY - used - 1
        val noun = if (left == 1) "restore" else "restores"
        mes("Your Explorer's ring restores some of your run energy. You have $left $noun left today.")
    }

    private fun ProtectedAccess.alchemy() {
        diaryDailyReset()
        val left = ALCHS_PER_DAY - vars[DailyVarBits.lumbridge_alchs_used]
        mes("Use an item on your Explorer's ring to alchemise it. You have $left casts left today.") // Authored
    }

    private suspend fun ProtectedAccess.ringAlch(target: UnpackedObjType, slot: Int) {
        diaryDailyReset()
        if (player.magicLvl < LOW_ALCH_LEVEL) {
            mes("You need a Magic level of $LOW_ALCH_LEVEL to cast Low Level Alchemy.") // Authored
            return
        }
        val used = vars[DailyVarBits.lumbridge_alchs_used]
        if (used >= ALCHS_PER_DAY) {
            mes("Your Explorer's ring has no alchemy casts left today.") // Authored
            return
        }
        if (target.id == LumbObjs.coins.id) {
            mes("Coins are already made of gold.")
            return
        }
        if (target.id == LumbObjs.explorers_ring_1.id) return
        // The same hooks as the spells (AlchemyHooks): an item another module refuses or prices is so here too.
        val answer = alchemyAnswer(objTypes[target], high = false)
        if (answer is AlchemyHooks.Answer.Refuse) {
            mes(answer.message)
            return
        }
        val pay = answer as? AlchemyHooks.Answer.Pay
        val coins = pay?.count ?: (objTypes.uncert(target).cost * 2 / 5)
        val obj = inv[slot] ?: return
        if (obj.id != target.id) return
        anim(RingSeqs.low_alchemy)
        spotanim(RingSpots.low_alchemy, height = 92)
        soundSynth(RingSynths.low_alchemy)
        invDel(inv, objTypes[obj], 1, slot = slot)
        if (coins > 0) invAdd(inv, pay?.coins ?: LumbObjs.coins, coins)
        vars[DailyVarBits.lumbridge_alchs_used] = used + 1
        delay(LOW_ALCH_DELAY)
    }

    private companion object {
        const val ENERGY_PER_DAY = 2
        const val ALCHS_PER_DAY = 30
        const val LOW_ALCH_LEVEL = 21
        const val LOW_ALCH_DELAY = 3
        val WEAR_OPS = listOf(params.wear_op1, params.wear_op2, params.wear_op3, params.wear_op4)
    }
}

internal object LumbNpcs : NpcReferences() {
    val cave_bug = find("swamp_cave_bug")
    val zombies =
        listOf(
            find("zombie_unarmed"),
            find("zombie_unarmed2"),
            find("zombie_unarmed3"),
            find("zombie_unarmed4"),
            find("zombie_unarmed5"),
            find("zombie_unarmed6"),
            find("zombie_unarmed_city1"),
        )
}

internal object LumbObjs : ObjReferences() {
    val explorers_ring_1 = find("lumbridge_ring_easy")
    val coins = find("coins")
}

internal object RingSeqs : SeqReferences() {
    val low_alchemy = find("human_castlowlvlalchemy")
}

internal object RingSpots : SpotanimReferences() {
    val low_alchemy = find("lowlvlalchemy_casting")
}

internal object RingSynths : SynthReferences() {
    val low_alchemy = find("low_alchemy")
}
