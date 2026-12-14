package org.rsmod.content.generic.locs.transports

import org.rsmod.game.entity.Player

/**
 * The quests `loc_transports_gated.tsv` asks about, by quest name. generic-locs can't see quest
 * state (content/quests depends on it, not the other way round), so content/quests registers every
 * built quest at startup (`TransportQuestGatesScript`), as it does for jewellery and equip gates.
 * A row naming a quest nobody registered never passes (fail closed).
 */
public object TransportQuests {
    /** One quest: its state now, and the state a finished quest holds. */
    public class Entry(public val complete: Int, public val state: (Player) -> Int)

    private val quests = HashMap<String, Entry>()

    /** Registers [name] (matched ignoring case) with its end state and state reader. */
    public fun register(name: String, complete: Int, state: (Player) -> Int) {
        quests[name.lowercase()] = Entry(complete, state)
    }

    public fun isRegistered(name: String): Boolean = name.lowercase() in quests

    internal operator fun get(name: String): Entry? = quests[name.lowercase()]
}

/** A comparison from the Shortest Path data's var clauses (`id=value`, `id>value`, `id<value`). */
internal enum class GateCmp(val symbol: Char) {
    Eq('='),
    Gt('>'),
    Lt('<');

    fun test(actual: Int, value: Int): Boolean =
        when (this) {
            Eq -> actual == value
            Gt -> actual > value
            Lt -> actual < value
        }

    companion object {
        fun of(symbol: Char): GateCmp? = entries.firstOrNull { it.symbol == symbol }
    }
}

/**
 * One clause of a `loc_transports_gated.tsv` row's `gates` column (all must hold; written by
 * tools/travel/transports_to_tsv.py from the Shortest Path plugin's Quests / Varbits / VarPlayers /
 * Items columns).
 */
internal sealed class TransportGate {
    /** Quest-derived: skipped while the player's QuestGates toggle is off (as equip gates are). */
    open val questDerived: Boolean = false

    /** `quest:<name>`: the quest finished (Shortest Path requires `QuestState.FINISHED`). */
    class QuestDone(val name: String) : TransportGate() {
        override val questDerived: Boolean = true
    }

    /** `stage:<quest><op><n>`: the quest's own progress var, read through its QuestDef. */
    class QuestStage(val name: String, val cmp: GateCmp, val value: Int) : TransportGate() {
        override val questDerived: Boolean = true
    }

    /** `varbit:<id><op><n>`: a non-quest varbit (diary rewards, entry fees). */
    class VarBit(val id: Int, val cmp: GateCmp, val value: Int) : TransportGate()

    /** `varp:<id><op><n>`: a non-quest varp. */
    class Varp(val id: Int, val cmp: GateCmp, val value: Int) : TransportGate()

    /** `item:<id>|<id>...=<n>`: [count] of any of [ids] held, in the inventory or worn. */
    class Held(val ids: Set<Int>, val count: Int) : TransportGate()

    /** A clause this code can't read: the row never passes. */
    object Never : TransportGate()

    companion object {
        private val CMP = Regex("""^(.+?)([=<>])(-?\d+)$""")

        fun parse(text: String): TransportGate {
            val kind = text.substringBefore(':', "")
            val body = text.substringAfter(':', "")
            if (kind.isEmpty() || body.isEmpty()) return Never
            if (kind == "quest") return QuestDone(body)
            val m = CMP.matchEntire(body) ?: return Never
            val (left, op, n) = m.destructured
            val value = n.toIntOrNull() ?: return Never
            if (kind == "item") {
                if (op != "=") return Never
                val ids = left.split('|').map { it.toIntOrNull() ?: return Never }.toSet()
                return Held(ids, value)
            }
            val cmp = GateCmp.of(op[0]) ?: return Never
            return when (kind) {
                "stage" -> QuestStage(left, cmp, value)
                "varbit" -> left.toIntOrNull()?.let { VarBit(it, cmp, value) } ?: Never
                "varp" -> left.toIntOrNull()?.let { Varp(it, cmp, value) } ?: Never
                else -> Never
            }
        }
    }
}

/** A fare taken from the inventory on use: [count] of obj [obj] (coins). */
internal class TransportFare(val obj: Int, val count: Int) {
    companion object {
        /** `<obj id>=<count>`, or null for none / unreadable (an unreadable fare blocks the row). */
        fun parse(text: String): TransportFare? {
            val obj = text.substringBefore('=').trim().toIntOrNull() ?: return null
            val count = text.substringAfter('=', "").trim().toIntOrNull() ?: return null
            return TransportFare(obj, count)
        }
    }
}
