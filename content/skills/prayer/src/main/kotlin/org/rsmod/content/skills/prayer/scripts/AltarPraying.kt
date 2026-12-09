package org.rsmod.content.skills.prayer.scripts

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.hat
import org.rsmod.api.player.legs
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.basePrayerLvl
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.statRestore
import org.rsmod.api.player.torso
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.skills.prayer.configs.prayer_seqs
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.synth.SynthType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * "Pray-at" / "Pray" on any loc restores Prayer points to the base level (church altars, chaos
 * altar, god altars...). Bound by op label, so it never overlaps [AltarOffering]'s use-item
 * (bones on altar) binding.
 */
class AltarPraying
@Inject
constructor(private val locTypes: LocTypeList, private val diaries: AchievementDiaries) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        var count = 0
        for (type in locTypes.values) {
            for ((index, text) in type.op.withIndex()) {
                val label = text?.trim() ?: continue
                if (!label.equals("Pray-at", ignoreCase = true) && !label.equals("Pray", ignoreCase = true)) {
                    continue
                }
                bind(type, index + 1)
                count++
            }
        }
        logger.info { "Prayer: bound Pray-at on $count loc types." }
    }

    private fun ScriptContext.bind(type: UnpackedLocType, op: Int) {
        when (op) {
            1 -> if (!isLocOpBound(type, 1)) onOpLoc1(type) { pray(it.loc) }
            2 -> if (!isLocOpBound(type, 2)) onOpLoc2(type) { pray(it.loc) }
            3 -> if (!isLocOpBound(type, 3)) onOpLoc3(type) { pray(it.loc) }
            4 -> if (!isLocOpBound(type, 4)) onOpLoc4(type) { pray(it.loc) }
            5 -> if (!isLocOpBound(type, 5)) onOpLoc5(type) { pray(it.loc) }
        }
    }

    private fun ProtectedAccess.pray(altar: BoundLocInfo) {
        faceSquare(altar.coords)
        guthixAltarDiary(altar)
        // Varrock Hard: "Pray at the altar in Varrock palace with Smite active." (the palace's first
        // floor, Quest Helper zone 3199-3227, 3466-3501; Smite drains, so the points are not full).
        val palace = altar.coords
        if (palace.level == 1 && palace.x in PALACE_X && palace.z in PALACE_Z && player.vars[varbits.smite] != 0) {
            diaries.complete(player, DiaryTask.VarrockSmiteAltar)
        }
        // Lumbridge & Draynor Hard: "Recharge your prayer at Emir's Arena with Smite activated." (the
        // arena's altar, cache map 3376,3285; Smite drains, so the points are not full).
        if (palace.level == 0 && palace.x == EMIRS_ALTAR_X && palace.z == EMIRS_ALTAR_Z && player.vars[varbits.smite] != 0) {
            diaries.complete(player, DiaryTask.LumbSmiteAltar)
        }
        // Morytania Hard: "Pray at the Altar of Nature with Piety activated." (the Nature Grotto's altar;
        // Piety drains, so the points are not full).
        if (palace.level == 1 && palace.x in GROTTO_X && palace.z in GROTTO_Z && player.vars[varbits.piety] != 0) {
            diaries.complete(player, DiaryTask.MorytaniaPietyAltar)
        }
        if (player.prayerLvl >= player.basePrayerLvl) {
            mes("You already have full Prayer points.")
            return
        }
        val restored = player.basePrayerLvl - player.prayerLvl
        anim(prayer_seqs.human_pray)
        soundSynth(prayer_recharge)
        player.statRestore(stats.prayer)
        mes("You recharge your Prayer points.")
        // Ardougne Easy: "Use the altar in East Ardougne's church." (needs less than full points).
        val at = altar.coords
        // Falador Hard: "Recharge your prayer in the Port Sarim church while wearing full Proselyte."
        // (Rimmington church, Wiki map 2999,3182 12x16; a tasset counts as the legs).
        val proselyte =
            player.hat?.id == AltarObjs.proselyte_helm.id &&
                player.torso?.id == AltarObjs.proselyte_body.id &&
                (player.legs?.id == AltarObjs.proselyte_legs.id || player.legs?.id == AltarObjs.proselyte_tasset.id)
        if (proselyte && at.level == 0 && at.x in SARIM_CHURCH_X && at.z in SARIM_CHURCH_Z) {
            diaries.complete(player, DiaryTask.FaladorProselyteAltar)
        }
        if (at.level == 0 && at.x in ARDY_CHURCH_X && at.z in ARDY_CHURCH_Z) {
            diaries.complete(player, DiaryTask.ArdyAltar)
        }
        // Kourend & Kebos Easy: "Pray at the Altar in Kourend Castle" (its top floor; Quest
        // Helper 1617,3673,2).
        if (at.level == 2 && at.x in KOUREND_CASTLE_X && at.z in KOUREND_CASTLE_Z) {
            diaries.complete(player, DiaryTask.KourendCastleAltar)
        }
        // Wilderness Easy: "Pray at the Chaos Altar in the Western Wilderness." (Quest Helper
        // 2947,3821: the Chaos Temple's altar, level 38 Wilderness).
        if (at.level == 0 && at.x in CHAOS_TEMPLE_X && at.z in CHAOS_TEMPLE_Z) {
            diaries.complete(player, DiaryTask.WildernessChaosAltar)
        }
        // Desert Elite: "Restore at least 85 Prayer points when praying at the Altar in Sophanem."
        // (Quest Helper DesertElite's contact_high_priest_temple_altar at 3281,2774.)
        if (restored >= 85 && at.level == 0 && at.x in 3279..3283 && at.z in 2772..2776) {
            diaries.complete(player, DiaryTask.DesertSophanemPrayer)
        }
        // Morytania Easy: "Restore your prayer points at the nature altar." (the Nature Grotto's
        // altar, Quest Helper 3442,9741,1).
        if (at.level == 1 && at.x in GROTTO_X && at.z in GROTTO_Z) {
            diaries.complete(player, DiaryTask.MorytaniaGrotto)
        }
    }

    /**
     * Falador Medium: "Pray at the Altar of Guthix in Taverley whilst wearing full Initiate." (the
     * stone circle's altar, 2925,3483; counts at full Prayer too, so it runs before that check).
     */
    private fun ProtectedAccess.guthixAltarDiary(altar: BoundLocInfo) {
        val at = altar.coords
        if (at.level != 0 || at.x !in 2920..2930 || at.z !in 3478..3488) return
        val full =
            player.hat?.id == AltarObjs.initiate_helm.id &&
                player.torso?.id == AltarObjs.initiate_body.id &&
                player.legs?.id == AltarObjs.initiate_legs.id
        if (full) diaries.complete(player, DiaryTask.FaladorGuthixAltar)
    }

    private companion object {
        /** East Ardougne church's altar (Wiki diary map pin 2618, 3309), with margin. */
        val ARDY_CHURCH_X = 2612..2624
        val ARDY_CHURCH_Z = 3303..3315
        /** Kourend Castle's top-floor altar (1617,3673), with margin. */
        val KOUREND_CASTLE_X = 1611..1623
        val PALACE_X = 3199..3227
        val PALACE_Z = 3466..3501
        const val EMIRS_ALTAR_X = 3376
        const val EMIRS_ALTAR_Z = 3285
        val SARIM_CHURCH_X = 2993..3005
        val SARIM_CHURCH_Z = 3174..3190
        val KOUREND_CASTLE_Z = 3667..3679
        /** The Chaos Temple (2947,3821), with margin. */
        val CHAOS_TEMPLE_X = 2941..2953
        val CHAOS_TEMPLE_Z = 3815..3827
        /** The Nature Grotto's altar (3442,9741,1), with margin. */
        val GROTTO_X = 3436..3448
        val GROTTO_Z = 9735..9747

        /** Synth 2674 (prayer recharge) has no symbol name in the rev 233 symbol dump. */
        val prayer_recharge = SynthType(internalId = 2674, internalName = "prayer_recharge")
    }
}

internal object AltarObjs : ObjReferences() {
    val initiate_helm = find("basic_tk_helm")
    val initiate_body = find("basic_tk_body")
    val initiate_legs = find("basic_tk_legs")
    val proselyte_helm = find("basic_tk_rank2_helm")
    val proselyte_body = find("basic_tk_rank2_body")
    val proselyte_legs = find("basic_tk_rank2_legs")
    val proselyte_tasset = find("basic_tk_rank2_plateskirt")
}
