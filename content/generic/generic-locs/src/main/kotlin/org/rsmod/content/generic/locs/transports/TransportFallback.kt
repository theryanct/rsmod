package org.rsmod.content.generic.locs.transports

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.interact.LocInteractions
import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.output.GameplayLog
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.inv.Inventory
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.stat.StatTypeList
import org.rsmod.game.type.varbit.VarBitTypeList
import org.rsmod.game.type.varp.VarpTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Loc transports from data: caves, tunnels, ladders, stairs, gangplanks, rocks, crevices... whose
 * clicked op nothing handles move the player to the destination the RuneLite Shortest Path
 * plugin records for that loc and op (resources `loc_transports.tsv`, built by
 * tools/travel/transports_to_tsv.py; skill levels are checked). Of several rows for one loc the
 * one whose origin is nearest the player wins.
 *
 * Gated rows (`loc_transports_gated.tsv`, same tool): each row's gates must all hold (a finished
 * quest or a quest stage through [TransportQuests], a non-quest varbit / varp, an item held in the
 * inventory or worn; Shortest Path's HeldItems) and its fare (coins, OSRS Wiki fares) is taken
 * from the inventory on use, after the skill check and before the move (unsourced: the order is
 * ours). The data lists alternative requirements for one move as separate rows (same origin): any
 * passing row will do, a free one before one with a fare (unsourced: our tie-break). Quest gates
 * follow the player's QuestGates toggle, as equip gates do. A refused use shows nothing: no Wiki
 * refusal line is sourced for these rows (checked 2026-12-13, ~/code/wiki-cache: Magic axe hut,
 * Door (Magic axe hut), Huge Gate, Arandar, Andras, Slepe, Swamp Boaty, Return Orb, Larry, Boat
 * (Larry); unsourced: the silent refusal is our choice; a sourced line belongs in the row's script).
 *
 * A multiloc's rows are keyed by the child that shows the op (the tool expands Shortest Path's base
 * id), so the child the player sees is looked up when the placed type has no row.
 *
 * "Open"/"Close" stay with the door and container fallbacks (they swap the loc instead), except the
 * gates and doors listed in `loc_transports_open.tsv`: no wall shape, so no fallback opens them. Runs as a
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
    private val varBitTypes: VarBitTypeList,
    private val varpTypes: VarpTypeList,
) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        logger.info { "Loc transports: ${LocTransports.size} rows for ${LocTransports.keys} loc ops." }
        OpInterceptors.register(Interceptor())
    }

    /**
     * The row for this click: the op label comes from the type the player sees (a multiloc
     * parent has no ops of its own), and the row is keyed on that shown type or on the placed (parent) type.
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
        for (id in listOf(shown.id, base.id).distinct()) {
            val row =
                if (near) LocTransports.near(id, label, loc.coords)
                else LocTransports.best(id, label, loc.coords, player.coords)
            if (row != null) return label to row
        }
        return null
    }

    private inner class Interceptor : OpInterceptors.LocOp {
        override val auditName: String = "loc transport"

        override fun auditCovers(type: UnpackedLocType, shape: Int, coords: CoordGrid, op: Int): Boolean =
            auditCovers(type, type, shape, coords, op)

        // The audit sees the shown form; a row may be keyed on the placed (parent) type, exactly
        // as rowFor looks it up on a click. A form placed on its own is not its parent.
        override fun auditCovers(
            type: UnpackedLocType,
            base: UnpackedLocType,
            shape: Int,
            coords: CoordGrid,
            op: Int,
        ): Boolean {
            val label = type.op.getOrNull(op - 1)
            return listOf(type.id, base.id).distinct().any { LocTransports.near(it, label, coords) != null }
        }

        override fun claims(player: Player, loc: BoundLocInfo, op: InteractionOp): Boolean {
            if (rowFor(player, loc, op, near = true) == null) return false
            val type = locTypes[loc]
            return locInteractions.opTrigger(player, loc, op, type) == null &&
                locInteractions.apTrigger(player, loc, op, type) == null
        }

        override suspend fun ProtectedAccess.run(loc: BoundLocInfo, op: InteractionOp) {
            val type = locTypes[loc]
            val (label, rows) = rowsFor(player, loc, op) ?: return
            val row = rows.sortedBy { it.fare != null }.firstOrNull { passes(player, it) }
            if (row == null) {
                // Refused (see the class doc: no sourced refusal line, so nothing is shown).
                logger.info { "TRANSPORT refused ${type.internalName ?: type.id} '$label' ${loc.coords}: gates unmet" }
                return
            }
            for ((level, skill) in row.skills) {
                val stat = statTypes.types.values.firstOrNull { it.displayName.equals(skill, ignoreCase = true) }
                if (stat != null && stat(stat) < level) {
                    mes("You need a ${stat.displayName} level of $level to do that.")
                    return
                }
            }
            val fare = row.fare
            if (fare != null) {
                val coins = objTypes[fare.obj] ?: return
                if (invDel(player.inv, coins, fare.count).failure) return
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

    /**
     * The candidate rows for this click, looked up as [rowFor] does (label from the shown type, rows
     * keyed on the shown or the placed type); several when the data lists alternative requirements.
     */
    private fun rowsFor(
        player: Player,
        loc: BoundLocInfo,
        op: InteractionOp,
    ): Pair<String, List<LocTransport>>? {
        val base = locTypes[loc]
        val shown = locInteractions.multiLoc(loc, base, player.vars)?.let { locTypes[it] } ?: base
        val label = shown.op.getOrNull(op.slot - 1) ?: return null
        for (id in listOf(shown.id, base.id).distinct()) {
            val rows = LocTransports.candidates(id, label, loc.coords, player.coords)
            if (rows.isNotEmpty()) return label to rows
        }
        return null
    }

    /** Whether every gate of [row] holds for [player] and its fare is in the inventory. */
    private fun passes(player: Player, row: LocTransport): Boolean {
        val questGates = player.isFeatureOn(Feature.QuestGates)
        for (gate in row.gates) {
            if (gate.questDerived && !questGates) continue
            val ok =
                when (gate) {
                    is TransportGate.QuestDone ->
                        TransportQuests[gate.name]?.let { it.state(player) >= it.complete } == true
                    is TransportGate.QuestStage ->
                        TransportQuests[gate.name]?.let { gate.cmp.test(it.state(player), gate.value) } == true
                    is TransportGate.VarBit ->
                        varBitTypes[gate.id]?.let { gate.cmp.test(player.vars[it], gate.value) } == true
                    is TransportGate.Varp ->
                        varpTypes[gate.id]?.let { gate.cmp.test(player.vars[it], gate.value) } == true
                    is TransportGate.Held -> held(player.inv, gate.ids) + held(player.worn, gate.ids) >= gate.count
                    TransportGate.Never -> false
                }
            if (!ok) return false
        }
        val fare = row.fare ?: return true
        return held(player.inv, setOf(fare.obj)) >= fare.count
    }

    private fun held(inv: Inventory, ids: Set<Int>): Int = inv.objs.sumOf { if (it != null && it.id in ids) it.count else 0 }
}

