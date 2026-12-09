package org.rsmod.content.interfaces.bank.sort

/**
 * Orders bank / inventory contents by [BankSortRules]. Pure: callers map their objs to [Entry]s and
 * write the result back.
 */
class BankSorter(private val rules: BankSortRules) {
    /**
     * @param value the caller's payload (an inv obj), returned in sorted order.
     * @param item what the item is; for a placeholder, describe the real obj it stands for.
     * @param isFiller bank fillers always go last in the main tab.
     */
    data class Entry<T>(val value: T, val item: SortItem, val isFiller: Boolean = false)

    /**
     * @param tabs non-empty categories in bank tab order (tab 1 first), each with its entries.
     *   Empty categories are skipped, so the client's tab numbers shift down: bank tabs can't have
     *   gaps.
     * @param main the main tab's entries (coins + everything unclaimed, fillers last).
     */
    data class BankLayout<T>(val tabs: List<Pair<SortTab, List<T>>>, val main: List<T>) {
        val ordered: List<T>
            get() = tabs.flatMap { it.second } + main
    }

    fun <T> sortBank(entries: List<Entry<T>>): BankLayout<T> {
        val (fillers, items) = entries.partition { it.isFiller }
        val classified = items.map { Classified(it, rules.classify(it.item)) }
        val byTab = classified.groupBy { it.match.tab }
        val tabs =
            SortTab.entries
                .filter { it != SortTab.Main }
                .mapNotNull { tab ->
                    val inTab = byTab[tab] ?: return@mapNotNull null
                    tab to order(tab, inTab).map { it.entry.value }
                }
        val main =
            order(SortTab.Main, byTab[SortTab.Main].orEmpty()).map { it.entry.value } +
                fillers.map { it.value }
        return BankLayout(tabs, main)
    }

    /** Inventory: stackables first, then the bank's category order, same order within it. */
    fun <T> sortInv(entries: List<Entry<T>>): List<T> {
        val classified = entries.map { Classified(it, rules.classify(it.item)) }
        val (stackables, others) = classified.partition { it.entry.item.stackable }
        return listOf(stackables, others).flatMap { group ->
            group
                .groupBy { it.match.tab }
                .toSortedMap(compareBy(SortTab::ordinal))
                .flatMap { (tab, inTab) -> order(tab, inTab) }
                .map { it.entry.value }
        }
    }

    private class Classified<T>(val entry: Entry<T>, val match: BankSortRules.Match) {
        val item: SortItem
            get() = entry.item
    }

    private fun <T> order(tab: SortTab, items: List<Classified<T>>): List<Classified<T>> =
        if (tab == SortTab.Combat) orderGear(items) else items.sortedWith(itemOrder())

    /**
     * Rule group (file order), then tier, base name, highest dose first, full name. Wear levels
     * only count for wearables (pickaxes etc.): some potions carry odd statreq params.
     */
    private fun <T> itemOrder(): Comparator<Classified<T>> =
        compareBy<Classified<T>> { it.match.ruleIndex }
            .thenBy { rules.tier(it.item)?.level ?: wearLevel(it.item) }
            .thenBy { baseName(it.item.lowerName) }
            .thenByDescending { dose(it.item.lowerName) }
            .thenBy { it.item.lowerName }

