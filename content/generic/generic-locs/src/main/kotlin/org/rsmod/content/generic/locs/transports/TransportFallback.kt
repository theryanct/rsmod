package org.rsmod.content.generic.locs.transports

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.interact.LocInteractions
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.output.GameplayLog
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Loc transports from data: caves, tunnels, ladders, stairs, gangplanks, rocks, crevices... whose
 * clicked op nothing handles move the player to the destination the RuneLite Shortest Path
 * plugin records for that loc and op (resources `loc_transports.tsv`, built by
 * tools/travel/transports_to_tsv.py; quest / item / varbit gated rows are left out, skill levels
 * are checked). Of several rows for one loc the one whose origin is nearest the player wins.
 *
 * "Open"/"Close" stay with the door and container fallbacks (they swap the loc instead). Runs as a
 * guarded [OpInterceptors.LocOp] like the door fallback, before the ladder fallback's guesswork
 * (which defers to these rows). Each use logs a `TRANSPORT` line.
 */
class TransportFallback
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val statTypes: StatTypeList,
    private val locInteractions: LocInteractions,
    private val diaries: AchievementDiaries,
    private val objTypes: ObjTypeList,
) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        logger.info { "Loc transports: ${LocTransports.size} rows for ${LocTransports.keys} loc ops." }
        OpInterceptors.register(Interceptor())
    }

    /** Multiloc child id -> the parent ids that can show it (rows may be keyed on either). */
    private val parentsOf: Map<Int, List<Int>> by lazy {
        val out = HashMap<Int, MutableList<Int>>()
        for (parent in locTypes.values) {
            val children = parent.multiLoc.map { it.toInt() and 0xFFFF } + parent.multiLocDefault
            for (child in children.toSet()) {
                if (child in 0 until 0xFFFF && child != parent.id) {
                    out.getOrPut(child) { ArrayList() } += parent.id
                }
            }
        }
        out
    }

    /**
     * The row for this click: the op label comes from the type the player sees (a multiloc
     * parent has no ops of its own), and the row is keyed on that shown type or on a parent.
     * [near] = any row near the loc (claim); else the one whose origin is closest to the player.
     */
    private fun rowFor(
        player: Player,
        loc: BoundLocInfo,
        op: InteractionOp,
        near: Boolean,
    ): Pair<String, LocTransport>? {
        val base = locTypes[loc]
        val shown = locInteractions.multiLoc(loc, base, player.vars)?.let { locTypes[it] } ?: base
        val label = shown.op.getOrNull(op.slot - 1) ?: return null
        // The audit covers a child by its parents' rows too, so the click must as well (a child
        // can be placed on its own, e.g. the Soul Wars rift pieces).
        val ids = (listOf(shown.id, base.id) + parentsOf[shown.id].orEmpty()).distinct()
        for (id in ids) {
            val row =
                if (near) LocTransports.near(id, label, loc.coords)
                else LocTransports.best(id, label, loc.coords, player.coords)
            if (row != null) return label to row
        }
        return null
    }

    private inner class Interceptor : OpInterceptors.LocOp {
        override val auditName: String = "loc transport"

        // The audit sees the shown (child) type; a row may be keyed on its multiloc parent.
        override fun auditCovers(type: UnpackedLocType, shape: Int, coords: CoordGrid, op: Int): Boolean {
            val label = type.op.getOrNull(op - 1)
            val ids = listOf(type.id) + parentsOf[type.id].orEmpty()
            return ids.any { LocTransports.near(it, label, coords) != null }
        }

        override fun claims(player: Player, loc: BoundLocInfo, op: InteractionOp): Boolean {
            val type = locTypes[loc]
            if (rowFor(player, loc, op, near = true) == null) return false
            return locInteractions.opTrigger(player, loc, op, type) == null &&
                locInteractions.apTrigger(player, loc, op, type) == null
        }

        override suspend fun ProtectedAccess.run(loc: BoundLocInfo, op: InteractionOp) {
            val type = locTypes[loc]
            val (label, row) = rowFor(player, loc, op, near = false) ?: return
            for ((level, skill) in row.skills) {
                val stat = statTypes.types.values.firstOrNull { it.displayName.equals(skill, ignoreCase = true) }
                if (stat != null && stat(stat) < level) {
                    mes("You need a ${stat.displayName} level of $level to do that.")
                    return
                }
            }
            logger.info { "TRANSPORT ${type.internalName ?: type.id} '$label' ${loc.coords}: ${player.coords} -> ${row.dest}" }
            GameplayLog.transport(player) { "data loc=${type.id} '$label' at=${loc.coords} ${player.coords} -> ${row.dest}" }
            delay(1)
            telejump(row.dest)
            // Varrock Easy: "Enter the second level of the Stronghold of Security." (the Vault of
            // Famine, map square 31_81: the War ladder's sos_war_ladd_down lands at 2042,5245).
            val d = row.dest
            if (d.level == 0 && d.x in 1984..2047 && d.z in 5184..5247) {
                diaries.complete(player, DiaryTask.VarrockStronghold)
            }
            // Falador Hard: "Enter the mining guild while wearing a Prospector helmet." (the guild's
            // 60-Mining door and ladders, loc_transports.tsv; the gold helmet counts too).
            if (row.skills.any { (lvl, skill) -> lvl == MINING_GUILD_LEVEL && skill.equals("mining", ignoreCase = true) }) {
                val hat = player.worn[Wearpos.Hat.slot]?.id
                if (hat != null && objTypes[hat]?.internalName?.startsWith("motherlode_reward_hat") == true) {
                    diaries.complete(player, DiaryTask.FaladorMiningGuildProspector)
                }
            }
            // Karamja Easy: "Use the rope swing to travel to the small island north-west of
            // Karamja, where the moss giants are." (the swing at 2709,3209 lands at 2704,3209)
            if (label.equals("Swing-on", ignoreCase = true) && d.level == 0 && d.x in 2700..2706 && d.z in 3200..3212) {
                diaries.complete(player, DiaryTask.KaramjaRopeSwing)
            }
            // Karamja Medium: "Climb the stairs within Brimhaven Dungeon." (the dungeon's two
            // staircases: karam_dungeon_cavestairs* rows, either way).
            if (type.internalName?.startsWith("karam_dungeon_cavestairs") == true) {
                diaries.complete(player, DiaryTask.KaramjaStairs)
            }
        }
    }
}

