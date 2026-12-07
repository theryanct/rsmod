package org.rsmod.content.other.animlog

import org.openrs2.cache.Cache
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.game.type.seq.UnpackedSeqType

/**
 * Seq skeleton (framebase) lookup, memoised per seq: the u16 at the start of the seq's first frame
 * file (archive 0) or, for keyframe ("maya") seqs, at offset 1 of its keyframe set (archive 22).
 * Same rule as tools/quest-check/npc_anim_skeletons.py.
 *
 * A skeleton that can't be read is [UNKNOWN] (never "ok"): b147 logged every npc seq as ok
 * because each read failed and failures passed the check (Obor's human block seq 424, skeleton 0,
 * on his giant rig, skeleton 1081).
 */
class SeqSkeletons(private val cache: Cache, private val seqs: Map<Int, UnpackedSeqType>) {
    private val skeletons = HashMap<Int, Int>()

    /** The last read error (class + message), for the log. */
    var lastError: String? = null
        private set

    fun skeletonOf(seqId: Int): Int =
        skeletons.getOrPut(seqId) {
            val seq = seqs[seqId] ?: return@getOrPut NO_SEQ
            try {
                read(seq)
            } catch (e: Exception) {
                lastError = "${e.javaClass.simpleName}: ${e.message}"
                UNKNOWN
            }
        }

    /** The skeleton of [type]'s rig: its ready anim's, else its walk anim's; [NO_SEQ] if neither. */
    fun rigOf(type: UnpackedNpcType): Int {
        val base = type.readyAnim.takeIf { it >= 0 } ?: type.walkAnim
        return if (base < 0) NO_SEQ else skeletonOf(base)
    }

    fun check(type: UnpackedNpcType, seqId: Int): Result {
        val rig = rigOf(type)
        val seq = skeletonOf(seqId)
        return when {
            rig == NO_SEQ || seq == NO_SEQ -> Result(Status.NO_BASE, seq, rig)
            rig == UNKNOWN || seq == UNKNOWN -> Result(Status.UNKNOWN, seq, rig)
            rig != seq -> Result(Status.MISMATCH, seq, rig)
            else -> Result(Status.OK, seq, rig)
        }
    }

    private fun read(seq: UnpackedSeqType): Int {
        val keyframe = seq.keyframeSet != -1
        val buf =
            when {
                keyframe -> cache.read(KEYFRAMES, seq.keyframeSet ushr 16, seq.keyframeSet and 0xFFFF)
                // SeqTypeDecoder's names are swapped vs the cache: op 1 stores the frame FILE ids
                // first, then the GROUP ids (frame id = group << 16 | file), and the decoder reads
                // the first array into frameGroup. So frameIndex holds the group, frameGroup the
                // file (b147: every read hit the wrong group -> FileNotFoundException).
                seq.frameGroup.isNotEmpty() ->
                    cache.read(
                        ANIMS,
                        seq.frameIndex[0].toInt() and 0xFFFF,
                        seq.frameGroup[0].toInt() and 0xFFFF,
                    )
                else -> return NO_SEQ
            }
        try {
            return buf.getUnsignedShort(buf.readerIndex() + if (keyframe) 1 else 0)
        } finally {
            buf.release()
        }
    }

    enum class Status {
        OK,
        MISMATCH,
        UNKNOWN,
        NO_BASE,
    }

    data class Result(val status: Status, val seqSkeleton: Int, val rigSkeleton: Int)

    companion object {
        const val NO_SEQ: Int = -1
        const val UNKNOWN: Int = -2
        private const val ANIMS = 0
        private const val KEYFRAMES = 22
    }
}
