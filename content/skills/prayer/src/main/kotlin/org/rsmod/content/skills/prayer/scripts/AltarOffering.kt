package org.rsmod.content.skills.prayer.scripts

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onPlayerQueueWithArgs
import org.rsmod.api.type.refs.queue.QueueReferences
import org.rsmod.content.skills.prayer.configs.BoneXp
import org.rsmod.content.skills.prayer.configs.prayer_seqs
import org.rsmod.content.skills.prayer.configs.prayer_spotanims
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Local-server tweak (Ryan): bones can be offered on ANY prayer altar in the game for gilded-altar
 * xp ([BoneXp.ALTAR_OFFER_MULTIPLIER] x bury xp). Offering continues through the inventory until
 * the player runs out of that bone or does something else.
 *
 * The repeat is a weak queue (like Smelting): `delay()` between offers kept the player delayed, so
 * walk/op clicks were dropped and the player was stuck until the bones ran out (Ryan, 2026-11-29).
 * A walk or any new op clears weak queues, which stops the offering.
 */
class AltarOffering
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val worldRepo: WorldRepository,
    private val random: GameRandom,
) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        // Prayer altars are any loc whose name mentions "altar" and that has a pray op
        // ("Pray-at", "Pray"). This skips runecrafting altars and decorative altar parts.
        var count = 0
        for (type in locTypes.values) {
            if (!type.isPrayerAltar()) {
                continue
            }
            onOpLocU(type) { startOffering(it.loc, it.objType) }
            count++
        }
        onPlayerQueueWithArgs<OfferJob>(AltarQueues.offer) { offer(it.args) }
        logger.info { "Bone offering enabled on $count prayer altar loc types." }
    }

    private fun UnpackedLocType.isPrayerAltar(): Boolean {
        if (!name.contains("altar", ignoreCase = true)) {
            return false
        }
        return op.any { it != null && it.startsWith("Pray", ignoreCase = true) }
    }

    private fun ProtectedAccess.startOffering(altar: BoundLocInfo, bone: UnpackedObjType) {
        val baseXp = BoneXp.buryXp(bone)
        if (baseXp == null) {
            mes("Nothing interesting happens.")
            return
        }
        offer(OfferJob(altar, bone, baseXp))
    }

    /** One offering; queues the next while that bone is still carried. */
    private fun ProtectedAccess.offer(job: OfferJob) {
        if (job.bone !in inv) return
        // Wiki "Pay-to-play Prayer training": the Wilderness Chaos Temple altar has "an additional
        // 50% chance for each offering to not be consumed".
        val spared = job.altar.isWildernessChaosAltar() && random.of(2) == 0
        if (!spared && invDel(inv, job.bone, count = 1).failure) {
            return
        }
        faceSquare(job.altar.coords)
        anim(prayer_seqs.human_bone_sacrifice)
        spotanimMap(worldRepo, prayer_spotanims.poh_bone_sacrifice, job.altar.coords)
        statAdvance(stats.prayer, job.baseXp * BoneXp.ALTAR_OFFER_MULTIPLIER)
        if (spared) {
            mes("The Dark Lord spares your sacrifice but still rewards you for your efforts.") // Authored (not Wiki).
        } else {
            mes("The gods are pleased with your offering.")
        }
        if (job.bone in inv) {
            weakQueue(AltarQueues.offer, OFFER_TICKS, job)
        }
    }

    private fun BoundLocInfo.isWildernessChaosAltar(): Boolean =
        coords.level == 0 && coords.x in WILD_CHAOS_X && coords.z in WILD_CHAOS_Z

    private class OfferJob(val altar: BoundLocInfo, val bone: UnpackedObjType, val baseXp: Double)

    private companion object {
        /**
         * Altar offering cadence. Authored (not Wiki): Wiki "Gilded altar" and "Chaos altar (Prayer)" (read 12-29)
         * give no ticks per bone offered (rsmod-backlog#1228).
         */
        const val OFFER_TICKS = 3
        /** The Wilderness Chaos Temple's altar (`chaosaltar`, 2947,3820). */
        val WILD_CHAOS_X = 2945..2950
        val WILD_CHAOS_Z = 3818..3823
    }
}

internal object AltarQueues : QueueReferences() {
    val offer = find("prayer_altar_offer")
}
