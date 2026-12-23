package org.rsmod.content.bosses

import java.nio.file.Path
import org.junit.jupiter.api.Test
import org.openrs2.cache.Cache
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.hydra.HydraAttackSeqs
import org.rsmod.content.other.animlog.SeqSkeletons
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.game.type.seq.SeqType

/**
 * The Alchemical Hydra's four forms are four rigs. His script plays each attack's anim by form (HydraAttackSeqs: his spec's
 * attacks name none, as every one of them runs a special), and the head sway after a style's third attack: every one of
 * them must be on the rig of the form that plays it, read from the cache as tools/quest-check/npc_anim_skeletons.py does
 * (SeqSkeletons). A form's seq on another form tears the model: the check must tell them apart.
 */
class AlchemicalHydraAnimRigsTest {
    @Test
    fun GameTestState.`every anim his script plays is on the rig of the form that plays it`() {
        Cache.open(Path.of(".data/cache/vanilla")).use { cache ->
            val rigs = SeqSkeletons(cache, cacheTypes.seqs)
            val plays =
                HydraAttackSeqs.byForm.flatMap { (form, seqs) -> listOf(form to seqs.ranged, form to seqs.magic, form to seqs.special) } +
                    HydraAttackSeqs.swayByForm.map { (form, seq) -> form to seq }
            check(plays.size == 15) { "plays ${plays.size}: $plays" }
            val bad =
                plays.mapNotNull { (form, seq) ->
                    val result = rigs.check(npc(form), seqId(seq))
                    if (result.status == SeqSkeletons.Status.OK) {
                        null
                    } else {
                        "$form plays ${seq.internalName}: ${result.status} (seq skeleton ${result.seqSkeleton}, rig ${result.rigSkeleton})"
                    }
                }
            check(bad.isEmpty()) { bad.joinToString("\n") + "\nlastError=${rigs.lastError}" }
            // The check tells his rigs apart: the enraged form's ranged anim on the serpentine form is a mismatch.
            val wrong = rigs.check(npc("hydraboss"), seqId(HydraAttackSeqs.byForm.getValue("hydraboss_2").ranged))
            check(wrong.status == SeqSkeletons.Status.MISMATCH) { "stage 4 ranged on the serpentine form: $wrong" }
        }
    }

    private fun GameTestState.npc(name: String): UnpackedNpcType = cacheTypes.npcs.values.first { it.internalName == name }

    private fun GameTestState.seqId(seq: SeqType): Int = cacheTypes.seqs.entries.first { it.value.internalName == seq.internalName }.key
}
