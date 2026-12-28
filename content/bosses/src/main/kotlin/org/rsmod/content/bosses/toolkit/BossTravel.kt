package org.rsmod.content.bosses.toolkit

import org.rsmod.api.player.interact.OpInterceptors
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionOp
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.game.type.varbit.UnpackedVarBitType
import org.rsmod.map.CoordGrid

/**
 * The way to a boss across water (SCHEMA.md `[[arena.travel]]`) and the arena's entry refusal (`[arena] refuse`), for
 * any boss whose spec has them; a spec without them behaves as before.
 * - A travel row is an npc op (`npcs`) or a loc op (`loc`), by its label (`op`), that takes the player to `to`. An npc
 *   row may first offer the trip (`offer`, then the two `options`: the first goes). Its `unless` is a list of varbit
 *   ranges: while every one holds, the row yields and the op is whatever else binds it (a quest that still wants that
 *   npc). The rows are claims on OpInterceptors: nothing is bound to the npc or loc itself.
 * - The refusal is one varbit range and a line: entering while it holds gives the line and nothing else. It only
 *   reads (no value is written). Opt-in `outside = true`: a player it holds for is no part of the arena even standing
 *   in it (another fight shares its tiles: Dragon Slayer II's battle on Galvek's deck), [BossArenas.passesOver]. With it,
 *   opt-in `part_of = { from, until }` (same varbit, inside the refused range): of those players, the ones in this
 *   range are part of the arena after all (Dragon Slayer II's own fight with Galvek, 201), put in by their content
 *   ([BossArenas.enter]) and moved by it alone on login and logout ([BossArenas.partOf]).
 * A varbit range is `{ varbit, from, until }`: `from` included, `until` not, either may be left out (no bound that
 * side), not both. Its names, ops and varbits are looked up at boot ([resolve]): an unknown one fails the boot.
 */
public object BossTravel {
    /**
     * Opt-in, from content code: a refusal for a boss's travel rows, by boss spec key. Given the player and the row's
     * destination it returns the line the option gives instead of the trip (an npc row's npc says it, a loc row's is a
     * game message), or null to let the row go on as before. A row that yields (`unless`) never asks. One per boss,
     * replaced on each boot. Dragon Slayer II: Torfinn takes nobody to Ungael before the quest is complete, once its
     * release is open (a flag the spec can't read).
     */
    private val refusals = java.util.concurrent.ConcurrentHashMap<String, (Player, CoordGrid) -> String?>()

    public fun setRefusal(key: String, refusal: (Player, CoordGrid) -> String?) {
        refusals[key] = refusal
    }

    /** The line [key]'s refusal gives [player] for a trip to [to], or null (none set, or it lets them go). */
    public fun refusal(key: String, player: Player, to: CoordGrid): String? = refusals[key]?.invoke(player, to)

    /** A range read from a spec: holds for a value in [from, until). */
    public data class Range(val varbit: String, val from: Int?, val until: Int?) {
        public fun holds(value: Int): Boolean = (from == null || value >= from) && (until == null || value < until)
    }

    /** The lookups [resolve] needs (the game's type lists, by name; npcs also by id, for a multinpc's forms). */
    public class Types(
        public val npc: (String) -> UnpackedNpcType?,
        public val npcById: (Int) -> UnpackedNpcType?,
        public val loc: (String) -> UnpackedLocType?,
        public val locById: (Int) -> UnpackedLocType?,
        public val varbit: (String) -> UnpackedVarBitType?,
    )

    /** A range with its varbit found. */
    public class ResolvedRange(public val varbit: UnpackedVarBitType, public val range: Range) {
        public fun holds(player: Player): Boolean = range.holds(player.vars[varbit])
    }

    /** One travel row, looked up: the npc ids (or the loc id) it claims, on op [op]. */
    public class Route(
        public val npcIds: Set<Int>,
        public val locId: Int?,
        public val op: InteractionOp,
        public val to: CoordGrid,
        public val offer: String?,
        public val options: List<String>,
        public val unless: List<ResolvedRange>,
        public val unlessAlso: List<ResolvedRange> = emptyList(),
    ) {
        /** Every `unless` range holds, or every `unless_also` one: the row yields. */
        public fun yields(player: Player): Boolean =
            (unless.isNotEmpty() && unless.all { it.holds(player) }) || (unlessAlso.isNotEmpty() && unlessAlso.all { it.holds(player) })
    }