/** One loc transport row: stand near [origin], arrive at [dest]. */
internal class LocTransport(val origin: CoordGrid, val dest: CoordGrid, val skills: List<Pair<Int, String>>)

/** `loc_transports.tsv`, keyed by loc id and lower-case op label. */
internal object LocTransports {
    /** A loc's row must have its origin this close to the loc (rows are per origin tile). */
    private const val ORIGIN_RADIUS = 6

    private val rows: Map<String, List<LocTransport>> by lazy { load() }

    val size: Int
        get() = rows.values.sumOf { it.size }

    val keys: Int
        get() = rows.size

    private fun key(id: Int, label: String): String = "$id:${normal(label)}"

    /**
     * The data's menu options and our cache's op labels differ by revision for the same move
     * (Draynor Manor's crypt stairs: "Walk-Down" there, "Climb-down" here), so up/down synonyms
     * share one key.
     */
    private fun normal(label: String): String =
        when (val l = label.trim().lowercase().replace(' ', '-')) {
            "climb-up", "walk-up", "go-up", "ascend", "climb-up-stairs" -> "~up"
            "climb-down", "walk-down", "go-down", "descend", "climb-down-stairs" -> "~down"
            else -> l
        }

    private fun usable(label: String?): Boolean =
        label != null && !label.equals("Open", ignoreCase = true) && !label.equals("Close", ignoreCase = true)

    fun has(id: Int, label: String?): Boolean = usable(label) && rows.containsKey(key(id, label!!))

    /** Some row for this loc op whose origin is near the loc at [at], or null. */
    fun near(id: Int, label: String?, at: CoordGrid): LocTransport? {
        if (!usable(label)) return null
        val list = rows[key(id, label!!)] ?: return null
        return list.firstOrNull { it.origin.level == at.level && it.origin.chebyshevDistance(at) <= ORIGIN_RADIUS }
    }

    /** The row near the loc at [at] whose origin is closest to the player. */
    fun best(id: Int, label: String?, at: CoordGrid, player: CoordGrid): LocTransport? {
        if (!usable(label)) return null
        val list = rows[key(id, label!!)] ?: return null
        return list
            .filter { it.origin.level == at.level && it.origin.chebyshevDistance(at) <= ORIGIN_RADIUS }
            .minByOrNull { it.origin.chebyshevDistance(player) }
    }

    private fun load(): Map<String, List<LocTransport>> {
        val out = HashMap<String, MutableList<LocTransport>>()
        // The generated file, then the hand-kept one (routes Shortest Path does not record).
        for (file in FILES) {
            val stream = LocTransports::class.java.getResourceAsStream(file) ?: continue
            stream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (line.isBlank() || line.startsWith("#")) continue
                    val p = line.split('\t')
                    if (p.size < 9) continue
                    val id = p[0].toIntOrNull() ?: continue
                    val n = p.subList(2, 8).map { it.toIntOrNull() }
                    if (n.any { it == null }) continue
                    val origin = CoordGrid(n[0]!!, n[1]!!, n[2]!!)
                    val dest = CoordGrid(n[3]!!, n[4]!!, n[5]!!)
                    val skills =
                        p[8].split(';').filter { it.isNotBlank() }.mapNotNull { req ->
                            val parts = req.trim().split(' ')
                            parts.getOrNull(0)?.toIntOrNull()?.let { it to parts.drop(1).joinToString(" ") }
                        }
                    out.getOrPut(key(id, p[1])) { ArrayList() } += LocTransport(origin, dest, skills)
                }
            }
        }
        return out
    }

    /** Resources read by [load]: the generated rows, then the hand-kept ones. */
    val FILES: List<String> = listOf("loc_transports.tsv", "loc_transports_hand.tsv")
}

/** The Mining Guild's entry level (its door and ladders in loc_transports.tsv). */
private const val MINING_GUILD_LEVEL = 60

/** The Magic Guild doors' inside column (loc_transports.tsv 1732/1733: 2584 -> 2585). */
