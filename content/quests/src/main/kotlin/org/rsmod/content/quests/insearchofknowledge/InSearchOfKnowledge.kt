package org.rsmod.content.quests.insearchofknowledge

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.framework.spec.QuestSpecRunner
import org.rsmod.content.quests.framework.spec.QuestSpecs
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * In Search of Knowledge (OSRS Wiki miniquest, Forthos Dungeon). The spec
 * content/quests/specs/in_search_of_knowledge.toml holds the healed Aimeri's talk, the bookshelves, the pages on the
 * tomes, Logosia and the reward; this anchor holds the QuestDef, the injured Aimeri (talk and Use) and the hooks.
 *
 * Varbit `hosdun_knowledge_search` (Quest Helper's values): 0 not started; [STARTED] Aimeri fed (five pieces of
 * cooked fish, meat or vegetables used on him: `hosdun_aimeri_status` 0-4 injured, 5 healed) and asked who he is;
 * [HANDED] all three repaired tomes with Logosia (`hosdun_<x>_tome_returned`), until her reward; complete (3).
 * A tome is repaired with its four tattered pages (`hosdun_<x>_pages`, 0-4); the pages already drop from the
 * dungeon's monsters (drop_tables.tsv).
 *
 * Every branch predicate reads the saved varbits and the inventory BEFORE the change: the spec runs the section
 * first and the hook (pages added, tomes taken) after it, so a chat closed part-way changes nothing and nothing
 * is kept in memory.
 *
 * Simplified: Logosia's post-miniquest page buying (1,000 coins a page) and "I'm going to stop looking
 * for temple, sun and moon pages" (`hosdun_page_prevention`) aren't built: the Wiki has no transcript
 * for them (rsmod-backlog). Aimeri's cursed-altar and Temple Key topics are hidden until that content is.
 */
