package org.rsmod.content.generic.locs.manholes

import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType

/**
 * The cache's closed trapdoor / hatch / manhole -> open partner pairs, as [TrapdoorFallback] opens
 * them (and the strict playthrough walker plans with them: a transport row on the open loc is
 * reached by opening its closed partner first).
 *
 * The open partner is the closed loc's name with `open` for `closed`/`close` (or `_open` / `open`
 * appended), else an id within 2 that has the same display name, no Open op and some other op
 * (`vampire_trap1` -> `vampire_trap2` "Climb-down").
 */
object TrapdoorPartners {
    /** Closed loc id -> open partner id, in [LocTypeList.values] order. */
    fun opens(locTypes: LocTypeList): Map<Int, Int> {
        val out = LinkedHashMap<Int, Int>()
        val byName = HashMap<String, UnpackedLocType>()
        for (type in locTypes.values) type.internalName?.let { byName[it] = type }
        for (type in locTypes.values) {
            if (!type.isTrapdoor() || type.op.none { isOpen(it) }) continue
            val name = type.internalName ?: continue
            val partner =
                nameCandidates(name).firstNotNullOfOrNull { byName[it]?.takeIf { p -> p.isOpenForm(type) } }
                    ?: ID_OFFSETS.firstNotNullOfOrNull { d ->
                        locTypes.types[type.id + d]?.takeIf { p -> p.isOpenForm(type) }
                    }
                    ?: continue
            out.putIfAbsent(type.id, partner.id)
        }
        return out
    }

    /**
     * Trapdoor / hatch / manhole locs with an Open op and no open partner in [opens]: in the cache
     * their Open is the move itself (no open form to climb down from), as Shortest Path records it
     * ("Open Trapdoor 5055", 3495,3464 -> 3477,9845). A loc transport row on their Open serves it.
     *
     * A form of a multiloc is left out: its var picks the form, so its Open is a state the var
     * changes, not the move (the Grand Tree's 2444 shows 2446 "Open" until The Grand Tree is done,
     * then 26243 "Climb-down"; OSRS Wiki, Grand Tree: "players must have completed The Grand Tree in
     * order to use it").
     */
    fun directOpens(locTypes: LocTypeList): Set<Int> {
        val paired = opens(locTypes).keys
        val forms = HashSet<Int>()
        for (type in locTypes.values) {
            for (k in type.multiLoc) forms += k.toInt() and 0xFFFF
        }
        return locTypes.values
            .filter { it.isTrapdoor() && it.op.any { op -> isOpen(op) } && it.id !in paired && it.id !in forms }
            .mapTo(HashSet()) { it.id }
    }

    fun isOpen(label: String?): Boolean = label?.trim().equals("open", ignoreCase = true)

    private fun nameCandidates(name: String): List<String> =
        listOf(
                name.replace("closed", "open"),
                name.replace("close", "open"),
                name + "_open",
                name + "open",
            )
            .filter { it != name }

    private fun UnpackedLocType.isOpenForm(closed: UnpackedLocType): Boolean =
        id != closed.id && name == closed.name && op.none { isOpen(it) } && op.any { !it.isNullOrBlank() }

    private fun UnpackedLocType.isTrapdoor(): Boolean {
        val n = name.lowercase()
        return TRAPDOOR_WORDS.any { it in n }
    }

    private val ID_OFFSETS = listOf(1, -1, 2, -2)
    private val TRAPDOOR_WORDS = listOf("trapdoor", "trap door", "manhole", "hatch")
}