    /** What [spec]'s rows and refusal ask for that can't work (BossAttackRules.problems). */
    public fun problems(spec: BossSpec): List<String> {
        val problems = ArrayList<String>()
        spec.arena.travel.forEachIndexed { i, row ->
            val where = "arena.travel[$i]"
            val npcs = row["npcs"]
            val loc = row["loc"]
            if ((npcs == null) == (loc == null)) problems += "$where needs one of npcs, loc"
            if (npcs != null && (npcs !is List<*> || npcs.isEmpty() || npcs.any { it !is String })) problems += "$where.npcs is a list of npc names"
            if (loc != null && loc !is String) problems += "$where.loc is a loc name"
            if (row["op"] !is String) problems += "$where needs op (the option's label)"
            if (coord(row["to"]) == null) problems += "$where needs to ([x, z, level])"
            val offer = row["offer"]
            val options = row["options"]
            if (offer != null) {
                if (offer !is String) problems += "$where.offer is a line"
                if (loc != null) problems += "$where.offer is an npc's: a loc has no talk"
                if (options !is List<*> || options.size != 2 || options.any { it !is String }) problems += "$where.offer needs options, two lines (the first goes)"
            } else if (options != null) {
                problems += "$where.options needs offer"
            }
            val unless = row["unless"]
            if (unless != null) {
                if (unless !is List<*> || unless.isEmpty()) problems += "$where.unless is a list of varbit ranges"
                else unless.forEachIndexed { j, r -> problems += rangeProblems(r, "$where.unless[$j]") }
            }
            val also = row["unless_also"]
            if (also != null) {
                if (unless == null) problems += "$where.unless_also needs unless"
                if (also !is List<*> || also.isEmpty()) problems += "$where.unless_also is a list of varbit ranges"
                else also.forEachIndexed { j, r -> problems += rangeProblems(r, "$where.unless_also[$j]") }
            }
        }
        val refuse = spec.arena.refuse
        if (refuse.isNotEmpty()) {
            problems += rangeProblems(refuse, "arena.refuse")
            if (refuse["message"] !is String) problems += "arena.refuse needs message (the line the player gets)"
            if (spec.arena.entry.isEmpty()) problems += "arena.refuse needs an [arena] entry: it is the entry's refusal"
            val outside = refuse["outside"]
            if (outside != null && outside != true) problems += "arena.refuse.outside is true or left out"
            refuse["part_of"]?.let { problems += partOfProblems(refuse, it) }
        }
        return problems
    }

    /** `refuse.part_of`'s problems: `{ from, until }`, both numbers, not empty, inside the refused range, with `outside`. */
    private fun partOfProblems(refuse: Map<String, Any?>, partOf: Any?): List<String> {
        val m = partOf as? Map<*, *> ?: return listOf("arena.refuse.part_of is { from, until }")
        val problems = ArrayList<String>()
        if (refuse["outside"] != true) problems += "arena.refuse.part_of needs outside = true: it names who of the players it passes over are part of the arena"
        val unknown = m.keys.filter { it != "from" && it != "until" }
        if (unknown.isNotEmpty()) problems += "arena.refuse.part_of: unknown key $unknown (its varbit is the refusal's)"
        val from = (m["from"] as? Number)?.toInt()
        val until = (m["until"] as? Number)?.toInt()
        if (from == null || until == null) return problems + "arena.refuse.part_of needs from and until, both numbers"
        if (from >= until) problems += "arena.refuse.part_of is empty: from $from is not below until $until"
        val refusedFrom = (refuse["from"] as? Number)?.toInt()
        val refusedUntil = (refuse["until"] as? Number)?.toInt()
        if ((refusedFrom != null && from < refusedFrom) || (refusedUntil != null && until > refusedUntil)) {
            problems += "arena.refuse.part_of must lie inside the refused range"
        }
        return problems
    }

