package org.rsmod.game.type.seq

import kotlin.math.ceil
import org.rsmod.game.type.CacheType
import org.rsmod.game.type.HashedCacheType

public sealed class SeqType : CacheType() {
    internal abstract var internalPriority: Int

    public val priority: Int
        get() = internalPriority

    public fun isType(other: SeqType): Boolean = other.internalId == internalId
}

public data class HashedSeqType(
    override var startHash: Long?,
    override var internalName: String?,
    override var internalId: Int? = null,
    override var internalPriority: Int = 0,
) : HashedCacheType, SeqType() {
    public val autoResolve: Boolean = startHash == null

    override fun toString(): String =
        "SeqType(internalId=$internalId, internalName=$internalName, supposedHash=$supposedHash)"

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HashedSeqType) return false
        if (startHash != other.startHash) return false
        if (internalId != other.internalId) return false
        return true
    }

    override fun hashCode(): Int {
        var result = internalId?.hashCode() ?: 0
        result = 31 * result + (startHash?.hashCode() ?: 0)
        return result
    }
}

public data class UnpackedSeqType(
    public val frameGroup: ShortArray,
    public val frameIndex: ShortArray,
    public val delay: ShortArray,
    public val loops: Int,
    public val walkMerge: IntArray,
    public val stretches: Boolean,
    public val replaceHeldRight: Int,
    public val replaceHeldLeft: Int,
    public val maxLoops: Int,
    public val preanimMove: PreanimMove?,
    public val postanimMove: PostanimMove?,
    public val duplicateBehaviour: Int,
    public val iframeGroup: ShortArray,
    public val iframeIndex: ShortArray,
    public val sounds: Array<SeqFrameSound>,
    public val keyframeSet: Int,
    public val mayaAnimationSounds: Map<Int, SeqFrameSound>?,
    public val keyframeRangeStart: Int,
    public val keyframeRangeEnd: Int,
    public val keyframeWalkMerge: BooleanArray,
    public val debugName: String?,
    public val crossWorldSound: Boolean,
    public val totalDelay: Int = delay.sum(),
    public val tickDuration: Int = seqTickDuration(delay, keyframeRangeStart, keyframeRangeEnd),
    override var internalPriority: Int,
    override var internalId: Int?,
    override var internalName: String?,
) : SeqType() {
    private val identityHash by lazy { computeIdentityHash() }

    public fun toHashedType(): HashedSeqType =
        HashedSeqType(
            startHash = identityHash,
            internalName = internalName,
            internalId = internalId,
            internalPriority = priority,
        )

    public fun computeIdentityHash(): Long {
        var result = frameGroup.contentHashCode().toLong()
        result = 61 * result + frameIndex.contentHashCode()
        result = 61 * result + delay.contentHashCode()
        result = 61 * result + loops
        result = 61 * result + walkMerge.contentHashCode()
        result = 61 * result + replaceHeldRight
        result = 61 * result + replaceHeldLeft
        result = 61 * result + maxLoops
        result = 61 * result + (preanimMove?.id ?: -1)
        result = 61 * result + (postanimMove?.id ?: -1)
        result = 61 * result + duplicateBehaviour
        result = 61 * result + (internalId?.hashCode() ?: 0)
        return result and 0x7FFFFFFFFFFFFFFF
    }

    override fun toString(): String =
        "UnpackedSeqType(" +
            "internalName=$internalName, " +
            "internalId=$internalId, " +
            "frameGroup=${frameGroup.contentToString()}, " +
            "frameIndex=${frameIndex.contentToString()}, " +
            "delay=${delay.contentToString()}, " +
            "loops=$loops, " +
            "walkMerge=${walkMerge.contentToString()}, " +
            "stretches=$stretches, " +
            "priority=$priority, " +
            "replaceHeldRight=$replaceHeldRight, " +
            "replaceHeldLeft=$replaceHeldLeft, " +
            "maxLoops=$maxLoops, " +
            "preanimMove=$preanimMove, " +
            "postanimMove=$postanimMove, " +
            "duplicateBehaviour=$duplicateBehaviour, " +
            "crossWorldSound=$crossWorldSound, " +
            "iframeGroup=${iframeGroup.contentToString()}, " +
            "iframeIndex=${iframeIndex.contentToString()}, " +
            "sounds=${sounds.contentToString()}, " +
            "keyframeSet=$keyframeSet, " +
            "mayaAnimationSounds=$mayaAnimationSounds, " +
            "keyframeRangeStart=$keyframeRangeStart, " +
            "keyframeRangeEnd=$keyframeRangeEnd, " +
            "keyframeWalkMerge=${keyframeWalkMerge.contentToString()}" +
            ")"

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UnpackedSeqType) return false
        if (internalId != other.internalId) return false
        if (!frameGroup.contentEquals(other.frameGroup)) return false
        if (!frameIndex.contentEquals(other.frameIndex)) return false
        if (!delay.contentEquals(other.delay)) return false
        if (loops != other.loops) return false
        if (!walkMerge.contentEquals(other.walkMerge)) return false
        if (stretches != other.stretches) return false
        if (priority != other.priority) return false
        if (replaceHeldRight != other.replaceHeldRight) return false
        if (replaceHeldLeft != other.replaceHeldLeft) return false
        if (maxLoops != other.maxLoops) return false
        if (preanimMove != other.preanimMove) return false
        if (postanimMove != other.postanimMove) return false
        if (duplicateBehaviour != other.duplicateBehaviour) return false
        if (crossWorldSound != other.crossWorldSound) return false
        if (!iframeGroup.contentEquals(other.iframeGroup)) return false
        if (!iframeIndex.contentEquals(other.iframeIndex)) return false
        if (!sounds.contentEquals(other.sounds)) return false
        if (keyframeSet != other.keyframeSet) return false
        if (mayaAnimationSounds != other.mayaAnimationSounds) return false
        if (keyframeRangeStart != other.keyframeRangeStart) return false
        if (keyframeRangeEnd != other.keyframeRangeEnd) return false
        if (!keyframeWalkMerge.contentEquals(other.keyframeWalkMerge)) return false
        return true
    }

    override fun hashCode(): Int = computeIdentityHash().toInt()
}

