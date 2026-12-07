package org.rsmod.content.other.animlog

import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.openrs2.cache.Cache
import org.rsmod.api.testing.GameTestState

/**
 * The b147 gap (manager 2026-12-06 23:2x): anim.log said `skel=ok` for Obor (npc 7416,
 * hillgiant_boss) playing seq 424 (human_unarmedblock), which visibly tears his model. Seq 424 is
 * on the human skeleton (0); Obor's ready anim 4650 is on the giant skeleton (1081).
 */
class SeqSkeletonsTest {
    @Test
    fun GameTestState.`human block seq on Obor's giant rig is a mismatch`() {
        Cache.open(Path.of(".data/cache/vanilla")).use { cache ->
            val skeletons = SeqSkeletons(cache, cacheTypes.seqs)
            val obor = cacheTypes.npcs.getValue(OBOR)

            assertEquals(HUMAN_SKELETON, skeletons.skeletonOf(HUMAN_UNARMED_BLOCK))
            assertEquals(GIANT_SKELETON, skeletons.rigOf(obor))

            val result = skeletons.check(obor, HUMAN_UNARMED_BLOCK)
            assertEquals(SeqSkeletons.Status.MISMATCH, result.status, "lastError=${skeletons.lastError}")
            assertEquals(HUMAN_SKELETON, result.seqSkeleton)
            assertEquals(GIANT_SKELETON, result.rigSkeleton)
        }
    }

    @Test
    fun GameTestState.`Obor's own giant attack seq is ok`() {
        Cache.open(Path.of(".data/cache/vanilla")).use { cache ->
            val skeletons = SeqSkeletons(cache, cacheTypes.seqs)
            val result = skeletons.check(cacheTypes.npcs.getValue(OBOR), GIANT_BASIC_ATTACK)
            assertEquals(SeqSkeletons.Status.OK, result.status, "lastError=${skeletons.lastError}")
        }
    }

    @Test
    fun GameTestState.`a seq with no type is no-base, never ok`() {
        Cache.open(Path.of(".data/cache/vanilla")).use { cache ->
            // A seq id with no type: NO_BASE, not OK (and not a mismatch either).
            val skeletons = SeqSkeletons(cache, emptyMap())
            val result = skeletons.check(cacheTypes.npcs.getValue(OBOR), HUMAN_UNARMED_BLOCK)
            assertEquals(SeqSkeletons.Status.NO_BASE, result.status)
        }
    }

    private companion object {
        const val OBOR = 7416
        const val HUMAN_UNARMED_BLOCK = 424
        const val GIANT_BASIC_ATTACK = 4652
        const val HUMAN_SKELETON = 0
        const val GIANT_SKELETON = 1081
    }
}