    /** A varbit range's problems: its varbit, numbers, a bound, and not empty. */
    public fun rangeProblems(t: Any?, where: String): List<String> {
        val m = t as? Map<*, *> ?: return listOf("$where is a varbit range { varbit, from, until }")
        val problems = ArrayList<String>()
        val unknown = m.keys.filter { it !in RANGE_KEYS && !(where == "arena.refuse" && it in REFUSE_KEYS) }
        if (unknown.isNotEmpty()) problems += "$where: unknown key $unknown"
        if (m["varbit"] !is String) problems += "$where needs varbit"
        val from = m["from"]
        val until = m["until"]
        if (from != null && from !is Number) problems += "$where.from is a number"
        if (until != null && until !is Number) problems += "$where.until is a number"
        if (from == null && until == null) problems += "$where needs from or until"
        if (from is Number && until is Number && from.toInt() >= until.toInt()) problems += "$where is empty: from $from is not below until $until"
        return problems
    }

    /** [spec]'s rows, looked up; an unknown npc, loc, op or varbit fails ("boss spec <key>: ..."). */
    public fun resolve(spec: BossSpec, types: Types): List<Route> {
        refuseProblems(spec)
        return spec.arena.travel.mapIndexed { i, row ->
            val where = "boss spec ${spec.key}: arena.travel[$i]"
            val label = row["op"] as String
            val npcs = (row["npcs"] as? List<*>)?.map { it as String }
            val loc = row["loc"] as? String
            val (npcIds, locId, slot) =
                if (npcs != null) {
                    val slots = HashSet<Int>()
                    val ids = HashSet<Int>()
                    for (name in npcs) {
                        val type = types.npc(name) ?: error("$where: no npc '$name'")
                        ids += type.id
                        val own = slotOf(type.op, label)
                        if (own != 0) {
                            slots += own
                            continue
                        }
                        // A multinpc's own ops may be empty: the form it shows has them.
                        val forms = type.multiNpc.map { it.toInt() and 0xFFFF }.filter { it != 0xFFFF }.mapNotNull(types.npcById)
                        val formSlots = forms.map { slotOf(it.op, label) }.filter { it != 0 }.toSet()
                        if (formSlots.isEmpty()) error("$where: npc '$name' has no op '$label' (${type.op.toList()})")
                        slots += formSlots
                    }
                    if (slots.size != 1) error("$where: op '$label' is in different slots $slots of ${npcs.joinToString()}")
                    Triple<Set<Int>, Int?, Int>(ids, null, slots.single())
                } else {
                    val type = types.loc(checkNotNull(loc)) ?: error("$where: no loc '$loc'")
                    var slot = slotOf(type.op, label)
                    if (slot == 0) {
                        // A multiloc's base has no ops (its children do): the form it shows has them.
                        val forms = type.multiLoc.map { it.toInt() and 0xFFFF }.filter { it != 0xFFFF }.mapNotNull(types.locById)
                        val formSlots = forms.map { slotOf(it.op, label) }.filter { it != 0 }.toSet()
                        if (formSlots.size != 1) error("$where: loc '$loc' has no op '$label' (${type.op.toList()})")
                        slot = formSlots.single()
                    }
                    Triple<Set<Int>, Int?, Int>(emptySet(), type.id, slot)
                }
            val unless = (row["unless"] as? List<*>).orEmpty().map { resolveRange(it, types, where) }
            val unlessAlso = (row["unless_also"] as? List<*>).orEmpty().map { resolveRange(it, types, where) }
            val to = checkNotNull(coord(row["to"]))
            Route(
                npcIds = npcIds,
                locId = locId,
                op = InteractionOp.entries.first { it.slot == slot },
                to = CoordGrid(to[0], to[1], to.getOrElse(2) { 0 }),
                offer = row["offer"] as? String,
                options = (row["options"] as? List<*>).orEmpty().map { it as String },
                unless = unless,
                unlessAlso = unlessAlso,
            )
        }
    }

    /** [spec]'s refusal, looked up; null without one. An unknown varbit fails. */
    public fun resolveRefusal(spec: BossSpec, types: Types): Pair<ResolvedRange, String>? {
        val refuse = spec.arena.refuse.ifEmpty { return null }
        refuseProblems(spec)
        return resolveRange(refuse, types, "boss spec ${spec.key}: arena.refuse") to (refuse["message"] as String)
    }

