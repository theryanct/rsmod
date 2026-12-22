package org.rsmod.content.quests.insearchofknowledge

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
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
import org.rsmod.game.entity.Player
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * In Search of Knowledge (OSRS Wiki miniquest, Forthos Dungeon). The spec
 * content/quests/specs/in_search_of_knowledge.toml holds the talks, the bookshelves, the pages on the tomes
 * and the reward; this anchor holds the QuestDef, feeding Brother Aimeri and the hooks.
 *
 * Varbit `hosdun_knowledge_search` (Quest Helper's values): 0 not started; 1 Aimeri fed (five pieces of
 * cooked fish, meat or vegetables used on him: `hosdun_aimeri_status` 0-4 injured, 5 healed) and asked who
 * he is; 2 all three repaired tomes handed to Logosia (`hosdun_<x>_tome_returned`), until her reward;
 * complete (3). A tome is repaired with its four tattered pages (`hosdun_<x>_pages`, 0-4); the pages
 * already drop from the dungeon's monsters (drop_tables.tsv).
 *
 * Simplified: Logosia's post-miniquest page buying (1,000 coins a page) and "I'm going to stop looking
 * for temple, sun and moon pages" (`hosdun_page_prevention`) aren't built: the Wiki has no transcript
 * for them (rsmod-backlog). Aimeri's cursed-altar and Temple Key topics are hidden until that content is.
 */