    /**
     * Combat gear (Ryan's order):
     * 1. Armour sets: pieces sharing a set (a tier word the name starts with, an outfit `set` line,
     *    else the GE item set) when 2+ armour pieces of it are banked. Sets with a tier first,
     *    lowest tier first; then outfits in `set` file order. Pieces in [SLOT_ORDER].
     * 2. Every weapon-slot item: melee, ranged, magic, each by tier.
     * 3. The rest of the armour, in [SLOT_ORDER].
     */
    private fun <T> orderGear(items: List<Classified<T>>): List<Classified<T>> {
        val (weapons, armour) = items.partition { it.item.wearpos == WEARPOS_WEAPON }
        val setKey = armour.associateWith { setKey(it.item) }
        val sizes = setKey.values.filterNotNull().groupingBy { it }.eachCount()
        val (sets, loose) = armour.partition { (sizes[setKey[it]] ?: 0) >= 2 }
        val setRank = mutableMapOf<String, Pair<Int, Int>>()
        for (entry in sets) {
            val key = setKey.getValue(entry)!!
            val tiered = rules.tier(entry.item, prefixOnly = true)?.takeIf { it.key == key }
            val rank =
                when {
                    tiered != null -> 0 to tiered.level
                    rules.explicitSet(entry.item) == key -> 2 to rules.setOrder(key)
                    else -> 1 to entry.item.level
                }
            setRank.merge(key, rank) { a, b ->
                if (a.first != b.first) minOf(a, b, PAIR) else a.first to maxOf(a.second, b.second)
            }
        }
        val pieceOrder =
            compareBy<Classified<T>> { slotRank(it.item.wearpos) }
                .thenBy { it.item.level }
                .thenBy { baseName(it.item.lowerName) }
                .thenByDescending { dose(it.item.lowerName) }
                .thenBy { it.item.lowerName }
        val setOrder =
            compareBy<Classified<T>, Pair<Int, Int>>(PAIR) {
                    setRank.getValue(setKey.getValue(it)!!)
                }
                .thenBy { setKey.getValue(it) }
                .then(pieceOrder)
        val weaponOrder =
            compareBy<Classified<T>> { weaponStyle(it.item) }
                .thenBy { rules.tier(it.item)?.level ?: it.item.level }
                .thenBy { it.item.level }
                .thenBy { it.item.lowerName }
        return sets.sortedWith(setOrder) +
            weapons.sortedWith(weaponOrder) +
            loose.sortedWith(pieceOrder)
    }

    private fun setKey(item: SortItem): String? =
        rules.explicitSet(item)
            ?: rules.tier(item, prefixOnly = true)?.key
            ?: item.setName?.lowercase()?.let(::stripSetSuffix)

    /** 0 melee, 1 ranged, 2 magic: the cache weapon category, else words in the name. */
    private fun weaponStyle(item: SortItem): Int =
        when {
            item.category in MAGIC_CATEGORIES -> 2
            item.category in RANGED_CATEGORIES -> 1
            item.words.any { it in MAGIC_WORDS } -> 2
            item.words.any { it in RANGED_WORDS } -> 1
            else -> 0
        }

    private fun wearLevel(item: SortItem): Int = if (item.wearpos != -1) item.level else 0

    companion object {
        /**
         * The equipment screen, top to bottom: head cape neck ammo weapon body shield legs hands
         * feet ring (cache wearpos ids).
         */
        val SLOT_ORDER: List<Int> = listOf(0, 1, 2, 13, 3, 4, 5, 7, 9, 10, 12)

        private const val WEARPOS_WEAPON = 3

        private val PAIR = compareBy<Pair<Int, Int>>({ it.first }, { it.second })

        /** Cache weapon categories: staves / wands (1); bows (64), thrown (24), chinchompas. */
        private val MAGIC_CATEGORIES = setOf(1)
        private val RANGED_CATEGORIES = setOf(24, 64, 572)

        /** Names for weapons with no category in the cache (crossbows, tridents...). */
        private val MAGIC_WORDS = setOf("staff", "wand", "trident", "battlestaff")
        private val RANGED_WORDS =
            setOf(
                "bow",
                "shortbow",
                "longbow",
                "crossbow",
                "ballista",
                "blowpipe",
                "dart",
                "knife",
                "javelin",
                "thrownaxe",
                "chinchompa",
            )

        private val DOSE = Regex("""^(.*?)\s*\((\d+)\)$""")
        private val SET_SUFFIX = Regex("""\s*(armour|robes?|equipment)?\s*set(\s*\(.*\))?$""")

        fun slotRank(wearpos: Int): Int =
            SLOT_ORDER.indexOf(wearpos).let { if (it == -1) SLOT_ORDER.size else it }

        /** "Prayer potion(4)" -> "prayer potion"; names without a number are unchanged. */
        fun baseName(lowerName: String): String =
            DOSE.matchEntire(lowerName)?.groupValues?.get(1) ?: lowerName

        /** "Prayer potion(4)" -> 4, "Amulet of glory(6)" -> 6; 0 when there is no number. */
        fun dose(lowerName: String): Int =
            DOSE.matchEntire(lowerName)?.groupValues?.get(2)?.toIntOrNull() ?: 0

        /** "dharok's armour set" -> "dharok's", "mystic set (light)" -> "mystic". */
        fun stripSetSuffix(lowerName: String): String =
            lowerName.replace(SET_SUFFIX, "").ifBlank { lowerName }
    }
}
