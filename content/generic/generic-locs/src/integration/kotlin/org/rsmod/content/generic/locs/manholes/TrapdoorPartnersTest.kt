package org.rsmod.content.generic.locs.manholes

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType

class TrapdoorPartnersTest {
    /**
     * Moving the partner rule out of [TrapdoorFallback] into [TrapdoorPartners] changes nothing:
     * over the whole cache, the open and close maps the fallback now builds equal the ones its
     * own pre-move code built ([legacyPartners], copied verbatim from TrapdoorFallback at
     * 5bb907be0).
     */
    @Test
    fun GameTestState.`trapdoor partners are unchanged by the move out of TrapdoorFallback`() = runGameTest {
        val (oldOpens, oldCloses) = legacyPartners(locTypes)
        val opens = HashMap<Int, Int>()
        val closes = HashMap<Int, Int>()
        for ((closed, open) in TrapdoorPartners.opens(locTypes)) {
            opens.putIfAbsent(closed, open)
            closes.putIfAbsent(open, closed)
        }
        assertTrue(oldOpens.size > 10, "the cache sweep found only ${oldOpens.size} trapdoor pairs")
        assertEquals(oldOpens, opens)
        assertEquals(oldCloses, closes)
    }

    /** The pairs the strict walker needs (the Paterdomus / Edgeville trapdoor, Varrock manhole). */
    @Test
    fun GameTestState.`known closed trapdoors pair with their open form`() = runGameTest {
        val opens = TrapdoorPartners.opens(locTypes)
        fun id(name: String): Int = findLocTypes { it.internalName == name }.first().id
        assertEquals(id("trapdoor_open"), opens[id("trapdoor")])
        assertEquals(id("manholeopen"), opens[id("manholeclosed")])
        assertEquals(id("vampire_trap2"), opens[id("vampire_trap1")])
    }

    private fun legacyPartners(locTypes: LocTypeList): Pair<Map<Int, Int>, Map<Int, Int>> {
        val opens = HashMap<Int, Int>()
        val closes = HashMap<Int, Int>()
        fun isOpen(label: String?): Boolean = label?.trim().equals("open", ignoreCase = true)
        fun UnpackedLocType.isTrapdoor(): Boolean {
            val n = name.lowercase()
            return listOf("trapdoor", "trap door", "manhole", "hatch").any { it in n }
        }
        fun nameCandidates(name: String): List<String> =
            listOf(
                    name.replace("closed", "open"),
                    name.replace("close", "open"),
                    name + "_open",
                    name + "open",
                )
                .filter { it != name }
        fun UnpackedLocType.isOpenForm(closed: UnpackedLocType): Boolean =
            id != closed.id && name == closed.name && op.none { isOpen(it) } && op.any { !it.isNullOrBlank() }
        val byName = HashMap<String, UnpackedLocType>()
        for (type in locTypes.values) type.internalName?.let { byName[it] = type }
        for (type in locTypes.values) {
            if (!type.isTrapdoor() || type.op.none { isOpen(it) }) continue
            val name = type.internalName ?: continue
            val partner =
                nameCandidates(name).firstNotNullOfOrNull { byName[it]?.takeIf { p -> p.isOpenForm(type) } }
                    ?: listOf(1, -1, 2, -2).firstNotNullOfOrNull { d ->
                        locTypes.types[type.id + d]?.takeIf { p -> p.isOpenForm(type) }
                    }
                    ?: continue
            opens.putIfAbsent(type.id, partner.id)
            closes.putIfAbsent(partner.id, type.id)
        }
        return opens to closes
    }
}
