package org.rsmod.content.other.animlog

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import java.nio.file.Path
import org.openrs2.cache.Cache
import org.rsmod.annotations.VanillaCache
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
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ryan 2026-12-06: every seq / spotanim played on a player or npc goes to `.data/logs/anim.log`
 * (logger `anim`, see logback). For npcs, a seq whose skeleton differs from the npc's rig
 * ([SeqSkeletons.rigOf]) tears the model: logged once per (npc type, seq) as ANIM_MISMATCH at
 * WARN, so it also lands in gameplay-problems.log. A skeleton that can't be read is logged as
 * `skel=unknown` and once as ANIM_SKEL_UNKNOWN (WARN): never as ok.
 *
 * Skeletons come from the vanilla cache through this script's own read-only handle (opened on
 * first use), not the server's game cache handle: in b147 every read through that one failed.
 *
 * Cheap by design: one cache read per distinct seq for the whole uptime; a repeat of the same seq
 * on the same entity within [REPEAT_CYCLES] is not logged again (idle loops, auto-attacks); the
 * script class is only looked up (stack walk) for a mismatch.
 */
class AnimLogScript
@Inject
constructor(
    @VanillaCache private val vanillaPath: Path,
    private val seqTypes: SeqTypeList,
    private val players: PlayerList,
) : PluginScript(), AnimListener {
    private val skeletons: SeqSkeletons? by lazy {
        runCatching { SeqSkeletons(Cache.open(vanillaPath), seqTypes) }
            .onFailure { logger.warn { "ANIM_SKEL_UNKNOWN cache open failed at $vanillaPath: $it" } }
            .getOrNull()
    }
    /** (entity key, seq or spot) -> cycle it was last logged. */
    private val lastLogged = HashMap<Long, Int>()
    private val reportedOnce = HashSet<Long>()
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
        val result = npc?.let { skeletons?.check(it.visType, seq.id) }
        if (npc != null && result != null) {
            val key = (npc.visType.id.toLong() shl 32) or seq.id.toLong()
            when (result.status) {
                SeqSkeletons.Status.MISMATCH ->
                    if (reportedOnce.add(key)) {
                        logger.warn {
                            "ANIM_MISMATCH ${describe(entity)} seq=${seq.id}:${seq.internalName} " +
                                "seqSkel=${result.seqSkeleton} npcSkel=${result.rigSkeleton} " +
                                "near=${nearPlayer(entity)} src=${callerClass()}"
                        }
                    }
                SeqSkeletons.Status.UNKNOWN ->
                    if (reportedOnce.add(key)) {
                        logger.warn {
                            "ANIM_SKEL_UNKNOWN ${describe(entity)} seq=${seq.id}:${seq.internalName} " +
                                "seqSkel=${result.seqSkeleton} npcSkel=${result.rigSkeleton} " +
                                "error=${skeletons?.lastError}"
                        }
                    }
                else -> Unit
            }
        }
        if (!repeatSuppressed(entity, seq.id)) {
            val skel =
                when {
                    npc == null -> "-"
                    result == null -> "unknown"
                    else -> result.status.name.lowercase()
                }
            logger.info {
                "SEQ ${describe(entity)} seq=${seq.id}:${seq.internalName} skel=$skel " +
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

    /** First stack frame in content outside this package: the script that played the seq. */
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
        /** 50 cycles (30 s): idle loops and auto-attack swings log once per window per entity. */
        private const val REPEAT_CYCLES = 50
        private const val MAX_KEYS = 20_000
        private const val NEAR_DISTANCE = 15
        private const val SPOT_FLAG = 1 shl 30
        private const val NPC_KEY_FLAG = 1L shl 31
        private const val OWN_PACKAGE = "org.rsmod.content.other.animlog"
    }
}
