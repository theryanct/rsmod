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