class InSearchOfKnowledge @Inject constructor(private val spec: QuestSpecRunner) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(InSearchOfKnowledge::class.java, SPEC) }

    override fun ScriptContext.startup() {
        // The injured Aimeri (hosdun_aimeri_status 0-4) is all Kotlin: his talk asks for food, and any Use on him
        // feeds him or refuses. A Use or talk on hosdun_aimeri resolves its multinpc child first.
        onOpNpc1(IsokNpcs.aimeri_injured) { talkInjured(it.npc) }
        onOpNpcU(IsokNpcs.aimeri_injured) { feed(it.npc, it.objType) }
        with(spec) { bind(IN_SEARCH_OF_KNOWLEDGE, SPEC, InSearchOfKnowledge::class.java, hooks()) }
    }

    private fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            action("isok_start") { if (healed(player) && player.questState(IN_SEARCH_OF_KNOWLEDGE) == 0) setState(STARTED) }
            predicate("isok_unbuilt") { false }
            action("isok_add_sun") { addPages(Tome.Sun) }
            action("isok_add_moon") { addPages(Tome.Moon) }
            action("isok_add_temple") { addPages(Tome.Temple) }
            predicate("isok_one_sun") { onePage(it, Tome.Sun) }
            predicate("isok_one_moon") { onePage(it, Tome.Moon) }
            predicate("isok_one_temple") { onePage(it, Tome.Temple) }
            predicate("isok_final_sun") { finalPage(it, Tome.Sun) }
            predicate("isok_final_moon") { finalPage(it, Tome.Moon) }
            predicate("isok_final_temple") { finalPage(it, Tome.Temple) }
            predicate("isok_all_sun") { allPages(it, Tome.Sun) }
            predicate("isok_all_moon") { allPages(it, Tome.Moon) }
            predicate("isok_all_temple") { allPages(it, Tome.Temple) }
            predicate("isok_sun_missing") { pages(it, Tome.Sun) < MAX_PAGES }
            predicate("isok_moon_missing") { pages(it, Tome.Moon) < MAX_PAGES }
            predicate("isok_temple_missing") { pages(it, Tome.Temple) < MAX_PAGES }
            predicate("isok_full_tome") { handing(it) > 0 }
            predicate("isok_handing") { handing(it) > 0 }
            predicate("isok_one_other") { handing(it) == 2 }
            predicate("isok_two_other") { handing(it) == 3 }
            predicate("isok_all_three") { returned(it) + handing(it) == Tome.entries.size }
            action("isok_handover") { handOver() }
            action("isok_finish") { if (returned(player) == Tome.entries.size && player.questState(IN_SEARCH_OF_KNOWLEDGE) == HANDED) completeQuest(IN_SEARCH_OF_KNOWLEDGE) }
        }

    /** The three tomes, each with its page, its page count and its "returned" mark. */
    private enum class Tome(val tome: () -> ObjType, val page: () -> ObjType, val pages: () -> VarBitType, val returned: () -> VarBitType) {
        Sun({ IsokObjs.sun_tome }, { IsokObjs.sun_page }, { IsokVarBits.sun_pages }, { IsokVarBits.sun_returned }),
        Moon({ IsokObjs.moon_tome }, { IsokObjs.moon_page }, { IsokVarBits.moon_pages }, { IsokVarBits.moon_returned }),
        Temple({ IsokObjs.temple_tome }, { IsokObjs.temple_page }, { IsokVarBits.temple_pages }, { IsokVarBits.temple_returned }),
    }

    private fun held(player: Player, obj: ObjType): Int = player.inv.objs.sumOf { if (it != null && it.id == obj.id) it.count else 0 }

    private fun pages(player: Player, tome: Tome): Int = player.vars[tome.pages()]

    /** The pages the next page Use adds to [tome]: all carried, up to its four. */
    private fun toAdd(player: Player, tome: Tome): Int =
        if (held(player, tome.tome()) == 0) 0 else minOf(held(player, tome.page()), MAX_PAGES - pages(player, tome)).coerceAtLeast(0)

    private fun allPages(player: Player, tome: Tome): Boolean = pages(player, tome) == 0 && toAdd(player, tome) == MAX_PAGES

    private fun finalPage(player: Player, tome: Tome): Boolean =
        toAdd(player, tome) > 0 && pages(player, tome) + toAdd(player, tome) == MAX_PAGES && !allPages(player, tome)

    private fun onePage(player: Player, tome: Tome): Boolean = toAdd(player, tome) > 0 && pages(player, tome) + toAdd(player, tome) < MAX_PAGES

    private fun isReturned(player: Player, tome: Tome): Boolean = player.vars[tome.returned()] != 0

    /** Repaired tomes carried and not yet with Logosia: what the next hand-over takes. */
    private fun handing(player: Player): Int =
        Tome.entries.count { !isReturned(player, it) && pages(player, it) >= MAX_PAGES && held(player, it.tome()) > 0 }

    private fun returned(player: Player): Int = Tome.entries.count { isReturned(player, it) }

    private fun healed(player: Player): Boolean = player.vars[IsokVarBits.aimeri_status] >= HEALED

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(IN_SEARCH_OF_KNOWLEDGE, value)

    private fun hasFood(player: Player): Boolean = player.inv.objs.any { it != null && it.id in FOOD_IDS }

    private suspend fun ProtectedAccess.talkInjured(npc: Npc) {
        val food = hasFood(player)
        val conditions: Map<String, () -> Boolean> = mapOf(HAS_FOOD to { food }, NO_FOOD to { !food }, NOT_FOOD to { false })
        runQuestSection(npc, dialogue, STARTING_OUT, SimpleQuestHooks(conditions = conditions))
    }

    /** Wiki: every food used on him heals him a step; five heal him (hosdun_aimeri_status 5). */
    private suspend fun ProtectedAccess.feed(npc: Npc, obj: ObjType) {
        if (healed(player)) return
        if (obj.id !in FOOD_IDS) {
            val conditions: Map<String, () -> Boolean> = mapOf(HAS_FOOD to { false }, NO_FOOD to { false }, NOT_FOOD to { true })
            runQuestSection(npc, dialogue, STARTING_OUT, SimpleQuestHooks(conditions = conditions))
            return
        }
        invDel(inv, obj, 1)
        val status = player.vars[IsokVarBits.aimeri_status] + 1
        VarPlayerIntMapSetter.set(player, IsokVarBits.aimeri_status, status)
        mes(if (status >= HEALED) "Brother Aimeri looks much better." else "Brother Aimeri eats the food.") // Authored (not Wiki).
    }

    /** All the carried pages of [tome] used on it, up to its four (after the section, which read the counts). */
    private fun ProtectedAccess.addPages(tome: Tome) {
        val added = toAdd(player, tome)
        if (added <= 0) return
        val before = pages(player, tome)
        invDel(inv, tome.page(), added)
        VarPlayerIntMapSetter.set(player, tome.pages(), before + added)
    }

    /** Takes every carried repaired tome and marks it handed; all three in: [HANDED] until the reward. */
    private fun ProtectedAccess.handOver() {
        for (tome in Tome.entries) {
            if (isReturned(player, tome) || pages(player, tome) < MAX_PAGES || held(player, tome.tome()) == 0) continue
            invDel(inv, tome.tome(), 1)
            VarPlayerIntMapSetter.set(player, tome.returned(), 1)
        }
        if (returned(player) == Tome.entries.size && player.questState(IN_SEARCH_OF_KNOWLEDGE) < HANDED) setState(HANDED)
    }

    companion object {
        const val SPEC = "in_search_of_knowledge"
        private const val STARTING_OUT = "Starting out"
        private const val HAS_FOOD = "If the player has food in inventory:"
        private const val NO_FOOD = "If the player has no food in inventory:"
        private const val NOT_FOOD = "If player uses anything other than food on him:"
        private const val HEALED = 5
        private const val MAX_PAGES = 4
        /** Aimeri healed and asked who he is (Quest Helper's 1: the bookshelves and the pages). */
        const val STARTED = 1
        /** All three tomes with Logosia, before her reward (Quest Helper's 2). */
        const val HANDED = 2

        /** Wiki: cooked fish, meat or vegetables (Quest Helper's FISH_FOOD list plus cooked meat and chicken). */
        private val FOOD_IDS: Set<Int> by lazy { IsokObjs.food.map { it.id }.toSet() }

        val IN_SEARCH_OF_KNOWLEDGE: QuestDef =
            QuestSpecs.load(SPEC).let { spec ->
                QuestDef(
                    name = spec.name,
                    varbit = { IsokVarBits.progress },
                    complete = spec.complete,
                    questPoints = spec.questPoints,
                    rewards = spec.rewards.lines,
                    scrollObj = { IsokObjs.lamp },
                    listRow = "miniquest_insearchofknowledge",
                )
            }
    }
}