    /** [spec]'s `refuse.part_of`, looked up with the refusal's varbit; null without one. */
    public fun resolvePartOf(spec: BossSpec, types: Types): ResolvedRange? {
        val refuse = spec.arena.refuse.ifEmpty { return null }
        val partOf = refuse["part_of"] as? Map<*, *> ?: return null
        refuseProblems(spec)
        val range = mapOf("varbit" to refuse["varbit"], "from" to partOf["from"], "until" to partOf["until"])
        return resolveRange(range, types, "boss spec ${spec.key}: arena.refuse.part_of")
    }

    /** The lookups read what [problems] checked: a spec with problems fails here too, whichever script starts first. */
    private fun refuseProblems(spec: BossSpec) {
        val problems = problems(spec)
        if (problems.isNotEmpty()) error("boss spec ${spec.key}: ${problems.joinToString("; ")}")
    }

    private fun resolveRange(t: Any?, types: Types, where: String): ResolvedRange {
        val m = t as Map<*, *>
        val name = m["varbit"] as String
        val varbit = types.varbit(name) ?: error("$where: no varbit '$name'")
        return ResolvedRange(varbit, Range(name, (m["from"] as? Number)?.toInt(), (m["until"] as? Number)?.toInt()))
    }

    private fun slotOf(ops: Array<String?>, label: String): Int = ops.indexOfFirst { it?.trim().equals(label, ignoreCase = true) } + 1

    private fun coord(t: Any?): List<Int>? {
        val l = t as? List<*> ?: return null
        if (l.size !in 2..3 || l.any { it !is Number }) return null
        return l.map { (it as Number).toInt() }
    }

    private val RANGE_KEYS = setOf("varbit", "from", "until")
    /** `refuse`'s own keys beside its range: its line, `outside` (BossArenas.passesOver) and `part_of` (BossArenas.partOf). */
    private val REFUSE_KEYS = setOf("message", "outside", "part_of")

    /** [spec]'s npc rows as one claim. */
    public class NpcClaim(private val key: String, private val routes: List<Route>) : OpInterceptors.NpcOp {
        override val auditName: String = "boss travel: $key"

        override fun auditCovers(type: UnpackedNpcType, coords: CoordGrid, op: Int): Boolean =
            routes.any { type.id in it.npcIds && it.op.slot == op }

        override fun claims(player: Player, npc: Npc, op: InteractionOp): Boolean = route(player, npc, op) != null

        override suspend fun ProtectedAccess.run(npc: Npc, op: InteractionOp) {
            val route = route(player, npc, op) ?: return
            refusal(key, player, route.to)?.let { line ->
                startDialogue(npc) { chatNpc(neutral, line) }
                return
            }
            val offer = route.offer
            if (offer == null) {
                telejump(route.to)
                return
            }
            var go = false
            startDialogue(npc) {
                chatNpc(neutral, offer)
                go = choice2(route.options[0], true, route.options[1], false)
            }
            if (go) telejump(route.to)
        }

        private fun route(player: Player, npc: Npc, op: InteractionOp): Route? =
            routes.firstOrNull { r -> r.op == op && (npc.id in r.npcIds || npc.visType.id in r.npcIds) && !r.yields(player) }
    }

    /** [spec]'s loc rows as one claim. */
    public class LocClaim(private val key: String, private val routes: List<Route>) : OpInterceptors.LocOp {
        override val auditName: String = "boss travel: $key"

        override fun auditCovers(type: UnpackedLocType, shape: Int, coords: CoordGrid, op: Int): Boolean =
            routes.any { it.locId == type.id && it.op.slot == op }

        override fun auditCovers(type: UnpackedLocType, base: UnpackedLocType, shape: Int, coords: CoordGrid, op: Int): Boolean =
            routes.any { (it.locId == type.id || it.locId == base.id) && it.op.slot == op }

        override fun claims(player: Player, loc: BoundLocInfo, op: InteractionOp): Boolean = route(player, loc, op) != null

        override suspend fun ProtectedAccess.run(loc: BoundLocInfo, op: InteractionOp) {
            val route = route(player, loc, op) ?: return
            refusal(key, player, route.to)?.let { line ->
                mes(line)
                return
            }
            telejump(route.to)
        }

        private fun route(player: Player, loc: BoundLocInfo, op: InteractionOp): Route? =
            routes.firstOrNull { r -> r.op == op && r.locId == loc.id && !r.yields(player) }
    }
}