class InSearchOfKnowledge @Inject constructor(private val spec: QuestSpecRunner) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(InSearchOfKnowledge::class.java, SPEC) }

    override fun ScriptContext.startup() {
        // A Use on hosdun_aimeri resolves its multinpc child first (NpcUInteractions.opTrigger).
        onOpNpcU(IsokNpcs.aimeri_injured) { feed(it.objType) }
        with(spec) { bind(IN_SEARCH_OF_KNOWLEDGE, SPEC, InSearchOfKnowledge::class.java, hooks()) }
    }

    private fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            action("isok_start") { if (healed(player) && player.questState(IN_SEARCH_OF_KNOWLEDGE) == 0) setState(1) }
            predicate("isok_food") { player -> player.inv.objs.any { it != null && it.id in FOOD_IDS } }
            predicate("isok_not_food") { false } // Only the Use path (feed) shows that branch.
            predicate("isok_unbuilt") { false }
            action("isok_add_pages") { addPages() }
            predicate("isok_one_page") { lastAdd[it.uid.packed]?.let { (added, now) -> added in 1..3 && now < 4 } == true }
            predicate("isok_final_page") { lastAdd[it.uid.packed]?.let { (added, now) -> added in 1..3 && now == 4 } == true }
            predicate("isok_all_pages") { lastAdd[it.uid.packed]?.first == 4 }
            predicate("isok_missing_pages") { player -> shownTome(player)?.let { pages(player, it) < 4 } ?: true }
            predicate("isok_full_tome") { player -> Tome.entries.any { carriesFull(player, it) } }
            action("isok_handover") { handOver() }
            predicate("isok_one_other") { (lastHand[it.uid.packed] ?: 0) == 2 }
            predicate("isok_two_other") { (lastHand[it.uid.packed] ?: 0) == 3 }
            predicate("isok_handed_now") { (lastHand[it.uid.packed] ?: 0) > 0 }
            predicate("isok_all_returned") { allReturned(it) }
            action("isok_finish") { if (allReturned(player) && player.questState(IN_SEARCH_OF_KNOWLEDGE) == HANDED) completeQuest(IN_SEARCH_OF_KNOWLEDGE) }
        }

    /** The three tomes, each with its page, its page count and its "returned" mark. */
    private enum class Tome(val tome: () -> ObjType, val page: () -> ObjType, val pages: () -> VarBitType, val returned: () -> VarBitType) {
        Sun({ IsokObjs.sun_tome }, { IsokObjs.sun_page }, { IsokVarBits.sun_pages }, { IsokVarBits.sun_returned }),
        Moon({ IsokObjs.moon_tome }, { IsokObjs.moon_page }, { IsokVarBits.moon_pages }, { IsokVarBits.moon_returned }),
        Temple({ IsokObjs.temple_tome }, { IsokObjs.temple_page }, { IsokVarBits.temple_pages }, { IsokVarBits.temple_returned }),
    }

    /** Per player: the last page use (pages added, the tome's count after), for the section's branches. */
    private val lastAdd = HashMap<Long, Pair<Int, Int>>()
    /** Per player: how many tomes the last hand-over took, for Logosia's branches. */
    private val lastHand = HashMap<Long, Int>()

    private fun pages(player: Player, tome: Tome): Int = player.vars[tome.pages()]

    private fun carriesFull(player: Player, tome: Tome): Boolean =
        pages(player, tome) >= MAX_PAGES && player.inv.objs.any { it?.id == tome.tome().id }

    private fun allReturned(player: Player): Boolean = Tome.entries.all { player.vars[it.returned()] != 0 }

    private fun healed(player: Player): Boolean = player.vars[IsokVarBits.aimeri_status] >= HEALED

    /** The tome being shown to Aimeri: the one the player carries (one Use at a time). */
    private fun shownTome(player: Player): Tome? = Tome.entries.firstOrNull { t -> player.inv.objs.any { it?.id == t.tome().id } }

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(IN_SEARCH_OF_KNOWLEDGE, value)

    /** Wiki: every food used on him heals him a step; five heal him (hosdun_aimeri_status 5). */
    private suspend fun ProtectedAccess.feed(obj: ObjType) {
        if (healed(player)) return
        if (obj.id !in FOOD_IDS) {
            runQuestSection(null, dialogue, "Starting out", SimpleQuestHooks(conditions = mapOf(NOT_FOOD to { true })))
            return
        }
        invDel(inv, obj, 1)
        val status = player.vars[IsokVarBits.aimeri_status] + 1
        VarPlayerIntMapSetter.set(player, IsokVarBits.aimeri_status, status)
        mes(if (status >= HEALED) "Brother Aimeri looks much better." else "Brother Aimeri eats the food.") // Authored (not Wiki).
    }

    /** All the carried pages of the tome used, up to its four. */
    private fun ProtectedAccess.addPages() {
        val tome = Tome.entries.firstOrNull { t -> inv.count(t.page()) > 0 && player.inv.objs.any { it?.id == t.tome().id } } ?: return
        val before = pages(player, tome)
        val added = minOf(inv.count(tome.page()), MAX_PAGES - before)
        if (added <= 0) return
        invDel(inv, tome.page(), added)
        VarPlayerIntMapSetter.set(player, tome.pages(), before + added)
        lastAdd[player.uid.packed] = added to (before + added)
    }

    /** Takes every carried repaired tome and marks it handed; all three in: state 2 until the reward. */
    private fun ProtectedAccess.handOver() {
        var taken = 0
        for (tome in Tome.entries) {
            if (!carriesFull(player, tome) || player.vars[tome.returned()] != 0) continue
            invDel(inv, tome.tome(), 1)
            VarPlayerIntMapSetter.set(player, tome.returned(), 1)
            taken++
        }
        lastHand[player.uid.packed] = taken
        if (allReturned(player) && player.questState(IN_SEARCH_OF_KNOWLEDGE) < HANDED) setState(HANDED)
    }

    companion object {
        const val SPEC = "in_search_of_knowledge"
        private const val NOT_FOOD = "If player uses anything other than food on him:"
        private const val HEALED = 5
        private const val MAX_PAGES = 4
        /** All three tomes with Logosia, before her reward (Quest Helper's 2). */
        const val HANDED = 2

        /** Wiki: cooked fish, meat or vegetables (Quest Helper's FISH_FOOD list plus cooked meat and vegetables). */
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