/** Server ticks a seq plays for: its frame delays ([tickDuration]), else its keyframe range. */
internal fun seqTickDuration(delay: ShortArray, keyframeRangeStart: Int, keyframeRangeEnd: Int): Int =
    if (delay.isEmpty()) keyframeTickDuration(keyframeRangeStart, keyframeRangeEnd) else delay.tickDuration()

/**
 * Server ticks a keyframe ("maya") seq plays for: it has no frame delays, and its keyframe range
 * (cache opcode 15) runs from [start] to [end] in client cycles of 20 ms, rounded up to whole ticks
 * as [tickDuration] rounds (npc_muspah_death_01 0..210: 4.2 s, 7 ticks). No range: 0.
 */
internal fun keyframeTickDuration(start: Int, end: Int): Int =
    if (end <= start) 0 else ceil((end - start) * 20 / 600.0).toInt()

/**
 * Server ticks a seq plays for. Each delay is read unsigned: the cache stores them as unsigned
 * shorts, so a "hold the last pose" frame of 34464 must not turn into -31072 (swan_queen_death
 * 3993: [5 x19, 34464]); like any trailing delay over 30 it is dropped for a 5-frame buffer.
 */
internal fun ShortArray.tickDuration(): Int {
    val delays = map { it.toInt() and 0xFFFF }
    val validDelays = delays.dropLastWhile { it > 30 }
    val buffer = if (validDelays.size != size) 5 else 0
    val duration = (validDelays.sum() + buffer) * 20
    return ceil(duration / 600.0).toInt()
}
