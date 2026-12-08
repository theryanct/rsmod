package org.rsmod.content.interfaces.bank.sort

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BankSorterTest {
    private val rules = BankSortRules.load()
    private val sorter = BankSorter(rules)

    private fun gear(name: String, wearpos: Int, level: Int = 1) =
        SortItem(name, wearpos = wearpos, iops = listOf("Wear"), level = level)

    private fun entries(vararg items: SortItem) = items.map { BankSorter.Entry(it.name, it) }

    @Test
    fun `rules file loads`() {
        assert(rules.rules.isNotEmpty())
    }

    @Test
    fun `classifies the basic categories`() {
        fun tab(item: SortItem) = rules.classify(item).tab
        assertEquals(SortTab.Main, tab(SortItem("Coins", stackable = true)))
        assertEquals(SortTab.Tools, tab(gear("Rune pickaxe", wearpos = 3, level = 40)))
        assertEquals(SortTab.Tools, tab(SortItem("Varrock teleport", iops = listOf("Break"))))
        assertEquals(SortTab.Tools, tab(gear("Amulet of glory(4)", wearpos = 2)))
        assertEquals(SortTab.Ammo, tab(SortItem("Nature rune", stackable = true)))
        assertEquals(SortTab.Ammo, tab(SortItem("Rune arrow", wearpos = 13, stackable = true)))
        assertEquals(SortTab.Ammo, tab(SortItem("Adamant dart", wearpos = 3, stackable = true)))
        assertEquals(SortTab.Consumables, tab(SortItem("Shark", iops = listOf("Eat"))))
        assertEquals(SortTab.Consumables, tab(SortItem("Prayer potion(4)", iops = listOf("Drink"))))
        assertEquals(SortTab.Herblore, tab(SortItem("Grimy ranarr weed")))
        assertEquals(SortTab.Herblore, tab(SortItem("Ranarr potion (unf)")))
        assertEquals(SortTab.Farming, tab(SortItem("Ranarr seed", stackable = true)))
        assertEquals(SortTab.Raw, tab(SortItem("Iron ore")))
        assertEquals(SortTab.Raw, tab(SortItem("Yew logs")))
        assertEquals(SortTab.Raw, tab(SortItem("Dragon bones", iops = listOf("Bury"))))
        assertEquals(SortTab.Processed, tab(SortItem("Steel bar")))
        assertEquals(SortTab.Combat, tab(gear("Rune platebody", wearpos = 4, level = 40)))
        assertEquals(SortTab.Misc, tab(SortItem("Ghostspeak amulet thing", tradeable = false)))
        assertEquals(SortTab.Main, tab(SortItem("Pot of flour")))
    }

    @Test
    fun `armour sets first, then all weapons, then loose armour`() {
        val sorted =
            sorter
                .sortBank(
                    entries(
                        gear("Rune scimitar", wearpos = 3, level = 40),
                        gear("Rune platebody", wearpos = 4, level = 40),
                        gear("Bronze full helm", wearpos = 0),
                        gear("Rune full helm", wearpos = 0, level = 40),
                        gear("Fire cape", wearpos = 1),
                        gear("Green d'hide body", wearpos = 4, level = 40),
                        gear("Rune kiteshield", wearpos = 5, level = 40),
                        gear("Rune platelegs", wearpos = 7, level = 40),
                    )
                )
                .tabs
                .single()
        assertEquals(SortTab.Combat, sorted.first)
        assertEquals(
            listOf(
                "Rune full helm",
                "Rune platebody",
                "Rune kiteshield",
                "Rune platelegs",
                "Rune scimitar",
                "Bronze full helm",
                "Fire cape",
                "Green d'hide body",
            ),
            sorted.second,
        )
    }

    /** Ryan's find: "Adamantite ore" had no tier word and sorted before copper. */
    @Test
    fun `ores and bars sort by metal tier, adamantite between mithril and runite, coal after silver`() {
        val layout =
            sorter.sortBank(
                entries(
                    SortItem("Runite ore"),
                    SortItem("Adamantite ore"),
                    SortItem("Iron ore"),
                    SortItem("Coal"),
                    SortItem("Mithril ore"),
                    SortItem("Gold ore"),
                    SortItem("Copper ore"),
                    SortItem("Silver ore"),
                    SortItem("Runite bar"),
                    SortItem("Adamantite bar"),
                    SortItem("Mithril bar"),
                    SortItem("Bronze bar"),
                )
            )
        val tabs = layout.tabs.toMap()
        assertEquals(
            listOf(
                "Copper ore",
                "Iron ore",
                "Silver ore",
                "Coal",
                "Gold ore",
                "Mithril ore",
                "Adamantite ore",
                "Runite ore",
            ),
            tabs[SortTab.Raw],
        )
        assertEquals(
            listOf("Bronze bar", "Mithril bar", "Adamantite bar", "Runite bar"),
            tabs[SortTab.Processed],
        )
    }

    /**
     * Ryan's tab 1: armour sets (tier word, outfit `set` line) kept together in equipment-screen
     * order, tiered sets first; then every weapon, melee / ranged / magic, each by tier (a lone
     * weapon with a tier word, like the silver sickle, is no set); then loose armour by slot.
     */
    @Test
    fun `armour sets stay together and weapons group by style`() {
        fun piece(name: String, wearpos: Int, internal: String, level: Int = 1) =
            SortItem(
                name,
                wearpos = wearpos,
                iops = listOf("Wear"),
                level = level,
                internalName = internal,
            )
        fun weapon(name: String, category: Int, level: Int = 1) =
            SortItem(name, wearpos = 3, iops = listOf("Wield"), level = level, category = category)
        val items =
            listOf(
                weapon("Silver sickle (b)", category = 21),
                weapon("Mystic fire staff", category = 1, level = 40),
                gear("Dharok's helm", wearpos = 0, level = 70),
                piece("Angler top", wearpos = 4, internal = "trawler_reward_top"),
                gear("Rune plateskirt", wearpos = 7, level = 40),
                gear("Dharok's platebody", wearpos = 4, level = 70),
                weapon("Shortbow", category = 64),
                gear("Rune kiteshield", wearpos = 5, level = 40),
                gear("Fire cape", wearpos = 1),
                gear("Rune full helm", wearpos = 0, level = 40),
                weapon("Dharok's greataxe", category = 35, level = 70),
                gear("Amulet of strength", wearpos = 2),
                piece("Angler hat", wearpos = 0, internal = "trawler_reward_hat"),
                weapon("Rune scimitar", category = 21, level = 40),
                gear("Dharok's platelegs", wearpos = 7, level = 70),
                weapon("Rune crossbow", category = -1, level = 61),
            )
        val expected =
            listOf(
                "Rune full helm",
                "Rune kiteshield",
                "Rune plateskirt",
                "Dharok's helm",
                "Dharok's platebody",
                "Dharok's platelegs",
                "Angler hat",
                "Angler top",
                "Silver sickle (b)",
                "Rune scimitar",
                "Dharok's greataxe",
                "Shortbow",
                "Rune crossbow",
                "Mystic fire staff",
                "Fire cape",
                "Amulet of strength",
            )
        assertEquals(expected, sorter.sortBank(entries(*items.toTypedArray())).tabs.single().second)
        // Stable: the input order doesn't matter.
        val reversed = items.reversed().toTypedArray()
        assertEquals(expected, sorter.sortBank(entries(*reversed)).tabs.single().second)
    }

    /** Ryan's catch-all tail: currencies lead the main tab; keys, shards, pets, clues group. */
    @Test
    fun `tail items form groups`() {
        val untradeable = false
        val layout =
            sorter.sortBank(
                entries(
                    SortItem("Odium shard 1"),
                    SortItem("Giant key", tradeable = untradeable),
                    SortItem("Pet cat", tradeable = untradeable),
                    SortItem("Golden nugget", stackable = true, tradeable = untradeable),
                    SortItem("Crystal key"),
                    SortItem("Clue scroll (beginner)", tradeable = untradeable),
                    SortItem("Malediction shard 3"),
                    SortItem("Pot of flour"),
                    SortItem("Coins", stackable = true),
                    SortItem("Mark of Grace", stackable = true, tradeable = untradeable),
                    SortItem("Pet chaos elemental", tradeable = untradeable),
                    SortItem("Box trap"),
                    SortItem("Limestone brick"),
                    SortItem("Plank"),
                    SortItem("Mahogany plank"),
                    SortItem("Oak plank"),
                    SortItem("Weapon poison(++)", category = 69, iops = listOf("Empty")),
                    SortItem("Beer", iops = listOf("Drink")),
                    SortItem("Prayer potion(4)", category = 69, iops = listOf("Drink")),
                )
            )
        val tabs = layout.tabs.toMap()
        assertEquals(listOf("Box trap"), tabs[SortTab.Tools])
        assertEquals(
            listOf("Prayer potion(4)", "Weapon poison(++)", "Beer"),
            tabs[SortTab.Consumables],
        )
        assertEquals(
            listOf("Plank", "Oak plank", "Mahogany plank", "Limestone brick"),
            tabs[SortTab.Processed],
        )
        assertEquals(
            listOf(
                // "crystal" is a tier word (75), so the crystal key sorts after the giant key.
                "Giant key",
                "Crystal key",
                "Malediction shard 3",
                "Odium shard 1",
                "Pet cat",
                "Pet chaos elemental",
                "Clue scroll (beginner)",
            ),
            tabs[SortTab.Misc],
        )
        assertEquals(listOf("Coins", "Mark of Grace", "Golden nugget", "Pot of flour"), layout.main)
    }

    @Test
    fun `empty categories are skipped and coins lead the main tab, fillers last`() {
        val coins = SortItem("Coins", stackable = true)
        val flour = SortItem("Pot of flour")
        val filler = SortItem("Bank filler")
        val ore = SortItem("Iron ore")
        val shark = SortItem("Shark", iops = listOf("Eat"))
        val layout =
            sorter.sortBank(
                listOf(
                    BankSorter.Entry("filler", filler, isFiller = true),
                    BankSorter.Entry("flour", flour),
                    BankSorter.Entry("ore", ore),
                    BankSorter.Entry("coins", coins),
                    BankSorter.Entry("shark", shark),
                )
            )
        assertEquals(listOf(SortTab.Consumables, SortTab.Raw), layout.tabs.map { it.first })
        assertEquals(listOf("coins", "flour", "filler"), layout.main)
        assertEquals(listOf("shark", "ore", "coins", "flour", "filler"), layout.ordered)
    }

    @Test
    fun `potions group by name with the highest dose first`() {
        val drink = listOf("Drink")
        val layout =
            sorter.sortBank(
                entries(
                    SortItem("Prayer potion(1)", iops = drink),
                    SortItem("Attack potion(3)", iops = drink),
                    SortItem("Prayer potion(4)", iops = drink),
                )
            )
        assertEquals(
            listOf("Attack potion(3)", "Prayer potion(4)", "Prayer potion(1)"),
            layout.ordered,
        )
    }

    @Test
    fun `inventory puts stackables first`() {
        val sorted =
            sorter.sortInv(
                entries(
                    SortItem("Shark", iops = listOf("Eat")),
                    SortItem("Coins", stackable = true),
                    SortItem("Iron ore"),
                    SortItem("Law rune", stackable = true),
                )
            )
        assertEquals(listOf("Law rune", "Coins", "Shark", "Iron ore"), sorted)
    }

    /**
     * Ryan's real bank (ryan_bank.tsv: cache fields of his 311 slots, no save data) sorts into the
     * order reviewed for the PR (ryan_bank_sorted.txt). GE item-set names aren't in the fixture;
     * none of his set pieces needs one.
     */
    @Test
    fun `ryan's bank sorts into the reviewed order`() {
        fun lines(file: String) =
            checkNotNull(javaClass.getResourceAsStream(file)) { "$file not found" }
                .bufferedReader()
                .use { it.readLines() }
                .filter { it.isNotBlank() && !it.startsWith("#") }
        val items =
            lines("ryan_bank.tsv").map { line ->
                val f = line.split('\t')
                SortItem(
                    name = f[0],
                    wearpos = f[1].toInt(),
                    stackable = f[2] == "1",
                    iops = f[3].split(',').filter(String::isNotEmpty),
                    tradeable = f[4] == "1",
                    level = f[5].toInt(),
                    internalName = f[6],
                    category = f[7].toInt(),
                )
            }
        assertEquals(
            lines("ryan_bank_sorted.txt"),
            sorter.sortBank(entries(*items.toTypedArray())).ordered,
        )
    }

    @Test
    fun `set names lose their set suffix`() {
        assertEquals("dharok's", BankSorter.stripSetSuffix("dharok's armour set"))
        assertEquals("mystic", BankSorter.stripSetSuffix("mystic set (light)"))
        assertEquals("prayer potion", BankSorter.baseName("prayer potion(4)"))
        assertEquals(4, BankSorter.dose("prayer potion(4)"))
    }
}