internal object IsokNpcs : NpcReferences() {
    val aimeri_injured = find("hosdun_aimeri_injured")
}

internal object IsokObjs : ObjReferences() {
    val lamp = find("hosdun_miniquest_reward")
    val sun_tome = find("hosdun_sun_tome")
    val moon_tome = find("hosdun_moon_tome")
    val temple_tome = find("hosdun_temple_tome")
    val sun_page = find("hosdun_sun_page")
    val moon_page = find("hosdun_moon_page")
    val temple_page = find("hosdun_temple_page")
    // Quest Helper's FISH_FOOD (the common ones) and cooked meat and chicken. Vegetables aren't listed yet: the
    // Wiki names none.
    val food = listOf("shark", "lobster", "swordfish", "tuna", "salmon", "trout", "cod", "pike", "herring", "sardine", "shrimp", "anchovies", "monkfish", "bass", "mackerel", "cooked_meat", "cooked_chicken").map { find(it) }
}

internal object IsokVarBits : VarBitReferences() {
    val progress = find("hosdun_knowledge_search")
    val aimeri_status = find("hosdun_aimeri_status")
    val sun_pages = find("hosdun_sun_pages")
    val moon_pages = find("hosdun_moon_pages")
    val temple_pages = find("hosdun_temple_pages")
    val sun_returned = find("hosdun_sun_tome_returned")
    val moon_returned = find("hosdun_moon_tome_returned")
    val temple_returned = find("hosdun_temple_tome_returned")
}
