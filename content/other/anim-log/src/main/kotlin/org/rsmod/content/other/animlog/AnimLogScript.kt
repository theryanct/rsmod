package org.rsmod.content.other.animlog

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.openrs2.cache.Cache
import org.rsmod.annotations.GameCache
import org.rsmod.api.game.process.GameLifecycle
import org.rsmod.api.script.onEvent
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.PathingEntity
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.util.AnimHooks
import org.rsmod.game.entity.util.AnimListener
import org.rsmod.game.type.seq.SeqType
import org.rsmod.game.type.seq.SeqTypeList
import org.rsmod.game.type.seq.UnpackedSeqType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ryan 2026-12-06: every seq / spotanim played on a player or npc goes to `.data/logs/anim.log`
 * (logger `anim`, see logback). For npcs, a seq whose skeleton differs from the skeleton of the
 * npc's ready anim (else walk anim) tears the model: logged once per (npc type, seq) as
 * ANIM_MISMATCH at WARN, so it also lands in gameplay-problems.log.
 *
 * Cheap by design: skeletons are read lazily from the game cache and memoised (one cache read per
 * distinct seq for the whole uptime); a repeat of the same seq on the same entity within
 * [REPEAT_CYCLES] is not logged again (idle loops, auto-attacks); the script class is only looked
 * up (stack walk) for a mismatch.
 */
class AnimLogScript
@Inject
constructor(
    @GameCache private val cache: Cache,
    private val seqTypes: SeqTypeList,
    private val players: PlayerList,
) : PluginScript(), AnimListener {
    /** seq id -> skeleton (framebase) id; -1 none, -2 unreadable. */
    private val skeletons = HashMap<Int, Int>()
    /** (entity key, seq or spot) -> cycle it was last logged. */
    private val lastLogged = HashMap<Long, Int>()
    private val mismatchSeen = HashSet<Long>()
    private var cycle = 0

    override fun ScriptContext.startup() {
        AnimHooks.listener = this@AnimLogScript
        onEvent<GameLifecycle.StartCycle> { tick() }
    }

    private fun tick() {
        cycle++
        if (lastLogged.size > MAX_KEYS) {
            lastLogged.entries.removeIf { cycle - it.value > REPEAT_CYCLES }
        }
    }

    override fun seq(entity: PathingEntity, seq: SeqType) {
        if (!logger.isInfoEnabled && !logger.isWarnEnabled) return
        val npc = entity as? Npc
        val mismatch = npc?.let { checkSkeleton(it, seq) }
        if (mismatch != null) {
            val key = (npc.visType.id.toLong() shl 32) or seq.id.toLong()
            if (mismatchSeen.add(key)) {
                logger.warn {
                    "ANIM_MISMATCH ${describe(entity)} seq=${seq.id}:${seq.internalName} " +
                        "seqSkel=${mismatch.first} npcSkel=${mismatch.second} " +
                        "near=${nearPlayer(entity)} src=${callerClass()}"
                }
            }
        }
        if (!repeatSuppressed(entity, seq.id)) {
            logger.info {
                "SEQ ${describe(entity)} seq=${seq.id}:${seq.internalName} " +
                    "skel=${if (npc != null) (if (mismatch != null) "MISMATCH" else "ok") else "-"} " +
                    "near=${nearPlayer(entity)}"
            }
        }
    }

    override fun spotanim(entity: PathingEntity, spot: Int) {
        if (!logger.isInfoEnabled) return
        if (repeatSuppressed(entity, SPOT_FLAG or spot)) return
        logger.info { "SPOT ${describe(entity)} spot=$spot near=${nearPlayer(entity)}" }
    }

    private fun repeatSuppressed(entity: PathingEntity, id: Int): Boolean {
        val key = (entityKey(entity) shl 32) or (id.toLong() and 0xFFFFFFFFL)
        val last = lastLogged.put(key, cycle)
        return last != null && cycle - last < REPEAT_CYCLES
    }

    private fun entityKey(entity: PathingEntity): Long =
        when (entity) {
            is Player -> entity.username.hashCode().toLong() and 0x7FFFFFFFL
            is Npc -> NPC_KEY_FLAG or (System.identityHashCode(entity).toLong() and 0x7FFFFFFFL)
            else -> 0L
        }

    /** (seq skeleton, npc skeleton) when both are known and differ, else null. */
    private fun checkSkeleton(npc: Npc, seq: SeqType): Pair<Int, Int>? {
        val type = npc.visType
        val base = type.readyAnim.takeIf { it >= 0 } ?: type.walkAnim
        if (base < 0 || base == seq.id) return null
        val npcSkel = skeletonOf(base)
        val seqSkel = skeletonOf(seq.id)
        if (npcSkel < 0 || seqSkel < 0 || npcSkel == seqSkel) return null
        return seqSkel to npcSkel
    }

    private fun skeletonOf(seqId: Int): Int =
        skeletons.getOrPut(seqId) {
            val seq = seqTypes[seqId] ?: return@getOrPut -1
            runCatching { readSkeleton(seq) }.getOrDefault(-2)
        }

    /** The u16 framebase at the start of the seq's first frame (archive 0) or keyframe set (22). */
    private fun readSkeleton(seq: UnpackedSeqType): Int {
        val buf =
            if (seq.keyframeSet != -1) {
                cache.read(KEYFRAMES, seq.keyframeSet ushr 16, seq.keyframeSet and 0xFFFF)
            } else if (seq.frameGroup.isNotEmpty()) {
                cache.read(
                    ANIMS,
                    seq.frameGroup[0].toInt() and 0xFFFF,
                    seq.frameIndex[0].toInt() and 0xFFFF,
                )
            } else {
                return -1
            }
        try {
            val offset = if (seq.keyframeSet != -1) 1 else 0
            return buf.getUnsignedShort(buf.readerIndex() + offset)
        } finally {
            buf.release()
        }
    }

    private fun describe(entity: PathingEntity): String =
        when (entity) {
            is Player -> "player=${entity.username} at=${entity.coords}"
            is Npc ->
                "npc=${entity.visType.id}:${entity.visType.internalName ?: entity.visType.name} " +
                    "at=${entity.coords}"
            else -> "entity=$entity"
        }

    private fun nearPlayer(entity: PathingEntity): String {
        if (entity is Player) return entity.username
        var best: Player? = null
        var bestDist = Int.MAX_VALUE
        for (p in players) {
            if (p.coords.level != entity.coords.level) continue
            val d = p.coords.chebyshevDistance(entity.coords)
            if (d < bestDist) {
                best = p
                bestDist = d
            }
        }
        return if (best != null && bestDist <= NEAR_DISTANCE) "${best.username}(${bestDist})" else "-"
    }

    /** First stack frame outside the engine/api/this logger: the content script that played it. */
    private fun callerClass(): String =
        StackWalker.getInstance().walk { frames ->
            frames
                .map { it.className }
                .filter { it.startsWith("org.rsmod.content.") && !it.startsWith(OWN_PACKAGE) }
                .findFirst()
                .orElse("?")
        }

    private companion object {
        private val logger = InlineLogger("anim")
        private const val ANIMS = 0
        private const val KEYFRAMES = 22
        /** 50 cycles (30 s): idle loops and auto-attack swings log once per window per entity. */
        private const val REPEAT_CYCLES = 50
        private const val MAX_KEYS = 20_000
        private const val NEAR_DISTANCE = 15
        private const val SPOT_FLAG = 1 shl 30
        private const val NPC_KEY_FLAG = 1L shl 31
        private const val OWN_PACKAGE = "org.rsmod.content.other.animlog"
    }
}