/**
 * One loc transport row: stand near [origin], arrive at [dest]. [gates] and [fare] come from
 * `loc_transports_gated.tsv` (none for the other files).
 */
internal class LocTransport(
    val origin: CoordGrid,
    val dest: CoordGrid,
    val skills: List<Pair<Int, String>>,
    val gates: List<TransportGate> = emptyList(),
    val fare: TransportFare? = null,
)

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

    /** "Open" and "Close" belong to the door and container code, except the doors [OPEN_FILE] lists. */
    private fun counts(file: String, label: String): Boolean =
        file == OPEN_FILE || !label.equals("Open", ignoreCase = true) && !label.equals("Close", ignoreCase = true)

    fun has(id: Int, label: String?): Boolean = label != null && rows.containsKey(key(id, label))

    /** Some row for this loc op whose origin is near the loc at [at], or null. */
    fun near(id: Int, label: String?, at: CoordGrid): LocTransport? {
        if (label == null) return null
        val list = rows[key(id, label)] ?: return null
        return list.firstOrNull { it.origin.level == at.level && it.origin.chebyshevDistance(at) <= ORIGIN_RADIUS }
    }

    /** The row near the loc at [at] whose origin is closest to the player. */
    fun best(id: Int, label: String?, at: CoordGrid, player: CoordGrid): LocTransport? =
        candidates(id, label, at, player).firstOrNull()

    /**
     * The rows near the loc at [at] whose origin is closest to the player, in file order: several
     * when the data lists alternative requirements for one move.
     */
    fun candidates(id: Int, label: String?, at: CoordGrid, player: CoordGrid): List<LocTransport> {
        if (label == null) return emptyList()
        val list =
            rows[key(id, label)]?.filter {
                it.origin.level == at.level && it.origin.chebyshevDistance(at) <= ORIGIN_RADIUS
            } ?: return emptyList()
        val closest = list.minOfOrNull { it.origin.chebyshevDistance(player) } ?: return emptyList()
        return list.filter { it.origin.chebyshevDistance(player) == closest }
    }

    private fun load(): Map<String, List<LocTransport>> {
        val out = HashMap<String, MutableList<LocTransport>>()
        // The generated file, the hand-kept one (routes Shortest Path does not record), then the
        // generated gated rows.
        for (file in FILES) {
            val stream = LocTransports::class.java.getResourceAsStream(file) ?: continue
            stream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (line.isBlank() || line.startsWith("#")) continue
                    val p = line.split('\t')
                    if (p.size < 9 || !counts(file, p[1])) continue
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
                    val gates = p.getOrNull(11).orEmpty().split(';').filter { it.isNotBlank() }.map { TransportGate.parse(it.trim()) }
                    val fareText = p.getOrNull(12).orEmpty().trim()
                    val fare = TransportFare.parse(fareText)
                    // An unreadable fare blocks the row rather than letting it run free.
                    val blocked = if (fareText.isNotEmpty() && fare == null) listOf(TransportGate.Never) else emptyList()
                    out.getOrPut(key(id, p[1])) { ArrayList() } += LocTransport(origin, dest, skills, gates + blocked, fare)
                }
            }
        }
        return out
    }

    /** Gates and doors whose "Open" takes the player through. */
    private const val OPEN_FILE = "loc_transports_open.tsv"

    /** Resources read by [load]: the generated rows, the hand-kept ones, the gated ones, then the doors. */
    val FILES: List<String> = listOf("loc_transports.tsv", "loc_transports_hand.tsv", "loc_transports_gated.tsv", OPEN_FILE)
}

/** The Mining Guild's entry level (its door and ladders in loc_transports.tsv). */
private const val MINING_GUILD_LEVEL = 60

/** The Magic Guild doors' inside column (loc_transports.tsv 1732/1733: 2584 -> 2585). */
